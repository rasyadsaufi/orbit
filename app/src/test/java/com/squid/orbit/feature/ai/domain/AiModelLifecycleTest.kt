package com.squid.orbit.feature.ai.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the model is let go of, and — more to the point — when it is not.
 *
 * ## Why these are real tests and not a device check
 *
 * Because every previous version of this logic was checked on a phone, and
 * each time the phone said "resident: yes" with no explanation of which of the
 * several possible reasons it was. Three separate defects produced that one
 * symptom. Each is a test below, named after what it does rather than after
 * the bug.
 *
 * ## How the clock and the wait are controlled
 *
 * Nothing here sleeps and nothing here is timing-dependent.
 *
 * - **The clock is a variable.** [clock] is advanced by whole multiples of the
 *   real [AiLifecycle.IdleTimeoutMs], so these tests exercise the shipping
 *   two-minute value without encoding any device's milliseconds.
 * - **The wait is a rendezvous.** The watchdog's `delay` is replaced by
 *   `ticks.receive()`, and [tick] sends to it. With an unconfined scope the
 *   watchdog resumes inside `send`, on the test's own thread, so by the time
 *   [tick] returns the watchdog has run as far as it is going to.
 * - **The unload checks for cancellation first**, exactly as the real one does
 *   by entering `withContext`. That is what makes
 *   [the watchdog's own release must survive its own cancellation] bite: a
 *   watchdog that cancels the job it is running on cannot complete a
 *   suspending unload.
 */
class AiModelLifecycleTest {

    // --------------------------------------------------------- the fake model

    private var clock = 1_000L
    private var owns = false
    private var generating = false

    private var unloadCalls = 0
    private var unloadsCompleted = 0

    /** When true, the unload runs but frees nothing — a native release failure. */
    private var unloadFrees = true

    private val reasons = mutableListOf<AiReleaseReason>()

    private val ticks = Channel<Unit>(Channel.RENDEZVOUS)

    private val lifecycle = AiModelLifecycle(
        scope = CoroutineScope(Dispatchers.Unconfined),
        ownsModel = { owns },
        freeModel = { reason ->
            unloadCalls++
            reasons += reason
            // `engine.unload()` is `withContext(llama) { ... }`, which throws
            // the moment the calling job is already cancelled and never runs
            // its block at all. Reproduced here, so that a lifecycle which
            // cancels the job it is calling from cannot reach the line below.
            currentCoroutineContext().ensureActive()
            unloadsCompleted++
            if (unloadFrees) owns = false
            !owns
        },
        isGenerating = { generating },
        now = { clock },
        timeoutMs = AiLifecycle.IdleTimeoutMs,
        sleep = { ticks.receive() },
    )

    /** A model is loaded and the lifecycle is told so, as `prepare` does. */
    private fun load() {
        owns = true
        lifecycle.loaded()
    }

    /** Two minutes of device time pass. */
    private fun waitOutTheClock() {
        clock += AiLifecycle.IdleTimeoutMs
    }

    /**
     * Lets the armed watchdog take its turn.
     *
     * Returns false when nothing was armed, which is a result rather than a
     * hang: sending to a rendezvous channel nobody is reading would block the
     * test forever.
     */
    private fun tick(): Boolean {
        if (!lifecycle.idleUnloadScheduled) return false
        runBlocking { ticks.send(Unit) }
        return true
    }

    // ------------------------------------------------------ the door is a door

    @Test
    fun `a run that succeeds arms the idle release`() {
        load()
        val result = lifecycle.oneRun { "proposed" }
        assertEquals("proposed", result)
        assertTrue(lifecycle.idleUnloadScheduled)
        assertFalse(lifecycle.busy)
    }

    @Test
    fun `a run that returns early arms the idle release just the same`() {
        // The defect this is named after: `rewrite` refused four kinds of input
        // with an early return, and the clock was armed after the generation,
        // so a refused rewrite left the model resident with nothing watching
        // it. The early return now leaves through the same `finally`.
        load()

        fun refuse(): String = lifecycle.oneRun {
            if (owns) return "rejected"
            "generated"
        }

        assertEquals("rejected", refuse())
        assertTrue("an early return skipped the clock", lifecycle.idleUnloadScheduled)
        assertEquals(0, lifecycle.runsInFlight)
    }

    @Test
    fun `a run that throws arms the idle release`() {
        load()
        try {
            lifecycle.oneRun<Unit> { throw IllegalStateException("the model runtime failed") }
        } catch (e: IllegalStateException) {
            // Expected: an engine failure, which must not pin the model.
        }
        assertTrue("an engine failure left 1.2 GB with no clock", lifecycle.idleUnloadScheduled)
        assertEquals(0, lifecycle.runsInFlight)
    }

    @Test
    fun `a run that is cancelled arms the idle release`() {
        // Stop, mid-generation. The coroutine unwinds through the `finally`, so
        // the clock restarts rather than the model staying pinned until the app
        // is killed.
        load()
        try {
            lifecycle.oneRun<Unit> { throw CancellationException("stopped") }
        } catch (e: CancellationException) {
            // Expected.
        }
        assertTrue(lifecycle.idleUnloadScheduled)
    }

    // ------------------------------------------------------------ never busy

    @Test
    fun `a new request stands down the pending release`() {
        load()
        lifecycle.oneRun { }
        assertTrue(lifecycle.idleUnloadScheduled)

        lifecycle.beginRun()
        assertFalse("a request started under a live release timer", lifecycle.idleUnloadScheduled)
        assertTrue(lifecycle.busy)

        lifecycle.endRun()
        assertTrue(lifecycle.idleUnloadScheduled)
    }

    @Test
    fun `nothing is freed while a generation is running`() {
        load()
        lifecycle.oneRun { }

        generating = true
        waitOutTheClock()
        assertTrue(tick())

        assertEquals("a context was freed under a live decode", 0, unloadCalls)
        assertTrue("the clock was abandoned while busy", lifecycle.idleUnloadScheduled)
        assertTrue(owns)

        // And once the generation ends, the same armed watchdog frees it.
        generating = false
        waitOutTheClock()
        assertTrue(tick())
        assertFalse(owns)
    }

    @Test
    fun `the first of two overlapping runs to finish does not arm the clock`() {
        load()
        lifecycle.beginRun()
        lifecycle.beginRun()

        lifecycle.endRun()
        assertFalse("a release was armed under a still-running request", lifecycle.idleUnloadScheduled)
        assertTrue(lifecycle.busy)

        lifecycle.endRun()
        assertTrue(lifecycle.idleUnloadScheduled)
    }

    @Test
    fun `an explicit release while busy defers instead of freeing`() {
        load()
        lifecycle.beginRun()

        val freed = runBlocking { lifecycle.release(AiReleaseReason.UiHiddenOrTrim) }

        assertFalse(freed)
        assertEquals("trim memory freed a model mid-generation", 0, unloadCalls)
        assertTrue(owns)

        lifecycle.endRun()
        assertTrue("the deferred request left no clock behind", lifecycle.idleUnloadScheduled)
    }

    // --------------------------------------------------------- the watchdog

    @Test
    fun `the clock running out frees the model`() {
        load()
        lifecycle.oneRun { }

        waitOutTheClock()
        assertTrue(tick())

        assertFalse("the model is still resident", owns)
        assertEquals(1, unloadsCompleted)
        assertEquals(AiReleaseReason.IdleTimeout, lifecycle.lastReleaseReason)
        assertFalse("the watchdog is still armed over nothing", lifecycle.idleUnloadScheduled)
        assertNull(lifecycle.secondsUntilUnload)
    }

    @Test
    fun `the watchdog's own release must survive its own cancellation`() {
        // The defect that produced the reported device state exactly:
        // resident, idle, no timer, no release reason.
        //
        // `release()` began by cancelling `idleJob` — which, called from the
        // watchdog, is the watchdog's own coroutine. `engine.unload()` suspends
        // onto the llama dispatcher, so it threw CancellationException before
        // freeing anything, and every line after it was skipped. The model
        // stayed mapped and the job was dead.
        //
        // The fake unload suspends for the same reason, so a lifecycle that
        // cancels itself here cannot reach `unloadsCompleted`.
        load()
        lifecycle.oneRun { }

        waitOutTheClock()
        assertTrue(tick())

        assertEquals("the unload was never started", 1, unloadCalls)
        assertEquals("the unload was cancelled before it finished", 1, unloadsCompleted)
        assertFalse(owns)
    }

    @Test
    fun `a release that frees nothing keeps trying and claims nothing`() {
        // A native release that returns having freed nothing used to end the
        // watchdog anyway, leaving a gigabyte resident with no clock on it.
        load()
        unloadFrees = false
        lifecycle.oneRun { }

        waitOutTheClock()
        assertTrue(tick())

        assertTrue(owns)
        assertNull("a failed release was recorded as a success", lifecycle.lastReleaseReason)
        assertTrue("the watchdog gave up on a resident model", lifecycle.idleUnloadScheduled)

        // Next time round it works, and the reason is recorded then.
        unloadFrees = true
        waitOutTheClock()
        assertTrue(tick())
        assertFalse(owns)
        assertEquals(AiReleaseReason.IdleTimeout, lifecycle.lastReleaseReason)
    }

    // ------------------------------------------------------------- the edges

    @Test
    fun `loading arms the clock on its own`() {
        // Nothing has run yet. A load followed by a failure that never reaches
        // a run must not leave the model resident forever.
        load()
        assertTrue(lifecycle.idleUnloadScheduled)

        waitOutTheClock()
        assertTrue(tick())
        assertFalse(owns)
    }

    @Test
    fun `closing the screen starts the clock rather than freeing anything`() {
        load()
        lifecycle.screenClosed()

        assertTrue(lifecycle.idleUnloadScheduled)
        assertEquals("leaving a screen paid for a cold reload", 0, unloadCalls)
    }

    @Test
    fun `no model means no pointless clock`() {
        // Arming a two-minute wait to free a model that is already gone is a
        // status line that says an unload is coming when none is.
        owns = false
        lifecycle.oneRun { }
        assertFalse(lifecycle.idleUnloadScheduled)
        assertNull(lifecycle.secondsUntilUnload)

        lifecycle.screenClosed()
        assertFalse(lifecycle.idleUnloadScheduled)
    }

    @Test
    fun `the countdown is reported only while something is armed`() {
        load()
        lifecycle.oneRun { }

        assertEquals(AiLifecycle.IdleTimeoutMs / 1000, lifecycle.secondsUntilUnload)

        clock += AiLifecycle.IdleTimeoutMs / 2
        assertEquals(AiLifecycle.IdleTimeoutMs / 2000, lifecycle.secondsUntilUnload)
    }

    // ---------------------------------------------------------- the benchmark

    @Test
    fun `the benchmark stays warm between cases and arms after the last one`() {
        // The sequence the runner performs: release for a cold start, load, six
        // cases. The model must not be freed between cases — that would make
        // every case a cold load and the numbers meaningless — and must have a
        // clock on it when the suite ends.
        owns = true
        assertTrue(runBlocking { lifecycle.release(AiReleaseReason.BenchmarkReset) })
        assertFalse(owns)
        assertEquals(AiReleaseReason.BenchmarkReset, lifecycle.lastReleaseReason)

        load()
        repeat(6) { case ->
            lifecycle.oneRun { "case $case" }
            // Armed, but never ticked: the cases are seconds apart and two
            // minutes is the timeout.
            assertTrue(lifecycle.idleUnloadScheduled)
        }

        assertEquals("the model was reloaded during the suite", 1, unloadsCompleted)
        assertTrue(owns)

        // And the suite does not leave 1.8 GB behind.
        assertTrue(lifecycle.idleUnloadScheduled)
        waitOutTheClock()
        assertTrue(tick())
        assertFalse(owns)
        assertEquals(
            listOf(AiReleaseReason.BenchmarkReset, AiReleaseReason.IdleTimeout),
            reasons,
        )
    }

    @Test
    fun `a benchmark case that fails still leaves a clock running`() {
        // The real last case was a rewrite the validator rejected. That took an
        // early return, so nothing armed the clock and the model sat resident.
        load()
        repeat(5) { lifecycle.oneRun { } }

        try {
            lifecycle.oneRun<Unit> { throw IllegalStateException("validation-failed") }
        } catch (e: IllegalStateException) {
            // Expected.
        }

        assertTrue("a failed final case left the model pinned", lifecycle.idleUnloadScheduled)
        waitOutTheClock()
        assertTrue(tick())
        assertFalse(owns)
    }
}
