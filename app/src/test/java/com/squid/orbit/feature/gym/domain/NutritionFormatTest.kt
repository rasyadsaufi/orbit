package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.NutritionBasis
import com.squid.orbit.feature.gym.data.PortionUnit
import com.squid.orbit.feature.gym.domain.NutritionTestData.food
import com.squid.orbit.feature.gym.domain.NutritionTestData.packetFood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NutritionFormatTest {

    @Test
    fun `energy is whole and grouped`() {
        assertEquals("1,842 kcal", formatKcal(1841.6))
        assertEquals("130 kcal", formatKcal(130.0))
        assertEquals("1,842", formatKcal(1841.6, withUnit = false))
    }

    @Test
    fun `macros get a decimal only when they need one`() {
        assertEquals("31 g", formatGrams(31.0))
        assertEquals("4.5 g", formatGrams(4.53))
        assertEquals("0 g", formatGrams(0.0))
    }

    @Test
    fun `an unknown macro is a dash, not a zero`() {
        assertEquals("—", formatGrams(null))
    }

    @Test
    fun `a mass never pluralises but a portion does`() {
        assertEquals("150 g", formatQuantity(150.0, PortionUnit.GRAM))
        assertEquals("250 ml", formatQuantity(250.0, PortionUnit.MILLILITRE))
        assertEquals("1 bowl", formatQuantity(1.0, PortionUnit.BOWL))
        assertEquals("1.5 bowls", formatQuantity(1.5, PortionUnit.BOWL))
        assertEquals("2 packets", formatQuantity(2.0, PortionUnit.PACKET))
    }

    @Test
    fun `the basis line says what the stored figures describe`() {
        assertEquals("Per 100 g", basisLabel(food()))
        assertEquals(
            "Per 100 ml",
            basisLabel(
                food(
                    basis = NutritionBasis.PER_100ML,
                    basisUnit = PortionUnit.MILLILITRE.name,
                ),
            ),
        )
        assertEquals("Per packet", basisLabel(packetFood()))
    }

    @Test
    fun `the summary line pairs energy with the basis`() {
        assertEquals("130 kcal · per 100 g", foodSummaryLine(food()))
        assertEquals("210 kcal · per packet", foodSummaryLine(packetFood()))
    }

    @Test
    fun `today and yesterday are named`() {
        val today = LocalDate.of(2026, 9, 25)
        assertEquals("Today", formatDiaryDate(today, today))
        assertEquals("Yesterday", formatDiaryDate(today.minusDays(1), today))
    }

    @Test
    fun `an older day in the same year omits the year`() {
        val today = LocalDate.of(2026, 9, 25)
        val text = formatDiaryDate(LocalDate.of(2026, 3, 14), today)
        assertTrue(text.contains("14"))
        assertTrue(!text.contains("2026"))
    }

    @Test
    fun `a day in another year shows it`() {
        val today = LocalDate.of(2026, 9, 25)
        assertTrue(formatDiaryDate(LocalDate.of(2025, 3, 14), today).contains("2025"))
    }

    @Test
    fun `the epoch day round-trips through a local date`() {
        val date = LocalDate.of(2026, 3, 14)
        assertEquals(date, epochDayToDate(localEpochDay(date)))
    }

    @Test
    fun `progress against a target is a plain ratio`() {
        assertEquals(0.5f, targetProgress(1000.0, 2000.0)!!, 0.0001f)
        // Uncapped: going over a target is information, not an error state.
        assertEquals(1.25f, targetProgress(2500.0, 2000.0)!!, 0.0001f)
    }

    @Test
    fun `with no target there is no progress to report`() {
        assertNull(targetProgress(1000.0, null))
        assertNull(targetProgress(1000.0, 0.0))
        assertNull(remainingAgainstTarget(1000.0, null))
    }

    @Test
    fun `a total with no target is shown on its own`() {
        assertEquals("1,842 kcal", formatAgainstTarget(1841.6, null, "kcal"))
        assertEquals("1,842 / 2,200 kcal", formatAgainstTarget(1841.6, 2200.0, "kcal"))
        assertEquals("88.5 / 140 g", formatAgainstTarget(88.5, 140.0, "g"))
    }

    @Test
    fun `what is left of a target can be negative`() {
        assertEquals(200.0, remainingAgainstTarget(1800.0, 2000.0)!!, 0.0001)
        assertEquals(-300.0, remainingAgainstTarget(2300.0, 2000.0)!!, 0.0001)
    }
}
