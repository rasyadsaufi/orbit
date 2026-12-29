package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * What the ledger says after an AI-confirmed transaction lands in it.
 *
 * ## Why this test exists at all
 *
 * Because the risk in connecting a language model to a ledger is not that it
 * writes a wrong number — a person reads the number before pressing Save. The
 * risk is that it quietly acquires its own way of *counting*: a second balance
 * formula, a second cash-flow definition, a correction that leaks into a
 * spending total.
 *
 * So every figure here is computed by the shipping functions in `MoneyCalc.kt`
 * and `BudgetCalc.kt`, over a ledger that holds rows the AI path produced beside
 * rows entered by hand. Nothing in the Money AI files calculates money, and this
 * is the test that says so: the rows go in through
 * [MoneyAiBridge.plan] and every total afterwards comes from the same function
 * Money home calls.
 */
class MoneyAiAccountingTest {

    private val today = LocalDate.of(2026, 10, 7)
    private val noon = LocalTime.of(12, 0)
    private val month = YearMonth.of(2026, 10)

    private val wallet = Account(
        id = 1,
        name = "Cash",
        colorArgb = 0,
        openingBalanceCents = 100_00L,
        isPrimary = true,
    )

    private val categories = listOf(
        Category(id = 11, name = "Fuel", iconKey = "fuel", colorArgb = 0),
        Category(id = 20, name = "Salary", iconKey = "salary", colorArgb = 0, forIncome = true),
    )

    private fun stamp(date: LocalDate, at: LocalTime = noon): Long =
        java.time.LocalDateTime.of(date, at).toEpochMillis()

    /** A row the AI path produced, confirmed by a person. */
    private fun aiRow(action: AiAction): Txn {
        val draft = MoneyAiBridge.draftFrom(action, listOf(wallet), categories, today)!!
        val plan = MoneyAiBridge.plan(draft, noon) as MoneyAiPlan.Ready
        return (plan.save as MoneyAiSave.AddTransaction).txn
    }

    private val aiExpense = aiRow(AiAction.AddExpense(5_000L, "minyak"))
    private val aiIncome = aiRow(AiAction.AddIncome(250_000L, "gaji"))

    /** A row entered by hand, for the AI rows to sit beside. */
    private val manualExpense = Txn(
        id = 100,
        type = TxnType.EXPENSE,
        amountCents = 2_000L,
        accountId = 1,
        categoryId = 11,
        title = "lunch",
        timestamp = stamp(today),
    )

    /** A balance correction, which must stay out of every spending figure. */
    private val correction = Txn(
        id = 200,
        type = TxnType.ADJUSTMENT,
        amountCents = -2_700L,
        accountId = 1,
        title = "correction",
        timestamp = stamp(today),
    )

    private val ledger = listOf(aiExpense.copy(id = 1), aiIncome.copy(id = 2), manualExpense, correction)

    // ----------------------------------------------------------- the balance

    @Test
    fun `the balance is opening plus income minus expenses plus corrections`() {
        // 100.00 + 2500.00 − 50.00 − 20.00 − 27.00
        val expected = 100_00L + 250_000L - 5_000L - 2_000L - 2_700L
        assertEquals(expected, balanceOf(wallet, ledger))
    }

    @Test
    fun `an AI row moves the balance by exactly its own amount and no more`() {
        val before = balanceOf(wallet, listOf(manualExpense, correction))
        val after = balanceOf(wallet, listOf(manualExpense, correction, aiExpense.copy(id = 1)))
        assertEquals(-5_000L, after - before)
    }

    @Test
    fun `an AI income row moves the balance up by its amount`() {
        val before = balanceOf(wallet, emptyList())
        val after = balanceOf(wallet, listOf(aiIncome.copy(id = 2)))
        assertEquals(250_000L, after - before)
    }

    // --------------------------------------------------------- the cash flow

    @Test
    fun `net cash flow is income minus expenses and excludes the correction`() {
        val summary = ledger.inMonth(month).summarise()
        assertEquals(250_000L, summary.incomeCents)
        assertEquals(7_000L, summary.expenseCents)
        assertEquals(250_000L - 7_000L, summary.netCents)
    }

    @Test
    fun `the correction stays out of spending however many AI rows are beside it`() {
        // The specific failure this guards: a −27.00 correction being added to
        // a 50.00 expense and reported as 77.00 of spending.
        val withoutCorrection = ledger.filter { it.type != TxnType.ADJUSTMENT }.inMonth(month).summarise()
        val withCorrection = ledger.inMonth(month).summarise()
        assertEquals(withoutCorrection.expenseCents, withCorrection.expenseCents)
        assertEquals(withoutCorrection.incomeCents, withCorrection.incomeCents)
    }

    @Test
    fun `an AI expense counts in the category breakdown and the correction does not`() {
        val breakdown = categoryBreakdown(
            accountId = wallet.id,
            txns = ledger,
            start = today.withDayOfMonth(1),
            endInclusive = today.withDayOfMonth(28),
            income = false,
        )
        val fuel = breakdown.firstOrNull { it.categoryId == 11L }
        assertTrue("the AI row is missing from the breakdown", fuel != null)
        // 50.00 from the AI row plus 20.00 from the manual one. The correction
        // has no category and must not appear anywhere here.
        assertEquals(7_000L, fuel!!.amountCents)
        assertTrue(breakdown.none { it.amountCents == 2_700L })
    }

    // ------------------------------------------------------------- budgets

    @Test
    fun `an AI row counts toward a budget through its category, not through a tag`() {
        // budgetId is deliberately null on an AI row — a sentence does not name
        // a plan. The budget still counts it, because BudgetCalc counts by
        // category rule, exactly as it does for a hand-entered row.
        val budget = com.squid.orbit.feature.money.data.Budget(
            id = 1,
            name = "Petrol",
            limitCents = 20_000L,
            startEpochDay = today.withDayOfMonth(1).toEpochDay(),
            endEpochDay = today.withDayOfMonth(28).toEpochDay(),
            colorArgb = 0,
            categoryIds = listOf(11L),
        )
        assertTrue("the AI row arrived pre-tagged", aiExpense.budgetId == null)

        val progress = progressOf(budget, ledger, today)
        assertEquals(7_000L, progress.amountCents)
    }

    @Test
    fun `a correction never reaches a budget`() {
        val budget = com.squid.orbit.feature.money.data.Budget(
            id = 1,
            name = "Everything",
            limitCents = 100_000L,
            startEpochDay = today.withDayOfMonth(1).toEpochDay(),
            endEpochDay = today.withDayOfMonth(28).toEpochDay(),
            colorArgb = 0,
            categoryIds = listOf(11L, 20L),
        )
        val withCorrection = progressOf(budget, ledger, today).amountCents
        val without = progressOf(budget, ledger.filter { it.type != TxnType.ADJUSTMENT }, today)
            .amountCents
        assertEquals(without, withCorrection)
    }

    // ---------------------------------------------------- one accounting path

    @Test
    fun `an AI row and a hand-entered row of the same shape are indistinguishable`() {
        // The real guarantee. If these two rows are equal apart from their id,
        // then there is nothing about an AI transaction for any calculation to
        // treat differently — because no calculation can tell them apart.
        val byHand = Txn(
            id = 0,
            type = TxnType.EXPENSE,
            amountCents = 5_000L,
            accountId = 1,
            toAccountId = null,
            categoryId = 11,
            budgetId = null,
            title = "minyak",
            notes = "",
            timestamp = stamp(today),
        )
        assertEquals(byHand, aiExpense)
    }

    @Test
    fun `a day's figure from an AI row is its cash flow and not its balance effect`() {
        val groups = ledger.groupedByDay()
        val day = groups.first { it.date == today }
        // Income 2500 − expenses 70. The correction is reported separately.
        assertEquals(250_000L - 7_000L, day.netCents)
        assertEquals(-2_700L, day.adjustmentCents)
        assertEquals(4, day.entries.size)
    }
}
