package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.TrackingType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The two counting rules, and everything derived from them.
 *
 * These are the tests that matter most in the module: if "only completed sets
 * count" is ever quietly broken, every figure on every Gym screen is wrong at
 * once, and none of them would look obviously wrong.
 */
class WorkoutCalcTest {

    private val day = LocalDate.of(2026, 5, 13)

    // ------------------------------------------------------- counting rules

    @Test
    fun `an unticked set counts for nothing`() {
        val set = Log.set(id = 1, entryId = 1, kg = 100.0, reps = 5, completed = false)
        assertFalse(set.counts(TrackingType.WEIGHT_REPS))
        assertEquals(0L, set.volumeGramReps(TrackingType.WEIGHT_REPS))
        assertEquals(0L, set.estimatedOneRepMaxGrams(TrackingType.WEIGHT_REPS))
    }

    @Test
    fun `a warm-up set is performed but is not working volume`() {
        val set = Log.set(id = 1, entryId = 1, kg = 40.0, reps = 10, warmup = true)
        assertTrue("the set was completed", set.completed)
        assertFalse("but it does not count", set.counts(TrackingType.WEIGHT_REPS))
        assertEquals(0L, set.volumeGramReps(TrackingType.WEIGHT_REPS))
    }

    @Test
    fun `volume is weight times reps for completed working sets`() {
        val set = Log.set(id = 1, entryId = 1, kg = 60.0, reps = 8)
        assertEquals(kg(60.0) * 8, set.volumeGramReps(TrackingType.WEIGHT_REPS))
    }

    @Test
    fun `a bodyweight set adds no volume because no load was recorded`() {
        val set = Log.set(id = 1, entryId = 1, kg = 0.0, reps = 15)
        assertTrue(set.counts(TrackingType.BODYWEIGHT_REPS))
        assertEquals(0L, set.volumeGramReps(TrackingType.WEIGHT_REPS))
    }

    @Test
    fun `completion requires the metrics for each tracking type`() {
        val empty = Log.set(1, 10, 0.0, 0)
        assertFalse(empty.canComplete(TrackingType.WEIGHT_REPS))
        assertFalse(empty.copy(weightGrams = 40_000).canComplete(TrackingType.WEIGHT_REPS))
        assertFalse(empty.copy(weightGrams = -1, reps = 8).canComplete(TrackingType.WEIGHT_REPS))
        assertFalse(empty.copy(weightGrams = -1, reps = 8).canComplete(TrackingType.BODYWEIGHT_REPS))
        assertTrue(empty.copy(weightGrams = 40_000, reps = 8).canComplete(TrackingType.WEIGHT_REPS))
        val practice = empty.copy(reps = 8, unloadedPractice = true)
        assertTrue(practice.counts(TrackingType.WEIGHT_REPS))
        assertEquals(0L, practice.volumeGramReps(TrackingType.WEIGHT_REPS))
        assertFalse(empty.copy(unloadedPractice = true).canComplete(TrackingType.WEIGHT_REPS))
        assertTrue(empty.copy(reps = 8).canComplete(TrackingType.BODYWEIGHT_REPS))
        assertTrue(empty.copy(reps = 8).canComplete(TrackingType.REPS_ONLY))
        assertFalse(empty.canComplete(TrackingType.DURATION))
        assertTrue(empty.copy(durationSeconds = 45).canComplete(TrackingType.DURATION))
        assertFalse(empty.copy(durationSeconds = 45).canComplete(TrackingType.DISTANCE_DURATION))
        assertFalse(empty.copy(distanceMetres = 100).canComplete(TrackingType.DISTANCE_DURATION))
        assertTrue(empty.copy(durationSeconds = 45, distanceMetres = 100).canComplete(TrackingType.DISTANCE_DURATION))
    }

    @Test
    fun `historical invalid completions remain present but do not count`() {
        val set = Log.set(1, 10, 0.0, 0)
        val detail = Log.detail(
            session = Log.session(1, day),
            entries = listOf(Log.entry(10, 1, "Squat")),
            sets = listOf(set),
        )
        assertTrue(detail.exercises.single().sets.single().completed)
        assertEquals(1, detail.plannedSetCount)
        assertTrue(detail.isEmpty)
        assertEquals(0L, detail.volumeGramReps)
    }

    @Test
    fun `discard recognizes unchecked warm-up timed and distance drafts`() {
        val entry = Log.entry(10, 1, "Draft")
        val blank = Log.set(1, 10, 0.0, 0, completed = false)
        val session = Log.session(1, day)
        assertTrue(Log.detail(session, listOf(entry), listOf(blank)).discardMessage().contains("exercise selections"))
        listOf(
            blank.copy(weightGrams = 10_000),
            blank.copy(reps = 8),
            blank.copy(warmup = true),
            blank.copy(durationSeconds = 30),
            blank.copy(distanceMetres = 100),
            blank.copy(unloadedPractice = true),
        ).forEach {
            val workout = Log.detail(session, listOf(entry), listOf(it))
            assertTrue(workout.isEmpty)
            assertTrue(workout.discardMessage().contains("entered details"))
        }
        assertTrue(Log.detail(session.copy(notes = "draft"), emptyList(), emptyList())
            .discardMessage().contains("entered details"))
    }

    // ------------------------------------------------------------ one-rep max

    @Test
    fun `a single at a weight is its own one-rep max`() {
        assertEquals(kg(100.0), estimatedOneRepMaxGrams(kg(100.0), 1))
    }

    @Test
    fun `Epley adds a sixth for a set of five`() {
        // 100 x (1 + 5/30) = 116.666… kg
        assertEquals(116_667L, estimatedOneRepMaxGrams(kg(100.0), 5))
    }

    @Test
    fun `past twelve reps the estimate stops pretending`() {
        // Endurance, not strength — the formula returns the bare weight instead
        // of an implausible number.
        assertEquals(kg(60.0), estimatedOneRepMaxGrams(kg(60.0), 30))
    }

    @Test
    fun `zero reps or zero weight has no estimate`() {
        assertEquals(0L, estimatedOneRepMaxGrams(kg(100.0), 0))
        assertEquals(0L, estimatedOneRepMaxGrams(0L, 5))
    }

    // ------------------------------------------------------------ aggregation

    @Test
    fun `a session totals only what was actually completed`() {
        val detail = Log.detail(
            session = Log.session(1, day),
            entries = listOf(Log.entry(10, 1, "Bench Press", exerciseId = 100)),
            sets = listOf(
                Log.set(1, 10, 40.0, 10, position = 0, warmup = true),
                Log.set(2, 10, 60.0, 8, position = 1),
                Log.set(3, 10, 60.0, 8, position = 2),
                Log.set(4, 10, 60.0, 8, position = 3, completed = false),
            ),
        )

        assertEquals("two working sets ticked", 2, detail.completedSetCount)
        assertEquals("four rows in the log", 4, detail.plannedSetCount)
        assertEquals(kg(60.0) * 16, detail.volumeGramReps)
        assertEquals(16, detail.totalReps)
        assertEquals(1, detail.workedExerciseCount)
    }

    @Test
    fun `a session with nothing ticked reports itself empty`() {
        val detail = Log.detail(
            session = Log.session(1, day),
            entries = listOf(Log.entry(10, 1, "Squat")),
            sets = listOf(Log.set(1, 10, 100.0, 5, completed = false)),
        )
        assertTrue(detail.isEmpty)
        assertEquals(0L, detail.volumeGramReps)
    }

    @Test
    fun `sets and exercises keep their stored order`() {
        val sessions = buildSessions(
            sessions = listOf(Log.session(1, day)),
            entries = listOf(
                Log.entry(20, 1, "Second", position = 1),
                Log.entry(10, 1, "First", position = 0),
            ),
            sets = listOf(
                Log.set(2, 10, 60.0, 8, position = 1),
                Log.set(1, 10, 60.0, 8, position = 0),
            ),
        )
        val detail = sessions.first()
        assertEquals(listOf("First", "Second"), detail.exercises.map { it.name })
        assertEquals(listOf(0, 1), detail.exercises.first().sets.map { it.position })
    }

    @Test
    fun `an unfinished session is the active one and is excluded from history`() {
        val sessions = buildSessions(
            sessions = listOf(
                Log.session(1, day, durationMinutes = null),
                Log.session(2, day.minusDays(1)),
            ),
            entries = emptyList(),
            sets = emptyList(),
        )
        assertEquals(1L, sessions.active()?.id)
        assertEquals(listOf(2L), sessions.finished().map { it.id })
    }

    @Test
    fun `duration is null while a session is still running`() {
        val detail = Log.detail(
            session = Log.session(1, day, durationMinutes = null),
            entries = emptyList(),
            sets = emptyList(),
        )
        assertNull(detail.durationMillis)
        assertTrue(detail.isActive)
    }

    // --------------------------------------------------------- exercise keys

    @Test
    fun `rows group by id while the library row exists`() {
        assertEquals("id:7", exerciseKey(7L, "Bench Press"))
    }

    @Test
    fun `a deleted exercise falls back to its name, case-insensitively`() {
        assertEquals(exerciseKey(null, "Bench Press"), exerciseKey(null, "  bench press "))
    }

    // -------------------------------------------------------- previous effort

    @Test
    fun `previous performance is the last finished session that worked it`() {
        val sessions = buildSessions(
            sessions = listOf(
                Log.session(3, day),
                Log.session(2, day.minusDays(3)),
                Log.session(1, day.minusDays(10)),
            ),
            entries = listOf(
                Log.entry(30, 3, "Bench Press", exerciseId = 100),
                Log.entry(20, 2, "Bench Press", exerciseId = 100),
                Log.entry(10, 1, "Bench Press", exerciseId = 100),
            ),
            sets = listOf(
                Log.set(3, 30, 70.0, 5),
                Log.set(2, 20, 65.0, 6),
                Log.set(1, 10, 60.0, 8),
            ),
        )
        val current = sessions.first { it.id == 3L }

        val previous = previousPerformance(
            sessions = sessions,
            key = exerciseKey(100L, "Bench Press"),
            beforeMillis = current.startedAt,
            excludeSessionId = current.id,
        )

        assertNotNull(previous)
        assertEquals(2L, previous!!.sessionId)
        assertEquals(kg(65.0), previous.bestSet?.weightGrams)
    }

    @Test
    fun `a session where nothing was ticked is not offered as previous`() {
        val sessions = buildSessions(
            sessions = listOf(Log.session(2, day), Log.session(1, day.minusDays(2))),
            entries = listOf(
                Log.entry(20, 2, "Squat", exerciseId = 5),
                Log.entry(10, 1, "Squat", exerciseId = 5),
            ),
            sets = listOf(
                Log.set(2, 20, 100.0, 5),
                Log.set(1, 10, 100.0, 5, completed = false),
            ),
        )
        val current = sessions.first { it.id == 2L }

        val previous = previousPerformance(
            sessions = sessions,
            key = exerciseKey(5L, "Squat"),
            beforeMillis = current.startedAt,
            excludeSessionId = current.id,
        )
        assertNull("an abandoned session is not 'last time'", previous)
    }

    // ------------------------------------------------------------- records

    @Test
    fun `heaviest breaks ties on reps`() {
        val sessions = buildSessions(
            sessions = listOf(Log.session(2, day), Log.session(1, day.minusDays(7))),
            entries = listOf(
                Log.entry(20, 2, "Deadlift", exerciseId = 9),
                Log.entry(10, 1, "Deadlift", exerciseId = 9),
            ),
            sets = listOf(
                Log.set(2, 20, 140.0, 5),
                Log.set(1, 10, 140.0, 3),
            ),
        )
        val record = personalRecords(sessions).single()
        assertEquals(kg(140.0), record.heaviestGrams)
        assertEquals("the five beats the three at the same weight", 5, record.heaviestReps)
    }

    @Test
    fun `warm-ups never set a record`() {
        val sessions = buildSessions(
            sessions = listOf(Log.session(1, day)),
            entries = listOf(Log.entry(10, 1, "Squat", exerciseId = 2)),
            sets = listOf(
                Log.set(1, 10, 200.0, 1, position = 0, warmup = true),
                Log.set(2, 10, 100.0, 5, position = 1),
            ),
        )
        val record = personalRecords(sessions).single()
        assertEquals(kg(100.0), record.heaviestGrams)
    }

    @Test
    fun `a first-ever session sets records for everything in it`() {
        val detail = Log.detail(
            session = Log.session(1, day),
            entries = listOf(Log.entry(10, 1, "Row", exerciseId = 3)),
            sets = listOf(Log.set(1, 10, 50.0, 10)),
        )
        val fresh = recordsSetIn(detail, listOf(detail))
        assertEquals(1, fresh.size)
    }

    @Test
    fun `a session is never measured against its own results`() {
        val older = Log.detail(
            session = Log.session(1, day.minusDays(7)),
            entries = listOf(Log.entry(10, 1, "Row", exerciseId = 3)),
            sets = listOf(Log.set(1, 10, 80.0, 8)),
        )
        val lighter = Log.detail(
            session = Log.session(2, day),
            entries = listOf(Log.entry(20, 2, "Row", exerciseId = 3)),
            sets = listOf(Log.set(2, 20, 70.0, 8)),
        )
        val all = listOf(lighter, older)

        assertTrue(
            "a lighter session claims nothing",
            recordsSetIn(lighter, all).isEmpty(),
        )
    }

    @Test
    fun `beating the old weight is reported as a record`() {
        val older = Log.detail(
            session = Log.session(1, day.minusDays(7)),
            entries = listOf(Log.entry(10, 1, "Row", exerciseId = 3)),
            sets = listOf(Log.set(1, 10, 70.0, 8)),
        )
        val heavier = Log.detail(
            session = Log.session(2, day),
            entries = listOf(Log.entry(20, 2, "Row", exerciseId = 3)),
            sets = listOf(Log.set(2, 20, 80.0, 8)),
        )
        assertEquals(1, recordsSetIn(heavier, listOf(heavier, older)).size)
    }

    @Test
    fun `an active session contributes no records`() {
        val running = Log.detail(
            session = Log.session(1, day, durationMinutes = null),
            entries = listOf(Log.entry(10, 1, "Press", exerciseId = 4)),
            sets = listOf(Log.set(1, 10, 60.0, 5)),
        )
        assertTrue(personalRecords(listOf(running)).isEmpty())
    }

    // -------------------------------------------------------- rep range hint

    @Test
    fun `a rep range reads as a range, and a single target as a number`() {
        val ranged = LoggedExercise(Log.entry(1, 1, "Bench", repMin = 8, repMax = 12), emptyList())
        val fixed = LoggedExercise(Log.entry(2, 1, "Bench", repMin = 5, repMax = 5), emptyList())
        val none = LoggedExercise(Log.entry(3, 1, "Bench"), emptyList())

        assertEquals("8–12 reps", ranged.repRangeLabel)
        assertEquals("5 reps", fixed.repRangeLabel)
        assertNull(none.repRangeLabel)
    }
}
