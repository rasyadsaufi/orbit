package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiIntent
import com.squid.orbit.feature.ai.domain.AiTransformTask

/**
 * Every state the Ask Orbit sheet can be in, and the only ways between them.
 *
 * ## Why this is a reducer and not just fields on a ViewModel
 *
 * Because the behaviour worth testing is the transitions, and a ViewModel needs
 * a coroutine scope, a repository and a model to exist at all. Pulling the state
 * out as a value with pure functions over it means "pressing Confirm twice saves
 * once" is a unit test rather than something somebody has to remember to try on
 * a phone.
 *
 * The ViewModel is then a thin shell: it runs the inference, hands the result
 * here, and calls the save when this says to.
 *
 * ## Saving happens once
 *
 * [NotesAiState.Saving] exists for exactly that reason. Confirm moves the state
 * out of `Previewing`, and [confirm] returns null for anything that is not a
 * confirmable preview — so a second tap, a double tap, or a tap arriving while
 * the first save is still in flight produces no second plan.
 */
sealed interface NotesAiState {

    /** Nothing asked yet. The sheet is open with an empty field. */
    data object Idle : NotesAiState

    /** The runtime cannot answer. Carries what to tell the person. */
    data class Unavailable(val reason: NotesAiUnavailable) : NotesAiState

    /**
     * Working. [prompt] is kept so Retry does not need the field re-typed, and
     * so Cancel can put it back.
     *
     * [task] is set when this is a rewrite of the note the sheet was opened on,
     * and null for a structured request. It is what makes Retry able to repeat
     * the *same* request: without it, retrying a rewrite re-ran the task's label
     * ("Summary") through the structured parser, which answered that there is
     * no action in the word Summary and produced a generic failure. Every retry
     * after a note rewrite landed in the structured path by construction.
     */
    data class Thinking(
        val prompt: String,
        val task: AiTransformTask? = null,
    ) : NotesAiState

    /** A draft on screen, waiting for the person. */
    data class Previewing(
        val prompt: String,
        val draft: NotesAiDraft,
    ) : NotesAiState {
        val problems: List<String> get() = draft.problems()
        val canConfirm: Boolean get() = draft.canConfirm
    }

    /** A save is in flight. Nothing else may start one. */
    data class Saving(val draft: NotesAiDraft) : NotesAiState

    /** It worked. [message] is the one line the screen shows. */
    data class Done(val message: String) : NotesAiState

    /**
     * It did not work. [prompt] survives so Retry is one tap.
     *
     * [diagnostic] is the counts-only line behind the sentence — which failure,
     * how long, how many tokens. Empty for failures that have nothing to say
     * beyond the sentence. It exists because "Orbit couldn't do that" is true
     * and unactionable, and a person reporting a bug needs to be able to read
     * the cause off the screen.
     */
    data class Failed(
        val prompt: String,
        val reasons: List<String>,
        val diagnostic: String = "",
        /** Set when the run that failed was a rewrite. See [Thinking.task]. */
        val task: AiTransformTask? = null,
    ) : NotesAiState {
        /** Whether Retry would repeat a rewrite rather than a structured ask. */
        val retriesRewrite: Boolean get() = task != null
    }
}

/** Why Ask Orbit cannot run at all. Distinct states, distinct things to do. */
enum class NotesAiUnavailable {
    /** No inference runtime in this build. Nothing to offer. */
    NoRuntime,

    /** The model has not been fetched. Offer the way to Offline AI — never fetch it here. */
    ModelMissing,

    /** This phone cannot run it. */
    Unsupported,
}

/** What the machine wants the shell to do next. Returned, never performed here. */
sealed interface NotesAiEffect {
    /** Run a structured generation for [prompt]. */
    data class Interpret(val prompt: String) : NotesAiEffect

    /**
     * Rewrite the note in front of the person with [task].
     *
     * A separate effect from [Interpret] because it is a separate mode with a
     * separate system prompt, and because the difference has to be visible in
     * the reducer: before this existed, every Ask became a structured
     * generation and there was no path from the sheet to `AiMode.Transform` at
     * all. The note itself is not carried here — the shell holds it, so this
     * stays data about intent rather than a copy of somebody's note travelling
     * through the state machine.
     */
    data class Transform(val task: AiTransformTask) : NotesAiEffect

    /** Stop whatever generation is running. */
    data object StopGenerating : NotesAiEffect

    /** Perform [save]. The only effect that touches the database. */
    data class Save(val save: NotesAiSave) : NotesAiEffect
}

/** A new state and the thing to do about it. */
data class NotesAiStep(
    val state: NotesAiState,
    val effect: NotesAiEffect? = null,
)

object NotesAiMachine {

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
     * to `NotesAiState.Idle`, which renders the empty Ask body with its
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
     * it may move the sheet between `NotesAiState.Idle` and
     * `NotesAiState.Unavailable` and nowhere else. It must never discard a
     * generation in flight, a draft a person is looking at, a save already
     * out, or a result.
     *
     * A late answer that is dropped is not lost information: if the model is
     * genuinely missing, the Ask the person just pressed fails on
     * `ensurePrepared` and the sheet says so in its own words.
     */
    fun readinessApplies(state: NotesAiState): Boolean =
        state is NotesAiState.Idle || state is NotesAiState.Unavailable

    /**
     * Pressing Ask. Refuses a blank prompt rather than spending a minute on it.
     *
     * [hasNote] says whether there is a note on the other side of this sheet.
     * When there is, a prompt that asks for a rewrite — "ringkaskan note ni" —
     * is routed to [NotesAiEffect.Transform] rather than to the structured
     * parser. Without a note there is nothing to rewrite, so the same words go
     * to the structured path and get the same honest answer as before.
     *
     * The routing is `AiIntent.transformTaskIn`, which is a cue table and not a
     * model: the person typed "ringkaskan", and Orbit does not need to ask
     * anything what that means.
     */
    fun ask(state: NotesAiState, prompt: String, hasNote: Boolean = false): NotesAiStep {
        if (state is NotesAiState.Unavailable) return NotesAiStep(state)
        // Already working, or already saving: a second Ask is a stray tap.
        if (state is NotesAiState.Thinking || state is NotesAiState.Saving) {
            return NotesAiStep(state)
        }
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return NotesAiStep(state)

        val rewrite = if (hasNote) AiIntent.transformTaskIn(trimmed) else null
        if (rewrite != null) {
            return NotesAiStep(
                NotesAiState.Thinking(trimmed, rewrite),
                NotesAiEffect.Transform(rewrite),
            )
        }

        return NotesAiStep(
            NotesAiState.Thinking(trimmed),
            NotesAiEffect.Interpret(trimmed),
        )
    }

    /**
     * Tapping one of the note's rewrite buttons.
     *
     * The same destination as a typed cue, reached without having to guess the
     * words. Both go through the reducer so there is one answer to "what state
     * is the sheet in while a rewrite is running".
     */
    fun transformRequested(state: NotesAiState, task: AiTransformTask): NotesAiStep {
        if (state is NotesAiState.Unavailable) return NotesAiStep(state)
        if (state is NotesAiState.Thinking || state is NotesAiState.Saving) {
            return NotesAiStep(state)
        }
        return NotesAiStep(
            NotesAiState.Thinking(task.label, task),
            NotesAiEffect.Transform(task),
        )
    }

    /**
     * A proposal came back.
     *
     * Ignored unless the machine is still waiting for one — a result arriving
     * after Cancel belongs to a run nobody wants any more, and letting it open
     * a preview would be the sheet reopening by itself.
     */
    fun proposed(state: NotesAiState, draft: NotesAiDraft?): NotesAiStep {
        val thinking = state as? NotesAiState.Thinking ?: return NotesAiStep(state)
        if (draft == null) {
            return NotesAiStep(
                NotesAiState.Failed(
                    thinking.prompt,
                    listOf("Orbit couldn't safely create this yet."),
                    task = thinking.task,
                ),
            )
        }
        return NotesAiStep(NotesAiState.Previewing(thinking.prompt, draft))
    }

    /**
     * A validated structured proposal came back.
     *
     * Takes the action rather than the draft so that a proposal Notes cannot
     * save says *what it was*. "Orbit couldn't safely create this yet" was the
     * message for every one of them — a model that found nothing to record, a
     * Money entry, a Gym entry — and it is the sentence that sent people back
     * to the text field to guess differently.
     */
    fun interpreted(state: NotesAiState, action: AiAction): NotesAiStep {
        val thinking = state as? NotesAiState.Thinking ?: return NotesAiStep(state)
        val draft = draftFrom(action)
        if (draft != null) return NotesAiStep(NotesAiState.Previewing(thinking.prompt, draft))
        return NotesAiStep(
            NotesAiState.Failed(
                prompt = thinking.prompt,
                reasons = whyNothingToSave(action),
                diagnostic = "structured: action=${action.type.wire}",
                task = thinking.task,
            ),
        )
    }

    /**
     * Why a legal proposal is not something this sheet can save.
     *
     * Each one names the thing that came back, because the useful next step
     * differs: a Money entry belongs in Money, and "nothing to record" means
     * the sentence was not a request to create anything — which is the right
     * answer for "ringkaskan note ni" typed at the channel level, where there
     * is no note attached to rewrite.
     */
    private fun whyNothingToSave(action: AiAction): List<String> = when (action) {
        AiAction.None -> listOf(
            "Orbit didn't find anything to save in that.",
            "To summarise or rewrite a note, open the note and use Ask Orbit on it.",
        )

        is AiAction.AddExpense, is AiAction.AddIncome -> listOf(
            "That reads as a Money entry, which Ask Orbit cannot save yet.",
            "Add it in Money instead.",
        )

        is AiAction.AddWorkoutSet -> listOf(
            "That reads as a Gym entry, which Ask Orbit cannot save yet.",
            "Add it in Gym instead.",
        )

        is AiAction.AddFoodLog -> listOf(
            "That reads as something you ate, which Ask Orbit cannot save yet.",
            "Log it in Gym → Nutrition instead.",
        )

        // A question reaching the *writing* sheet. Notes' own Ask Orbit
        // creates and rewrites; global Ask Orbit is where questions go.
        is AiAction.QueryMoney,
        is AiAction.QueryNotes,
        is AiAction.QueryGym,
        is AiAction.QueryNutrition,
        -> listOf(
            "That reads as a question, not something to save.",
            "Ask Orbit from Home can answer questions about your data.",
        )

        // Everything else has a draft, so this is unreachable — named rather
        // than defaulted so a tenth action without one says so here.
        is AiAction.AddNote,
        is AiAction.AddEvent,
        is AiAction.AddBringList,
        is AiAction.AddChecklist,
        is AiAction.SuggestItems,
        -> listOf("Orbit couldn't turn that into something to save.")
    }

    /** Generation failed, timed out or produced something unusable. */
    fun failed(
        state: NotesAiState,
        reasons: List<String>,
        diagnostic: String = "",
    ): NotesAiStep {
        val prompt = when (state) {
            is NotesAiState.Thinking -> state.prompt
            is NotesAiState.Failed -> state.prompt
            else -> ""
        }
        // Which kind of run failed survives the failure, so that Retry repeats
        // it instead of quietly becoming a structured ask.
        val task = when (state) {
            is NotesAiState.Thinking -> state.task
            is NotesAiState.Failed -> state.task
            else -> null
        }
        return NotesAiStep(NotesAiState.Failed(prompt, reasons, diagnostic, task))
    }

    /**
     * An edit in the preview.
     *
     * Takes the whole new draft rather than a field, because the edit functions
     * live on the draft types and each returns a new one. Nothing is validated
     * here: [NotesAiState.Previewing] asks the draft every time it is read, so
     * a draft that an edit made invalid disables Confirm on the same frame.
     */
    fun edited(state: NotesAiState, draft: NotesAiDraft): NotesAiStep {
        val previewing = state as? NotesAiState.Previewing ?: return NotesAiStep(state)
        return NotesAiStep(previewing.copy(draft = draft))
    }

    /**
     * Confirm.
     *
     * Returns a save effect exactly once. Anything that is not a confirmable
     * preview — a second tap, a tap while saving, an invalid draft — moves
     * nothing and asks for nothing.
     */
    fun confirm(state: NotesAiState, channelId: Long?): NotesAiStep {
        val previewing = state as? NotesAiState.Previewing ?: return NotesAiStep(state)
        if (!previewing.canConfirm) return NotesAiStep(state)

        return when (val plan = NotesAiBridge.plan(previewing.draft, channelId)) {
            is NotesAiPlan.Ready -> NotesAiStep(
                NotesAiState.Saving(previewing.draft),
                NotesAiEffect.Save(plan.save),
            )
            is NotesAiPlan.Refused -> NotesAiStep(
                NotesAiState.Previewing(previewing.prompt, previewing.draft),
            )
        }
    }

    /** Replace or Add below, for a transform. The same once-only rule. */
    fun applyTransform(state: NotesAiState, replace: Boolean, noteId: Long): NotesAiStep {
        val previewing = state as? NotesAiState.Previewing ?: return NotesAiStep(state)
        val draft = previewing.draft as? NotesAiDraft.Transform ?: return NotesAiStep(state)
        if (!draft.canConfirm) return NotesAiStep(state)

        val plan = if (replace) {
            NotesAiBridge.planReplace(noteId, draft.suggested)
        } else {
            NotesAiBridge.planAppend(noteId, draft.original, draft.suggested)
        }
        return when (plan) {
            is NotesAiPlan.Ready -> NotesAiStep(
                NotesAiState.Saving(draft),
                NotesAiEffect.Save(plan.save),
            )
            is NotesAiPlan.Refused -> NotesAiStep(state)
        }
    }

    /** The save finished. */
    fun saved(state: NotesAiState, ok: Boolean): NotesAiStep {
        val saving = state as? NotesAiState.Saving ?: return NotesAiStep(state)
        return if (ok) {
            NotesAiStep(NotesAiState.Done(doneMessage(saving.draft)))
        } else {
            NotesAiStep(NotesAiState.Failed("", listOf("That could not be saved.")))
        }
    }

    /**
     * Cancel, from anywhere.
     *
     * Always lands on [NotesAiState.Idle], and the only effect it can produce is
     * stopping a generation. There is no "undo the save" branch because there is
     * no state it can be reached from where a save has started: [confirm] moves
     * to `Saving` and cancel from `Saving` is refused below.
     */
    fun cancel(state: NotesAiState): NotesAiStep = when (state) {
        is NotesAiState.Thinking -> NotesAiStep(NotesAiState.Idle, NotesAiEffect.StopGenerating)
        // A save in flight is not cancellable: the database call is already
        // out, and pretending otherwise would be a button that lies.
        is NotesAiState.Saving -> NotesAiStep(state)
        is NotesAiState.Unavailable -> NotesAiStep(state)
        else -> NotesAiStep(NotesAiState.Idle)
    }

    /**
     * Retry, after a failure. The prompt is already here.
     *
     * Routes by what actually failed. A rewrite retries as a rewrite — this is
     * the one that was wrong: `retry` emitted `Interpret` unconditionally, so
     * "Try again" after a failed Summarise sent the word "Summary" to the
     * structured parser, which correctly found no action in it and produced
     * "Orbit couldn't safely create this yet." Tapping it again did the same.
     */
    fun retry(state: NotesAiState): NotesAiStep {
        val failed = state as? NotesAiState.Failed ?: return NotesAiStep(state)

        failed.task?.let { task ->
            return NotesAiStep(
                NotesAiState.Thinking(failed.prompt, task),
                NotesAiEffect.Transform(task),
            )
        }

        if (failed.prompt.isBlank()) return NotesAiStep(NotesAiState.Idle)
        return NotesAiStep(
            NotesAiState.Thinking(failed.prompt),
            NotesAiEffect.Interpret(failed.prompt),
        )
    }

    private fun doneMessage(draft: NotesAiDraft): String = when (draft) {
        is NotesAiDraft.Checklist -> "Checklist added."
        is NotesAiDraft.BringList -> "Bring list added."
        is NotesAiDraft.Event -> "Event created."
        is NotesAiDraft.Suggestions -> "Added to your notes."
        is NotesAiDraft.Transform -> "Note updated."
    }
}

/** The one line the sheet shows when it cannot run. */
fun NotesAiUnavailable.explain(): String = when (this) {
    NotesAiUnavailable.NoRuntime ->
        "This build of Orbit has no on-device model runtime."
    NotesAiUnavailable.ModelMissing ->
        "Ask Orbit needs the offline model. Set it up in Offline AI."
    NotesAiUnavailable.Unsupported ->
        "This phone can't run the offline model."
}

/** Whether the screen should offer a way through to Offline AI. */
val NotesAiUnavailable.offersSetup: Boolean
    get() = this == NotesAiUnavailable.ModelMissing
