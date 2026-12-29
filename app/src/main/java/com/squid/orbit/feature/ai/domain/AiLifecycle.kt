package com.squid.orbit.feature.ai.domain

/**
 * When a loaded model should be let go of.
 *
 * ## The defect this replaces
 *
 * `AiViewModel.onCleared()` released the model with
 * `viewModelScope.launch { repo.release() }`. `viewModelScope` is cancelled
 * *before* `onCleared` runs, so that coroutine never executed and the model was
 * never unloaded by anything. The emulator baseline said so from the outside:
 * 1,912 MB of PSS and `model resident afterwards: yes`, with Orbit sitting on
 * Home.
 *
 * ## Why a timeout rather than unloading on leaving the screen
 *
 * Because the two ways into this feature are seconds apart in practice. Someone
 * reads the Offline AI screen, goes back, opens a note and taps Summarise;
 * unloading on the way out would charge them a full cold load for that, and a
 * cold load is the single most expensive thing in the whole pipeline. So
 * leaving a screen starts a clock instead of freeing anything, and a second
 * request inside the window costs nothing.
 *
 * ## The rule, as a value
 *
 * Pure, so the thing worth getting right — *never unload during a generation* —
 * is a unit test rather than a race somebody has to reproduce on a phone.
 */
/**
 * Which build's lifecycle this is, shown on the lifecycle card.
 *
 * Here because a device report that says "no idle unload scheduled" is only
 * worth reading if it is known which version produced it. A previous round was
 * analysed for an hour against a build that had never been installed, so the
 * card names itself. Bumped when the ownership changes, not when a number does.
 */
const val LifecycleOwner: String = "AiModelLifecycle-2026-10-06"

/** Why the model was last let go of. Diagnostics only. */
enum class AiReleaseReason(val label: String) {
    /** The benchmark asked for a cold start. */
    BenchmarkReset("benchmark reset"),

    /** Nothing asked anything for [AiLifecycle.IdleTimeoutMs]. */
    IdleTimeout("idle timeout"),

    /** Orbit left the foreground, or Android asked for memory back. */
    UiHiddenOrTrim("ui hidden / trim memory"),

    /** The runtime was shut down. */
    Shutdown("shutdown"),

    /** Something asked directly. */
    Requested("requested"),
}

/**
 * What the model is doing right now, for a status line.
 *
 * Readable without running anything: asking "is the model still in memory"
 * by starting a generation would load it again and answer its own question
 * wrongly.
 */
data class AiLifecycleStatus(
    val resident: Boolean,
    /** Whether an idle unload is armed. */
    val idleUnloadScheduled: Boolean,
    /** Seconds until that unload, or null when nothing is scheduled. */
    val secondsUntilUnload: Long?,
    val lastReleaseReason: AiReleaseReason?,
    val busy: Boolean,
    /**
     * The runtime's own list of what it still owns.
     *
     * Verbatim and opaque: this is the native side's account of itself, and a
     * layer that summarised it could be wrong in exactly the way that hides a
     * leak.
     */
    val nativeOwnership: String = "",
    /**
     * How many AI operations are in flight.
     *
     * On the card because it is the thing that decides whether an unload may
     * happen at all, and because a stuck count is the one way the new
     * begin/`finally`/end pairing could fail: a non-zero figure with nothing
     * running would mean an `endRun` was missed, and the model would never be
     * freed.
     */
    val requestsInFlight: Int = 0,
)

object AiLifecycle {

    /**
     * How long a model stays in memory with nothing asking it anything.
     *
     * Two minutes is a guess with a reason: long enough to cover going back,
     * opening a note and tapping an action, short enough that a gigabyte does
     * not sit behind Home while somebody reads their budget. It is not tuned to
     * a device and nothing about it is ARM- or x86-specific.
     */
    const val IdleTimeoutMs: Long = 120_000L

    /**
     * Whether the model should be released now.
     *
     * [busy] is the whole safety property. A generation can legitimately run
     * for minutes on a slow device, and that time looks exactly like idleness
     * from the outside — nothing calls in while the model is working. Freeing
     * the context underneath a running `llama_decode` is not a slow path, it is
     * a crash, so a busy engine always defers and the clock restarts when the
     * run ends.
     */
    fun shouldRelease(
        lastUsedAtMs: Long,
        nowMs: Long,
        busy: Boolean,
        timeoutMs: Long = IdleTimeoutMs,
    ): Boolean {
        if (busy) return false
        if (lastUsedAtMs <= 0L) return false
        return nowMs - lastUsedAtMs >= timeoutMs
    }

    /**
     * Whether a trim-memory level means Orbit should give the model back.
     *
     * [uiHidden] and above means the app is no longer on screen, which for a
     * feature nobody can be using is reason enough. The levels above it are
     * Android saying it is short of memory, where a gigabyte held by a
     * background app is the first thing that should go.
     *
     * Levels are passed in as plain ints rather than read from
     * `ComponentCallbacks2` so this stays testable without a framework.
     */
    fun shouldReleaseOnTrim(level: Int, uiHidden: Int): Boolean = level >= uiHidden

    /**
     * Whether the idle clock should be armed now that a request has finished.
     *
     * Two conditions, both necessary. **Nothing else running**, because two
     * overlapping requests each finish once and the first one to finish must
     * not arm a clock the second is still working under. And **the runtime
     * still owns a model**, because arming a release for a model that is
     * already gone schedules a two-minute wait to free nothing.
     */
    fun shouldArmIdleRelease(activeRuns: Int, ownsModel: Boolean): Boolean =
        activeRuns <= 0 && ownsModel

    /**
     * Whether the idle watchdog's work is done.
     *
     * Only when the model is actually gone. The first version returned as soon
     * as it had *called* release, so a release that freed nothing left the
     * model resident with no clock running and nothing scheduled to try again —
     * which is the state the benchmark left the device in: resident, idle, and
     * waiting for something that was never going to happen.
     */
    fun watchdogIsDone(ownsModelAfterRelease: Boolean): Boolean = !ownsModelAfterRelease

    /**
     * How long until the idle unload, in seconds.
     *
     * Null when nothing is loaded. Never negative: a deadline in the past means
     * the unload is due, which reads as zero rather than as a count upwards.
     */
    fun secondsUntilRelease(
        lastUsedAtMs: Long,
        nowMs: Long,
        timeoutMs: Long = IdleTimeoutMs,
    ): Long? {
        if (lastUsedAtMs <= 0L) return null
        val remaining = lastUsedAtMs + timeoutMs - nowMs
        return (remaining / 1000).coerceAtLeast(0L)
    }
}
