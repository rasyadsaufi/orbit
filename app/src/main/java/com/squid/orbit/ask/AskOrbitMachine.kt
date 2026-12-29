package com.squid.orbit.ask

import com.squid.orbit.feature.ai.domain.AiProposal

/**
 * Every state the global Ask Orbit sheet can be in, and the only ways between
 * them.
 *
 * ## What this machine deliberately does not have
 *
 * No `Previewing`. No `Saving`. No `Done`. Those states exist — four times
 * over — in `NotesAiMachine`, `MoneyAiMachine` and `GymAiMachine`, where they
 * belong, because previewing an expense means knowing about accounts and
 * categories and saving one means knowing what a ledger is.
 *
 * This machine's whole job is the step before all of that: take a sentence,
 * get one validated proposal, work out who owns it, and hand it over. Once it
 * reaches [AskOrbitState.Routed] it is finished, and the owning feature's own
 * host takes the proposal from there with its own machine, its own preview, its
 * own validation and its own save path.
 *
 * That is why there is no global Confirm and no global write. The guarantees
 * Phase 5 has to preserve — Cancel writes nothing, Confirm writes once, a
 * double tap writes once — are not reimplemented here. They are properties of
 * the four machines that already have tests for them, and routing into those
 * machines inherits every one.
 *
 * ## One inference
 *
 * [ask] produces exactly one [AskOrbitEffect.Interpret]. [routed] carries the
 * whole [AiProposal] — the validated action *and* the deterministic corrections
 * beside it — so the destination feature is given the answer rather than the
 * question. Nothing downstream re-reads the sentence.
 */
sealed interface AskOrbitState {

    /** Nothing asked yet. The sheet is open with an empty field. */
    data object Idle : AskOrbitState

    /** The runtime cannot answer. Carries what to tell the person. */
    data class Unavailable(val reason: AskOrbitUnavailable) : AskOrbitState

    /** Working. [prompt] is kept so Retry needs no re-typing. */
    data class Thinking(val prompt: String) : AskOrbitState

    /**
     * A validated proposal, and who owns it. The handoff point.
     *
     * The feature's host is mounted on this state and is handed [proposal].
     * Everything after this — the draft, the edits, Confirm, the write — is the
     * feature's, exactly as it is when the person opens that feature's own
     * sparkle.
     */
    data class Routed(
        val prompt: String,
        val proposal: AiProposal,
        val route: AskRoute,
    ) : AskOrbitState

    /** It did not work, or there was nothing to record. */
    data class Failed(
        val prompt: String,
        val reason: AskFailure,
        val reasons: List<String> = emptyList(),
        val diagnostic: String = "",
    ) : AskOrbitState
}

/** Why the global sheet cannot run at all. */
enum class AskOrbitUnavailable {
    /** No inference runtime in this build. */
    NoRuntime,

    /** The model has not been fetched. Offer the way to Offline AI — never fetch here. */
    ModelMissing,

    /** This phone cannot run it. */
    Unsupported,
}

/**
 * Why a request produced no preview.
 *
 * Each one has a different thing for the person to do, which is the reason they
 * are separate values rather than one sentence. "Orbit couldn't do that" was
 * the message that sent people back to the field to guess differently.
 */
enum class AskFailure {
    /**
     * The model understood the sentence and there was nothing to record.
     *
     * "hello", "apa khabar". Not a failure of the sentence, and not an excuse
     * to invent a note out of it.
     */
    NothingToRecord,

    /**
     * The sentence asked for two different things.
     *
     * The schema carries one action per request, so the honest answer is to say
     * so rather than to preview half of it. See [AskMultiAction].
     */
    TwoRequests,

    /** The model's reply did not survive the parser or the validator. */
    NotUnderstood,

    /** The runtime itself failed, timed out, or was stopped. */
    EngineFailed,

    /**
     * The sentence reads as a question, and the model read it as something to
     * record.
     *
     * Refused rather than saved, because the two failure modes are not equally
     * bad. Declining to record "berapa aku spend minyak bulan ni" costs one
     * rephrase; recording it silently puts a transaction in somebody's ledger
     * that they never made and will not go looking for.
     *
     * This is the prompt's ask-vs-record boundary enforced rather than hoped
     * for. It also catches §33's mixed sentence — "berapa aku spend bulan ni
     * dan log rm20 lunch" — from whichever side the model came down on.
     */
    QuestionNotRecorded,
}

/** What the machine wants the shell to do next. Returned, never performed here. */
sealed interface AskOrbitEffect {
    /** Run one structured generation for [prompt]. The only inference there is. */
    data class Interpret(val prompt: String) : AskOrbitEffect

    /** Stop whatever generation is running. */
    data object StopGenerating : AskOrbitEffect
}

/** A new state and the thing to do about it. */
data class AskOrbitStep(
    val state: AskOrbitState,
    val effect: AskOrbitEffect? = null,
)

object AskOrbitMachine {

    /**
     * Whether a readiness answer may still be applied to [state].
     *
     * ## The bug this exists to stop
     *
     * `checkReadiness` runs in a coroutine and `AiRepository.readiness` hops to
     * `Dispatchers.IO` to stat the model file. That is a real suspension, and
     * while it is suspended the sheet carries on living: the person types and
     * taps Ask, or a routed proposal is seeded straight into a preview. When
     * the readiness answer finally came back it was assigned unconditionally,
     * so whatever the sheet had reached was overwritten — almost always back
     * to `AskOrbitState.Idle`, which renders the empty Ask body with its
     * placeholder showing and the Ask button correctly disabled, because the
     * field really is empty.
     *
     * That looked exactly like "I typed a prompt and Ask is dead". The Ask
     * predicate was never the problem; the state underneath it was being thrown
     * away.
     *
     * ## The rule
     *
     * A readiness answer is about whether the sheet may offer to run at all, so
     * it may move the sheet between `AskOrbitState.Idle` and
     * `AskOrbitState.Unavailable` and nowhere else. It must never discard a
     * generation in flight, a draft a person is looking at, a save already
     * out, or a result.
     *
     * A late answer that is dropped is not lost information: if the model is
     * genuinely missing, the Ask the person just pressed fails on
     * `ensurePrepared` and the sheet says so in its own words.
     */
    fun readinessApplies(state: AskOrbitState): Boolean =
        state is AskOrbitState.Idle || state is AskOrbitState.Unavailable

    /** Pressing Ask. Refuses a blank prompt rather than spending a minute on it. */
    fun ask(state: AskOrbitState, prompt: String): AskOrbitStep {
        if (state is AskOrbitState.Unavailable) return AskOrbitStep(state)
        // Already working: a second Ask is a stray tap. Already routed: the
        // feature's sheet is in front of the person and owns what happens next.
        if (state is AskOrbitState.Thinking || state is AskOrbitState.Routed) {
            return AskOrbitStep(state)
        }
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return AskOrbitStep(state)

        return AskOrbitStep(
            AskOrbitState.Thinking(trimmed),
            AskOrbitEffect.Interpret(trimmed),
        )
    }

    /**
     * A validated proposal came back.
     *
     * Ignored unless the machine is still waiting for one — a result arriving
     * after Cancel belongs to a run nobody wants any more, and letting it route
     * would be a preview opening by itself.
     *
     * The two-requests check runs here rather than before the generation,
     * because it needs the action: a sentence with evidence of two domains that
     * the model read as one thing is the case worth refusing, and a sentence
     * Orbit misread as two would be a refusal nobody could work around.
     */
    fun routed(state: AskOrbitState, proposal: AiProposal): AskOrbitStep {
        val thinking = state as? AskOrbitState.Thinking ?: return AskOrbitStep(state)
        val route = AskOrbitRouter.routeFor(proposal.action)

        if (!route.owner.isRoutable) {
            return AskOrbitStep(
                AskOrbitState.Failed(
                    prompt = thinking.prompt,
                    reason = AskFailure.NothingToRecord,
                    diagnostic = "structured: action=${proposal.action.type.wire}",
                ),
            )
        }

        /*
         * A question must never become a write.
         *
         * Checked only in the Record direction: a routed *query* is already
         * the right answer to a question, and a record with no question word
         * in it is an ordinary entry. So this fires exactly when the two
         * disagree, which is either a misread or a sentence that asked and
         * told at once.
         */
        if (route.intent == AskIntent.Record &&
            AskMultiAction.looksLikeQuestion(thinking.prompt)
        ) {
            return AskOrbitStep(
                AskOrbitState.Failed(
                    prompt = thinking.prompt,
                    reason = AskFailure.QuestionNotRecorded,
                    diagnostic = "read as ${proposal.action.type.wire}, " +
                        "but the sentence asks a question",
                ),
            )
        }

        if (AskMultiAction.looksLikeTwoRequests(thinking.prompt)) {
            return AskOrbitStep(
                AskOrbitState.Failed(
                    prompt = thinking.prompt,
                    reason = AskFailure.TwoRequests,
                    diagnostic = "routed to ${route.owner.name}, but the sentence names " +
                        AskMultiAction.domainsIn(thinking.prompt)
                            .joinToString(", ") { it.name },
                ),
            )
        }

        return AskOrbitStep(AskOrbitState.Routed(thinking.prompt, proposal, route))
    }

    /** The model's reply did not survive the parser or the validator. */
    fun notUnderstood(
        state: AskOrbitState,
        reasons: List<String>,
        diagnostic: String = "",
    ): AskOrbitStep = failed(state, AskFailure.NotUnderstood, reasons, diagnostic)

    /** The runtime failed, timed out, or could not be prepared. */
    fun engineFailed(
        state: AskOrbitState,
        reasons: List<String>,
        diagnostic: String = "",
    ): AskOrbitStep = failed(state, AskFailure.EngineFailed, reasons, diagnostic)

    private fun failed(
        state: AskOrbitState,
        reason: AskFailure,
        reasons: List<String>,
        diagnostic: String,
    ): AskOrbitStep {
        val prompt = when (state) {
            is AskOrbitState.Thinking -> state.prompt
            is AskOrbitState.Failed -> state.prompt
            else -> ""
        }
        return AskOrbitStep(AskOrbitState.Failed(prompt, reason, reasons, diagnostic))
    }

    /**
     * Cancel, from anywhere.
     *
     * Always lands on [AskOrbitState.Idle], and the only effect it can produce
     * is stopping a generation. There is no "undo the save" branch because this
     * machine cannot save: from [AskOrbitState.Routed] the thing in front of the
     * person belongs to a feature, and cancelling there is that feature's
     * `cancel` — which its own tests already prove writes nothing.
     */
    fun cancel(state: AskOrbitState): AskOrbitStep = when (state) {
        is AskOrbitState.Thinking -> AskOrbitStep(AskOrbitState.Idle, AskOrbitEffect.StopGenerating)
        is AskOrbitState.Unavailable -> AskOrbitStep(state)
        else -> AskOrbitStep(AskOrbitState.Idle)
    }

    /** Retry, after a failure. The prompt is already here. */
    fun retry(state: AskOrbitState): AskOrbitStep {
        val failed = state as? AskOrbitState.Failed ?: return AskOrbitStep(state)
        if (failed.prompt.isBlank()) return AskOrbitStep(AskOrbitState.Idle)
        return AskOrbitStep(
            AskOrbitState.Thinking(failed.prompt),
            AskOrbitEffect.Interpret(failed.prompt),
        )
    }
}

/** The one line the sheet shows when it cannot run. */
fun AskOrbitUnavailable.explain(): String = when (this) {
    AskOrbitUnavailable.NoRuntime ->
        "This build of Orbit has no on-device model runtime."
    AskOrbitUnavailable.ModelMissing ->
        "Ask Orbit needs the offline model. Set it up in Offline AI."
    AskOrbitUnavailable.Unsupported ->
        "This phone can't run the offline model."
}

/** Whether the sheet should offer a way through to Offline AI. */
val AskOrbitUnavailable.offersSetup: Boolean
    get() = this == AskOrbitUnavailable.ModelMissing

/** The headline for a failure. */
fun AskFailure.headline(): String = when (this) {
    AskFailure.NothingToRecord -> "Orbit couldn't find an action in that"
    AskFailure.TwoRequests -> "That looks like two things"
    AskFailure.NotUnderstood -> "Orbit couldn't read that"
    AskFailure.EngineFailed -> "That didn't work"
    AskFailure.QuestionNotRecorded -> "That reads as a question"
}

/** The line under the headline. */
fun AskFailure.explain(): String = when (this) {
    AskFailure.NothingToRecord ->
        // Stale after Phase 6 until this line changed: it described a feature
        // that could only write, and sent anybody who asked a question away
        // believing questions were not a thing Ask Orbit did.
        "Ask Orbit can record things or answer questions about your money, " +
            "notes, plans, workouts and food."
    AskFailure.TwoRequests ->
        "Orbit found more than one thing to record. Add them one at a time."
    AskFailure.NotUnderstood ->
        "Try saying it more plainly, with the amount or the numbers in it."
    AskFailure.EngineFailed ->
        "The model didn't finish. Try again."
    AskFailure.QuestionNotRecorded ->
        "Orbit read it as something to record, so it saved nothing. Ask about " +
            "one thing at a time, or leave the question words out to record it."
}

/** Whether offering Retry makes sense for this failure. */
val AskFailure.offersRetry: Boolean
    get() = this != AskFailure.TwoRequests && this != AskFailure.QuestionNotRecorded
