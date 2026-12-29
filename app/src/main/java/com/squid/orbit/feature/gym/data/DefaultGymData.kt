package com.squid.orbit.feature.gym.data

import com.squid.orbit.feature.gym.domain.GymHues

/**
 * What a fresh install starts with.
 *
 * A library of common movements so the first workout can be logged without typing
 * anything, and one short starter program so the Programs screen is not an empty
 * box on day one. Everything here is an ordinary row — rename it, retarget it,
 * delete it. Nothing in the app treats a seeded exercise differently from one the
 * user typed; `isCustom` exists only so "Custom" can be a filter.
 *
 * Seeding is idempotent and only ever runs against a genuinely empty table, so a
 * user who clears the library does not get it silently resurrected.
 *
 * ## Every row's tracking type was decided, not defaulted
 *
 * The fourth argument to [ex] is a [TrackingType] and there is no overload without
 * one, so a movement cannot be added here without somebody saying what it is
 * measured in. The audit that produced the current values:
 *
 * | Shape | Count | Why |
 * |---|---|---|
 * | `WEIGHT_REPS` | 38 | An external load is the whole point of the movement. |
 * | `BODYWEIGHT_REPS` | 6 | Reps against your own weight, and a belt or dumbbell is a normal option: pull-up, chin-up, dip, push-up, hanging leg raise, Russian twist. |
 * | `REPS_ONLY` | 2 | Reps with no load anyone adds: burpee, ab wheel rollout. |
 * | `DURATION` | 1 | Plank. A hold has no rep count. |
 * | `DISTANCE_DURATION` | 3 | Treadmill run, stationary bike, rowing machine. |
 *
 * Two calls worth stating rather than burying:
 *
 * - **Walking Lunge** stays a loaded movement (`WEIGHT_REPS`) because the seeded
 *   row is the dumbbell version, and its equipment says so.
 * - **Russian Twist** is `BODYWEIGHT_REPS` rather than `REPS_ONLY` because a plate
 *   is the common way to do it and the type offers the box without demanding it.
 *
 * Nothing here was invented: every type follows from how the movement is
 * performed, and anything genuinely ambiguous got the shape that asks for *less*
 * and still allows more.
 */
internal object DefaultGymData {

    val exercises: List<Exercise> = listOf(
        // ------------------------------------------------------------- chest
        ex("Bench Press", MuscleGroup.CHEST, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Incline Bench Press", MuscleGroup.CHEST, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Dumbbell Bench Press", MuscleGroup.CHEST, Equipment.DUMBBELL, TrackingType.WEIGHT_REPS),
        ex("Incline Dumbbell Press", MuscleGroup.CHEST, Equipment.DUMBBELL, TrackingType.WEIGHT_REPS),
        ex("Chest Fly", MuscleGroup.CHEST, Equipment.CABLE, TrackingType.WEIGHT_REPS),
        // Own weight, and a plate on the back is a real progression.
        ex("Push-Up", MuscleGroup.CHEST, Equipment.BODYWEIGHT, TrackingType.BODYWEIGHT_REPS),
        ex("Chest Press Machine", MuscleGroup.CHEST, Equipment.MACHINE, TrackingType.WEIGHT_REPS),

        // -------------------------------------------------------------- back
        ex("Deadlift", MuscleGroup.BACK, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Barbell Row", MuscleGroup.BACK, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Pull-Up", MuscleGroup.BACK, Equipment.BODYWEIGHT, TrackingType.BODYWEIGHT_REPS),
        ex("Chin-Up", MuscleGroup.BACK, Equipment.BODYWEIGHT, TrackingType.BODYWEIGHT_REPS),
        ex("Lat Pulldown", MuscleGroup.BACK, Equipment.CABLE, TrackingType.WEIGHT_REPS),
        ex("Seated Cable Row", MuscleGroup.BACK, Equipment.CABLE, TrackingType.WEIGHT_REPS),
        ex("Dumbbell Row", MuscleGroup.BACK, Equipment.DUMBBELL, TrackingType.WEIGHT_REPS),
        ex("Face Pull", MuscleGroup.BACK, Equipment.CABLE, TrackingType.WEIGHT_REPS),

        // --------------------------------------------------------- shoulders
        ex("Overhead Press", MuscleGroup.SHOULDERS, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex(
            "Dumbbell Shoulder Press",
            MuscleGroup.SHOULDERS,
            Equipment.DUMBBELL,
            TrackingType.WEIGHT_REPS,
        ),
        ex("Lateral Raise", MuscleGroup.SHOULDERS, Equipment.DUMBBELL, TrackingType.WEIGHT_REPS),
        ex("Rear Delt Fly", MuscleGroup.SHOULDERS, Equipment.DUMBBELL, TrackingType.WEIGHT_REPS),
        ex("Upright Row", MuscleGroup.SHOULDERS, Equipment.BARBELL, TrackingType.WEIGHT_REPS),

        // -------------------------------------------------------------- arms
        ex("Barbell Curl", MuscleGroup.ARMS, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Dumbbell Curl", MuscleGroup.ARMS, Equipment.DUMBBELL, TrackingType.WEIGHT_REPS),
        ex("Hammer Curl", MuscleGroup.ARMS, Equipment.DUMBBELL, TrackingType.WEIGHT_REPS),
        ex("Cable Curl", MuscleGroup.ARMS, Equipment.CABLE, TrackingType.WEIGHT_REPS),
        ex("Triceps Pushdown", MuscleGroup.ARMS, Equipment.CABLE, TrackingType.WEIGHT_REPS),
        ex(
            "Overhead Triceps Extension",
            MuscleGroup.ARMS,
            Equipment.DUMBBELL,
            TrackingType.WEIGHT_REPS,
        ),
        ex("Close-Grip Bench Press", MuscleGroup.ARMS, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Dip", MuscleGroup.ARMS, Equipment.BODYWEIGHT, TrackingType.BODYWEIGHT_REPS),

        // -------------------------------------------------------------- legs
        ex("Back Squat", MuscleGroup.LEGS, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Front Squat", MuscleGroup.LEGS, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Romanian Deadlift", MuscleGroup.LEGS, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Leg Press", MuscleGroup.LEGS, Equipment.MACHINE, TrackingType.WEIGHT_REPS),
        ex("Leg Extension", MuscleGroup.LEGS, Equipment.MACHINE, TrackingType.WEIGHT_REPS),
        ex("Leg Curl", MuscleGroup.LEGS, Equipment.MACHINE, TrackingType.WEIGHT_REPS),
        // The seeded row is the dumbbell version — its equipment says so.
        ex("Walking Lunge", MuscleGroup.LEGS, Equipment.DUMBBELL, TrackingType.WEIGHT_REPS),
        ex(
            "Bulgarian Split Squat",
            MuscleGroup.LEGS,
            Equipment.DUMBBELL,
            TrackingType.WEIGHT_REPS,
        ),
        ex("Calf Raise", MuscleGroup.LEGS, Equipment.MACHINE, TrackingType.WEIGHT_REPS),
        ex("Hip Thrust", MuscleGroup.LEGS, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Goblet Squat", MuscleGroup.LEGS, Equipment.KETTLEBELL, TrackingType.WEIGHT_REPS),

        // -------------------------------------------------------------- core
        // A hold. This is the row that started the whole audit.
        ex("Plank", MuscleGroup.CORE, Equipment.BODYWEIGHT, TrackingType.DURATION),
        ex(
            "Hanging Leg Raise",
            MuscleGroup.CORE,
            Equipment.BODYWEIGHT,
            TrackingType.BODYWEIGHT_REPS,
        ),
        ex("Cable Crunch", MuscleGroup.CORE, Equipment.CABLE, TrackingType.WEIGHT_REPS),
        // Commonly done holding a plate, so the weight box is offered.
        ex("Russian Twist", MuscleGroup.CORE, Equipment.OTHER, TrackingType.BODYWEIGHT_REPS),
        ex("Ab Wheel Rollout", MuscleGroup.CORE, Equipment.OTHER, TrackingType.REPS_ONLY),

        // ------------------------------------------------------ full / cardio
        ex(
            "Kettlebell Swing",
            MuscleGroup.FULL_BODY,
            Equipment.KETTLEBELL,
            TrackingType.WEIGHT_REPS,
        ),
        ex("Clean and Press", MuscleGroup.FULL_BODY, Equipment.BARBELL, TrackingType.WEIGHT_REPS),
        ex("Burpee", MuscleGroup.FULL_BODY, Equipment.BODYWEIGHT, TrackingType.REPS_ONLY),
        ex(
            "Treadmill Run",
            MuscleGroup.CARDIO,
            Equipment.MACHINE,
            TrackingType.DISTANCE_DURATION,
        ),
        ex(
            "Stationary Bike",
            MuscleGroup.CARDIO,
            Equipment.MACHINE,
            TrackingType.DISTANCE_DURATION,
        ),
        ex(
            "Rowing Machine",
            MuscleGroup.CARDIO,
            Equipment.MACHINE,
            TrackingType.DISTANCE_DURATION,
        ),
    )

    /**
     * The audit as a lookup, keyed by lower-cased name.
     *
     * Derived from [exercises] rather than typed out a second time, because the
     * 2 → 3 migration assigns types to rows that were seeded before the column
     * existed and a hand-maintained duplicate would drift from the list above on
     * the first edit. One table, two readers.
     */
    val trackingByName: Map<String, TrackingType> =
        exercises.associate { it.name.lowercase() to it.trackingType }

    /**
     * The starter program, by exercise **name**.
     *
     * Names rather than ids because the ids are only known after the library has
     * been inserted; the repository resolves them once, during seeding.
     */
    val starterProgramName = "Full Body A"

    val starterProgram = Program(
        name = starterProgramName,
        notes = "A short whole-body session. Change anything — it is only a starting point.",
        colorArgb = GymHues.Terracotta,
        sortOrder = 0,
    )

    /**
     * name, target sets, rep range, target hold, rest seconds.
     *
     * The plank line carries a 45-second target and **no rep range**. It used to
     * carry `1..1`, which is what produced "Target 1 reps" under Plank on the
     * workout screen — a target nobody could act on.
     */
    val starterProgramLines: List<StarterLine> = listOf(
        StarterLine("Back Squat", 3, 6, 8, 0, 150),
        StarterLine("Bench Press", 3, 6, 8, 0, 150),
        StarterLine("Barbell Row", 3, 8, 10, 0, 120),
        StarterLine("Overhead Press", 3, 8, 10, 0, 120),
        StarterLine("Plank", 3, 0, 0, 45, 60),
    )

    data class StarterLine(
        val exerciseName: String,
        val targetSets: Int,
        val repMin: Int,
        val repMax: Int,
        val targetDurationSeconds: Int,
        val restSeconds: Int,
    )

    private fun ex(
        name: String,
        muscleGroup: MuscleGroup,
        equipment: Equipment,
        trackingType: TrackingType,
    ) = Exercise(
        name = name,
        muscleGroup = muscleGroup,
        equipment = equipment,
        trackingType = trackingType,
        isCustom = false,
    )
}
