package com.squid.orbit.feature.ai.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * The vocabulary of a question, and the one place a period becomes two dates.
 *
 * ## What a query action is allowed to be
 *
 * A **plan**, never an answer. Everything in this file is an enum or a pair of
 * `LocalDate`s: there is no figure here, no total, no formula and nothing the
 * model supplied beyond a word from a fixed list. The model's entire
 * contribution to "berapa aku spend minyak bulan ni" is
 * `metric=expense, category="minyak", period=this_month` — three enum-or-string
 * values. Every number in the answer is computed afterwards by the owning
 * feature's own shipping code, from rows in that feature's own database.
 *
 * That split is the whole of Phase 6. It is why the metrics are small closed
 * enums rather than free text: a metric Orbit cannot compute deterministically
 * is a metric the schema refuses to express.
 *
 * ## Why the model is never asked for a date
 *
 * "bulan ni" is a label. Turning it into 1–31 October is calendar arithmetic
 * with a week-start preference in it, and a 1.7B model doing arithmetic is the
 * thing this whole design exists to avoid. So the model says `this_month` and
 * [AiQueryPeriod.resolve] says what that means, from a `today` the caller
 * passes in — the same `today` the proposal was validated against.
 */
enum class AiQueryPeriod(val wire: String, val label: String) {
    Today("today", "Today"),
    Yesterday("yesterday", "Yesterday"),

    /** Future-facing, and only meaningful for events. */
    Tomorrow("tomorrow", "Tomorrow"),

    ThisWeek("this_week", "This week"),
    LastWeek("last_week", "Last week"),
    ThisMonth("this_month", "This month"),
    LastMonth("last_month", "Last month"),
    AllTime("all_time", "All time"),
    ;

    /** Whether this period is a single calendar day. */
    val isSingleDay: Boolean
        get() = this == Today || this == Yesterday || this == Tomorrow

    companion object {
        /** Null for anything not on the list — the caller rejects rather than defaults. */
        fun fromWire(wire: String): AiQueryPeriod? = entries.firstOrNull { it.wire == wire }

        val allWireNames: List<String> = entries.map { it.wire }
    }
}

/**
 * An inclusive span of local days.
 *
 * Inclusive at both ends because every existing Orbit filter is — `between`
 * in Money, `DayWindow` in Gym — and a half-open range mixed in among them is
 * how a month quietly loses its last day.
 */
data class AiDateRange(val start: LocalDate, val endInclusive: LocalDate) {

    /** Whether [date] falls inside, both ends counted. */
    fun contains(date: LocalDate): Boolean =
        !date.isBefore(start) && !date.isAfter(endInclusive)

    /** Epoch-day bounds, for the tables that store a day rather than an instant. */
    val startEpochDay: Long get() = start.toEpochDay()
    val endEpochDayInclusive: Long get() = endInclusive.toEpochDay()

    val isSingleDay: Boolean get() = start == endInclusive
}

/**
 * Turns a period label into real dates.
 *
 * [firstDayOfWeek] is taken from Gym's own settings where a Gym query resolves
 * one, and defaults to Monday elsewhere, which is what every other week
 * calculation in Orbit already assumes.
 *
 * [AiQueryPeriod.AllTime] is deliberately **not** representable as a range: a
 * made-up lower bound (the epoch, or a thousand years back) would be a lie that
 * every caller then has to remember is a lie. Null means "do not filter", and
 * the engines read it that way.
 */
fun AiQueryPeriod.resolve(
    today: LocalDate,
    firstDayOfWeek: Int = DayOfWeek.MONDAY.value,
): AiDateRange? {
    val weekStart = DayOfWeek.of(firstDayOfWeek.coerceIn(1, 7))
    return when (this) {
        AiQueryPeriod.Today -> AiDateRange(today, today)
        AiQueryPeriod.Yesterday -> today.minusDays(1).let { AiDateRange(it, it) }
        AiQueryPeriod.Tomorrow -> today.plusDays(1).let { AiDateRange(it, it) }

        AiQueryPeriod.ThisWeek -> {
            val start = today.with(TemporalAdjusters.previousOrSame(weekStart))
            AiDateRange(start, start.plusDays(6))
        }

        AiQueryPeriod.LastWeek -> {
            val start = today
                .with(TemporalAdjusters.previousOrSame(weekStart))
                .minusWeeks(1)
            AiDateRange(start, start.plusDays(6))
        }

        AiQueryPeriod.ThisMonth -> AiDateRange(
            today.withDayOfMonth(1),
            today.with(TemporalAdjusters.lastDayOfMonth()),
        )

        AiQueryPeriod.LastMonth -> {
            val month = today.minusMonths(1)
            AiDateRange(
                month.withDayOfMonth(1),
                month.with(TemporalAdjusters.lastDayOfMonth()),
            )
        }

        AiQueryPeriod.AllTime -> null
    }
}

// --------------------------------------------------------------- the metrics

/**
 * What a Money question is asking for.
 *
 * Five, and each one maps to something `MoneyCalc` already computes. There is
 * deliberately no `average`, no `biggest_category`, no `compared_to_last_month`
 * — not because they would be hard, but because each would be a figure with a
 * definition, and a definition that lives in the query layer is a second
 * accounting rule.
 */
enum class AiMoneyMetric(val wire: String) {
    /** Real EXPENSE rows only. Transfers and corrections excluded. */
    ExpenseTotal("expense"),

    /** Real INCOME rows only. */
    IncomeTotal("income"),

    /** Income − expenses, by `PeriodSummary.netCents`. */
    NetCashFlow("net"),

    /** How many matching rows there are. */
    TransactionCount("count"),

    /** The matching rows themselves. */
    Transactions("list"),
    ;

    companion object {
        fun fromWire(wire: String): AiMoneyMetric? = entries.firstOrNull { it.wire == wire }
        val allWireNames: List<String> = entries.map { it.wire }
    }
}

/** What a Notes question is asking for. Two, because Notes stores two things. */
enum class AiNotesMetric(val wire: String) {
    /** Deterministic substring search over note bodies. */
    NotesSearch("notes"),

    /** Dated events in a window. */
    EventsList("events"),
    ;

    companion object {
        fun fromWire(wire: String): AiNotesMetric? = entries.firstOrNull { it.wire == wire }
        val allWireNames: List<String> = entries.map { it.wire }
    }
}

/**
 * What a Gym question is asking for.
 *
 * Every one of these is already computed by `WorkoutCalc` or `GymProgress`.
 * Note what is absent: no `estimated_1rm` as a separate metric, because
 * `PersonalRecord` already carries both the heaviest lift and the best
 * estimated 1RM and the domain decides which is the headline for a given
 * tracking type. Asking the model to choose between them would be asking it to
 * know Orbit's PR semantics.
 */
enum class AiGymMetric(val wire: String) {
    /** Finished sessions in the window. */
    WorkoutCount("workouts"),

    /** Completed working sets of one exercise. */
    ExerciseSetCount("sets"),

    /** Heaviest weight lifted, for an exercise that uses weight. */
    MaxWeight("max_weight"),

    /** The exercise's record, as the Gym domain defines it. */
    PersonalRecord("pr"),

    /** Volume, in the domain's own gram-reps. */
    Volume("volume"),

    /** The sessions themselves. */
    History("history"),
    ;

    companion object {
        fun fromWire(wire: String): AiGymMetric? = entries.firstOrNull { it.wire == wire }
        val allWireNames: List<String> = entries.map { it.wire }
    }
}

/**
 * What a Nutrition question is asking for.
 *
 * All of these come from `totalsOf`, which is the one place a food figure is
 * ever summed. There is no metric here that the model could answer from its own
 * knowledge of food, because every one of them is a sum over rows the person
 * logged.
 */
enum class AiNutritionMetric(val wire: String) {
    CaloriesTotal("calories"),
    ProteinTotal("protein"),
    CarbsTotal("carbs"),
    FatTotal("fat"),

    /** The logged entries themselves. */
    FoodLogs("logs"),

    /** Every figure for the day, broken down by meal. */
    MealSummary("summary"),
    ;

    companion object {
        fun fromWire(wire: String): AiNutritionMetric? = entries.firstOrNull { it.wire == wire }
        val allWireNames: List<String> = entries.map { it.wire }
    }
}
