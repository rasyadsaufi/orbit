package com.squid.orbit.feature.ai.domain

/**
 * Rewriting text the person already wrote, as opposed to reading an action out
 * of a sentence.
 *
 * ## Why this is a third mode and not a seventh action
 *
 * Every structured action answers "what does this sentence ask Orbit to do".
 * Summarising a note answers something else entirely: the output is not a
 * proposal to record anything, it is prose, and the note it came from already
 * exists.
 *
 * Putting it in the JSON contract was the obvious alternative and it is worse.
 * `{"action":"rewrite","text":"..."}` makes a 1.7B model JSON-escape a whole
 * paragraph — every quote, every newline, every stray backslash — and one
 * mistake fails the entire run under a parser that is deliberately strict.
 * Prose in, prose out, with its own validation, has nothing to escape.
 *
 * So the strict JSON contract still governs every *action*, untouched: this
 * mode never produces one and never reaches `AiValidator`. What it produces is
 * a suggestion, and the rule that matters is enforced a layer up — nothing is
 * written until the person says so.
 *
 * ## What is sent
 *
 * The current note, and nothing else. Not the channel, not the other notes, not
 * anything from Money or Gym. [AiTransformTask] carries the instruction and the
 * caller supplies exactly one piece of text.
 */
enum class AiTransformTask(
    /** What the model is told to do. One line: it is the whole instruction. */
    val instruction: String,
    /** What the screen calls it. */
    val label: String,
) {
    Summarise(
        instruction = "Summarise the note below in at most three short sentences. " +
            "Keep the person's own words where you can. Add nothing that is not there.",
        label = "Summary",
    ),

    Tidy(
        instruction = "Rewrite the note below so it reads cleanly. " +
            "Fix spelling and grammar. Keep the meaning, the language and the tone exactly. " +
            "Do not add, remove or reorder any information.",
        label = "Tidied up",
    ),

    Professional(
        instruction = "Rewrite the note below in a more professional tone. " +
            "Keep every fact and the original language. Add nothing.",
        label = "More professional",
    ),

    Casual(
        instruction = "Rewrite the note below in a more casual, everyday tone. " +
            "Keep every fact and the original language. Add nothing.",
        label = "More casual",
    ),

    Simplify(
        instruction = "Rewrite the note below more simply, in shorter sentences. " +
            "Keep every fact and the original language. Add nothing.",
        label = "Simpler",
    ),
    ;

    /** Whether this task is allowed to be shorter than what went in. */
    val shortensOnPurpose: Boolean get() = this == Summarise || this == Simplify
}

/** Limits on what may go in and what may come back. */
object AiTransformLimits {

    /**
     * Longest note this will act on.
     *
     * Not a judgement about writing — it is the prompt-evaluation cost. Every
     * character here is read by the model before it produces anything, at a few
     * hundred tokens a second on a phone, so a very long note would sit there
     * for a minute before the first word of the answer.
     */
    const val MaxInputChars: Int = 4_000

    /** Shortest input worth the round trip. */
    const val MinInputChars: Int = 20

    /**
     * Longest reply accepted.
     *
     * Generous relative to the input, because "make this more professional" can
     * legitimately grow a terse note. A reply far past this is a model that has
     * started writing something of its own.
     */
    const val MaxOutputChars: Int = 6_000
}

/** Why a transform request was refused before the model saw it. */
enum class AiTransformRejection {
    /** Nothing to work on. */
    Empty,

    /** Too short to be worth a round trip. */
    TooShort,

    /** Longer than [AiTransformLimits.MaxInputChars]. */
    TooLong,
}

/** Said plainly, for the sheet. */
fun AiTransformRejection.explain(): String = when (this) {
    AiTransformRejection.Empty -> "There's nothing in this note yet."
    AiTransformRejection.TooShort ->
        "This note is shorter than ${AiTransformLimits.MinInputChars} characters, " +
            "which is too short to be worth rewriting."
    AiTransformRejection.TooLong ->
        "This note is longer than ${AiTransformLimits.MaxInputChars} characters, " +
            "which is more than the offline model can read in one go."
}

/**
 * Every way a transform can fail, as one closed list.
 *
 * ## Why this exists
 *
 * Because "Orbit couldn't do that" is a true sentence that cannot be acted on.
 * A transform can fail for a dozen unrelated reasons — no model in memory, a
 * note of fifteen characters, a model that reasoned for twelve hundred
 * characters and then stopped, a reply cut off by the token budget — and every
 * one of them produced the same screen. The person reporting it then has no way
 * to tell Orbit apart from the model, and neither does anybody reading the bug.
 *
 * So the cause is a value, not a sentence: [tag] is stable and goes in the
 * diagnostic line, [explain] is what the person reads, and the two cannot drift
 * apart because they live on the same entry.
 *
 * ## The rule about reasoning
 *
 * Nothing in here carries model text. [ReasoningOnly] means *there was
 * reasoning and no answer*, and the diagnostic says how many characters of it
 * there were. The content itself is never put on screen, in any mode, for any
 * reason — the same rule the structured path follows.
 */
enum class AiTransformFailure(val tag: String) {

    /** Refused before the model saw it. See [AiTransformRejection] for which. */
    InputRefused("input-refused"),

    /** No runtime in this build, or no model in memory to answer with. */
    NotPrepared("not-prepared"),

    /** The person pressed Stop. */
    Cancelled("cancelled"),

    /** The watchdog's clock ran out. */
    TimedOut("timeout"),

    /** The token or character budget ran out mid-answer, so the reply is cut off. */
    Truncated("truncated"),

    /** The loop detector fired: the tail of the reply repeats. */
    Looping("looping"),

    /** The model emitted nothing at all. */
    EmptyOutput("empty-output"),

    /** The model reasoned and never answered. */
    ReasoningOnly("reasoning-only"),

    /** The reply is longer than [AiTransformLimits.MaxOutputChars]. */
    OverLength("over-length"),

    /** Control characters, or chat-template or thinking markup, in the answer. */
    ForbiddenMarkup("forbidden-markup"),

    /** It is prose of a sensible length, but not a rewrite of this note. */
    ValidationFailed("validation-failed"),

    /** The engine reported a failure of its own. */
    EngineFailed("engine-failed"),

    /** Something threw that none of the above describes. */
    Unexpected("unexpected"),
    ;

    /** One sentence for the sheet. Never names a model internal. */
    fun explain(): String = when (this) {
        InputRefused -> "That note cannot be rewritten."
        NotPrepared -> "The offline model isn't loaded yet."
        Cancelled -> "Stopped."
        TimedOut -> "The model ran out of time before it finished."
        Truncated -> "The rewrite was cut off before it finished."
        Looping -> "The model started repeating itself."
        EmptyOutput -> "The model returned nothing."
        ReasoningOnly -> "The model thought about it but never wrote an answer."
        OverLength -> "The reply is far longer than any rewrite of this note."
        ForbiddenMarkup -> "The reply came back with markup in it instead of plain text."
        ValidationFailed -> "What came back isn't a rewrite of this note."
        EngineFailed -> "The model runtime failed."
        Unexpected -> "Something went wrong that Orbit doesn't have a name for."
    }
}

/**
 * The one line that makes a failure diagnosable, in counts only.
 *
 * Shown under the plain sentence on the sheet and recorded as the module's last
 * failure, so the next question after "it didn't work" has an answer without
 * anybody attaching a debugger.
 *
 * Deliberately contains no model text — not the answer, not the reasoning, not
 * the note. Lengths, a token count, a stop reason and two clocks.
 */
fun transformDiagnostic(
    task: AiTransformTask,
    failure: AiTransformFailure,
    inputChars: Int,
    report: AiOutputReport?,
    stopReason: AiStopReason?,
    tokenCount: Int = 0,
    elapsedMs: Long = 0L,
    firstTokenMs: Long = 0L,
): String = buildString {
    append("transform: ").append(failure.tag)
    append(" · task=").append(task.name)
    append(" · in ").append(inputChars)
    if (report != null) {
        append(" · out ").append(report.answerChars)
        append(" · reasoning ").append(report.reasoningChars)
        append(" · shape=").append(report.category.name)
    }
    append(" · ").append(tokenCount).append(" tok")
    if (stopReason != null) append(" · stop=").append(stopReason.name)
    if (elapsedMs > 0L) {
        append(" · ").append(elapsedMs).append("ms")
        if (firstTokenMs > 0L) append(" (prefill ").append(firstTokenMs).append("ms)")
    }
}

/**
 * Checks the note before spending a minute of CPU on it.
 *
 * Refuses rather than truncates, for the same reason the structured path does:
 * summarising the first four thousand characters of a longer note produces a
 * confident summary of part of it, and nothing on screen would say so.
 */
fun checkTransformInput(text: String): AiTransformRejection? {
    val trimmed = text.trim()
    return when {
        trimmed.isEmpty() -> AiTransformRejection.Empty
        trimmed.length < AiTransformLimits.MinInputChars -> AiTransformRejection.TooShort
        trimmed.length > AiTransformLimits.MaxInputChars -> AiTransformRejection.TooLong
        else -> null
    }
}

/** What came back from a transform. */
sealed interface AiTransformResult {

    /** Usable, and shown beside the original for the person to accept or not. */
    data class Suggested(val text: String) : AiTransformResult

    /**
     * Nothing worth showing.
     *
     * [cause] is which of the closed list of failures this was, [reasons] is
     * what the person reads, and [diagnostic] is the counts-only line that makes
     * it traceable. All three, always: a rejection that only carried prose is
     * what made the Transform flow undiagnosable on the device.
     */
    data class Rejected(
        val cause: AiTransformFailure,
        val reasons: List<String>,
        val diagnostic: String = "",
    ) : AiTransformResult
}

/**
 * Checks what came back.
 *
 * ## Deliberately not a quality judgement
 *
 * Nothing here can tell whether a summary is a good summary — that is what
 * showing it beside the original is for. What this catches is output that is
 * not a rewrite at all: empty, truncated mid-word by the token budget, a model
 * that answered the instruction instead of performing it, or a "summary"
 * longer than the note it summarised.
 *
 * @param original the text that was sent, for the comparisons that need it.
 */
fun validateTransform(
    raw: String,
    original: String,
    task: AiTransformTask,
): AiTransformResult {
    val reasons = mutableListOf<String>()

    // What the model did, counted independently of what Orbit will accept —
    // the same report the structured path uses, for the same reason: it is how
    // "returned nothing" and "never stopped thinking" tell themselves apart.
    val report = categoriseOutput(raw)

    fun reject(cause: AiTransformFailure, because: List<String> = listOf(cause.explain())) =
        AiTransformResult.Rejected(
            cause = cause,
            reasons = because,
            diagnostic = transformDiagnostic(
                task = task,
                failure = cause,
                inputChars = original.trim().length,
                report = report,
                stopReason = null,
            ),
        )

    // Reasoning is stripped the same way the structured path does it, because
    // the same model is on the other end and /no_think is still only a request.
    val text = AiParser.stripThinking(raw).trim().removeSurrounding("\"").trim()

    if (text.isEmpty()) {
        // The distinction that matters: nothing at all, or a full reasoning
        // block and no answer. The second one is a prompt problem, the first is
        // a runtime one, and the old message said neither.
        val cause = when (report.category) {
            AiOutputCategory.ThinkingOnlyClosed,
            AiOutputCategory.ThinkingUnfinished,
            -> AiTransformFailure.ReasoningOnly
            else -> AiTransformFailure.EmptyOutput
        }
        return reject(cause)
    }
    if (text.length > AiTransformLimits.MaxOutputChars) {
        return reject(AiTransformFailure.OverLength)
    }
    if (hasForbiddenMarkup(text)) {
        return reject(AiTransformFailure.ForbiddenMarkup)
    }

    // A model that starts writing JSON has fallen back to the structured
    // prompt's habits and is not rewriting anything.
    if (text.startsWith("{") && text.endsWith("}")) {
        reasons += "the model replied with JSON instead of prose"
    }

    // "Sure, here is the summary:" is the model answering rather than doing.
    // Only checked at the very start, and only for the exact openings a chat
    // model reaches for — a note may legitimately begin with almost anything.
    val opener = text.lowercase()
    for (lead in Preambles) {
        if (opener.startsWith(lead)) {
            reasons += "the model introduced its answer instead of giving it"
            break
        }
    }

    val cleanOriginal = original.trim()
    if (!task.shortensOnPurpose && text.length < cleanOriginal.length / 3) {
        reasons += "the reply is a third the length of the note, which is not a rewrite"
    }
    if (task == AiTransformTask.Summarise && text.length > cleanOriginal.length) {
        reasons += "the summary is longer than the note"
    }

    return if (reasons.isEmpty()) {
        AiTransformResult.Suggested(text)
    } else {
        reject(AiTransformFailure.ValidationFailed, reasons)
    }
}

/**
 * Markup that must never reach a note.
 *
 * Control characters would corrupt a note body, and a chat-template token is
 * the model having leaked its own scaffolding into the answer — Qwen3's
 * `<|im_start|>` family, or a `<think>` tag that survived stripping because it
 * was never closed. None of it is text a person wrote, and none of it should be
 * offered as a rewrite of text a person wrote.
 *
 * A tightening, not a loosening: every string this refuses was previously
 * accepted and could have been saved into a note with Replace.
 */
private fun hasForbiddenMarkup(text: String): Boolean {
    if (text.any { it.isISOControl() && it != '\n' && it != '\t' && it != '\r' }) return true
    return ForbiddenMarkers.any { text.contains(it, ignoreCase = true) }
}

private val ForbiddenMarkers = listOf(
    "<|im_start|>", "<|im_end|>", "<|endoftext|>",
    "<think>", "</think>",
)

/**
 * Openings that mean the model is talking about the task rather than doing it.
 *
 * Short and specific on purpose. A longer list would start matching notes that
 * happen to begin with an ordinary word.
 */
private val Preambles = listOf(
    "sure,", "sure!", "here is", "here's", "here you go",
    "certainly", "of course", "okay,", "ok,",
    "i've ", "i have ", "below is", "the summary", "summary:",
    "rewritten", "rewrite:",
)
