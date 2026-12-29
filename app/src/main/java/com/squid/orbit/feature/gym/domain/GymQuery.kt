package com.squid.orbit.feature.gym.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiDateRange
import com.squid.orbit.feature.ai.domain.AiGymMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.ai.domain.resolve
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import java.time.LocalDate

/**
 * Answering a question about training, from training that is already logged.
 *
 * ## Where every figure comes from
 *
 * `WorkoutCalc` and `GymProgress`, called — never copied.
 *
 * - volume → `LoggedExercise.volumeGramReps`, which is
 *   `weightGrams * reps` behind `counts()` and `countsWeightVolume`. This file
 *   never multiplies a weight by anything.
 * - the record → `personalRecords(sessions)`, with its own definition of what
 *   beats what, and its own `headlineLabel` for which figure matters for a
 *   given tracking type.
 * - heaviest → `PersonalRecord.heaviestGrams`, with `heaviestAt` beside it, so
 *   the card can say *when* without deriving it.
 * - sets, workouts → `.size` over `completedSets` and `finished()`.
 * - the week → `AiQueryPeriod.resolve`, told Gym's own `firstDayOfWeek`.
 *
 * There is no Epley formula in this file, no `1 + reps / 30`, no comparison
 * deciding what counts as a record. Those live in one place and this calls that
 * place.
 *
 * ## Tracking types decide which answers exist
 *
 * `TrackingRules` already knows a plank has no weight and a burpee has no
 * duration. [GymQueryEngine] asks it rather than assuming, so "berat paling
 * tinggi plank aku" comes back as *unsupported for this exercise* instead of
 * `0 kg` — a zero that would read as a real answer.
 */
@Immutable
data class GymQueryResult(
    val metric: AiGymMetric,
    val period: AiQueryPeriod,
    /** Null for all-time. */
    val range: AiDateRange?,
    /** The real exercise this was narrowed to, if the question named one. */
    val exercise: Exercise? = null,
    /** The tracking type the answer was judged by. */
    val trackingType: TrackingType? = null,

    /** Finished sessions in the window. */
    val workoutCount: Int = 0,
    /** Completed, non-warmup sets of [exercise] in the window. */
    val setCount: Int = 0,
    /** Gram-reps, the domain's own volume unit. */
    val volumeGramReps: Long = 0,
    /** The record row, when one exists. Carries its own dates. */
    val record: PersonalRecord? = null,
    /** Sessions themselves, newest first. Only for the history metric. */
    val sessions: List<SessionDetail> = emptyList(),

    val unit: WeightUnit = WeightUnit.KG,
) {
    val isEmpty: Boolean
        get() = workoutCount == 0 && setCount == 0 && volumeGramReps == 0L &&
            record == null && sessions.isEmpty()
}

/** Why a training question has no answer. */
enum class GymQueryUnanswerable {
    /** The sentence named an exercise and no real row matched. */
    UnknownExercise,

    /** The metric needs an exercise and the sentence named none. */
    ExerciseNotSaid,

    /**
     * The exercise is real and the metric means nothing for it.
     *
     * "The heaviest weight you have planked" has no answer, and the honest
     * response is to say so rather than to return zero kilograms.
     */
    MetricNotTracked,
}

sealed interface GymQueryOutcome {
    data class Answered(val result: GymQueryResult) : GymQueryOutcome

    data class Unanswerable(
        val why: GymQueryUnanswerable,
        val said: String? = null,
        val exercise: Exercise? = null,
        val trackingType: TrackingType? = null,
    ) : GymQueryOutcome
}

object GymQueryEngine {

    /**
     * The window a training question gets when the sentence did not say.
     *
     * Two defaults, because the two kinds of question mean different things:
     *
     * - a **record** is all-time by nature. "PR bench aku" asks for the best
     *   ever; scoping it to this month would answer a different question.
     * - a **count or a volume** defaults to this month, matching Money, and
     *   because "berapa kali aku workout" without a period is almost always
     *   about the stretch the person is in.
     */
    val DefaultPeriod: AiQueryPeriod = AiQueryPeriod.ThisMonth
    val DefaultRecordPeriod: AiQueryPeriod = AiQueryPeriod.AllTime

    /** The most sessions a history answer carries. */
    const val MaxSessions: Int = 10

    fun run(
        action: AiAction.QueryGym,
        sessions: List<SessionDetail>,
        exercises: List<Exercise>,
        today: LocalDate,
        firstDayOfWeek: Int,
        unit: WeightUnit,
    ): GymQueryOutcome {
        val period = action.period ?: defaultFor(action.metric)
        val range = period.resolve(today, firstDayOfWeek)

        // --------------------------------------------------------- resolution
        val said = action.exercise?.trim()?.takeIf { it.isNotEmpty() }
        val exercise = if (said == null) {
            null
        } else {
            val resolved = GymAiResolve.exercise(said, exercises)
            exercises.firstOrNull { it.id == resolved.id }
                ?: return GymQueryOutcome.Unanswerable(
                    GymQueryUnanswerable.UnknownExercise,
                    said = said,
                )
        }

        if (exercise == null && action.metric.needsExercise) {
            return GymQueryOutcome.Unanswerable(GymQueryUnanswerable.ExerciseNotSaid)
        }

        // Finished work only. An active session is in progress, not history.
        val finished = sessions.finished()
        val inWindow =
            if (range == null) finished
            else finished.filter { range.contains(it.startedAt.toLocalDate()) }

        val key = exercise?.let { exerciseKey(it.id, it.name) }
        val type = exercise?.trackingType

        // The metric has to mean something for this movement. `TrackingRules`
        // decides, not this file.
        if (type != null && !action.metric.appliesTo(type)) {
            return GymQueryOutcome.Unanswerable(
                GymQueryUnanswerable.MetricNotTracked,
                said = said,
                exercise = exercise,
                trackingType = type,
            )
        }

        val logged = if (key == null) {
            emptyList()
        } else {
            inWindow.flatMap { detail -> detail.exercises.filter { it.key() == key } }
        }

        return GymQueryOutcome.Answered(
            GymQueryResult(
                metric = action.metric,
                period = period,
                range = range,
                exercise = exercise,
                trackingType = type,
                workoutCount = if (key == null) {
                    inWindow.size
                } else {
                    inWindow.count { detail -> detail.exercises.any { it.key() == key } }
                },
                setCount = logged.sumOf { it.completedSets.size },
                volumeGramReps = if (key == null) {
                    inWindow.sumOf { it.volumeGramReps }
                } else {
                    logged.sumOf { it.volumeGramReps }
                },
                // All-time by construction: `personalRecords` reads every
                // finished session, because a record is not a thing that
                // happens inside a window.
                record = if (action.metric.usesRecord && key != null) {
                    personalRecords(finished).firstOrNull { it.key == key }
                } else {
                    null
                },
                sessions = if (action.metric == AiGymMetric.History) {
                    (if (key == null) inWindow else inWindow.filter { d -> d.exercises.any { it.key() == key } })
                        .take(MaxSessions)
                } else {
                    emptyList()
                },
                unit = unit,
            ),
        )
    }

    private fun defaultFor(metric: AiGymMetric): AiQueryPeriod =
        if (metric.usesRecord) DefaultRecordPeriod else DefaultPeriod
}

/** Whether this metric is meaningless without an exercise to apply it to. */
val AiGymMetric.needsExercise: Boolean
    get() = this == AiGymMetric.ExerciseSetCount ||
        this == AiGymMetric.MaxWeight ||
        this == AiGymMetric.PersonalRecord

/** Whether the answer is read off a `PersonalRecord`. */
val AiGymMetric.usesRecord: Boolean
    get() = this == AiGymMetric.MaxWeight || this == AiGymMetric.PersonalRecord

/**
 * Whether this metric means anything for a movement tracked this way.
 *
 * Every answer here is `TrackingRules`' answer. `usesWeight` is why a plank has
 * no heaviest weight; `countsWeightVolume` is why a plank has no volume either,
 * since volume is gram-reps and a plank has neither.
 *
 * A record is allowed for every tracking type, because `PersonalRecord` carries
 * a best for each of them — a longest hold, a furthest distance, a best set of
 * reps — and `headlineLabel` picks the right one.
 */
fun AiGymMetric.appliesTo(type: TrackingType): Boolean = when (this) {
    AiGymMetric.MaxWeight -> type.usesWeight
    AiGymMetric.Volume -> type.countsWeightVolume
    AiGymMetric.PersonalRecord,
    AiGymMetric.WorkoutCount,
    AiGymMetric.ExerciseSetCount,
    AiGymMetric.History,
    -> true
}
