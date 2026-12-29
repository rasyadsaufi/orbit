package com.squid.orbit.feature.money.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.money.data.Budget
import com.squid.orbit.feature.money.data.BudgetType
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * The single authoritative budget calculation layer.
 *
 * Budget cards, Budget detail and the featured card on Money home all call these
 * functions. Nothing anywhere computes budget progress a second way, and no
 * running total is stored — [progressOf] reads the ledger every time, so a
 * budget can never disagree with the transactions behind it.
 *
 * ## What counts, and exactly once
 *
 * A transaction contributes to a budget when all of these hold:
 *
 * 1. Its **direction matches the budget type** — expenses feed an expense
 *    budget, income feeds a savings budget. Transfers feed neither: moving money
 *    between your own pockets is not spending and not earning. Balance
 *    corrections feed neither either, for the same reason.
 * 2. It falls **inside the budget's window**.
 * 3. It is **either** explicitly assigned to this budget **or** — only when it
 *    carries no budget at all — its category is one of the budget's category
 *    rules.
 *
 * Point 3 is the anti-double-counting rule, and the precedence is deliberate:
 * an explicit assignment always wins and is *exclusive*. A transaction tagged to
 * budget A never also counts toward budget B through a category rule, and a
 * transaction tagged to A counts toward A once even if A also lists its category.
 */

enum class BudgetPeriodUnit(val key: String, val singular: String, val plural: String) {
    Week("WEEK", "week", "weeks"),
    Month("MONTH", "month", "months"),
    ;

    fun label(count: Int): String = if (count == 1) singular else plural

    companion object {
        fun of(key: String): BudgetPeriodUnit =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: Month
    }
}

/** The window a `/ n unit` rule produces from a start date. End is inclusive. */
fun budgetEndFor(start: LocalDate, count: Int, unit: BudgetPeriodUnit): LocalDate {
    val safeCount = count.coerceAtLeast(1).toLong()
    val exclusiveEnd = when (unit) {
        BudgetPeriodUnit.Week -> start.plusWeeks(safeCount)
        BudgetPeriodUnit.Month -> start.plusMonths(safeCount)
    }
    return exclusiveEnd.minusDays(1)
}

/** The anchor the repeating schedule is measured from. Never moves. */
val Budget.startDate: LocalDate get() = LocalDate.ofEpochDay(startEpochDay)

/** End of the budget's **first** window. See [activePeriod] for the live one. */
val Budget.endDate: LocalDate get() = LocalDate.ofEpochDay(endEpochDay)

val Budget.unit: BudgetPeriodUnit get() = BudgetPeriodUnit.of(periodUnit)

val Budget.isSavings: Boolean get() = type == BudgetType.SAVINGS

/**
 * One occurrence of a budget's schedule.
 *
 * ## Why a budget has periods rather than one window
 *
 * "RM100 / 1 month beginning 1 September" is a **repeating** rule, not a single
 * window that expires. Treating the stored `startEpochDay`/`endEpochDay` pair as
 * the only window is what produced the bug this class was written to fix: once
 * that first window had passed, every new transaction fell outside it, so the
 * budget read `RM0.00 spent` forever and nothing the user entered could ever
 * change it.
 *
 * The stored pair is now the **anchor** — period 0 — and every later period is
 * derived from the same `periodCount`/`periodUnit` rule. A well-formed budget's
 * period 0 is exactly its stored window, so nothing shifts for budgets whose
 * first period is still running.
 */
@Immutable
data class BudgetPeriod(
    val start: LocalDate,
    val endInclusive: LocalDate,
    /** 0 is the window the budget was created with; 1 is the next one, and so on. */
    val index: Int,
) {
    /** Inclusive length, in days. */
    val days: Long get() = (endInclusive.toEpochDay() - start.toEpochDay() + 1).coerceAtLeast(1L)

    fun contains(date: LocalDate): Boolean =
        !date.isBefore(start) && !date.isAfter(endInclusive)
}

private fun Budget.periodStartAt(index: Int): LocalDate {
    val steps = periodCount.coerceAtLeast(1).toLong() * index.toLong()
    return when (unit) {
        BudgetPeriodUnit.Week -> startDate.plusWeeks(steps)
        BudgetPeriodUnit.Month -> startDate.plusMonths(steps)
    }
}

/** The [index]-th occurrence of this budget's schedule. */
fun budgetPeriodAt(budget: Budget, index: Int): BudgetPeriod {
    val i = index.coerceAtLeast(0)
    return BudgetPeriod(
        start = budget.periodStartAt(i),
        endInclusive = budget.periodStartAt(i + 1).minusDays(1),
        index = i,
    )
}

/**
 * The occurrence that contains [today] — the period every screen reports on.
 *
 * A date before the budget begins returns the first period, so a budget created
 * for next month shows next month rather than a window in the past.
 */
fun activePeriod(budget: Budget, today: LocalDate = LocalDate.now()): BudgetPeriod {
    if (today.isBefore(budget.startDate)) return budgetPeriodAt(budget, 0)

    val count = budget.periodCount.coerceAtLeast(1).toLong()
    // Close enough in one step; the loops below only ever fix month-length and
    // leap-day drift, so they run at most once or twice.
    val estimate = when (budget.unit) {
        BudgetPeriodUnit.Week -> ChronoUnit.WEEKS.between(budget.startDate, today) / count
        BudgetPeriodUnit.Month -> ChronoUnit.MONTHS.between(budget.startDate, today) / count
    }.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    var period = budgetPeriodAt(budget, estimate)
    var guard = 0
    while (today.isAfter(period.endInclusive) && guard < 64) {
        period = budgetPeriodAt(budget, period.index + 1)
        guard++
    }
    while (today.isBefore(period.start) && period.index > 0 && guard < 64) {
        period = budgetPeriodAt(budget, period.index - 1)
        guard++
    }
    return period
}

/** Plain-language schedule, for the note under a rolled-over period's dates. */
fun Budget.scheduleLabel(): String = when {
    periodCount <= 1 && unit == BudgetPeriodUnit.Week -> "repeats weekly"
    periodCount <= 1 -> "repeats monthly"
    else -> "repeats every $periodCount ${unit.plural}"
}

/** The transaction direction this budget is made of. */
val Budget.countedType: TxnType
    get() = if (isSavings) TxnType.INCOME else TxnType.EXPENSE

/**
 * Whether this transaction feeds this budget. Direction and the explicit-wins
 * precedence rule live here and nowhere else.
 */
fun Txn.qualifiesFor(budget: Budget): Boolean {
    if (type != budget.countedType) return false
    return when {
        // Explicit assignment is exclusive: tagged to this budget or to no budget.
        budgetId != null -> budgetId == budget.id
        else -> categoryId != null && categoryId in budget.categoryIds
    }
}

/**
 * Every qualifying transaction inside [period], newest first.
 *
 * This is the primary form: a screen resolves the period **once** and passes it
 * to the hero, the donut, the chart and the list, so they cannot disagree with
 * each other even if the clock crosses midnight mid-render.
 */
fun contributionsIn(budget: Budget, txns: List<Txn>, period: BudgetPeriod): List<Txn> =
    txns
        .between(period.start, period.endInclusive)
        .filter { it.qualifiesFor(budget) }
        .sortedByDescending { it.timestamp }

/** Qualifying transactions in the period that contains [today]. */
fun contributionsTo(
    budget: Budget,
    txns: List<Txn>,
    today: LocalDate = LocalDate.now(),
): List<Txn> = contributionsIn(budget, txns, activePeriod(budget, today))

@Immutable
data class BudgetProgress(
    val type: BudgetType,
    /** Spent, for an expense budget. Saved, for a savings budget. */
    val amountCents: Long,
    /** The limit, or the target. */
    val targetCents: Long,
    val contributionCount: Int,
) {
    /** Can go negative on an expense budget — that is the overspend. */
    val remainingCents: Long get() = targetCents - amountCents

    /** 0f..1f for the bar. A blown budget shows a full bar, not an overflowing one. */
    val fraction: Float
        get() = if (targetCents <= 0L) 0f
        else (amountCents.toFloat() / targetCents.toFloat()).coerceIn(0f, 1f)

    /** Unclamped, for "137% of limit" style readouts. */
    val rawFraction: Float
        get() = if (targetCents <= 0L) 0f else amountCents.toFloat() / targetCents.toFloat()

    val isOverBudget: Boolean get() = type == BudgetType.EXPENSE && amountCents > targetCents
    val goalReached: Boolean get() = type == BudgetType.SAVINGS && amountCents >= targetCents && targetCents > 0L
    val hasActivity: Boolean get() = contributionCount > 0
}

/** The one definition of how far along a budget is, over one period. */
fun progressIn(budget: Budget, txns: List<Txn>, period: BudgetPeriod): BudgetProgress {
    val contributions = contributionsIn(budget, txns, period)
    return BudgetProgress(
        type = budget.type,
        amountCents = contributions.sumOf { it.amountCents },
        targetCents = budget.limitCents,
        contributionCount = contributions.size,
    )
}

/**
 * Progress over the period that contains [today].
 *
 * Every budget surface in the app funnels through here — the card on the Budgets
 * tab, Budget detail and the featured card on Money home. None of them counts
 * anything itself, and no running total is stored, so they cannot disagree with
 * the ledger or with each other.
 */
fun progressOf(
    budget: Budget,
    txns: List<Txn>,
    today: LocalDate = LocalDate.now(),
): BudgetProgress = progressIn(budget, txns, activePeriod(budget, today))

/**
 * How far through its own window the budget is.
 *
 * Kept deliberately separate from [BudgetProgress.fraction]: "18% of the budget
 * used" and "75% of the month gone" are different facts, and the whole point of
 * showing them together is seeing them diverge.
 */
fun budgetTimeProgress(budget: Budget, today: LocalDate = LocalDate.now()): Float =
    periodTimeProgress(activePeriod(budget, today), today)

fun periodTimeProgress(period: BudgetPeriod, today: LocalDate): Float {
    val total = (period.endInclusive.toEpochDay() - period.start.toEpochDay()).coerceAtLeast(1L)
    val elapsed = today.toEpochDay() - period.start.toEpochDay()
    return (elapsed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
}

fun budgetDaysLeft(budget: Budget, today: LocalDate = LocalDate.now()): Long =
    periodDaysLeft(activePeriod(budget, today), today)

fun periodDaysLeft(period: BudgetPeriod, today: LocalDate): Long =
    (period.endInclusive.toEpochDay() - today.toEpochDay()).coerceAtLeast(0L)

enum class PaceKind {
    /** Still running, with something left to save or spend. */
    OnTrack,
    GoalReached,
    OverBudget,
    PeriodFinished,
    NoTarget,
}

@Immutable
data class BudgetPace(
    val kind: PaceKind,
    /** Remaining ÷ days left. Zero when that question has no answer. */
    val perDayCents: Long,
    val daysLeft: Long,
)

/**
 * The daily figure under the progress bar.
 *
 * Savings: what you still need to put aside each day to hit the target.
 * Expense: what you can still spend each day without blowing the limit.
 * The wording differs per type because the numbers mean opposite things.
 */
fun budgetPace(
    budget: Budget,
    progress: BudgetProgress,
    today: LocalDate = LocalDate.now(),
): BudgetPace = paceIn(budget, progress, activePeriod(budget, today), today)

fun paceIn(
    budget: Budget,
    progress: BudgetProgress,
    period: BudgetPeriod,
    today: LocalDate,
): BudgetPace {
    val daysLeft = periodDaysLeft(period, today)
    val remaining = progress.remainingCents

    val kind = when {
        budget.limitCents <= 0L -> PaceKind.NoTarget
        progress.goalReached -> PaceKind.GoalReached
        progress.isOverBudget -> PaceKind.OverBudget
        daysLeft <= 0L -> PaceKind.PeriodFinished
        else -> PaceKind.OnTrack
    }

    val perDay = if (kind == PaceKind.OnTrack && daysLeft > 0L) remaining / daysLeft else 0L
    return BudgetPace(kind = kind, perDayCents = perDay, daysLeft = daysLeft)
}

/** What one day of the window is worth, for the editor's "RM83.33/day" line. */
fun budgetPerDayAllowance(limitCents: Long, periodDays: Long): Long =
    if (periodDays <= 0L) 0L else limitCents / periodDays

/**
 * Cumulative contribution across the window, oldest first.
 *
 * A running total rather than daily bars: for a budget the question is "how far
 * have I got", and a cumulative line answers it against the flat goal line
 * without any arithmetic by the reader.
 */
fun budgetCumulativeSeries(
    budget: Budget,
    txns: List<Txn>,
    period: BudgetPeriod,
    maxPoints: Int = 45,
): List<BalancePoint> {
    val contributions = contributionsIn(budget, txns, period)
    val byDay = contributions
        .groupBy { it.timestamp.toLocalDate() }
        .mapValues { (_, list) -> list.sumOf { it.amountCents } }

    val points = ArrayList<BalancePoint>()
    var running = 0L
    var cursor = period.start
    val end = period.endInclusive
    var guard = 0
    while (!cursor.isAfter(end) && guard < 4000) {
        running += (byDay[cursor] ?: 0L)
        points.add(BalancePoint(cursor, running))
        cursor = cursor.plusDays(1)
        guard++
    }
    return points.downsampleTo(maxPoints)
}

/**
 * Which categories are feeding the budget, ranked.
 *
 * Reuses [CategorySlice] so the rows and the donut on Budget detail are the same
 * shapes the Account detail screen already uses.
 */
fun budgetCategoryBreakdown(
    budget: Budget,
    txns: List<Txn>,
    period: BudgetPeriod,
): List<CategorySlice> {
    val contributions = contributionsIn(budget, txns, period)
    val total = contributions.sumOf { it.amountCents }
    if (total <= 0L) return emptyList()

    return contributions
        .groupBy { it.categoryId }
        .map { (categoryId, list) ->
            val amount = list.sumOf { it.amountCents }
            CategorySlice(
                categoryId = categoryId,
                amountCents = amount,
                count = list.size,
                fraction = amount.toFloat() / total.toFloat(),
            )
        }
        .sortedByDescending { it.amountCents }
}

/**
 * How many transactions are tagged to this budget **across every period**.
 *
 * Deliberately not period-scoped: a delete confirmation that says "its 2
 * transactions stay in your records" must count all of them, not just the ones
 * inside the window currently on screen.
 */
fun List<Txn>.taggedToBudget(budgetId: Long): Int = count { it.budgetId == budgetId }

/** Budgets a transaction of this direction may be assigned to in the entry form. */
fun List<Budget>.assignableFor(txnType: TxnType): List<Budget> = when (txnType) {
    TxnType.EXPENSE -> filter { it.type == BudgetType.EXPENSE }
    TxnType.INCOME -> filter { it.type == BudgetType.SAVINGS }
    // Neither is money earned or spent, so neither can feed a budget.
    TxnType.TRANSFER, TxnType.ADJUSTMENT -> emptyList()
}

/** The transaction type the Budget detail `+` button should open with. */
fun Budget.entryTypeForAdd(): TxnType = countedType
