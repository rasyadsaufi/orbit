package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.Equipment
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.MuscleGroup
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WorkoutExercise
import com.squid.orbit.feature.gym.data.WorkoutSession
import com.squid.orbit.feature.gym.data.WorkoutSet
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Builders for the Gym domain tests.
 *
 * Every test in this package constructs its log through these so a change to an
 * entity's constructor breaks one file rather than six, and so the defaults
 * ("completed, not a warm-up, finished an hour later") are stated once.
 *
 * Timestamps are built from local dates through [at], because every window in
 * `GymProgress.kt` is local. A test that hard-coded epoch millis would pass or
 * fail depending on the machine's time zone, which is exactly the bug these
 * functions exist to catch.
 */
internal object Log {

    /** Local midday on [date] — far enough from both midnight boundaries. */
    fun at(date: LocalDate, hour: Int = 12): Long =
        date.atTime(LocalTime.of(hour, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun session(
        id: Long,
        date: LocalDate,
        hour: Int = 12,
        durationMinutes: Long? = 60,
        programName: String = "",
        programId: Long? = null,
        name: String = "Workout",
        manual: Boolean = false,
    ): WorkoutSession {
        val started = at(date, hour)
        return WorkoutSession(
            id = id,
            programId = programId,
            programName = programName,
            name = name,
            startedAt = started,
            finishedAt = durationMinutes?.let { started + it * 60_000L },
            loggedManually = manual,
        )
    }

    fun entry(
        id: Long,
        sessionId: Long,
        name: String,
        exerciseId: Long? = null,
        tracking: TrackingType = TrackingType.WEIGHT_REPS,
        position: Int = 0,
        targetSets: Int = 0,
        repMin: Int = 0,
        repMax: Int = 0,
        targetDurationSeconds: Int = 0,
        restSeconds: Int = 0,
    ) = WorkoutExercise(
        id = id,
        sessionId = sessionId,
        exerciseId = exerciseId,
        exerciseName = name,
        trackingType = tracking,
        position = position,
        targetSets = targetSets,
        repRangeMin = repMin,
        repRangeMax = repMax,
        targetDurationSeconds = targetDurationSeconds,
        restSeconds = restSeconds,
    )

    /** Weight given in whole kilograms, which is what the tests reason in. */
    fun set(
        id: Long,
        entryId: Long,
        kg: Double,
        reps: Int,
        position: Int = 0,
        completed: Boolean = true,
        warmup: Boolean = false,
        seconds: Int = 0,
        metres: Int = 0,
    ) = WorkoutSet(
        id = id,
        workoutExerciseId = entryId,
        position = position,
        weightGrams = (kg * 1_000).toLong(),
        reps = reps,
        durationSeconds = seconds,
        distanceMetres = metres,
        completed = completed,
        warmup = warmup,
    )

    /** A timed set — no weight, no reps, just a hold. */
    fun timedSet(
        id: Long,
        entryId: Long,
        seconds: Int,
        position: Int = 0,
        completed: Boolean = true,
        warmup: Boolean = false,
    ) = WorkoutSet(
        id = id,
        workoutExerciseId = entryId,
        position = position,
        durationSeconds = seconds,
        completed = completed,
        warmup = warmup,
    )

    /** A set of reps with no load at all. */
    fun repsSet(
        id: Long,
        entryId: Long,
        reps: Int,
        position: Int = 0,
        completed: Boolean = true,
    ) = WorkoutSet(
        id = id,
        workoutExerciseId = entryId,
        position = position,
        reps = reps,
        completed = completed,
    )

    fun exercise(
        id: Long,
        name: String,
        group: MuscleGroup = MuscleGroup.OTHER,
        equipment: Equipment = Equipment.OTHER,
        tracking: TrackingType = TrackingType.WEIGHT_REPS,
        custom: Boolean = false,
    ) = Exercise(
        id = id,
        name = name,
        muscleGroup = group,
        equipment = equipment,
        trackingType = tracking,
        isCustom = custom,
    )

    /** Assembles one session with one exercise and its sets, already stitched. */
    fun detail(
        session: WorkoutSession,
        entries: List<WorkoutExercise>,
        sets: List<WorkoutSet>,
    ): SessionDetail = buildSessions(listOf(session), entries, sets).first()
}

/** Kilograms as grams, for readable expectations. */
internal fun kg(value: Double): Long = (value * 1_000).toLong()
