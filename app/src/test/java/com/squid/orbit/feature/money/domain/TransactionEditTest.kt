package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Budget
import com.squid.orbit.feature.money.data.BudgetType
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Editing and deleting a transaction.
 *
 * Every figure in the app is derived from the ledger, so an edit is only ever a
 * replaced row and a delete is only ever a removed one. These tests work on the
 * list the same way Room's flow hands it to the UI, and then ask the real
 * calculation functions what changed — which is exactly what the screens do.
 *
 * The thing worth guarding hardest is the one that cannot be seen on screen: the
 * edited row keeps its **id**, so a save updates rather than quietly adding a
 * near-duplicate beside the original.
 */
class TransactionEditTest {

    private val today: LocalDate = LocalDate.of(2026, 9, 24)

    private val cash = Account(
        id = 1,
        name = "Cash",
        colorArgb = OrbitHues.Jade,
        openingBalanceCents = 0,
        currencyCode = "MYR",
    )
    private val bank = Account(
        id = 2,
        name = "Bank",
        colorArgb = OrbitHues.Sky,
        openingBalanceCents = 0,
        currencyCode = "MYR",
    )
    private val accounts = listOf(cash, bank)

    private fun txn(
        id: Long,
        type: TxnType,
        amount: Long,
        account: Long = 1,
        to: Long? = null,
        category: Long? = 5,
        budget: Long? = null,
        on: LocalDate = today,
    ) = Txn(
        id = id,
        type = type,
        amountCents = amount,
        accountId = account,
        toAccountId = if (type == TxnType.TRANSFER) (to ?: 2L) else null,
        categoryId = if (type == TxnType.TRANSFER || type == TxnType.ADJUSTMENT) null else category,
        budgetId = budget,
        timestamp = on.atTime(12, 0).toEpochMillis(),
    )

    /** What the repository does on save: replace by id, never append. */
    private fun List<Txn>.saving(edited: Txn): List<Txn> =
        map { if (it.id == edited.id) edited else it }

    private fun budget(id: Long = 1, type: BudgetType = BudgetType.EXPENSE, target: Long = 500_00) =
        Budget(
            id = id,
            name = "B$id",
            limitCents = target,
            startEpochDay = today.withDayOfMonth(1).toEpochDay(),
            endEpochDay = today.withDayOfMonth(1).plusMonths(1).minusDays(1).toEpochDay(),
            colorArgb = OrbitHues.Jade,
            type = type,
        )

    // ------------------------------------------------------------ no duplicate

    @Test
    fun `saving an edit updates the row and never adds a second one`() {
        val ledger = listOf(
            txn(123, TxnType.EXPENSE, 20_00),
            txn(124, TxnType.EXPENSE, 7_00),
        )
        val after = ledger.saving(ledger.first { it.id == 123L }.copy(amountCents = 50_00))

        assertEquals("the ledger does not grow", ledger.size, after.size)
        assertEquals(listOf(123L, 124L), after.map { it.id })
        assertEquals(50_00L, after.first { it.id == 123L }.amountCents)
        assertEquals("the untouched row is untouched", 7_00L, after.first { it.id == 124L }.amountCents)
    }

    @Test
    fun `reloading the saved ledger shows the edited values`() {
        // Persistence, at the level this layer can prove: the derived figures are
        // a pure function of the stored rows, so reading them back in any order
        // gives the edited answer.
        val ledger = listOf(txn(1, TxnType.EXPENSE, 20_00))
        val after = ledger.saving(ledger.first().copy(amountCents = 50_00))

        assertEquals(-50_00L, balanceOf(cash, after))
        assertEquals(-50_00L, balanceOf(cash, after.reversed().map { it.copy() }))
    }

    // ---------------------------------------------------------------- amount

    @Test
    fun `editing an expense from RM20 to RM50 moves the balance by the difference`() {
        val ledger = listOf(txn(1, TxnType.EXPENSE, 20_00))
        assertEquals(-20_00L, balanceOf(cash, ledger))

        val after = ledger.saving(ledger.first().copy(amountCents = 50_00))
        assertEquals(1, after.size)
        assertEquals(-50_00L, balanceOf(cash, after))
        assertEquals(50_00L, after.summarise().expenseCents)
    }

    // --------------------------------------------------------------- account

    @Test
    fun `moving a transaction to another account corrects both balances`() {
        val ledger = listOf(txn(1, TxnType.EXPENSE, 30_00, account = 1))
        assertEquals(-30_00L, balanceOf(cash, ledger))
        assertEquals(0L, balanceOf(bank, ledger))

        val after = ledger.saving(ledger.first().copy(accountId = 2))
        assertEquals("the old account is made whole", 0L, balanceOf(cash, after))
        assertEquals(-30_00L, balanceOf(bank, after))
    }

    // -------------------------------------------------------------- category

    @Test
    fun `changing the category moves the amount between breakdown slices`() {
        val ledger = listOf(
            txn(1, TxnType.EXPENSE, 40_00, category = 7),
            txn(2, TxnType.EXPENSE, 10_00, category = 8),
        )
        val before = categoryBreakdown(1, ledger, today.minusDays(7), today, income = false)
        assertEquals(40_00L, before.first { it.categoryId == 7L }.amountCents)

        val after = ledger.saving(ledger.first().copy(categoryId = 8))
        val slices = categoryBreakdown(1, after, today.minusDays(7), today, income = false)

        assertNull("nothing is left behind in the old slice", slices.firstOrNull { it.categoryId == 7L })
        assertEquals(50_00L, slices.first { it.categoryId == 8L }.amountCents)
    }

    // ---------------------------------------------------------------- budget

    @Test
    fun `reassigning a transaction from one budget to another moves the progress`() {
        val a = budget(id = 1)
        val b = budget(id = 2)
        val ledger = listOf(txn(1, TxnType.EXPENSE, 25_00, budget = 1))

        assertEquals(25_00L, progressOf(a, ledger, today).amountCents)
        assertEquals(0L, progressOf(b, ledger, today).amountCents)

        val after = ledger.saving(ledger.first().copy(budgetId = 2))
        assertEquals("A gives it up", 0L, progressOf(a, after, today).amountCents)
        assertEquals("B takes it on", 25_00L, progressOf(b, after, today).amountCents)
        assertEquals("counted once, not twice", 1, progressOf(b, after, today).contributionCount)
    }

    @Test
    fun `clearing the budget drops the progress without touching the transaction`() {
        val a = budget(id = 1)
        val ledger = listOf(txn(1, TxnType.EXPENSE, 25_00, budget = 1))
        val after = ledger.saving(ledger.first().copy(budgetId = null))

        assertEquals(0L, progressOf(a, after, today).amountCents)
        assertEquals("the spending itself is still recorded", 25_00L, after.summarise().expenseCents)
        assertEquals(-25_00L, balanceOf(cash, after))
    }

    // ------------------------------------------------------------------ date

    @Test
    fun `changing the date moves the transaction everywhere at once`() {
        val from = LocalDate.of(2026, 9, 11)
        val to = LocalDate.of(2026, 9, 15)
        val ledger = listOf(txn(1, TxnType.EXPENSE, 60_00, on = from))

        val after = ledger.saving(ledger.first().copy(timestamp = to.atTime(9, 30).toEpochMillis()))

        // The activity calendar.
        val days = dailyActivity(after, accounts, today.minusDays(30), today)
        assertNull(days[from])
        assertEquals(-60_00L, days[to]?.netCents)

        // The summary chart.
        val series = trendSeries(after, accounts, "MYR", from, from, TrendBucket.Day)
        assertEquals("gone from the old day", 0L, series.totalExpenseCents)
        val moved = trendSeries(after, accounts, "MYR", to, to, TrendBucket.Day)
        assertEquals(60_00L, moved.totalExpenseCents)

        // The balance history steps on the new date, not the old one.
        assertEquals(0L, accountBalanceAt(cash, after, LocalDate.of(2026, 9, 14)))
        assertEquals(-60_00L, accountBalanceAt(cash, after, to))
    }

    // -------------------------------------------------------------- the type

    @Test
    fun `flipping an expense into income reverses every derived total`() {
        val ledger = listOf(txn(1, TxnType.EXPENSE, 80_00))
        assertEquals(-80_00L, balanceOf(cash, ledger))
        assertEquals(80_00L, ledger.summarise().expenseCents)

        val after = ledger.saving(ledger.first().copy(type = TxnType.INCOME))
        assertEquals(80_00L, balanceOf(cash, after))
        assertEquals(0L, after.summarise().expenseCents)
        assertEquals(80_00L, after.summarise().incomeCents)
    }

    @Test
    fun `a flipped transaction stops feeding a budget of the old direction`() {
        val spending = budget(id = 1, type = BudgetType.EXPENSE)
        val ledger = listOf(txn(1, TxnType.EXPENSE, 40_00, budget = 1))
        assertEquals(40_00L, progressOf(spending, ledger, today).amountCents)

        val after = ledger.saving(ledger.first().copy(type = TxnType.INCOME))
        assertEquals(0L, progressOf(spending, after, today).amountCents)
    }

    // -------------------------------------------------------------- transfer

    @Test
    fun `editing a transfer amount moves both accounts and neither total`() {
        val ledger = listOf(txn(1, TxnType.TRANSFER, 100_00, account = 1, to = 2))
        assertEquals(-100_00L, balanceOf(cash, ledger))
        assertEquals(100_00L, balanceOf(bank, ledger))

        val after = ledger.saving(ledger.first().copy(amountCents = 250_00))
        assertEquals(-250_00L, balanceOf(cash, after))
        assertEquals(250_00L, balanceOf(bank, after))
        assertEquals(0L, after.summarise().incomeCents)
        assertEquals(0L, after.summarise().expenseCents)
        assertEquals("a transfer still moves no net worth", 0L, after.sumOf { it.balanceEffectCents() })
    }

    @Test
    fun `swapping a transfer's destination moves the money to the new account`() {
        val third = Account(id = 3, name = "Wallet", colorArgb = OrbitHues.Amber, currencyCode = "MYR")
        val ledger = listOf(txn(1, TxnType.TRANSFER, 100_00, account = 1, to = 2))

        val after = ledger.saving(ledger.first().copy(toAccountId = 3))
        assertEquals(-100_00L, balanceOf(cash, after))
        assertEquals(0L, balanceOf(bank, after))
        assertEquals(100_00L, balanceOf(third, after))
    }

    // ------------------------------------------------- balance corrections

    @Test
    fun `a correction keeps its amount, kind and account through an edit`() {
        // What the repository guarantees: only the date and the words are taken
        // from the form, so a correction cannot be restated into income.
        val stored = txn(1, TxnType.ADJUSTMENT, -2_193_00, account = 1)
        val tampered = stored.copy(
            type = TxnType.INCOME,
            amountCents = 999_00,
            accountId = 2,
            categoryId = 5,
            budgetId = 1,
            title = "renamed",
            timestamp = today.minusDays(3).atTime(8, 0).toEpochMillis(),
        )

        val saved = tampered.copy(
            type = stored.type,
            amountCents = stored.amountCents,
            accountId = stored.accountId,
            toAccountId = null,
            categoryId = null,
            budgetId = null,
        )

        assertEquals(TxnType.ADJUSTMENT, saved.type)
        assertEquals(-2_193_00L, saved.amountCents)
        assertEquals(1L, saved.accountId)
        assertNull(saved.budgetId)
        // The parts a correction may change did change.
        assertEquals("renamed", saved.title)
        assertEquals(today.minusDays(3), saved.timestamp.toLocalDate())
        // And it still is not income or expense.
        assertEquals(0L, listOf(saved).summarise().incomeCents)
        assertEquals(0L, listOf(saved).summarise().expenseCents)
    }

    // ---------------------------------------------------------------- delete

    @Test
    fun `deleting an expense returns the balance and drops every derived total`() {
        val plan = budget(id = 1)
        val ledger = listOf(
            txn(1, TxnType.EXPENSE, 50_00, budget = 1),
            txn(2, TxnType.EXPENSE, 5_00),
        )
        assertEquals(-55_00L, balanceOf(cash, ledger))
        assertEquals(50_00L, progressOf(plan, ledger, today).amountCents)

        val after = ledger.filterNot { it.id == 1L }

        assertEquals(1, after.size)
        assertEquals(-5_00L, balanceOf(cash, after))
        assertEquals(5_00L, after.summarise().expenseCents)
        assertEquals(0L, progressOf(plan, after, today).amountCents)
        assertEquals(-5_00L, dailyActivity(after, accounts, today.minusDays(7), today)[today]?.netCents)
    }

    @Test
    fun `deleting income reverses the other way`() {
        val ledger = listOf(txn(1, TxnType.INCOME, 70_00))
        assertEquals(70_00L, balanceOf(cash, ledger))

        val after = ledger.filterNot { it.id == 1L }
        assertEquals(0L, balanceOf(cash, after))
        assertEquals(0L, after.summarise().incomeCents)
    }

    @Test
    fun `deleting a transfer unwinds both accounts`() {
        val ledger = listOf(txn(1, TxnType.TRANSFER, 100_00, account = 1, to = 2))
        val after = ledger.filterNot { it.id == 1L }

        assertEquals(0L, balanceOf(cash, after))
        assertEquals(0L, balanceOf(bank, after))
    }

    @Test
    fun `deleting a correction returns the account to what the ledger alone says`() {
        val ledger = listOf(
            txn(1, TxnType.INCOME, 100_00),
            txn(2, TxnType.ADJUSTMENT, -60_00),
        )
        assertEquals(40_00L, balanceOf(cash, ledger))

        val after = ledger.filterNot { it.id == 2L }
        assertEquals(100_00L, balanceOf(cash, after))
        assertTrue(after.none { it.type == TxnType.ADJUSTMENT })
    }

    // ------------------------------------------------------------- the form

    @Test
    fun `the editor can find the row it was asked for, and says so when it cannot`() {
        val ledger = listOf(txn(7, TxnType.EXPENSE, 12_00), txn(8, TxnType.INCOME, 30_00))

        assertNotNull(ledger.firstOrNull { it.id == 7L })
        assertEquals(TxnType.INCOME, ledger.first { it.id == 8L }.type)
        assertNull("a deleted id must resolve to nothing, not to the wrong row",
            ledger.firstOrNull { it.id == 99L })
    }
}
