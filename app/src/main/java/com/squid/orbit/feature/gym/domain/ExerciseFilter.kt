package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.MuscleGroup

/**
 * Searching and filtering the exercise library.
 *
 * Kept out of the screen so it can be tested without a device, and so the picker
 * sheet in the program editor and the library screen cannot slowly grow two
 * slightly different definitions of "matches".
 *
 * The three filters are ANDed. Search matches the **name only**: matching the
 * muscle group too would make typing "back" return every row tagged Back, which
 * is what the group pill already does, and would make the result impossible to
 * predict.
 */
fun filterExercises(
    exercises: List<Exercise>,
    query: String = "",
    group: MuscleGroup? = null,
    customOnly: Boolean = false,
): List<Exercise> {
    val needle = query.trim()
    return exercises.filter { exercise ->
        (needle.isEmpty() || exercise.name.contains(needle, ignoreCase = true)) &&
            (group == null || exercise.muscleGroup == group) &&
            (!customOnly || exercise.isCustom)
    }
}

/**
 * Whether a name is free to use.
 *
 * Case- and space-insensitive, and it ignores the row being edited so renaming
 * "Bench press" to "Bench Press" is not reported as a clash with itself.
 * Duplicates are *discouraged*, never blocked by the data layer — two gyms can
 * legitimately have two different "Leg press" machines — so this exists to warn,
 * not to forbid.
 */
fun isExerciseNameTaken(
    exercises: List<Exercise>,
    name: String,
    ignoreId: Long? = null,
): Boolean {
    val needle = name.trim().lowercase()
    if (needle.isEmpty()) return false
    return exercises.any { it.id != ignoreId && it.name.trim().lowercase() == needle }
}
