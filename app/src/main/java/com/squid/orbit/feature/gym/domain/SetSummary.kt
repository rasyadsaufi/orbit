package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.data.WorkoutSet

/**
 * How a set reads back, in the terms its own movement is measured in.
 *
 * ## The line this replaces
 *
 * `Last time  0 reps, 0 reps, 0 reps` under Plank. Three sets of a hold that was
 * actually performed, rendered as three nothings, because the formatter knew only
 * about weights and reps and a plank has neither. The fix is not a special case
 * for planks — it is that the formatter takes a [TrackingType] and there is no
 * way to call it without one.
 *
 * Used by the previous-performance line, the workout summary and the history
 * detail, so all three describe the same set the same way.
 */

/** One set: `60 kg × 8`, `+10 kg × 6`, `12 reps`, `0:45`, `5.2 km · 24:30`. */
fun formatSet(set: WorkoutSet, type: TrackingType, unit: WeightUnit): String = when (type) {
    TrackingType.WEIGHT_REPS ->
        if (set.weightGrams > 0L) {
            "${formatWeight(set.weightGrams, unit)} × ${set.reps}"
        } else {
            "${set.reps} reps"
        }

    TrackingType.BODYWEIGHT_REPS ->
        if (set.weightGrams > 0L) {
            "+${formatWeight(set.weightGrams, unit)} × ${set.reps}"
        } else {
            "${set.reps} reps"
        }

    TrackingType.REPS_ONLY -> "${set.reps} reps"

    TrackingType.DURATION -> formatSetDuration(set.durationSeconds)

    TrackingType.DISTANCE_DURATION -> when {
        set.distanceMetres > 0 && set.durationSeconds > 0 ->
            "${formatDistance(set.distanceMetres)} · ${formatSetDuration(set.durationSeconds)}"

        set.distanceMetres > 0 -> formatDistance(set.distanceMetres)
        else -> formatSetDuration(set.durationSeconds)
    }
}

/**
 * A whole previous session, comma-separated.
 *
 * `60 kg × 10, 60 kg × 9, 60 kg × 8` for a bench press; `0:45, 1:00, 0:50` for a
 * plank; `15 reps, 12 reps, 10 reps` for burpees. Reps-only sets collapse their
 * repeated unit — `15, 12, 10 reps` — because three "reps" in a row is noise, and
 * a single set keeps it so `15 reps` does not read as a bare number.
 */
fun formatSetList(sets: List<WorkoutSet>, type: TrackingType, unit: WeightUnit): String {
    if (sets.isEmpty()) return ""
    if (type == TrackingType.REPS_ONLY) {
        if (sets.size == 1) return "${sets.first().reps} reps"
        return sets.joinToString(", ") { it.reps.toString() } + " reps"
    }
    return sets.joinToString(", ") { formatSet(it, type, unit) }
}

fun formatPrevious(previous: PreviousPerformance, unit: WeightUnit): String =
    formatSetList(previous.sets, previous.trackingType, unit)

/**
 * The headline figure on a personal record, already formatted.
 *
 * Null when the movement has no record worth stating — which is not the same as
 * a record of zero, and is why the caller gets a null to omit rather than a "0"
 * to print.
 */
fun personalRecordHeadline(record: PersonalRecord, unit: WeightUnit): String? {
    if (!record.hasHeadline) return null
    return when (record.trackingType) {
        TrackingType.WEIGHT_REPS -> formatWeight(record.heaviestGrams, unit)
        TrackingType.BODYWEIGHT_REPS ->
            if (record.heaviestGrams > 0L) {
                "+${formatWeight(record.heaviestGrams, unit)}"
            } else {
                "${record.bestSetReps} reps"
            }

        TrackingType.REPS_ONLY -> "${record.bestSetReps} reps"
        TrackingType.DURATION -> formatSetDuration(record.bestDurationSeconds)
        TrackingType.DISTANCE_DURATION ->
            if (record.bestDistanceMetres > 0) {
                formatDistance(record.bestDistanceMetres)
            } else {
                formatSetDuration(record.bestDurationSeconds)
            }
    }
}

/**
 * What an exercise contributed to a session, for the line under its card.
 *
 * Weight-based movements report volume, because that is the number that
 * accumulates. Everything else reports what it actually did — total time under
 * tension, total reps, distance covered — rather than a volume of zero, which
 * would read as "this exercise achieved nothing".
 */
fun exerciseContribution(logged: LoggedExercise, unit: WeightUnit): String? {
    if (logged.isUnworked) return null
    return when (logged.trackingType) {
        TrackingType.WEIGHT_REPS -> formatVolume(logged.volumeGramReps, unit)
        TrackingType.BODYWEIGHT_REPS ->
            if (logged.volumeGramReps > 0L) {
                formatVolume(logged.volumeGramReps, unit)
            } else {
                "${logged.totalReps} reps"
            }

        TrackingType.REPS_ONLY -> "${logged.totalReps} reps"
        TrackingType.DURATION -> formatSetDuration(logged.totalDurationSeconds)
        TrackingType.DISTANCE_DURATION -> when {
            logged.totalDistanceMetres > 0 -> formatDistance(logged.totalDistanceMetres)
            else -> formatSetDuration(logged.totalDurationSeconds)
        }
    }
}
