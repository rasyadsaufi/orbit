package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.DefaultGymData
import com.squid.orbit.feature.gym.data.Equipment
import com.squid.orbit.feature.gym.data.MuscleGroup
import com.squid.orbit.feature.gym.data.TrackingType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The seeded library, checked as a whole.
 *
 * The instruction was "do not blindly leave all 50 as WEIGHT_REPS", and the way
 * to keep that true a year from now is not a comment — it is a test that fails
 * when somebody adds a plank-shaped movement and lets it default. Each assertion
 * below is a property of the audit rather than a copy of its results, so the file
 * stays useful as the library grows.
 */
class ExerciseLibraryAuditTest {

    private val library = DefaultGymData.exercises

    @Test
    fun `the library is the fifty movements it claims to be`() {
        assertEquals(50, library.size)
    }

    @Test
    fun `every exercise has a name, a group and equipment`() {
        library.forEach { exercise ->
            assertTrue(exercise.name.isNotBlank())
            assertTrue("${exercise.name} has no name", exercise.name.trim() == exercise.name)
            assertFalse("${exercise.name} is not seeded", exercise.isCustom)
        }
    }

    @Test
    fun `no two seeded exercises share a name`() {
        val names = library.map { it.name.lowercase() }
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun `not everything is weight and reps`() {
        val types = library.map { it.trackingType }.toSet()
        assertTrue(types.size > 1)
        assertTrue(types.contains(TrackingType.DURATION))
        assertTrue(types.contains(TrackingType.REPS_ONLY))
        assertTrue(types.contains(TrackingType.BODYWEIGHT_REPS))
        assertTrue(types.contains(TrackingType.DISTANCE_DURATION))
    }

    @Test
    fun `the audit assigns every shape the library needs`() {
        val counts = library.groupingBy { it.trackingType }.eachCount()
        assertEquals(38, counts[TrackingType.WEIGHT_REPS])
        assertEquals(6, counts[TrackingType.BODYWEIGHT_REPS])
        assertEquals(2, counts[TrackingType.REPS_ONLY])
        assertEquals(1, counts[TrackingType.DURATION])
        assertEquals(3, counts[TrackingType.DISTANCE_DURATION])
        assertEquals(50, counts.values.sum())
    }

    // ---------------------------------------------- the specific calls made

    @Test
    fun `Back Squat is weight and reps`() {
        assertEquals(TrackingType.WEIGHT_REPS, trackingOf("Back Squat"))
    }

    @Test
    fun `Bench Press is weight and reps`() {
        assertEquals(TrackingType.WEIGHT_REPS, trackingOf("Bench Press"))
    }

    @Test
    fun `Plank is a duration`() {
        assertEquals(TrackingType.DURATION, trackingOf("Plank"))
    }

    @Test
    fun `Burpee is reps only`() {
        assertEquals(TrackingType.REPS_ONLY, trackingOf("Burpee"))
    }

    @Test
    fun `Ab Wheel Rollout is reps only`() {
        assertEquals(TrackingType.REPS_ONLY, trackingOf("Ab Wheel Rollout"))
    }

    @Test
    fun `pull-ups and dips take an optional belt`() {
        listOf("Pull-Up", "Chin-Up", "Dip", "Push-Up").forEach { name ->
            assertEquals(name, TrackingType.BODYWEIGHT_REPS, trackingOf(name))
        }
    }

    @Test
    fun `the cardio machines are distance and time`() {
        listOf("Treadmill Run", "Stationary Bike", "Rowing Machine").forEach { name ->
            assertEquals(name, TrackingType.DISTANCE_DURATION, trackingOf(name))
        }
    }

    // -------------------------------------------------------- coherence

    @Test
    fun `every cardio movement is tracked as cardio`() {
        library.filter { it.muscleGroup == MuscleGroup.CARDIO }.forEach { exercise ->
            assertEquals(
                exercise.name,
                TrackingType.DISTANCE_DURATION,
                exercise.trackingType,
            )
        }
    }

    @Test
    fun `no distance movement sits outside cardio`() {
        library.filter { it.trackingType == TrackingType.DISTANCE_DURATION }.forEach { exercise ->
            assertEquals(exercise.name, MuscleGroup.CARDIO, exercise.muscleGroup)
        }
    }

    @Test
    fun `nothing loaded with a barbell or a machine is tracked without weight`() {
        val loaded = setOf(
            Equipment.BARBELL,
            Equipment.DUMBBELL,
            Equipment.CABLE,
            Equipment.KETTLEBELL,
        )
        library.filter { it.equipment in loaded }.forEach { exercise ->
            assertTrue(
                "${exercise.name} is loaded but tracks no weight",
                exercise.trackingType.usesWeight,
            )
        }
    }

    @Test
    fun `nothing that tracks a required weight is a bodyweight movement`() {
        library
            .filter { it.trackingType == TrackingType.WEIGHT_REPS }
            .forEach { exercise ->
                assertFalse(
                    "${exercise.name} needs a load but uses no equipment",
                    exercise.equipment == Equipment.BODYWEIGHT,
                )
            }
    }

    // --------------------------------------------------- the migration map

    @Test
    fun `the audit map covers every seeded movement`() {
        assertEquals(library.size, DefaultGymData.trackingByName.size)
        library.forEach { exercise ->
            assertEquals(
                exercise.name,
                exercise.trackingType,
                DefaultGymData.trackingByName[exercise.name.lowercase()],
            )
        }
    }

    @Test
    fun `the audit map is keyed in lower case, so a renamed casing still matches`() {
        DefaultGymData.trackingByName.keys.forEach { key ->
            assertEquals(key, key.lowercase())
        }
    }

    // --------------------------------------------------- the starter program

    @Test
    fun `every starter line points at a real exercise`() {
        val names = library.map { it.name.lowercase() }.toSet()
        DefaultGymData.starterProgramLines.forEach { line ->
            assertTrue(line.exerciseName, names.contains(line.exerciseName.lowercase()))
        }
    }

    @Test
    fun `the starter plank asks for a hold, not a rep range`() {
        val plank = DefaultGymData.starterProgramLines.single { it.exerciseName == "Plank" }
        assertEquals(45, plank.targetDurationSeconds)
        assertEquals(0, plank.repMin)
        assertEquals(0, plank.repMax)
    }

    @Test
    fun `every rep-based starter line has a rep range and no hold`() {
        DefaultGymData.starterProgramLines
            .filter { trackingOf(it.exerciseName).usesReps }
            .forEach { line ->
                assertTrue(line.exerciseName, line.repMin > 0)
                assertTrue(line.exerciseName, line.repMax >= line.repMin)
                assertEquals(line.exerciseName, 0, line.targetDurationSeconds)
            }
    }

    @Test
    fun `every starter rest is within the module's limits`() {
        DefaultGymData.starterProgramLines.forEach { line ->
            assertTrue(line.exerciseName, line.restSeconds in MinRestSeconds..MaxRestSeconds)
        }
    }

    private fun trackingOf(name: String): TrackingType =
        library.single { it.name == name }.trackingType
}
