package com.squid.orbit.feature.gym.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rest timer stores an end instant, not a countdown.
 *
 * That is the whole design, and these tests are what keeps it: the remaining time
 * is derived from "now", so backgrounding the app for two minutes leaves the
 * timer correct rather than two minutes behind.
 */
class RestTimerTest {

    private val t0 = 1_700_000_000_000L

    @Test
    fun `nothing is running until a rest is started`() {
        val idle = RestState()
        assertFalse(idle.isRunning)
        assertNull(restRemainingSeconds(idle, t0))
    }

    @Test
    fun `a started rest counts down from its length`() {
        val rest = startRest(90, t0)
        assertTrue(rest.isRunning)
        assertEquals(90, restRemainingSeconds(rest, t0))
        assertEquals(60, restRemainingSeconds(rest, t0 + 30_000L))
    }

    @Test
    fun `remaining time is derived, so time passing outside the app is respected`() {
        val rest = startRest(120, t0)
        // Two minutes in the background.
        assertEquals(0, restRemainingSeconds(rest, t0 + 120_000L))
        assertEquals(0, restRemainingSeconds(rest, t0 + 600_000L))
    }

    @Test
    fun `a part second rounds up rather than reading zero early`() {
        val rest = startRest(60, t0)
        assertEquals(1, restRemainingSeconds(rest, t0 + 59_400L))
    }

    @Test
    fun `progress runs from zero to one`() {
        val rest = startRest(100, t0)
        assertEquals(0f, restProgress(rest, t0))
        assertTrue(abs(restProgress(rest, t0 + 50_000L) - 0.5f) < 0.02f)
        assertEquals(1f, restProgress(rest, t0 + 100_000L))
    }

    @Test
    fun `plus fifteen moves both the end and the total`() {
        val rest = startRest(60, t0)
        val longer = adjustRest(rest, RestStepSeconds, t0)
        assertEquals(75, restRemainingSeconds(longer, t0))
        assertEquals(75, longer.totalSeconds)
    }

    @Test
    fun `minus fifteen never runs the rest out from under you`() {
        val rest = startRest(20, t0)
        val shorter = adjustRest(adjustRest(rest, -15, t0), -15, t0)
        assertEquals(
            "it floors instead of ending the rest",
            MinRestSeconds,
            restRemainingSeconds(shorter, t0),
        )
    }

    @Test
    fun `adjusting an idle timer does nothing`() {
        val idle = RestState()
        assertEquals(idle, adjustRest(idle, 15, t0))
    }

    @Test
    fun `an exercise's own rest wins, and zero means use the default`() {
        // The hierarchy is covered in full by RestHierarchyTest; this keeps the
        // original assertion alive under the function's new name.
        assertEquals(150, resolveRestSeconds(150, 90))
        assertEquals(90, resolveRestSeconds(0, 90))
    }

    @Test
    fun `persisted timer recovers the remaining time on the same boot only`() {
        val saved = startRest(90, t0, fromSetId = 42).toWorkoutRest("boot-a")!!
        val recovered = saved.recover("boot-a", t0 + 23_000L)!!
        assertEquals(67, restRemainingSeconds(recovered, t0 + 23_000L))
        assertEquals(42L, recovered.fromSetId)
        assertFalse(recovered.manual)
        assertNull(saved.recover("boot-b", t0 + 23_000L))
        assertNull(saved.recover("boot-a", t0 + 90_000L))
    }

    @Test
    fun `an expired timer cannot be revived by adjusting it`() {
        val rest = startRest(30, t0, manual = true)
        assertTrue(rest.toWorkoutRest("boot")!!.recover("boot", t0 + 1_000L)!!.manual)
        assertEquals(rest, adjustRest(rest, 15, t0 + 30_000L))
        assertFalse(canExtendRest(rest, t0 + 30_000L))
    }

    private fun abs(value: Float) = if (value < 0f) -value else value
}
