package com.squid.orbit.feature.ai.domain

import com.squid.orbit.core.json.JsonException
import com.squid.orbit.core.json.parseJson

/**
 * What shape the model's answer was, named precisely enough to act on.
 *
 * ## Why a category and not just "it didn't work"
 *
 * "The model did not answer with JSON" is true of at least six completely
 * different failures, each with a different fix:
 *
 *  - it wrote prose         → the instruction did not land; change the prompt
 *  - it wrote a code fence  → the instruction *did* land; the parser must cope
 *  - it was cut off         → the token budget or the stop position is wrong
 *  - it only thought        → `/no_think` did not take and the budget ran out
 *  - it produced bad JSON   → temperature is too high, or the schema is too big
 *  - it produced nothing    → the prompt never reached the model
 *
 * Collapsing those into one sentence is what turned a five-minute fix into a
 * guessing game. This names which one happened, from the raw text, with no
 * model involved — so it can be tested here rather than discovered on a phone.
 *
 * ## It never exposes reasoning
 *
 * [categorise] reads the `<think>` block only to classify it and to count its
 * characters. The content is never carried out of this file, and the
 * diagnostics panel shows a count, never the text.
 */
enum class AiOutputCategory {
    /** Nothing came back at all. The prompt may not have reached the model. */
    Empty,

    /**
     * The model finished reasoning — `</think>` was generated — and then said
     * nothing. Rare, and a different problem from running out of budget.
     */
    ThinkingOnlyClosed,

    /**
     * The model was still reasoning when generation stopped: no `</think>` was
     * ever produced.
     *
     * This is the one that broke structured mode. `/no_think` is a soft switch
     * Qwen3 learned in training, not something its chat template enforces, and
     * a 1.7B model ignores it often enough that two of three test sentences
     * spent their entire token budget deliberating and never reached an answer.
     * Seeing this category is the signal that non-thinking is not actually on.
     */
    ThinkingUnfinished,

    /** Ordinary text with no `{` anywhere. The instruction did not land. */
    Prose,

    /** A complete JSON object and nothing else. What we want. */
    BareJson,

    /** A complete JSON object inside a ``` fence. Fine — the parser unwraps it. */
    FencedJson,

    /** A complete JSON object with commentary around it. Also fine. */
    JsonWithProse,

    /** A `{` that never closes. Cut off by the token budget or the stop position. */
    TruncatedJson,

    /** Balanced braces that are not valid JSON. */
    MalformedJson,
}

/** One line for the diagnostics panel. */
fun AiOutputCategory.explain(): String = when (this) {
    AiOutputCategory.Empty -> "nothing was generated"
    AiOutputCategory.ThinkingOnlyClosed -> "a finished reasoning block and no answer after it"
    AiOutputCategory.ThinkingUnfinished ->
        "reasoning that never finished - the model was still thinking when generation stopped"
    AiOutputCategory.Prose -> "prose, with no JSON object anywhere"
    AiOutputCategory.BareJson -> "one JSON object, nothing else"
    AiOutputCategory.FencedJson -> "JSON inside a code fence"
    AiOutputCategory.JsonWithProse -> "JSON with text around it"
    AiOutputCategory.TruncatedJson -> "JSON that was cut off before it closed"
    AiOutputCategory.MalformedJson -> "something object-shaped that is not valid JSON"
}

/** Everything the diagnostics panel needs about one raw output. */
data class AiOutputReport(
    val category: AiOutputCategory,
    /** Characters of `<think>` content. Never the content itself. */
    val reasoningChars: Int,
    /** Characters left once reasoning is removed. */
    val answerChars: Int,
    /** The JSON that was extracted, or null. Safe to show: it is the proposal, not reasoning. */
    val extracted: String?,
    /** Why parsing failed, when it did. */
    val parseError: String?,
)

/**
 * The raw output with the reasoning replaced by a note saying how much there was.
 *
 * ## Why not just show the raw text
 *
 * Because "show me what the model emitted" and "show me what the model was
 * thinking" are different requests, and only the first one is being made. When
 * structured mode fails, the evidence that matters is the *shape* of the reply
 * — a fence, a preamble, an object that never closed — and the shape survives
 * redaction completely. The deliberation does not need to be read to be
 * counted, and this app's rule is that it is never put on screen.
 *
 * So the block is replaced in place rather than deleted: the marker sits
 * exactly where the reasoning was, which keeps the answer's position in the
 * output visible. "The model produced four hundred characters of thinking and
 * then stopped" and "the model produced nothing" look identical once the block
 * is silently dropped, and they are not the same failure.
 *
 * An unterminated block — the token budget ran out mid-thought — is redacted to
 * the end of the text, because everything after an unclosed `<think>` is still
 * inside it.
 */
fun redactReasoning(raw: String): String = walkThinking(raw) { content, finished ->
    when {
        // The template writes this one itself when thinking is off. There is
        // nothing behind it to hide and nothing worth marking.
        finished && content.isBlank() -> ""
        finished -> "[reasoning hidden: ${content.length} characters]"
        else -> "[reasoning hidden: ${content.length} characters, never finished]"
    }
}

/**
 * How many characters of reasoning the model produced.
 *
 * The **content** of the blocks, not the tags around them — "184 characters of
 * reasoning" should mean 184 characters of reasoning, and a number inflated by
 * fifteen characters of markup is a number nobody can check against anything.
 *
 * This is the same definition `ThinkingFilter.suppressedChars` uses on the live
 * stream, so the count in the diagnostics panel and the count the guard kept
 * during generation are the same quantity rather than two near-misses.
 */
fun reasoningLength(raw: String): Int {
    var total = 0
    walkThinking(raw) { content, _ -> if (content.isNotBlank()) total += content.length; "" }
    return total
}

private const val OpenThink = "<think>"
private const val CloseThink = "</think>"

/**
 * Walks every `<think>` block, replacing each with whatever [replace] returns.
 *
 * Shared by [redactReasoning] and [reasoningLength] so that what is hidden and
 * what is counted are decided in one place. Two implementations of "where does
 * the reasoning start and stop" would eventually disagree, and the first sign
 * of it would be a panel showing a marker and a count that contradict.
 *
 * @param replace given the block's content and whether it was closed.
 */
private inline fun walkThinking(raw: String, replace: (String, Boolean) -> String): String {
    if (!raw.contains(OpenThink)) return raw
    val out = StringBuilder()
    var i = 0
    while (i < raw.length) {
        val open = raw.indexOf(OpenThink, i)
        if (open < 0) { out.append(raw, i, raw.length); break }
        out.append(raw, i, open)

        val contentStart = open + OpenThink.length
        val close = raw.indexOf(CloseThink, contentStart)
        val contentEnd = if (close >= 0) close else raw.length

        out.append(replace(raw.substring(contentStart, contentEnd), close >= 0))
        if (close < 0) break
        i = close + CloseThink.length
    }
    return out.toString()
}

/**
 * Classifies one raw generation.
 *
 * Deliberately independent of [AiParser]: it answers "what did the model do",
 * where the parser answers "can Orbit use this". Keeping them apart means a
 * change to what Orbit accepts cannot quietly change what the diagnostics
 * report, which would make the diagnostics useless exactly when they matter.
 */
fun categoriseOutput(raw: String): AiOutputReport {
    val answer = AiParser.stripThinking(raw)
    val reasoningChars = reasoningLength(raw)

    if (raw.isBlank()) {
        return AiOutputReport(AiOutputCategory.Empty, 0, 0, null, null)
    }
    if (answer.isBlank()) {
        // Whether `</think>` was ever generated is the difference between "it
        // decided not to answer" and "it never stopped thinking", and only the
        // second one points at the non-thinking switch.
        val closed = raw.contains("</think>")
        val category =
            if (closed) AiOutputCategory.ThinkingOnlyClosed else AiOutputCategory.ThinkingUnfinished
        return AiOutputReport(category, reasoningChars, 0, null, null)
    }

    val open = answer.indexOf('{')
    if (open < 0) {
        return AiOutputReport(AiOutputCategory.Prose, reasoningChars, answer.length, null, null)
    }

    val extracted = AiParser.extractJsonObject(answer)
        ?: return AiOutputReport(
            AiOutputCategory.TruncatedJson, reasoningChars, answer.length, null,
            "the object opened but never closed",
        )

    val parseError = try {
        parseJson(extracted); null
    } catch (e: JsonException) {
        e.message ?: "unreadable"
    }
    if (parseError != null) {
        return AiOutputReport(
            AiOutputCategory.MalformedJson, reasoningChars, answer.length, extracted, parseError,
        )
    }

    // Well-formed. How was it wrapped?
    val trimmed = answer.trim()
    val fenced = trimmed.startsWith("```")
    val bare = trimmed == extracted
    val category = when {
        bare -> AiOutputCategory.BareJson
        fenced -> AiOutputCategory.FencedJson
        else -> AiOutputCategory.JsonWithProse
    }
    return AiOutputReport(category, reasoningChars, answer.length, extracted, null)
}
