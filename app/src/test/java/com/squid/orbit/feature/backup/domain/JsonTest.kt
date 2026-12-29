package com.squid.orbit.feature.backup.domain

import com.squid.orbit.core.json.JsonValue
import com.squid.orbit.core.json.asArray
import com.squid.orbit.core.json.asObject
import com.squid.orbit.core.json.bool
import com.squid.orbit.core.json.boolOr
import com.squid.orbit.core.json.int
import com.squid.orbit.core.json.intOr
import com.squid.orbit.core.json.jsonArray
import com.squid.orbit.core.json.jsonObject
import com.squid.orbit.core.json.jsonOf
import com.squid.orbit.core.json.long
import com.squid.orbit.core.json.longOr
import com.squid.orbit.core.json.parseJson
import com.squid.orbit.core.json.required
import com.squid.orbit.core.json.string
import com.squid.orbit.core.json.stringOr
import com.squid.orbit.core.json.writeJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The JSON reader and writer.
 *
 * This exists because the manifest parser is the gate in front of a restore, and
 * a gate is only as trustworthy as the lock. Most of these are rejection tests:
 * what the parser *refuses* matters more than what it accepts, because accepting
 * a file this app did not write is how a restore ends up steering on garbage.
 */
class JsonTest {

    // ------------------------------------------------------------ the basics

    @Test
    fun `it reads the values a manifest is made of`() {
        val value = parseJson(
            """{"name":"orbit","count":3,"ok":true,"none":null,"items":[1,2]}""",
        ).asObject()

        assertEquals("orbit", value.string("name"))
        assertEquals(3, value.int("count"))
        assertEquals(true, value.bool("ok"))
        assertEquals(JsonValue.Null, value.required("none"))
        assertEquals(2, value.required("items").asArray().size)
    }

    @Test
    fun `nesting works to the depth a manifest needs`() {
        val root = parseJson("""{"a":{"b":[{"c":"deep"}]}}""").asObject()
        val c = root.required("a").asObject()
            .required("b").asArray()[0].asObject()
            .string("c")
        assertEquals("deep", c)
    }

    @Test
    fun `empty containers are containers, not failures`() {
        assertTrue(parseJson("{}").asObject().isEmpty())
        assertTrue(parseJson("[]").asArray().isEmpty())
        assertTrue(parseJson("""{"a":{},"b":[]}""").asObject().size == 2)
    }

    @Test
    fun `whitespace between anything is fine`() {
        val text = "{\n  \"a\" :  1 ,\n  \"b\" : [ 1 , 2 ]\n}\n"
        assertEquals(1, parseJson(text).asObject().int("a"))
    }

    @Test
    fun `escapes come back as the characters they stand for`() {
        val value = parseJson("""{"s":"line\none\ttab \"quoted\" \\ back é"}""")
            .asObject().string("s")
        assertEquals("line\none\ttab \"quoted\" \\ back é", value)
    }

    @Test
    fun `negative and fractional numbers survive`() {
        val root = parseJson("""{"a":-5,"b":1.5,"c":1e3,"d":-0.25}""").asObject()
        assertEquals(-5L, root.long("a"))
        assertEquals(1000L, root.long("c"))
        assertEquals(-5.0, (root.required("a") as JsonValue.Num).value, 0.0)
        assertEquals(1.5, (root.required("b") as JsonValue.Num).value, 0.0)
        assertEquals(-0.25, (root.required("d") as JsonValue.Num).value, 0.0)
    }

    @Test
    fun `a size that does not fit in an int still fits in a long`() {
        // A backup of a phone full of video is bigger than 2GB, and a manifest
        // that silently wraps to a negative size is a manifest that lies.
        val bytes = 5_000_000_000L
        val text = writeJson(jsonObject("sizeBytes" to jsonOf(bytes)))
        assertEquals(bytes, parseJson(text).asObject().long("sizeBytes"))
    }

    // -------------------------------------------------------- what it refuses

    @Test
    fun `a trailing comma is refused`() {
        rejected { parseJson("""{"a":1,}""") }
        rejected { parseJson("""[1,2,]""") }
    }

    @Test
    fun `single quotes and bare keys are refused`() {
        rejected { parseJson("""{'a':1}""") }
        rejected { parseJson("""{a:1}""") }
    }

    @Test
    fun `a duplicate key is refused rather than guessed at`() {
        rejectedBecause("duplicate key 'a'") { parseJson("""{"a":1,"a":2}""") }
    }

    @Test
    fun `NaN and Infinity are refused`() {
        rejected { parseJson("""{"a":NaN}""") }
        rejected { parseJson("""{"a":Infinity}""") }
    }

    @Test
    fun `comments are refused`() {
        rejected { parseJson("""{"a":1} // hello""") }
        rejected { parseJson("""{/* hi */"a":1}""") }
    }

    @Test
    fun `content after the document is refused`() {
        rejectedBecause("unexpected content") { parseJson("""{"a":1}{"b":2}""") }
    }

    @Test
    fun `a truncated document is refused`() {
        // The shape a half-uploaded backup actually takes.
        rejected { parseJson("""{"a":1""") }
        rejected { parseJson("""{"a":"unterminated""") }
        rejected { parseJson("") }
        rejected { parseJson("   ") }
    }

    @Test
    fun `a raw newline inside a string is refused`() {
        rejectedBecause("control character") { parseJson("{\"a\":\"two\nlines\"}") }
    }

    @Test
    fun `a bad escape is refused`() {
        rejectedBecause("bad escape") { parseJson("""{"a":"\q"}""") }
        rejectedBecause("\\u") { parseJson("""{"a":"\uZZZZ"}""") }
    }

    @Test
    fun `a misspelled literal is refused`() {
        rejected { parseJson("""{"a":tru}""") }
        rejected { parseJson("""{"a":undefined}""") }
    }

    // --------------------------------------------------- what the errors say

    @Test
    fun `a missing field names itself`() {
        rejectedBecause("missing field 'sha256'") {
            parseJson("""{"path":"x"}""").asObject().string("sha256")
        }
    }

    @Test
    fun `the wrong type names what was found instead`() {
        rejectedBecause("expected a string, found a number") {
            parseJson("""{"path":3}""").asObject().string("path")
        }
        rejectedBecause("expected a number, found a string") {
            parseJson("""{"size":"big"}""").asObject().long("size")
        }
        rejectedBecause("expected an object, found an array") {
            parseJson("""[1]""").asObject()
        }
        rejectedBecause("expected an array, found null") {
            parseJson("""{"a":null}""").asObject().required("a").asArray()
        }
    }

    // ------------------------------------------------------------- optionals

    @Test
    fun `an absent optional falls back`() {
        val root = parseJson("""{"a":1}""").asObject()
        assertEquals("none", root.stringOr("label", "none"))
        assertEquals(7L, root.longOr("size", 7L))
        assertEquals(0, root.intOr("offset", 0))
        assertEquals(true, root.boolOr("on", true))
    }

    @Test
    fun `a null optional counts as absent`() {
        // Which is the point: a field written as null by an older writer should
        // not be a different outcome from a field that was never written.
        val root = parseJson("""{"label":null,"size":null}""").asObject()
        assertEquals("none", root.stringOr("label", "none"))
        assertEquals(7L, root.longOr("size", 7L))
    }

    @Test
    fun `a present optional wins over the fallback`() {
        val root = parseJson("""{"label":"Pixel 7","offset":480}""").asObject()
        assertEquals("Pixel 7", root.stringOr("label", "none"))
        assertEquals(480, root.intOr("offset", 0))
    }

    // --------------------------------------------------------------- writing

    @Test
    fun `whole numbers are written whole`() {
        // "sizeBytes": 204800.0 in a file a person may open is just noise.
        val text = writeJson(jsonObject("sizeBytes" to jsonOf(204_800L)))
        assertTrue(text.contains("204800"))
        assertTrue(!text.contains("204800.0"))
    }

    @Test
    fun `the output is indented, because someone may read it`() {
        val text = writeJson(
            jsonObject("app" to jsonObject("versionName" to jsonOf("0.3.0"))),
        )
        assertEquals(
            """
            {
              "app": {
                "versionName": "0.3.0"
              }
            }
            """.trimIndent(),
            text,
        )
    }

    @Test
    fun `empty containers stay on one line`() {
        assertEquals("{}", writeJson(jsonObject()))
        assertEquals("[]", writeJson(jsonArray(emptyList())))
    }

    @Test
    fun `field order is kept`() {
        val text = writeJson(
            jsonObject(
                "formatVersion" to jsonOf(1),
                "createdAt" to jsonOf(2L),
                "app" to jsonOf("x"),
            ),
        )
        assertTrue(text.indexOf("formatVersion") < text.indexOf("createdAt"))
        assertTrue(text.indexOf("createdAt") < text.indexOf("\"app\""))
    }

    @Test
    fun `anything written can be read back`() {
        val original = jsonObject(
            "text" to jsonOf("quotes \" backslash \\ newline \n tab \t"),
            "unicode" to jsonOf("café · 日本語"),
            "nested" to jsonArray(
                listOf(
                    jsonObject("n" to jsonOf(-1L)),
                    jsonObject("n" to jsonOf(0L)),
                    JsonValue.Null,
                    JsonValue.Bool(false),
                ),
            ),
            "empty" to jsonObject(),
        )
        assertEquals(original, parseJson(writeJson(original)))
    }

    @Test
    fun `a control character is escaped on the way out and restored on the way in`() {
        val original = jsonObject("bell" to jsonOf("a\u0007b"))
        assertTrue(writeJson(original).contains("\\u0007"))
        assertEquals(original, parseJson(writeJson(original)))
    }
}
