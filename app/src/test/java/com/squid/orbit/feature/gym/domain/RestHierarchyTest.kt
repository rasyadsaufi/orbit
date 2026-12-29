package com.squid.orbit.feature.gym.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three levels of rest, and the ceiling that applies to all of them.
 *
 * Level 1 is the module default, level 2 is the exercise's own rest, level 3 is
 * whatever is happening to the timer right now. The interesting property — the
 * one this file exists to pin down — is that level 3 writes nothing: adjusting a
 * running timer must leave the resolution of levels 1 and 2 exactly as it was.
 */
class RestHierarchyTest {

    private val now = 1_700_000_000_000L

    // --------------------------------------------------- level 2 over level 1

    @Test
    fun `the module default is used when the exercise has no opinion`() {
        assertEquals(90, resolveRestSeconds(exerciseRestSeconds = 0, defaultRestSeconds = 90))
    }

    @Test
    fun `an exercise's own rest overrides the default`() {
        assertEquals(180, resolveRestSeconds(exerciseRestSeconds = 180, defaultRestSeconds = 90))
    }

    @Test
    fun `two exercises in one session can want different rests`() {
        val squat = resolveRestSeconds(exerciseRestSeconds = 180, defaultRestSeconds = 90)
        val curl = resolveRestSeconds(exerciseRestSeconds = 60, defaultRestSeconds = 90)
        assertEquals(180, squat)
        assertEquals(60, curl)
    }

    @Test
    fun `a default of zero means rest timers are off, not five seconds`() {
        assertEquals(0, resolveRestSeconds(exerciseRestSeconds = 0, defaultRestSeconds = 0))
    }

    @Test
    fun `an exercise rest still wins when the default is off`() {
        assertEquals(60, resolveRestSeconds(exerciseRestSeconds = 60, defaultRestSeconds = 0))
    }

    @Test
    fun `a stored rest beyond the ceiling is brought back to it`() {
        // A row written before the ceiling existed, or by a future build.
        assertEquals(
            MaxRestSeconds,
            resolveRestSeconds(exerciseRestSeconds = 3_000, defaultRestSeconds = 90),
        )
    }

    // ------------------------------------------------------------- the ceiling

    @Test
    fun `the ceiling is five minutes`() {
        assertEquals(300, MaxRestSeconds)
    }

    @Test
    fun `starting a rest longer than the ceiling starts it at the ceiling`() {
        val state = startRest(seconds = 50 * 60, nowMillis = now)
        assertEquals(MaxRestSeconds, state.totalSeconds)
        assertEquals(MaxRestSeconds, restRemainingSeconds(state, now))
    }

    @Test
    fun `adding a minute cannot walk the timer past the ceiling`() {
        var state = startRest(seconds = 240, nowMillis = now)
        repeat(5) { state = adjustRest(state, RestJumpSeconds, now) }
        assertEquals(MaxRestSeconds, restRemainingSeconds(state, now))
    }

    @Test
    fun `the extend buttons switch off at the ceiling`() {
        val roomy = startRest(seconds = 120, nowMillis = now)
        assertTrue(canExtendRest(roomy, now))

        val full = startRest(seconds = MaxRestSeconds, nowMillis = now)
        assertFalse(canExtendRest(full, now))
    }

    @Test
    fun `taking time off cannot end the rest outright`() {
        var state = startRest(seconds = 30, nowMillis = now)
        repeat(6) { state = adjustRest(state, -RestStepSeconds, now) }
        assertEquals(MinRestSeconds, restRemainingSeconds(state, now))
    }

    @Test
    fun `an adjustment that changes nothing returns the same state`() {
        val state = startRest(seconds = MaxRestSeconds, nowMillis = now)
        assertEquals(state, adjustRest(state, RestStepSeconds, now))
    }

    @Test
    fun `every preset is within the limits`() {
        assertTrue(RestPresets.isNotEmpty())
        RestPresets.forEach { preset ->
            assertTrue("preset $preset", preset in MinRestSeconds..MaxRestSeconds)
            assertEquals(preset, clampRestSeconds(preset))
        }
        assertEquals(MaxRestSeconds, RestPresets.last())
    }

    // ---------------------------------------------- level 3 changes nothing

    @Test
    fun `a live override does not change what the next set will rest for`() {
        val exerciseRest = 120
        val default = 90

        var state = startRest(resolveRestSeconds(exerciseRest, default), now)
        assertEquals(120, state.totalSeconds)

        // "Today I want another minute."
        state = adjustRest(state, RestJumpSeconds, now)
        assertEquals(180, restRemainingSeconds(state, now))

        // The saved values are untouched, so the next timer starts at 120 again.
        assertEquals(120, resolveRestSeconds(exerciseRest, default))
        assertEquals(120, startRest(resolveRestSeconds(exerciseRest, default), now).totalSeconds)
    }

    @Test
    fun `the progress ring stays truthful after an adjustment`() {
        val state = startRest(seconds = 60, nowMillis = now)
        val extended = adjustRest(state, 30, now)
        // 90 seconds total, 90 remaining — nothing has elapsed, so nothing is done.
        assertEquals(90, extended.totalSeconds)
        assertEquals(0f, restProgress(extended, now), 0.001f)
    }

    @Test
    fun `remaining time is derived from the clock, not from ticking`() {
        val state = startRest(seconds = 120, nowMillis = now)
        assertEquals(120, restRemainingSeconds(state, now))
        // Two minutes of the app being backgrounded.
        assertEquals(60, restRemainingSeconds(state, now + 60_000L))
        assertEquals(0, restRemainingSeconds(state, now + 600_000L))
    }

    // ---------------------------------------------------------- automatic rest

    @Test
    fun `ticking a working set starts the timer`() {
        assertTrue(
            shouldAutoStartRest(
                completed = true,
                wasCompleted = false,
                warmup = false,
                autoRestEnabled = true,
                resolvedRestSeconds = 90,
            ),
        )
    }

    @Test
    fun `un-ticking a set starts nothing`() {
        assertFalse(
            shouldAutoStartRest(
                completed = false,
                wasCompleted = true,
                warmup = false,
                autoRestEnabled = true,
                resolvedRestSeconds = 90,
            ),
        )
    }

    @Test
    fun `re-ticking an already completed set starts nothing`() {
        assertFalse(
            shouldAutoStartRest(
                completed = true,
                wasCompleted = true,
                warmup = false,
                autoRestEnabled = true,
                resolvedRestSeconds = 90,
            ),
        )
    }

    @Test
    fun `a warm-up starts nothing`() {
        assertFalse(
            shouldAutoStartRest(
                completed = true,
                wasCompleted = false,
                warmup = true,
                autoRestEnabled = true,
                resolvedRestSeconds = 90,
            ),
        )
    }

    @Test
    fun `nothing starts automatically when the setting is off`() {
        assertFalse(
            shouldAutoStartRest(
                completed = true,
                wasCompleted = false,
                warmup = false,
                autoRestEnabled = false,
                resolvedRestSeconds = 90,
            ),
        )
    }

    @Test
    fun `nothing starts when the resolved rest is zero`() {
        assertFalse(
            shouldAutoStartRest(
                completed = true,
                wasCompleted = false,
                warmup = false,
                autoRestEnabled = true,
                resolvedRestSeconds = 0,
            ),
        )
    }

    @Test
    fun `a manual rest is not governed by the automatic setting`() {
        // startRest takes no opinion about the toggle — that gate is only in
        // shouldAutoStartRest, which the manual action never consults.
        val state = startRest(seconds = 120, nowMillis = now, manual = true)
        assertTrue(state.isRunning)
        assertTrue(state.manual)
        assertEquals(120, state.totalSeconds)
    }
}
