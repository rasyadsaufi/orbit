package com.squid.orbit.feature.gym.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.gym.data.WorkoutRest

/** The countdown is derived from a monotonic deadline and the UI only repaints it. */
@Immutable
data class RestState(
    /** Monotonic elapsed-time millis when the rest ends. Null when no timer is running. */
    val endsAtMillis: Long? = null,
    /** How long the interval was started at, for the progress ring. */
    val totalSeconds: Int = 0,
    /** The set the timer was started from, so the UI can point at it. */
    val fromSetId: Long? = null,
    /** True when the user asked for this timer rather than a completed set. */
    val manual: Boolean = false,
) {
    val isRunning: Boolean get() = endsAtMillis != null
}

/** Ignore stale, expired or out-of-range data from another boot or a backup. */
fun WorkoutRest.recover(bootKey: String, nowMillis: Long): RestState? {
    if (this.bootKey != bootKey || totalSeconds < MinRestSeconds) return null
    if (endsAtMillis <= nowMillis || endsAtMillis - nowMillis > MaxRestSeconds * 1_000L) return null
    return RestState(endsAtMillis, totalSeconds, fromSetId, manual = fromSetId == null)
}

fun RestState.toWorkoutRest(bootKey: String): WorkoutRest? =
    endsAtMillis?.let { WorkoutRest(bootKey, it, totalSeconds, fromSetId) }

/** The lowest a rest interval can be adjusted to. Zero would just be "skip". */
const val MinRestSeconds = 5

/**
 * The ceiling, everywhere: five minutes.
 *
 * Applied to the configured default, to a program line's override, and to the
 * live timer's remaining time. Not because a longer rest is wrong — a heavy
 * triple deserves more — but because every way of *entering* one here is a
 * stepper or a chip, and the failure mode of an unbounded stepper is a fat finger
 * producing a fifty-minute timer that looks broken. One constant, so the three
 * places cannot disagree about what the limit is.
 */
const val MaxRestSeconds = 5 * 60

/** The step the ± buttons move by. */
const val RestStepSeconds = 15

/** The bigger jump, for when fifteen seconds at a time is tedious. */
const val RestJumpSeconds = 60

/**
 * The quick picks in the rest sheet and the program editor, in seconds.
 *
 * Chosen to cover the ordinary spread — a curl, a press, a heavy squat — without
 * turning the sheet into a number pad. Anything between them is reachable with
 * the ± controls next to them.
 */
val RestPresets: List<Int> = listOf(30, 45, 60, 90, 120, 180, MaxRestSeconds)

/** Brings any rest figure inside the module's limits. */
fun clampRestSeconds(seconds: Int): Int = seconds.coerceIn(MinRestSeconds, MaxRestSeconds)

/**
 * Seconds left, floored at zero. Null when no timer is running.
 *
 * Rounds *up* — with 1,400 ms to go a person reading "1" then hearing the chime
 * makes sense; reading "0" for a second and a half does not.
 */
fun restRemainingSeconds(state: RestState, nowMillis: Long): Int? {
    val endsAt = state.endsAtMillis ?: return null
    val remaining = endsAt - nowMillis
    if (remaining <= 0L) return 0
    return ((remaining + 999L) / 1_000L).toInt()
}

/** How much of the interval has elapsed, 0f–1f, for a progress ring. */
fun restProgress(state: RestState, nowMillis: Long): Float {
    val remaining = restRemainingSeconds(state, nowMillis) ?: return 0f
    if (state.totalSeconds <= 0) return 1f
    val done = state.totalSeconds - remaining
    return (done.toFloat() / state.totalSeconds).coerceIn(0f, 1f)
}

/** Starts an interval of [seconds] from [nowMillis], clamped to the limits. */
fun startRest(
    seconds: Int,
    nowMillis: Long,
    fromSetId: Long? = null,
    manual: Boolean = false,
): RestState {
    val total = clampRestSeconds(seconds)
    return RestState(
        endsAtMillis = nowMillis + total * 1_000L,
        totalSeconds = total,
        fromSetId = fromSetId,
        manual = manual,
    )
}

/**
 * Adds or removes time mid-rest.
 *
 * Both the end instant and the total move, so the progress ring stays truthful
 * after an adjustment instead of jumping. The result is clamped on both sides:
 * never below [MinRestSeconds], so "+15" then "−15 ×4" cannot silently end the
 * rest, and never above [MaxRestSeconds], so holding *+1 min* cannot walk the
 * timer past the ceiling a tap at a time. Nothing about the exercise or the
 * program changes — this is the one-off override, and it lives and dies with
 * this interval.
 */
fun adjustRest(state: RestState, deltaSeconds: Int, nowMillis: Long): RestState {
    val endsAt = state.endsAtMillis ?: return state
    val remaining = restRemainingSeconds(state, nowMillis) ?: return state
    if (remaining <= 0) return state
    val newRemaining = clampRestSeconds(remaining + deltaSeconds)
    val applied = newRemaining - remaining
    if (applied == 0) return state
    return state.copy(
        endsAtMillis = endsAt + applied * 1_000L,
        totalSeconds = (state.totalSeconds + applied).coerceAtLeast(MinRestSeconds),
    )
}

/** Whether there is any room left to add time. Drives the `+` buttons' enabled state. */
fun canExtendRest(state: RestState, nowMillis: Long): Boolean {
    val remaining = restRemainingSeconds(state, nowMillis) ?: return false
    return remaining in 1 until MaxRestSeconds
}

/**
 * Levels 2 → 1 of the hierarchy: the exercise's own rest, or the module default.
 *
 * Zero on a program line means "no opinion", not "no rest", which is why the
 * default is a fallback rather than an override. A default of zero *is* a real
 * answer — rest timers off — and survives as zero rather than being clamped up to
 * the five-second floor, because the floor is about adjusting a running timer,
 * not about whether one starts.
 */
fun resolveRestSeconds(exerciseRestSeconds: Int, defaultRestSeconds: Int): Int {
    val chosen = if (exerciseRestSeconds > 0) exerciseRestSeconds else defaultRestSeconds
    if (chosen <= 0) return 0
    return clampRestSeconds(chosen)
}

/**
 * Whether ticking this set should start a timer by itself.
 *
 * Every condition is a way the old behaviour got it wrong:
 *
 * - **[completed] must be true.** Un-ticking a set is not the start of a rest.
 * - **[wasCompleted] must be false.** Re-ticking something already ticked — the
 *   toggle bouncing, a correction to a set from twenty minutes ago — restarts a
 *   rest the user is not taking.
 * - **not a warm-up.** Warm-ups are not the sets rest is for.
 * - **[autoRestEnabled].** The setting. When it is off nothing starts on its own,
 *   and the manual *Rest* action is unaffected — that one is the user asking.
 * - **a positive interval.** A resolved rest of zero means rest timers are off
 *   for this movement, so there is nothing to start.
 *
 * Editing a weight or a rep count does not come through here at all, and deleting
 * a set cannot: this is asked only by the completion toggle.
 */
fun shouldAutoStartRest(
    completed: Boolean,
    wasCompleted: Boolean,
    warmup: Boolean,
    autoRestEnabled: Boolean,
    resolvedRestSeconds: Int,
): Boolean = completed &&
    !wasCompleted &&
    !warmup &&
    autoRestEnabled &&
    resolvedRestSeconds > 0
