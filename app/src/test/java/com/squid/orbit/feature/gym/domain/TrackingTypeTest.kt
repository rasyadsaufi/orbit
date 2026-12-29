package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.DefaultGymData
import com.squid.orbit.feature.gym.data.Equipment
import com.squid.orbit.feature.gym.data.MuscleGroup
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * What each kind of movement is measured in, and what follows from that.
 *
 * The bug these tests describe: Plank rendered `SET | KG | REPS`, reported
 * `Last time 0 reps, 0 reps, 0 reps`, and carried a target of "1 reps". Every
 * assertion here is one of those symptoms stated as a rule.
 */
class TrackingTypeTest {

    private val monday: LocalDate = LocalDate.of(2026, 3, 16)

    // ------------------------------------------------------ which fields

    @Test
    fun `detached program lines preserve a known timed snapshot and leave legacy unknowns unresolved`() {
        val old = com.squid.orbit.feature.gym.data.ProgramExercise(
            programId = 1,
            exerciseId = null,
            exerciseName = "Hold",
            position = 0,
        )
        assertEquals(null, old.resolvedTrackingType(null))
        val timed = old.copy(trackingType = TrackingType.DURATION)
        assertEquals(TrackingType.DURATION, timed.resolvedTrackingType(null))
        assertEquals(TrackingType.REPS_ONLY, timed.resolvedTrackingType(TrackingType.REPS_ONLY))
    }

    @Test
    fun `a weight and reps movement asks for both`() {
        val type = TrackingType.WEIGHT_REPS
        assertTrue(type.usesWeight)
        assertTrue(type.usesReps)
        assertFalse(type.weightIsOptional)
        assertFalse(type.usesDuration)
        assertFalse(type.usesDistance)
    }

    @Test
    fun `a bodyweight movement asks for reps and offers a weight`() {
        val type = TrackingType.BODYWEIGHT_REPS
        assertTrue(type.usesReps)
        assertTrue(type.usesWeight)
        assertTrue(type.weightIsOptional)
        assertFalse(type.usesDuration)
    }

    @Test
    fun `a reps-only movement has no weight field at all`() {
        val type = TrackingType.REPS_ONLY
        assertTrue(type.usesReps)
        assertFalse(type.usesWeight)
        assertFalse(type.usesDuration)
    }

    @Test
    fun `a duration movement asks for time and nothing else`() {
        val type = TrackingType.DURATION
        assertTrue(type.usesDuration)
        assertFalse(type.usesWeight)
        assertFalse(type.usesReps)
        assertFalse(type.usesDistance)
    }

    @Test
    fun `a cardio movement asks for distance and time`() {
        val type = TrackingType.DISTANCE_DURATION
        assertTrue(type.usesDistance)
        assertTrue(type.usesDuration)
        assertFalse(type.usesWeight)
        assertFalse(type.usesReps)
    }

    @Test
    fun `every type has a label and a description`() {
        TrackingType.entries.forEach { type ->
            assertTrue(type.label().isNotBlank())
            assertTrue(type.describe().isNotBlank())
        }
    }

    // ------------------------------------------------- volume stays honest

    @Test
    fun `a duration set creates no kg volume`() {
        val set = Log.timedSet(id = 1L, entryId = 1L, seconds = 45)
        assertEquals(0L, set.volumeGramReps(TrackingType.DURATION))
    }

    @Test
    fun `a whole plank exercise contributes nothing to weight volume`() {
        val entry = Log.entry(1L, 1L, "Plank", tracking = TrackingType.DURATION)
        val sets = listOf(
            Log.timedSet(1L, 1L, seconds = 45, position = 0),
            Log.timedSet(2L, 1L, seconds = 60, position = 1),
            Log.timedSet(3L, 1L, seconds = 50, position = 2),
        )
        val detail = Log.detail(Log.session(1L, monday), listOf(entry), sets)
        assertEquals(0L, detail.volumeGramReps)
        // But the work itself is recorded and readable.
        assertEquals(155, detail.exercises.first().totalDurationSeconds)
        assertEquals(60, detail.exercises.first().longestDurationSeconds)
    }

    @Test
    fun `a reps-only set creates no kg volume even if a weight leaked in`() {
        // Defensive: a row from before the audit could carry a stray weight.
        val set = Log.set(id = 1L, entryId = 1L, kg = 20.0, reps = 10)
        assertEquals(0L, set.volumeGramReps(TrackingType.REPS_ONLY))
        assertEquals(kg(20.0) * 10, set.volumeGramReps(TrackingType.WEIGHT_REPS))
    }

    @Test
    fun `an added belt on a pull-up is real volume`() {
        val set = Log.set(id = 1L, entryId = 1L, kg = 10.0, reps = 6)
        assertEquals(kg(10.0) * 6, set.volumeGramReps(TrackingType.BODYWEIGHT_REPS))
    }

    @Test
    fun `an unweighted pull-up contributes zero, honestly`() {
        val set = Log.repsSet(id = 1L, entryId = 1L, reps = 8)
        assertEquals(0L, set.volumeGramReps(TrackingType.BODYWEIGHT_REPS))
    }

    @Test
    fun `a weighted session and a plank session do not pollute each other`() {
        val squat = Log.entry(1L, 1L, "Back Squat", tracking = TrackingType.WEIGHT_REPS)
        val plank = Log.entry(2L, 1L, "Plank", tracking = TrackingType.DURATION, position = 1)
        val sets = listOf(
            Log.set(1L, 1L, kg = 100.0, reps = 5),
            Log.timedSet(2L, 2L, seconds = 60),
        )
        val detail = Log.detail(Log.session(1L, monday), listOf(squat, plank), sets)
        assertEquals(kg(100.0) * 5, detail.volumeGramReps)
    }

    // ------------------------------------------- one-rep max where it applies

    @Test
    fun `a one-rep max is only estimated for a loaded movement`() {
        val set = Log.set(id = 1L, entryId = 1L, kg = 100.0, reps = 5)
        assertTrue(set.estimatedOneRepMaxGrams(TrackingType.WEIGHT_REPS) > 0L)
        assertEquals(0L, set.estimatedOneRepMaxGrams(TrackingType.BODYWEIGHT_REPS))
        assertEquals(0L, set.estimatedOneRepMaxGrams(TrackingType.DURATION))
    }

    // -------------------------------------------------- empty vs untouched

    @Test
    fun `a plank set holding a time is not an empty slot`() {
        val held = Log.timedSet(1L, 1L, seconds = 45, completed = false)
        assertFalse(held.isUntouched(TrackingType.DURATION))

        // The old test — no weight and no reps — would have deleted this on
        // finishing the workout, taking real training with it.
        assertEquals(0L, held.weightGrams)
        assertEquals(0, held.reps)
    }

    @Test
    fun `a genuinely empty slot is untouched whatever its type`() {
        val empty = Log.set(1L, 1L, kg = 0.0, reps = 0, completed = false)
        TrackingType.entries.forEach { type ->
            assertTrue(type.name, empty.isUntouched(type))
        }
    }

    @Test
    fun `a ticked set is never treated as an empty slot`() {
        val ticked = Log.set(1L, 1L, kg = 0.0, reps = 0, completed = true)
        TrackingType.entries.forEach { type ->
            assertFalse(type.name, ticked.isUntouched(type))
        }
    }

    @Test
    fun `effort is judged in the movement's own measure`() {
        val timed = Log.timedSet(1L, 1L, seconds = 30)
        assertTrue(timed.hasEffort(TrackingType.DURATION))
        assertFalse(timed.hasEffort(TrackingType.WEIGHT_REPS))

        val reps = Log.repsSet(2L, 1L, reps = 12)
        assertTrue(reps.hasEffort(TrackingType.REPS_ONLY))
        assertFalse(reps.hasEffort(TrackingType.DURATION))
    }

    // ---------------------------------------------------- targets and hints

    @Test
    fun `a plank's target is a hold, never a rep range`() {
        val entry = Log.entry(
            1L,
            1L,
            "Plank",
            tracking = TrackingType.DURATION,
            targetDurationSeconds = 45,
        )
        val logged = LoggedExercise(entry, emptyList())
        assertEquals("0:45", logged.targetLabel)
        assertNull(logged.repRangeLabel)
    }

    @Test
    fun `a stray rep range on a duration movement is ignored`() {
        // Exactly the row the migration corrects: "Target 1 reps" under Plank.
        val entry = Log.entry(
            1L,
            1L,
            "Plank",
            tracking = TrackingType.DURATION,
            repMin = 1,
            repMax = 1,
        )
        val logged = LoggedExercise(entry, emptyList())
        assertNull(logged.repRangeLabel)
        assertNull(logged.targetLabel)
    }

    @Test
    fun `a squat keeps its rep range`() {
        val entry = Log.entry(
            1L,
            1L,
            "Back Squat",
            tracking = TrackingType.WEIGHT_REPS,
            repMin = 6,
            repMax = 8,
        )
        assertEquals("6–8 reps", LoggedExercise(entry, emptyList()).targetLabel)
    }

    // -------------------------------------------- previous-performance text

    @Test
    fun `previous performance reads in the movement's own terms`() {
        val unit = WeightUnit.KG

        val bench = listOf(
            Log.set(1L, 1L, kg = 60.0, reps = 10),
            Log.set(2L, 1L, kg = 60.0, reps = 9, position = 1),
            Log.set(3L, 1L, kg = 60.0, reps = 8, position = 2),
        )
        assertEquals(
            "60 kg × 10, 60 kg × 9, 60 kg × 8",
            formatSetList(bench, TrackingType.WEIGHT_REPS, unit),
        )

        val plank = listOf(
            Log.timedSet(1L, 1L, seconds = 45),
            Log.timedSet(2L, 1L, seconds = 60, position = 1),
            Log.timedSet(3L, 1L, seconds = 50, position = 2),
        )
        assertEquals("0:45, 1:00, 0:50", formatSetList(plank, TrackingType.DURATION, unit))

        val burpees = listOf(
            Log.repsSet(1L, 1L, reps = 15),
            Log.repsSet(2L, 1L, reps = 12, position = 1),
            Log.repsSet(3L, 1L, reps = 10, position = 2),
        )
        assertEquals("15, 12, 10 reps", formatSetList(burpees, TrackingType.REPS_ONLY, unit))
    }

    @Test
    fun `a plank never reports zero reps`() {
        val plank = listOf(Log.timedSet(1L, 1L, seconds = 45))
        val text = formatSetList(plank, TrackingType.DURATION, WeightUnit.KG)
        assertFalse(text.contains("rep"))
        assertFalse(text.contains("0 "))
        assertEquals("0:45", text)
    }

    @Test
    fun `an added belt reads as an addition`() {
        val weighted = listOf(Log.set(1L, 1L, kg = 10.0, reps = 6))
        assertEquals(
            "+10 kg × 6",
            formatSetList(weighted, TrackingType.BODYWEIGHT_REPS, WeightUnit.KG),
        )
        val bare = listOf(Log.repsSet(1L, 1L, reps = 8))
        assertEquals("8 reps", formatSetList(bare, TrackingType.BODYWEIGHT_REPS, WeightUnit.KG))
    }

    @Test
    fun `previous performance carries the type it was performed under`() {
        val entry = Log.entry(1L, 1L, "Plank", exerciseId = 7L, tracking = TrackingType.DURATION)
        val detail = Log.detail(
            Log.session(1L, monday.minusDays(7)),
            listOf(entry),
            listOf(Log.timedSet(1L, 1L, seconds = 45)),
        )
        val previous = previousPerformance(
            sessions = listOf(detail),
            key = exerciseKey(7L, "Plank"),
            beforeMillis = Log.at(monday),
        )
        assertNotNull(previous)
        assertEquals(TrackingType.DURATION, previous!!.trackingType)
        assertEquals("0:45", formatPrevious(previous, WeightUnit.KG))
    }

    @Test
    fun `the best previous set is chosen by the right measure`() {
        val plank = PreviousPerformance(
            sessionId = 1L,
            performedAt = 0L,
            trackingType = TrackingType.DURATION,
            sets = listOf(
                Log.timedSet(1L, 1L, seconds = 45),
                Log.timedSet(2L, 1L, seconds = 70, position = 1),
                Log.timedSet(3L, 1L, seconds = 50, position = 2),
            ),
        )
        assertEquals(70, plank.bestSet?.durationSeconds)
    }

    // ---------------------------------------------------- records by type

    @Test
    fun `a plank's record is its longest hold, not a weight`() {
        val entry = Log.entry(1L, 1L, "Plank", exerciseId = 7L, tracking = TrackingType.DURATION)
        val detail = Log.detail(
            Log.session(1L, monday),
            listOf(entry),
            listOf(
                Log.timedSet(1L, 1L, seconds = 45),
                Log.timedSet(2L, 1L, seconds = 75, position = 1),
            ),
        )
        val record = personalRecords(listOf(detail)).single()
        assertEquals(TrackingType.DURATION, record.trackingType)
        assertEquals(75, record.bestDurationSeconds)
        assertEquals(0L, record.heaviestGrams)
        assertEquals("Longest hold", record.headlineLabel)
        assertEquals("1:15", personalRecordHeadline(record, WeightUnit.KG))
    }

    @Test
    fun `a reps-only movement's record is its biggest set`() {
        val entry = Log.entry(1L, 1L, "Burpee", exerciseId = 8L, tracking = TrackingType.REPS_ONLY)
        val detail = Log.detail(
            Log.session(1L, monday),
            listOf(entry),
            listOf(
                Log.repsSet(1L, 1L, reps = 15),
                Log.repsSet(2L, 1L, reps = 12, position = 1),
            ),
        )
        val record = personalRecords(listOf(detail)).single()
        assertEquals(15, record.bestSetReps)
        assertEquals(0L, record.heaviestGrams)
        assertEquals("15 reps", personalRecordHeadline(record, WeightUnit.KG))
    }

    @Test
    fun `a longer plank is a new record and a heavier one is not a thing`() {
        val before = Log.detail(
            Log.session(1L, monday.minusDays(7)),
            listOf(Log.entry(1L, 1L, "Plank", exerciseId = 7L, tracking = TrackingType.DURATION)),
            listOf(Log.timedSet(1L, 1L, seconds = 45)),
        )
        val longer = Log.detail(
            Log.session(2L, monday),
            listOf(Log.entry(2L, 2L, "Plank", exerciseId = 7L, tracking = TrackingType.DURATION)),
            listOf(Log.timedSet(2L, 2L, seconds = 60)),
        )
        val shorter = Log.detail(
            Log.session(3L, monday),
            listOf(Log.entry(3L, 3L, "Plank", exerciseId = 7L, tracking = TrackingType.DURATION)),
            listOf(Log.timedSet(3L, 3L, seconds = 30)),
        )

        assertEquals(1, recordsSetIn(longer, listOf(before, longer)).size)
        assertTrue(recordsSetIn(shorter, listOf(before, shorter)).isEmpty())
    }

    @Test
    fun `a squat's record is still the heaviest bar`() {
        val detail = Log.detail(
            Log.session(1L, monday),
            listOf(
                Log.entry(1L, 1L, "Back Squat", exerciseId = 1L, tracking = TrackingType.WEIGHT_REPS),
            ),
            listOf(
                Log.set(1L, 1L, kg = 100.0, reps = 5),
                Log.set(2L, 1L, kg = 110.0, reps = 3, position = 1),
            ),
        )
        val record = personalRecords(listOf(detail)).single()
        assertEquals(kg(110.0), record.heaviestGrams)
        assertEquals("Heaviest", record.headlineLabel)
        assertEquals("110 kg", personalRecordHeadline(record, WeightUnit.KG))
    }

    // -------------------------------------------- what an exercise contributed

    @Test
    fun `an exercise reports its contribution in its own terms`() {
        val unit = WeightUnit.KG

        val squat = LoggedExercise(
            Log.entry(1L, 1L, "Back Squat", tracking = TrackingType.WEIGHT_REPS),
            listOf(Log.set(1L, 1L, kg = 100.0, reps = 5)),
        )
        assertEquals("500 kg × reps", exerciseContribution(squat, unit))

        val plank = LoggedExercise(
            Log.entry(2L, 1L, "Plank", tracking = TrackingType.DURATION),
            listOf(
                Log.timedSet(1L, 2L, seconds = 45),
                Log.timedSet(2L, 2L, seconds = 60, position = 1),
            ),
        )
        assertEquals("1:45", exerciseContribution(plank, unit))

        val burpee = LoggedExercise(
            Log.entry(3L, 1L, "Burpee", tracking = TrackingType.REPS_ONLY),
            listOf(Log.repsSet(1L, 3L, reps = 15)),
        )
        assertEquals("15 reps", exerciseContribution(burpee, unit))
    }

    @Test
    fun `an exercise with nothing done reports nothing rather than zero`() {
        val plank = LoggedExercise(
            Log.entry(1L, 1L, "Plank", tracking = TrackingType.DURATION),
            listOf(Log.timedSet(1L, 1L, seconds = 0, completed = false)),
        )
        assertNull(exerciseContribution(plank, WeightUnit.KG))
    }

    // ------------------------------------------------ progress by the right axis

    @Test
    fun `an exercise's progress carries the type it is measured in`() {
        val detail = Log.detail(
            Log.session(1L, monday),
            listOf(Log.entry(1L, 1L, "Plank", exerciseId = 7L, tracking = TrackingType.DURATION)),
            listOf(Log.timedSet(1L, 1L, seconds = 55)),
        )
        val progress = exerciseProgress(listOf(detail), exerciseKey(7L, "Plank"))
        assertEquals(TrackingType.DURATION, progress.trackingType)
        assertEquals(55, progress.peakDurationSeconds)
        assertEquals(0L, progress.peakHeaviestGrams)
        assertEquals(0L, progress.peakVolumeGramReps)
    }

    // ----------------------------------------------------- custom exercises

    @Test
    fun `a custom exercise keeps the tracking method it was created with`() {
        val custom = Log.exercise(
            id = 99L,
            name = "Wall Sit",
            group = MuscleGroup.LEGS,
            equipment = Equipment.BODYWEIGHT,
            tracking = TrackingType.DURATION,
            custom = true,
        )
        assertEquals(TrackingType.DURATION, custom.trackingType)
        assertTrue(custom.isCustom)

        // And it survives an edit that does not touch it.
        val renamed = custom.copy(name = "Wall Sit (long)")
        assertEquals(TrackingType.DURATION, renamed.trackingType)
    }

    @Test
    fun `a custom exercise defaults to weight and reps`() {
        val plain = Log.exercise(id = 98L, name = "Something new", custom = true)
        assertEquals(TrackingType.WEIGHT_REPS, plain.trackingType)
    }

    @Test
    fun `the logged snapshot outlives a retyped exercise`() {
        // Logged as a hold…
        val entry = Log.entry(1L, 1L, "Plank", exerciseId = 7L, tracking = TrackingType.DURATION)
        val detail = Log.detail(
            Log.session(1L, monday),
            listOf(entry),
            listOf(Log.timedSet(1L, 1L, seconds = 45)),
        )
        // …and the library row is changed to reps afterwards.
        val retyped = DefaultGymData.exercises.first { it.name == "Plank" }
            .copy(trackingType = TrackingType.REPS_ONLY)
        assertEquals(TrackingType.REPS_ONLY, retyped.trackingType)

        // History is unmoved: it still reads as the hold it was.
        assertEquals(TrackingType.DURATION, detail.exercises.first().trackingType)
        assertEquals("0:45", formatSetList(
            detail.exercises.first().completedSets,
            detail.exercises.first().trackingType,
            WeightUnit.KG,
        ))
    }
}
