package com.squid.orbit.feature.money.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiDateRange
import com.squid.orbit.feature.ai.domain.AiMoneyMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.ai.domain.resolve
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import java.time.LocalDate

/**
 * Answering a question about money, from money that is already in the ledger.
 *
 * ## Where every figure comes from
 *
 * `MoneyCalc`. Not from here, and certainly not from the model.
 *
 * - expense and income totals → [summarise], which is an **allow-list**:
 *   `filter { it.type == EXPENSE }` and `filter { it.type == INCOME }`. A
 *   transfer and a balance correction are excluded by never being included,
 *   which is a stronger guarantee than remembering to exclude them.
 * - the net → `PeriodSummary.netCents`, which is income − expenses.
 * - the date window → [between], the same filter every Money screen uses.
 * - the account scope → [forAccount], likewise.
 *
 * This file contributes exactly two things `MoneyCalc` does not have: a
 * `categoryId` equality filter, and `.size`. Neither is an accounting rule.
 * There is no arithmetic in this file at all — no `+`, no `-`, no `*` on any
 * amount — which is the property `querycheck.py` asserts, because the moment
 * a query layer starts adding cents it has become a second ledger.
 *
 * ## Read-only, structurally
 *
 * It takes `List<Txn>` and returns a result. It holds no repository, no DAO and
 * no database, so there is nothing here that could write even by mistake.
 */
@Immutable
data class MoneyQueryResult(
    val metric: AiMoneyMetric,
    val period: AiQueryPeriod,
    /** Null for all-time, which is deliberately not a made-up range. */
    val range: AiDateRange?,
    /** The real category this was narrowed to, if any. Never a word the model said. */
    val category: Category? = null,
    /** The real account this was narrowed to, if any. */
    val account: Account? = null,

    /** Real EXPENSE rows only, in cents. */
    val expenseCents: Long = 0,
    /** Real INCOME rows only, in cents. */
    val incomeCents: Long = 0,
    /** Income − expenses, from `PeriodSummary`. */
    val netCents: Long = 0,

    /** How many rows contributed to [metric]. */
    val count: Int = 0,
    /** The rows themselves, newest first. Only populated for the list metric. */
    val rows: List<Txn> = emptyList(),

    val currencyCode: String = DefaultCurrencyCode,
    /**
     * Whether the contributing rows span more than one currency.
     *
     * When true, no total is meaningful and the card shows none. Adding ringgit
     * to dollars would produce a confident number that means nothing, and
     * `SummaryTrend` already refuses to do it — this refuses the same way.
     */
    val mixedCurrency: Boolean = false,
) {
    /** Whether anything at all matched. */
    val isEmpty: Boolean get() = count == 0
}

/** What a question could not be narrowed to. */
enum class MoneyQueryUnresolved { Account, Category }

/** What came of a Money question. */
sealed interface MoneyQueryOutcome {
    data class Answered(val result: MoneyQueryResult) : MoneyQueryOutcome

    /**
     * A name in the sentence matched no real row.
     *
     * The query stops here rather than widening. "berapa aku spend Maybank
     * bulan ni" with no Maybank account must say so — running across every
     * account instead would answer a question nobody asked, with a number that
     * looks right.
     */
    data class Unresolved(
        val what: MoneyQueryUnresolved,
        val said: String,
    ) : MoneyQueryOutcome
}

object MoneyQueryEngine {

    /**
     * The window a Money question gets when the sentence did not say.
     *
     * This month, because that is the window Money's own Summary screen opens
     * on (`SummaryRange.ThisMonth`) and the one a budget period usually spans.
     * All-time would be a different and much larger answer to the same words,
     * arrived at silently.
     */
    val DefaultPeriod: AiQueryPeriod = AiQueryPeriod.ThisMonth

    /** The most rows a list answer carries. A sheet is not a transactions screen. */
    const val MaxRows: Int = 25

    fun run(
        action: AiAction.QueryMoney,
        accounts: List<Account>,
        categories: List<Category>,
        transactions: List<Txn>,
        today: LocalDate,
    ): MoneyQueryOutcome {
        val period = action.period ?: DefaultPeriod
        val range = period.resolve(today)

        // ------------------------------------------------------- resolution
        val saidAccount = action.account?.trim()?.takeIf { it.isNotEmpty() }
        val account = if (saidAccount == null) {
            null
        } else {
            val resolved = MoneyAiResolve.account(saidAccount, accounts)
            accounts.firstOrNull { it.id == resolved.id }
                ?: return MoneyQueryOutcome.Unresolved(
                    MoneyQueryUnresolved.Account,
                    saidAccount,
                )
        }

        val saidCategory = action.category?.trim()?.takeIf { it.isNotEmpty() }
        val category = if (saidCategory == null) {
            null
        } else {
            resolveCategory(saidCategory, action.metric, categories)
                ?: return MoneyQueryOutcome.Unresolved(
                    MoneyQueryUnresolved.Category,
                    saidCategory,
                )
        }

        // ---------------------------------------------------------- filtering
        var rows = transactions
        if (range != null) rows = rows.between(range.start, range.endInclusive)
        if (account != null) rows = rows.forAccount(account.id)
        if (category != null) rows = rows.filter { it.categoryId == category.id }

        // --------------------------------------------------------- the figures
        //
        // One call. `summarise` is the function every Money screen uses, and it
        // is the only thing in this file that touches an amount.
        val summary = rows.summarise()

        val contributing = when (action.metric) {
            AiMoneyMetric.ExpenseTotal -> rows.filter { it.type == TxnType.EXPENSE }
            AiMoneyMetric.IncomeTotal -> rows.filter { it.type == TxnType.INCOME }
            AiMoneyMetric.NetCashFlow ->
                rows.filter { it.type == TxnType.EXPENSE || it.type == TxnType.INCOME }
            // A transfer is a transaction. "How many transactions" counts it;
            // "how much did I spend" does not, and `summarise` saw to that.
            AiMoneyMetric.TransactionCount, AiMoneyMetric.Transactions -> rows
        }

        val byAccount = accounts.associateBy { it.id }
        val currencies = contributing.map { currencyOf(it, byAccount) }.toSet()

        return MoneyQueryOutcome.Answered(
            MoneyQueryResult(
                metric = action.metric,
                period = period,
                range = range,
                category = category,
                account = account,
                expenseCents = summary.expenseCents,
                incomeCents = summary.incomeCents,
                netCents = summary.netCents,
                count = contributing.size,
                rows = if (action.metric == AiMoneyMetric.Transactions) {
                    contributing.sortedByDescending { it.timestamp }.take(MaxRows)
                } else {
                    emptyList()
                },
                currencyCode = currencies.singleOrNull()
                    ?: account?.currencyCode
                    ?: DefaultCurrencyCode,
                mixedCurrency = currencies.size > 1,
            ),
        )
    }

    /**
     * A category name to a real row, or null.
     *
     * Which pool to look in follows the metric: an expense question searches
     * expense categories, an income question income ones, and a question that
     * is about neither direction searches both. The cue table is reused — it is
     * the same table the write path uses, so "minyak" means Fuel in a question
     * exactly as it does in an entry — but the id always comes from a real row,
     * never from the cue.
     */
    private fun resolveCategory(
        said: String,
        metric: AiMoneyMetric,
        categories: List<Category>,
    ): Category? {
        val pools: List<Boolean> = when (metric) {
            AiMoneyMetric.ExpenseTotal -> listOf(false)
            AiMoneyMetric.IncomeTotal -> listOf(true)
            AiMoneyMetric.NetCashFlow,
            AiMoneyMetric.TransactionCount,
            AiMoneyMetric.Transactions,
            -> listOf(false, true)
        }

        for (forIncome in pools) {
            /*
             * Two passes, because a question has only one word in it and that
             * word could be either kind.
             *
             * `MoneyAiResolve.category` deliberately does not consult the cue
             * table for a *named* category: on the write path a name Orbit
             * cannot place is reported rather than quietly retried, so the
             * preview can say which word failed. Here there is no other word to
             * fall back to — somebody asking "berapa aku spend minyak" has said
             * the cue, not the category name — so the cue pass is run second,
             * explicitly, by handing the same word in as the description.
             *
             * Either way the id comes from a real row: the cue table maps a
             * word to a category *name*, and an install without a category by
             * that name gets no match rather than an invented id.
             */
            val named = MoneyAiResolve.category(
                said = said,
                description = "",
                categories = categories,
                forIncome = forIncome,
            )
            categories.firstOrNull { it.id == named.id }?.let { return it }

            val cued = MoneyAiResolve.category(
                said = null,
                description = said,
                categories = categories,
                forIncome = forIncome,
            )
            categories.firstOrNull { it.id == cued.id }?.let { return it }
        }
        return null
    }
}
