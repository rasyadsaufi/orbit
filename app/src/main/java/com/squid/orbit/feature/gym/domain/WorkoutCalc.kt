package com.squid.orbit.feature.gym.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WorkoutExercise
import com.squid.orbit.feature.gym.data.WorkoutSession
import com.squid.orbit.feature.gym.data.WorkoutSet
import kotlin.math.roundToLong

/**
 * Every derived number in the Gym module is defined here, once.
 *
 * Nothing in this file reads the database and nothing in it stores a result. Gym
 * home, a workout summary, the history list and the statistics screen all call the
 * same functions over the same rows, which is why they cannot disagree — the same
 * reason `MoneyCalc.kt` owns every balance in the Money module.
 *
 * ## The two counting rules
 *
 * 1. **Only completed sets count.** An unchecked set is a slot you created and did
 *    not do. It contributes nothing to volume, to rep counts, or to a record.
 * 2. **Warm-up sets never count toward volume or records.** They were performed,
 *    and they stay visible in the log, but a warm-up single at 40 kg is not a
 *    working set and folding it into weekly volume would quietly inflate it.
 *
 * Both live in [WorkoutSet.counts]. Nowhere else is allowed to re-decide them.
 *
 * ## The third rule: a set is read through its exercise's tracking type
 *
 * Volume, records and the previous-performance line all take a [TrackingType],
 * because what a set *contains* depends on what the movement is measured in. A
 * plank has no reps and no load; asking it for `weight × reps` produces a zero
 * that then gets summed into a weekly total as though it were training that
 * happened to weigh nothing. The type comes from [WorkoutExercise.trackingType] —
 * the snapshot on the log row, not the library — so history stays readable after
 * the exercise is retyped or deleted.
 */

/** A set counts toward volume and records only if it was done, and was work. */
fun WorkoutSet.counts(type: TrackingType): Boolean = completed && !warmup && canComplete(type)

/**
 * Volume for one set, in **gram-reps**, or zero where the idea does not apply.
 *
 * Reps are dimensionless, so this converts to kg or lb with the same factor as a
 * weight does — see [formatVolume]. Two ways of getting zero, and they mean
 * different things: a bodyweight set with nothing added *is* zero recorded load,
 * while a plank or a burpee is not weight-volume at all and is excluded by its
 * type rather than by arithmetic. Both come back 0L here; only the second would
 * have been a lie if the type were ignored.
 */
fun WorkoutSet.volumeGramReps(type: TrackingType): Long =
    if (counts(type) && type.countsWeightVolume) weightGrams * reps else 0L

/**
 * Epley's estimate of a one-rep max, in grams.
 *
 * `1RM ≈ w × (1 + reps / 30)`. Used for the progress chart because comparing
 * "80 kg × 5" with "85 kg × 3" by eye is guesswork. Deliberately capped at 12
 * reps — past that the formula stops describing strength and starts describing
 * endurance, so a 30-rep set returns its own weight rather than a fantasy number.
 */
fun estimatedOneRepMaxGrams(weightGrams: Long, reps: Int): Long = when {
    weightGrams <= 0L || reps <= 0 -> 0L
    reps == 1 -> weightGrams
    reps > 12 -> weightGrams
    else -> (weightGrams * (1.0 + reps / 30.0)).roundToLong()
}

/**
 * The same estimate for a set, but only where a one-rep max means anything.
 *
 * A bodyweight or duration set returns zero rather than reporting an added belt —
 * or nothing at all — as somebody's maximum.
 */
fun WorkoutSet.estimatedOneRepMaxGrams(type: TrackingType): Long =
    if (counts(type) && type.hasOneRepMax) estimatedOneRepMaxGrams(weightGrams, reps) else 0L

// ------------------------------------------------------------- aggregation

/**
 * One exercise inside one session, with its sets already attached.
 *
 * Assembled in Kotlin from the three observed lists rather than by a Room
 * `@Relation`, so the whole module keeps working from one snapshot of state and
 * every screen sees the same thing at the same moment.
 */
@Immutable
data class LoggedExercise(
    val entry: WorkoutExercise,
    val sets: List<WorkoutSet>,
) {
    val name: String get() = entry.exerciseName
    val id: Long get() = entry.id

    /** How this movement was measured on the day, from the log row's own snapshot. */
    val trackingType: TrackingType get() = entry.trackingType

    val completedSets: List<WorkoutSet> get() = sets.filter { it.counts(trackingType) }
    val volumeGramReps: Long get() = sets.sumOf { it.volumeGramReps(trackingType) }
    val heaviestGrams: Long
        get() = if (!trackingType.usesWeight) 0L else {
            completedSets.maxOfOrNull { it.weightGrams } ?: 0L
        }

    val totalReps: Int
        get() = if (!trackingType.usesReps) 0 else completedSets.sumOf { it.reps }

    val bestOneRepMaxGrams: Long
        get() = sets.maxOfOrNull { it.estimatedOneRepMaxGrams(trackingType) } ?: 0L

    /** The longest completed hold — a duration movement's equivalent of "heaviest". */
    val longestDurationSeconds: Int
        get() = if (!trackingType.usesDuration) 0 else {
            completedSets.maxOfOrNull { it.durationSeconds } ?: 0
        }

    /** Total time under tension across the exercise, for a time-based movement. */
    val totalDurationSeconds: Int
        get() = if (!trackingType.usesDuration) 0 else completedSets.sumOf { it.durationSeconds }

    /** The most reps in any single set — a reps-only movement's record. */
    val bestSetReps: Int
        get() = if (!trackingType.usesReps) 0 else completedSets.maxOfOrNull { it.reps } ?: 0

    val totalDistanceMetres: Int
        get() = if (!trackingType.usesDistance) 0 else completedSets.sumOf { it.distanceMetres }

    /** True when nothing in this exercise was actually done. */
    val isUnworked: Boolean get() = completedSets.isEmpty()

    /**
     * The target hint under the exercise name, in the movement's own terms.
     *
     * A time-based movement reads its target from [WorkoutExercise.targetDurationSeconds]
     * and never from the rep range — which is exactly the bug that put "Target 1
     * reps" under Plank.
     */
    val targetLabel: String?
        get() = if (trackingType.targetIsDuration) {
            entry.targetDurationSeconds.takeIf { it > 0 }?.let { formatSetDuration(it) }
        } else {
            repRangeLabel
        }

    /** The rep-range hint, or null when the exercise carries no target. */
    val repRangeLabel: String?
        get() = when {
            !trackingType.usesReps -> null
            entry.repRangeMin <= 0 && entry.repRangeMax <= 0 -> null
            entry.repRangeMin == entry.repRangeMax -> "${entry.repRangeMin} reps"
            entry.repRangeMin <= 0 -> "≤ ${entry.repRangeMax} reps"
            entry.repRangeMax <= 0 -> "${entry.repRangeMin}+ reps"
            else -> "${entry.repRangeMin}–${entry.repRangeMax} reps"
        }
}

/** A whole session with everything under it. The unit every screen works in. */
@Immutable
data class SessionDetail(
    val session: WorkoutSession,
    val exercises: List<LoggedExercise>,
) {
    val id: Long get() = session.id
    val isActive: Boolean get() = session.isActive
    val startedAt: Long get() = session.startedAt

    val volumeGramReps: Long get() = exercises.sumOf { it.volumeGramReps }
    val completedSetCount: Int get() = exercises.sumOf { it.completedSets.size }
    val plannedSetCount: Int get() = exercises.sumOf { it.sets.size }
    val totalReps: Int get() = exercises.sumOf { it.totalReps }

    /** Exercises with at least one completed working set. */
    val workedExerciseCount: Int get() = exercises.count { !it.isUnworked }

    /** Wall-clock length, or null while the session is still running. */
    val durationMillis: Long?
        get() = session.finishedAt?.let { (it - session.startedAt).coerceAtLeast(0L) }

    /** Nothing was logged at all — used to offer "discard" rather than "finish". */
    val isEmpty: Boolean get() = completedSetCount == 0
}

fun SessionDetail.discardMessage(): String {
    val enteredDetails = session.notes.isNotBlank() ||
        exercises.any { exercise ->
            exercise.entry.note.isNotBlank() || exercise.sets.any { set ->
                set.completed || set.warmup || set.unloadedPractice || set.weightGrams != 0L ||
                    set.reps != 0 || set.durationSeconds != 0 || set.distanceMetres != 0
            }
        }
    return when {
        enteredDetails -> "This workout and its entered details, including any unfinished sets, will be deleted. This cannot be undone."
        exercises.isNotEmpty() -> "This workout and its exercise selections will be deleted. This cannot be undone."
        else -> "This workout will be deleted. This cannot be undone."
    }
}


/**
 * Stitches the three flat tables into sessions.
 *
 * Grouped once with hash maps rather than a nested `filter`, so a few thousand
 * sets stay linear rather than quadratic. Order is preserved from the queries:
 * sessions newest first, exercises and sets by position.
 */
fun buildSessions(
    sessions: List<WorkoutSession>,
    entries: List<WorkoutExercise>,
    sets: List<WorkoutSet>,
): List<SessionDetail> {
    val setsByEntry = sets.groupBy { it.workoutExerciseId }
    val entriesBySession = entries.groupBy { it.sessionId }
    return sessions.map { session ->
        SessionDetail(
            session = session,
            exercises = entriesBySession[session.id]
                ?.sortedBy { it.position }
                ?.map { entry ->
                    LoggedExercise(
                        entry = entry,
                        sets = setsByEntry[entry.id]?.sortedBy { it.position } ?: emptyList(),
                    )
                }
                ?: emptyList(),
        )
    }
}

/** Finished sessions only, newest first. History and every statistic use this. */
fun List<SessionDetail>.finished(): List<SessionDetail> =
    filter { !it.isActive }.sortedByDescending { it.startedAt }

/** The one running session, if any. The repository guarantees at most one. */
fun List<SessionDetail>.active(): SessionDetail? = firstOrNull { it.isActive }

// ------------------------------------------------------------ exercise keys

/**
 * How two log rows are decided to be "the same exercise".
 *
 * By id while the library row exists; by lower-cased name once it has been
 * deleted, so a history that outlived its exercise still groups together on the
 * progress screen instead of splintering into one series per session.
 */
fun exerciseKey(exerciseId: Long?, name: String): String =
    exerciseId?.let { "id:$it" } ?: "name:${name.trim().lowercase()}"

fun WorkoutExercise.key(): String = exerciseKey(exerciseId, exerciseName)

fun LoggedExercise.key(): String = entry.key()

// --------------------------------------------------------- previous effort

/**
 * What was done for this exercise the last time it was trained.
 *
 * Carries the [trackingType] it was done under, so the line that renders it can
 * say `60 kg × 8` or `0:45` or `15 reps` without guessing — and can never produce
 * `0 reps, 0 reps, 0 reps` for a plank.
 */
@Immutable
data class PreviousPerformance(
    val sessionId: Long,
    val performedAt: Long,
    val trackingType: TrackingType,
    val sets: List<WorkoutSet>,
) {
    /** The best set by whatever this movement is measured in. */
    val bestSet: WorkoutSet?
        get() = when (trackingType) {
            TrackingType.WEIGHT_REPS, TrackingType.BODYWEIGHT_REPS ->
                sets.maxWithOrNull(compareBy({ it.weightGrams }, { it.reps }))

            TrackingType.REPS_ONLY -> sets.maxByOrNull { it.reps }
            TrackingType.DURATION -> sets.maxByOrNull { it.durationSeconds }
            TrackingType.DISTANCE_DURATION ->
                sets.maxWithOrNull(compareBy({ it.distanceMetres }, { it.durationSeconds }))
        }
}

/**
 * The most recent **finished** session that actually worked this exercise, before
 * [beforeMillis].
 *
 * Only completed working sets come back, because "previous" is meant to answer
 * "what did I lift last time" — showing a row of empty slots from a session you
 * abandoned would be worse than showing nothing. The active session is excluded
 * by construction: [finished] drops it.
 */
fun previousPerformance(
    sessions: List<SessionDetail>,
    key: String,
    beforeMillis: Long,
    excludeSessionId: Long? = null,
): PreviousPerformance? = sessions
    .finished()
    .asSequence()
    .filter { it.startedAt < beforeMillis && it.id != excludeSessionId }
    .mapNotNull { detail ->
        val match = detail.exercises.firstOrNull { it.key() == key && !it.isUnworked }
            ?: return@mapNotNull null
        PreviousPerformance(
            sessionId = detail.id,
            performedAt = detail.startedAt,
            trackingType = match.trackingType,
            sets = match.completedSets,
        )
    }
    .firstOrNull()

// ------------------------------------------------------------------ records

/**
 * The best this exercise has ever been done, and when.
 *
 * ## Different movements have different records
 *
 * Every figure below is kept, but only the ones the [trackingType] supports are
 * ever non-zero, and [headlineLabel]/[headlineValueOrNull] name the one that
 * matters. A plank's record is its longest hold; a burpee's is its biggest set;
 * a squat's is the heaviest bar. Comparing across those is not a ranking, it is a
 * category error, so the module never does it.
 */
@Immutable
data class PersonalRecord(
    val key: String,
    val exerciseId: Long?,
    val name: String,
    val trackingType: TrackingType,
    val heaviestGrams: Long,
    val heaviestReps: Int,
    val heaviestAt: Long,
    val bestOneRepMaxGrams: Long,
    val bestSessionVolumeGramReps: Long,
    /** Longest completed hold, for a time-based movement. */
    val bestDurationSeconds: Int,
    /** Most reps in one completed set, for a reps-based movement. */
    val bestSetReps: Int,
    /** Furthest single completed effort, for a distance movement. */
    val bestDistanceMetres: Int,
    val totalSets: Int,
    val lastPerformedAt: Long,
) {
    /** What this movement's record is called. */
    val headlineLabel: String
        get() = when (trackingType) {
            TrackingType.WEIGHT_REPS -> "Heaviest"
            TrackingType.BODYWEIGHT_REPS ->
                if (heaviestGrams > 0L) "Heaviest added" else "Best set"

            TrackingType.REPS_ONLY -> "Best set"
            TrackingType.DURATION -> "Longest hold"
            TrackingType.DISTANCE_DURATION -> "Furthest"
        }

    /** Whether there is a record worth showing at all. */
    val hasHeadline: Boolean
        get() = when (trackingType) {
            TrackingType.WEIGHT_REPS -> heaviestGrams > 0L
            TrackingType.BODYWEIGHT_REPS -> heaviestGrams > 0L || bestSetReps > 0
            TrackingType.REPS_ONLY -> bestSetReps > 0
            TrackingType.DURATION -> bestDurationSeconds > 0
            TrackingType.DISTANCE_DURATION -> bestDistanceMetres > 0 || bestDurationSeconds > 0
        }
}

/**
 * One record per exercise, built from finished sessions only.
 *
 * "Heaviest" is the top completed working weight; ties are broken by reps, so
 * 100 kg × 5 beats 100 kg × 3 rather than whichever happened to be scanned first.
 * Every figure is recomputed on read — there is no `personalBest` column, for the
 * same reason there is no `currentAmount` on a budget: a stored best would survive
 * the deletion of the set that earned it.
 */
fun personalRecords(sessions: List<SessionDetail>): List<PersonalRecord> {
    val byKey = LinkedHashMap<String, PersonalRecord>()
    for (detail in sessions.finished()) {
        for (logged in detail.exercises) {
            val working = logged.completedSets
            if (working.isEmpty()) continue
            val key = logged.key()
            val type = logged.trackingType
            // Ordered by the movement's own measure, not always by the bar.
            val top = working.maxWithOrNull(compareBy({ it.weightGrams }, { it.reps }))
                ?: continue
            val sessionVolume = logged.volumeGramReps
            val oneRm = logged.bestOneRepMaxGrams
            val existing = byKey[key]
            byKey[key] = if (existing == null) {
                PersonalRecord(
                    key = key,
                    exerciseId = logged.entry.exerciseId,
                    name = logged.name,
                    trackingType = type,
                    heaviestGrams = if (type.usesWeight) top.weightGrams else 0L,
                    heaviestReps = if (type.usesReps) top.reps else 0,
                    heaviestAt = detail.startedAt,
                    bestOneRepMaxGrams = oneRm,
                    bestSessionVolumeGramReps = sessionVolume,
                    bestDurationSeconds = logged.longestDurationSeconds,
                    bestSetReps = logged.bestSetReps,
                    bestDistanceMetres = working.maxOfOrNull {
                        if (type.usesDistance) it.distanceMetres else 0
                    } ?: 0,
                    totalSets = working.size,
                    lastPerformedAt = detail.startedAt,
                )
            } else {
                val beatsHeaviest = type.usesWeight && (
                    top.weightGrams > existing.heaviestGrams ||
                        (
                            top.weightGrams == existing.heaviestGrams &&
                                top.reps > existing.heaviestReps
                            )
                    )
                existing.copy(
                    // A row logged under an older type keeps the type it was last
                    // performed under; finished() is newest-first, so the first
                    // sighting already holds it.
                    heaviestGrams = if (beatsHeaviest) top.weightGrams else existing.heaviestGrams,
                    heaviestReps = if (beatsHeaviest) top.reps else existing.heaviestReps,
                    heaviestAt = if (beatsHeaviest) detail.startedAt else existing.heaviestAt,
                    bestOneRepMaxGrams = maxOf(existing.bestOneRepMaxGrams, oneRm),
                    bestSessionVolumeGramReps = maxOf(
                        existing.bestSessionVolumeGramReps,
                        sessionVolume,
                    ),
                    bestDurationSeconds = maxOf(
                        existing.bestDurationSeconds,
                        logged.longestDurationSeconds,
                    ),
                    bestSetReps = maxOf(existing.bestSetReps, logged.bestSetReps),
                    bestDistanceMetres = maxOf(
                        existing.bestDistanceMetres,
                        working.maxOfOrNull {
                            if (type.usesDistance) it.distanceMetres else 0
                        } ?: 0,
                    ),
                    totalSets = existing.totalSets + working.size,
                    // finished() is newest-first, so the first sighting is the latest.
                    lastPerformedAt = maxOf(existing.lastPerformedAt, detail.startedAt),
                )
            }
        }
    }
    return byKey.values.sortedByDescending { it.lastPerformedAt }
}

/**
 * Records that [detail] itself set — the "new PR" badges on a finish summary.
 *
 * Computed by comparing the session against the history *excluding* it, so a
 * session is never measured against its own results. Each comparison is made in
 * the movement's own measure: a longer plank is a record, a heavier plank is not
 * a thing, and neither is ever compared against the other.
 */
fun recordsSetIn(detail: SessionDetail, allSessions: List<SessionDetail>): List<PersonalRecord> {
    val history = allSessions.filter { it.id != detail.id }
    val previous = personalRecords(history).associateBy { it.key }
    return personalRecords(listOf(detail)).filter { fresh ->
        val before = previous[fresh.key] ?: return@filter fresh.hasHeadline
        when (fresh.trackingType) {
            TrackingType.WEIGHT_REPS ->
                fresh.heaviestGrams > before.heaviestGrams ||
                    (
                        fresh.heaviestGrams == before.heaviestGrams &&
                            fresh.heaviestReps > before.heaviestReps
                        ) ||
                    fresh.bestOneRepMaxGrams > before.bestOneRepMaxGrams

            TrackingType.BODYWEIGHT_REPS ->
                fresh.heaviestGrams > before.heaviestGrams ||
                    fresh.bestSetReps > before.bestSetReps

            TrackingType.REPS_ONLY -> fresh.bestSetReps > before.bestSetReps
            TrackingType.DURATION -> fresh.bestDurationSeconds > before.bestDurationSeconds
            TrackingType.DISTANCE_DURATION ->
                fresh.bestDistanceMetres > before.bestDistanceMetres
        }
    }
}
