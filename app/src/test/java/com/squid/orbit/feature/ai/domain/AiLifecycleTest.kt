package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the model is let go of.
 *
 * The rule is pure so the dangerous half of it — never freeing a context a
 * generation is standing in — is a test rather than a race nobody can
 * reproduce. No wall clock and no device: every time below is a number passed
 * in.
 */
class AiLifecycleTest {

    private val timeout = AiLifecycle.IdleTimeoutMs

    @Test
    fun `an idle model is released once the timeout passes`() {
        assertTrue(
            AiLifecycle.shouldRelease(lastUsedAtMs = 1_000, nowMs = 1_000 + timeout, busy = false),
        )
    }

    @Test
    fun `a model used a moment ago is kept`() {
        // The case the timeout exists for: leaving Offline AI and opening a
        // note a few seconds later must not pay for a cold load.
        assertFalse(
            AiLifecycle.shouldRelease(lastUsedAtMs = 1_000, nowMs = 6_000, busy = false),
        )
    }

    @Test
    fun `the boundary releases rather than waiting another round`() {
        assertTrue(AiLifecycle.shouldRelease(1_000, 1_000 + timeout, busy = false))
        assertFalse(AiLifecycle.shouldRelease(1_000, 1_000 + timeout - 1, busy = false))
    }

    @Test
    fun `a busy engine is never released, however long it has been`() {
        // THE one that matters. A generation can run for minutes on a slow
        // device and looks exactly like idleness from outside, because nothing
        // calls in while the model is working. Freeing the context under a
        // running decode is a crash, not a slow path.
        assertFalse(
            AiLifecycle.shouldRelease(
                lastUsedAtMs = 1_000,
                nowMs = 1_000 + timeout * 10,
                busy = true,
            ),
        )
    }

    @Test
    fun `a model that was never used is not released`() {
        // Nothing loaded means nothing to free, and a zero timestamp would
        // otherwise read as "idle since the epoch".
        assertFalse(AiLifecycle.shouldRelease(lastUsedAtMs = 0, nowMs = 999_999, busy = false))
    }

    @Test
    fun `a clock that went backwards does not release early`() {
        // Device clocks move. Subtracting a larger number from a smaller one
        // must not come out as "long enough ago".
        assertFalse(AiLifecycle.shouldRelease(lastUsedAtMs = 10_000, nowMs = 5_000, busy = false))
    }

    @Test
    fun `the timeout is long enough to cover a second request and short enough to matter`() {
        // Not a device measurement — a statement about what the number is for.
        assertTrue("a timeout under 30s would unload between nearby requests", timeout >= 30_000)
        assertTrue("a timeout over 10 minutes is not an idle unload", timeout <= 600_000)
    }

    @Test
    fun `leaving the foreground releases the model`() {
        val uiHidden = 20 // ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        assertTrue(AiLifecycle.shouldReleaseOnTrim(uiHidden, uiHidden))
    }

    @Test
    fun `every level above ui-hidden releases too`() {
        val uiHidden = 20
        for (level in listOf(40, 60, 80)) {
            assertTrue("level $level", AiLifecycle.shouldReleaseOnTrim(level, uiHidden))
        }
    }

    @Test
    fun `a mild trim while in the foreground keeps the model`() {
        val uiHidden = 20
        for (level in listOf(5, 10, 15)) {
            assertFalse("level $level", AiLifecycle.shouldReleaseOnTrim(level, uiHidden))
        }
    }

    // ------------------------------------------------------ what it reports

    @Test
    fun `the countdown says how long the model has left`() {
        assertEquals(120L, AiLifecycle.secondsUntilRelease(1_000, 1_000, timeoutMs = 120_000))
        assertEquals(60L, AiLifecycle.secondsUntilRelease(1_000, 61_000, timeoutMs = 120_000))
    }

    @Test
    fun `a deadline in the past counts as due rather than counting upwards`() {
        assertEquals(0L, AiLifecycle.secondsUntilRelease(1_000, 500_000, timeoutMs = 120_000))
    }

    @Test
    fun `nothing loaded means no countdown at all`() {
        assertNull(AiLifecycle.secondsUntilRelease(lastUsedAtMs = 0, nowMs = 9_999))
    }

    @Test
    fun `every release reason has a label a person can read`() {
        for (reason in AiReleaseReason.entries) {
            assertTrue(reason.name, reason.label.isNotBlank())
            assertEquals(reason.label, reason.label.lowercase())
        }
    }

    @Test
    fun `a status can say the model is gone and why`() {
        val status = AiLifecycleStatus(
            resident = false,
            idleUnloadScheduled = false,
            secondsUntilUnload = null,
            lastReleaseReason = AiReleaseReason.IdleTimeout,
            busy = false,
        )
        assertFalse(status.resident)
        assertEquals("idle timeout", status.lastReleaseReason?.label)
    }

    @Test
    fun `a status reports how many requests are in flight`() {
        // The one way the begin/finally/end pairing could still fail is a
        // missed `endRun`, and the only symptom would be a count that never
        // comes back to zero. So the count is on the card rather than inferred
        // from "busy".
        val working = AiLifecycleStatus(
            resident = true,
            idleUnloadScheduled = false,
            secondsUntilUnload = null,
            lastReleaseReason = null,
            busy = true,
            requestsInFlight = 2,
        )
        assertEquals(2, working.requestsInFlight)

        val idle = working.copy(busy = false, requestsInFlight = 0, idleUnloadScheduled = true)
        assertEquals(0, idle.requestsInFlight)
    }

    @Test
    fun `the lifecycle card names the build that produced it`() {
        // Not cosmetic. A device report of "no idle unload scheduled" was
        // analysed at length against a build that had never been installed,
        // which is an hour spent on a file nobody was running.
        assertTrue(LifecycleOwner.isNotBlank())
        assertTrue("the marker does not name the lifecycle", LifecycleOwner.contains("Lifecycle"))
        assertFalse("a marker with no date cannot be told from its predecessor", LifecycleOwner.none { it.isDigit() })
    }
}
