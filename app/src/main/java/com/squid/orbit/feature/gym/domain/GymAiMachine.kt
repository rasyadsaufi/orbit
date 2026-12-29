package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.WeightUnit
import java.time.LocalDate

/**
 * Every state the Gym AI sheet can be in, and the only ways between them.
 *
 * ## One machine, two kinds of draft
 *
 * Workouts and food share this reducer because the transitions are identical —
 * ask, think, preview, edit, save once, cancel to nothing — and the differences
 * are entirely inside [GymAiDraft]. The alternative was two files that would
 * have to be kept in step, which is how "pressing Save twice saves once" ends up
 * true in one of them. `NotesAiMachine` handles five draft kinds the same way.
 *
 * ## Why a reducer and not fields on a ViewModel
 *
 * Because the behaviour worth testing is the transitions, and a ViewModel needs
 * a coroutine scope, a repository and a model to exist at all. Pulling the state
 * out as a value with pure functions over it means "Cancel writes nothing" is a
 * unit test rather than something somebody has to try on a phone against a real
 * training log.
 *
 * ## Saving happens once
 *
 * [GymAiState.Saving] exists for exactly that. [confirm] moves the state out of
 * `Previewing` and returns a save effect only from `Previewing`, so a second
 * tap, a double tap, or a tap arriving while the first write is still in flight
 * produces no second plan and therefore no second workout.
 */
sealed interface GymAiState {

    /** Nothing asked yet. The sheet is open with an empty field. */
    data object Idle : GymAiState

    /** The runtime cannot answer. Carries what to tell the person. */
    data class Unavailable(val reason: GymAiUnavailable) : GymAiState

    /** Working. [prompt] is kept so Retry needs no re-typing. */
    data class Thinking(val prompt: String) : GymAiState

    /** A draft on screen, waiting for the person. */
    data class Previewing(
        val prompt: String,
        val draft: GymAiDraft,
    ) : GymAiState {
        val problems: List<String> get() = draft.problems()
        val canConfirm: Boolean get() = draft.canConfirm
    }

    /** A write is in flight. Nothing else may start one. */
    data class Saving(val draft: GymAiDraft) : GymAiState

    /** It worked. [message] is the one line the sheet shows. */
    data class Done(val message: String) : GymAiState

    /** It did not work. [prompt] survives so Retry is one tap. */
    data class Failed(
        val prompt: String,
        val reasons: List<String>,
        val diagnostic: String = "",
    ) : GymAiState
}

/** Why Gym AI cannot run at all. Distinct states, distinct things to do. */
enum class GymAiUnavailable {
    /** No inference runtime in this build. */
    NoRuntime,

    /** The model has not been fetched. Offer the way to Offline AI — never fetch here. */
    ModelMissing,

    /** This phone cannot run it. */
    Unsupported,

    /**
     * The exercise library is empty.
     *
     * Its own state rather than a draft problem, because no amount of editing
     * fixes it from inside this sheet. Only reachable on an install where every
     * seeded exercise was deleted.
     */
    NoExercises,

    /**
     * The food catalogue is empty.
     *
     * Same reasoning. A food diary with nothing to resolve against cannot be
     * helped by a language model, and the honest answer is to say so rather than
     * to offer to create the food — which is the one thing this must never do.
     */
    NoFoods,
}

/** What the machine wants the shell to do next. Returned, never performed here. */
sealed interface GymAiEffect {
    /** Run a structured generation for [prompt]. */
    data class Interpret(val prompt: String) : GymAiEffect

    /** Stop whatever generation is running. */
    data object StopGenerating : GymAiEffect

    /** Perform [save]. The only effect that touches the database. */
    data class Save(val save: GymAiSave) : GymAiEffect
}

/** A new state and the thing to do about it. */
data class GymAiStep(
    val state: GymAiState,
    val effect: GymAiEffect? = null,
)

/**
 * Which half of the module the sheet was opened from.
 *
 * Not a filter on what the model may answer — a person who opens the sheet in
 * Nutrition and describes a workout gets their workout, because refusing it
 * would be pedantry about which tab they happened to be on. What it decides is
 * the placeholder, the heading, and which half's emptiness counts as
 * [GymAiUnavailable].
 */
enum class GymAiSurface { Training, Nutrition }

object GymAiMachine {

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
     * to `GymAiState.Idle`, which renders the empty Ask body with its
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
     * it may move the sheet between `GymAiState.Idle` and
     * `GymAiState.Unavailable` and nowhere else. It must never discard a
     * generation in flight, a draft a person is looking at, a save already
     * out, or a result.
     *
     * A late answer that is dropped is not lost information: if the model is
     * genuinely missing, the Ask the person just pressed fails on
     * `ensurePrepared` and the sheet says so in its own words.
     */
    fun readinessApplies(state: GymAiState): Boolean =
        state is GymAiState.Idle || state is GymAiState.Unavailable

    /**
     * Pressing Ask. Refuses a blank prompt rather than spending a minute on it.
     */
    fun ask(state: GymAiState, prompt: String): GymAiStep {
        if (state is GymAiState.Unavailable) return GymAiStep(state)
        // Already working, or already saving: a second Ask is a stray tap.
        if (state is GymAiState.Thinking || state is GymAiState.Saving) {
            return GymAiStep(state)
        }
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return GymAiStep(state)

        return GymAiStep(GymAiState.Thinking(trimmed), GymAiEffect.Interpret(trimmed))
    }

    /**
     * A validated proposal came back.
     *
     * Ignored unless the machine is still waiting for one — a result arriving
     * after Cancel belongs to a run nobody wants any more, and letting it open a
     * preview would be the sheet reopening by itself.
     *
     * Takes the real exercises and foods, so the one place that builds a draft
     * is also the one place that has the rows to resolve against.
     */
    fun interpreted(
        state: GymAiState,
        action: AiAction,
        exercises: List<Exercise>,
        foods: List<Food>,
        today: LocalDate,
        weightUnit: WeightUnit,
        defaultMeal: MealType,
        corrections: List<String> = emptyList(),
    ): GymAiStep {
        val thinking = state as? GymAiState.Thinking ?: return GymAiStep(state)

        val draft = GymAiBridge.draftFrom(
            action = action,
            exercises = exercises,
            foods = foods,
            today = today,
            weightUnit = weightUnit,
            defaultMeal = defaultMeal,
            prompt = thinking.prompt,
            corrections = corrections,
        )
        if (draft != null) return GymAiStep(GymAiState.Previewing(thinking.prompt, draft))

        return GymAiStep(
            GymAiState.Failed(
                prompt = thinking.prompt,
                reasons = whyNotGym(action),
                diagnostic = "structured: action=${action.type.wire}",
            ),
        )
    }

    /**
     * Why a legal proposal is not something this sheet can save.
     *
     * Named per action, because the useful next step differs. A transaction
     * belongs in Money and a note belongs in Notes, and neither is a failure of
     * the sentence.
     */
    private fun whyNotGym(action: AiAction): List<String> = when (action) {
        AiAction.None -> listOf(
            "Orbit didn't find a set or a meal in that.",
            "Try something like “bench 60kg 8 reps 3 set” or “aku makan 2 biji telur”.",
        )

        is AiAction.AddExpense, is AiAction.AddIncome -> listOf(
            "That reads as a Money entry, not training or food.",
            "Add it in Money instead.",
        )

        is AiAction.AddNote,
        is AiAction.AddEvent,
        is AiAction.AddBringList,
        is AiAction.AddChecklist,
        is AiAction.SuggestItems,
        -> listOf(
            "That reads as something for Notes.",
            "Use Ask Orbit in Notes for that.",
        )

        // A question reaching the *logging* sheet. The sparkle logs sets and
        // meals; global Ask Orbit is where questions about them go.
        is AiAction.QueryMoney,
        is AiAction.QueryNotes,
        is AiAction.QueryGym,
        is AiAction.QueryNutrition,
        -> listOf(
            "That reads as a question, not something to log.",
            "Ask Orbit from Home can answer questions about your data.",
        )

        // Both have drafts, so this is unreachable — named rather than defaulted
        // so a third Gym action without one says so here.
        is AiAction.AddWorkoutSet, is AiAction.AddFoodLog ->
            listOf("Orbit couldn't turn that into something to log.")
    }

    /** Generation failed, timed out or produced something unusable. */
    fun failed(
        state: GymAiState,
        reasons: List<String>,
        diagnostic: String = "",
    ): GymAiStep {
        val prompt = when (state) {
            is GymAiState.Thinking -> state.prompt
            is GymAiState.Failed -> state.prompt
            else -> ""
        }
        return GymAiStep(GymAiState.Failed(prompt, reasons, diagnostic))
    }

    /**
     * An edit in the preview.
     *
     * Takes the whole new draft rather than a field, because the edit functions
     * live on the draft and each returns a new one. Nothing is validated here:
     * [GymAiState.Previewing] asks the draft every time it is read, so an edit
     * that makes the draft invalid disables Save on the same frame — and an edit
     * that fixes it enables Save on the same frame.
     *
     * A person's edit is authoritative and nothing re-runs the model.
     */
    fun edited(state: GymAiState, draft: GymAiDraft): GymAiStep {
        val previewing = state as? GymAiState.Previewing ?: return GymAiStep(state)
        return GymAiStep(previewing.copy(draft = draft))
    }

    /**
     * Save.
     *
     * Returns a save effect exactly once. Anything that is not a confirmable
     * preview — a second tap, a tap while saving, an invalid draft — moves
     * nothing and asks for nothing.
     *
     * [food] is the resolved catalogue row for a food draft, and the only source
     * of the entry's nutrition. [now] is the clock, passed in so the one thing
     * here that reads one is testable.
     */
    fun confirm(
        state: GymAiState,
        food: Food? = null,
        now: Long = System.currentTimeMillis(),
    ): GymAiStep {
        val previewing = state as? GymAiState.Previewing ?: return GymAiStep(state)
        if (!previewing.canConfirm) return GymAiStep(state)

        return when (val plan = GymAiBridge.plan(previewing.draft, food, now)) {
            is GymAiPlan.Ready -> GymAiStep(
                GymAiState.Saving(previewing.draft),
                GymAiEffect.Save(plan.save),
            )
            // The bridge refused what the button offered. The preview stays
            // exactly as it was: no save, no state change, nothing lost.
            is GymAiPlan.Refused -> GymAiStep(state)
        }
    }

    /** The write finished. */
    fun saved(state: GymAiState, ok: Boolean): GymAiStep {
        val saving = state as? GymAiState.Saving ?: return GymAiStep(state)
        return if (ok) {
            GymAiStep(GymAiState.Done(doneMessage(saving.draft)))
        } else {
            GymAiStep(GymAiState.Failed("", listOf("That could not be saved.")))
        }
    }

    /**
     * Cancel, from anywhere.
     *
     * Always lands on [GymAiState.Idle], and the only effect it can produce is
     * stopping a generation. There is no "undo the save" branch because there is
     * no state it can be reached from where a save has started: [confirm] moves
     * to `Saving`, and cancel from `Saving` is refused below.
     */
    fun cancel(state: GymAiState): GymAiStep = when (state) {
        is GymAiState.Thinking -> GymAiStep(GymAiState.Idle, GymAiEffect.StopGenerating)
        // A write already out is not cancellable, and a button that claimed
        // otherwise would be a button that lies.
        is GymAiState.Saving -> GymAiStep(state)
        is GymAiState.Unavailable -> GymAiStep(state)
        else -> GymAiStep(GymAiState.Idle)
    }

    /** Retry, after a failure. The prompt is already here. */
    fun retry(state: GymAiState): GymAiStep {
        val failed = state as? GymAiState.Failed ?: return GymAiStep(state)
        if (failed.prompt.isBlank()) return GymAiStep(GymAiState.Idle)
        return GymAiStep(
            GymAiState.Thinking(failed.prompt),
            GymAiEffect.Interpret(failed.prompt),
        )
    }

    private fun doneMessage(draft: GymAiDraft): String = when (draft) {
        is GymAiDraft.Workout -> {
            val count = draft.completedSets().size
            if (count == 1) "Set logged." else "$count sets logged."
        }
        is GymAiDraft.FoodEntry -> "Food logged."
    }
}

/** The one line the sheet shows when it cannot run. */
fun GymAiUnavailable.explain(): String = when (this) {
    GymAiUnavailable.NoRuntime ->
        "This build of Orbit has no on-device model runtime."
    GymAiUnavailable.ModelMissing ->
        "Ask Orbit needs the offline model. Set it up in Offline AI."
    GymAiUnavailable.Unsupported ->
        "This phone can't run the offline model."
    GymAiUnavailable.NoExercises ->
        "Your exercise library is empty — add an exercise first."
    GymAiUnavailable.NoFoods ->
        "Your food catalogue is empty, so there is nothing to match against yet."
}

/** Whether the sheet should offer a way through to Offline AI. */
val GymAiUnavailable.offersSetup: Boolean
    get() = this == GymAiUnavailable.ModelMissing
