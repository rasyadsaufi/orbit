package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.*
import org.junit.Assert.*
import org.junit.Test

class CommitmentsTest {
    private val bill = Commitment(1, "Water", "Bills", 5000)
    private val paid = CommitmentPayment(1, "2026-12", 20800, 5000)

    @Test fun selectedAccountOnlyAndExactReversal() {
        val a = Account(1, "Bank", 0, 10000)
        val b = Account(2, "Cash", 0, 4000)
        val r = CommitmentRecord(bill.copy(principal = 7200), listOf(paid))
        val expense = r.expense("2027-01", b.id, 5, 1000).copy(id = 42)
        val similar = expense.copy(id = 41)
        val ledger = listOf(similar, expense)
        assertEquals(TxnType.EXPENSE, expense.type)
        assertEquals(2200L, expense.amountCents)
        assertEquals(10000L, balanceOf(a, ledger))
        assertEquals(-400L, balanceOf(b, ledger))
        val receipt = CommitmentPayment(1, "2027-01", 20820, 2200, expense.id)
        val settled = r.copy(payments = r.payments + receipt)
        assertEquals(0L, settled.due("2027-01"))
        assertTrue(runCatching { settled.expense("2027-01", b.id, 5, 1000) }.isFailure)
        assertEquals(1800L, balanceOf(b, ledger.filterNot { it.id == receipt.txnId }))
        assertNull(paid.txnId)
    }

    @Test fun advancePaymentUsesActualDateAndSkipsPaidMonths() {
        val dec = java.time.YearMonth.of(2026, 12)
        val day = dec.atDay(20).toEpochDay()
        val first = paid.copy(paidDay = day)
        val second = first.copy(period = "2027-01")
        val r = CommitmentRecord(bill, listOf(first, second))
        assertEquals(dec.plusMonths(2), r.nextPeriod(dec))
        assertEquals(2, r.receiptsFor(dec).size)
        assertEquals(listOf(second), r.receiptsFor(dec.plusMonths(1)))
        assertFalse(r.closed())
        assertEquals(dec, r.copy(payments = listOf(second)).nextPeriod(dec))
        assertTrue(r.copy(item = bill.copy(archived = true)).closed())
    }

    @Test fun earlyPayoffClosesLoanAndUndoReopensIt() {
        val dec = java.time.YearMonth.of(2026, 12)
        val r = CommitmentRecord(bill.copy(principal = 7200), listOf(paid))
        val next = r.nextPeriod(dec).toString()
        val expense = r.expense(next, 1, null, 123456L)
        assertEquals(123456L, expense.timestamp)
        assertEquals(2200L, expense.amountCents)
        val done = r.copy(payments = r.payments + paid.copy(period = next, cents = expense.amountCents))
        assertTrue(done.closed())
        assertFalse(done.copy(payments = listOf(paid)).closed())
    }

    @Test fun futureBillStartsInSelectedMonth() {
        val r = CommitmentRecord(bill.copy(startPeriod = "2027-01"), emptyList())
        assertEquals(0L, r.due("2026-12"))
        assertEquals(5000L, r.due("2027-01"))
    }

    @Test fun resetAtNewYearKeepsReceipt() {
        val r = CommitmentRecord(bill, listOf(paid))
        assertEquals(0L, r.due("2026-12"))
        assertEquals(5000L, r.due("2027-01"))
        assertEquals(paid, r.payment("2026-12"))
        assertNull(r.debt)
    }
    @Test fun finalInstalmentAndUndo() {
        val loan = bill.copy(principal = 7200)
        val r = CommitmentRecord(loan, listOf(paid))
        assertEquals(2200L, r.due("2027-01"))
        val finished = r.copy(payments = r.payments + paid.copy(period="2027-01", cents=2200))
        assertEquals(0L, finished.due("2027-02"))
        assertEquals(0L, finished.debt)
        assertEquals(7200L, r.copy(payments=emptyList()).debt)
    }
    @Test fun archivedBillAndEditedPrice() {
        val r = CommitmentRecord(bill.copy(archived=true), listOf(paid))
        assertEquals(0L, r.due("2027-01"))
        val restored = r.copy(item=bill.copy(monthly=8000))
        assertEquals(5000L, restored.payment("2026-12")?.cents)
        assertEquals(8000L, restored.due("2027-01"))
    }
}