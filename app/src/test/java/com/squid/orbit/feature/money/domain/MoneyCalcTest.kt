package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The financial correctness suite.
 *
 * Everything here is pure Kotlin — no Room, no Android, no Compose — because the
 * money math deliberately lives in `MoneyCalc.kt` where it can be tested without
 * an emulator. If a balance is ever wrong in the app, it should be wrong here
 * first.
 */
class MoneyCalcTest {

    private val today: LocalDate = LocalDate.of(2026, 9, 20)

    private fun account(
        id: Long,
        name: String = "Acct$id",
        opening: Long = 0,
        currency: String = "MYR",
        included: Boolean = true,
        primary: Boolean = false,
    ) = Account(
        id = id,
        name = name,
        colorArgb = OrbitHues.Jade,
        openingBalanceCents = opening,
        createdAt = today.minusDays(60).atTime(9, 0).toEpochMillis(),
        updatedAt = today.minusDays(60).atTime(9, 0).toEpochMillis(),
        currencyCode = currency,
        decimalPrecision = 2,
        isPrimary = primary,
        includeInOverview = included,
    )

    private fun txn(
        id: Long,
        type: TxnType,
        amount: Long,
        from: Long,
        to: Long? = null,
        category: Long? = 1L,
        daysAgo: Long = 0,
    ) = Txn(
        id = id,
        type = type,
        amountCents = amount,
        accountId = from,
        toAccountId = to,
        categoryId = if (type == TxnType.TRANSFER) null else category,
        timestamp = today.minusDays(daysAgo).atTime(12, 0).toEpochMillis(),
    )

    // -------------------------------------------------------- starting balance

    @Test
    fun `opening balance is the balance when there are no transactions`() {
        val cash = account(1, opening = 250_00)
        assertEquals(250_00L, balanceOf(cash, emptyList()))
    }

    @Test
    fun `opening balance is not counted as income`() {
        val cash = account(1, opening = 500_00)
        val txns = listOf(txn(1, TxnType.INCOME, 100_00, from = 1))

        val stats = accountStats(cash, txns, today.minusDays(30), today)

        assertEquals("opening must not inflate income", 100_00L, stats.incomeCents)
        assertEquals(600_00L, balanceOf(cash, txns))
    }

    // ------------------------------------------------------- income / expense

    @Test
    fun `income adds and expense subtracts`() {
        val cash = account(1, opening = 100_00)
        val txns = listOf(
            txn(1, TxnType.INCOME, 300_00, from = 1),
            txn(2, TxnType.EXPENSE, 120_50, from = 1),
        )
        assertEquals(279_50L, balanceOf(cash, txns))
    }

    @Test
    fun `an account is unaffected by another account's activity`() {
        val cash = account(1)
        val bank = account(2, opening = 1_000_00)
        val txns = listOf(txn(1, TxnType.EXPENSE, 50_00, from = 2))

        assertEquals(0L, balanceOf(cash, txns))
        assertEquals(950_00L, balanceOf(bank, txns))
    }

    // -------------------------------------------------------------- transfers

    @Test
    fun `transfer moves money between accounts and nets to zero overall`() {
        val cash = account(1, opening = 500_00)
        val bank = account(2, opening = 0)
        val txns = listOf(txn(1, TxnType.TRANSFER, 200_00, from = 1, to = 2))

        assertEquals(300_00L, balanceOf(cash, txns))
        assertEquals(200_00L, balanceOf(bank, txns))
        assertEquals(
            "a transfer must not change combined net worth",
            500_00L,
            balanceOfAccounts(listOf(cash, bank), txns),
        )
    }

    @Test
    fun `transfer is never counted as income or expense`() {
        val cash = account(1)
        val bank = account(2)
        val txns = listOf(txn(1, TxnType.TRANSFER, 200_00, from = 1, to = 2))

        val summary = txns.summarise()
        assertEquals(0L, summary.incomeCents)
        assertEquals(0L, summary.expenseCents)

        val out = accountStats(cash, txns, today.minusDays(30), today)
        val into = accountStats(bank, txns, today.minusDays(30), today)

        assertEquals(0L, out.incomeCents)
        assertEquals(0L, out.expenseCents)
        assertEquals(200_00L, out.transferOutCents)
        assertEquals(0L, into.incomeCents)
        assertEquals(200_00L, into.transferInCents)
        assertEquals("source sees money leave", -200_00L, out.netCents)
        assertEquals("destination sees money arrive", 200_00L, into.netCents)
    }

    @Test
    fun `transfer is not double counted in category breakdown`() {
        val txns = listOf(
            txn(1, TxnType.TRANSFER, 200_00, from = 1, to = 2),
            txn(2, TxnType.EXPENSE, 50_00, from = 1, category = 7),
        )
        val slices = categoryBreakdown(1, txns, today.minusDays(30), today, income = false)

        assertEquals(1, slices.size)
        assertEquals(50_00L, slices.first().amountCents)
    }

    // ------------------------------------------------------- multiple accounts

    @Test
    fun `balances are bucketed per currency and never added across them`() {
        val myr = account(1, opening = 100_00, currency = "MYR")
        val usd = account(2, opening = 100_00, currency = "USD")

        val totals = totalsByCurrency(listOf(myr, usd), emptyList())

        assertEquals(2, totals.size)
        assertEquals(100_00L, totals["MYR"])
        assertEquals(100_00L, totals["USD"])
        assertTrue("must not produce a single combined figure", totals["MYR"] != 200_00L)
    }

    @Test
    fun `accounts excluded from the overview do not count toward totals`() {
        val shown = account(1, opening = 100_00, included = true)
        val hidden = account(2, opening = 900_00, included = false)

        val totals = totalsByCurrency(listOf(shown, hidden), emptyList())

        assertEquals(1, totals.size)
        assertEquals(100_00L, totals["MYR"])
    }

    // ------------------------------------------------------ period filtering

    @Test
    fun `period filtering excludes activity outside the window`() {
        val cash = account(1)
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 10_00, from = 1, daysAgo = 2),
            txn(2, TxnType.EXPENSE, 99_00, from = 1, daysAgo = 200),
        )

        val recent = accountStats(cash, txns, today.minusDays(29), today)
        assertEquals(10_00L, recent.expenseCents)
        assertEquals(1, recent.expenseCount)

        val everything = accountStats(cash, txns, today.minusDays(365), today)
        assertEquals(109_00L, everything.expenseCents)
        assertEquals(2, everything.expenseCount)
    }

    @Test
    fun `all time period starts at the earliest transaction`() {
        val cash = account(1)
        val txns = listOf(txn(1, TxnType.EXPENSE, 10_00, from = 1, daysAgo = 10))

        val (start, end) = periodRange(AccountPeriod.AllTime, cash, txns, today)

        assertEquals(today.minusDays(10), start)
        assertEquals(today, end)
    }

    // ------------------------------------------------------- balance history

    @Test
    fun `balance series begins from the balance carried into the window`() {
        val cash = account(1, opening = 1_000_00)
        val txns = listOf(
            txn(1, TxnType.EXPENSE, 100_00, from = 1, daysAgo = 40),
            txn(2, TxnType.EXPENSE, 50_00, from = 1, daysAgo = 2),
        )

        val series = accountBalanceSeries(cash, txns, today.minusDays(6), today, maxPoints = 100)

        assertEquals(7, series.size)
        assertEquals("carried-in balance, older expense included", 900_00L, series.first().balanceCents)
        assertEquals("ends at the live balance", 850_00L, series.last().balanceCents)
        assertEquals(balanceOf(cash, txns), series.last().balanceCents)
    }

    @Test
    fun `downsampling keeps the first and last point`() {
        val cash = account(1)
        val series = accountBalanceSeries(cash, emptyList(), today.minusDays(365), today, maxPoints = 20)

        assertEquals(20, series.size)
        assertEquals(today.minusDays(365), series.first().date)
        assertEquals(today, series.last().date)
    }

    // ---------------------------------------------------- category aggregation

    @Test
    fun `category breakdown aggregates amounts counts and shares`() {
        val txns = listOf(
            txn(1, TxnType.INCOME, 3_000_00, from = 1, category = 10),
            txn(2, TxnType.INCOME, 500_00, from = 1, category = 11),
            txn(3, TxnType.INCOME, 200_00, from = 1, category = 11),
            txn(4, TxnType.EXPENSE, 999_00, from = 1, category = 12),
        )

        val slices = categoryBreakdown(1, txns, today.minusDays(30), today, income = true)

        assertEquals(2, slices.size)
        assertEquals(10L, slices[0].categoryId)
        assertEquals(3_000_00L, slices[0].amountCents)
        assertEquals(1, slices[0].count)
        assertEquals(11L, slices[1].categoryId)
        assertEquals(700_00L, slices[1].amountCents)
        assertEquals(2, slices[1].count)

        val shareTotal = slices.sumOf { it.fraction.toDouble() }
        assertTrue("shares must add to 1", kotlin.math.abs(shareTotal - 1.0) < 0.0001)
    }

    @Test
    fun `category breakdown of an empty side is empty rather than a zero chart`() {
        val txns = listOf(txn(1, TxnType.EXPENSE, 10_00, from = 1))
        assertEquals(emptyList<CategorySlice>(), categoryBreakdown(1, txns, today.minusDays(30), today, income = true))
    }

    // --------------------------------------------------------- money formatting

    @Test
    fun `precision is a display setting and does not change stored value`() {
        val yen = account(1, currency = "JPY").copy(decimalPrecision = 0)
        val ringgit = account(2, currency = "MYR")

        assertEquals("¥ 1,250", yen.format(125_000L))
        assertEquals("RM 1,250.00", ringgit.format(125_000L))
    }

    @Test
    fun `amount parsing always yields hundredths`() {
        assertEquals(1_250_00L, parseAmountToCents("1,250.00"))
        assertEquals(12_50L, parseAmountToCents("12.5"))
        assertEquals(1_200L, parseAmountToCents("RM 12"))
        assertEquals(null, parseAmountToCents(""))
        assertEquals(null, parseAmountToCents("abc"))
    }

    @Test
    fun `negative balances format with a real minus sign`() {
        val cash = account(1)
        assertEquals("RM 42.00", cash.format(-42_00L))
        assertEquals("−RM 42.00", cash.format(-42_00L, signed = true))
    }

    // -------------------------------------------------- accounts management

    @Test
    fun `display order follows sortOrder then creation order`() {
        val a = account(1, name = "Cash").copy(sortOrder = 2)
        val b = account(2, name = "Bank").copy(sortOrder = 0)
        val c = account(3, name = "Savings").copy(sortOrder = 1)

        val ordered = listOf(a, b, c).inDisplayOrder().map { it.name }

        assertEquals(listOf("Bank", "Savings", "Cash"), ordered)
    }

    @Test
    fun `accounts with equal sortOrder fall back to creation order`() {
        val older = account(1, name = "Older").copy(sortOrder = 0, createdAt = 1_000L)
        val newer = account(2, name = "Newer").copy(sortOrder = 0, createdAt = 2_000L)

        assertEquals(
            listOf("Older", "Newer"),
            listOf(newer, older).inDisplayOrder().map { it.name },
        )
    }

    @Test
    fun `moving an account reorders without losing anyone`() {
        val names = listOf("Cash", "Maybank", "Savings", "Wahed")

        assertEquals(listOf("Maybank", "Cash", "Savings", "Wahed"), names.moved(0, 1))
        assertEquals(listOf("Wahed", "Cash", "Maybank", "Savings"), names.moved(3, 0))
        assertEquals(4, names.moved(1, 2).size)
        assertEquals(names.toSet(), names.moved(2, 0).toSet())
    }

    @Test
    fun `a drag past either end leaves the order untouched`() {
        val names = listOf("Cash", "Maybank")
        assertEquals(names, names.moved(0, -1))
        assertEquals(names, names.moved(1, 2))
        assertEquals(names, names.moved(0, 0))
    }

    @Test
    fun `account search is case-insensitive and matches partials`() {
        val accounts = listOf(
            account(1, name = "Maybank"),
            account(2, name = "Cash"),
            account(3, name = "MAE by Maybank"),
        )

        assertEquals(2, accounts.matchingName("may").size)
        assertEquals(2, accounts.matchingName("MAY").size)
        assertEquals(listOf("Cash"), accounts.matchingName("cas").map { it.name })
        assertEquals(3, accounts.matchingName("").size)
        assertEquals(3, accounts.matchingName("   ").size)
        assertEquals(0, accounts.matchingName("zzz").size)
    }

    @Test
    fun `the primary account may not be hidden`() {
        assertTrue(account(1, primary = false).canBeHidden())
        assertTrue("primary must stay on Money home", !account(2, primary = true).canBeHidden())
    }

    @Test
    fun `hiding an account changes nothing about its balance or history`() {
        val visible = account(1, opening = 500_00, included = true)
        val txns = listOf(txn(1, TxnType.EXPENSE, 100_00, from = 1))

        val hidden = visible.copy(includeInOverview = false)

        assertEquals(
            "hiding is presentational only",
            balanceOf(visible, txns),
            balanceOf(hidden, txns),
        )
        assertEquals(400_00L, balanceOf(hidden, txns))
        assertEquals(1, countFor(hidden, txns))
    }

    @Test
    fun `a hidden account leaves the home totals but still exists`() {
        val shown = account(1, opening = 100_00, included = true)
        val hidden = account(2, opening = 900_00, included = false)
        val all = listOf(shown, hidden)

        assertEquals(100_00L, totalsByCurrency(all, emptyList())["MYR"])
        assertEquals("the account itself is untouched", 2, all.size)
        assertEquals(900_00L, balanceOf(hidden, emptyList()))
    }

    // ------------------------------------------- cash flow versus balance

    /**
     * The bug this section exists for.
     *
     * A RM50 lunch and a −RM27 balance correction on the same day made the
     * transactions list say the day cost RM77, because the day's header summed a
     * *balance* function. The month strip above it, which sums a *cash flow*
     * function, correctly said RM50. Two totals on one screen, disagreeing.
     */
    private fun dayOf(vararg entries: Txn): DayGroup = entries.toList().groupedByDay().single()

    @Test
    fun `a balance correction is not part of the day's spending`() {
        val day = dayOf(
            txn(1, TxnType.EXPENSE, 50_00, from = 1),
            txn(2, TxnType.ADJUSTMENT, -27_00, from = 1),
        )
        assertEquals("the day cost RM50, not RM77", -50_00L, day.netCents)
        assertEquals("and the correction is still reported", -27_00L, day.adjustmentCents)
        assertEquals("and still listed", 2, day.entries.size)
    }

    @Test
    fun `a day of nothing but corrections has no cash flow`() {
        val day = dayOf(txn(1, TxnType.ADJUSTMENT, -27_00, from = 1))
        assertEquals(0L, day.netCents)
        assertEquals(-27_00L, day.adjustmentCents)
        assertEquals("the row is still there to be read", 1, day.entries.size)
    }

    @Test
    fun `a positive correction is not a payday`() {
        val day = dayOf(
            txn(1, TxnType.INCOME, 550_00, from = 1),
            txn(2, TxnType.ADJUSTMENT, 900_00, from = 1),
        )
        assertEquals(550_00L, day.netCents)
        assertEquals(900_00L, day.adjustmentCents)
    }

    @Test
    fun `transfers move nothing in a day's cash flow either`() {
        val day = dayOf(
            txn(1, TxnType.EXPENSE, 30_00, from = 1),
            txn(2, TxnType.TRANSFER, 200_00, from = 1, to = 2),
        )
        assertEquals(-30_00L, day.netCents)
        assertEquals(0L, day.adjustmentCents)
    }

    @Test
    fun `the day header and the month strip agree, which is the whole point`() {
        val entries = listOf(
            txn(1, TxnType.EXPENSE, 50_00, from = 1),
            txn(2, TxnType.ADJUSTMENT, -27_00, from = 1),
            txn(3, TxnType.INCOME, 550_00, from = 1),
            txn(4, TxnType.TRANSFER, 80_00, from = 1, to = 2),
        )
        val summary = entries.summarise()
        val days = entries.groupedByDay()
        assertEquals(summary.netCents, days.sumOf { it.netCents })
        assertEquals(500_00L, summary.netCents)
    }

    @Test
    fun `cash flow and balance movement are two different questions`() {
        val correction = txn(1, TxnType.ADJUSTMENT, -27_00, from = 1)
        assertEquals("a correction is not cash flow", 0L, correction.cashFlowCents())
        assertEquals("but it does move the balance", -27_00L, correction.balanceEffectCents())

        val transfer = txn(2, TxnType.TRANSFER, 200_00, from = 1, to = 2)
        assertEquals(0L, transfer.cashFlowCents())
        assertEquals(0L, transfer.balanceEffectCents())

        val spend = txn(3, TxnType.EXPENSE, 40_00, from = 1)
        assertEquals(spend.cashFlowCents(), spend.balanceEffectCents())
    }

    @Test
    fun `the balance still counts the correction the cash flow ignores`() {
        // The authoritative formula is untouched: opening + income − expenses
        // + transfers − transfers + adjustments.
        val wallet = account(1, opening = 100_00)
        val entries = listOf(
            txn(1, TxnType.EXPENSE, 50_00, from = 1),
            txn(2, TxnType.ADJUSTMENT, -27_00, from = 1),
        )
        assertEquals(23_00L, balanceOf(wallet, entries))
        assertEquals(-50_00L, entries.groupedByDay().single().netCents)
    }

    /**
     * What the day header actually prints.
     *
     * The sign is the whole point of these: `netCents` is `income − expenses`,
     * so a day that earned RM50 and a day that spent RM50 differ only by it.
     * Printed unsigned — which is `asMoney()`'s default, and what the header used
     * to do — the two most different days a ledger can have read identically.
     */
    /** Exactly what `DayHeaderRow` draws — the function itself, not a copy of it. */
    private fun header(vararg entries: Txn): String? = dayHeaderAmount(dayOf(*entries).netCents)

    @Test
    fun `a day of spending reads as negative`() {
        assertEquals("−RM 50.00", header(txn(1, TxnType.EXPENSE, 50_00, from = 1)))
    }

    @Test
    fun `a day of earning reads as positive`() {
        assertEquals("+RM 550.00", header(txn(1, TxnType.INCOME, 550_00, from = 1)))
    }

    @Test
    fun `the two are not the same string, which is the point of the sign`() {
        val spent = header(txn(1, TxnType.EXPENSE, 50_00, from = 1))
        val earned = header(txn(1, TxnType.INCOME, 50_00, from = 1))
        assertTrue("$spent vs $earned", spent != earned)
    }

    @Test
    fun `a correction does not change the sign or the size of the day`() {
        assertEquals(
            "−RM 50.00",
            header(
                txn(1, TxnType.EXPENSE, 50_00, from = 1),
                txn(2, TxnType.ADJUSTMENT, -27_00, from = 1),
            ),
        )
        assertEquals(
            "+RM 550.00",
            header(
                txn(1, TxnType.INCOME, 550_00, from = 1),
                txn(2, TxnType.ADJUSTMENT, 900_00, from = 1),
            ),
        )
    }

    @Test
    fun `a day that only holds a correction has no figure to show`() {
        // Null is the header drawing nothing, which is the honest reading: the
        // correction is its own row, and nothing was earned or spent that day.
        val day = dayOf(txn(1, TxnType.ADJUSTMENT, -27_00, from = 1))
        assertEquals(0L, day.netCents)
        assertNull(header(txn(1, TxnType.ADJUSTMENT, -27_00, from = 1)))
        assertEquals("the row itself is still there", 1, day.entries.size)
    }

    @Test
    fun `a day that nets to zero by earning and spending equally shows nothing`() {
        val day = dayOf(
            txn(1, TxnType.EXPENSE, 50_00, from = 1),
            txn(2, TxnType.INCOME, 50_00, from = 1),
        )
        assertEquals(0L, day.netCents)
        assertNull(header(*day.entries.toTypedArray()))
        assertEquals("and both rows are still there", 2, day.entries.size)
    }

    @Test
    fun `the sign is a real minus, matching the width of the plus`() {
        // U+2212, not a hyphen: "−RM 50.00" above "+RM 550.00" should line up.
        assertTrue(header(txn(1, TxnType.EXPENSE, 50_00, from = 1))!!.startsWith("−"))
        assertTrue(header(txn(1, TxnType.INCOME, 50_00, from = 1))!!.startsWith("+"))
    }

    @Test
    fun `days are still newest first with their entries newest first`() {
        val entries = listOf(
            txn(1, TxnType.EXPENSE, 10_00, from = 1, daysAgo = 2),
            txn(2, TxnType.EXPENSE, 20_00, from = 1, daysAgo = 0),
            txn(3, TxnType.ADJUSTMENT, 5_00, from = 1, daysAgo = 0),
        )
        val days = entries.groupedByDay()
        assertEquals(listOf(today, today.minusDays(2)), days.map { it.date })
        assertEquals(-20_00L, days.first().netCents)
        assertEquals(2, days.first().entries.size)
    }
}
