package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs

/**
 * The storage rule, in tests.
 *
 * Weights are stored in grams and [WeightUnit] is display only. These tests exist
 * so that stays true: the day someone "helpfully" starts storing pounds, a
 * round-trip here stops holding and the whole history silently gains 120%.
 */
class GymFormatTest {

    @Test
    fun `kilograms round-trip exactly`() {
        val grams = unitToGrams(62.5, WeightUnit.KG)
        assertEquals(62_500L, grams)
        assertTrue(abs(gramsToUnit(grams, WeightUnit.KG) - 62.5) < 0.0001)
    }

    @Test
    fun `pounds round-trip to within a tenth`() {
        val grams = unitToGrams(135.0, WeightUnit.LB)
        val back = gramsToUnit(grams, WeightUnit.LB)
        assertTrue("135 lb came back as $back", abs(back - 135.0) < 0.01)
    }

    @Test
    fun `switching unit re-renders and never rewrites`() {
        val grams = unitToGrams(100.0, WeightUnit.KG)
        // The same stored value, described two ways.
        assertEquals("100 kg", formatWeight(grams, WeightUnit.KG))
        assertEquals("220.46 lb", formatWeight(grams, WeightUnit.LB))
    }

    @Test
    fun `trailing zeros are trimmed`() {
        assertEquals("60 kg", formatWeight(60_000L, WeightUnit.KG))
        assertEquals("62.5 kg", formatWeight(62_500L, WeightUnit.KG))
        assertEquals("1.25 kg", formatWeight(1_250L, WeightUnit.KG))
    }

    @Test
    fun `a weight field is blank at zero rather than showing a zero`() {
        assertEquals("", weightFieldText(0L, WeightUnit.KG))
        assertEquals("60", weightFieldText(60_000L, WeightUnit.KG))
    }

    @Test
    fun `parsing accepts a comma as the decimal mark`() {
        assertEquals(62_500L, parseWeightInput("62,5", WeightUnit.KG))
        assertEquals(62_500L, parseWeightInput(" 62.5 ", WeightUnit.KG))
    }

    @Test
    fun `an empty field is nothing entered, not zero`() {
        assertNull(parseWeightInput("", WeightUnit.KG))
        assertNull(parseWeightInput("   ", WeightUnit.KG))
    }

    @Test
    fun `rubbish and negative weights are rejected`() {
        assertNull(parseWeightInput("heavy", WeightUnit.KG))
        assertNull(parseWeightInput("-20", WeightUnit.KG))
    }

    @Test
    fun `volume converts with the same factor as a weight`() {
        // 60 kg x 10 reps = 600 kg of work.
        assertEquals("600 kg × reps", formatVolume(60_000L * 10, WeightUnit.KG))
    }

    @Test
    fun `compact volume shortens thousands`() {
        assertEquals("12.4k kg", formatVolumeCompact(12_400_000L, WeightUnit.KG) + " kg")
    }

    @Test
    fun `the clock pads seconds`() {
        assertEquals("1:30", formatClock(90))
        assertEquals("0:05", formatClock(5))
        assertEquals("0:00", formatClock(-10))
    }

    @Test
    fun `a duration reads in hours and minutes`() {
        assertEquals("1h 12m", formatDuration(72 * 60_000L))
        assertEquals("48m", formatDuration(48 * 60_000L))
        assertEquals("2h", formatDuration(120 * 60_000L))
        assertEquals("< 1m", formatDuration(30_000L))
    }

    @Test
    fun `a session with no recorded length shows a dash, not zero minutes`() {
        assertEquals("—", formatDuration(0L))
    }

    @Test
    fun `rest reads as minutes and seconds`() {
        assertEquals("1m 30s", formatRest(90))
        assertEquals("2m", formatRest(120))
        assertEquals("45s", formatRest(45))
        assertEquals("—", formatRest(0))
    }

    @Test
    fun `the current week is named rather than dated`() {
        val today = LocalDate.of(2026, 5, 13)
        assertEquals("This week", weekLabel(weekWindow(0, DayOfWeek.MONDAY.value, today), today))
        assertEquals("Last week", weekLabel(weekWindow(-1, DayOfWeek.MONDAY.value, today), today))
    }

    @Test
    fun `an older week is dated, and names both months when it straddles them`() {
        val today = LocalDate.of(2026, 5, 13)
        val older = weekWindow(-3, DayOfWeek.MONDAY.value, today)
        val label = weekLabel(older, today)
        assertTrue("got '$label'", label.contains("–"))
        assertTrue("a straddling week must not hide the second month", label.count { it == ' ' } >= 2)
    }

    @Test
    fun `today and yesterday are named`() {
        val today = LocalDate.of(2026, 5, 13)
        assertEquals("Today", formatDay(today, today))
        assertEquals("Yesterday", formatDay(today.minusDays(1), today))
    }
}
