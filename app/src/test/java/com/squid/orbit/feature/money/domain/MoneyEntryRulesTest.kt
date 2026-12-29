package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one rule about whether something may be saved.
 *
 * Extracted from `TransactionEditorScreen` so that the manual form and the
 * Money AI preview cannot disagree about it. These tests describe the rule as
 * the editor has always applied it — nothing here is new behaviour, and that is
 * the point: if a future change to this file breaks one of these, it has changed
 * the manual entry form too.
 */
class MoneyEntryRulesTest {

    @Test
    fun `an expense needs an amount, an account and a category`() {
        assertTrue(txnIsSaveable(TxnType.EXPENSE, 5_000L, accountId = 1, categoryId = 11))
        assertFalse(txnIsSaveable(TxnType.EXPENSE, 5_000L, accountId = 1, categoryId = null))
        assertFalse(txnIsSaveable(TxnType.EXPENSE, 5_000L, accountId = null, categoryId = 11))
        assertFalse(txnIsSaveable(TxnType.EXPENSE, null, accountId = 1, categoryId = 11))
    }

    @Test
    fun `income follows the same three rules`() {
        assertTrue(txnIsSaveable(TxnType.INCOME, 250_000L, accountId = 1, categoryId = 20))
        assertFalse(txnIsSaveable(TxnType.INCOME, 250_000L, accountId = 1, categoryId = null))
    }

    @Test
    fun `zero and negative amounts are not transactions`() {
        assertFalse(txnIsSaveable(TxnType.EXPENSE, 0L, accountId = 1, categoryId = 11))
        assertFalse(txnIsSaveable(TxnType.EXPENSE, -5_000L, accountId = 1, categoryId = 11))
    }

    @Test
    fun `a transfer needs a different destination and no category`() {
        assertTrue(
            txnIsSaveable(TxnType.TRANSFER, 5_000L, accountId = 1, toAccountId = 2),
        )
        assertFalse(
            "a transfer to the same wallet was accepted",
            txnIsSaveable(TxnType.TRANSFER, 5_000L, accountId = 1, toAccountId = 1),
        )
        assertFalse(txnIsSaveable(TxnType.TRANSFER, 5_000L, accountId = 1, toAccountId = null))
    }

    @Test
    fun `a locked correction only needs to point at an account`() {
        // Its amount is fixed and read-only, so there is nothing else to check.
        assertTrue(
            txnIsSaveable(
                TxnType.ADJUSTMENT,
                amountCents = null,
                accountId = 1,
                categoryId = null,
                locked = true,
            ),
        )
        assertFalse(
            txnIsSaveable(
                TxnType.ADJUSTMENT,
                amountCents = -2_700L,
                accountId = null,
                locked = true,
            ),
        )
    }
}
