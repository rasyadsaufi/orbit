package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.MuscleGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Library search and the duplicate-name warning. */
class ExerciseFilterTest {

    private val library = listOf(
        Log.exercise(1, "Bench Press", MuscleGroup.CHEST),
        Log.exercise(2, "Incline Bench Press", MuscleGroup.CHEST),
        Log.exercise(3, "Back Squat", MuscleGroup.LEGS),
        Log.exercise(4, "My Machine Thing", MuscleGroup.LEGS, custom = true),
    )

    @Test
    fun `no filters returns everything`() {
        assertEquals(4, filterExercises(library).size)
    }

    @Test
    fun `search matches anywhere in the name, case-insensitively`() {
        assertEquals(2, filterExercises(library, query = "bench").size)
        assertEquals(2, filterExercises(library, query = "  BENCH ").size)
    }

    @Test
    fun `search does not match the muscle group`() {
        // "Back Squat" matches by name; nothing matches merely by being tagged Back.
        assertEquals(
            listOf("Back Squat"),
            filterExercises(library, query = "back").map { it.name },
        )
    }

    @Test
    fun `the group filter narrows to that group`() {
        assertEquals(2, filterExercises(library, group = MuscleGroup.LEGS).size)
    }

    @Test
    fun `custom is a filter, not a separate list`() {
        assertEquals(
            listOf("My Machine Thing"),
            filterExercises(library, customOnly = true).map { it.name },
        )
    }

    @Test
    fun `filters combine with AND`() {
        assertTrue(
            filterExercises(library, query = "bench", group = MuscleGroup.LEGS).isEmpty(),
        )
    }

    @Test
    fun `a clashing name is reported, ignoring case and padding`() {
        assertTrue(isExerciseNameTaken(library, "bench press"))
        assertTrue(isExerciseNameTaken(library, "  Bench Press  "))
        assertFalse(isExerciseNameTaken(library, "Overhead Press"))
    }

    @Test
    fun `renaming a row does not clash with itself`() {
        assertFalse(isExerciseNameTaken(library, "bench press", ignoreId = 1L))
    }

    @Test
    fun `an empty name is not a clash`() {
        assertFalse(isExerciseNameTaken(library, "   "))
    }
}
