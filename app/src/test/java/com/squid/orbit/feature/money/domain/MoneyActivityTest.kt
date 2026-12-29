package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * The money calendar's arithmetic.
 *
 * A day's square is a claim about that day, so the things worth pinning down are
 * the ones that would quietly lie: a transfer reading as spending, a balance
 * correction reading as a payday, two currencies added into one number, or a
 * late-night entry landing on yesterday.
 */
class MoneyActivityTest {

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
        at: LocalTime = LocalTime.of(12, 0),
        to: Long? = null,
    ) = Txn(
        id = id,
        type = type,
        amountCents = amount,
        accountId = account,
        toAccountId = if (type == TxnType.TRANSFER) (to ?: 2L) else null,
        categoryId = if (type == TxnType.TRANSFER || type == TxnType.ADJUSTMENT) null else 5L,
        timestamp = on.atTime(at).toEpochMillis(),
    )

    private fun dayOf(txns: List<Txn>, date: LocalDate = today): DailyMoneyActivity? =
        dailyActivity(txns, accounts, date.minusDays(30), date.plusDays(1))[date]

    // --------------------------------------------------------------- the net

    @Test
    fun `a day that earned more than it spent is positive`() {
        val day = dayOf(
            listOf(
                txn(1, TxnType.INCOME, 100_00, today),
                txn(2, TxnType.EXPENSE, 20_00, today),
            ),
        )!!
        assertEquals(80_00L, day.netCents)
        assertEquals(ActivityDirection.Positive, day.direction)
        assertEquals(2, day.transactionCount)
    }

    @Test
    fun `a day that spent more than it earned is negative`() {
        val day = dayOf(
            listOf(
                txn(1, TxnType.INCOME, 20_00, today),
                txn(2, TxnType.EXPENSE, 100_00, today),
            ),
        )!!
        assertEquals(-80_00L, day.netCents)
        assertEquals(ActivityDirection.Negative, day.direction)
    }

    @Test
    fun `a day with nothing on it is inactive`() {
        assertNull(dayOf(emptyList()))

        val calendar = activityCalendar(emptyList(), accounts, weeks = 4, today = today)
        val cell = calendar.cells.first { it.date == today }
        assertEquals(ActivityDirection.None, cell.direction)
        assertEquals(0, cell.level)
        assertTrue(!cell.hasActivity)
    }

    @Test
    fun `a day that nets to zero still counts as activity`() {
        val day = dayOf(
            listOf(
                txn(1, TxnType.INCOME, 100_00, today),
                txn(2, TxnType.EXPENSE, 100_00, today),
            ),
        )!!
        assertEquals(0L, day.netCents)
        assertTrue("it happened, even if it cancelled out", day.hasActivity)
        assertEquals(ActivityDirection.Neutral, day.direction)

        val calendar = activityCalendar(
            listOf(
                txn(1, TxnType.INCOME, 100_00, today),
                txn(2, TxnType.EXPENSE, 100_00, today),
            ),
            accounts,
            weeks = 4,
            today = today,
        )
        val cell = calendar.cells.first { it.date == today }
        assertNotEquals("a net-zero day must not look empty", 0, cell.level)
    }

    // ------------------------------------------------- what does not count

    @Test
    fun `a transfer is listed but never moves the day's net`() {
        val day = dayOf(
            listOf(
                txn(1, TxnType.EXPENSE, 40_00, today),
                txn(2, TxnType.TRANSFER, 100_00, today, account = 1, to = 2),
            ),
        )!!

        assertEquals(-40_00L, day.netCents)
        assertEquals(1, day.transferCount)
        assertEquals("the transfer is still shown", 2, day.transactionCount)
        assertEquals(0L, day.incomeByCurrency["MYR"] ?: 0L)
        assertEquals(40_00L, day.expenseByCurrency["MYR"])
    }

    @Test
    fun `a balance correction is listed but is neither income nor expense`() {
        val day = dayOf(
            listOf(
                txn(1, TxnType.INCOME, 26_30, today),
                txn(2, TxnType.ADJUSTMENT, -2_193_00, today),
            ),
        )!!

        assertEquals("the correction stays out of the net", 26_30L, day.netCents)
        assertEquals(ActivityDirection.Positive, day.direction)
        assertEquals(0L, day.expenseByCurrency["MYR"] ?: 0L)
        assertEquals(-2_193_00L, day.adjustmentByCurrency["MYR"])
        assertEquals(2, day.transactionCount)
    }

    @Test
    fun `a day of only transfers and corrections has activity but no direction`() {
        val day = dayOf(
            listOf(
                txn(1, TxnType.TRANSFER, 100_00, today),
                txn(2, TxnType.ADJUSTMENT, 500_00, today),
            ),
        )!!

        assertTrue(day.hasActivity)
        assertEquals(0L, day.netCents)
        assertEquals(ActivityDirection.Neutral, day.direction)
    }

    // ------------------------------------------------------------ grouping

    @Test
    fun `several transactions on one day aggregate into one result`() {
        // The figures from the reference screenshot.
        val day = dayOf(
            listOf(
                txn(1, TxnType.INCOME, 26_30, today),
                txn(2, TxnType.EXPENSE, 42_50, today),
                txn(3, TxnType.EXPENSE, 35_00, today),
                txn(4, TxnType.EXPENSE, 106_04, today),
            ),
        )!!

        assertEquals(26_30L, day.incomeByCurrency["MYR"])
        assertEquals(183_54L, day.expenseByCurrency["MYR"])
        assertEquals(-157_24L, day.netCents)
        assertEquals(4, day.transactionCount)
    }

    @Test
    fun `transactions on different days do not bleed into each other`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 50_00, today),
            txn(2, TxnType.INCOME, 80_00, today.minusDays(1)),
        )
        val days = dailyActivity(txns, accounts, today.minusDays(7), today)

        assertEquals(2, days.size)
        assertEquals(-50_00L, days[today]?.netCents)
        assertEquals(80_00L, days[today.minusDays(1)]?.netCents)
    }

    @Test
    fun `a transaction just after midnight belongs to that morning`() {
        // Recorded at 00:10 and at 23:50 on the same local date — both must land
        // on that date, which is what `toLocalDate()` guarantees by converting
        // through the device's own zone rather than UTC.
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 10_00, today, at = LocalTime.of(0, 10)),
            txn(2, TxnType.EXPENSE, 20_00, today, at = LocalTime.of(23, 50)),
        )
        val days = dailyActivity(txns, accounts, today.minusDays(2), today.plusDays(1))

        assertEquals(1, days.size)
        assertEquals(today, days.keys.first())
        assertEquals(-30_00L, days[today]?.netCents)
        assertEquals(today, txns[0].timestamp.toLocalDate())
        assertEquals(today, txns[1].timestamp.toLocalDate())
    }

    @Test
    fun `transactions outside the window are not grouped`() {
        val txns = listOf(txn(1, TxnType.EXPENSE, 10_00, today.minusDays(40)))
        assertTrue(dailyActivity(txns, accounts, today.minusDays(7), today).isEmpty())
    }

    // ---------------------------------------------------------- currencies

    @Test
    fun `two currencies on one day are never added together`() {
        val day = dayOf(
            listOf(
                txn(1, TxnType.EXPENSE, 50_00, today, account = 1),
                txn(2, TxnType.INCOME, 20_00, today, account = 2),
            ),
        )!!

        assertTrue(day.isMixedCurrency)
        assertNull("there is no single honest number", day.netCents)
        assertEquals(ActivityDirection.Mixed, day.direction)
        assertEquals(-50_00L, day.netByCurrency["MYR"])
        assertEquals(20_00L, day.netByCurrency["USD"])
        // The classic wrong answer: -50 + 20 = -30 in one bucket.
        assertEquals(2, day.netByCurrency.size)
    }

    @Test
    fun `a mixed day still reads as activity on the grid`() {
        val calendar = activityCalendar(
            listOf(
                txn(1, TxnType.EXPENSE, 50_00, today, account = 1),
                txn(2, TxnType.INCOME, 20_00, today, account = 2),
            ),
            accounts,
            weeks = 4,
            today = today,
        )
        val cell = calendar.cells.first { it.date == today }
        assertEquals(ActivityDirection.Mixed, cell.direction)
        assertTrue(cell.hasActivity)
        assertTrue(cell.level > 0)
    }

    @Test
    fun `a correction in another currency does not make a day mixed`() {
        val day = dayOf(
            listOf(
                txn(1, TxnType.EXPENSE, 50_00, today, account = 1),
                txn(2, TxnType.ADJUSTMENT, 900_00, today, account = 2),
            ),
        )!!
        assertTrue("only earning and spending decide the net", !day.isMixedCurrency)
        assertEquals(-50_00L, day.netCents)
    }

    // ----------------------------------------------------------- intensity

    @Test
    fun `intensity ranks days against each other rather than against an amount`() {
        val magnitudes = listOf(10_00L, 20_00L, 30_00L, 40_00L, 5_000_00L).sorted()

        assertEquals(1, activityLevel(10_00L, magnitudes))
        assertEquals(4, activityLevel(5_000_00L, magnitudes))
        assertTrue(activityLevel(20_00L, magnitudes) >= activityLevel(10_00L, magnitudes))
        assertTrue(activityLevel(40_00L, magnitudes) >= activityLevel(30_00L, magnitudes))
    }

    @Test
    fun `one huge day does not flatten every other day to invisible`() {
        val days = (1..8).map { i ->
            txn(i.toLong(), TxnType.EXPENSE, i * 10_00L, today.minusDays(i.toLong()))
        } + txn(99, TxnType.EXPENSE, 9_999_00L, today)

        val calendar = activityCalendar(days, accounts, weeks = 4, today = today)
        val small = calendar.cells.first { it.date == today.minusDays(1) }
        val huge = calendar.cells.first { it.date == today }

        assertTrue("the quiet day is still visible", small.level >= 1)
        assertEquals("the big day is the strongest", 4, huge.level)
    }

    @Test
    fun `intensity is deterministic`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 42_50, today),
            txn(2, TxnType.INCOME, 358_00, today.minusDays(3)),
        )
        val a = activityCalendar(txns, accounts, weeks = 8, today = today)
        val b = activityCalendar(txns, accounts, weeks = 8, today = today)
        assertEquals(a.cells.map { it.level }, b.cells.map { it.level })
    }

    // ------------------------------------------------------- the grid shape

    @Test
    fun `the grid is whole weeks ending on the week that contains today`() {
        val calendar = activityCalendar(emptyList(), accounts, weeks = 16, today = today)

        assertEquals(16 * 7, calendar.cells.size)
        assertEquals("columns start on Monday", java.time.DayOfWeek.MONDAY, calendar.start.dayOfWeek)
        assertTrue("today is in the last column", calendar.cells.takeLast(7).any { it.isToday })
        assertEquals(1, calendar.cells.count { it.isToday })
    }

    @Test
    fun `days after today are marked as future rather than empty`() {
        val calendar = activityCalendar(emptyList(), accounts, weeks = 4, today = today)
        val future = calendar.cells.filter { it.isFuture }

        // 24 Sep 2026 is a Thursday, so Friday to Sunday remain in the last week.
        assertEquals(3, future.size)
        assertTrue(future.all { it.date.isAfter(today) })
        assertTrue(calendar.cells.none { it.isFuture && it.hasActivity })
    }

    @Test
    fun `week starts advance one week per column`() {
        val calendar = activityCalendar(emptyList(), accounts, weeks = 16, today = today)
        assertEquals(calendar.start, calendar.weekStart(0))
        assertEquals(calendar.start.plusWeeks(4), calendar.weekStart(4))
        assertEquals(calendar.start.plusWeeks(15), calendar.weekStart(15))
    }

    @Test
    fun `the calendar is derived so the same ledger always gives the same grid`() {
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 42_50, today),
            txn(2, TxnType.INCOME, 26_30, today.minusDays(9)),
            txn(3, TxnType.TRANSFER, 100_00, today.minusDays(2)),
        )
        val first = activityCalendar(txns, accounts, weeks = 16, today = today)
        val reopened = activityCalendar(txns.reversed().map { it.copy() }, accounts, weeks = 16, today = today)

        assertEquals(
            first.cells.map { it.date to it.direction },
            reopened.cells.map { it.date to it.direction },
        )
    }
}
