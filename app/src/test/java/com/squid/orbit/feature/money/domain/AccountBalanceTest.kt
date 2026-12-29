package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Budget
import com.squid.orbit.feature.money.data.BudgetType
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Editable account balance, and the balance correction behind it.
 *
 * The bug this suite exists for: editing an account's balance appeared to do
 * nothing, because the field wrote the *opening* balance while the account's
 * headline was opening + ledger. Two meanings of "balance", no agreement.
 *
 * The fix is that "Current balance" asks one question on both screens, and the
 * difference between the answer and the ledger is written as one signed
 * `ADJUSTMENT` row — never by rewriting history.
 */
class AccountBalanceTest {

    private val today: LocalDate = LocalDate.of(2026, 9, 24)

    private fun account(
        id: Long = 1,
        name: String = "Maybank",
        opening: Long = 0,
        currency: String = "MYR",
    ) = Account(
        id = id,
        name = name,
        colorArgb = OrbitHues.Jade,
        openingBalanceCents = opening,
        createdAt = today.minusDays(90).atTime(9, 0).toEpochMillis(),
        updatedAt = today.minusDays(90).atTime(9, 0).toEpochMillis(),
        currencyCode = currency,
        decimalPrecision = 2,
    )

    private fun txn(
        id: Long,
        type: TxnType,
        amount: Long,
        from: Long = 1,
        to: Long? = null,
        category: Long? = 1L,
        daysAgo: Long = 0,
    ) = Txn(
        id = id,
        type = type,
        amountCents = amount,
        accountId = from,
        toAccountId = to,
        categoryId = if (type == TxnType.TRANSFER || type == TxnType.ADJUSTMENT) null else category,
        timestamp = today.minusDays(daysAgo).atTime(12, 0).toEpochMillis(),
    )

    /**
     * A balance correction dated against this test's own `today`.
     *
     * The production default is `System.currentTimeMillis()`, which is right for
     * the app and wrong for a test: a row stamped with the real clock falls
     * outside a window ending on a fixed date, so the assertions here would start
     * failing the day after they were written. Every correction in this file is
     * dated explicitly for that reason.
     */
    private fun correction(accountId: Long, deltaCents: Long, daysAgo: Long = 0) =
        balanceCorrection(
            accountId = accountId,
            deltaCents = deltaCents,
            timestamp = today.minusDays(daysAgo).atTime(12, 0).toEpochMillis(),
        )

    /** The bug report's account: opening RM50, real activity, headline ~RM2,243. */
    private val reported = account(opening = 50_00)
    private val reportedLedger = listOf(
        txn(1, TxnType.INCOME, 3_000_00, daysAgo = 40),
        txn(2, TxnType.EXPENSE, 507_00, daysAgo = 30),
        txn(3, TxnType.EXPENSE, 300_00, daysAgo = 12),
    )

    // ------------------------------------------------------------ new account

    @Test
    fun `a new account reads its current balance immediately`() {
        // "Current balance RM500" on the new-account screen becomes the opening
        // balance, so the wallet reads RM500 with no transaction at all.
        val fresh = account(opening = 500_00)
        assertEquals(500_00L, balanceOf(fresh, emptyList()))
    }

    @Test
    fun `a new account's current balance is not income and not expense`() {
        val fresh = account(opening = 1_000_00)
        val summary = emptyList<Txn>().summarise()
        assertEquals(0L, summary.incomeCents)
        assertEquals(0L, summary.expenseCents)

        val stats = accountStats(fresh, emptyList(), today.minusYears(1), today)
        assertEquals(0L, stats.incomeCents)
        assertEquals(0L, stats.expenseCents)
        assertEquals(0L, stats.adjustmentCents)
        assertEquals(1_000_00L, balanceOf(fresh, emptyList()))
    }

    // ------------------------------------------------------- the reported bug

    @Test
    fun `editing current balance down to RM50 actually produces RM50`() {
        val before = balanceOf(reported, reportedLedger)
        assertEquals(2_243_00L, before)

        val delta = balanceAdjustmentFor(reported, reportedLedger, desiredBalanceCents = 50_00)
        assertEquals(-2_193_00L, delta)

        val after = reportedLedger + correction(reported.id, delta)
        assertEquals(50_00L, balanceOf(reported, after))
    }

    @Test
    fun `the correction leaves the opening balance and every historical row alone`() {
        val delta = balanceAdjustmentFor(reported, reportedLedger, 50_00)
        val after = reportedLedger + correction(reported.id, delta)

        // The opening balance is a property of the account and is never rewritten.
        assertEquals(50_00L, reported.openingBalanceCents)
        // Every original row survives byte-for-byte; only one row was added.
        assertEquals(reportedLedger, after.filter { it.type != TxnType.ADJUSTMENT })
        assertEquals(reportedLedger.size + 1, after.size)
    }

    @Test
    fun `the correction does not touch income or expense totals`() {
        val beforeSummary = reportedLedger.summarise()
        val delta = balanceAdjustmentFor(reported, reportedLedger, 50_00)
        val after = reportedLedger + correction(reported.id, delta)

        assertEquals(beforeSummary.incomeCents, after.summarise().incomeCents)
        assertEquals(beforeSummary.expenseCents, after.summarise().expenseCents)
        assertEquals(3_000_00L, after.summarise().incomeCents)
        assertEquals(807_00L, after.summarise().expenseCents)
    }

    // -------------------------------------------------------------- direction

    @Test
    fun `editing an existing balance upward records a positive correction`() {
        val wallet = account(opening = 0)
        val ledger = listOf(txn(1, TxnType.INCOME, 500_00))
        assertEquals(500_00L, balanceOf(wallet, ledger))

        val delta = balanceAdjustmentFor(wallet, ledger, 600_00)
        assertEquals(100_00L, delta)
        assertEquals(600_00L, balanceOf(wallet, ledger + correction(wallet.id, delta)))
    }

    @Test
    fun `editing an existing balance downward records a negative correction`() {
        val wallet = account(opening = 0)
        val ledger = listOf(txn(1, TxnType.INCOME, 500_00))

        val delta = balanceAdjustmentFor(wallet, ledger, 350_00)
        assertEquals(-150_00L, delta)
        assertEquals(350_00L, balanceOf(wallet, ledger + correction(wallet.id, delta)))
    }

    @Test
    fun `entering the balance it already has corrects nothing`() {
        val wallet = account(opening = 0)
        val ledger = listOf(txn(1, TxnType.INCOME, 500_00))

        // Zero-value correction records are never written — the repository only
        // inserts when the delta is non-zero, and this is the figure it checks.
        assertEquals(0L, balanceAdjustmentFor(wallet, ledger, 500_00))
    }

    @Test
    fun `a negative balance is preserved rather than clamped to zero`() {
        val wallet = account(opening = 0)
        val ledger = listOf(txn(1, TxnType.EXPENSE, 120_00))

        val delta = balanceAdjustmentFor(wallet, ledger, -40_00)
        assertEquals(80_00L, delta)
        assertEquals(-40_00L, balanceOf(wallet, ledger + correction(wallet.id, delta)))
    }

    // ------------------------------------------------------------- analytics

    @Test
    fun `a positive correction is never counted as income`() {
        val wallet = account(opening = 0)
        val ledger = listOf(correction(wallet.id, 500_00))

        assertEquals(0L, ledger.summarise().incomeCents)
        val stats = accountStats(wallet, ledger, today.minusDays(30), today)
        assertEquals(0L, stats.incomeCents)
        assertEquals(0, stats.incomeCount)
        assertEquals(500_00L, stats.adjustmentCents)
        assertEquals(1, stats.adjustmentCount)
        assertEquals(500_00L, balanceOf(wallet, ledger))
    }

    @Test
    fun `a negative correction is never counted as expense`() {
        val wallet = account(opening = 200_00)
        val ledger = listOf(correction(wallet.id, -100_00))

        assertEquals(0L, ledger.summarise().expenseCents)
        val stats = accountStats(wallet, ledger, today.minusDays(30), today)
        assertEquals(0L, stats.expenseCents)
        assertEquals(0, stats.expenseCount)
        assertEquals(-100_00L, stats.adjustmentCents)
        assertEquals(100_00L, balanceOf(wallet, ledger))
    }

    @Test
    fun `a correction never appears in a category breakdown`() {
        val wallet = account()
        val ledger = listOf(
            txn(1, TxnType.EXPENSE, 60_00, category = 7),
            correction(wallet.id, -500_00),
        )
        val slices = categoryBreakdown(wallet.id, ledger, today.minusDays(30), today, income = false)

        assertEquals(1, slices.size)
        assertEquals(60_00L, slices.first().amountCents)
    }

    @Test
    fun `a correction never feeds a budget`() {
        val budget = Budget(
            id = 1,
            name = "Groceries",
            limitCents = 500_00,
            startEpochDay = today.minusDays(10).toEpochDay(),
            endEpochDay = today.plusDays(10).toEpochDay(),
            colorArgb = OrbitHues.Jade,
            type = BudgetType.EXPENSE,
            categoryIds = listOf(7),
        )
        val ledger = listOf(
            txn(1, TxnType.EXPENSE, 60_00, category = 7),
            // Explicitly tagged, which for any other type would count.
            correction(1, -500_00).copy(budgetId = 1),
        )
        // `today` passed explicitly, and it matters. `progressOf` defaults it to
        // `LocalDate.now()`, so without it this test asked the real clock which
        // period was active while every date in the fixture was pinned to
        // 2026-09-24. It passed for as long as the machine's date still fell
        // inside this budget's window and then began failing on its own, with
        // nothing in the project having changed — which is the sort of failure
        // that gets blamed on whatever was edited that morning.
        assertEquals(60_00L, progressOf(budget, ledger, today).amountCents)
        assertEquals(1, progressOf(budget, ledger, today).contributionCount)
    }

    @Test
    fun `a correction is not offered a budget in the entry form`() {
        val budgets = listOf(
            Budget(
                id = 1,
                name = "Food",
                limitCents = 100_00,
                startEpochDay = today.toEpochDay(),
                endEpochDay = today.plusDays(30).toEpochDay(),
                colorArgb = OrbitHues.Jade,
            ),
        )
        assertEquals(emptyList<Budget>(), budgets.assignableFor(TxnType.ADJUSTMENT))
    }

    // -------------------------------------------------------------- transfers

    @Test
    fun `transfers still net to zero and are untouched by corrections`() {
        val a = account(id = 1, opening = 1_000_00)
        val b = account(id = 2, name = "Cash", opening = 0)
        val ledger = listOf(
            txn(1, TxnType.TRANSFER, 300_00, from = 1, to = 2),
            correction(1, -200_00),
        )

        assertEquals(500_00L, balanceOf(a, ledger))
        assertEquals(300_00L, balanceOf(b, ledger))
        // The correction moves net worth; the transfer does not.
        assertEquals(-200_00L, ledger.sumOf { it.balanceEffectCents() })
        assertEquals(0L, ledger.summarise().incomeCents)
        assertEquals(0L, ledger.summarise().expenseCents)
    }

    // ------------------------------------------------------------ the history

    @Test
    fun `the balance line steps at the correction and not before it`() {
        val wallet = account(opening = 0)
        val ledger = listOf(
            txn(1, TxnType.INCOME, 1_000_00, daysAgo = 10),
            correction(wallet.id, -400_00, daysAgo = 4),
        )

        // Before the correction the line still says what it said at the time —
        // history is not rewritten backwards.
        assertEquals(1_000_00L, accountBalanceAt(wallet, ledger, today.minusDays(5)))
        assertEquals(600_00L, accountBalanceAt(wallet, ledger, today.minusDays(4)))
        assertEquals(600_00L, accountBalanceAt(wallet, ledger, today))

        val series = accountBalanceSeries(wallet, ledger, today.minusDays(11), today)
        assertEquals(600_00L, series.last().balanceCents)
        assertTrue(series.any { it.balanceCents == 1_000_00L })
    }

    // ---------------------------------------------------- one balance, shared

    @Test
    fun `every screen's balance comes from the same function`() {
        val wallet = account(opening = 50_00)
        val corrected = reportedLedger + correction(wallet.id, -2_193_00)
        val expected = 50_00L

        // Account Detail / Accounts Management / Account card / Edit preview.
        assertEquals(expected, balanceOf(wallet, corrected))
        // Money home's per-currency totals.
        assertEquals(expected, totalsByCurrency(listOf(wallet), corrected)["MYR"])
        // Any multi-account rollup.
        assertEquals(expected, balanceOfAccounts(listOf(wallet), corrected))
        assertEquals(expected, totalBalance(listOf(wallet), corrected))
        // And it is not the pre-correction figure by accident.
        assertNotEquals(2_243_00L, balanceOf(wallet, corrected))
    }

    @Test
    fun `the balance is a pure function of stored rows so it survives a restart`() {
        // Nothing is cached: re-deriving from the same persisted account and rows
        // — which is all a restart does — gives the same answer every time.
        val wallet = account(opening = 50_00)
        val corrected = reportedLedger + correction(wallet.id, -2_193_00)

        val firstLaunch = balanceOf(wallet, corrected)
        val secondLaunch = balanceOf(wallet.copy(), corrected.map { it.copy() }.shuffled())
        assertEquals(firstLaunch, secondLaunch)
        assertEquals(50_00L, secondLaunch)
    }
}
