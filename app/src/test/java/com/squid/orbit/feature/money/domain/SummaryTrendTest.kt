package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The Income vs. Expenses series.
 *
 * What is worth proving here is what a glance at the chart cannot tell you: that
 * a transfer never lifts either line, that a balance correction never lands on
 * one, that two currencies are never quietly added, and that each range produces
 * the columns its name promises.
 */
class SummaryTrendTest {

    private val today: LocalDate = LocalDate.of(2026, 9, 24)

    private val myr = Account(
        id = 1,
        name = "Bank",
        colorArgb = OrbitHues.Jade,
        currencyCode = "MYR",
        decimalPrecision = 2,
    )
    private val usd = Account(
        id = 2,
        name = "Wise",
        colorArgb = OrbitHues.Sky,
        currencyCode = "USD",
        decimalPrecision = 2,
    )
    private val accounts = listOf(myr, usd)

    private fun txn(
        id: Long,
        type: TxnType,
        amount: Long,
        on: LocalDate,
        account: Long = 1,
    ) = Txn(
        id = id,
        type = type,
        amountCents = amount,
        accountId = account,
        toAccountId = if (type == TxnType.TRANSFER) 2L else null,
        categoryId = if (type == TxnType.TRANSFER || type == TxnType.ADJUSTMENT) null else 5L,
        timestamp = on.atTime(12, 0).toEpochMillis(),
    )

    private fun series(
        txns: List<Txn>,
        range: SummaryRange,
        custom: SummaryWindow? = null,
        currency: String = "MYR",
    ): TrendSeries {
        val window = summaryWindow(range, today, custom)
        return trendSeries(
            transactions = txns,
            accounts = accounts,
            currencyCode = currency,
            start = window.start,
            endInclusive = window.endInclusive,
            bucket = range.chartBucket(window.start, window.endInclusive),
        )
    }

    // ------------------------------------------------------------- bucketing

    @Test
    fun `this month is bucketed by day`() {
        val s = series(listOf(txn(1, TxnType.EXPENSE, 20_00, today)), SummaryRange.ThisMonth)

        assertEquals(TrendBucket.Day, s.bucket)
        assertEquals(LocalDate.of(2026, 9, 1), s.start)
        // 1 to 24 September inclusive.
        assertEquals(24, s.points.size)
        assertEquals("24 Sep", s.points.last().label)
    }

    @Test
    fun `six months is six monthly columns`() {
        val s = series(emptyList(), SummaryRange.SixMonths)

        assertEquals(TrendBucket.Month, s.bucket)
        assertEquals(6, s.points.size)
        assertEquals(LocalDate.of(2026, 4, 1), s.points.first().start)
        assertEquals(LocalDate.of(2026, 9, 1), s.points.last().start)
        assertEquals("Sep 2026", s.points.last().label)
    }

    @Test
    fun `one year is twelve monthly columns`() {
        val s = series(emptyList(), SummaryRange.OneYear)

        assertEquals(TrendBucket.Month, s.bucket)
        assertEquals(12, s.points.size)
        assertEquals(LocalDate.of(2025, 10, 1), s.points.first().start)
        assertEquals("Oct 2025", s.points.first().label)
    }

    @Test
    fun `a custom range picks its bucket from its own length`() {
        assertEquals(
            TrendBucket.Day,
            bucketFor(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 14)),
        )
        assertEquals(
            TrendBucket.Week,
            bucketFor(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 9, 1)),
        )
        assertEquals(
            TrendBucket.Month,
            bucketFor(LocalDate.of(2024, 1, 1), LocalDate.of(2026, 9, 1)),
        )
    }

    @Test
    fun `empty buckets are kept so the time axis stays honest`() {
        // One transaction in one month must not collapse a year into one column.
        val s = series(
            listOf(txn(1, TxnType.INCOME, 8_48, LocalDate.of(2026, 8, 10))),
            SummaryRange.OneYear,
        )
        assertEquals(12, s.points.size)
        assertEquals(1, s.points.count { it.hasActivity })
        assertEquals(8_48L, s.points.first { it.label == "Aug 2026" }.incomeCents)
    }

    // ----------------------------------------------------------- the ranges

    @Test
    fun `a custom window filters to exactly the dates chosen`() {
        val custom = SummaryWindow(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31))
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 10_00, LocalDate.of(2026, 7, 31)),
            txn(2, TxnType.EXPENSE, 20_00, LocalDate.of(2026, 8, 1)),
            txn(3, TxnType.EXPENSE, 30_00, LocalDate.of(2026, 8, 31)),
            txn(4, TxnType.EXPENSE, 40_00, LocalDate.of(2026, 9, 1)),
        )
        val s = series(txns, SummaryRange.Custom, custom)

        assertEquals("both edges are inclusive", 50_00L, s.totalExpenseCents)
        assertEquals(LocalDate.of(2026, 8, 1), s.start)
        assertEquals(LocalDate.of(2026, 8, 31), s.endInclusive)
    }

    @Test
    fun `dates picked in the wrong order still describe the same window`() {
        val backwards = SummaryWindow(LocalDate.of(2026, 8, 31), LocalDate.of(2026, 8, 1))
        val window = summaryWindow(SummaryRange.Custom, today, backwards)

        assertEquals(LocalDate.of(2026, 8, 1), window.start)
        assertEquals(LocalDate.of(2026, 8, 31), window.endInclusive)
        assertEquals(31L, window.days)
    }

    // ------------------------------------------------------------ the lines

    @Test
    fun `income only plots income and expenses only plots expenses`() {
        val txns = listOf(
            txn(1, TxnType.INCOME, 8_48, LocalDate.of(2026, 8, 10)),
            txn(2, TxnType.EXPENSE, 2_00, LocalDate.of(2026, 8, 11)),
        )
        val s = series(txns, SummaryRange.OneYear)
        val august = s.points.first { it.label == "Aug 2026" }

        assertEquals(8_48L, august.incomeCents)
        assertEquals(2_00L, august.expenseCents)

        // The mode decides the scale, and therefore which line is on screen.
        assertEquals(8_48L, s.peakFor(TrendMode.Income))
        assertEquals(2_00L, s.peakFor(TrendMode.Expenses))
        assertEquals(8_48L, s.peakFor(TrendMode.Both))

        assertTrue(TrendMode.Income.showsIncome && !TrendMode.Income.showsExpenses)
        assertTrue(!TrendMode.Expenses.showsIncome && TrendMode.Expenses.showsExpenses)
        assertTrue(TrendMode.Both.showsIncome && TrendMode.Both.showsExpenses)
    }

    @Test
    fun `several transactions in one bucket add up`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 42_50, LocalDate.of(2026, 9, 8)),
            txn(2, TxnType.EXPENSE, 35_00, LocalDate.of(2026, 9, 8)),
            txn(3, TxnType.INCOME, 26_30, LocalDate.of(2026, 9, 8)),
        )
        val day = series(txns, SummaryRange.ThisMonth).points.first { it.label == "8 Sep" }

        assertEquals(77_50L, day.expenseCents)
        assertEquals(26_30L, day.incomeCents)
    }

    // ------------------------------------------------------ what never counts

    @Test
    fun `a transfer lifts neither line`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 20_00, today),
            txn(2, TxnType.TRANSFER, 100_00, today),
        )
        val s = series(txns, SummaryRange.ThisMonth)

        assertEquals(20_00L, s.totalExpenseCents)
        assertEquals(0L, s.totalIncomeCents)
    }

    @Test
    fun `a balance correction lands on neither line`() {
        val txns = listOf(
            txn(1, TxnType.INCOME, 26_30, today),
            txn(2, TxnType.ADJUSTMENT, -2_193_00, today),
            txn(3, TxnType.ADJUSTMENT, 500_00, today),
        )
        val s = series(txns, SummaryRange.ThisMonth)

        assertEquals(26_30L, s.totalIncomeCents)
        assertEquals("a correction is not spending", 0L, s.totalExpenseCents)
    }

    // ---------------------------------------------------------- currencies

    @Test
    fun `a series is built for one currency and ignores the rest`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 100_00, today, account = 1),
            txn(2, TxnType.EXPENSE, 100_00, today, account = 2),
        )

        val ringgit = series(txns, SummaryRange.ThisMonth, currency = "MYR")
        val dollars = series(txns, SummaryRange.ThisMonth, currency = "USD")

        assertEquals(100_00L, ringgit.totalExpenseCents)
        assertEquals(100_00L, dollars.totalExpenseCents)
        // The wrong answer would be 200_00 in either series.
        assertEquals("MYR", ringgit.currencyCode)
        assertEquals("USD", dollars.currencyCode)
    }

    @Test
    fun `the currencies actually used in a window are offered`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 10_00, today, account = 1),
            txn(2, TxnType.INCOME, 10_00, today, account = 2),
            // A transfer and a correction do not put a currency on the chart.
            txn(3, TxnType.TRANSFER, 10_00, today, account = 2),
        )
        assertEquals(
            listOf("MYR", "USD"),
            activeCurrencies(txns, accounts, today.minusDays(30), today),
        )

        val onlyRinggit = listOf(txn(1, TxnType.EXPENSE, 10_00, today, account = 1))
        assertEquals(
            listOf("MYR"),
            activeCurrencies(onlyRinggit, accounts, today.minusDays(30), today),
        )
    }

    // -------------------------------------------------- empty and selection

    @Test
    fun `a period with nothing in it reports no activity`() {
        val s = series(emptyList(), SummaryRange.SixMonths)

        assertTrue(!s.hasActivity)
        assertEquals(0L, s.totalIncomeCents)
        assertEquals(0L, s.totalExpenseCents)
        assertEquals(0L, s.peakFor(TrendMode.Both))
        assertEquals("the axis still exists", 6, s.points.size)
    }

    @Test
    fun `a period of only transfers reports no activity`() {
        val s = series(listOf(txn(1, TxnType.TRANSFER, 100_00, today)), SummaryRange.ThisMonth)
        assertTrue(!s.hasActivity)
    }

    @Test
    fun `the selected point carries the label and both figures the tooltip shows`() {
        // The reference case: August 2026, income RM8.48 and expenses RM2.00.
        val txns = listOf(
            txn(1, TxnType.INCOME, 8_48, LocalDate.of(2026, 8, 10)),
            txn(2, TxnType.EXPENSE, 2_00, LocalDate.of(2026, 8, 11)),
        )
        val s = series(txns, SummaryRange.OneYear)

        val index = nearestChartIndex(
            x = chartX(10, s.points.size, 300f),
            count = s.points.size,
            width = 300f,
        )
        val selected = s.points[index]

        assertEquals("Aug 2026", selected.label)
        assertEquals(8_48L, selected.incomeCents)
        assertEquals(2_00L, selected.expenseCents)
    }

    @Test
    fun `bucket starts snap to the day, the week's Monday, or the first of the month`() {
        val wednesday = LocalDate.of(2026, 9, 9)
        assertEquals(wednesday, bucketStartOf(wednesday, TrendBucket.Day))
        assertEquals(LocalDate.of(2026, 9, 7), bucketStartOf(wednesday, TrendBucket.Week))
        assertEquals(LocalDate.of(2026, 9, 1), bucketStartOf(wednesday, TrendBucket.Month))
    }

    @Test
    fun `the same ledger always produces the same series`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 42_50, LocalDate.of(2026, 9, 8)),
            txn(2, TxnType.INCOME, 26_30, LocalDate.of(2026, 9, 9)),
        )
        val a = series(txns, SummaryRange.ThisMonth)
        val b = series(txns.reversed().map { it.copy() }, SummaryRange.ThisMonth)

        assertEquals(
            a.points.map { it.label to (it.incomeCents to it.expenseCents) },
            b.points.map { it.label to (it.incomeCents to it.expenseCents) },
        )
    }
}
