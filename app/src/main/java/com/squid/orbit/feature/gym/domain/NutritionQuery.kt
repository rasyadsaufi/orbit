package com.squid.orbit.feature.gym.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiNutritionMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.ai.domain.resolve
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.MealType
import java.time.LocalDate

/**
 * Answering a question about food, from food that is already logged.
 *
 * ## Where every figure comes from
 *
 * `totalsOf`, and nowhere else. Not from this file, and above all not from the
 * model: a 1.7B model knows roughly what is in a nasi lemak, and that knowledge
 * must never reach a figure Orbit shows. Every number here is a sum over rows
 * the person logged, each of which carries its own snapshot taken from the
 * catalogue by `snapshotOf` at the moment it was saved.
 *
 * There is no multiplication, no division and no calorie arithmetic in this
 * file. It filters a list by day and by meal and hands it to `totalsOf`.
 *
 * ## The floor, carried forward rather than hidden
 *
 * `totalsOf` adds `0.0` for a macro the catalogue does not know and counts the
 * row in `entriesMissingMacros`. The resulting protein figure is therefore a
 * **floor, not a total** — and the existing Nutrition screen says so in those
 * words. [NutritionQueryResult] carries `totals` whole, missing-count included,
 * precisely so the answer can carry the same caveat. Reporting "112 g" when
 * three of the day's foods have no protein figure would be a confident wrong
 * answer, which is worse than an honest incomplete one.
 *
 * ## Why only whole days
 *
 * Because that is all the Nutrition domain has. `logsOn(epochDay)` is the only
 * read, `totalsOf` is the only sum, and there is no range aggregate anywhere in
 * the module. Rather than write a parallel multi-day total — which would be a
 * second nutrition calculation, the one thing Phase 6 must not create — a
 * question about food is answered for one day. [supports] says which periods
 * those are, and anything else is refused with a sentence rather than
 * approximated.
 */
@Immutable
data class NutritionQueryResult(
    val metric: AiNutritionMetric,
    val period: AiQueryPeriod,
    val date: LocalDate,
    /** The meal this was narrowed to, if the question named one. */
    val meal: MealType? = null,

    /** Whole, so the missing-macro count travels with the figures. */
    val totals: NutritionTotals = NutritionTotals(),
    /** Per-meal breakdown. Only for the summary metric. */
    val sections: List<MealSection> = emptyList(),
    /** The entries themselves. Only for the logs metric. */
    val entries: List<FoodLog> = emptyList(),
) {
    val isEmpty: Boolean get() = totals.isEmpty

    /**
     * Whether a macro figure in this result is a floor rather than a total.
     *
     * Calories are exempt: `caloriesKcal` is non-null on every food and every
     * log, so an energy figure is never short for want of a value.
     *
     * A day summary counts, because it *prints* macros even though it is not
     * itself a macro metric — a caveat attached to the figure matters, not to
     * the name of the question.
     */
    val macroFigureIsFloor: Boolean
        get() = !totals.macrosComplete && metric.reportsMacros

    /**
     * Whether a macro figure here carries no information at all.
     *
     * `totalsOf` adds `0.0` for an unknown macro, so a day where *every*
     * entry lacks a breakdown sums to `0.0` — which is a floor, truthfully,
     * and reads on screen as "you ate no protein", which is false.
     *
     * When this is true the card prints an em dash instead of the number. A
     * partial floor still shows its figure: "at least 39 g" is worth knowing,
     * "at least 0 g" is not.
     */
    val macroFigureIsUnknown: Boolean
        get() = metric.reportsMacros &&
            totals.entryCount > 0 &&
            totals.entriesMissingMacros == totals.entryCount
}

/** Why a food question has no answer. */
enum class NutritionQueryUnanswerable {
    /**
     * The period is not a single day.
     *
     * Nutrition stores and sums one day at a time, and inventing a multi-day
     * aggregate here would be a second set of nutrition arithmetic.
     */
    PeriodNotSupported,

    /** The sentence named a meal that is not one of the four. */
    UnknownMeal,
}

sealed interface NutritionQueryOutcome {
    data class Answered(val result: NutritionQueryResult) : NutritionQueryOutcome

    data class Unanswerable(
        val why: NutritionQueryUnanswerable,
        val said: String? = null,
        val period: AiQueryPeriod? = null,
    ) : NutritionQueryOutcome
}

/**
 * Whether this metric puts a macro figure on screen, and so can be short of a
 * value.
 *
 * The day summary is included because it prints protein, carbs and fat in its
 * lines. Calories and a plain list of entries are not: energy is never null,
 * and a list shows rows rather than a total.
 */
val AiNutritionMetric.reportsMacros: Boolean
    get() = this == AiNutritionMetric.ProteinTotal ||
        this == AiNutritionMetric.CarbsTotal ||
        this == AiNutritionMetric.FatTotal ||
        this == AiNutritionMetric.MealSummary

object NutritionQueryEngine {

    /**
     * The day a food question gets when the sentence did not say.
     *
     * Today. A food diary is a thing people ask about as they fill it in, and
     * every other default would be surprising.
     */
    val DefaultPeriod: AiQueryPeriod = AiQueryPeriod.Today

    /** The periods a food question can actually be answered for. */
    fun supports(period: AiQueryPeriod): Boolean = period.isSingleDay

    /**
     * Which day to read, or null when the period is not one day.
     *
     * Called before the logs are fetched, so an unsupported period costs no
     * database read at all.
     */
    fun dayFor(action: AiAction.QueryNutrition, today: LocalDate): LocalDate? {
        val period = action.period ?: DefaultPeriod
        if (!supports(period)) return null
        return period.resolve(today)?.start
    }

    fun run(
        action: AiAction.QueryNutrition,
        logs: List<FoodLog>,
        today: LocalDate,
    ): NutritionQueryOutcome {
        val period = action.period ?: DefaultPeriod
        if (!supports(period)) {
            return NutritionQueryOutcome.Unanswerable(
                NutritionQueryUnanswerable.PeriodNotSupported,
                period = period,
            )
        }
        val date = period.resolve(today)?.start ?: today

        val saidMeal = action.meal?.trim()?.takeIf { it.isNotEmpty() }
        val meal = if (saidMeal == null) {
            null
        } else {
            // The same cue table the logging path uses, so "sarapan" means
            // breakfast in a question exactly as it does in an entry.
            GymAiResolve.meal(saidMeal)
                ?: return NutritionQueryOutcome.Unanswerable(
                    NutritionQueryUnanswerable.UnknownMeal,
                    said = saidMeal,
                )
        }

        val scoped = if (meal == null) logs else logs.filter { it.mealType == meal }

        return NutritionQueryOutcome.Answered(
            NutritionQueryResult(
                metric = action.metric,
                period = period,
                date = date,
                meal = meal,
                // The one call that produces a figure. Everything the card
                // shows is read off this object.
                totals = totalsOf(scoped),
                sections = if (action.metric == AiNutritionMetric.MealSummary) {
                    mealSections(scoped)
                } else {
                    emptyList()
                },
                entries = if (action.metric == AiNutritionMetric.FoodLogs) {
                    scoped.sortedWith(compareBy({ it.loggedAt }, { it.id }))
                } else {
                    emptyList()
                },
            ),
        )
    }
}
