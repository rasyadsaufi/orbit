package com.squid.orbit.feature.ai.domain

import androidx.compose.runtime.Immutable

/**
 * The rules that stop a small local model from talking forever.
 *
 * ## The problem this file exists for
 *
 * A 1.7B model asked an open question will, reliably and without any malice,
 * invent things and then repeat them. The probe produced varieties of chicken
 * that do not exist and then said "Buncis" over and over until something
 * stopped it. That is not a bug to be fixed in the model; it is the normal
 * behaviour of a small model given too much rope.
 *
 * So the rope is short, and it is held here rather than in the prompt. A prompt
 * is a request. A token budget, a length cap, a loop detector and a clock are
 * not requests — they are the same answer every time, they are testable off the
 * device, and they work on a model that has stopped listening.
 *
 * ## The single most effective rule
 *
 * For structured output: **stop the instant the JSON object closes.** Not when
 * the model decides it is finished, not at the token limit — at the closing
 * brace. Everything a well-behaved model would say after that is nothing, and
 * everything a badly-behaved one would say after that is the rambling. One rule
 * removes the entire failure mode.
 */

/** What Orbit is asking the model to do, which decides every limit below. */
enum class AiMode {
    /**
     * Free text, for the playground only.
     *
     * This mode never produces an action. It exists so a person can see what
     * the model is actually like before trusting it with anything.
     */
    Chat,

    /**
     * One JSON object describing a proposed action, and nothing else.
     *
     * The only mode that will ever feed `AiParser` and `AiValidator`.
     */
    Structured,

    /**
     * Rewriting text the person already wrote: a summary, a tidy-up, a change
     * of tone.
     *
     * Prose in, prose out. It never produces an action, never reaches the
     * strict JSON parser, and never writes anything — what it produces is a
     * suggestion shown beside the original. See `AiTransform`.
     */
    Transform,
}

/**
 * Every number that bounds a generation.
 *
 * Constants rather than settings. A person cannot be expected to know what
 * `temperature` should be, and a person who *can* set it can set it wrong in a
 * way that surfaces as the app inventing a transaction.
 */
object AiLimits {

    /** Longest thing a person may send. Beyond this the request is refused, not truncated. */
    const val MaxPromptChars: Int = 1_500

    /**
     * Structured replies are tiny by construction.
     *
     * The largest legitimate proposal this app produces is well under 100
     * tokens. 220 is generous enough that a correct answer is never cut off and
     * tight enough that a wrong one stops quickly.
     */
    const val StructuredMaxTokens: Int = 220
    const val StructuredMaxChars: Int = 900

    const val ChatMaxTokens: Int = 400
    const val ChatMaxChars: Int = 2_000

    /**
     * A rewrite can be longer than its source — "more professional" expands a
     * terse note — so this is generous, and `AiTransformLimits.MaxOutputChars`
     * is the real ceiling on what is accepted.
     */
    const val TransformMaxTokens: Int = 900
    const val TransformMaxChars: Int = 6_000

    /**
     * Near-greedy for structured output.
     *
     * Not zero. Exactly-zero sampling makes some models loop harder, not less —
     * a degenerate token becomes the certain next token forever. 0.1 keeps the
     * output effectively deterministic while leaving an escape hatch.
     *
     * This is now actually delivered to the sampler. It previously was not: the
     * native binding compiled one temperature in for every mode, so structured
     * extraction ran at the chat setting. Filling in a schema at 0.3 is asking a
     * model to be a little bit creative about somebody's money.
     */
    const val StructuredTemperature: Float = 0.1f

    /** Looser for chat, because chat is for judging the model, not for acting on. */
    const val ChatTemperature: Float = 0.6f

    /**
     * Between the two, for rewriting.
     *
     * Near-greedy sampling makes a rewrite read like the original with a few
     * words swapped, which is not a rewrite; chat's 0.6 invents facts, which in
     * a summary of somebody's own note is the one thing that must not happen.
     */
    const val TransformTemperature: Float = 0.3f

    /** The sampler temperature for a mode. Bound when the model loads. */
    fun temperatureFor(mode: AiMode): Float = when (mode) {
        AiMode.Structured -> StructuredTemperature
        AiMode.Transform -> TransformTemperature
        AiMode.Chat -> ChatTemperature
    }

    /**
     * Whether the model may reason out loud, by mode.
     *
     * ## Why this is not one global answer
     *
     * Structured mode is a parser. Reasoning there is pure cost: it is never
     * shown, never parsed, and it is what broke this feature — two of the three
     * test sentences spent all 220 tokens deliberating and never reached an
     * answer. Off.
     *
     * Chat mode exists so a person can find out what this model is actually
     * like before trusting it with anything. Suppressing the reasoning would
     * make it look better than it is, which defeats the only purpose that mode
     * has. On.
     *
     * This is a real product difference rather than a tuning constant, which is
     * why it is a named function with this comment attached rather than a
     * boolean passed at the call site.
     */
    fun thinkingFor(mode: AiMode): Boolean = when (mode) {
        AiMode.Structured -> false
        // Rewriting is a parser task too, in the sense that matters here: the
        // answer is the output, not the deliberation, and 200 tokens of
        // thinking on a phone buys a summary nothing.
        AiMode.Transform -> false
        AiMode.Chat -> true
    }

    // --- the clocks ----------------------------------------------------
    //
    // ## What went wrong with having only one
    //
    // There used to be a single 120-second budget, started when the guard was
    // built — which is before the engine has been asked for anything, so it
    // covered evaluating the system prompt as well as generating the answer.
    //
    // On the emulator the 582-token system prompt took about 150 seconds to
    // evaluate. The model then produced `{"` — a correct start — and the first
    // token to reach the guard was the one that discovered the budget had been
    // gone for half a minute. The run was killed for being slow at a step that
    // had already finished, and the diagnostics reported 151 seconds for a
    // generation of one token.
    //
    // A watchdog that cannot fire during the slow part, and then fires because
    // of it, is measuring the wrong thing. So there are three clocks now, each
    // guarding something a single number could not.
    //
    // ## They are all sampled at token boundaries
    //
    // Stated plainly because it is a real limit, not an oversight: prompt
    // evaluation is one blocking native call with no progress callback, so
    // nothing in this process can interrupt it. Every check below runs when a
    // token arrives. [TotalBudgetMs] is therefore not "stop at ten minutes" but
    // "if the first token arrives and ten minutes have gone, stop" — which is
    // the most an in-process guard can honestly promise.

    /**
     * How long generation may take, measured from the **first token**.
     *
     * This is the one that means what the old single budget was trying to
     * mean: once the model is actually producing output, it has two minutes to
     * finish. Prompt evaluation is not its business.
     */
    const val GenerationTimeoutMs: Long = 120_000L

    /**
     * The longest gap between two tokens before the model is called hung.
     *
     * A model that is still producing a token a second is working, however
     * slowly; one that has produced nothing for a minute is not. This catches a
     * genuine stall far faster than a total budget can, and without punishing a
     * device that is merely slow.
     */
    const val StallTimeoutMs: Long = 60_000L

    /**
     * The outermost ceiling, prompt evaluation included.
     *
     * Deliberately generous: it exists so that a pathological run cannot sit
     * there forever, not to express an opinion about how fast a phone ought to
     * be. The emulator's 150-second prefill is a legitimate run under this, and
     * should be — it produced a correct answer.
     */
    const val TotalBudgetMs: Long = 600_000L

    // --- loop detection ------------------------------------------------

    /** Shortest repeating unit worth calling a loop. Below this, ordinary text repeats. */
    const val LoopMinUnit: Int = 3

    /** Longest repeating unit searched for. A whole repeated sentence is caught by this. */
    const val LoopMaxUnit: Int = 60

    /** How many back-to-back copies of a unit constitute a loop. */
    const val LoopRepeats: Int = 4
}

/** One generation, fully specified. Built through the factories, never by hand. */
@Immutable
data class AiGenerationRequest(
    val prompt: String,
    val mode: AiMode,
    val maxTokens: Int,
    val maxChars: Int,
    val temperature: Float,
    /** Generation's own budget, measured from the first token. */
    val generationTimeoutMs: Long = AiLimits.GenerationTimeoutMs,
    /** Longest silence between two tokens before the model is called hung. */
    val stallTimeoutMs: Long = AiLimits.StallTimeoutMs,
    /** The outermost ceiling, prompt evaluation included. */
    val totalBudgetMs: Long = AiLimits.TotalBudgetMs,
) {
    companion object {
        fun structured(prompt: String): AiGenerationRequest = AiGenerationRequest(
            prompt = prompt,
            mode = AiMode.Structured,
            maxTokens = AiLimits.StructuredMaxTokens,
            maxChars = AiLimits.StructuredMaxChars,
            temperature = AiLimits.StructuredTemperature,
        )

        fun transform(prompt: String): AiGenerationRequest = AiGenerationRequest(
            prompt = prompt,
            mode = AiMode.Transform,
            maxTokens = AiLimits.TransformMaxTokens,
            maxChars = AiLimits.TransformMaxChars,
            temperature = AiLimits.TransformTemperature,
        )

        fun chat(prompt: String): AiGenerationRequest = AiGenerationRequest(
            prompt = prompt,
            mode = AiMode.Chat,
            maxTokens = AiLimits.ChatMaxTokens,
            maxChars = AiLimits.ChatMaxChars,
            temperature = AiLimits.ChatTemperature,
        )
    }
}

/**
 * Why a generation ended.
 *
 * Kept and shown in the playground's diagnostics, because "the model stopped
 * because it was looping" and "the model finished" are completely different
 * facts about how much to trust what came out.
 */
enum class AiStopReason {
    /** The model emitted its end-of-turn token. The only fully clean ending. */
    EndOfTurn,

    /** Structured mode: the JSON object closed. Also clean, and much more common. */
    JsonComplete,

    /** Hit the token budget. The output is probably truncated. */
    TokenLimit,

    /** Hit the character budget. Same, by a different route. */
    LengthLimit,

    /** The loop detector fired. The tail of the output is garbage. */
    Loop,

    /** The clock ran out. */
    Timeout,

    /** The person pressed Stop. */
    Cancelled,

    /** The engine failed. See the message on the result. */
    Failed,
}

/** Whether output that ended this way is worth trying to parse at all. */
val AiStopReason.isUsable: Boolean
    get() = this == AiStopReason.EndOfTurn || this == AiStopReason.JsonComplete

/**
 * The finished generation, with its time broken into the parts that differ.
 *
 * A single "took 151 seconds" hid the entire problem: almost all of it was the
 * model reading a 582-token prompt, and none of it was the model writing. Those
 * two numbers move for completely different reasons — prompt evaluation scales
 * with how long the prompt is, generation with how many tokens come out — and
 * added together they describe neither.
 */
@Immutable
data class AiGenerationResult(
    val text: String,
    val stopReason: AiStopReason,
    val tokenCount: Int,
    /** Everything, from the request leaving the repository to the last token. */
    val elapsedMs: Long,
    /**
     * From the request starting to the first token arriving.
     *
     * Reading the prompt, almost entirely: the system prompt and the user turn
     * are evaluated before a single token is sampled.
     */
    val firstTokenMs: Long = 0L,
    val failure: String? = null,
) {
    /**
     * From the first token to the last. Zero when nothing was generated.
     *
     * Not `elapsedMs - firstTokenMs` as a convenience — it *is* that, but
     * naming it is the point: this is the only interval over which a tokens
     * per second figure means anything.
     */
    val generationMs: Long get() = (elapsedMs - firstTokenMs).coerceAtLeast(0L)

    /**
     * Generation throughput, or null when there is nothing to divide.
     *
     * Measured over [generationMs] only. Dividing by the total would charge
     * generation for the time spent reading the prompt and report 0.0 tokens a
     * second for a model that was working fine — which is exactly what it did.
     */
    val tokensPerSecond: Double?
        get() = if (generationMs <= 0L || tokenCount <= 0) null
        else tokenCount * 1000.0 / generationMs
}

/**
 * Accumulates tokens and says when to stop.
 *
 * Fed one token at a time by whatever is draining the engine's stream. Holds no
 * Android type and no coroutine, so the entire stopping policy is exercised in
 * ordinary unit tests with a fake clock — which is the only way this could be
 * trusted, since the behaviour it guards against only shows up on a real model
 * on a real phone.
 *
 * Not thread-safe, and does not need to be: the engine serialises generation
 * onto one thread and there is exactly one guard per generation.
 *
 * @param clock injected so timeout behaviour is testable without waiting.
 */
class RambleGuard(
    private val request: AiGenerationRequest,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val buffer = StringBuilder()
    private val startedAt: Long = clock()

    /**
     * Used as a *detector*, not a filter: the guard keeps the raw text (the
     * parser needs it), but counts braces only in what this reports as visible.
     *
     * Without it, a model that reasons out loud about a candidate object —
     * "maybe {"action":"add_income"}? no, they spent it" — would balance its
     * braces inside the reasoning and the guard would call the generation
     * finished before the real answer had started. The output would then
     * contain a think block and nothing else, and the parser would report, with
     * complete accuracy and no use whatsoever, that the model did not answer
     * with JSON.
     */
    private val thinking = ThinkingFilter()

    private var tokens: Int = 0

    /**
     * When the first token arrived, and when the most recent one did.
     *
     * Everything before [firstTokenAt] is the model reading the prompt, which
     * is a single uninterruptible native call. Separating it is what stops a
     * slow read from being reported as slow writing — and what makes a tokens
     * per second figure mean anything.
     */
    private var firstTokenAt: Long = 0L
    private var lastTokenAt: Long = 0L

    // JSON brace tracking, string- and escape-aware.
    private var depth: Int = 0
    private var everOpened: Boolean = false
    private var inString: Boolean = false
    private var escaped: Boolean = false

    /** Everything accepted so far, including the token that triggered a stop. */
    val text: String get() = buffer.toString()

    val tokenCount: Int get() = tokens

    val elapsedMs: Long get() = clock() - startedAt

    /** How long the prompt took to read: start to the first token. Zero until it arrives. */
    val firstTokenMs: Long get() = if (firstTokenAt == 0L) 0L else firstTokenAt - startedAt

    /** How long generation has been running. Zero until the first token. */
    val generationMs: Long get() = if (firstTokenAt == 0L) 0L else clock() - firstTokenAt

    /** Silence since the last token. Zero until the first one. */
    private val sinceLastTokenMs: Long get() = if (lastTokenAt == 0L) 0L else clock() - lastTokenAt

    /**
     * Takes one token.
     *
     * @return the reason to stop, or null to keep going. The token is always
     *   appended first, so the text of a stopped generation includes whatever
     *   closed it — a truncated JSON object is more diagnosable than one that is
     *   missing its final brace for reasons nobody can see.
     */
    fun accept(token: String): AiStopReason? {
        val now = clock()
        // The gap *before* this token, measured before the arrival is recorded.
        val stalled = lastTokenAt != 0L && now - lastTokenAt >= request.stallTimeoutMs
        if (firstTokenAt == 0L) firstTokenAt = now
        lastTokenAt = now

        tokens++
        buffer.append(token)

        if (request.mode == AiMode.Structured) {
            // Only the part that is not reasoning. A few characters may be held
            // back while a tag is still ambiguous, which delays the stop by one
            // token at most.
            scanForJsonEnd(thinking.accept(token))
            if (everOpened && depth == 0) return AiStopReason.JsonComplete
        }

        if (tokens >= request.maxTokens) return AiStopReason.TokenLimit
        if (buffer.length >= request.maxChars) return AiStopReason.LengthLimit
        if (isLooping()) return AiStopReason.Loop

        // The clocks, in the order of how specific a problem each one names.
        // A stall is a hung model; an over-long generation is a rambling one;
        // the total budget is the backstop that catches whatever neither did.
        if (stalled) return AiStopReason.Timeout
        if (generationMs >= request.generationTimeoutMs) return AiStopReason.Timeout
        if (elapsedMs >= request.totalBudgetMs) return AiStopReason.Timeout

        return null
    }

    /** Characters of reasoning seen so far. Diagnostics only; never the content. */
    val reasoningChars: Int get() = thinking.suppressedChars

    /** Builds the result for a stream that ended on its own. */
    fun finish(reason: AiStopReason = AiStopReason.EndOfTurn): AiGenerationResult =
        AiGenerationResult(
            text = buffer.toString(),
            stopReason = reason,
            tokenCount = tokens,
            elapsedMs = elapsedMs,
            firstTokenMs = firstTokenMs,
        )

    // ------------------------------------------------------------------

    /**
     * Tracks `{` and `}` while ignoring both of them inside string literals.
     *
     * Without the string awareness, a perfectly valid description of
     * `"the {weird} shop"` would close the object early and hand a truncated
     * fragment to the parser. The escape flag exists for `"\\"` immediately
     * before a quote, which would otherwise be read as the string continuing.
     */
    private fun scanForJsonEnd(token: String) {
        for (c in token) {
            if (escaped) { escaped = false; continue }
            when {
                c == '\\' && inString -> escaped = true
                c == '"' -> inString = !inString
                inString -> Unit
                c == '{' -> { depth++; everOpened = true }
                c == '}' -> if (depth > 0) depth--
            }
        }
    }

    /**
     * Whether the tail of the output is the same short block over and over.
     *
     * Looks only at the end of the buffer, and only for units up to
     * [AiLimits.LoopMaxUnit] characters, so the cost per token is a few thousand
     * character comparisons — nothing next to generating the token itself.
     *
     * Starts from the shortest unit so that a single character repeating is
     * caught as a single character repeating, rather than as a longer block that
     * happens to contain it.
     */
    private fun isLooping(): Boolean {
        val n = buffer.length
        for (unit in AiLimits.LoopMinUnit..AiLimits.LoopMaxUnit) {
            val span = unit * AiLimits.LoopRepeats
            if (span > n) break
            var identical = true
            // Compare each of the trailing copies against the last one.
            outer@ for (copy in 1 until AiLimits.LoopRepeats) {
                for (i in 0 until unit) {
                    val a = buffer[n - unit + i]
                    val b = buffer[n - unit - copy * unit + i]
                    if (a != b) { identical = false; break@outer }
                }
            }
            if (identical) return true
        }
        return false
    }
}
