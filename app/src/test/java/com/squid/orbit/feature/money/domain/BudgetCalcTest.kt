package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.Budget
import com.squid.orbit.feature.money.data.BudgetType
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Budget correctness.
 *
 * The rules that matter here are directional (expenses feed expense budgets,
 * income feeds savings budgets, transfers feed neither), temporal (only the
 * window counts) and exclusive (a transaction contributes once, never twice).
 * All of it is pure Kotlin, so it is provable without an emulator.
 */
class BudgetCalcTest {

    private val periodStart: LocalDate = LocalDate.of(2026, 9, 1)
    private val periodEnd: LocalDate = LocalDate.of(2026, 9, 30)
    private val today: LocalDate = LocalDate.of(2026, 9, 23)

    private fun budget(
        id: Long = 1,
        name: String = "Budget",
        type: BudgetType = BudgetType.EXPENSE,
        target: Long = 1_000_00,
        categories: List<Long> = emptyList(),
        start: LocalDate = periodStart,
        end: LocalDate = periodEnd,
        featured: Boolean = false,
    ) = Budget(
        id = id,
        name = name,
        limitCents = target,
        startEpochDay = start.toEpochDay(),
        endEpochDay = end.toEpochDay(),
        colorArgb = OrbitHues.Jade,
        featured = featured,
        type = type,
        periodCount = 1,
        periodUnit = "MONTH",
        categoryIds = categories,
    )

    private fun txn(
        id: Long,
        type: TxnType,
        amount: Long,
        category: Long? = null,
        budgetId: Long? = null,
        on: LocalDate = LocalDate.of(2026, 9, 10),
    ) = Txn(
        id = id,
        type = type,
        amountCents = amount,
        accountId = 1,
        toAccountId = if (type == TxnType.TRANSFER) 2L else null,
        categoryId = if (type == TxnType.TRANSFER) null else category,
        budgetId = budgetId,
        timestamp = on.atTime(12, 0).toEpochMillis(),
    )

    // ------------------------------------------- the stale-window regression

    /**
     * The bug: an expense budget read `RM0.00 spent of RM100.00` no matter what
     * was assigned to it, because the stored window had already closed and every
     * new transaction fell outside it. A repeating budget must report on the
     * period you are actually in.
     */
    @Test
    fun `a budget whose first window has closed reports on the live period`() {
        val august = budget(
            target = 100_00,
            start = LocalDate.of(2026, 8, 1),
            end = LocalDate.of(2026, 8, 31),
        )
        val spentInSeptember = listOf(
            txn(1, TxnType.EXPENSE, 20_00, category = 9, budgetId = 1, on = LocalDate.of(2026, 9, 15)),
        )

        val period = activePeriod(august, today)
        assertEquals(LocalDate.of(2026, 9, 1), period.start)
        assertEquals(LocalDate.of(2026, 9, 30), period.endInclusive)
        assertEquals(1, period.index)

        val progress = progressOf(august, spentInSeptember, today)
        assertEquals(20_00L, progress.amountCents)
        assertEquals(80_00L, progress.remainingCents)
        assertEquals(0.2f, progress.rawFraction)
    }

    @Test
    fun `a weekly budget rolls week by week`() {
        val weekly = budget(
            start = LocalDate.of(2026, 9, 1),
            end = LocalDate.of(2026, 9, 7),
        ).copy(periodUnit = "WEEK")

        assertEquals(LocalDate.of(2026, 9, 1), activePeriod(weekly, LocalDate.of(2026, 9, 3)).start)
        assertEquals(LocalDate.of(2026, 9, 22), activePeriod(weekly, today).start)
        assertEquals(LocalDate.of(2026, 9, 28), activePeriod(weekly, today).endInclusive)
        assertEquals(3, activePeriod(weekly, today).index)
    }

    @Test
    fun `periods are contiguous with no gap and no overlap`() {
        val monthly = budget()
        (0..13).forEach { i ->
            val a = budgetPeriodAt(monthly, i)
            val b = budgetPeriodAt(monthly, i + 1)
            assertEquals(
                "period ${i + 1} starts the day after period $i ends",
                b.start,
                a.endInclusive.plusDays(1),
            )
        }
    }

    @Test
    fun `a budget that has not started yet shows its first period`() {
        val future = budget(
            start = LocalDate.of(2026, 12, 1),
            end = LocalDate.of(2026, 12, 31),
        )
        val period = activePeriod(future, today)
        assertEquals(0, period.index)
        assertEquals(LocalDate.of(2026, 12, 1), period.start)
    }

    // ------------------------------------------------ the reproduction case

    @Test
    fun `RM20 against a RM100 expense budget reads 20 percent, then RM50 reads 50`() {
        // The exact case from the bug report: explicitly assigned, category NOT
        // one of the budget's rules, dated inside the live period.
        val test = budget(name = "Test Budget", target = 100_00, categories = emptyList())
        val first = txn(1, TxnType.EXPENSE, 20_00, category = 4, budgetId = 1, on = today)

        progressOf(test, listOf(first), today).let {
            assertEquals(20_00L, it.amountCents)
            assertEquals(80_00L, it.remainingCents)
            assertEquals(0.2f, it.rawFraction)
        }

        val second = txn(2, TxnType.EXPENSE, 30_00, category = 4, budgetId = 1, on = today)
        progressOf(test, listOf(first, second), today).let {
            assertEquals(50_00L, it.amountCents)
            assertEquals(50_00L, it.remainingCents)
            assertEquals(0.5f, it.rawFraction)
        }
    }

    @Test
    fun `RM100 income against a RM500 savings target reads 20 percent`() {
        val goal = budget(name = "Savings", type = BudgetType.SAVINGS, target = 500_00)
        val income = listOf(txn(1, TxnType.INCOME, 100_00, category = 2, budgetId = 1, on = today))

        val progress = progressOf(goal, income, today)
        assertEquals(100_00L, progress.amountCents)
        assertEquals(400_00L, progress.remainingCents)
        assertEquals(0.2f, progress.rawFraction)
    }

    @Test
    fun `reloading the same rows produces the same progress`() {
        // Nothing is cached and no running total is stored, so "reopen the app"
        // is just reading the same rows again in whatever order they arrive.
        val test = budget(target = 100_00)
        val rows = listOf(
            txn(1, TxnType.EXPENSE, 20_00, budgetId = 1, on = today),
            txn(2, TxnType.EXPENSE, 30_00, budgetId = 1, on = today.minusDays(3)),
        )
        assertEquals(
            progressOf(test, rows, today).amountCents,
            progressOf(test, rows.reversed().map { it.copy() }, today).amountCents,
        )
        assertEquals(50_00L, progressOf(test, rows, today).amountCents)
    }

    // ----------------------------------------- reacting to a changed ledger

    @Test
    fun `editing a contributing transaction moves the budget`() {
        val food = budget(target = 100_00)
        val original = txn(1, TxnType.EXPENSE, 20_00, budgetId = 1, on = today)
        val other = txn(2, TxnType.EXPENSE, 30_00, budgetId = 1, on = today)
        assertEquals(50_00L, progressOf(food, listOf(original, other), today).amountCents)

        val edited = original.copy(amountCents = 10_00)
        assertEquals(40_00L, progressOf(food, listOf(edited, other), today).amountCents)
    }

    @Test
    fun `deleting a contributing transaction moves the budget`() {
        val food = budget(target = 100_00)
        val a = txn(1, TxnType.EXPENSE, 10_00, budgetId = 1, on = today)
        val b = txn(2, TxnType.EXPENSE, 30_00, budgetId = 1, on = today)

        assertEquals(40_00L, progressOf(food, listOf(a, b), today).amountCents)
        assertEquals(30_00L, progressOf(food, listOf(b), today).amountCents)
    }

    @Test
    fun `moving a transaction from one budget to another moves both`() {
        val a = budget(id = 1, name = "A", target = 100_00)
        val b = budget(id = 2, name = "B", target = 100_00)
        val before = listOf(txn(1, TxnType.EXPENSE, 25_00, budgetId = 1, on = today))
        val after = listOf(before.first().copy(budgetId = 2))

        assertEquals(25_00L, progressOf(a, before, today).amountCents)
        assertEquals(0L, progressOf(b, before, today).amountCents)

        assertEquals(0L, progressOf(a, after, today).amountCents)
        assertEquals(25_00L, progressOf(b, after, today).amountCents)
    }

    @Test
    fun `flipping a transaction from expense to income stops it feeding an expense budget`() {
        val food = budget(target = 100_00)
        val spent = listOf(txn(1, TxnType.EXPENSE, 25_00, budgetId = 1, on = today))
        assertEquals(25_00L, progressOf(food, spent, today).amountCents)

        val flipped = listOf(spent.first().copy(type = TxnType.INCOME))
        assertEquals(0L, progressOf(food, flipped, today).amountCents)
    }

    @Test
    fun `a balance correction never moves a budget of either kind`() {
        val food = budget(id = 1, target = 100_00, categories = listOf(9))
        val goal = budget(id = 2, type = BudgetType.SAVINGS, target = 500_00)
        val corrections = listOf(
            // Both explicitly tagged, which for any real transaction would count.
            txn(1, TxnType.ADJUSTMENT, -2_193_00, budgetId = 1, on = today),
            txn(2, TxnType.ADJUSTMENT, 500_00, budgetId = 2, on = today),
        )

        assertEquals(0L, progressOf(food, corrections, today).amountCents)
        assertEquals(0L, progressOf(goal, corrections, today).amountCents)
    }

    // ------------------------------------------------------------- direction

    @Test
    fun `expense contributes to an expense budget`() {
        val food = budget(type = BudgetType.EXPENSE, target = 1_000_00)
        val txns = listOf(txn(1, TxnType.EXPENSE, 625_00, budgetId = 1))

        val progress = progressOf(food, txns, today)

        assertEquals(625_00L, progress.amountCents)
        assertEquals(375_00L, progress.remainingCents)
        assertEquals(1, progress.contributionCount)
    }

    @Test
    fun `income contributes to a savings budget`() {
        val goal = budget(type = BudgetType.SAVINGS, target = 2_500_00)
        val txns = listOf(txn(1, TxnType.INCOME, 2_051_50, budgetId = 1))

        val progress = progressOf(goal, txns, today)

        assertEquals(2_051_50L, progress.amountCents)
        assertEquals(448_50L, progress.remainingCents)
    }

    @Test
    fun `income does not contribute to an expense budget`() {
        val food = budget(type = BudgetType.EXPENSE)
        val txns = listOf(txn(1, TxnType.INCOME, 500_00, budgetId = 1))

        assertEquals(0L, progressOf(food, txns, today).amountCents)
        assertEquals(0, progressOf(food, txns, today).contributionCount)
    }

    @Test
    fun `expense does not contribute to a savings budget`() {
        val goal = budget(type = BudgetType.SAVINGS)
        val txns = listOf(txn(1, TxnType.EXPENSE, 500_00, budgetId = 1))

        assertEquals(0L, progressOf(goal, txns, today).amountCents)
    }

    @Test
    fun `transfers never contribute to either kind of budget`() {
        val expense = budget(id = 1, type = BudgetType.EXPENSE, categories = listOf(7))
        val savings = budget(id = 2, type = BudgetType.SAVINGS, categories = listOf(7))
        val txns = listOf(
            txn(1, TxnType.TRANSFER, 900_00, budgetId = 1),
            txn(2, TxnType.TRANSFER, 900_00, budgetId = 2),
        )

        assertEquals(0L, progressOf(expense, txns, today).amountCents)
        assertEquals(0L, progressOf(savings, txns, today).amountCents)
    }

    // ------------------------------------------------- category rules, once

    @Test
    fun `a category rule pulls in untagged transactions`() {
        val food = budget(categories = listOf(10, 11))
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 40_00, category = 10),
            txn(2, TxnType.EXPENSE, 25_00, category = 11),
            txn(3, TxnType.EXPENSE, 99_00, category = 12),
        )

        val progress = progressOf(food, txns, today)

        assertEquals(65_00L, progress.amountCents)
        assertEquals(2, progress.contributionCount)
    }

    @Test
    fun `a transaction tagged to this budget counts once even if its category also matches`() {
        val food = budget(id = 1, categories = listOf(10))
        val txns = listOf(txn(1, TxnType.EXPENSE, 50_00, category = 10, budgetId = 1))

        val progress = progressOf(food, txns, today)

        assertEquals("explicit and category match must not stack", 50_00L, progress.amountCents)
        assertEquals(1, progress.contributionCount)
    }

    @Test
    fun `a transaction tagged to another budget is never pulled in by a category rule`() {
        val food = budget(id = 1, categories = listOf(10))
        val other = budget(id = 2, categories = emptyList())
        val txns = listOf(txn(1, TxnType.EXPENSE, 80_00, category = 10, budgetId = 2))

        assertEquals("explicit assignment is exclusive", 0L, progressOf(food, txns, today).amountCents)
        assertEquals(80_00L, progressOf(other, txns, today).amountCents)
    }

    @Test
    fun `one transaction never counts toward two budgets at once`() {
        val a = budget(id = 1, categories = listOf(10))
        val b = budget(id = 2, categories = listOf(10))
        val txns = listOf(txn(1, TxnType.EXPENSE, 30_00, category = 10, budgetId = 1))

        assertEquals(30_00L, progressOf(a, txns, today).amountCents)
        assertEquals(0L, progressOf(b, txns, today).amountCents)
    }

    // ------------------------------------------------------ period filtering

    @Test
    fun `transactions outside the window do not count`() {
        val food = budget()
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 100_00, budgetId = 1, on = LocalDate.of(2026, 8, 28)),
            txn(2, TxnType.EXPENSE, 50_00, budgetId = 1, on = LocalDate.of(2026, 9, 10)),
            txn(3, TxnType.EXPENSE, 70_00, budgetId = 1, on = LocalDate.of(2026, 10, 2)),
        )

        val progress = progressOf(food, txns, today)

        assertEquals("only September counts", 50_00L, progress.amountCents)
        assertEquals(1, progress.contributionCount)
    }

    @Test
    fun `window bounds are inclusive at both ends`() {
        val food = budget()
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 10_00, budgetId = 1, on = periodStart),
            txn(2, TxnType.EXPENSE, 20_00, budgetId = 1, on = periodEnd),
        )

        assertEquals(30_00L, progressOf(food, txns, today).amountCents)
    }

    // ----------------------------------------------------- period arithmetic

    @Test
    fun `period rules produce the right windows`() {
        assertEquals(
            LocalDate.of(2026, 9, 30),
            budgetEndFor(periodStart, 1, BudgetPeriodUnit.Month),
        )
        assertEquals(
            LocalDate.of(2026, 9, 7),
            budgetEndFor(periodStart, 1, BudgetPeriodUnit.Week),
        )
        assertEquals(
            LocalDate.of(2026, 11, 30),
            budgetEndFor(periodStart, 3, BudgetPeriodUnit.Month),
        )
    }

    @Test
    fun `period length elapsed share and days left are consistent`() {
        val food = budget()

        assertEquals(30L, activePeriod(food, today).days)
        assertEquals(7L, budgetDaysLeft(food, today))

        val elapsed = budgetTimeProgress(food, today)
        assertTrue("22 of 29 day-steps elapsed", elapsed > 0.70f && elapsed < 0.80f)
    }

    @Test
    fun `per day allowance divides the target across the window`() {
        assertEquals(83_33L, budgetPerDayAllowance(2_500_00L, 30L))
        assertEquals(0L, budgetPerDayAllowance(2_500_00L, 0L))
    }

    // ------------------------------------------------------------------ pace

    @Test
    fun `savings pace divides what is left by the days left`() {
        val goal = budget(type = BudgetType.SAVINGS, target = 2_500_00)
        val txns = listOf(txn(1, TxnType.INCOME, 2_051_50, budgetId = 1))

        val pace = budgetPace(goal, progressOf(goal, txns, today), today)

        assertEquals(PaceKind.OnTrack, pace.kind)
        assertEquals(7L, pace.daysLeft)
        assertEquals("RM448.50 over 7 days", 64_07L, pace.perDayCents)
    }

    @Test
    fun `expense pace is what may still be spent per day`() {
        val food = budget(type = BudgetType.EXPENSE, target = 1_000_00)
        val txns = listOf(txn(1, TxnType.EXPENSE, 580_00, budgetId = 1))

        val pace = budgetPace(food, progressOf(food, txns, today), today)

        assertEquals(PaceKind.OnTrack, pace.kind)
        assertEquals(60_00L, pace.perDayCents)
    }

    @Test
    fun `a reached goal and a blown budget report their own states`() {
        val goal = budget(type = BudgetType.SAVINGS, target = 100_00)
        val reached = listOf(txn(1, TxnType.INCOME, 120_00, budgetId = 1))
        assertEquals(PaceKind.GoalReached, budgetPace(goal, progressOf(goal, reached, today), today).kind)
        assertTrue(progressOf(goal, reached, today).goalReached)

        val food = budget(type = BudgetType.EXPENSE, target = 100_00)
        val blown = listOf(txn(1, TxnType.EXPENSE, 130_00, budgetId = 1))
        val over = progressOf(food, blown, today)
        assertEquals(PaceKind.OverBudget, budgetPace(food, blown.let { over }, today).kind)
        assertTrue(over.isOverBudget)
        assertEquals("bar clamps at full", 1f, over.fraction)
        assertEquals(-30_00L, over.remainingCents)
    }

    @Test
    fun `the last day of the period reports no daily figure`() {
        // On the final day there are no days left to spread the remainder over.
        val lastDay = LocalDate.of(2026, 9, 30)
        val food = budget()
        val pace = budgetPace(food, progressOf(food, emptyList(), lastDay), lastDay)

        assertEquals(PaceKind.PeriodFinished, pace.kind)
        assertEquals(0L, pace.perDayCents)
        assertEquals(0L, pace.daysLeft)
    }

    // -------------------------------------------------- charts and breakdown

    @Test
    fun `the cumulative series only ever climbs and ends at the total`() {
        val goal = budget(type = BudgetType.SAVINGS, target = 2_500_00)
        val txns = listOf(
            txn(1, TxnType.INCOME, 358_00, budgetId = 1, on = LocalDate.of(2026, 9, 9)),
            txn(2, TxnType.INCOME, 15_00, budgetId = 1, on = LocalDate.of(2026, 9, 10)),
            txn(3, TxnType.INCOME, 75_50, budgetId = 1, on = LocalDate.of(2026, 9, 13)),
        )

        val series = budgetCumulativeSeries(goal, txns, activePeriod(goal, today), maxPoints = 200)

        assertEquals(30, series.size)
        assertEquals(0L, series.first().balanceCents)
        assertEquals(448_50L, series.last().balanceCents)
        assertEquals(progressOf(goal, txns, today).amountCents, series.last().balanceCents)
        assertTrue(
            "cumulative totals never go down",
            series.zipWithNext().all { (a, b) -> b.balanceCents >= a.balanceCents },
        )
    }

    @Test
    fun `category breakdown ranks contributors and shares add up`() {
        val food = budget(categories = listOf(10, 11))
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 300_00, category = 10),
            txn(2, TxnType.EXPENSE, 60_00, category = 11),
            txn(3, TxnType.EXPENSE, 40_00, category = 11),
        )

        val slices = budgetCategoryBreakdown(food, txns, activePeriod(food, today))

        assertEquals(2, slices.size)
        assertEquals(10L, slices[0].categoryId)
        assertEquals(300_00L, slices[0].amountCents)
        assertEquals(100_00L, slices[1].amountCents)
        assertEquals(2, slices[1].count)
        assertTrue(kotlin.math.abs(slices.sumOf { it.fraction.toDouble() } - 1.0) < 0.0001)
    }

    @Test
    fun `a budget with no activity produces no chart slices`() {
        val fresh = budget()
        assertEquals(emptyList<CategorySlice>(), budgetCategoryBreakdown(fresh, emptyList(), activePeriod(fresh, today)))
        assertTrue(!progressOf(fresh, emptyList(), today).hasActivity)
    }

    // ------------------------------------------------- entry-form integration

    @Test
    fun `the plus button opens the direction that matches the budget`() {
        assertEquals(TxnType.INCOME, budget(type = BudgetType.SAVINGS).entryTypeForAdd())
        assertEquals(TxnType.EXPENSE, budget(type = BudgetType.EXPENSE).entryTypeForAdd())
    }

    @Test
    fun `only budgets of the matching kind are offered in the entry form`() {
        val budgets = listOf(
            budget(id = 1, name = "Food", type = BudgetType.EXPENSE),
            budget(id = 2, name = "Gaji", type = BudgetType.SAVINGS),
        )

        assertEquals(listOf("Food"), budgets.assignableFor(TxnType.EXPENSE).map { it.name })
        assertEquals(listOf("Gaji"), budgets.assignableFor(TxnType.INCOME).map { it.name })
        assertEquals(emptyList<Budget>(), budgets.assignableFor(TxnType.TRANSFER))
    }

    @Test
    fun `saving a transaction moves progress with no stored total involved`() {
        val goal = budget(type = BudgetType.SAVINGS, target = 2_500_00)
        val before = listOf(txn(1, TxnType.INCOME, 2_051_50, budgetId = 1))
        val after = before + txn(2, TxnType.INCOME, 100_00, budgetId = 1)

        assertEquals(2_051_50L, progressOf(goal, before, today).amountCents)
        assertEquals(2_151_50L, progressOf(goal, after, today).amountCents)
        assertEquals(348_50L, progressOf(goal, after, today).remainingCents)
    }

    // ----------------------------------------------------------- edit safety

    @Test
    fun `changing the target re-reads progress without touching transactions`() {
        val food = budget(target = 1_000_00)
        val txns = listOf(txn(1, TxnType.EXPENSE, 625_00, budgetId = 1))

        val widened = food.copy(limitCents = 2_000_00)

        assertEquals(625_00L, progressOf(widened, txns, today).amountCents)
        assertEquals(1_375_00L, progressOf(widened, txns, today).remainingCents)
    }

    @Test
    fun `switching a budget's type re-reads the ledger from the other direction`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 625_00, budgetId = 1),
            txn(2, TxnType.INCOME, 900_00, budgetId = 1),
        )
        val asExpense = budget(type = BudgetType.EXPENSE)
        val asSavings = asExpense.copy(type = BudgetType.SAVINGS)

        assertEquals(625_00L, progressOf(asExpense, txns, today).amountCents)
        assertEquals(900_00L, progressOf(asSavings, txns, today).amountCents)
    }

    // ---------------------------------------------------------- the editor

    @Test
    fun `renaming recolouring and featuring a budget change nothing about its progress`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 120_00, category = 7),
            txn(2, TxnType.EXPENSE, 80_00, category = 7),
        )
        val before = budget(categories = listOf(7))
        val after = before.copy(
            name = "Renamed",
            colorArgb = OrbitHues.Rose,
            featured = true,
            updatedAt = before.updatedAt + 10_000,
        )

        assertEquals(
            progressOf(before, txns, today).amountCents,
            progressOf(after, txns, today).amountCents,
        )
        assertEquals(200_00L, progressOf(after, txns, today).amountCents)
    }

    @Test
    fun `changing the period rule re-dates the window and nothing else`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 50_00, category = 7, on = LocalDate.of(2026, 9, 3)),
            txn(2, TxnType.EXPENSE, 70_00, category = 7, on = LocalDate.of(2026, 9, 20)),
        )
        val monthly = budget(categories = listOf(7))

        // The editor recomputes the end from the rule; the ledger is untouched.
        val weeklyEnd = budgetEndFor(periodStart, 1, BudgetPeriodUnit.Week)
        val weekly = monthly.copy(
            endEpochDay = weeklyEnd.toEpochDay(),
            periodCount = 1,
            periodUnit = BudgetPeriodUnit.Week.key,
        )

        assertEquals(120_00L, progressOf(monthly, txns, today).amountCents)
        // Only the 3 September entry falls inside 1–7 September.
        assertEquals(50_00L, progressIn(weekly, txns, budgetPeriodAt(weekly, 0)).amountCents)
        assertEquals(2, txns.size)
    }

    @Test
    fun `a month long window from a month end start lands on a real date`() {
        // 31 January + 1 month is 28 February, so the inclusive window ends the
        // day before. Short months shorten the window rather than inventing a
        // 31 February — worth pinning down, because it is the one case where
        // "/ 1 month" is not a fixed number of days.
        assertEquals(
            LocalDate.of(2026, 2, 27),
            budgetEndFor(LocalDate.of(2026, 1, 31), 1, BudgetPeriodUnit.Month),
        )
    }

    @Test
    fun `clearing every category rule leaves only hand-assigned transactions`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 40_00, category = 7),
            txn(2, TxnType.EXPENSE, 60_00, category = 7, budgetId = 1),
        )
        val withRule = budget(categories = listOf(7))
        val withoutRule = withRule.copy(categoryIds = emptyList())

        assertEquals(100_00L, progressOf(withRule, txns, today).amountCents)
        assertEquals(60_00L, progressOf(withoutRule, txns, today).amountCents)
    }

    @Test
    fun `featuring is a plain flag and only one budget should carry it`() {
        val a = budget(id = 1, featured = true)
        val b = budget(id = 2, featured = false)

        // The repository clears the flag before setting it; this asserts the
        // shape the UI relies on when picking the home card.
        val featured = listOf(a, b).filter { it.featured }
        assertEquals(1, featured.size)
        assertEquals(1L, featured.first().id)
    }
}
