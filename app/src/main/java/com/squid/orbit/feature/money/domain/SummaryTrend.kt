package com.squid.orbit.feature.money.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * Income against expenses over a period, bucketed for the Summary chart.
 *
 * Derived, like everything else in this module: the series is rebuilt from the
 * observed transaction list on every change, so no total is stored and the chart
 * can never fall out of step with the ledger. One pass over the transactions
 * fills every bucket — never one read per point.
 *
 * ## What the two lines are made of
 *
 * Income is [TxnType.INCOME] and expense is [TxnType.EXPENSE], and that is all.
 * Transfers move money between the user's own pockets, and balance corrections
 * reconcile what a wallet holds; neither is earning or spending, so neither
 * appears on either line.
 *
 * ## One currency at a time
 *
 * A transaction's currency is its account's. The series is built for **one**
 * currency and silently ignores the rest, because `RM100 + $100` is not `200` of
 * anything and this app has no exchange rates. The screen offers a currency
 * switch when the ledger holds more than one, so every figure on the chart is
 * denominated in the same unit.
 */

enum class TrendBucket { Day, Week, Month }

/** Which series the chart is showing. */
enum class TrendMode(val label: String) {
    Income("Income"),
    Expenses("Expenses"),
    Both("Both"),
    ;

    val showsIncome: Boolean get() = this != Expenses
    val showsExpenses: Boolean get() = this != Income
}

@Immutable
data class TrendPoint(
    val start: LocalDate,
    val endInclusive: LocalDate,
    val incomeCents: Long,
    val expenseCents: Long,
    /** "9 Sep" for a day or a week, "Sep 2026" for a month. */
    val label: String,
) {
    val hasActivity: Boolean get() = incomeCents > 0L || expenseCents > 0L
}

@Immutable
data class TrendSeries(
    val points: List<TrendPoint>,
    val bucket: TrendBucket,
    val currencyCode: String,
    val start: LocalDate,
    val endInclusive: LocalDate,
) {
    val totalIncomeCents: Long get() = points.sumOf { it.incomeCents }
    val totalExpenseCents: Long get() = points.sumOf { it.expenseCents }

    /** Nothing earned and nothing spent — the chart shows its empty state instead. */
    val hasActivity: Boolean get() = points.any { it.hasActivity }

    /** Tallest value any visible series reaches, for the y scale. */
    fun peakFor(mode: TrendMode): Long = points.maxOfOrNull { point ->
        maxOf(
            if (mode.showsIncome) point.incomeCents else 0L,
            if (mode.showsExpenses) point.expenseCents else 0L,
        )
    } ?: 0L
}

/**
 * Bucket size for a range the user picked themselves.
 *
 * Presets declare their own bucket, because "6 months" means six monthly columns
 * whatever the exact day count. A custom range has no such intent to read, so it
 * is sized to stay legible: a fortnight is worth plotting day by day, a year is
 * not.
 */
fun bucketFor(start: LocalDate, endInclusive: LocalDate): TrendBucket {
    val days = endInclusive.toEpochDay() - start.toEpochDay() + 1
    return when {
        days <= 45L -> TrendBucket.Day
        days <= 186L -> TrendBucket.Week
        else -> TrendBucket.Month
    }
}

/** First day of the bucket that contains [date]. */
fun bucketStartOf(date: LocalDate, bucket: TrendBucket): LocalDate = when (bucket) {
    TrendBucket.Day -> date
    TrendBucket.Week -> date.with(DayOfWeek.MONDAY)
    TrendBucket.Month -> date.withDayOfMonth(1)
}

private fun nextBucket(start: LocalDate, bucket: TrendBucket): LocalDate = when (bucket) {
    TrendBucket.Day -> start.plusDays(1)
    TrendBucket.Week -> start.plusWeeks(1)
    TrendBucket.Month -> start.plusMonths(1)
}

private fun labelFor(start: LocalDate, bucket: TrendBucket): String = when (bucket) {
    TrendBucket.Day, TrendBucket.Week -> start.asShortDay()
    TrendBucket.Month -> YearMonth.from(start).atDay(1).asShortMonthYear()
}

/**
 * Builds the two series.
 *
 * Every bucket in the window is emitted, including the empty ones — a month with
 * nothing in it is a real and meaningful zero, and dropping it would compress the
 * time axis into a lie.
 */
fun trendSeries(
    transactions: List<Txn>,
    accounts: List<Account>,
    currencyCode: String,
    start: LocalDate,
    endInclusive: LocalDate,
    bucket: TrendBucket = bucketFor(start, endInclusive),
): TrendSeries {
    val byAccount = accounts.associateBy { it.id }

    val income = HashMap<LocalDate, Long>()
    val expense = HashMap<LocalDate, Long>()

    transactions
        .between(start, endInclusive)
        .forEach { txn ->
            if (txn.type != TxnType.INCOME && txn.type != TxnType.EXPENSE) return@forEach
            if (currencyOf(txn, byAccount) != currencyCode) return@forEach
            val key = bucketStartOf(txn.timestamp.toLocalDate(), bucket)
            if (txn.type == TxnType.INCOME) {
                income[key] = (income[key] ?: 0L) + txn.amountCents
            } else {
                expense[key] = (expense[key] ?: 0L) + txn.amountCents
            }
        }

    val points = ArrayList<TrendPoint>()
    var cursor = bucketStartOf(start, bucket)
    var guard = 0
    while (!cursor.isAfter(endInclusive) && guard < 400) {
        val next = nextBucket(cursor, bucket)
        points.add(
            TrendPoint(
                start = cursor,
                endInclusive = next.minusDays(1),
                incomeCents = income[cursor] ?: 0L,
                expenseCents = expense[cursor] ?: 0L,
                label = labelFor(cursor, bucket),
            ),
        )
        cursor = next
        guard++
    }

    return TrendSeries(
        points = points,
        bucket = bucket,
        currencyCode = currencyCode,
        start = start,
        endInclusive = endInclusive,
    )
}

/** Currencies that actually carry earning or spending in the window, in order. */
fun activeCurrencies(
    transactions: List<Txn>,
    accounts: List<Account>,
    start: LocalDate,
    endInclusive: LocalDate,
): List<String> {
    val byAccount = accounts.associateBy { it.id }
    return transactions
        .between(start, endInclusive)
        .filter { it.type == TxnType.INCOME || it.type == TxnType.EXPENSE }
        .map { currencyOf(it, byAccount) }
        .distinct()
        .sorted()
}

// ------------------------------------------------------------------ ranges

/** The period the whole Summary screen reports on. */
enum class SummaryRange(val label: String) {
    ThisMonth("This month"),
    SixMonths("6 months"),
    OneYear("1 year"),
    Custom("Custom"),
    ;

    /**
     * The bucket this range is drawn with.
     *
     * The presets declare theirs so the columns match the name — six months is
     * six months, not twenty-six weeks. Custom is sized from its own length.
     *
     * Deliberately *not* named `bucketFor`: a member of that name would shadow
     * the top-level function it delegates to and recurse until the stack died.
     */
    fun chartBucket(start: LocalDate, endInclusive: LocalDate): TrendBucket = when (this) {
        ThisMonth -> TrendBucket.Day
        SixMonths, OneYear -> TrendBucket.Month
        Custom -> bucketFor(start, endInclusive)
    }
}

/** A concrete window. Presets compute theirs; Custom carries what the user chose. */
@Immutable
data class SummaryWindow(val start: LocalDate, val endInclusive: LocalDate) {
    val days: Long get() = endInclusive.toEpochDay() - start.toEpochDay() + 1
}

fun summaryWindow(
    range: SummaryRange,
    today: LocalDate = LocalDate.now(),
    custom: SummaryWindow? = null,
): SummaryWindow = when (range) {
    SummaryRange.ThisMonth -> SummaryWindow(today.withDayOfMonth(1), today)
    // Five months back plus the current one, from the 1st, so the columns are
    // whole months rather than a ragged edge at either end.
    SummaryRange.SixMonths -> SummaryWindow(today.minusMonths(5).withDayOfMonth(1), today)
    SummaryRange.OneYear -> SummaryWindow(today.minusMonths(11).withDayOfMonth(1), today)
    SummaryRange.Custom -> custom?.ordered() ?: SummaryWindow(today.withDayOfMonth(1), today)
}

/** Dates picked in either order still describe the same window. */
fun SummaryWindow.ordered(): SummaryWindow =
    if (endInclusive.isBefore(start)) SummaryWindow(endInclusive, start) else this
