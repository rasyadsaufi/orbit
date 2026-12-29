package com.squid.orbit.feature.gym.domain

import com.squid.orbit.core.ui.QueryCard
import com.squid.orbit.core.ui.QueryDomain
import com.squid.orbit.core.ui.QueryLine
import com.squid.orbit.core.ui.QueryRow
import com.squid.orbit.feature.ai.domain.AiGymMetric
import com.squid.orbit.feature.ai.domain.AiNutritionMetric
import com.squid.orbit.feature.gym.data.label
import java.time.LocalDate

/**
 * Training and food results, as cards.
 *
 * Pure on purpose: no Compose in reach, so the choices below — which figure a
 * record headline is, when a macro total is a floor, what to say when a plank
 * has no weight — are compiled and tested off-device like any other logic.
 *
 * Every figure is printed by the module's own formatter. `formatGrams` is the
 * one worth naming: it prints an em dash for an unknown macro rather than a
 * zero, which is the convention the Nutrition screen already uses.
 */

// ------------------------------------------------------------------ training

fun trainingCardOf(outcome: GymQueryOutcome): QueryCard = when (outcome) {
    is GymQueryOutcome.Unanswerable -> QueryCard(
        domain = QueryDomain.Gym,
        title = when (outcome.why) {
            GymQueryUnanswerable.UnknownExercise -> "Exercise not found"
            GymQueryUnanswerable.ExerciseNotSaid -> "Which exercise?"
            GymQueryUnanswerable.MetricNotTracked -> "Not tracked for this exercise"
        },
        empty = when (outcome.why) {
            GymQueryUnanswerable.UnknownExercise ->
                "There is no exercise called “${outcome.said}” in your library."
            GymQueryUnanswerable.ExerciseNotSaid ->
                "That question needs an exercise. Try “PR bench aku”."
            GymQueryUnanswerable.MetricNotTracked ->
                // The honest answer, rather than 0 kg — which would read as a
                // real one. `TrackingRules` decided this, not the sheet.
                "${outcome.exercise?.name} is tracked by " +
                    "${outcome.trackingType?.label()?.lowercase()}, so Orbit has no " +
                    "weight for it."
        },
    )

    is GymQueryOutcome.Answered -> trainingAnswer(outcome.result)
}

private fun trainingAnswer(result: GymQueryResult): QueryCard {
    val base = when (result.metric) {
        AiGymMetric.WorkoutCount -> "Workouts"
        AiGymMetric.ExerciseSetCount -> "Sets"
        AiGymMetric.MaxWeight -> "Heaviest weight"
        AiGymMetric.PersonalRecord -> "Record"
        AiGymMetric.Volume -> "Volume"
        AiGymMetric.History -> "History"
    }
    val title = result.exercise?.let { "${it.name} · $base" } ?: base

    val empty = if (result.isEmpty) {
        result.exercise?.let { "No ${it.name} history found." }
            ?: "Nothing logged for this period."
    } else {
        null
    }

    return QueryCard(
        domain = QueryDomain.Gym,
        title = title,
        period = result.period.label,
        headline = when {
            empty != null -> null
            result.metric == AiGymMetric.WorkoutCount -> result.workoutCount.toString()
            result.metric == AiGymMetric.ExerciseSetCount -> result.setCount.toString()
            result.metric == AiGymMetric.Volume -> formatVolume(result.volumeGramReps, result.unit)
            result.metric == AiGymMetric.MaxWeight ->
                result.record?.let { formatWeight(it.heaviestGrams, result.unit) }
            // The domain's own headline for this tracking type: a weight for a
            // barbell lift, a hold for a plank, a distance for a run. Never
            // this file deciding which figure a record is.
            result.metric == AiGymMetric.PersonalRecord ->
                result.record?.let { personalRecordHeadline(it, result.unit) }
            else -> null
        },
        support = when {
            empty != null -> null
            result.metric == AiGymMetric.WorkoutCount ->
                if (result.workoutCount == 1) "session" else "sessions"
            result.metric == AiGymMetric.ExerciseSetCount ->
                if (result.setCount == 1) "completed set" else "completed sets"
            result.metric == AiGymMetric.MaxWeight ->
                result.record?.let { "on " + formatDay(it.heaviestAt.toLocalDate()) }
            else -> null
        },
        lines = result.record
            ?.takeIf { result.metric == AiGymMetric.PersonalRecord }
            ?.let { record ->
                buildList {
                    if (record.heaviestGrams > 0L) {
                        add(QueryLine("Heaviest", formatWeight(record.heaviestGrams, result.unit)))
                    }
                    if (record.bestOneRepMaxGrams > 0L) {
                        // Labelled as an estimate, because that is what the
                        // domain calls it — calling it a PR would overstate it.
                        add(
                            QueryLine(
                                "Best estimated 1RM",
                                formatWeight(record.bestOneRepMaxGrams, result.unit),
                            ),
                        )
                    }
                    add(QueryLine("Working sets", record.totalSets.toString()))
                }
            }
            .orEmpty(),
        rows = result.sessions.map { detail ->
            QueryRow(
                title = detail.session.name,
                supporting = formatDay(detail.startedAt.toLocalDate()),
                trailing = formatVolume(detail.volumeGramReps, result.unit),
            )
        },
        empty = empty,
    )
}

// ---------------------------------------------------------------- nutrition

fun foodCardOf(outcome: NutritionQueryOutcome, today: LocalDate): QueryCard =
    when (outcome) {
        is NutritionQueryOutcome.Unanswerable -> QueryCard(
            domain = QueryDomain.Nutrition,
                title = when (outcome.why) {
                NutritionQueryUnanswerable.PeriodNotSupported -> "One day at a time"
                NutritionQueryUnanswerable.UnknownMeal -> "Meal not found"
            },
            empty = when (outcome.why) {
                NutritionQueryUnanswerable.PeriodNotSupported ->
                    "Orbit totals food a day at a time. Ask about today or yesterday."
                NutritionQueryUnanswerable.UnknownMeal ->
                    "“${outcome.said}” is not one of breakfast, lunch, dinner or snack."
            },
        )

        is NutritionQueryOutcome.Answered -> foodAnswer(outcome.result, today)
    }

private fun foodAnswer(result: NutritionQueryResult, today: LocalDate): QueryCard {
    val totals = result.totals
    val base = when (result.metric) {
        AiNutritionMetric.CaloriesTotal -> "Calories"
        AiNutritionMetric.ProteinTotal -> "Protein"
        AiNutritionMetric.CarbsTotal -> "Carbs"
        AiNutritionMetric.FatTotal -> "Fat"
        AiNutritionMetric.FoodLogs -> "Food log"
        AiNutritionMetric.MealSummary -> "Day summary"
    }
    val title = result.meal?.let { "${it.label()} · $base" } ?: base

    val empty = if (result.isEmpty) {
        result.meal?.let { "Nothing logged for ${it.label().lowercase()}." }
            ?: "Nothing logged for this day."
    } else {
        null
    }

    return QueryCard(
        domain = QueryDomain.Nutrition,
        title = title,
        period = formatDiaryDate(result.date, today),
        headline = when {
            empty != null -> null
            result.metric == AiNutritionMetric.CaloriesTotal -> formatKcal(totals.caloriesKcal)
            // `formatGrams(null)` is the module's em dash. A day where every
            // entry lacks a breakdown sums to 0.0, and "0 g" would say the
            // person ate none when the truth is that nobody knows.
            result.metric == AiNutritionMetric.ProteinTotal -> macro(result, totals.proteinG)
            result.metric == AiNutritionMetric.CarbsTotal -> macro(result, totals.carbsG)
            result.metric == AiNutritionMetric.FatTotal -> macro(result, totals.fatG)
            else -> null
        },
        support = if (empty != null) {
            null
        } else {
            if (totals.entryCount == 1) "1 entry" else "${totals.entryCount} entries"
        },
        /*
         * The floor, said out loud.
         *
         * `totalsOf` adds 0.0 for a macro the catalogue does not know and
         * counts the row instead. So a protein figure can be short, and a
         * figure that is short without saying so is the worst thing this
         * feature could produce. Calories are exempt: energy is never null.
         */
        caveat = when {
            result.macroFigureIsUnknown ->
                "None of ${totals.entryCount} entries have a macro breakdown, so Orbit " +
                    "has no figure for this."
            result.macroFigureIsFloor ->
                "${totals.entriesMissingMacros} of ${totals.entryCount} entries have no " +
                    "full macro breakdown, so this is a floor."
            else -> null
        },
        lines = if (result.metric == AiNutritionMetric.MealSummary && empty == null) {
            listOf(
                QueryLine("Calories", formatKcal(totals.caloriesKcal)),
                QueryLine("Protein", macro(result, totals.proteinG)),
                QueryLine("Carbs", macro(result, totals.carbsG)),
                QueryLine("Fat", macro(result, totals.fatG)),
            )
        } else {
            emptyList()
        },
        rows = result.entries.map { log ->
            QueryRow(
                title = log.foodName,
                supporting = log.mealType.label() + " · " + formatQuantity(log),
                trailing = formatKcal(log.nutrients().caloriesKcal),
            )
        },
        empty = empty,
    )
}

/**
 * A macro figure, or an em dash when there is nothing behind it.
 *
 * `NutritionTotals` carries non-null doubles, because `totalsOf` adds `0.0`
 * for an unknown and counts the row instead. That makes a partial sum a floor,
 * which is worth showing — and a *total* absence a zero, which is not.
 */
private fun macro(result: NutritionQueryResult, value: Double): String =
    if (result.macroFigureIsUnknown) formatGrams(null) else formatGrams(value)
