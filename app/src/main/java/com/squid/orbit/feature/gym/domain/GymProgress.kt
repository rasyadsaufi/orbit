package com.squid.orbit.feature.gym.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.gym.data.TrackingType
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Weeks, streaks and statistics.
 *
 * ## The week is local, and it is the user's week
 *
 * Every window here is built from [LocalDate] in the **device's own time zone**,
 * and starts on the day chosen in Gym Settings — Monday by default. A UTC week is
 * wrong for anyone who is not on UTC: an evening session in UTC+8 falls on the
 * following UTC day, so a Sunday-night workout would land in next week and the
 * bar chart would disagree with the user's own memory of their week.
 *
 * `firstDayOfWeek` follows `java.time.DayOfWeek.value`: 1 = Monday … 7 = Sunday.
 */

const val DaysPerWeek = 7

/** An inclusive span of days. Every chart and total in this file is built on one. */
@Immutable
data class DayWindow(val start: LocalDate, val endInclusive: LocalDate) {
    val days: Int
        get() = (endInclusive.toEpochDay() - start.toEpochDay() + 1).coerceAtLeast(1L).toInt()

    fun contains(date: LocalDate): Boolean = !date.isBefore(start) && !date.isAfter(endInclusive)

    fun dates(): List<LocalDate> = (0 until days).map { start.plusDays(it.toLong()) }
}

/** The first day of the week [date] falls in, honouring [firstDayOfWeek]. */
fun weekStartOf(date: LocalDate, firstDayOfWeek: Int = DayOfWeek.MONDAY.value): LocalDate {
    val first = normaliseFirstDay(firstDayOfWeek)
    val shift = (date.dayOfWeek.value - first + DaysPerWeek) % DaysPerWeek
    return date.minusDays(shift.toLong())
}

/**
 * The week [offset] weeks from the one containing [today]: 0 is this week, −1 is
 * last week, +1 is next week. Gym home's Previous / Next buttons move this integer
 * and nothing else, so the chart can never drift out of step with its label.
 */
fun weekWindow(
    offset: Int = 0,
    firstDayOfWeek: Int = DayOfWeek.MONDAY.value,
    today: LocalDate = LocalDate.now(),
): DayWindow {
    val start = weekStartOf(today, firstDayOfWeek).plusWeeks(offset.toLong())
    return DayWindow(start, start.plusDays((DaysPerWeek - 1).toLong()))
}

private fun normaliseFirstDay(value: Int): Int =
    if (value in 1..7) value else DayOfWeek.MONDAY.value

// ------------------------------------------------------------ daily volume

/** One bar: what was lifted on one calendar day. */
@Immutable
data class DayVolume(
    val date: LocalDate,
    val volumeGramReps: Long,
    val sessionCount: Int,
    val completedSets: Int,
)

/**
 * A week of bars plus its totals.
 *
 * [days] always has exactly seven entries, including the empty ones, because a
 * bar chart that silently omits rest days is a chart you cannot read.
 */
@Immutable
data class WeekVolume(
    val window: DayWindow,
    val days: List<DayVolume>,
) {
    val totalGramReps: Long get() = days.sumOf { it.volumeGramReps }
    val sessionCount: Int get() = days.sumOf { it.sessionCount }
    val completedSets: Int get() = days.sumOf { it.completedSets }
    val peakGramReps: Long get() = days.maxOfOrNull { it.volumeGramReps } ?: 0L
    val hasWork: Boolean get() = totalGramReps > 0L || sessionCount > 0
}

/**
 * Volume per day across [window], from finished sessions only.
 *
 * An unfinished session is still being written; counting it would make the bar
 * grow while the user is standing at the rack, and then jump when a set is
 * unticked. The workout screen shows its own live total instead.
 */
fun dailyVolume(sessions: List<SessionDetail>, window: DayWindow): List<DayVolume> {
    val grouped = sessions.finished()
        .filter { window.contains(it.startedAt.toLocalDate()) }
        .groupBy { it.startedAt.toLocalDate() }
    return window.dates().map { date ->
        val onDay = grouped[date].orEmpty()
        DayVolume(
            date = date,
            volumeGramReps = onDay.sumOf { it.volumeGramReps },
            sessionCount = onDay.size,
            completedSets = onDay.sumOf { it.completedSetCount },
        )
    }
}

fun weekVolume(
    sessions: List<SessionDetail>,
    offset: Int = 0,
    firstDayOfWeek: Int = DayOfWeek.MONDAY.value,
    today: LocalDate = LocalDate.now(),
): WeekVolume {
    val window = weekWindow(offset, firstDayOfWeek, today)
    return WeekVolume(window, dailyVolume(sessions, window))
}

/** The last [weeks] weeks, oldest first — the statistics screen's volume trend. */
fun recentWeeks(
    sessions: List<SessionDetail>,
    weeks: Int = 8,
    firstDayOfWeek: Int = DayOfWeek.MONDAY.value,
    today: LocalDate = LocalDate.now(),
): List<WeekVolume> {
    val count = weeks.coerceAtLeast(1)
    return (count - 1 downTo 0).map { back ->
        weekVolume(sessions, -back, firstDayOfWeek, today)
    }
}

// -------------------------------------------------------- program frequency

/** How often one program was trained inside a window. */
@Immutable
data class ProgramFrequency(
    val programId: Long?,
    val name: String,
    val sessionCount: Int,
    val volumeGramReps: Long,
    /** Share of the window's sessions, 0f–1f. */
    val share: Float,
)

/**
 * Which programs the last [days] days actually consisted of, most-trained first.
 *
 * Grouped by the session's **name snapshot** rather than by its program id, so a
 * program that was deleted still shows what it contributed instead of collapsing
 * into an anonymous bucket. Free workouts — no program at all — group together
 * under their own label rather than being dropped.
 */
fun programFrequency(
    sessions: List<SessionDetail>,
    days: Int = 28,
    today: LocalDate = LocalDate.now(),
): List<ProgramFrequency> {
    val window = DayWindow(today.minusDays((days - 1).coerceAtLeast(0).toLong()), today)
    val inWindow = sessions.finished().filter { window.contains(it.startedAt.toLocalDate()) }
    if (inWindow.isEmpty()) return emptyList()

    val grouped = inWindow.groupBy { detail ->
        detail.session.programName.ifBlank { FreeWorkoutLabel }
    }
    val total = inWindow.size.toFloat()
    return grouped.map { (name, group) ->
        ProgramFrequency(
            programId = group.firstNotNullOfOrNull { it.session.programId },
            name = name,
            sessionCount = group.size,
            volumeGramReps = group.sumOf { it.volumeGramReps },
            share = group.size / total,
        )
    }.sortedWith(compareByDescending<ProgramFrequency> { it.sessionCount }.thenBy { it.name })
}

/** What a session with no program is called, everywhere. */
const val FreeWorkoutLabel = "Free workout"

// --------------------------------------------------------- exercise progress

/** One session's best effort on one exercise. */
@Immutable
data class ExerciseProgressPoint(
    val sessionId: Long,
    val date: LocalDate,
    val performedAt: Long,
    val heaviestGrams: Long,
    val bestOneRepMaxGrams: Long,
    val volumeGramReps: Long,
    val completedSets: Int,
    val totalReps: Int,
    /** Longest hold in the session, for a time-based movement. */
    val longestDurationSeconds: Int = 0,
    /** Best single set, for a reps-based movement. */
    val bestSetReps: Int = 0,
    val totalDistanceMetres: Int = 0,
)

/**
 * The series behind an exercise's progress chart, oldest first.
 *
 * Carries the [trackingType] so the chart plots the right quantity: an estimated
 * one-rep max is a strength curve and means nothing for a plank, whose curve is
 * its longest hold.
 */
@Immutable
data class ExerciseProgress(
    val key: String,
    val name: String,
    val trackingType: TrackingType = TrackingType.WEIGHT_REPS,
    val points: List<ExerciseProgressPoint>,
) {
    /** Peak of whatever this movement is measured in, for the headline figure. */
    val peakDurationSeconds: Int get() = points.maxOfOrNull { it.longestDurationSeconds } ?: 0
    val peakSetReps: Int get() = points.maxOfOrNull { it.bestSetReps } ?: 0
    val peakDistanceMetres: Int get() = points.maxOfOrNull { it.totalDistanceMetres } ?: 0

    val hasData: Boolean get() = points.isNotEmpty()
    val latest: ExerciseProgressPoint? get() = points.lastOrNull()
    val peakOneRepMaxGrams: Long get() = points.maxOfOrNull { it.bestOneRepMaxGrams } ?: 0L
    val peakHeaviestGrams: Long get() = points.maxOfOrNull { it.heaviestGrams } ?: 0L
    val peakVolumeGramReps: Long get() = points.maxOfOrNull { it.volumeGramReps } ?: 0L

    /**
     * Change in estimated 1RM from the first point to the last, in grams.
     * Null when there is only one point — a single session is not a trend.
     */
    val oneRepMaxDeltaGrams: Long?
        get() {
            if (points.size < 2) return null
            return points.last().bestOneRepMaxGrams - points.first().bestOneRepMaxGrams
        }
}

/**
 * Everything logged for one exercise, one point per session, oldest first.
 *
 * Sessions where the exercise was present but nothing was completed are skipped:
 * a zero on a strength chart reads as "I got weaker", and that is not what
 * happened.
 */
fun exerciseProgress(
    sessions: List<SessionDetail>,
    key: String,
    fallbackName: String = "",
): ExerciseProgress {
    val points = mutableListOf<ExerciseProgressPoint>()
    var name = fallbackName
    var type = TrackingType.WEIGHT_REPS
    for (detail in sessions.finished().sortedBy { it.startedAt }) {
        val logged = detail.exercises.firstOrNull { it.key() == key } ?: continue
        if (logged.isUnworked) continue
        if (name.isEmpty()) name = logged.name
        // Sorted oldest-first, so this ends up holding the most recent type the
        // movement was performed under — which is what the chart should plot.
        type = logged.trackingType
        points += ExerciseProgressPoint(
            sessionId = detail.id,
            date = detail.startedAt.toLocalDate(),
            performedAt = detail.startedAt,
            heaviestGrams = logged.heaviestGrams,
            bestOneRepMaxGrams = logged.bestOneRepMaxGrams,
            volumeGramReps = logged.volumeGramReps,
            completedSets = logged.completedSets.size,
            totalReps = logged.totalReps,
            longestDurationSeconds = logged.longestDurationSeconds,
            bestSetReps = logged.bestSetReps,
            totalDistanceMetres = logged.totalDistanceMetres,
        )
    }
    return ExerciseProgress(key = key, name = name, trackingType = type, points = points)
}

// ------------------------------------------------------------- headline stats

/** The numbers across the top of the statistics screen. */
@Immutable
data class GymHeadline(
    val sessionsThisWeek: Int,
    val volumeThisWeekGramReps: Long,
    val sessionsAllTime: Int,
    val volumeAllTimeGramReps: Long,
    val setsAllTime: Int,
    val currentStreakWeeks: Int,
)

fun gymHeadline(
    sessions: List<SessionDetail>,
    firstDayOfWeek: Int = DayOfWeek.MONDAY.value,
    today: LocalDate = LocalDate.now(),
): GymHeadline {
    val done = sessions.finished()
    val thisWeek = weekVolume(done, 0, firstDayOfWeek, today)
    return GymHeadline(
        sessionsThisWeek = thisWeek.sessionCount,
        volumeThisWeekGramReps = thisWeek.totalGramReps,
        sessionsAllTime = done.size,
        volumeAllTimeGramReps = done.sumOf { it.volumeGramReps },
        setsAllTime = done.sumOf { it.completedSetCount },
        currentStreakWeeks = streakWeeks(done, firstDayOfWeek, today),
    )
}

/**
 * Consecutive weeks with at least one finished session, counting back from the
 * current week.
 *
 * The current week is allowed to be empty without breaking the streak — it is
 * Monday morning for somebody. The count then starts at last week, so a streak is
 * never reported as broken before the week has had a chance to happen.
 */
fun streakWeeks(
    sessions: List<SessionDetail>,
    firstDayOfWeek: Int = DayOfWeek.MONDAY.value,
    today: LocalDate = LocalDate.now(),
): Int {
    val trained = sessions.finished()
        .map { weekStartOf(it.startedAt.toLocalDate(), firstDayOfWeek) }
        .toHashSet()
    if (trained.isEmpty()) return 0

    val thisWeek = weekStartOf(today, firstDayOfWeek)
    var cursor = if (trained.contains(thisWeek)) thisWeek else thisWeek.minusWeeks(1)
    var count = 0
    while (trained.contains(cursor)) {
        count++
        cursor = cursor.minusWeeks(1)
    }
    return count
}
