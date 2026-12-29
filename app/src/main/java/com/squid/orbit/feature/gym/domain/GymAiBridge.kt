package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiWorkoutSet
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.data.WorkoutSet
import java.time.LocalDate

/**
 * Turning a validated AI proposal into something Gym and Nutrition already know
 * how to save.
 *
 * ## Why this lives in Gym and not in the AI feature
 *
 * Same reason `NotesAiBridge` lives in Notes and `MoneyAiBridge` lives in Money:
 * the direction of the dependency is what makes the isolation rule real.
 * `feature/ai` knows nothing about Gym — no repository, no entity, no DAO, not
 * even that Gym exists — and that stays true. Gym knows what an `AiAction` is,
 * which is a pure data type with no database in it, and Gym decides what to do
 * about one.
 *
 * ```
 * AiAction ──GymAiBridge──▶ GymAiDraft ──person edits──▶ GymAiSave
 *                                                            │
 *     startWorkout / addExerciseToSession / updateSet ◀───────┤
 *     NutritionRepository.addLog(snapshotOf(food, …))  ◀──────┘
 * ```
 *
 * ## Nothing here calculates anything
 *
 * No volume, no personal record, no one-rep max, no BMI, no calories, no macros.
 * The workout path produces [WorkoutSet] rows with a weight and a rep count;
 * `WorkoutCalc.kt` and `GymProgress.kt` derive everything else on read, exactly
 * as they do for a set typed into the logger. The food path produces a `FoodLog`
 * through `snapshotOf`, which takes a [Food] and copies its figures —
 * **there is no parameter through which a calorie figure could arrive from
 * anywhere else**, which is the version of that rule that cannot be forgotten
 * later.
 *
 * ## What it cannot express
 *
 * No program is created or edited, no exercise is added to the library, no food
 * is created in the catalogue, and no goal is touched. Phase 4 records performed
 * work and eaten food; everything else stays manual.
 */

/**
 * A save the Gym module is prepared to perform, once somebody confirms it.
 *
 * Each variant names existing repository calls and carries exactly their
 * arguments, already in their units. Nothing here can express something the
 * module could not already do by hand.
 */
sealed interface GymAiSave {

    /**
     * Sets performed on one movement, on one day.
     *
     * Deliberately *not* one call. The manual flow is a session, an exercise
     * inside it and a set per row, and this carries the same three things so
     * the shell can perform the same three calls. Inventing a `logSet(...)`
     * convenience on the repository would have been a second way into the
     * training log — which is exactly what "reuse the canonical path" forbids.
     *
     * [sets] is already expanded: "3 sets of 8" arrives here as three rows,
     * because that is how the manual logger stores it. Each row is `completed`,
     * because a set somebody is confirming after the fact is a set they did.
     */
    data class LogWorkout(
        val exerciseId: Long,
        val exerciseName: String,
        val trackingType: TrackingType,
        /** Rows with `workoutExerciseId` left at 0 — the shell fills it in. */
        val sets: List<WorkoutSet>,
        /** Local midnight on the day performed, for a back-dated session. */
        val startedAtMillis: Long,
        /** The session name, when a new one has to be created. */
        val sessionName: String,
    ) : GymAiSave

    /** `NutritionRepository.addLog(log)`, with the snapshot already built. */
    data class LogFood(val log: FoodLog) : GymAiSave
}

/** Why a validated proposal still cannot become a Gym or Nutrition row. */
enum class GymAiRefusal {
    /** The action belongs to Money or Notes — not this surface. */
    NotAGymAction,

    /** The model had nothing to propose. */
    Nothing,

    /** Something in the draft is still missing or unresolved. */
    NotSaveableYet,
}

/** What the bridge made of a proposal. */
sealed interface GymAiPlan {
    data class Ready(val save: GymAiSave) : GymAiPlan
    data class Refused(val reason: GymAiRefusal) : GymAiPlan
}

object GymAiBridge {

    /** The name a session created from a sentence is given. */
    const val SessionName: String = "Logged workout"

    /**
     * Builds the editable draft for a validated proposal.
     *
     * Returns null for anything that is neither a workout nor a food, so the
     * caller can say *what* came back instead of "that didn't work".
     *
     * [today] is passed in rather than read from a clock: the proposal was
     * validated against a particular day and the draft has to agree with it.
     *
     * @param prompt what the person typed, used only for the deterministic
     *   "this sentence may name more foods" check. Nothing is parsed out of it.
     */
    fun draftFrom(
        action: AiAction,
        exercises: List<Exercise>,
        foods: List<Food>,
        today: LocalDate,
        weightUnit: WeightUnit,
        defaultMeal: MealType,
        prompt: String = "",
        corrections: List<String> = emptyList(),
    ): GymAiDraft? = when (action) {
        is AiAction.AddWorkoutSet ->
            workoutDraft(action, exercises, today, weightUnit, corrections)

        is AiAction.AddFoodLog ->
            foodDraft(action, foods, today, defaultMeal, prompt, corrections)

        // Real, validated, and not Gym's. Named rather than left to an `else`
        // so an eleventh action is a compile error here instead of a silent null.
        is AiAction.AddExpense,
        is AiAction.AddIncome,
        is AiAction.AddNote,
        is AiAction.AddEvent,
        is AiAction.AddBringList,
        is AiAction.AddChecklist,
        is AiAction.SuggestItems,
        // A question has no draft by construction. It never reaches here —
        // `AskIntent.Answer` routes it to the read-only engine — and null is
        // the right answer if it ever did: nothing to confirm, nothing to save.
        is AiAction.QueryMoney,
        is AiAction.QueryNotes,
        is AiAction.QueryGym,
        is AiAction.QueryNutrition,
        AiAction.None,
        -> null
    }

    // ------------------------------------------------------------- workouts

    private fun workoutDraft(
        action: AiAction.AddWorkoutSet,
        exercises: List<Exercise>,
        today: LocalDate,
        weightUnit: WeightUnit,
        corrections: List<String>,
    ): GymAiDraft.Workout {
        val resolved = GymAiResolve.exercise(action.exercise, exercises)
        val row = exercises.firstOrNull { it.id == resolved.id }

        return GymAiDraft.Workout(
            exerciseId = resolved.id,
            exerciseName = row?.name ?: action.exercise,
            // Null until an exercise is resolved. Defaulting to weight-and-reps
            // here would be the module's oldest mistake: a plank logged as
            // 0 kg × 0 reps is a record of nothing that still drags a zero
            // through the previous-performance line.
            trackingType = row?.trackingType,
            sets = setsFrom(action, weightUnit),
            date = action.date ?: today,
            weightUnit = weightUnit,
            reading = WorkoutReading(
                exercise = resolved,
                setsWereListed = action.hasSetList,
                dateWasSaid = action.date != null,
                corrections = corrections,
            ),
        )
    }

    /**
     * The proposal's sets, as rows a person can edit.
     *
     * Two shapes in, one shape out. An explicit list becomes one row per entry,
     * in order; a uniform block becomes `sets` identical rows. The expansion is
     * deterministic and happens *here*, before anything is shown, so the preview
     * displays exactly what will be written rather than a summary of it.
     *
     * A uniform proposal with no `sets` count is one set, which is what "bench
     * 60kg 8 reps" means.
     */
    private fun setsFrom(
        action: AiAction.AddWorkoutSet,
        weightUnit: WeightUnit,
    ): List<GymAiSetDraft> {
        if (action.hasSetList) return action.setList.map { it.asDraft(weightUnit) }

        val one = GymAiSetDraft(
            weightText = action.weightGrams?.let { weightFieldText(it, weightUnit) }.orEmpty(),
            repsText = action.reps?.toString().orEmpty(),
        )
        val count = (action.sets ?: 1).coerceIn(1, MaxSets)
        return List(count) { one }
    }

    private fun AiWorkoutSet.asDraft(weightUnit: WeightUnit): GymAiSetDraft = GymAiSetDraft(
        weightText = weightGrams?.let { weightFieldText(it, weightUnit) }.orEmpty(),
        repsText = reps?.toString().orEmpty(),
    )

    // ----------------------------------------------------------------- food

    private fun foodDraft(
        action: AiAction.AddFoodLog,
        foods: List<Food>,
        today: LocalDate,
        defaultMeal: MealType,
        prompt: String,
        corrections: List<String>,
    ): GymAiDraft.FoodEntry {
        val resolved = GymAiResolve.food(action.food, foods)
        val row = foods.firstOrNull { it.id == resolved.id }

        /*
         * The unit, in two gates. The word has to mean a unit, and the food has
         * to be measurable in it — a per-100 g rice with no serving size has no
         * idea what a bowl weighs, and `scaleFactor` says so rather than
         * inventing a number.
         *
         * When the sentence named no unit, or named one this food cannot use,
         * the fallback is `defaultUnitFor` — the function the Add Food screen
         * already opens with. That is the reuse §17 asks for: an existing
         * deterministic default, not a new one invented for this surface.
         */
        val saidUnit = GymAiResolve.unit(action.unit, row)
        val unit = saidUnit ?: row?.let { defaultUnitFor(it) }

        /*
         * The quantity, likewise. A sentence that gave one is believed; one that
         * did not falls back to `defaultQuantityFor`, which is what tapping the
         * food in Add Food would have filled in. Nothing is invented that the
         * manual flow would not have offered, and the field is editable either
         * way.
         */
        val quantity = action.quantity
            ?: row?.let { defaultQuantityFor(it) }

        return GymAiDraft.FoodEntry(
            foodId = resolved.id,
            foodName = row?.name ?: action.food,
            quantityText = quantity?.let { trimQuantity(it) }.orEmpty(),
            unit = unit,
            meal = GymAiResolve.meal(action.meal) ?: defaultMeal,
            date = action.date ?: today,
            reading = FoodReading(
                food = resolved,
                unit = action.unit,
                quantityWasSaid = action.quantity != null,
                mealWasSaid = GymAiResolve.meal(action.meal) != null,
                dateWasSaid = action.date != null,
                mayListMoreFoods = prompt.isNotBlank() &&
                    GymAiResolve.mayListMoreFoods(prompt),
                corrections = corrections,
            ),
        )
    }

    /** `2.0` reads as `2`; `1.5` stays `1.5`. Nobody writes "2.0 biji". */
    private fun trimQuantity(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    // ------------------------------------------------------------- planning

    /**
     * Plans the save for a draft a person has looked at.
     *
     * Takes the **draft**, not the proposal, for the reason Notes and Money do:
     * the draft is what is on screen, edits included. Planning from the
     * `AiAction` would save what the model said and silently discard the
     * correction — change 60 kg to 62.5, press Save, log 60.
     *
     * Re-validated here rather than trusting the button that called it. A
     * disabled button is a courtesy; this is the rule.
     *
     * @param food the resolved catalogue row, for a food draft. **Every
     *   nutrition figure on the saved entry comes from this object**, through
     *   `snapshotOf`. Passing null refuses the plan rather than substituting
     *   anything.
     */
    fun plan(
        draft: GymAiDraft,
        food: Food? = null,
        loggedAtMillis: Long = System.currentTimeMillis(),
    ): GymAiPlan {
        if (!draft.canConfirm) return GymAiPlan.Refused(GymAiRefusal.NotSaveableYet)

        return when (draft) {
            is GymAiDraft.Workout -> planWorkout(draft)
            is GymAiDraft.FoodEntry -> planFood(draft, food, loggedAtMillis)
        }
    }

    private fun planWorkout(draft: GymAiDraft.Workout): GymAiPlan {
        val exerciseId = draft.exerciseId ?: return GymAiPlan.Refused(GymAiRefusal.NotSaveableYet)
        val type = draft.trackingType ?: return GymAiPlan.Refused(GymAiRefusal.NotSaveableYet)

        val rows = draft.completedSets().mapIndexed { index, set ->
            WorkoutSet(
                // The shell fills this in once the exercise row exists; a draft
                // has no way to know an id that has not been inserted yet.
                workoutExerciseId = 0L,
                position = index,
                // Only the fields this tracking type uses are carried across.
                // A plank with a stray weight in a hidden field would be a
                // number nobody typed appearing in a record of what they did.
                weightGrams = if (type.usesWeight) {
                    set.weightGrams(draft.weightUnit) ?: 0L
                } else {
                    0L
                },
                reps = if (type.usesReps) set.reps ?: 0 else 0,
                durationSeconds = if (type.usesDuration) set.durationSeconds ?: 0 else 0,
                distanceMetres = if (type.usesDistance) set.distanceMetres ?: 0 else 0,
                // Confirmed after the fact means performed. An unticked set is
                // a slot somebody did not do, and this is not that.
                completed = true,
                warmup = false,
            )
        }
        if (rows.isEmpty()) return GymAiPlan.Refused(GymAiRefusal.NotSaveableYet)

        return GymAiPlan.Ready(
            GymAiSave.LogWorkout(
                exerciseId = exerciseId,
                exerciseName = draft.exerciseName,
                trackingType = type,
                sets = rows,
                startedAtMillis = draft.date.atStartOfDayMillis(),
                sessionName = SessionName,
            ),
        )
    }

    private fun planFood(
        draft: GymAiDraft.FoodEntry,
        food: Food?,
        loggedAtMillis: Long,
    ): GymAiPlan {
        if (food == null || food.id != draft.foodId) {
            return GymAiPlan.Refused(GymAiRefusal.NotSaveableYet)
        }
        val quantity = draft.quantity ?: return GymAiPlan.Refused(GymAiRefusal.NotSaveableYet)
        val unit = draft.unit ?: return GymAiPlan.Refused(GymAiRefusal.NotSaveableYet)

        // Checked again against the live row rather than trusted from the draft:
        // the unit was legal for the food the sheet resolved, and this is the
        // food that will actually be written.
        if (unit !in allowedUnitsFor(food)) {
            return GymAiPlan.Refused(GymAiRefusal.NotSaveableYet)
        }

        return GymAiPlan.Ready(
            GymAiSave.LogFood(
                // The one call that builds a diary entry, used exactly as the
                // manual flow uses it. Every figure on the row comes out of
                // `food`; this function supplies a quantity, a unit, a meal and
                // a day, and nothing else.
                snapshotOf(
                    food = food,
                    quantity = quantity,
                    unit = unit,
                    meal = draft.meal,
                    epochDay = draft.date.toEpochDay(),
                    loggedAt = loggedAtMillis,
                ),
            ),
        )
    }

    /** A guard against a pathological `sets`, matching the repository's own cap. */
    private const val MaxSets = 20
}
