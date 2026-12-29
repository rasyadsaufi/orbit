package com.squid.orbit.feature.ai.domain

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Owns when a loaded model is let go of.
 *
 * ## Why this is a class and not four lines in the repository
 *
 * Because the four lines were wrong three times in a row, and each time the
 * symptom was a gigabyte of resident memory that nothing was ever going to
 * free. The versions, in order:
 *
 * 1. `AiViewModel.onCleared()` did `viewModelScope.launch { repo.release() }`.
 *    That scope is cancelled *before* `onCleared` runs, so the coroutine never
 *    started. Nothing ever unloaded the model.
 * 2. A `touch()` call at the end of each operation armed the clock. Operations
 *    with early returns — a refused input, no runtime, no model loaded, an
 *    engine failure — did not reach it, so a rejected transform left the model
 *    resident with no clock on it.
 * 3. The idle watchdog called `release()`, and `release()` began by cancelling
 *    `idleJob` — **the job the watchdog was running on**. `engine.unload()`
 *    suspends onto the llama dispatcher, so it threw `CancellationException`
 *    before freeing anything, and every line after it was skipped. The model
 *    stayed mapped, no reason was recorded, and the job was dead: resident,
 *    idle, no timer, forever.
 *
 * All three are the same mistake — the lifecycle living in whatever code
 * happened to be nearby — so it lives here instead, with the awkward parts
 * ([scope], [now], [sleep], [freeModel]) injected so that each of those three
 * failures is a unit test rather than something to reproduce on a phone.
 *
 * ## The contract
 *
 * Begin, `finally`, end. [beginRun] marks the model busy and cancels any
 * pending release; [endRun] marks it free and schedules one. The caller wraps
 * every operation so success, validation rejection, timeout, cancellation and
 * engine failure all leave through the same door, and the door is what arms the
 * clock.
 *
 * Nothing is freed while [busy]. A generation can legitimately run for minutes
 * on a slow device and that looks exactly like idleness from out here; freeing
 * the context underneath a running `llama_decode` is not a slow path, it is a
 * crash.
 *
 * @param ownsModel whether the runtime currently holds a model. Asked, never
 *   inferred: it is the only thing that can tell a release that freed a
 *   gigabyte from one that freed nothing.
 * @param isGenerating whether the engine is mid-generation, for the cases where
 *   a generation is running that this object did not start.
 * @param sleep how the idle wait is performed. Injected only so tests can
 *   control it; production passes `delay`.
 * @param freeModel frees the model and reports whether it is actually gone.
 *   Returning `false` means the release failed, which must leave the clock
 *   running rather than being recorded as a success.
 */
class AiModelLifecycle(
    private val scope: CoroutineScope,
    private val ownsModel: () -> Boolean,
    private val freeModel: suspend (AiReleaseReason) -> Boolean,
    private val isGenerating: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
    private val timeoutMs: Long = AiLifecycle.IdleTimeoutMs,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {

    /**
     * How many operations are in flight.
     *
     * Atomic because one can start on the main dispatcher while another
     * finishes on the llama one, and because the question it answers — "is
     * anything using the model" — is wrong the moment it is read from two
     * threads without it.
     */
    private val activeRuns = AtomicInteger(0)

    @Volatile
    private var lastUsedAtMs: Long = 0L

    private var idleJob: Job? = null

    /** Why the model was last freed, or null if the last attempt failed. */
    @Volatile
    var lastReleaseReason: AiReleaseReason? = null
        private set

    /** How many operations are in flight. Diagnostics and tests. */
    val runsInFlight: Int get() = activeRuns.get()

    /** Whether anything is using the model right now. */
    val busy: Boolean get() = activeRuns.get() > 0 || isGenerating()

    /** Whether an idle release is armed. */
    val idleUnloadScheduled: Boolean get() = idleJob?.isActive == true

    /** Seconds until the armed release, or null when nothing is armed. */
    val secondsUntilUnload: Long?
        get() = if (idleUnloadScheduled) {
            AiLifecycle.secondsUntilRelease(lastUsedAtMs, now(), timeoutMs)
        } else {
            null
        }

    // --------------------------------------------------------------- the door

    /** An operation is starting. Nothing may free the model until it ends. */
    fun beginRun() {
        activeRuns.incrementAndGet()
        lastUsedAtMs = now()
        cancelIdleRelease()
    }

    /**
     * An operation has ended, however it ended.
     *
     * Called from a `finally`, so a rejection, a timeout, a cancellation and an
     * engine failure all arm the clock exactly as a success does.
     */
    fun endRun() {
        activeRuns.decrementAndGet()
        armIdleReleaseIfFree()
    }

    /**
     * A model has just been loaded.
     *
     * Loading counts as using it. Without this, anything that loaded the model
     * and then failed before reaching an operation — a benchmark that threw, a
     * screen that was closed mid-load — left it resident with no clock on it.
     */
    fun loaded() = armIdleReleaseIfFree()

    /**
     * A screen that uses the model has gone away.
     *
     * Starts the clock rather than freeing anything: going back and
     * immediately opening a note must not pay for a cold load.
     */
    fun screenClosed() = armIdleReleaseIfFree()

    // ------------------------------------------------------------- the clock

    private fun armIdleReleaseIfFree() {
        lastUsedAtMs = now()
        if (AiLifecycle.shouldArmIdleRelease(activeRuns.get(), ownsModel())) arm()
    }

    private fun arm() {
        idleJob?.cancel()
        idleJob = scope.launch {
            while (isActive) {
                sleep(timeoutMs)
                if (!AiLifecycle.shouldRelease(lastUsedAtMs, now(), busy, timeoutMs)) continue

                // Deliberately not release(): that cancels the pending idle job,
                // which from in here is this coroutine. See failure 3 above.
                val freed = freeModel(AiReleaseReason.IdleTimeout)
                record(AiReleaseReason.IdleTimeout, freed)

                // Asked again rather than trusted: whether to stop watching is
                // the one decision that must not rest on the same answer that
                // could be wrong.
                if (AiLifecycle.watchdogIsDone(ownsModel())) return@launch

                // Freed nothing. Go round again rather than abandoning a
                // gigabyte with no clock on it.
                lastUsedAtMs = now()
            }
        }
    }

    /** Stands down a pending release. Safe to call when none is armed. */
    fun cancelIdleRelease() {
        idleJob?.cancel()
        idleJob = null
    }

    // ------------------------------------------------------------- releasing

    /**
     * Frees the model now, if nothing is using it.
     *
     * Returns whether it is gone. A busy engine defers instead: [endRun] will
     * arm the clock when the work finishes, so the request is honoured a
     * couple of minutes later rather than by crashing a live `llama_decode`.
     */
    suspend fun release(reason: AiReleaseReason = AiReleaseReason.Requested): Boolean {
        cancelIdleRelease()
        if (busy) {
            armIdleReleaseIfFree()
            return false
        }
        val freed = freeModel(reason)
        record(reason, freed)
        return freed
    }

    private fun record(reason: AiReleaseReason, freed: Boolean) {
        if (!freed) {
            // Saying a release succeeded when the model is still mapped is how
            // a lifecycle bug becomes invisible. The clock stays where it is.
            lastReleaseReason = null
            return
        }
        lastUsedAtMs = 0L
        lastReleaseReason = reason
    }
}

/**
 * The one door every AI operation leaves through.
 *
 * Begin, `finally`, end. A success, a validator rejection, a timeout, an engine
 * failure and a cancellation all unwind through the same `finally`, so the
 * clock is armed by the shape of the code rather than by each call site
 * remembering to arm it.
 *
 * ## Why `inline`
 *
 * Load-bearing, not an optimisation. The bodies this wraps are full of early
 * returns — a refused prompt, no runtime, a rejected rewrite — and those are
 * exactly the paths that used to skip the clock. `inline` keeps
 * `return AiRunOutcome.Unavailable` legal and meaning what it says: leave the
 * enclosing function, through this `finally`. A non-inline version would force
 * every one of them to be rewritten as a labelled return, and a missed one
 * would quietly return from the lambda instead — which is the class of mistake
 * this wrapper exists to make impossible.
 *
 * Not `suspend`, so the block inherits whatever context the call site has: a
 * suspending body works in a suspending caller, and this is testable without
 * one.
 */
inline fun <T> AiModelLifecycle.oneRun(block: () -> T): T {
    beginRun()
    try {
        return block()
    } finally {
        endRun()
    }
}
