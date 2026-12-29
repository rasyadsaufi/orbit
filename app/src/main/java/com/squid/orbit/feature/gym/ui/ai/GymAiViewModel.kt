package com.squid.orbit.feature.gym.ui.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.ai.data.AiRepository
import com.squid.orbit.feature.ai.data.AiRunOutcome
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiMode
import com.squid.orbit.feature.ai.domain.AiModelSpec
import com.squid.orbit.feature.ai.domain.AiModels
import com.squid.orbit.feature.ai.domain.AiStatus
import com.squid.orbit.feature.ai.domain.explain
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.GymRepository
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.NutritionRepository
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.domain.GymAiDraft
import com.squid.orbit.feature.gym.domain.GymAiEffect
import com.squid.orbit.feature.gym.domain.GymAiMachine
import com.squid.orbit.feature.gym.domain.GymAiSave
import com.squid.orbit.feature.gym.domain.GymAiState
import com.squid.orbit.feature.gym.domain.GymAiStep
import com.squid.orbit.feature.gym.domain.GymAiSurface
import com.squid.orbit.feature.gym.domain.GymAiUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Ask Orbit inside Gym, as a shell around [GymAiMachine].
 *
 * ## What this does, and deliberately how little
 *
 * It runs the model, hands the result to the machine, and performs whatever
 * effect comes back. It decides nothing: which state follows which, whether Save
 * is allowed, whether a late reply counts — all of that is in the reducer, where
 * it is a unit test rather than something to try on a phone against a real
 * training log.
 *
 * ## The save boundary
 *
 * `GymAiEffect.Save` is the only route to the database, and it carries finished
 * rows — a list of `WorkoutSet`s, or a `FoodLog` whose nutrition was copied from
 * a catalogue row by `snapshotOf`. Both are written through existing repository
 * functions, used exactly as the manual flows use them. **Nothing was added to
 * `GymRepository` or `NutritionRepository` for this**, and no volume, record,
 * one-rep max, BMI, calorie or macro figure is computed anywhere in this file.
 *
 * The AI feature never sees either repository. That is the direction
 * `aicheck.py` enforces.
 *
 * ## Why the workout save is four calls and not one
 *
 * Because that is what the manual flow is. A session, an exercise inside it, and
 * a set per row: `startWorkout`, `addExerciseToSession`, `addSet` and
 * `updateSet`, in that order, which is the sequence the logger performs as
 * somebody taps through it. Adding a `logSet(...)` convenience to the repository
 * would have been a second way into the training log, and the whole instruction
 * was to reuse the first one.
 *
 * ## The model lifecycle
 *
 * `ensurePrepared` and `propose` are the same calls Notes AI and Money AI make,
 * so Gym AI shares one loaded model, one native system prefix and one idle
 * unload with both. There is no Gym-specific timer and no second model instance.
 */
class GymAiViewModel(
    private val ai: AiRepository,
    private val gym: GymRepository,
    private val nutrition: NutritionRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<GymAiState>(GymAiState.Idle)
    val state: StateFlow<GymAiState> = _state.asStateFlow()

    /** The generation in flight. Cancelling the job is the whole of Stop. */
    private var runJob: Job? = null

    /** The write in flight, so a second one cannot start behind the first. */
    private var saveJob: Job? = null

    private var model: AiModelSpec = AiModels.Default

    /**
     * The real rows, told by the host.
     *
     * Held here rather than fetched, because the Gym screens already observe
     * them and a second subscription would be a second answer to "what exercises
     * are there". Every id in a draft is resolved against these lists.
     */
    private var exercises: List<Exercise> = emptyList()
    private var foods: List<Food> = emptyList()
    private var weightUnit: WeightUnit = WeightUnit.KG
    private var defaultMeal: MealType = MealType.LUNCH
    private var surface: GymAiSurface = GymAiSurface.Training

    /**
     * The session the person is in the middle of, if any.
     *
     * Taken from the UI's own state rather than inferred: a workout that is
     * running is a thing on screen, and a set logged by sentence while somebody
     * is training belongs in *that* session rather than in a new one beside it.
     * Null means there is none, and a confirmed workout then creates a
     * back-dated session of its own.
     */
    private var activeSessionId: Long? = null

    // ----------------------------------------------------------- readiness

    /**
     * Checks whether Gym AI can run at all, before the sheet offers to.
     *
     * Never downloads anything. The empty-library cases are checked first and
     * separately: a model is no use when there is nothing to resolve against,
     * and the honest answer is to say so rather than to offer to create the
     * exercise or the food — which is the one thing this must never do.
     */
    fun checkReadiness(spec: AiModelSpec) = viewModelScope.launch {
        model = spec
        // Worked out first, applied last. `ai.readiness` hops to Dispatchers.IO
        // to stat the model file, so the sheet carries on living while this is
        // suspended — see `GymAiMachine.readinessApplies`.
        val next = when {
            surface == GymAiSurface.Training && exercises.isEmpty() ->
                GymAiState.Unavailable(GymAiUnavailable.NoExercises)

            surface == GymAiSurface.Nutrition && foods.isEmpty() ->
                GymAiState.Unavailable(GymAiUnavailable.NoFoods)

            else -> when (ai.readiness(spec)) {
                AiStatus.ModelReady -> GymAiState.Idle
                AiStatus.RuntimeUnavailable ->
                    GymAiState.Unavailable(GymAiUnavailable.NoRuntime)
                AiStatus.UnsupportedCpu,
                AiStatus.UnsupportedAndroidVersion,
                AiStatus.NotEnoughMemory,
                -> GymAiState.Unavailable(GymAiUnavailable.Unsupported)
                else -> GymAiState.Unavailable(GymAiUnavailable.ModelMissing)
            }
        }
        if (GymAiMachine.readinessApplies(_state.value)) _state.value = next
    }

    /** Told by the host what rows exist and what the person is looking at. */
    fun useContext(
        exercises: List<Exercise>,
        foods: List<Food>,
        weightUnit: WeightUnit,
        defaultMeal: MealType,
        activeSessionId: Long?,
        surface: GymAiSurface,
    ) {
        this.exercises = exercises
        this.foods = foods
        this.weightUnit = weightUnit
        this.defaultMeal = defaultMeal
        this.activeSessionId = activeSessionId
        this.surface = surface
    }

    // --------------------------------------------------------------- intents

    /** The person pressed Ask. */
    fun ask(prompt: String, today: LocalDate = LocalDate.now()) {
        apply(GymAiMachine.ask(_state.value, prompt), today)
    }

    /**
     * A proposal somebody else already paid for.
     *
     * The seam global Ask Orbit hands off through. It runs **no inference**: the
     * action arrived validated, [corrections] are the deterministic overrides
     * that came with it, and this opens the same preview `ask` would have
     * opened a second later — same bridge, same exercise and food resolution,
     * same tracking type, same draft.
     *
     * That is the whole of the single-inference guarantee on this side. Calling
     * `ask(prompt)` from the router instead would have been the obvious
     * shortcut, and it would double the cost of every global request and could
     * produce a different answer from the one the router routed on.
     */
    fun useProposal(
        action: AiAction,
        corrections: List<String> = emptyList(),
        today: LocalDate = LocalDate.now(),
        /**
         * What the person typed, carried through rather than blanked.
         *
         * Load-bearing here, unlike in Money and Notes: `GymAiBridge.foodDraft`
         * reads the sentence for `mayListMoreFoods`, the line that says "you may
         * have named more foods than this one". Seeding with a blank prompt
         * dropped that warning on the global route only — the preview would have
         * been correct about the food it kept and silent about the rest, which is
         * the exact failure the warning exists to prevent.
         */
        prompt: String = "",
    ) {
        _state.value = GymAiState.Thinking(prompt)
        apply(
            GymAiMachine.interpreted(
                state = _state.value,
                action = action,
                exercises = exercises,
                foods = foods,
                today = today,
                weightUnit = weightUnit,
                defaultMeal = defaultMeal,
                corrections = corrections,
            ),
            today,
        )
    }

    /** An edit in the preview. The draft the sheet built is the one that counts. */
    fun edit(draft: GymAiDraft) {
        apply(GymAiMachine.edited(_state.value, draft))
    }

    /**
     * Save. Writes at most once, however many times it is tapped.
     *
     * The resolved catalogue row is looked up here and handed to the reducer,
     * because it is the only source of a food entry's nutrition and the bridge
     * refuses without it.
     */
    fun confirm() {
        val draft = (_state.value as? GymAiState.Previewing)?.draft
        val food = (draft as? GymAiDraft.FoodEntry)?.foodId
            ?.let { id -> foods.firstOrNull { it.id == id } }
        apply(GymAiMachine.confirm(_state.value, food))
    }

    fun cancel() = apply(GymAiMachine.cancel(_state.value))

    fun retry(today: LocalDate = LocalDate.now()) =
        apply(GymAiMachine.retry(_state.value), today)

    /** Back to an empty sheet, after a success or a dismissal. */
    fun reset() {
        if (_state.value is GymAiState.Unavailable) return
        runJob?.cancel()
        _state.value = GymAiState.Idle
    }

    // ------------------------------------------------------------ the shell

    private fun apply(step: GymAiStep, today: LocalDate = LocalDate.now()) {
        _state.value = step.state
        when (val effect = step.effect) {
            null -> Unit
            is GymAiEffect.StopGenerating -> runJob?.cancel()
            is GymAiEffect.Interpret -> interpret(effect.prompt, today)
            is GymAiEffect.Save -> save(effect.save)
        }
    }

    private fun interpret(prompt: String, today: LocalDate) {
        runJob?.cancel()
        runJob = viewModelScope.launch {
            try {
                ai.ensurePrepared(model, AiMode.Structured, today)
                when (val outcome = ai.propose(prompt, AiMode.Structured, today)) {
                    is AiRunOutcome.Proposed -> apply(
                        GymAiMachine.interpreted(
                            state = _state.value,
                            action = outcome.proposal.action,
                            exercises = exercises,
                            foods = foods,
                            today = today,
                            weightUnit = weightUnit,
                            defaultMeal = defaultMeal,
                            corrections = outcome.proposal.corrections,
                        ),
                    )
                    is AiRunOutcome.NotUnderstood ->
                        apply(GymAiMachine.failed(_state.value, outcome.reasons))
                    is AiRunOutcome.Refused ->
                        apply(GymAiMachine.failed(_state.value, listOf(outcome.rejection.explain())))
                    AiRunOutcome.Unavailable ->
                        apply(
                            GymAiMachine.failed(
                                _state.value,
                                listOf("The model runtime isn't available."),
                            ),
                        )
                    is AiRunOutcome.Failed ->
                        apply(GymAiMachine.failed(_state.value, listOf(outcome.message)))
                    else ->
                        apply(GymAiMachine.failed(_state.value, listOf("That didn't work.")))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                apply(
                    GymAiMachine.failed(
                        _state.value,
                        listOf("The offline model isn't set up yet."),
                        diagnostic = "structured: not-prepared · ${e.message?.take(80).orEmpty()}",
                    ),
                )
            } catch (e: Exception) {
                apply(
                    GymAiMachine.failed(
                        _state.value,
                        listOf(e.message ?: "That didn't work."),
                        diagnostic = "structured: ${e.javaClass.simpleName}",
                    ),
                )
            }
        }
    }

    /**
     * The one call that writes.
     *
     * The `saveJob` guard is the second half of the once-only rule: the reducer
     * stops a second *plan* being made, and this stops a second write being
     * started if one somehow is.
     */
    private fun save(save: GymAiSave) {
        if (saveJob?.isActive == true) return
        saveJob = viewModelScope.launch {
            val ok = try {
                when (save) {
                    is GymAiSave.LogWorkout -> logWorkout(save)
                    is GymAiSave.LogFood -> nutrition.addLog(save.log) > 0L
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            apply(GymAiMachine.saved(_state.value, ok))
        }
    }

    /**
     * Writes the sets, through the sequence the manual logger performs.
     *
     * Two routes, decided by whether a workout is already running:
     *
     * - **A session is active** — the sets join it. Somebody logging a set by
     *   sentence mid-workout means *this* workout, and the session is left
     *   running, because they are not finished.
     * - **No session** — a back-dated one is created and finished immediately,
     *   which is exactly what `loggedManually` is for. Its end is set to its
     *   start, matching `GymViewModel.finishWorkout`: nobody was holding a
     *   stopwatch last Tuesday, so the duration reads "—" rather than an
     *   invented fifty-two minutes.
     *
     * Every call here already existed and is used with the arguments the logger
     * uses. `startWorkout`'s refusal is honoured rather than worked around: if
     * it reports a session was started elsewhere between the read and the write,
     * that session's id is what the sets go into.
     */
    private suspend fun logWorkout(save: GymAiSave.LogWorkout): Boolean {
        val exercise = exercises.firstOrNull { it.id == save.exerciseId } ?: return false

        val existing = activeSessionId
        val sessionId: Long
        val createdHere: Boolean
        if (existing != null) {
            sessionId = existing
            createdHere = false
        } else {
            when (
                val started = gym.startWorkout(
                    program = null,
                    startedAt = save.startedAtMillis,
                    loggedManually = true,
                    name = save.sessionName,
                )
            ) {
                is GymRepository.StartResult.Started -> {
                    sessionId = started.sessionId
                    createdHere = true
                }
                // Something started a workout between the host reading the state
                // and this running. Its session is the right one to log into.
                is GymRepository.StartResult.NeedsProgramRepair -> return false
                is GymRepository.StartResult.AlreadyActive -> {
                    sessionId = started.sessionId
                    createdHere = false
                }
            }
        }

        // No prepared slots: this knows exactly how many sets there are, and an
        // empty row left over would be litter in the history.
        val entryId = gym.addExerciseToSession(sessionId, exercise, preparedSets = 0)

        for (row in save.sets) {
            val setId = gym.addSet(entryId)
            gym.updateSet(row.copy(id = setId, workoutExerciseId = entryId))
        }

        // A session created from a sentence is a record of something finished.
        // One that was already running is left alone — the person is still in it.
        if (createdHere) {
            gym.finishWorkout(sessionId, finishedAt = save.startedAtMillis)
        }
        return true
    }

    override fun onCleared() {
        runJob?.cancel()
        // Starts the idle clock rather than freeing anything, so closing the
        // sheet and opening it again does not pay for a cold load. The unload
        // itself is `AiModelLifecycle`'s, on a scope that outlives this screen.
        ai.noteScreenClosed()
    }

    class Factory(
        private val ai: AiRepository,
        private val gym: GymRepository,
        private val nutrition: NutritionRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            GymAiViewModel(ai, gym, nutrition) as T
    }
}
