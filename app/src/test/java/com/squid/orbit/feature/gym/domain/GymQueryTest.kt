package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiGymMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.data.WorkoutExercise
import com.squid.orbit.feature.gym.data.WorkoutSession
import com.squid.orbit.feature.gym.data.WorkoutSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Answering questions about training, and the formulas that stay where they are.
 *
 * ## What is really being protected
 *
 * That this feature calls `WorkoutCalc` rather than copying it. A volume is
 * gram-reps behind `counts()`; a record is whatever `personalRecords` says beats
 * what. Both are easy to re-derive slightly differently — warm-up sets included
 * by accident, an incomplete set counted — and the result would be a figure
 * that disagrees with the one on the Gym screen for the same lift.
 *
 * So the tests below assert against the domain's own functions rather than
 * against hand-computed numbers wherever the number is a formula's output.
 */
class GymQueryTest {

    private val today = LocalDate.of(2026, 10, 15)
    private val monday = DayOfWeek.MONDAY.value

    private val data = GymAiTestData
    private val bench = data.exercises.first { it.name == "Bench Press" }
    private val plank = data.exercises.first { it.name == "Plank" }

    private fun at(date: LocalDate): Long =
        date.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private var nextId = 1L
    private fun id(): Long = nextId++

    /** One finished session with one exercise and its sets. */
    private fun session(
        date: LocalDate,
        exerciseId: Long,
        exerciseName: String,
        type: TrackingType,
        sets: List<WorkoutSet>,
    ): SessionDetail {
        val sessionId = id()
        return SessionDetail(
            session = WorkoutSession(
                id = sessionId,
                programId = null,
                name = "Session",
                startedAt = at(date),
                finishedAt = at(date) + 3_600_000L,
            ),
            exercises = listOf(
                LoggedExercise(
                    entry = WorkoutExercise(
                        id = id(),
                        sessionId = sessionId,
                        exerciseId = exerciseId,
                        exerciseName = exerciseName,
                        trackingType = type,
                        position = 0,
                    ),
                    sets = sets,
                ),
            ),
        )
    }

    private fun set(weightKg: Long, reps: Int, done: Boolean = true, warmup: Boolean = false) =
        WorkoutSet(
            id = id(),
            workoutExerciseId = 0,
            position = 0,
            weightGrams = weightKg * 1_000,
            reps = reps,
            completed = done,
            warmup = warmup,
        )

    private val history: List<SessionDetail> = listOf(
        session(
            LocalDate.of(2026, 10, 6), bench.id, bench.name, TrackingType.WEIGHT_REPS,
            listOf(set(40, 10, warmup = true), set(60, 8), set(60, 8), set(65, 6)),
        ),
        session(
            LocalDate.of(2026, 10, 13), bench.id, bench.name, TrackingType.WEIGHT_REPS,
            listOf(set(70, 5), set(70, 4), set(70, 3, done = false)),
        ),
        session(
            LocalDate.of(2026, 9, 29), bench.id, bench.name, TrackingType.WEIGHT_REPS,
            listOf(set(55, 10)),
        ),
    )

    private fun ask(
        metric: AiGymMetric,
        exercise: String? = null,
        period: AiQueryPeriod? = null,
        sessions: List<SessionDetail> = history,
    ) = GymQueryEngine.run(
        AiAction.QueryGym(metric, exercise, period),
        sessions,
        data.exercises,
        today,
        monday,
        WeightUnit.KG,
    )

    private fun answered(outcome: GymQueryOutcome): GymQueryResult =
        (outcome as GymQueryOutcome.Answered).result

    // -------------------------------------------------------------- counting

    @Test
    fun `berapa kali aku workout bulan ni counts finished sessions in the month`() {
        val result = answered(ask(AiGymMetric.WorkoutCount))
        // Two in October; September's is outside the window.
        assertEquals(2, result.workoutCount)
        assertEquals(AiQueryPeriod.ThisMonth, result.period)
    }

    @Test
    fun `berapa kali aku bench bulan ni counts working sets, not warm-ups`() {
        val result = answered(ask(AiGymMetric.ExerciseSetCount, exercise = "bench"))
        // 6 Oct: one warm-up and three working. 13 Oct: two completed, one not.
        // `counts()` is what decides, and it excludes both.
        assertEquals(5, result.setCount)
    }

    @Test
    fun `an active session is not history`() {
        val active = SessionDetail(
            session = WorkoutSession(
                id = 99, programId = null, name = "Now",
                startedAt = at(LocalDate.of(2026, 10, 14)), finishedAt = null,
            ),
            exercises = emptyList(),
        )
        val result = answered(ask(AiGymMetric.WorkoutCount, sessions = history + active))
        assertEquals(2, result.workoutCount)
    }

    // --------------------------------------------------------------- volume

    @Test
    fun `volume is the domain's own gram-reps, not a formula repeated here`() {
        val result = answered(ask(AiGymMetric.Volume, exercise = "bench"))
        // Asserted against the domain rather than a hand-computed number: if
        // `volumeGramReps` ever changes what it counts, this follows it instead
        // of pinning a stale answer.
        val expected = history
            .filter { it.startedAt.toLocalDate().monthValue == 10 }
            .flatMap { it.exercises }
            .sumOf { it.volumeGramReps }
        assertEquals(expected, result.volumeGramReps)
        assertTrue(result.volumeGramReps > 0L)
    }

    @Test
    fun `whole-session volume needs no exercise`() {
        val result = answered(ask(AiGymMetric.Volume))
        assertNull(result.exercise)
        assertTrue(result.volumeGramReps > 0L)
    }

    // --------------------------------------------------------------- records

    @Test
    fun `PR bench aku is the domain's record row, all time`() {
        val result = answered(ask(AiGymMetric.PersonalRecord, exercise = "bench"))
        val expected = personalRecords(history.finished())
            .first { it.key == exerciseKey(bench.id, bench.name) }

        assertEquals(expected, result.record)
        // All-time by default: a record is not a thing that happens inside a
        // window, and scoping it to this month answers a different question.
        assertEquals(AiQueryPeriod.AllTime, result.period)
        assertNull(result.range)
    }

    @Test
    fun `the heaviest weight carries the day it was lifted`() {
        val result = answered(ask(AiGymMetric.MaxWeight, exercise = "bench"))
        val record = requireNotNull(result.record) { "no record for bench" }
        assertEquals(70_000L, record.heaviestGrams)
        assertTrue(record.heaviestAt > 0L)
        assertEquals(LocalDate.of(2026, 10, 13), record.heaviestAt.toLocalDate())
    }

    @Test
    fun `a record question about an exercise never trained has no record`() {
        val result = answered(ask(AiGymMetric.PersonalRecord, exercise = "squat"))
        assertNull(result.record)
        assertTrue(result.isEmpty)
    }

    // ------------------------------------------------------- tracking types

    @Test
    fun `the heaviest plank is refused rather than answered as zero`() {
        // §14. A plank has no weight, so "berat paling tinggi plank aku" has no
        // answer — and 0 kg would read as one.
        val outcome = ask(AiGymMetric.MaxWeight, exercise = "plank")
        val no = outcome as GymQueryOutcome.Unanswerable
        assertEquals(GymQueryUnanswerable.MetricNotTracked, no.why)
        assertEquals(plank.id, no.exercise?.id)
        assertEquals(TrackingType.DURATION, no.trackingType)
    }

    @Test
    fun `plank volume is refused too, because volume is gram-reps`() {
        val outcome = ask(AiGymMetric.Volume, exercise = "plank")
        assertEquals(
            GymQueryUnanswerable.MetricNotTracked,
            (outcome as GymQueryOutcome.Unanswerable).why,
        )
    }

    @Test
    fun `a plank still has a record, because the domain keeps one`() {
        // `PersonalRecord` carries a best duration, and `headlineLabel` knows
        // which figure matters. So this is answerable where max weight is not.
        val outcome = ask(AiGymMetric.PersonalRecord, exercise = "plank")
        assertTrue(outcome is GymQueryOutcome.Answered)
    }

    @Test
    fun `every metric knows which tracking types it applies to`() {
        // The table, stated once. Its answers are TrackingRules' answers.
        for (type in TrackingType.entries) {
            assertEquals(type.usesWeight, AiGymMetric.MaxWeight.appliesTo(type))
            assertEquals(type.countsWeightVolume, AiGymMetric.Volume.appliesTo(type))
            assertTrue(AiGymMetric.PersonalRecord.appliesTo(type))
            assertTrue(AiGymMetric.WorkoutCount.appliesTo(type))
        }
    }

    // ------------------------------------------------------------ resolution

    @Test
    fun `an exercise that does not exist is refused`() {
        val outcome = ask(AiGymMetric.PersonalRecord, exercise = "zumba")
        val no = outcome as GymQueryOutcome.Unanswerable
        assertEquals(GymQueryUnanswerable.UnknownExercise, no.why)
        assertEquals("zumba", no.said)
    }

    @Test
    fun `a phrase containing a real exercise word resolves to it`() {
        // Phase 4's containment pass, reused unchanged: "zercher squat" finds
        // Back Squat because "squat" is a whole word in it. Recorded as a test
        // rather than discovered again — it is deliberate, and it is why the
        // unresolved case above has to use a word that shares nothing.
        val result = answered(ask(AiGymMetric.PersonalRecord, exercise = "zercher squat"))
        assertEquals("Back Squat", result.exercise?.name)
    }

    @Test
    fun `a metric that needs an exercise refuses without one`() {
        val outcome = ask(AiGymMetric.PersonalRecord)
        assertEquals(
            GymQueryUnanswerable.ExerciseNotSaid,
            (outcome as GymQueryOutcome.Unanswerable).why,
        )
    }

    @Test
    fun `the exercise id comes from a real row through the Phase 4 resolver`() {
        val result = answered(ask(AiGymMetric.ExerciseSetCount, exercise = "bench"))
        assertEquals(bench.id, result.exercise?.id)
        assertEquals("Bench Press", result.exercise?.name)
    }

    // -------------------------------------------------------------- windows

    @Test
    fun `this week uses the settings' first day of week`() {
        val sunday = DayOfWeek.SUNDAY.value
        val result = (
            GymQueryEngine.run(
                AiAction.QueryGym(AiGymMetric.WorkoutCount, period = AiQueryPeriod.ThisWeek),
                history,
                data.exercises,
                today,
                sunday,
                WeightUnit.KG,
            ) as GymQueryOutcome.Answered
            ).result
        // 15 Oct 2026 is a Thursday. A Sunday week starts on the 11th.
        assertEquals(LocalDate.of(2026, 10, 11), result.range?.start)
    }

    @Test
    fun `history carries the real sessions, newest first`() {
        val result = answered(ask(AiGymMetric.History, exercise = "bench"))
        assertEquals(2, result.sessions.size)
        assertTrue(result.sessions[0].startedAt > result.sessions[1].startedAt)
    }

    // ------------------------------------------------------------ read only

    @Test
    fun `running a query changes nothing`() {
        val before = history.map { it.copy() }
        for (metric in AiGymMetric.entries) {
            ask(metric)
            ask(metric, exercise = "bench")
            ask(metric, exercise = "plank", period = AiQueryPeriod.AllTime)
        }
        assertEquals(before, history)
    }
}
