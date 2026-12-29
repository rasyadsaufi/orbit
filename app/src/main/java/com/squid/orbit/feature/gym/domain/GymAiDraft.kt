package com.squid.orbit.feature.gym.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.PortionUnit
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WorkoutSet
import com.squid.orbit.feature.gym.data.WeightUnit
import java.time.LocalDate

/**
 * What Orbit read out of a sentence, as something a person can edit.
 *
 * Two kinds, because the Gym module logs two kinds of thing and they share a
 * sheet, a state machine and a save boundary but nothing else. A workout draft
 * is a list of sets whose fields depend on a tracking type; a food draft is one
 * catalogue row, a quantity and a unit.
 *
 * ## Why the numbers are strings
 *
 * Because this is what is on screen, and what is on screen is a text field. A
 * draft holding `weightGrams: Long` would have to decide what "62." means while
 * somebody is still typing it, and would have to re-render their keystrokes
 * through a formatter. The parsing goes through `parseWeightInput`,
 * `parseDurationInput` and `parseDistanceInput` — the same functions the manual
 * logger uses, so "62.5", "1:30" and "5km" mean the same here as there.
 *
 * ## Why the reading is kept beside the values
 *
 * [WorkoutReading] and [FoodReading] hold what the *model* said and how Orbit
 * resolved it. The values beside them are what will be saved. Keeping both is
 * what lets the preview say "suggested — check it" rather than presenting a
 * guess as a fact, and what lets it say "no exercise called squats" instead of
 * silently logging something else.
 *
 * ## It is inert
 *
 * No repository, no DAO, no `Context`, no clock, and — for food — no nutrition
 * figure of its own. Turning one of these into rows is [GymAiBridge]'s job, and
 * writing those rows is the caller's.
 */
@Immutable
sealed interface GymAiDraft {

    /** Whether Save may be pressed. */
    val canConfirm: Boolean

    /** What is stopping Save, in the order a person would fix it. */
    fun problems(): List<String>

    /**
     * Sets performed on one movement.
     *
     * [trackingType] is a snapshot of the resolved exercise's own type and is
     * null while no exercise is resolved — which is why [canConfirm] is false
     * then rather than falling back to weight-and-reps. A plank is not a bench
     * press with the weight left blank.
     */
    @Immutable
    data class Workout(
        val exerciseId: Long?,
        /** The resolved row's name, or the word the model used. For display only. */
        val exerciseName: String,
        val trackingType: TrackingType?,
        val sets: List<GymAiSetDraft>,
        val date: LocalDate,
        /** The unit the person reads and types weights in. From Gym settings. */
        val weightUnit: WeightUnit,
        val reading: WorkoutReading,
    ) : GymAiDraft {

        /**
         * Saveable when an exercise is resolved and at least one set records
         * something its own tracking type counts.
         *
         * The type is the whole of it. A set with 60 kg and 8 reps is complete
         * for [TrackingType.WEIGHT_REPS] and *empty* for
         * [TrackingType.DURATION], and the second case is not an edge — it is
         * what "plank 60kg 8 reps" would be if the model misread a sentence.
         */
        override val canConfirm: Boolean
            get() {
                val type = trackingType ?: return false
                if (exerciseId == null) return false
                return sets.any { it.isComplete(type, weightUnit) }
            }

        override fun problems(): List<String> = buildList {
            if (exerciseId == null) {
                add(
                    when (reading.exercise.match) {
                        GymAiMatch.Unknown ->
                            "No exercise called “${reading.exercise.said}”. Choose one."
                        GymAiMatch.Ambiguous ->
                            "More than one exercise matches “${reading.exercise.said}”. Choose one."
                        else -> "Choose the exercise."
                    },
                )
            }
            val type = trackingType
            if (type != null && sets.none { it.isComplete(type, weightUnit) }) {
                add(missingFieldSentence(type))
            }
        }

        /** The sets that will actually be written. */
        fun completedSets(): List<GymAiSetDraft> {
            val type = trackingType ?: return emptyList()
            return sets.filter { it.isComplete(type, weightUnit) }
        }

        private fun missingFieldSentence(type: TrackingType): String = when (type) {
            TrackingType.WEIGHT_REPS -> "Add the weight and the reps."
            TrackingType.BODYWEIGHT_REPS -> "Add the reps."
            TrackingType.REPS_ONLY -> "Add the reps."
            TrackingType.DURATION -> "Add how long you held it."
            TrackingType.DISTANCE_DURATION -> "Add the distance or the time."
        }

        // ------------------------------------------------------------ editing

        fun withExercise(id: Long, name: String, type: TrackingType): Workout = copy(
            exerciseId = id,
            exerciseName = name,
            // Changing the exercise can change which fields mean anything, and
            // the values the person already typed are kept rather than cleared:
            // nothing is lost, and the validity test simply asks the new type.
            trackingType = type,
        )

        fun withDate(value: LocalDate): Workout = copy(date = value)

        fun withSet(index: Int, set: GymAiSetDraft): Workout {
            if (index !in sets.indices) return this
            return copy(sets = sets.toMutableList().also { it[index] = set })
        }

        /** Appends a set, pre-filled from the last one — as the manual logger does. */
        fun withAddedSet(): Workout =
            copy(sets = sets + (sets.lastOrNull() ?: GymAiSetDraft()))

        fun withoutSet(index: Int): Workout {
            if (index !in sets.indices || sets.size <= 1) return this
            return copy(sets = sets.toMutableList().also { it.removeAt(index) })
        }
    }

    /**
     * One food, eaten.
     *
     * ## There is no nutrition field here
     *
     * Not optional — absent. The calories and macros of this entry are whatever
     * [foodId]'s row says they are, copied by `snapshotOf` at save time, and
     * there is nowhere in this type for a different number to come from. A
     * preview showing figures reads them from the resolved catalogue row; it is
     * not told them.
     */
    @Immutable
    data class FoodEntry(
        val foodId: Long?,
        /** The resolved row's name, or the word the model used. For display only. */
        val foodName: String,
        val quantityText: String,
        val unit: PortionUnit?,
        val meal: MealType,
        val date: LocalDate,
        val reading: FoodReading,
    ) : GymAiDraft {

        /** The quantity, or null while the text is not a usable number. */
        val quantity: Double?
            get() = quantityText.trim().replace(",", ".").toDoubleOrNull()
                ?.takeIf { isValidQuantity(it) }

        override val canConfirm: Boolean
            get() = foodId != null && unit != null && quantity != null

        override fun problems(): List<String> = buildList {
            if (foodId == null) {
                add(
                    when (reading.food.match) {
                        GymAiMatch.Unknown ->
                            "No food called “${reading.food.said}” in your catalogue. " +
                                "Choose one, or add it first."
                        GymAiMatch.Ambiguous ->
                            "More than one food matches “${reading.food.said}”. Choose which."
                        else -> "Choose the food."
                    },
                )
            }
            if (quantityText.isBlank()) {
                add("Add how much.")
            } else if (quantity == null) {
                add("“$quantityText” is not an amount Orbit can read.")
            }
            if (foodId != null && unit == null) {
                add(
                    reading.unit?.let { "“$it” is not a unit this food can be measured in." }
                        ?: "Choose the unit.",
                )
            }
        }

        // ------------------------------------------------------------ editing

        fun withQuantity(text: String): FoodEntry = copy(quantityText = text)

        fun withUnit(value: PortionUnit): FoodEntry = copy(unit = value)

        fun withMeal(value: MealType): FoodEntry = copy(meal = value)

        fun withDate(value: LocalDate): FoodEntry = copy(date = value)
    }
}

/**
 * One set, as typed.
 *
 * All four fields, whatever the tracking type: a draft that dropped the fields
 * its current type does not use would lose them when somebody corrected the
 * exercise, and correcting the exercise is the most likely edit on this sheet.
 * Which fields *count* is [isComplete]'s question, asked of the type.
 */
@Immutable
data class GymAiSetDraft(
    /** In the user's own weight unit, as typed. Parsed with `parseWeightInput`. */
    val weightText: String = "",
    val repsText: String = "",
    /** `mm:ss` or plain seconds. Parsed with `parseDurationInput`. */
    val durationText: String = "",
    /** Kilometres, as the manual logger's field takes them. `parseDistanceInput`. */
    val distanceText: String = "",
) {
    fun weightGrams(unit: WeightUnit): Long? =
        weightText.trim().takeIf { it.isNotEmpty() }?.let { parseWeightInput(it, unit) }

    val reps: Int? get() = repsText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()

    val durationSeconds: Int?
        get() = durationText.trim().takeIf { it.isNotEmpty() }?.let { parseDurationInput(it) }

    val distanceMetres: Int?
        get() = distanceText.trim().takeIf { it.isNotEmpty() }?.let { parseDistanceInput(it) }

    /** Applies the same completion policy as the workout repository. */
    fun isComplete(type: TrackingType, unit: WeightUnit): Boolean {
        val weight = weightGrams(unit)
        if (type.usesWeight && weightText.isNotBlank() && weight == null) return false
        val set = WorkoutSet(
            workoutExerciseId = 0,
            position = 0,
            weightGrams = weight ?: 0,
            reps = reps ?: 0,
            durationSeconds = durationSeconds ?: 0,
            distanceMetres = distanceMetres ?: 0,
        )
        return set.canComplete(type)
    }
}

/** What the model said about a workout, and what Orbit made of it. */
@Immutable
data class WorkoutReading(
    val exercise: GymAiResolution,
    /** Whether the sentence described its sets individually. */
    val setsWereListed: Boolean,
    val dateWasSaid: Boolean,
    /** Deterministic corrections `AiIntent.reconcile` made, verbatim. */
    val corrections: List<String> = emptyList(),
)

/** What the model said about a food, and what Orbit made of it. */
@Immutable
data class FoodReading(
    val food: GymAiResolution,
    /** The unit word the model used, kept so a refused one can be named. */
    val unit: String? = null,
    val quantityWasSaid: Boolean,
    val mealWasSaid: Boolean,
    val dateWasSaid: Boolean,
    /**
     * Whether the sentence looks like it named more than one food.
     *
     * `add_food_log` carries one food, so "2 telur dengan nasi dan ayam"
     * produces a proposal about whichever one the model latched onto — and
     * saving that silently would lose the other two without anything on screen
     * saying so. This flag exists so the preview can say it out loud. It is a
     * deterministic cue check, not an attempt to parse the rest of the meal:
     * Orbit says "there may be more here" and leaves the person to log it.
     */
    val mayListMoreFoods: Boolean = false,
    val corrections: List<String> = emptyList(),
)
