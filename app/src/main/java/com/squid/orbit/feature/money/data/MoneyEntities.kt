package com.squid.orbit.feature.money.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The four things a personal money tracker actually needs.
 *
 * These Room entities double as the UI models. For an app of this size a separate
 * domain layer would be mapping boilerplate with no payoff — if the schema and the
 * screens ever diverge, that is the moment to split them.
 *
 * **Amounts are always `Long` cents, never `Double`.** Floating point money is how
 * you end up with RM 12.299999999.
 */

/**
 * What a ledger row is.
 *
 * [ADJUSTMENT] is a **balance correction**, not money earned or spent: it exists
 * so "make this account read RM50 now" can be honoured without rewriting a single
 * historical row. It moves the balance and nothing else — it is never counted as
 * income, never as expense, never in a category breakdown, and never toward a
 * budget. Its position is last so the three enterable kinds keep their indices.
 */
enum class TxnType { EXPENSE, INCOME, TRANSFER, ADJUSTMENT }

/**
 * The three kinds a person enters by hand. [TxnType.ADJUSTMENT] is written by
 * the app when a balance is corrected, never offered in the entry form — which
 * is why the toggle is driven by this list rather than by `TxnType.entries`.
 */
val EnterableTxnTypes: List<TxnType> =
    listOf(TxnType.EXPENSE, TxnType.INCOME, TxnType.TRANSFER)

fun TxnType.entryLabel(): String = when (this) {
    TxnType.EXPENSE -> "Expense"
    TxnType.INCOME -> "Income"
    TxnType.TRANSFER -> "Transfer"
    TxnType.ADJUSTMENT -> "Correction"
}

/**
 * A wallet: cash, a bank account, a savings pot, a gold holding.
 *
 * ## Opening balance is an attribute, not a transaction
 *
 * [openingBalanceCents] is a property of the account, added once in
 * `balanceOf()`. Writing a synthetic "income" row for it was rejected: it would
 * show up in the transaction list you did not create, and it would have to be
 * excluded by hand from every income total to stop it inflating your earnings. An
 * opening balance is a starting position, not money you received.
 *
 * It is written **once, when the account is created**, from the balance the user
 * says the wallet holds today. Nothing afterwards ever rewrites it — later
 * corrections are `ADJUSTMENT` rows, so old reports keep saying what they said.
 *
 * ## Currency and precision
 *
 * [currencyCode] is a code only; symbol and name come from `Currencies`.
 * [decimalPrecision] is a **display** setting — amounts are always stored as
 * hundredths — so changing it never reinterprets stored history.
 */
@Immutable
@Entity(tableName = "accounts")
data class Account(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Packed ARGB, chosen from [com.squid.orbit.feature.money.domain.OrbitHues]. */
    val colorArgb: Int,
    /** Balance before any recorded transaction. Live balance is derived, never stored. */
    val openingBalanceCents: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** ISO code. Resolve the symbol through `Currencies.of(code)`. */
    val currencyCode: String = "MYR",
    /** Digits shown after the point: 0 or 2. Display only. */
    val decimalPrecision: Int = 2,
    /** Exactly one account carries this; enforced in the repository. */
    val isPrimary: Boolean = false,
    /**
     * Whether this wallet appears in the Money home carousel and counts toward
     * the home totals. Hiding is purely presentational: the account, its
     * transactions and its balance are all untouched, and it stays fully
     * available in Accounts Management.
     */
    val includeInOverview: Boolean = true,
    /** Manual position. Lower sorts first; ties fall back to creation order. */
    val sortOrder: Int = 0,
)

@Immutable
@Entity(tableName = "categories")
data class Category(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Key into [com.squid.orbit.feature.money.domain.CategoryIcons]. */
    val iconKey: String,
    val colorArgb: Int,
    /** True for categories offered on the Income tab. */
    val forIncome: Boolean = false,
    val sortOrder: Int = 0,
)

/** What a budget is counting. The two are not interchangeable. */
enum class BudgetType { EXPENSE, SAVINGS }

/**
 * A spending limit or a savings target over a window.
 *
 * ## Progress is never stored
 *
 * There is no `currentAmount` column, deliberately. How far along a budget is
 * comes entirely from the transaction ledger — see `domain/BudgetCalc.kt`. A
 * stored running total would be a second source of truth that drifts the first
 * time a transaction is edited or deleted.
 *
 * ## The period rule versus the current window
 *
 * [startEpochDay] and [endEpochDay] are the *concrete* window being measured.
 * [periodCount] and [periodUnit] are the *rule* used to recompute that window
 * when the start or the period is changed in the editor. Keeping both means an
 * existing budget's dates never shift underneath the user just because the rule
 * was re-read.
 */
@Immutable
@Entity(tableName = "budgets")
data class Budget(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Spending limit for EXPENSE, savings target for SAVINGS. */
    val limitCents: Long,
    /** Inclusive period bounds as epoch days, so a budget is always a real window. */
    val startEpochDay: Long,
    val endEpochDay: Long,
    val colorArgb: Int,
    /** The one budget promoted onto the Money home screen. */
    val featured: Boolean = false,
    val type: BudgetType = BudgetType.EXPENSE,
    /** e.g. 1 month, 3 months, 1 week — the "/ 1 month" rule. */
    val periodCount: Int = 1,
    /** WEEK or MONTH; resolved via `BudgetPeriodUnit.of`. */
    val periodUnit: String = "MONTH",
    /**
     * Categories whose transactions count toward this budget automatically.
     * Empty means the budget only counts transactions explicitly assigned to it.
     */
    val categoryIds: List<Long> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Immutable
@Entity(
    tableName = "transactions",
    indices = [Index("timestamp"), Index("accountId"), Index("categoryId")],
)
data class Txn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: TxnType,
    /**
     * Positive for the three entered kinds — their direction comes from [type],
     * not from the sign.
     *
     * The one exception is [TxnType.ADJUSTMENT], where the sign **is** the
     * meaning: a correction can be negative (the wallet held less than the ledger
     * thought) or positive (it held more). Nothing sums this field across mixed
     * types; every total goes through `MoneyCalc.kt`, which handles each type
     * explicitly.
     */
    val amountCents: Long,
    /** Source account for every type — the corrected account for an adjustment. */
    val accountId: Long,
    /** Destination account — transfers only. */
    val toAccountId: Long? = null,
    /** Null for transfers and adjustments, which are movements rather than spending. */
    val categoryId: Long? = null,
    val budgetId: Long? = null,
    val title: String = "",
    val notes: String = "",
    val timestamp: Long = System.currentTimeMillis(),
)
