package com.squid.orbit.feature.gym.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The Gym module's tables.
 *
 * These Room entities double as the UI models, exactly as the Money module does —
 * at this size a parallel domain layer would be mapping boilerplate. What *is*
 * separated is anything **derived**: volume, one-rep-max estimates, streaks and
 * personal records all live in `domain/` and are computed on read. Nothing in this
 * file stores a total.
 *
 * ## Weight is stored in grams, as a `Long`
 *
 * Never a `Double`, for the same reason money is never a `Double`. Grams rather
 * than "kilograms × 100" because the unit the user *sees* is a display setting
 * ([GymSettings.unit]) that can be flipped at any time: storing a neutral base
 * unit means switching kg → lb reinterprets nothing, it only re-renders. 2.5 kg
 * is 2_500; 45 lb is 20_412.
 *
 * ## Deleting a plan never deletes history
 *
 * A finished workout is a record of something that actually happened, so it does
 * not depend on the program or the exercise rows that produced it. Every workout
 * row carries a **name snapshot** taken at log time, and its foreign id is
 * nullable. Delete a program and the sessions you already did keep their name and
 * their sets; delete an exercise and every set you ever logged under it is still
 * there, still labelled. This mirrors the Money rule that deleting a budget must
 * not delete the transactions behind it.
 */

/** Which unit the user reads and types weights in. Storage is always grams. */
enum class WeightUnit { KG, LB }

/**
 * Broad grouping used for filtering the exercise library and colouring rows.
 * Deliberately coarse — this is a training log, not an anatomy reference.
 */
enum class MuscleGroup { CHEST, BACK, SHOULDERS, ARMS, LEGS, CORE, FULL_BODY, CARDIO, OTHER }

/** What the movement is performed with. Also coarse, for the same reason. */
enum class Equipment { BARBELL, DUMBBELL, MACHINE, CABLE, BODYWEIGHT, KETTLEBELL, BAND, OTHER }

/**
 * What a movement is actually measured in.
 *
 * ## Why this exists
 *
 * Without it every exercise is a weight and a rep count, which is wrong for a
 * large minority of them. A plank is a length of time; a burpee is a number; a
 * treadmill run is a distance and a time. Logging those as `0 kg × 0 reps`
 * produces a row that is not merely ugly — it is a record of nothing, it drags a
 * zero through the previous-performance line, and it invites the statistics
 * screen to compare a plank against a squat.
 *
 * ## Why exactly five
 *
 * One per shape the seeded library genuinely contains, and not one more. A
 * speculative `WEIGHT_DURATION` (a weighted plank, a farmer's carry) would be a
 * mode nothing uses, a branch in every `when` in the module, and a column that
 * has to be migrated later anyway if the shape turns out to be wrong. It can be
 * added the day an exercise needs it.
 *
 * - [WEIGHT_REPS] — load and repetitions. Bench press, squat, curl.
 * - [BODYWEIGHT_REPS] — repetitions, with an **optional** added load. A pull-up
 *   is reps; a pull-up with a 10 kg belt is reps and 10 kg. The weight field is
 *   offered, never demanded.
 * - [REPS_ONLY] — repetitions, and load is not a thing that happens. A burpee.
 * - [DURATION] — a length of time. A plank.
 * - [DISTANCE_DURATION] — distance covered and time taken. A treadmill run.
 *
 * Which measurements each one asks for lives in `domain/TrackingRules.kt`, once,
 * so a screen can never disagree with a statistic about what a set contains.
 */
enum class TrackingType { WEIGHT_REPS, BODYWEIGHT_REPS, REPS_ONLY, DURATION, DISTANCE_DURATION }

/**
 * A movement.
 *
 * The library ships seeded on first run ([DefaultGymData]) and every seeded row is
 * an ordinary record — editable, renameable, deletable. [isCustom] only marks
 * where a row came from, so "Custom" can be a filter; it grants no protection and
 * removes none.
 */
@Immutable
@Entity(tableName = "exercises", indices = [Index("name")])
data class Exercise(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val muscleGroup: MuscleGroup = MuscleGroup.OTHER,
    val equipment: Equipment = Equipment.OTHER,
    /**
     * What this movement is measured in, and therefore which fields the logger
     * shows for it. Every seeded row carries a deliberately audited value — see
     * [DefaultGymData.trackingByName] — rather than inheriting this default.
     */
    val trackingType: TrackingType = TrackingType.WEIGHT_REPS,
    /** Shown on the exercise screen; never required. */
    val notes: String = "",
    /** True for anything the user added by hand. */
    val isCustom: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * A training plan: an ordered list of exercises with targets.
 *
 * A program is a **template**, never a log. Starting it copies its exercises into
 * a new session; editing it afterwards changes nothing you have already done.
 */
@Immutable
@Entity(tableName = "programs")
data class Program(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val notes: String = "",
    /** Packed ARGB from [com.squid.orbit.feature.gym.domain.GymHues]. */
    val colorArgb: Int,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** Manual position in My Programs. Lower sorts first. */
    val sortOrder: Int = 0,
)

/**
 * One line of a program.
 *
 * [targetSets] and the rep range are *intentions*: the active workout pre-creates
 * that many empty sets and shows the range as a hint. Nothing forces you to hit
 * them, and what you actually did is recorded in [WorkoutSet] regardless.
 */
@Immutable
@Entity(
    tableName = "program_exercises",
    indices = [Index("programId"), Index("exerciseId")],
)
data class ProgramExercise(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val programId: Long,
    /** Null once the underlying exercise has been deleted; [exerciseName] remains. */
    val exerciseId: Long?,
    /** Snapshot taken when the line was added, so a deleted exercise still reads. */
    val exerciseName: String,
    val position: Int,
    val targetSets: Int = 3,
    val repRangeMin: Int = 8,
    val repRangeMax: Int = 12,
    /**
     * Target hold or effort, in seconds, for a line whose exercise is measured in
     * time rather than reps. 0 means "no target", exactly as the rep range does.
     * A rep range on a plank is meaningless, which is what "Target 1 reps" under
     * Plank was telling us.
     */
    val targetDurationSeconds: Int = 0,
    /** Rest between sets. 0 means "use the Gym Settings default". */
    val restSeconds: Int = 0,
    val note: String = "",
    val trackingType: TrackingType? = null,
)

/**
 * One training session — planned, in progress, or finished.
 *
 * ## Active is a state, not a table
 *
 * A session with a null [finishedAt] is the active one. There is no separate
 * "draft" storage and no in-memory buffer: every set is written to the database as
 * it is typed, so killing the app mid-workout loses nothing. The repository
 * enforces that at most one session is active at a time.
 *
 * ## Logging something from last Tuesday
 *
 * A back-dated entry is not a special kind of row. It is an ordinary session whose
 * [startedAt] is in the past; [loggedManually] records only that it was entered
 * after the fact, which History shows as a quiet marker.
 */
@Immutable
@Entity(tableName = "workout_sessions", indices = [Index("startedAt"), Index("programId")])
data class WorkoutSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Null for a free workout, or once the program has been deleted. */
    val programId: Long?,
    /** Snapshot of the program's name at start, so history survives a deletion. */
    val programName: String = "",
    val name: String,
    val startedAt: Long,
    /** Null while the session is active. Set once, when the workout is finished. */
    val finishedAt: Long? = null,
    val notes: String = "",
    /** True when the session was typed in after the fact rather than lived through. */
    val loggedManually: Boolean = false,
    @androidx.room.Embedded(prefix = "rest_") val rest: WorkoutRest? = null,
) {
    /** The single source of truth for "is a workout running". */
    val isActive: Boolean get() = finishedAt == null
}

/** A countdown is valid only on the boot that created its elapsed-time deadline. */
data class WorkoutRest(
    val bootKey: String,
    val endsAtMillis: Long,
    val totalSeconds: Int,
    val fromSetId: Long?,
)

/** One exercise inside one session, in the order it was performed. */
@Immutable
@Entity(
    tableName = "workout_exercises",
    indices = [Index("sessionId"), Index("exerciseId")],
)
data class WorkoutExercise(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    /** Null once the exercise has been deleted from the library. */
    val exerciseId: Long?,
    /** Snapshot at log time. What the row is called, forever. */
    val exerciseName: String,
    /**
     * Snapshot of how this movement was measured on the day it was performed.
     *
     * Carried on the log row, not read from the library, for the same reason the
     * name is: the exercise can be renamed, retyped or deleted afterwards, and a
     * finished workout has to keep rendering — and keep being *counted* — as what
     * it actually was. Retyping Plank from duration to reps tomorrow must not turn
     * last month's holds into rep counts.
     */
    val trackingType: TrackingType = TrackingType.WEIGHT_REPS,
    val position: Int,
    val note: String = "",
    /** Carried over from the program line so the UI can show "8–12" as a hint. */
    val targetSets: Int = 0,
    val repRangeMin: Int = 0,
    val repRangeMax: Int = 0,
    /** Target hold in seconds, for a time-based movement. 0 means no target. */
    val targetDurationSeconds: Int = 0,
    /** Rest for this exercise in this session. 0 means the settings default. */
    val restSeconds: Int = 0,
)

/**
 * One set.
 *
 * ## Only completed sets count
 *
 * [completed] is the checkbox. An unchecked set is a slot you created and did not
 * do — it contributes nothing to volume, to totals, or to a personal record.
 * [warmup] sets are real work that was performed but is not working volume, so
 * they are excluded from volume and from PRs as well; both rules live in
 * `domain/WorkoutCalc.kt` and nothing else is allowed to define them.
 */
@Immutable
@Entity(
    tableName = "workout_sets",
    indices = [Index("workoutExerciseId")],
)
data class WorkoutSet(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workoutExerciseId: Long,
    val position: Int,
    /** Grams. Zero is legitimate — a bodyweight set is weight 0, reps N. */
    val weightGrams: Long = 0,
    val reps: Int = 0,
    /**
     * Seconds held or worked, for a time-based movement. Seconds rather than
     * millis because that is the resolution anyone actually times a plank at, and
     * because the field is typed as `mm:ss` — storing millis would mean a
     * three-order-of-magnitude conversion between what is stored and what is read,
     * which is exactly the kind of gap a stray factor of 1000 hides in.
     */
    val durationSeconds: Int = 0,
    /** Metres covered, for a distance movement. Displayed in km where sensible. */
    val distanceMetres: Int = 0,
    val completed: Boolean = false,
    val warmup: Boolean = false,
    @androidx.room.ColumnInfo(defaultValue = "0") val unloadedPractice: Boolean = false,
)

/**
 * The module's preferences. Exactly one row, id [GymSettings.RowId].
 *
 * A single-row table rather than DataStore so settings arrive on the same Flow as
 * everything else and the whole module has one state object to read.
 */
@Immutable
@Entity(tableName = "gym_settings")
data class GymSettings(
    @PrimaryKey val id: Long = RowId,
    val unit: WeightUnit = WeightUnit.KG,
    /** Seconds pre-loaded into the rest timer when an exercise sets no rest of its own. */
    val defaultRestSeconds: Int = 90,
    /**
     * Whether ticking a working set starts the rest timer by itself.
     *
     * On by default, because that is the moment rest begins. Off is a real
     * preference — supersets and circuits have no rest between sets — and turning
     * it off must never disable the manual *Rest* action, which is the user
     * asking for a timer rather than the app assuming one.
     */
    val autoRestEnabled: Boolean = true,
    /** 1 = Monday … 7 = Sunday, matching `java.time.DayOfWeek.value`. */
    val firstDayOfWeek: Int = 1,
    /** Optional. Shown on Gym home when set; never required, never sent anywhere. */
    val displayName: String = "",
    /** Optional bodyweight in grams. 0 means "not recorded". */
    val bodyweightGrams: Long = 0,
    /**
     * Optional height in **centimetres**. 0 means "not recorded".
     *
     * Deliberately independent of [unit]. That setting says how *lifted* weight is
     * read, and there is no reason a person logging pounds on the bar wants their
     * height in feet and inches — least of all in Malaysia, where height is metric
     * whatever else is not. Centimetres, stored whole, and the BMI utility is the
     * only thing that converts them.
     */
    val heightCm: Int = 0,
) {
    companion object {
        const val RowId = 1L
    }
}
