package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import java.time.LocalDate
import java.time.LocalTime

/**
 * Every state the Money AI sheet can be in, and the only ways between them.
 *
 * ## Why a reducer and not fields on a ViewModel
 *
 * Because the behaviour worth testing is the transitions, and a ViewModel needs a
 * coroutine scope, a repository and a model to exist at all. Pulling the state
 * out as a value with pure functions over it means "pressing Save twice saves
 * once" and "Cancel writes nothing" are unit tests rather than things somebody
 * has to try on a phone with real money in it.
 *
 * It is the same shape as `NotesAiMachine`, deliberately: one architecture for
 * both AI surfaces, so a rule proved in one place is recognisable in the other.
 *
 * ## Saving happens once
 *
 * [MoneyAiState.Saving] exists for exactly that. [confirm] moves the state out of
 * `Previewing` and returns a save effect only from `Previewing`, so a second tap,
 * a double tap, or a tap arriving while the first insert is still in flight
 * produces no second plan and therefore no second row.
 */
sealed interface MoneyAiState {

    /** Nothing asked yet. The sheet is open with an empty field. */
    data object Idle : MoneyAiState

    /** The runtime cannot answer. Carries what to tell the person. */
    data class Unavailable(val reason: MoneyAiUnavailable) : MoneyAiState

    /** Working. [prompt] is kept so Retry needs no re-typing and Cancel can restore it. */
    data class Thinking(val prompt: String) : MoneyAiState

    /** A draft on screen, waiting for the person. */
    data class Previewing(
        val prompt: String,
        val draft: MoneyAiDraft,
    ) : MoneyAiState {
        val problems: List<String> get() = draft.problems()
        val canConfirm: Boolean get() = draft.canConfirm
    }

    /** An insert is in flight. Nothing else may start one. */
    data class Saving(val draft: MoneyAiDraft) : MoneyAiState

    /** It worked. [message] is the one line the sheet shows. */
    data class Done(val message: String) : MoneyAiState

    /** It did not work. [prompt] survives so Retry is one tap. */
    data class Failed(
        val prompt: String,
        val reasons: List<String>,
        val diagnostic: String = "",
    ) : MoneyAiState
}

/** Why Money AI cannot run at all. Distinct states, distinct things to do. */
enum class MoneyAiUnavailable {
    /** No inference runtime in this build. */
    NoRuntime,

    /** The model has not been fetched. Offer the way to Offline AI — never fetch here. */
    ModelMissing,

    /** This phone cannot run it. */
    Unsupported,

    /**
     * There is no account to post to.
     *
     * Its own state rather than a draft problem, because no amount of editing
     * fixes it from inside this sheet and the thing to offer is the Accounts
     * screen. Only reachable on an install whose seeded wallet was deleted.
     */
    NoAccounts,
}

/** What the machine wants the shell to do next. Returned, never performed here. */
sealed interface MoneyAiEffect {
    /** Run a structured generation for [prompt]. */
    data class Interpret(val prompt: String) : MoneyAiEffect

    /** Stop whatever generation is running. */
    data object StopGenerating : MoneyAiEffect

    /** Perform [save]. The only effect that touches the database. */
    data class Save(val save: MoneyAiSave) : MoneyAiEffect
}

/** A new state and the thing to do about it. */
data class MoneyAiStep(
    val state: MoneyAiState,
    val effect: MoneyAiEffect? = null,
)

object MoneyAiMachine {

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
     * to `MoneyAiState.Idle`, which renders the empty Ask body with its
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
     * it may move the sheet between `MoneyAiState.Idle` and
     * `MoneyAiState.Unavailable` and nowhere else. It must never discard a
     * generation in flight, a draft a person is looking at, a save already
     * out, or a result.
     *
     * A late answer that is dropped is not lost information: if the model is
     * genuinely missing, the Ask the person just pressed fails on
     * `ensurePrepared` and the sheet says so in its own words.
     */
    fun readinessApplies(state: MoneyAiState): Boolean =
        state is MoneyAiState.Idle || state is MoneyAiState.Unavailable

    /**
     * Pressing Ask. Refuses a blank prompt rather than spending a minute on it.
     *
     * Unlike the Notes sheet there is no transform route here: Money has nothing
     * to rewrite. Every ask is a structured interpretation.
     */
    fun ask(state: MoneyAiState, prompt: String): MoneyAiStep {
        if (state is MoneyAiState.Unavailable) return MoneyAiStep(state)
        // Already working, or already saving: a second Ask is a stray tap.
        if (state is MoneyAiState.Thinking || state is MoneyAiState.Saving) {
            return MoneyAiStep(state)
        }
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return MoneyAiStep(state)

        return MoneyAiStep(MoneyAiState.Thinking(trimmed), MoneyAiEffect.Interpret(trimmed))
    }

    /**
     * A validated proposal came back.
     *
     * Ignored unless the machine is still waiting for one — a result arriving
     * after Cancel belongs to a run nobody wants any more, and letting it open a
     * preview would be the sheet reopening by itself.
     *
     * Takes the action, the real accounts and the real categories, so the one
     * place that builds a draft is also the one place that has the rows to
     * resolve against.
     */
    fun interpreted(
        state: MoneyAiState,
        action: AiAction,
        accounts: List<Account>,
        categories: List<Category>,
        today: LocalDate,
        corrections: List<String> = emptyList(),
    ): MoneyAiStep {
        val thinking = state as? MoneyAiState.Thinking ?: return MoneyAiStep(state)

        val draft = MoneyAiBridge.draftFrom(action, accounts, categories, today, corrections)
        if (draft != null) return MoneyAiStep(MoneyAiState.Previewing(thinking.prompt, draft))

        return MoneyAiStep(
            MoneyAiState.Failed(
                prompt = thinking.prompt,
                reasons = whyNotMoney(action),
                diagnostic = "structured: action=${action.type.wire}",
            ),
        )
    }

    /**
     * Why a legal proposal is not something this sheet can save.
     *
     * Named per action, because the useful next step differs. "Orbit couldn't do
     * that" was the sentence that sent people back to the text field to guess
     * differently, and a note that belongs in Notes is not a failure of the
     * sentence.
     */
    private fun whyNotMoney(action: AiAction): List<String> = when (action) {
        AiAction.None -> listOf(
            "Orbit didn't find a transaction in that.",
            "Try something like \"aku spend rm50 minyak tadi\".",
        )

        is AiAction.AddWorkoutSet -> listOf(
            "That reads as a Gym entry, not a transaction.",
            "Add it in Gym instead.",
        )

        is AiAction.AddFoodLog -> listOf(
            "That reads as something you ate, not something you paid for.",
            "Log it in Gym → Nutrition instead.",
        )

        is AiAction.AddNote,
        is AiAction.AddEvent,
        is AiAction.AddBringList,
        is AiAction.AddChecklist,
        is AiAction.SuggestItems,
        -> listOf(
            "That reads as something for Notes, not a transaction.",
            "Use Ask Orbit in Notes for that.",
        )

        // A question reaching the *writing* sheet. This happens when somebody
        // asks the Money sparkle something instead of recording — the sparkle
        // is a transaction form, and global Ask Orbit is where questions go.
        is AiAction.QueryMoney,
        is AiAction.QueryNotes,
        is AiAction.QueryGym,
        is AiAction.QueryNutrition,
        -> listOf(
            "That reads as a question, not something to record.",
            "Ask Orbit from Home can answer questions about your data.",
        )

        // Both have drafts, so this is unreachable — named rather than defaulted
        // so a third money action without one says so here.
        is AiAction.AddExpense, is AiAction.AddIncome ->
            listOf("Orbit couldn't turn that into a transaction.")
    }

    /** Generation failed, timed out or produced something unusable. */
    fun failed(
        state: MoneyAiState,
        reasons: List<String>,
        diagnostic: String = "",
    ): MoneyAiStep {
        val prompt = when (state) {
            is MoneyAiState.Thinking -> state.prompt
            is MoneyAiState.Failed -> state.prompt
            else -> ""
        }
        return MoneyAiStep(MoneyAiState.Failed(prompt, reasons, diagnostic))
    }

    /**
     * An edit in the preview.
     *
     * Takes the whole new draft rather than a field, because the edit functions
     * live on the draft and each returns a new one. Nothing is validated here:
     * [MoneyAiState.Previewing] asks the draft every time it is read, so an edit
     * that makes the draft invalid disables Save on the same frame — and an edit
     * that fixes it enables Save on the same frame.
     *
     * A person's edit is authoritative and nothing re-runs the model.
     */
    fun edited(state: MoneyAiState, draft: MoneyAiDraft): MoneyAiStep {
        val previewing = state as? MoneyAiState.Previewing ?: return MoneyAiStep(state)
        return MoneyAiStep(previewing.copy(draft = draft))
    }

    /**
     * Save.
     *
     * Returns a save effect exactly once. Anything that is not a confirmable
     * preview — a second tap, a tap while saving, an invalid draft — moves
     * nothing and asks for nothing.
     *
     * [at] is the time of day to stamp the row with, passed in so the one thing
     * here that reads a clock is testable.
     */
    fun confirm(state: MoneyAiState, at: LocalTime): MoneyAiStep {
        val previewing = state as? MoneyAiState.Previewing ?: return MoneyAiStep(state)
        if (!previewing.canConfirm) return MoneyAiStep(state)

        return when (val plan = MoneyAiBridge.plan(previewing.draft, at)) {
            is MoneyAiPlan.Ready -> MoneyAiStep(
                MoneyAiState.Saving(previewing.draft),
                MoneyAiEffect.Save(plan.save),
            )
            // The bridge refused what the button offered. The preview stays
            // exactly as it was: no save, no state change, nothing lost.
            is MoneyAiPlan.Refused -> MoneyAiStep(state)
        }
    }

    /** The insert finished. */
    fun saved(state: MoneyAiState, ok: Boolean): MoneyAiStep {
        val saving = state as? MoneyAiState.Saving ?: return MoneyAiStep(state)
        return if (ok) {
            MoneyAiStep(MoneyAiState.Done(doneMessage(saving.draft)))
        } else {
            MoneyAiStep(
                MoneyAiState.Failed("", listOf("That could not be saved.")),
            )
        }
    }

    /**
     * Cancel, from anywhere.
     *
     * Always lands on [MoneyAiState.Idle], and the only effect it can produce is
     * stopping a generation. There is no "undo the save" branch because there is
     * no state it can be reached from where a save has started: [confirm] moves
     * to `Saving`, and cancel from `Saving` is refused below.
     */
    fun cancel(state: MoneyAiState): MoneyAiStep = when (state) {
        is MoneyAiState.Thinking -> MoneyAiStep(MoneyAiState.Idle, MoneyAiEffect.StopGenerating)
        // An insert already out is not cancellable, and a button that claimed
        // otherwise would be a button that lies.
        is MoneyAiState.Saving -> MoneyAiStep(state)
        is MoneyAiState.Unavailable -> MoneyAiStep(state)
        else -> MoneyAiStep(MoneyAiState.Idle)
    }

    /** Retry, after a failure. The prompt is already here. */
    fun retry(state: MoneyAiState): MoneyAiStep {
        val failed = state as? MoneyAiState.Failed ?: return MoneyAiStep(state)
        if (failed.prompt.isBlank()) return MoneyAiStep(MoneyAiState.Idle)
        return MoneyAiStep(
            MoneyAiState.Thinking(failed.prompt),
            MoneyAiEffect.Interpret(failed.prompt),
        )
    }

    private fun doneMessage(draft: MoneyAiDraft): String = when (draft.type) {
        com.squid.orbit.feature.money.data.TxnType.INCOME -> "Income recorded."
        else -> "Expense recorded."
    }
}

/** The one line the sheet shows when it cannot run. */
fun MoneyAiUnavailable.explain(): String = when (this) {
    MoneyAiUnavailable.NoRuntime ->
        "This build of Orbit has no on-device model runtime."
    MoneyAiUnavailable.ModelMissing ->
        "Ask Orbit needs the offline model. Set it up in Offline AI."
    MoneyAiUnavailable.Unsupported ->
        "This phone can't run the offline model."
    MoneyAiUnavailable.NoAccounts ->
        "Add an account first — a transaction has to come from somewhere."
}

/** Whether the sheet should offer a way through to Offline AI. */
val MoneyAiUnavailable.offersSetup: Boolean
    get() = this == MoneyAiUnavailable.ModelMissing
