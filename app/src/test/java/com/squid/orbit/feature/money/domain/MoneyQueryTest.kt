package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiMoneyMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Answering questions about money, and the accounting rules that survive it.
 *
 * ## What is really being protected
 *
 * Phase 3 locked what a total means: expenses are `EXPENSE` rows, income is
 * `INCOME` rows, and transfers and balance corrections are in neither. Phase 6
 * adds a second way to reach those figures, which is exactly how a second set
 * of rules gets into an app — so most of this file is the same accounting
 * assertions again, from the query side.
 *
 * The test that matters most is [a transfer and a correction are in no total],
 * because that is the one a reimplementation would quietly get wrong.
 */
class MoneyQueryTest {

    private val today = LocalDate.of(2026, 10, 15)

    private val cash = Account(id = 1, name = "Cash", colorArgb = 0, isPrimary = true)
    private val maybank = Account(id = 2, name = "Maybank", colorArgb = 0)
    private val accounts = listOf(cash, maybank)

    private val fuel = Category(id = 11, name = "Fuel", iconKey = "fuel", colorArgb = 0)
    private val food = Category(id = 12, name = "Dining", iconKey = "food", colorArgb = 0)
    private val salary =
        Category(id = 20, name = "Salary", iconKey = "salary", colorArgb = 0, forIncome = true)
    private val categories = listOf(fuel, food, salary)

    private fun at(date: LocalDate): Long =
        LocalDateTime.of(date, java.time.LocalTime.NOON)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun txn(
        type: TxnType,
        cents: Long,
        date: LocalDate,
        categoryId: Long? = null,
        accountId: Long = 1,
        toAccountId: Long? = null,
    ) = Txn(
        type = type,
        amountCents = cents,
        accountId = accountId,
        toAccountId = toAccountId,
        categoryId = categoryId,
        timestamp = at(date),
    )

    /** October: two fuel expenses, one dining, one salary, one transfer, one correction. */
    private val ledger = listOf(
        txn(TxnType.EXPENSE, 5_000, LocalDate.of(2026, 10, 2), fuel.id),
        txn(TxnType.EXPENSE, 13_450, LocalDate.of(2026, 10, 9), fuel.id),
        txn(TxnType.EXPENSE, 2_500, LocalDate.of(2026, 10, 10), food.id),
        txn(TxnType.INCOME, 250_000, LocalDate.of(2026, 10, 1), salary.id),
        txn(TxnType.TRANSFER, 40_000, LocalDate.of(2026, 10, 5), null, accountId = 1, toAccountId = 2),
        txn(TxnType.ADJUSTMENT, -1_200, LocalDate.of(2026, 10, 6)),
        // September, to prove the window actually excludes.
        txn(TxnType.EXPENSE, 99_900, LocalDate.of(2026, 9, 20), fuel.id),
    )

    private fun ask(
        metric: AiMoneyMetric,
        category: String? = null,
        account: String? = null,
        period: AiQueryPeriod? = null,
    ) = MoneyQueryEngine.run(
        AiAction.QueryMoney(metric, category, account, period),
        accounts,
        categories,
        ledger,
        today,
    )

    private fun answered(outcome: MoneyQueryOutcome): MoneyQueryResult =
        (outcome as MoneyQueryOutcome.Answered).result

    // ------------------------------------------------------------- the totals

    @Test
    fun `berapa aku spend bulan ni is this month's expenses only`() {
        val result = answered(ask(AiMoneyMetric.ExpenseTotal))
        // 50.00 + 134.50 + 25.00. September's 999.00 is outside the window.
        assertEquals(20_950L, result.expenseCents)
        assertEquals(3, result.count)
        assertEquals(AiQueryPeriod.ThisMonth, result.period)
    }

    @Test
    fun `a transfer and a correction are in no total`() {
        // The Phase 3 rule, re-checked from the query side. Both rows are in
        // the window and both are excluded — by `summarise`, which is an
        // allow-list, not by anything this feature remembered to do.
        val expense = answered(ask(AiMoneyMetric.ExpenseTotal))
        val income = answered(ask(AiMoneyMetric.IncomeTotal))
        val net = answered(ask(AiMoneyMetric.NetCashFlow))

        assertEquals(20_950L, expense.expenseCents)
        assertEquals(250_000L, income.incomeCents)
        assertEquals(250_000L - 20_950L, net.netCents)

        // Were the transfer counted it would show as 40_000 somewhere; were
        // the correction counted the net would be 1_200 lighter.
        assertTrue(net.netCents == 229_050L)
    }

    @Test
    fun `berapa aku spend minyak bulan ni resolves Fuel and totals only Fuel`() {
        val result = answered(ask(AiMoneyMetric.ExpenseTotal, category = "minyak"))
        assertEquals(fuel.id, result.category?.id)
        assertEquals(18_450L, result.expenseCents)
        assertEquals(2, result.count)
    }

    @Test
    fun `berapa income aku bulan ni is income only`() {
        val result = answered(ask(AiMoneyMetric.IncomeTotal))
        assertEquals(250_000L, result.incomeCents)
        assertEquals(1, result.count)
    }

    @Test
    fun `net cash flow last month uses the previous calendar month`() {
        val result = answered(ask(AiMoneyMetric.NetCashFlow, period = AiQueryPeriod.LastMonth))
        assertEquals(LocalDate.of(2026, 9, 1), result.range?.start)
        assertEquals(LocalDate.of(2026, 9, 30), result.range?.endInclusive)
        // September held one 999.00 expense and nothing else.
        assertEquals(99_900L, result.expenseCents)
        assertEquals(0L, result.incomeCents)
        assertEquals(-99_900L, result.netCents)
    }

    @Test
    fun `a transaction count counts every kind of entry`() {
        // A transfer is a transaction. "How many transactions" includes it;
        // "how much did I spend" does not, and both are right.
        val result = answered(ask(AiMoneyMetric.TransactionCount))
        assertEquals(6, result.count)
    }

    @Test
    fun `a list answer carries the real rows, newest first`() {
        val result = answered(ask(AiMoneyMetric.Transactions, category = "minyak"))
        assertEquals(2, result.rows.size)
        assertTrue(result.rows[0].timestamp > result.rows[1].timestamp)
        assertTrue(result.rows.all { it.categoryId == fuel.id })
    }

    @Test
    fun `only a list answer carries rows`() {
        // A total is a figure. Shipping the rows with it would put the whole
        // ledger into a result model that does not display them.
        assertTrue(answered(ask(AiMoneyMetric.ExpenseTotal)).rows.isEmpty())
        assertTrue(answered(ask(AiMoneyMetric.TransactionCount)).rows.isEmpty())
    }

    // --------------------------------------------------------- the resolution

    @Test
    fun `an account that does not exist is refused, not ignored`() {
        // The §6 rule. Running across every account instead would answer a
        // question nobody asked, with a number that looks right.
        val outcome = ask(AiMoneyMetric.ExpenseTotal, account = "CIMB")
        val unresolved = outcome as MoneyQueryOutcome.Unresolved
        assertEquals(MoneyQueryUnresolved.Account, unresolved.what)
        assertEquals("CIMB", unresolved.said)
    }

    @Test
    fun `a category that does not exist is refused, not ignored`() {
        val outcome = ask(AiMoneyMetric.ExpenseTotal, category = "zzz")
        val unresolved = outcome as MoneyQueryOutcome.Unresolved
        assertEquals(MoneyQueryUnresolved.Category, unresolved.what)
    }

    @Test
    fun `a named account narrows to that account`() {
        val result = answered(ask(AiMoneyMetric.TransactionCount, account = "Maybank"))
        assertEquals(maybank.id, result.account?.id)
        // Only the transfer touches Maybank, as its destination.
        assertEquals(1, result.count)
    }

    @Test
    fun `an income question looks in the income categories`() {
        val result = answered(ask(AiMoneyMetric.IncomeTotal, category = "salary"))
        assertEquals(salary.id, result.category?.id)
        assertEquals(250_000L, result.incomeCents)
    }

    @Test
    fun `the category id always comes from a real row`() {
        // "minyak" is a cue word, not a category name. The cue table maps it to
        // the *name* Fuel, and the id comes from the row called that — so an
        // install with no Fuel category gets a refusal, not an invented id.
        val withoutFuel = MoneyQueryEngine.run(
            AiAction.QueryMoney(AiMoneyMetric.ExpenseTotal, category = "minyak"),
            accounts,
            listOf(food, salary),
            ledger,
            today,
        )
        assertTrue(withoutFuel is MoneyQueryOutcome.Unresolved)
    }

    // ------------------------------------------------------------- the window

    @Test
    fun `no period stated means this month`() {
        assertEquals(AiQueryPeriod.ThisMonth, MoneyQueryEngine.DefaultPeriod)
        val result = answered(ask(AiMoneyMetric.ExpenseTotal))
        assertEquals(LocalDate.of(2026, 10, 1), result.range?.start)
        assertEquals(LocalDate.of(2026, 10, 31), result.range?.endInclusive)
    }

    @Test
    fun `all time has no range and filters nothing out`() {
        val result = answered(ask(AiMoneyMetric.ExpenseTotal, period = AiQueryPeriod.AllTime))
        // Null rather than a made-up lower bound.
        assertEquals(null, result.range)
        assertEquals(20_950L + 99_900L, result.expenseCents)
    }

    @Test
    fun `this week is the week the day falls in`() {
        // 15 Oct 2026 is a Thursday; the week starts Monday the 12th.
        val result = answered(ask(AiMoneyMetric.TransactionCount, period = AiQueryPeriod.ThisWeek))
        assertEquals(LocalDate.of(2026, 10, 12), result.range?.start)
        assertEquals(LocalDate.of(2026, 10, 18), result.range?.endInclusive)
    }

    // ------------------------------------------------------------ empty data

    @Test
    fun `a period with nothing in it is empty rather than zero-with-confidence`() {
        val result = answered(ask(AiMoneyMetric.ExpenseTotal, period = AiQueryPeriod.Yesterday))
        assertTrue(result.isEmpty)
        assertEquals(0, result.count)
    }

    // --------------------------------------------------------- mixed currency

    @Test
    fun `a total spanning two currencies refuses to be one number`() {
        // Adding ringgit to dollars produces a confident figure that means
        // nothing. `SummaryTrend` already filters by currency for this reason;
        // this flags it instead so the card can say so.
        val usd = Account(id = 3, name = "PayPal", colorArgb = 0, currencyCode = "USD")
        val mixed = ledger + txn(TxnType.EXPENSE, 1_000, LocalDate.of(2026, 10, 3), fuel.id, accountId = 3)
        val result = answered(
            MoneyQueryEngine.run(
                AiAction.QueryMoney(AiMoneyMetric.ExpenseTotal),
                accounts + usd,
                categories,
                mixed,
                today,
            ),
        )
        assertTrue(result.mixedCurrency)
    }

    @Test
    fun `one currency is not flagged as mixed`() {
        assertFalse(answered(ask(AiMoneyMetric.ExpenseTotal)).mixedCurrency)
    }

    // ------------------------------------------------------------- read only

    @Test
    fun `running a query changes nothing`() {
        // The whole ledger, before and after, compared by value. A query takes
        // a list and returns a result; there is no repository in reach.
        val before = ledger.map { it.copy() }
        for (metric in AiMoneyMetric.entries) {
            ask(metric)
            ask(metric, category = "minyak")
            ask(metric, period = AiQueryPeriod.AllTime)
        }
        assertEquals(before, ledger)
    }
}
