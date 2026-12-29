package com.squid.orbit.feature.gym.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Typing and reading a time.
 *
 * The requirement was that "typing raw milliseconds is unacceptable". The field
 * stores **seconds** and is typed as digits that format themselves right-to-left,
 * the way a stopwatch does, so there is no unit conversion between what is stored
 * and what is read and nowhere for a stray factor of 1000 to hide.
 */
class DurationInputTest {

    @Test
    fun `a time reads as mm colon ss`() {
        assertEquals("0:45", formatSetDuration(45))
        assertEquals("1:30", formatSetDuration(90))
        assertEquals("1:00", formatSetDuration(60))
        assertEquals("12:05", formatSetDuration(725))
        assertEquals("0:00", formatSetDuration(0))
    }

    @Test
    fun `a negative time is floored rather than printed`() {
        assertEquals("0:00", formatSetDuration(-30))
    }

    @Test
    fun `digits fill the field right to left`() {
        assertEquals(0, durationFromDigits(""))
        assertEquals(4, durationFromDigits("4"))
        assertEquals(45, durationFromDigits("45"))
        assertEquals(90, durationFromDigits("130"))
        assertEquals(725, durationFromDigits("1205"))
    }

    @Test
    fun `what is typed is what is shown`() {
        assertEquals("0:04", formatSetDuration(durationFromDigits("4")))
        assertEquals("0:45", formatSetDuration(durationFromDigits("45")))
        assertEquals("1:30", formatSetDuration(durationFromDigits("130")))
        assertEquals("12:05", formatSetDuration(durationFromDigits("1205")))
    }

    @Test
    fun `only digits survive, and only four of them`() {
        assertEquals("130", typedDurationDigits("1:30"))
        assertEquals("130", typedDurationDigits("a1b3c0"))
        assertEquals("2345", typedDurationDigits("12345"))
        assertEquals("", typedDurationDigits("abc"))
    }

    @Test
    fun `a stored time round-trips through the field`() {
        listOf(0, 5, 45, 60, 90, 125, 725).forEach { seconds ->
            assertEquals(seconds, durationFromDigits(digitsFromDuration(seconds)))
        }
    }

    @Test
    fun `an unset duration leaves the field blank rather than showing a zero`() {
        assertEquals("", digitsFromDuration(0))
        assertEquals("", durationFieldText(0))
        assertEquals("1:30", durationFieldText(90))
    }

    @Test
    fun `a pasted time is parsed, and so is a bare number of seconds`() {
        assertEquals(90, parseDurationInput("1:30"))
        assertEquals(45, parseDurationInput("45"))
        assertEquals(45, parseDurationInput(" 0:45 "))
        assertEquals(600, parseDurationInput("10:00"))
    }

    @Test
    fun `a blank or malformed time is not zero, it is nothing`() {
        assertNull(parseDurationInput(""))
        assertNull(parseDurationInput("  "))
        assertNull(parseDurationInput("later"))
        assertNull(parseDurationInput("1:2:3"))
        assertNull(parseDurationInput("1:75"))
        assertNull(parseDurationInput("-30"))
    }

    // ------------------------------------------------------------ distance

    @Test
    fun `short distances read in metres and long ones in kilometres`() {
        assertEquals("850 m", formatDistance(850))
        assertEquals("1 km", formatDistance(1_000))
        assertEquals("5.2 km", formatDistance(5_200))
        assertEquals("—", formatDistance(0))
    }

    @Test
    fun `a distance field works in kilometres`() {
        assertEquals("5.2", distanceFieldText(5_200))
        assertEquals("", distanceFieldText(0))
        assertEquals(5_200, parseDistanceInput("5.2"))
        assertEquals(5_200, parseDistanceInput("5,2"))
        assertNull(parseDistanceInput(""))
        assertNull(parseDistanceInput("far"))
        assertNull(parseDistanceInput("-2"))
    }

    // ------------------------------------------------------------ rest text

    @Test
    fun `a rest interval reads as words`() {
        assertEquals("30s", formatRest(30))
        assertEquals("1m", formatRest(60))
        assertEquals("1m 30s", formatRest(90))
        assertEquals("5m", formatRest(MaxRestSeconds))
        assertEquals("—", formatRest(0))
    }
}
