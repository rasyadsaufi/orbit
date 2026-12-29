package com.squid.orbit.feature.money.domain

import com.squid.orbit.core.ui.QueryDomain
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiMoneyMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * What a money answer actually says on screen.
 *
 * The figures are the engine's; what is tested here is whether the card is
 * honest about them — that an empty period says so rather than showing
 * `RM 0.00`, that a two-currency total shows no total at all, and that an
 * unresolved name names the word that failed.
 */
class MoneyQueryCardTest {

    private val today = LocalDate.of(2026, 10, 15)

    private val cash = Account(id = 1, name = "Cash", colorArgb = 0, isPrimary = true)
    private val usd = Account(id = 3, name = "PayPal", colorArgb = 0, currencyCode = "USD")
    private val fuel = Category(id = 11, name = "Fuel", iconKey = "fuel", colorArgb = 0)

    private fun at(date: LocalDate): Long =
        LocalDateTime.of(date, LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val ledger = listOf(
        Txn(type = TxnType.EXPENSE, amountCents = 5_000, accountId = 1, categoryId = 11, title = "Minyak", timestamp = at(LocalDate.of(2026, 10, 2))),
        Txn(type = TxnType.INCOME, amountCents = 250_000, accountId = 1, categoryId = null, title = "Gaji", timestamp = at(LocalDate.of(2026, 10, 1))),
    )

    private fun card(
        metric: AiMoneyMetric,
        category: String? = null,
        account: String? = null,
        period: AiQueryPeriod? = null,
        accounts: List<Account> = listOf(cash),
        rows: List<Txn> = ledger,
    ) = cardOf(
        MoneyQueryEngine.run(
            AiAction.QueryMoney(metric, category, account, period),
            accounts,
            listOf(fuel),
            rows,
            today,
        ),
    )

    @Test
    fun `a spending answer shows the figure and the count`() {
        val card = card(AiMoneyMetric.ExpenseTotal)
        assertEquals(QueryDomain.Money, card.domain)
        assertEquals("This month", card.period)
        assertEquals(formatCents(5_000, "MYR"), card.headline)
        assertEquals("1 transaction", card.support)
    }

    @Test
    fun `the title names the category it was narrowed to`() {
        assertEquals("Fuel · Spending", card(AiMoneyMetric.ExpenseTotal, category = "minyak").title)
        assertEquals("Spending", card(AiMoneyMetric.ExpenseTotal).title)
    }

    @Test
    fun `a net cash flow answer shows all three lines`() {
        val card = card(AiMoneyMetric.NetCashFlow)
        assertEquals(listOf("Income", "Expenses", "Net"), card.lines.map { it.label })
        assertEquals(formatCents(245_000, "MYR"), card.lines.last().value)
    }

    @Test
    fun `an empty period says so rather than showing zero`() {
        // "RM 0.00" and "no expenses" are different answers, and only one of
        // them is true.
        val card = card(AiMoneyMetric.ExpenseTotal, period = AiQueryPeriod.Yesterday)
        assertNull(card.headline)
        assertEquals("No expenses found for this period.", card.empty)
    }

    @Test
    fun `two currencies show no total at all`() {
        val mixed = ledger + Txn(
            type = TxnType.EXPENSE, amountCents = 1_000, accountId = 3,
            categoryId = 11, timestamp = at(LocalDate.of(2026, 10, 3)),
        )
        val card = card(AiMoneyMetric.ExpenseTotal, accounts = listOf(cash, usd), rows = mixed)
        // The figure is suppressed, not shown with a footnote: adding ringgit
        // to dollars produces a number that means nothing.
        assertNull(card.headline)
        assertTrue(assertNotNull(card.caveat).let { card.caveat!! }.contains("more than one currency"))
    }

    @Test
    fun `an account that does not exist names the word that failed`() {
        val card = card(AiMoneyMetric.ExpenseTotal, account = "CIMB")
        assertEquals("Account not found", card.title)
        assertTrue(card.empty!!.contains("CIMB"))
        assertNull(card.headline)
    }

    @Test
    fun `a transaction row shows its own title, date and amount`() {
        val card = card(AiMoneyMetric.Transactions)
        assertEquals(2, card.rows.size)
        assertTrue(card.rows.any { it.title == "Minyak" })
        assertTrue(card.rows.all { it.trailing != null && it.supporting != null })
    }

    @Test
    fun `no card ever offers advice`() {
        val banned = listOf("should", "overspend", "too much", "try to", "cut back")
        for (metric in AiMoneyMetric.entries) {
            val text = card(metric).let {
                listOfNotNull(it.title, it.headline, it.support, it.caveat, it.empty)
            }.joinToString(" ").lowercase()
            for (word in banned) {
                assertTrue("a card said “$word”", !text.contains(word))
            }
        }
    }
}
