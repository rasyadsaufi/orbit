package com.squid.orbit.feature.money.domain

import com.squid.orbit.core.ui.QueryCard
import com.squid.orbit.core.ui.QueryDomain
import com.squid.orbit.core.ui.QueryLine
import com.squid.orbit.core.ui.QueryRow
import com.squid.orbit.feature.ai.domain.AiMoneyMetric
import com.squid.orbit.feature.money.data.TxnType

/**
 * The result, as a card.
 *
 * Pure on purpose: no Compose in reach, so the choices below — which figure
 * is the headline, what to say when nothing matched, when to refuse to add
 * two currencies together — are compiled and tested off-device like any
 * other logic.
 */
fun cardOf(outcome: MoneyQueryOutcome): QueryCard = when (outcome) {
    is MoneyQueryOutcome.Unresolved -> QueryCard(
        domain = QueryDomain.Money,
        title = when (outcome.what) {
            MoneyQueryUnresolved.Account -> "Account not found"
            MoneyQueryUnresolved.Category -> "Category not found"
        },
        // Says which word failed, so the person can use the real name — rather
        // than silently widening to every account and answering a different
        // question with a number that looks right.
        empty = when (outcome.what) {
            MoneyQueryUnresolved.Account ->
                "There is no account called “${outcome.said}”."
            MoneyQueryUnresolved.Category ->
                "There is no category called “${outcome.said}”."
        },
    )

    is MoneyQueryOutcome.Answered -> answeredCard(outcome.result)
}

private fun answeredCard(result: MoneyQueryResult): QueryCard {
    val base = when (result.metric) {
        AiMoneyMetric.ExpenseTotal -> "Spending"
        AiMoneyMetric.IncomeTotal -> "Income"
        AiMoneyMetric.NetCashFlow -> "Net cash flow"
        AiMoneyMetric.TransactionCount -> "Transactions"
        AiMoneyMetric.Transactions -> "Transactions"
    }
    val scope = listOfNotNull(result.category?.name, result.account?.name)
    val title = if (scope.isEmpty()) base else scope.joinToString(" · ") + " · " + base

    fun money(cents: Long): String = formatCents(cents, result.currencyCode)

    val empty = if (result.isEmpty) {
        when (result.metric) {
            AiMoneyMetric.ExpenseTotal -> "No expenses found for this period."
            AiMoneyMetric.IncomeTotal -> "No income found for this period."
            AiMoneyMetric.NetCashFlow -> "Nothing came in or went out in this period."
            AiMoneyMetric.TransactionCount,
            AiMoneyMetric.Transactions,
            -> "No transactions found for this period."
        }
    } else {
        null
    }

    // A total across two currencies is not a number. Said rather than summed.
    val caveat = if (result.mixedCurrency) {
        "These accounts use more than one currency, so Orbit has not added them up."
    } else {
        null
    }
    val suppressFigure = result.mixedCurrency || empty != null

    return QueryCard(
        domain = QueryDomain.Money,
        title = title,
        period = result.period.label,
        headline = when {
            suppressFigure -> null
            result.metric == AiMoneyMetric.ExpenseTotal -> money(result.expenseCents)
            result.metric == AiMoneyMetric.IncomeTotal -> money(result.incomeCents)
            result.metric == AiMoneyMetric.TransactionCount -> result.count.toString()
            else -> null
        },
        support = when {
            empty != null -> null
            result.metric == AiMoneyMetric.TransactionCount ->
                if (result.count == 1) "entry" else "entries"
            else -> countLabel(result.count)
        },
        caveat = caveat,
        lines = if (result.metric == AiMoneyMetric.NetCashFlow && !suppressFigure) {
            listOf(
                QueryLine("Income", money(result.incomeCents)),
                QueryLine("Expenses", money(result.expenseCents)),
                QueryLine("Net", money(result.netCents)),
            )
        } else {
            emptyList()
        },
        rows = result.rows.map { txn ->
            QueryRow(
                title = txn.title.ifBlank { txn.type.name.lowercase().replaceFirstChar { it.uppercase() } },
                supporting = txn.timestamp.toLocalDate().asDateShort(),
                trailing = (if (txn.type == TxnType.EXPENSE) "−" else "") +
                    formatCents(txn.amountCents, result.currencyCode),
            )
        },
        empty = empty,
    )
}

private fun countLabel(count: Int): String =
    if (count == 1) "1 transaction" else "$count transactions"
