package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.ProgramExercise
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WorkoutSet

/**
 * What each kind of movement is measured in — asked once, answered here.
 *
 * ## Why this is a file rather than five `when` blocks
 *
 * Because the set row, the header above it, the previous-performance line, the
 * volume total, the personal record and the progress chart all have to agree
 * about what a set contains. When each of them decides for itself, they drift:
 * the row stops showing a kilogram box but the record still looks for the
 * heaviest one, and a plank quietly acquires a 0 kg personal best. Every question
 * of the form "does this type have a ___" is answered by one of the properties
 * below and by nothing else.
 *
 * ## The measurements
 *
 * - **weight** — required for [TrackingType.WEIGHT_REPS], *optional* for
 *   [TrackingType.BODYWEIGHT_REPS] (a belt on a pull-up), absent otherwise.
 * - **reps** — the rep types.
 * - **duration** — the time types.
 * - **distance** — cardio only.
 */

/** True when the type shows a weight field at all. */
val TrackingType.usesWeight: Boolean
    get() = this == TrackingType.WEIGHT_REPS || this == TrackingType.BODYWEIGHT_REPS

/**
 * True when the weight is an *addition* rather than the load itself.
 *
 * Drives the label — `+kg` rather than `kg` — and the placeholder, so a blank
 * field on a pull-up reads as "no belt" instead of "zero kilograms lifted".
 */
val TrackingType.weightIsOptional: Boolean
    get() = this == TrackingType.BODYWEIGHT_REPS

val TrackingType.usesReps: Boolean
    get() = this == TrackingType.WEIGHT_REPS ||
        this == TrackingType.BODYWEIGHT_REPS ||
        this == TrackingType.REPS_ONLY

val TrackingType.usesDuration: Boolean
    get() = this == TrackingType.DURATION || this == TrackingType.DISTANCE_DURATION

val TrackingType.usesDistance: Boolean
    get() = this == TrackingType.DISTANCE_DURATION

/**
 * Whether `weight × reps` means anything for this type.
 *
 * True only where a load was actually recorded. A bodyweight type qualifies
 * because an added 10 kg is a real, entered number — and when nothing was added
 * the weight is zero and the product is zero, which is the honest answer rather
 * than an invented one. Duration and reps-only types never contribute: a plank
 * multiplied by no kilograms is not "zero volume", it is *not volume*, and the
 * distinction is why [WorkoutSet.volumeGramReps] takes a type at all.
 */
val TrackingType.countsWeightVolume: Boolean
    get() = this == TrackingType.WEIGHT_REPS || this == TrackingType.BODYWEIGHT_REPS

/**
 * Whether an estimated one-rep max is a meaningful thing to compute.
 *
 * Epley's formula needs a bar weight. Applying it to a bodyweight set would
 * report the added belt as somebody's maximum, which is worse than reporting
 * nothing.
 */
val TrackingType.hasOneRepMax: Boolean
    get() = this == TrackingType.WEIGHT_REPS

/** The column heading over the rep field, when there is one. */
val TrackingType.repsLabel: String
    get() = "reps"

/** What the target hint under an exercise name is expressed in. */
val TrackingType.targetIsDuration: Boolean
    get() = usesDuration

fun TrackingType.label(): String = when (this) {
    TrackingType.WEIGHT_REPS -> "Weight + reps"
    TrackingType.BODYWEIGHT_REPS -> "Bodyweight reps"
    TrackingType.REPS_ONLY -> "Reps only"
    TrackingType.DURATION -> "Duration"
    TrackingType.DISTANCE_DURATION -> "Distance + time"
}

/** One line for the tracking picker, saying what the logger will ask for. */
fun TrackingType.describe(): String = when (this) {
    TrackingType.WEIGHT_REPS -> "A load and a rep count — the usual barbell set."
    TrackingType.BODYWEIGHT_REPS ->
        "Reps, with a box for added weight if you use a belt or a dumbbell."

    TrackingType.REPS_ONLY -> "Just a rep count. No weight box at all."
    TrackingType.DURATION -> "A time, entered as mm:ss. Planks, holds, wall sits."
    TrackingType.DISTANCE_DURATION -> "Distance covered and time taken."
}

/**
 * Whether a set has anything in it.
 *
 * Used when finishing a workout to sweep away the empty slots the app itself
 * pre-created, and it must ask the *type* — a plank set holding 45 seconds has no
 * weight and no reps, and a weight-and-reps test would have deleted it on finish.
 * That bug would have been silent and would have eaten real training.
 */
fun WorkoutSet.isUntouched(type: TrackingType): Boolean {
    if (completed) return false
    if (type.usesWeight && weightGrams > 0L) return false
    if (type.usesReps && reps > 0) return false
    if (type.usesDuration && durationSeconds > 0) return false
    if (type.usesDistance && distanceMetres > 0) return false
    return true
}

/**
 * Whether a set records an effort worth keeping, by its own type's measure.
 *
 * A completed weight set with zero reps recorded nothing; so did a completed
 * plank with no time. The tick alone is not evidence.
 */
fun WorkoutSet.hasEffort(type: TrackingType): Boolean = when (type) {
    TrackingType.WEIGHT_REPS, TrackingType.BODYWEIGHT_REPS, TrackingType.REPS_ONLY -> reps > 0
    TrackingType.DURATION -> durationSeconds > 0
    TrackingType.DISTANCE_DURATION -> durationSeconds > 0 || distanceMetres > 0
}

/** Completion is stricter than effort: partial edits remain legitimate drafts. */
fun WorkoutSet.completionError(type: TrackingType): String? = when {
    type.usesReps && reps <= 0 -> "Enter at least one rep."
    type.usesWeight && weightGrams < 0 -> "Enter a non-negative weight."
    type == TrackingType.WEIGHT_REPS && weightGrams == 0L && !unloadedPractice ->
        "Enter a weight or select Unloaded Practice."
    type.usesDuration && durationSeconds <= 0 -> "Enter a positive duration."
    type.usesDistance && distanceMetres <= 0 -> "Enter a positive distance."
    else -> null
}

fun WorkoutSet.canComplete(type: TrackingType): Boolean = completionError(type) == null

/** A detached legacy line without a snapshot has no inferable tracking type. */
fun ProgramExercise.resolvedTrackingType(linked: TrackingType?): TrackingType? =
    linked ?: trackingType
