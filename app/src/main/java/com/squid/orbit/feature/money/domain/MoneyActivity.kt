package com.squid.orbit.feature.money.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * What happened, money-wise, on each day.
 *
 * This is **derived data**. Nothing here is stored: the calendar is rebuilt from
 * the same observed transaction list every other Money screen reads, so a day's
 * square can never disagree with the ledger behind it. There is no per-day table,
 * no cached total, and no second query — the whole window is grouped in one pass
 * over the list already in memory.
 *
 * ## What counts as the day's result
 *
 * `net = income − expenses`, and nothing else:
 *
 * - **Transfers** move money between the user's own pockets. They appear in the
 *   day's list because they happened, but they are neither earning nor spending,
 *   so they never move the net.
 * - **Balance corrections** ([TxnType.ADJUSTMENT]) are the same story for a
 *   different reason: a correction reconciles what a wallet *holds*, and letting
 *   it read as a payday or a spending spree would falsify exactly the behaviour
 *   this calendar exists to show.
 *
 * ## Currencies are never added together
 *
 * A transaction's currency is its account's. Income and expense are bucketed per
 * currency and stay that way — `RM100 + $100` is not `200` of anything. A day
 * touching two currencies has no single net, reports [ActivityDirection.Mixed],
 * and shows its totals separately rather than inventing a rate.
 */

enum class ActivityDirection {
    /** Nothing recorded at all. */
    None,

    /** Earned more than spent. */
    Positive,

    /** Spent more than earned. */
    Negative,

    /** Something happened, but it nets to zero — or was only transfers and corrections. */
    Neutral,

    /** Income and expense in more than one currency. No honest single answer. */
    Mixed,
}

@Immutable
data class DailyMoneyActivity(
    val date: LocalDate,
    /** Everything that touched this day, newest first. Includes transfers and corrections. */
    val transactions: List<Txn>,
    val incomeByCurrency: Map<String, Long>,
    val expenseByCurrency: Map<String, Long>,
    /** Signed corrections, kept apart from income and expense on purpose. */
    val adjustmentByCurrency: Map<String, Long>,
    val transferCount: Int,
) {
    val transactionCount: Int get() = transactions.size

    val hasActivity: Boolean get() = transactions.isNotEmpty()

    /** Only the currencies that carry earning or spending — the ones a net is made of. */
    val currencies: Set<String> get() = incomeByCurrency.keys + expenseByCurrency.keys

    val isMixedCurrency: Boolean get() = currencies.size > 1

    val singleCurrency: String? get() = currencies.singleOrNull()

    /** Per-currency `income − expense`. Never summed across currencies. */
    val netByCurrency: Map<String, Long>
        get() = currencies.associateWith { code ->
            (incomeByCurrency[code] ?: 0L) - (expenseByCurrency[code] ?: 0L)
        }

    /** The day's result, or null when more than one currency is involved. */
    val netCents: Long? get() = if (isMixedCurrency) null else netByCurrency.values.firstOrNull() ?: 0L

    /** Size of the day, for the colour ramp. Zero when there is no single answer. */
    val magnitudeCents: Long get() = netCents?.let { if (it < 0) -it else it } ?: 0L

    val direction: ActivityDirection
        get() = when {
            !hasActivity -> ActivityDirection.None
            isMixedCurrency -> ActivityDirection.Mixed
            currencies.isEmpty() -> ActivityDirection.Neutral
            else -> when {
                (netCents ?: 0L) > 0L -> ActivityDirection.Positive
                (netCents ?: 0L) < 0L -> ActivityDirection.Negative
                else -> ActivityDirection.Neutral
            }
        }
}

/** The currency a transaction is denominated in — its account's, never a guess. */
fun currencyOf(txn: Txn, byAccount: Map<Long, Account>): String =
    byAccount[txn.accountId]?.currencyCode ?: DefaultCurrencyCode

/**
 * Groups [transactions] into local calendar days inside the window.
 *
 * Grouping uses `timestamp.toLocalDate()`, which converts through the device's own
 * zone — so a transaction recorded at 12:10 AM belongs to that morning's date, not
 * to the previous UTC day.
 *
 * Only days that actually have something are returned; the calendar fills the rest
 * in as empty, which keeps this map proportional to real activity rather than to
 * the window length.
 */
fun dailyActivity(
    transactions: List<Txn>,
    accounts: List<Account>,
    start: LocalDate,
    endInclusive: LocalDate,
): Map<LocalDate, DailyMoneyActivity> {
    if (transactions.isEmpty()) return emptyMap()
    val byAccount = accounts.associateBy { it.id }

    return transactions
        .between(start, endInclusive)
        .groupBy { it.timestamp.toLocalDate() }
        .mapValues { (date, onDay) ->
            val income = HashMap<String, Long>()
            val expense = HashMap<String, Long>()
            val adjustment = HashMap<String, Long>()
            var transfers = 0

            onDay.forEach { txn ->
                val code = currencyOf(txn, byAccount)
                when (txn.type) {
                    TxnType.INCOME ->
                        income[code] = (income[code] ?: 0L) + txn.amountCents
                    TxnType.EXPENSE ->
                        expense[code] = (expense[code] ?: 0L) + txn.amountCents
                    TxnType.ADJUSTMENT ->
                        adjustment[code] = (adjustment[code] ?: 0L) + txn.amountCents
                    TxnType.TRANSFER -> transfers++
                }
            }

            DailyMoneyActivity(
                date = date,
                transactions = onDay.sortedByDescending { it.timestamp },
                incomeByCurrency = income,
                expenseByCurrency = expense,
                adjustmentByCurrency = adjustment,
                transferCount = transfers,
            )
        }
}

@Immutable
data class ActivityCell(
    val date: LocalDate,
    val activity: DailyMoneyActivity?,
    val direction: ActivityDirection,
    /** 0 for a day with nothing on it, then 1…4 by size. */
    val level: Int,
    /** Beyond today: drawn as a hole in the grid, not as an empty day. */
    val isFuture: Boolean,
    val isToday: Boolean,
) {
    val hasActivity: Boolean get() = activity != null && activity.hasActivity
}

@Immutable
data class ActivityCalendar(
    val start: LocalDate,
    val endInclusive: LocalDate,
    val weeks: Int,
    /** Column-major: week 0 first, each week running Monday to Sunday. */
    val cells: List<ActivityCell>,
) {
    fun cellAt(week: Int, dayOfWeek: Int): ActivityCell? =
        cells.getOrNull(week * DaysPerWeek + dayOfWeek)

    /** Start of the given week column, for the date markers under the grid. */
    fun weekStart(week: Int): LocalDate = start.plusWeeks(week.toLong())

    companion object {
        const val DaysPerWeek = 7
    }
}

/**
 * Where a day sits on the colour ramp, by **percentile rather than by amount**.
 *
 * One RM5,000 payday would flatten a month of RM20 lunches to invisibility on a
 * linear scale. Ranking each day against the other active days in the same window
 * keeps the quiet days legible while the big ones still read as the strongest.
 * Purely a function of its inputs, so the same window always colours the same way.
 */
fun activityLevel(magnitudeCents: Long, sortedMagnitudes: List<Long>): Int {
    if (sortedMagnitudes.isEmpty()) return 1
    if (magnitudeCents <= 0L) return 1
    if (sortedMagnitudes.size == 1) return 3

    val rank = sortedMagnitudes.count { it < magnitudeCents }
    val percentile = rank.toFloat() / (sortedMagnitudes.size - 1).toFloat()
    return when {
        percentile < 0.25f -> 1
        percentile < 0.50f -> 2
        percentile < 0.75f -> 3
        else -> 4
    }
}

/**
 * The grid behind the heatmap.
 *
 * The window ends on today and is aligned to whole weeks, so every column is a
 * Monday-to-Sunday strip and the newest week is the rightmost one. Days after
 * today are marked [ActivityCell.isFuture] — the grid keeps its shape without
 * pretending those days are simply quiet.
 */
fun activityCalendar(
    transactions: List<Txn>,
    accounts: List<Account>,
    weeks: Int = 16,
    today: LocalDate = LocalDate.now(),
): ActivityCalendar {
    val safeWeeks = weeks.coerceIn(1, 53)
    val thisWeekStart = today.with(DayOfWeek.MONDAY)
    val start = thisWeekStart.minusWeeks((safeWeeks - 1).toLong())
    val end = start.plusWeeks(safeWeeks.toLong()).minusDays(1)

    val byDate = dailyActivity(transactions, accounts, start, end)

    // One ranking for the whole window, so every cell is scaled against the same
    // set of days rather than against its own neighbours.
    val magnitudes = byDate.values
        .filter { it.hasActivity && !it.isMixedCurrency }
        .map { it.magnitudeCents }
        .filter { it > 0L }
        .sorted()

    val cells = ArrayList<ActivityCell>(safeWeeks * ActivityCalendar.DaysPerWeek)
    for (week in 0 until safeWeeks) {
        for (day in 0 until ActivityCalendar.DaysPerWeek) {
            val date = start.plusWeeks(week.toLong()).plusDays(day.toLong())
            val activity = byDate[date]
            val direction = activity?.direction ?: ActivityDirection.None
            cells.add(
                ActivityCell(
                    date = date,
                    activity = activity,
                    direction = direction,
                    level = when {
                        activity == null || !activity.hasActivity -> 0
                        // A mixed-currency day has no single size to rank, so it
                        // takes a fixed middle weight rather than a made-up one.
                        activity.isMixedCurrency -> 2
                        else -> activityLevel(activity.magnitudeCents, magnitudes)
                    },
                    isFuture = date.isAfter(today),
                    isToday = date == today,
                ),
            )
        }
    }

    return ActivityCalendar(start = start, endInclusive = end, weeks = safeWeeks, cells = cells)
}
