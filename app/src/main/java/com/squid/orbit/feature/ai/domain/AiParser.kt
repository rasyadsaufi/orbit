package com.squid.orbit.feature.ai.domain

import com.squid.orbit.core.json.JsonException
import com.squid.orbit.core.json.JsonValue
import com.squid.orbit.core.json.parseJson

/**
 * Turning what the model actually said into JSON, or refusing to.
 *
 * ## Syntax only
 *
 * This file answers one question: is there a well-formed JSON object in here.
 * It does not care what the object means, whether the action is allowed, or
 * whether the amount is sane — that is `AiValidator`, deliberately separated,
 * because "the model produced valid JSON" and "the model produced something
 * Orbit may act on" are different claims and conflating them is how a parser
 * ends up quietly accepting `{"action":"delete_everything"}`.
 *
 * ## What counts as an answer
 *
 * Exactly two shapes, and nothing else:
 *
 * 1. **One bare JSON object**, with whitespace around it if the model likes.
 * 2. **One complete Markdown code fence** containing exactly one JSON object.
 *
 * The fence is allowed because it is formatting rather than content: a model
 * that produced ```` ```json ```` followed the instruction and then dressed it
 * up, and unwrapping it changes nothing about what it said.
 *
 * Everything else is refused, and the important one is this:
 *
 * ```
 * Sure, here is your result:
 * {"action":"add_expense","amount":50,"description":"minyak"}
 * Hope that helps.
 * ```
 *
 * That is refused, even though the object in the middle is perfectly good.
 *
 * ## Why refuse an object that parses
 *
 * Because hunting for a `{` inside a conversational reply is not parsing, it is
 * guessing which part of a sentence was meant literally. A model that wrote a
 * preamble was not doing what it was told, and a model that was not doing what
 * it was told is not one whose output should be lifted out of a paragraph and
 * turned into a proposal about somebody's money. "There is a well-formed object
 * somewhere in here" is a much weaker claim than "this is a well-formed
 * object", and only the second one is worth acting on.
 *
 * There is a practical edge too. Extraction takes the *first* balanced object,
 * so a reply offering two — a wrong one and then a correction, which is exactly
 * what a small model does when it changes its mind out loud — silently yields
 * the wrong one. Refusing the whole reply cannot pick wrong.
 *
 * This does not make Orbit blind to the case: `categoriseOutput` still reports
 * it as [AiOutputCategory.JsonWithProse], so the diagnostics say "the model
 * wrapped it in text" rather than leaving the person to wonder. Naming a
 * failure precisely and refusing to act on it are the same decision here.
 *
 * ## Strict about the payload, too
 *
 * The object is read by Orbit's own strict reader, which rejects trailing
 * commas, single quotes, unquoted keys, `NaN`, comments and duplicate keys. Not
 * because a model is an attacker, but because every one of those means the
 * model is guessing at syntax, and a model guessing at syntax is a model that
 * should be shown to the person rather than acted on.
 *
 * ## The one thing that is still stripped
 *
 * `<think>` blocks, before any of the above. Reasoning is not part of the
 * reply — Orbit asked for it to be suppressed, three separate mechanisms try to
 * suppress it, and none of them is the parser's business. What is left after
 * the last `</think>` is the model's answer, and *that* is what has to be one
 * object and nothing else.
 */

/** What came back. Sealed, so nothing can be half-handled. */
sealed interface AiParseResult {
    /** A JSON object was found and is well-formed. */
    data class Parsed(val json: JsonValue.Obj, val extracted: String) : AiParseResult

    /** There is no `{ … }` in the output at all. Usually chat prose. */
    data object NoJson : AiParseResult

    /** Something object-shaped was found and it does not parse. [reason] says why. */
    data class Malformed(val reason: String) : AiParseResult

    /**
     * There is a JSON object in there, and it is not the whole reply.
     *
     * A separate outcome from [Malformed] because it is a different fact about
     * the model and has a different fix. Malformed means it tried to write JSON
     * and got the syntax wrong; this means it wrote JSON correctly and then
     * talked over it, which is a prompt problem, not a sampling one. Collapsing
     * the two would send anyone debugging it to the wrong place.
     */
    data class Surrounded(val reason: String) : AiParseResult
}

object AiParser {

    /**
     * Longest JSON fragment worth attempting.
     *
     * A legitimate proposal is a few hundred characters. Anything an order of
     * magnitude past that is the model having lost the thread, and parsing it
     * would spend real time building a tree nobody wants.
     */
    const val MaxExtractedChars: Int = 4_000

    /**
     * Removes the model's reasoning block.
     *
     * Qwen3 wraps its chain of thought in `<think>…</think>`. Orbit prefixes
     * every prompt with `/no_think`, which usually reduces that to an *empty*
     * block — but "usually" is doing real work in that sentence, and a model
     * under an unfamiliar prompt will think out loud anyway.
     *
     * The rule is to take everything after the **last** `</think>`, which
     * handles the empty block, a full block, and the rare case of two. An
     * opening tag with no closing tag means the model never reached its answer,
     * so the result is empty rather than a fragment of its own reasoning
     * presented as output.
     */
    fun stripThinking(raw: String): String {
        val lastClose = raw.lastIndexOf("</think>")
        if (lastClose >= 0) return raw.substring(lastClose + "</think>".length).trim()
        if (raw.contains("<think>")) return raw.substringBefore("<think>").trim()
        return raw.trim()
    }

    /**
     * Finds the first complete top-level `{ … }`.
     *
     * Brace-counting with string and escape awareness, so a description
     * containing a brace — `"the {new} place"` — does not end the object early,
     * and a literal backslash before a quote does not end the string early.
     *
     * Returns null when there is no opening brace, or when the braces never
     * balance because the output was truncated. Truncation is a real and common
     * case: the token budget ran out mid-object. Returning null rather than
     * trying to repair it is the point — a repaired object is a guess about what
     * the model meant, and this app does not guess about somebody's money.
     */
    fun extractJsonObject(raw: String): String? {
        val start = raw.indexOf('{')
        if (start < 0) return null

        var depth = 0
        var inString = false
        var escaped = false

        for (i in start until raw.length) {
            val c = raw[i]
            if (escaped) { escaped = false; continue }
            when {
                c == '\\' && inString -> escaped = true
                c == '"' -> inString = !inString
                inString -> Unit
                c == '{' -> depth++
                c == '}' -> {
                    depth--
                    if (depth == 0) return raw.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /**
     * Unwraps a Markdown code fence, or returns null if this is not one.
     *
     * Deliberately narrow. The opening line may carry a language tag and
     * nothing else — ```` ```json ```` and ```` ``` ```` both qualify,
     * ```` ```json here you go ```` does not — the fence must close at the very
     * end of the text, and there must be exactly one of them. A reply
     * containing two fences is a reply that said something twice, and this
     * refuses to choose between them.
     *
     * @param body the answer, already stripped of reasoning and trimmed.
     * @return the fence's contents, trimmed, or null when [body] does not open
     *   with a fence at all. A *broken* fence — opened and never closed, or
     *   followed by more text — returns an empty string, which the caller
     *   refuses, so a half-written fence is never quietly treated as prose.
     */
    private fun unwrapFence(body: String): String? {
        if (!body.startsWith(Fence)) return null

        val firstLineEnd = body.indexOf('\n')
        if (firstLineEnd < 0) return ""

        // Only a language tag may sit on the opening line.
        val tag = body.substring(Fence.length, firstLineEnd).trim()
        if (!tag.all { it.isLetterOrDigit() }) return ""

        if (!body.endsWith(Fence) || body.length < Fence.length * 2) return ""

        val inner = body.substring(firstLineEnd + 1, body.length - Fence.length)
        if (inner.contains(Fence)) return "" // more than one fence
        return inner.trim()
    }

    /**
     * The whole journey: raw model output to a JSON object, or a stated reason.
     *
     * Never throws. Every failure mode a model has is an ordinary outcome here,
     * not an exception — because on this path a failure is the *expected* case
     * often enough that treating it as exceptional would be a lie about how
     * this works.
     *
     * The order matters: reasoning comes off first, then the fence if there is
     * one, and only then is what remains required to be one object and nothing
     * else. See the file header for why "nothing else" is not negotiable.
     */
    fun parse(raw: String): AiParseResult {
        val body = stripThinking(raw).trim()
        if (body.isEmpty()) return AiParseResult.NoJson

        val fenced = unwrapFence(body)
        if (fenced != null && fenced.isEmpty()) {
            return AiParseResult.Surrounded(
                "the reply opened a code fence that was never properly closed",
            )
        }
        val payload = fenced ?: body

        if (!payload.startsWith("{")) {
            return if (payload.contains('{')) {
                AiParseResult.Surrounded("the model wrote something before the JSON")
            } else {
                AiParseResult.NoJson
            }
        }

        val extracted = extractJsonObject(payload)
            ?: return AiParseResult.Malformed("the object opened but never closed")

        if (extracted.length != payload.length) {
            // Something follows the object. Naming which kind is worth the two
            // lines: "it added a second object" and "it added a sentence" are
            // different mistakes.
            val rest = payload.substring(extracted.length).trim()
            return AiParseResult.Surrounded(
                if (rest.startsWith("{")) "the model replied with more than one JSON object"
                else "the model wrote something after the JSON",
            )
        }

        if (extracted.length > MaxExtractedChars) {
            return AiParseResult.Malformed(
                "the JSON is ${extracted.length} characters, far longer than any real proposal",
            )
        }

        return try {
            when (val value = parseJson(extracted)) {
                is JsonValue.Obj -> AiParseResult.Parsed(value, extracted)
                else -> AiParseResult.Malformed("expected an object at the top level")
            }
        } catch (e: JsonException) {
            AiParseResult.Malformed(e.message ?: "the JSON could not be read")
        }
    }

    private const val Fence = "```"
}
