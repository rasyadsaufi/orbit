package com.squid.orbit.feature.money.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import java.time.LocalDate
import java.time.YearMonth

/**
 * Every number the Money screens show is computed here, from the raw transaction
 * list. Nothing is cached in the database, so a balance can never drift out of
 * sync with the transactions that produced it.
 *
 * ## The one balance rule
 *
 * There is exactly one definition of an account's balance — [balanceOf] — and
 * every other total is built from it. Money home, the account rail, the account
 * detail header and the balance chart all call the same function, so they cannot
 * disagree.
 *
 * ```
 * balance = openingBalance
 *         + income into it
 *         − expenses from it
 *         + transfers in
 *         − transfers out
 *         + balance corrections
 * ```
 *
 * ## Balance corrections
 *
 * A correction ([TxnType.ADJUSTMENT]) is what makes "this wallet actually holds
 * RM50" true without touching a single historical row. It carries a **signed**
 * amount and moves the balance directly. It is deliberately absent from
 * [summarise], [accountStats]'s income and expense figures, [categoryBreakdown]
 * and every budget total — a correction is not earning and not spending, and
 * letting it leak into either would quietly falsify the analytics it exists to
 * keep honest.
 *
 * ## Transfers
 *
 * A transfer moves money between two of your own accounts. Per account it is a
 * real movement ([effectOnAccount] returns −amount for the source, +amount for
 * the destination). Across the whole app it is nothing ([balanceEffectCents]
 * returns zero), and it is excluded from every income and expense total. That
 * asymmetry is what stops a transfer being counted twice.
 *
 * ## Two kinds of total, and never the wrong one
 *
 * | question | function | corrections |
 * |---|---|---|
 * | what does this account hold? | [effectOnAccount], [balanceOf] | **counted** |
 * | how did net worth move? | [balanceEffectCents] | **counted** |
 * | what was earned and spent? | [cashFlowCents], [summarise] | **excluded** |
 *
 * Anything a person reads as spending or income comes from the third row. The
 * first two are balance questions, and a correction is exactly a balance answer.
 */

@Immutable
data class PeriodSummary(
    val expenseCents: Long = 0,
    val incomeCents: Long = 0,
) {
    val netCents: Long get() = incomeCents - expenseCents
}

@Immutable
data class DayGroup(
    val date: LocalDate,
    val entries: List<Txn>,
    /**
     * The day's cash flow: income − expenses, and nothing else.
     *
     * Not the day's balance movement. Transfers and balance corrections are in
     * [entries] because they happened, and are deliberately absent from this
     * figure because neither is money earned or spent.
     */
    val netCents: Long,
    /**
     * Signed corrections on this day, kept to one side.
     *
     * Nothing draws it yet. It exists so that the exclusion from [netCents] is a
     * visible decision with a test on it rather than an absence someone has to
     * infer — and so a future "balance movement" readout has somewhere to come
     * from without reopening this.
     */
    val adjustmentCents: Long = 0,
)

@Immutable
data class BalancePoint(
    val date: LocalDate,
    val balanceCents: Long,
)

/**
 * How a transaction moves *total net worth*. Transfers move nothing.
 *
 * This is a **balance** figure, not a spending one, and it therefore includes
 * corrections — a correction really does change what you hold. It must never be
 * used for a total the user reads as income or spending; [cashFlowCents] is that
 * function.
 *
 * It was called `netEffectCents`, which is what went wrong: "net effect" sounds
 * like the answer to any question about a day, and the transactions list
 * summed it for its daily header, quietly adding a −RM27 correction to a RM50
 * lunch and reporting RM77 of spending. The two meanings now have two names.
 */
fun Txn.balanceEffectCents(): Long = when (type) {
    TxnType.INCOME -> amountCents
    TxnType.EXPENSE -> -amountCents
    TxnType.TRANSFER -> 0L
    // Already signed; a correction really does change what you hold.
    TxnType.ADJUSTMENT -> amountCents
}

/**
 * How a transaction moves *cash flow* — earned minus spent.
 *
 * The figure behind every spending total in the app: the daily header, the month
 * strip, the summary hero. Transfers are your own money changing pockets and
 * corrections are a statement about what a wallet holds, so both are zero here.
 */
fun Txn.cashFlowCents(): Long = when (type) {
    TxnType.INCOME -> amountCents
    TxnType.EXPENSE -> -amountCents
    TxnType.TRANSFER, TxnType.ADJUSTMENT -> 0L
}

/** How a transaction moves one specific account. */
fun Txn.effectOnAccount(accountId: Long): Long = when (type) {
    TxnType.INCOME -> if (this.accountId == accountId) amountCents else 0L
    TxnType.EXPENSE -> if (this.accountId == accountId) -amountCents else 0L
    TxnType.TRANSFER -> when (accountId) {
        this.accountId -> -amountCents
        this.toAccountId -> amountCents
        else -> 0L
    }
    TxnType.ADJUSTMENT -> if (this.accountId == accountId) amountCents else 0L
}

/**
 * The authoritative balance of one account. Everything else builds on this.
 *
 * There is no stored `currentBalance` column anywhere to disagree with it: the
 * only persisted figure is the opening balance, written once at creation, and
 * everything after it is a ledger row.
 */
fun balanceOf(account: Account, txns: List<Txn>): Long =
    account.openingBalanceCents + txns.sumOf { it.effectOnAccount(account.id) }

/**
 * The correction needed to make [account] read [desiredBalanceCents].
 *
 * Zero means the wallet already reads what the user typed, and zero corrections
 * are never written — an empty record is noise in a history that should only
 * contain things that happened.
 */
fun balanceAdjustmentFor(
    account: Account,
    txns: List<Txn>,
    desiredBalanceCents: Long,
): Long = desiredBalanceCents - balanceOf(account, txns)

/** Builds the correction row. Kept here so the UI and the repository can agree. */
fun balanceCorrection(
    accountId: Long,
    deltaCents: Long,
    timestamp: Long = System.currentTimeMillis(),
): Txn = Txn(
    type = TxnType.ADJUSTMENT,
    amountCents = deltaCents,
    accountId = accountId,
    title = BalanceCorrectionTitle,
    timestamp = timestamp,
)

const val BalanceCorrectionTitle = "Balance correction"

val Txn.isAdjustment: Boolean get() = type == TxnType.ADJUSTMENT

/** Balance of a set of accounts. Transfers within the set cancel out by construction. */
fun balanceOfAccounts(accounts: List<Account>, txns: List<Txn>): Long =
    accounts.sumOf { balanceOf(it, txns) }

/**
 * Total across accounts.
 *
 * Only meaningful for accounts sharing one currency — callers pass an
 * already-filtered list. Use [totalsByCurrency] when currencies may differ.
 */
fun totalBalance(accounts: List<Account>, txns: List<Txn>): Long =
    balanceOfAccounts(accounts, txns)

/**
 * Balances bucketed by currency code, counting only accounts the user has kept
 * in the overview.
 *
 * Orbit has no exchange rates, so it never adds two currencies together. A wallet
 * in USD and a wallet in MYR produce two numbers, not one wrong one.
 */
fun totalsByCurrency(accounts: List<Account>, txns: List<Txn>): Map<String, Long> =
    accounts
        .filter { it.includeInOverview }
        .groupBy { it.currencyCode }
        .mapValues { (_, group) -> balanceOfAccounts(group, txns) }
        .toSortedMap()

/**
 * The order accounts are shown in, everywhere.
 *
 * The DAO already sorts by the same keys; this exists so any list that has been
 * filtered, mapped or assembled in memory can be put back into the user's manual
 * order without relying on where it came from.
 */
fun List<Account>.inDisplayOrder(): List<Account> =
    sortedWith(compareBy({ it.sortOrder }, { it.createdAt }, { it.id }))

/** Case-insensitive name search for Accounts Management. Blank query matches all. */
fun List<Account>.matchingName(query: String): List<Account> {
    val q = query.trim()
    if (q.isEmpty()) return this
    return filter { it.name.contains(q, ignoreCase = true) }
}

/**
 * Moves one element, returning a new list. The primitive behind drag-to-reorder.
 *
 * Out-of-range indices return the list unchanged rather than throwing — a drag
 * that runs past either end should stop, not crash.
 */
fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/**
 * Whether this wallet may be hidden from Money home.
 *
 * The primary account may not be. Money home takes its headline currency and its
 * default transaction account from the primary wallet, so a hidden primary would
 * be invisible on the very screen whose behaviour it governs — and unfixable from
 * there. Hiding it is refused with an explanation instead of silently moving the
 * star, because primary should only ever change when the user says so.
 */
fun Account.canBeHidden(): Boolean = !isPrimary

fun countFor(account: Account, txns: List<Txn>): Int =
    txns.count { it.accountId == account.id || it.toAccountId == account.id }

/**
 * Transfers are excluded: moving money between your own pockets is not spending.
 * Balance corrections are excluded for the same reason — they are neither earned
 * nor spent, and this is the function every income/expense headline goes through.
 */
fun List<Txn>.summarise(): PeriodSummary = PeriodSummary(
    expenseCents = filter { it.type == TxnType.EXPENSE }.sumOf { it.amountCents },
    incomeCents = filter { it.type == TxnType.INCOME }.sumOf { it.amountCents },
)

fun List<Txn>.inMonth(month: YearMonth): List<Txn> =
    filter { YearMonth.from(it.timestamp.toLocalDate()) == month }

fun List<Txn>.between(start: LocalDate, endInclusive: LocalDate): List<Txn> =
    filter {
        val d = it.timestamp.toLocalDate()
        !d.isBefore(start) && !d.isAfter(endInclusive)
    }

/** Every transaction that touches this account, as source or as destination. */
fun List<Txn>.forAccount(accountId: Long): List<Txn> =
    filter { it.accountId == accountId || it.toAccountId == accountId }

/**
 * Newest day first, matching how the lists are read.
 *
 * The day's figure is **cash flow**, by the same rule [summarise] follows one
 * screen up: a day's header and that screen's month total are the same kind of
 * number, and they would be describing different things if one of them counted
 * corrections.
 */
fun List<Txn>.groupedByDay(): List<DayGroup> =
    groupBy { it.timestamp.toLocalDate() }
        .entries
        .sortedByDescending { it.key }
        .map { (date, entries) ->
            DayGroup(
                date = date,
                entries = entries.sortedByDescending { it.timestamp },
                netCents = entries.sumOf { it.cashFlowCents() },
                adjustmentCents = entries.filter { it.isAdjustment }.sumOf { it.amountCents },
            )
        }

// Budget maths lives in BudgetCalc.kt — one authoritative layer, shared by the
// budget cards, Budget detail and the featured card on Money home.

// ------------------------------------------------------------ account detail

/** Analytics windows offered on the account detail screen. */
enum class AccountPeriod(val label: String) {
    ThisMonth("This month"),
    Last30("Last 30 days"),
    ThreeMonths("3 months"),
    SixMonths("6 months"),
    ThisYear("This year"),
    AllTime("All time"),
}

/**
 * Resolves a period to concrete dates.
 *
 * "All time" starts at the account's earliest activity — or, for an account with
 * no transactions, at the day it was created — so the chart never opens on empty
 * years of nothing.
 */
fun periodRange(
    period: AccountPeriod,
    account: Account,
    txns: List<Txn>,
    today: LocalDate = LocalDate.now(),
): Pair<LocalDate, LocalDate> {
    val end = today
    val start = when (period) {
        AccountPeriod.ThisMonth -> today.withDayOfMonth(1)
        AccountPeriod.Last30 -> today.minusDays(29)
        AccountPeriod.ThreeMonths -> today.minusMonths(3).plusDays(1)
        AccountPeriod.SixMonths -> today.minusMonths(6).plusDays(1)
        AccountPeriod.ThisYear -> today.withDayOfYear(1)
        AccountPeriod.AllTime -> {
            val earliestTxn = txns.forAccount(account.id)
                .minOfOrNull { it.timestamp.toLocalDate() }
            earliestTxn ?: account.createdAt.toLocalDate()
        }
    }
    return (if (start.isAfter(end)) end else start) to end
}

@Immutable
data class AccountPeriodStats(
    val incomeCents: Long = 0,
    val incomeCount: Int = 0,
    val expenseCents: Long = 0,
    val expenseCount: Int = 0,
    val transferInCents: Long = 0,
    val transferOutCents: Long = 0,
    val transferCount: Int = 0,
    /** Signed sum of balance corrections. Never folded into income or expense. */
    val adjustmentCents: Long = 0,
    val adjustmentCount: Int = 0,
) {
    /** Transfers in minus transfers out — the account's net movement of its own money. */
    val netTransferCents: Long get() = transferInCents - transferOutCents

    /** What the period did to this account's balance, corrections included. */
    val netCents: Long get() = incomeCents - expenseCents + netTransferCents + adjustmentCents

    val entryCount: Int get() = incomeCount + expenseCount + transferCount + adjustmentCount

    val hasActivity: Boolean get() = entryCount > 0
}

/**
 * Income, expense and transfer movement for one account over one window.
 *
 * Income and expense count only transactions whose *source* is this account.
 * Transfers are reported separately in both directions and never folded into
 * either — which is what keeps a transfer from showing up as spending here and
 * as income in the other account's panel.
 *
 * Balance corrections get their own bucket for exactly the same reason: a
 * +RM500 correction must not read as a RM500 payday.
 */
fun accountStats(
    account: Account,
    txns: List<Txn>,
    start: LocalDate,
    endInclusive: LocalDate,
): AccountPeriodStats {
    val window = txns.between(start, endInclusive)
    var stats = AccountPeriodStats()
    window.forEach { txn ->
        stats = when {
            txn.type == TxnType.INCOME && txn.accountId == account.id -> stats.copy(
                incomeCents = stats.incomeCents + txn.amountCents,
                incomeCount = stats.incomeCount + 1,
            )
            txn.type == TxnType.EXPENSE && txn.accountId == account.id -> stats.copy(
                expenseCents = stats.expenseCents + txn.amountCents,
                expenseCount = stats.expenseCount + 1,
            )
            txn.type == TxnType.TRANSFER && txn.accountId == account.id -> stats.copy(
                transferOutCents = stats.transferOutCents + txn.amountCents,
                transferCount = stats.transferCount + 1,
            )
            txn.type == TxnType.TRANSFER && txn.toAccountId == account.id -> stats.copy(
                transferInCents = stats.transferInCents + txn.amountCents,
                transferCount = stats.transferCount + 1,
            )
            txn.type == TxnType.ADJUSTMENT && txn.accountId == account.id -> stats.copy(
                adjustmentCents = stats.adjustmentCents + txn.amountCents,
                adjustmentCount = stats.adjustmentCount + 1,
            )
            else -> stats
        }
    }
    return stats
}

/** This account's balance as it stood at the end of [date]. */
fun accountBalanceAt(account: Account, txns: List<Txn>, date: LocalDate): Long =
    account.openingBalanceCents + txns
        .filter { !it.timestamp.toLocalDate().isAfter(date) }
        .sumOf { it.effectOnAccount(account.id) }

/**
 * Daily balance across a window, oldest first.
 *
 * Starts from the account's true balance on the day before [start] — including
 * the opening balance and everything that happened earlier — so a one-month view
 * shows the real line, not one that begins at zero.
 *
 * Long windows are evenly downsampled to [maxPoints] so a five-year "all time"
 * view stays a readable line rather than 1,800 pixels of noise.
 */
fun accountBalanceSeries(
    account: Account,
    txns: List<Txn>,
    start: LocalDate,
    endInclusive: LocalDate,
    maxPoints: Int = 45,
): List<BalancePoint> {
    if (endInclusive.isBefore(start)) return emptyList()

    val deltaByDay = txns
        .groupBy { it.timestamp.toLocalDate() }
        .mapValues { (_, list) -> list.sumOf { it.effectOnAccount(account.id) } }

    var running = accountBalanceAt(account, txns, start.minusDays(1))

    val points = ArrayList<BalancePoint>()
    var cursor = start
    while (!cursor.isAfter(endInclusive)) {
        running += (deltaByDay[cursor] ?: 0L)
        points.add(BalancePoint(cursor, running))
        cursor = cursor.plusDays(1)
    }
    return points.downsampleTo(maxPoints)
}

/**
 * Net worth over the last [days] days for a set of accounts, oldest first.
 *
 * Callers pass accounts of a single currency; mixing them would silently add
 * unlike units together.
 */
fun balanceSeriesForAccounts(
    accounts: List<Account>,
    txns: List<Txn>,
    days: Int = 30,
    today: LocalDate = LocalDate.now(),
): List<BalancePoint> {
    if (accounts.isEmpty()) return emptyList()
    val ids = accounts.map { it.id }.toSet()

    val deltaByDay = txns
        .groupBy { it.timestamp.toLocalDate() }
        .mapValues { (_, list) -> list.sumOf { txn -> ids.sumOf { txn.effectOnAccount(it) } } }

    var running = balanceOfAccounts(accounts, txns)
    val backwards = ArrayList<BalancePoint>(days)
    var cursor = today
    repeat(days) {
        backwards.add(BalancePoint(cursor, running))
        running -= (deltaByDay[cursor] ?: 0L)
        cursor = cursor.minusDays(1)
    }
    return backwards.reversed()
}

/** Evenly thins a series, always keeping the first and last point. */
fun List<BalancePoint>.downsampleTo(maxPoints: Int): List<BalancePoint> {
    if (maxPoints < 2 || size <= maxPoints) return this
    val step = (size - 1).toDouble() / (maxPoints - 1).toDouble()
    return (0 until maxPoints).map { i ->
        this[Math.round(i * step).toInt().coerceIn(0, size - 1)]
    }
}

@Immutable
data class CategorySlice(
    val categoryId: Long?,
    val amountCents: Long,
    val count: Int,
    /** 0f..1f of the side's total. */
    val fraction: Float,
)

/**
 * Category ranking for one side of one account's activity in a window.
 *
 * Transfers are excluded entirely — they have no category, and counting them
 * would put "money moved to savings" alongside real spending.
 */
fun categoryBreakdown(
    accountId: Long,
    txns: List<Txn>,
    start: LocalDate,
    endInclusive: LocalDate,
    income: Boolean,
): List<CategorySlice> {
    val wanted = if (income) TxnType.INCOME else TxnType.EXPENSE
    val relevant = txns
        .between(start, endInclusive)
        .filter { it.type == wanted && it.accountId == accountId }

    val total = relevant.sumOf { it.amountCents }
    if (total <= 0L) return emptyList()

    return relevant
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

// ------------------------------------------------------------------ summary

/** Month buckets for the Summary screen, newest first. */
fun monthlySummaries(txns: List<Txn>, months: Int = 12): List<Pair<YearMonth, PeriodSummary>> {
    val current = YearMonth.now()
    return (0 until months).map { back ->
        val month = current.minusMonths(back.toLong())
        month to txns.inMonth(month).summarise()
    }
}
