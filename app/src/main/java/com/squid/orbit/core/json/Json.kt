package com.squid.orbit.core.json

/**
 * A small, strict JSON reader and writer.
 *
 * ## Why not `org.json`
 *
 * Because the manifest is the thing that decides whether a backup is safe to
 * restore over somebody's financial history, and `org.json` is an Android
 * platform class — it cannot be exercised off-device, so every test of manifest
 * parsing would be a test I could not run. This is a few hundred lines of a
 * well-understood problem in exchange for the one path in this feature that must
 * never be untested.
 *
 * ## Strict on purpose
 *
 * A backup manifest is not a document to be generous with. Trailing commas,
 * single quotes, unquoted keys, `NaN`, comments and duplicate keys are all
 * rejected rather than guessed at, because every one of them means the file is
 * not what this app wrote, and a file this app did not write should not be
 * steering a restore. Malformed input throws [JsonException]; it never returns a
 * partly-populated value.
 *
 * Only the subset this feature emits is supported: objects, arrays, strings,
 * numbers, booleans and null. That is the whole of JSON except the parts nobody
 * needs here.
 */
class JsonException(message: String) : Exception(message)

/** A parsed JSON value. Sealed, so reading one is a `when` with no default. */
sealed interface JsonValue {
    data class Obj(val fields: Map<String, JsonValue>) : JsonValue
    data class Arr(val items: List<JsonValue>) : JsonValue
    data class Str(val value: String) : JsonValue
    data class Num(val value: Double) : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    data object Null : JsonValue
}

// ------------------------------------------------------------------ reading

/** Accessors that state what they expected, so a bad manifest says which field. */
fun JsonValue.asObject(): Map<String, JsonValue> = when (this) {
    is JsonValue.Obj -> fields
    else -> throw JsonException("expected an object, found ${describe()}")
}

fun JsonValue.asArray(): List<JsonValue> = when (this) {
    is JsonValue.Arr -> items
    else -> throw JsonException("expected an array, found ${describe()}")
}

fun JsonValue.asString(): String = when (this) {
    is JsonValue.Str -> value
    else -> throw JsonException("expected a string, found ${describe()}")
}

fun JsonValue.asLong(): Long = when (this) {
    is JsonValue.Num -> value.toLong()
    else -> throw JsonException("expected a number, found ${describe()}")
}

fun JsonValue.asInt(): Int = asLong().toInt()

fun JsonValue.asBoolean(): Boolean = when (this) {
    is JsonValue.Bool -> value
    else -> throw JsonException("expected a boolean, found ${describe()}")
}

private fun JsonValue.describe(): String = when (this) {
    is JsonValue.Obj -> "an object"
    is JsonValue.Arr -> "an array"
    is JsonValue.Str -> "a string"
    is JsonValue.Num -> "a number"
    is JsonValue.Bool -> "a boolean"
    JsonValue.Null -> "null"
}

/** Required field. Throws with the field's name rather than a generic failure. */
fun Map<String, JsonValue>.required(name: String): JsonValue =
    this[name] ?: throw JsonException("missing field '$name'")

fun Map<String, JsonValue>.string(name: String): String = required(name).asString()
fun Map<String, JsonValue>.long(name: String): Long = required(name).asLong()
fun Map<String, JsonValue>.int(name: String): Int = required(name).asInt()
fun Map<String, JsonValue>.bool(name: String): Boolean = required(name).asBoolean()

/** Optional field, with a default. A present-but-null field counts as absent. */
fun Map<String, JsonValue>.stringOr(name: String, fallback: String): String =
    this[name]?.takeIf { it != JsonValue.Null }?.asString() ?: fallback

fun Map<String, JsonValue>.longOr(name: String, fallback: Long): Long =
    this[name]?.takeIf { it != JsonValue.Null }?.asLong() ?: fallback

fun Map<String, JsonValue>.intOr(name: String, fallback: Int): Int =
    longOr(name, fallback.toLong()).toInt()

fun Map<String, JsonValue>.boolOr(name: String, fallback: Boolean): Boolean =
    this[name]?.takeIf { it != JsonValue.Null }?.asBoolean() ?: fallback

/** Parses one complete JSON document. Trailing content is an error. */
fun parseJson(text: String): JsonValue {
    val parser = JsonParser(text)
    val value = parser.readValue()
    parser.skipWhitespace()
    if (!parser.atEnd()) throw JsonException("unexpected content after the document")
    return value
}

private class JsonParser(private val text: String) {
    private var at = 0

    fun atEnd(): Boolean = at >= text.length

    fun skipWhitespace() {
        while (at < text.length && text[at].isJsonWhitespace()) at++
    }

    fun readValue(): JsonValue {
        skipWhitespace()
        if (atEnd()) throw JsonException("unexpected end of document")
        return when (val c = text[at]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> JsonValue.Str(readString())
            't' -> readLiteral("true").let { JsonValue.Bool(true) }
            'f' -> readLiteral("false").let { JsonValue.Bool(false) }
            'n' -> readLiteral("null").let { JsonValue.Null }
            else -> if (c == '-' || c.isDigit()) readNumber() else {
                throw JsonException("unexpected character '$c' at $at")
            }
        }
    }

    private fun readObject(): JsonValue {
        expect('{')
        val fields = LinkedHashMap<String, JsonValue>()
        skipWhitespace()
        if (peek() == '}') {
            at++
            return JsonValue.Obj(fields)
        }
        while (true) {
            skipWhitespace()
            val key = readString()
            // A duplicate key means two answers to the same question; refusing is
            // the only reading that cannot silently pick the wrong one.
            if (fields.containsKey(key)) throw JsonException("duplicate key '$key'")
            skipWhitespace()
            expect(':')
            fields[key] = readValue()
            skipWhitespace()
            when (val c = next()) {
                ',' -> Unit
                '}' -> return JsonValue.Obj(fields)
                else -> throw JsonException("expected ',' or '}', found '$c'")
            }
        }
    }

    private fun readArray(): JsonValue {
        expect('[')
        val items = mutableListOf<JsonValue>()
        skipWhitespace()
        if (peek() == ']') {
            at++
            return JsonValue.Arr(items)
        }
        while (true) {
            items += readValue()
            skipWhitespace()
            when (val c = next()) {
                ',' -> Unit
                ']' -> return JsonValue.Arr(items)
                else -> throw JsonException("expected ',' or ']', found '$c'")
            }
        }
    }

    private fun readString(): String {
        expect('"')
        val out = StringBuilder()
        while (true) {
            if (atEnd()) throw JsonException("unterminated string")
            when (val c = text[at++]) {
                '"' -> return out.toString()
                '\\' -> out.append(readEscape())
                else -> {
                    // Raw control characters are not legal inside a JSON string.
                    if (c.code < 0x20) throw JsonException("control character in string")
                    out.append(c)
                }
            }
        }
    }

    private fun readEscape(): Char {
        if (atEnd()) throw JsonException("unterminated escape")
        return when (val c = text[at++]) {
            '"' -> '"'
            '\\' -> '\\'
            '/' -> '/'
            'b' -> '\b'
            'f' -> '\u000C'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> {
                if (at + 4 > text.length) throw JsonException("truncated \\u escape")
                val hex = text.substring(at, at + 4)
                at += 4
                hex.toIntOrNull(16)?.toChar()
                    ?: throw JsonException("bad \\u escape '$hex'")
            }

            else -> throw JsonException("bad escape '\\$c'")
        }
    }

    private fun readNumber(): JsonValue {
        val start = at
        if (peek() == '-') at++
        while (!atEnd() && text[at].isDigit()) at++
        if (peek() == '.') {
            at++
            while (!atEnd() && text[at].isDigit()) at++
        }
        if (peek() == 'e' || peek() == 'E') {
            at++
            if (peek() == '+' || peek() == '-') at++
            while (!atEnd() && text[at].isDigit()) at++
        }
        val slice = text.substring(start, at)
        val value = slice.toDoubleOrNull() ?: throw JsonException("bad number '$slice'")
        if (value.isNaN() || value.isInfinite()) throw JsonException("non-finite number")
        return JsonValue.Num(value)
    }

    private fun readLiteral(word: String) {
        if (!text.startsWith(word, at)) throw JsonException("expected '$word'")
        at += word.length
    }

    private fun peek(): Char? = if (atEnd()) null else text[at]

    private fun next(): Char {
        if (atEnd()) throw JsonException("unexpected end of document")
        return text[at++]
    }

    private fun expect(c: Char) {
        if (next() != c) throw JsonException("expected '$c'")
    }
}

private fun Char.isJsonWhitespace(): Boolean =
    this == ' ' || this == '\n' || this == '\r' || this == '\t'

// ------------------------------------------------------------------ writing

/**
 * Builds JSON text.
 *
 * Pretty-printed with two spaces, because a manifest is a file a person may well
 * open in Drive to see what a backup contains, and a single line of minified JSON
 * would be telling them it is none of their business.
 */
class JsonWriter {
    private val out = StringBuilder()

    fun write(value: JsonValue): String {
        out.clear()
        writeValue(value, indent = 0)
        return out.toString()
    }

    private fun writeValue(value: JsonValue, indent: Int) {
        when (value) {
            is JsonValue.Obj -> writeObject(value, indent)
            is JsonValue.Arr -> writeArray(value, indent)
            is JsonValue.Str -> out.append(quote(value.value))
            is JsonValue.Num -> out.append(formatNumber(value.value))
            is JsonValue.Bool -> out.append(if (value.value) "true" else "false")
            JsonValue.Null -> out.append("null")
        }
    }

    private fun writeObject(value: JsonValue.Obj, indent: Int) {
        if (value.fields.isEmpty()) {
            out.append("{}")
            return
        }
        out.append("{\n")
        value.fields.entries.forEachIndexed { index, (key, field) ->
            pad(indent + 1)
            out.append(quote(key)).append(": ")
            writeValue(field, indent + 1)
            if (index < value.fields.size - 1) out.append(',')
            out.append('\n')
        }
        pad(indent)
        out.append('}')
    }

    private fun writeArray(value: JsonValue.Arr, indent: Int) {
        if (value.items.isEmpty()) {
            out.append("[]")
            return
        }
        out.append("[\n")
        value.items.forEachIndexed { index, item ->
            pad(indent + 1)
            writeValue(item, indent + 1)
            if (index < value.items.size - 1) out.append(',')
            out.append('\n')
        }
        pad(indent)
        out.append(']')
    }

    private fun pad(indent: Int) {
        repeat(indent) { out.append("  ") }
    }

    /** Whole numbers are written whole: `3`, not `3.0`. */
    private fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    private fun quote(value: String): String = buildString {
        append('"')
        for (c in value) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c.code < 0x20 -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }
}

/** Convenience builders, so call sites read like the document they produce. */
fun jsonObject(vararg fields: Pair<String, JsonValue>): JsonValue.Obj =
    JsonValue.Obj(linkedMapOf(*fields))

fun jsonArray(items: List<JsonValue>): JsonValue.Arr = JsonValue.Arr(items)

fun jsonOf(value: String): JsonValue = JsonValue.Str(value)
fun jsonOf(value: Long): JsonValue = JsonValue.Num(value.toDouble())
fun jsonOf(value: Int): JsonValue = JsonValue.Num(value.toDouble())
fun jsonOf(value: Boolean): JsonValue = JsonValue.Bool(value)

fun writeJson(value: JsonValue): String = JsonWriter().write(value)
