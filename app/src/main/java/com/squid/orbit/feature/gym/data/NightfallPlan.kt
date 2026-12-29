package com.squid.orbit.feature.gym.data

/** Snapshot-only presets. Starting one never writes into the user's saved programs. */
enum class NightfallPlan(val title: String, vararg movements: Pair<String, TrackingType>) {
    Ascent("First ascent", "Chair squat" to TrackingType.REPS_ONLY,
        "Wall push-up" to TrackingType.REPS_ONLY, "Plank" to TrackingType.DURATION),
    Upper("Upper body", "Dumbbell press" to TrackingType.WEIGHT_REPS,
        "Dumbbell row" to TrackingType.WEIGHT_REPS, "Biceps curl" to TrackingType.WEIGHT_REPS),
    Core("Core circuit", "Plank" to TrackingType.DURATION, "Dead bug" to TrackingType.REPS_ONLY);

    val lines = movements.mapIndexed { index, (name, type) ->
        ProgramExercise(programId = 0, exerciseId = null, exerciseName = name, position = index,
            targetSets = 1, repRangeMin = 0, repRangeMax = 0, trackingType = type)
    }
}