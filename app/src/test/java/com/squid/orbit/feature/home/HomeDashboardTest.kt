package com.squid.orbit.feature.home

import com.squid.orbit.core.designsystem.theme.OrbitThemeMode
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import com.squid.orbit.feature.money.domain.formatCents
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDashboardTest {
    private val today = LocalDate.of(2026, 12, 3)
    private fun LocalDate.millis() = atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val cash = Account(
        id = 1, name = "Cash", colorArgb = 0, openingBalanceCents = 10_000,
        createdAt = today.minusDays(12).millis(), isPrimary = true,
    )

    @Test
    fun `shows persisted account counts and keeps currencies and exclusions separate`() {
        val usd = cash.copy(id = 2, currencyCode = "USD", isPrimary = false, openingBalanceCents = 1_500)
        val hidden = cash.copy(id = 3, isPrimary = false, includeInOverview = false, openingBalanceCents = 99_900)
        val state = homeMoney(listOf(cash, usd, hidden), emptyList(), today)
        assertEquals(3, state.accountCount)
        assertEquals(listOf(formatCents(10_000, "MYR"), formatCents(1_500, "USD")), state.balances)
        assertFalse(state.includesAllAccounts)
        assertTrue(state.history.isEmpty())
    }

    @Test
    fun `only charts recorded balance changes and falls back to recorded spending`() {
        val empty = homeMoney(listOf(cash), emptyList(), today)
        assertTrue(empty.history.isEmpty())
        assertEquals(formatCents(0), empty.monthSpending)
        val expense = Txn(type = TxnType.EXPENSE, amountCents = 1_000, accountId = cash.id, timestamp = today.millis())
        val result = homeMoney(listOf(cash), listOf(expense), today)
        assertEquals(10_000L, result.history.first())
        assertEquals(9_000L, result.history.last())
        assertEquals(formatCents(1_000), result.monthSpending)
        val future = expense.copy(timestamp = today.plusDays(1).millis())
        assertTrue(homeMoney(listOf(cash), listOf(expense, future), today).history.isEmpty())
    }

    @Test
    fun `theme preference values round trip and system follows the current setting`() {
        OrbitThemeMode.entries.forEach { assertEquals(it, OrbitThemeMode.fromPreference(it.name)) }
        assertEquals(OrbitThemeMode.DARK, OrbitThemeMode.fromPreference(null))
        assertFalse(OrbitThemeMode.LIGHT.isDark(true))
        assertTrue(OrbitThemeMode.DARK.isDark(false))
        assertTrue(OrbitThemeMode.SYSTEM.isDark(true))
        assertFalse(OrbitThemeMode.SYSTEM.isDark(false))
    }
}
