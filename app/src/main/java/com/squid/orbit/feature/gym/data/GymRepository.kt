package com.squid.orbit.feature.gym.data

import android.os.SystemClock
import com.squid.orbit.feature.gym.domain.RestState
import com.squid.orbit.feature.gym.domain.adjustRest
import com.squid.orbit.feature.gym.domain.canComplete
import com.squid.orbit.feature.gym.domain.counts
import com.squid.orbit.feature.gym.domain.isUsableBodyweightGrams
import com.squid.orbit.feature.gym.domain.isUsableHeightCm
import com.squid.orbit.feature.gym.domain.recover
import com.squid.orbit.feature.gym.domain.resolvedTrackingType
import com.squid.orbit.feature.gym.domain.resolveRestSeconds
import com.squid.orbit.feature.gym.domain.shouldAutoStartRest
import com.squid.orbit.feature.gym.domain.startRest
import com.squid.orbit.feature.gym.domain.toWorkoutRest
import androidx.room.withTransaction
import com.squid.orbit.feature.gym.domain.isUntouched
import kotlinx.coroutines.flow.Flow

/**
 * A thin seam over [GymDao], for the same three reasons the Money module has one:
 * first-run seeding, the handful of operations that must be atomic across several
 * rows, and giving the ViewModel something that is not a Room type to talk to.
 *
 * It holds the database rather than only the DAO so multi-row writes run inside
 * one `withTransaction` — starting a workout writes a session, its exercises and
 * their empty sets, and that must never be observable half-applied.
 *
 * ## Two invariants live here and nowhere else
 *
 * 1. **At most one active session.** Enforced in [startWorkout], which refuses
 *    rather than quietly creating a second one.
 * 2. **Deleting a plan never deletes history.** Programs and exercises detach from
 *    past workouts; the name snapshots on those rows keep the log readable.
 */
class GymRepository(
    private val db: GymDatabase,
    private val bootKey: String,
    private val elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
) {

    private val dao: GymDao = db.gymDao()

    val exercises: Flow<List<Exercise>> = dao.observeExercises()
    val programs: Flow<List<Program>> = dao.observePrograms()
    val programExercises: Flow<List<ProgramExercise>> = dao.observeProgramExercises()
    val sessions: Flow<List<WorkoutSession>> = dao.observeSessions()
    val workoutExercises: Flow<List<WorkoutExercise>> = dao.observeWorkoutExercises()
    val sets: Flow<List<WorkoutSet>> = dao.observeSets()
    val settings: Flow<GymSettings?> = dao.observeSettings(GymSettings.RowId)

    // -------------------------------------------------------------- seeding

    /**
     * Idempotent. Runs on every start and does nothing once there is data.
     *
     * The settings row is ensured separately from the library, so a user who
     * deletes every exercise keeps their unit and rest-timer preferences.
     */
    suspend fun seedIfEmpty() = db.withTransaction {
        if (dao.settingsOnce(GymSettings.RowId) == null) {
            dao.upsertSettings(GymSettings())
        }
        if (dao.countExercises() > 0) return@withTransaction

        dao.insertExercises(DefaultGymData.exercises)

        // Ids only exist after the insert, so the starter program is resolved by
        // name here rather than being hard-coded against ids that do not exist yet.
        val byName = dao.allExercisesOnce().associateBy { it.name.lowercase() }
        val programId = dao.insertProgram(DefaultGymData.starterProgram)
        val lines = DefaultGymData.starterProgramLines.mapIndexed { index, line ->
            val exercise = byName[line.exerciseName.lowercase()]
            ProgramExercise(
                programId = programId,
                exerciseId = exercise?.id,
                trackingType = exercise?.trackingType,
                exerciseName = line.exerciseName,
                position = index,
                targetSets = line.targetSets,
                repRangeMin = line.repMin,
                repRangeMax = line.repMax,
                targetDurationSeconds = line.targetDurationSeconds,
                restSeconds = line.restSeconds,
            )
        }
        dao.insertProgramExercises(lines)
    }

    // ------------------------------------------------------------- settings

    suspend fun updateSettings(settings: GymSettings) = db.withTransaction {
        val stored = dao.settingsOnce(GymSettings.RowId) ?: GymSettings()
        dao.upsertSettings(settings.copy(
            id = GymSettings.RowId,
            bodyweightGrams = stored.bodyweightGrams,
            heightCm = stored.heightCm,
        ))
    }

    suspend fun saveBodyProfile(weightGrams: Long?, heightCm: Int?): Boolean = db.withTransaction {
        if (weightGrams != null && (!isUsableBodyweightGrams(weightGrams) || weightGrams == Long.MAX_VALUE)) {
            return@withTransaction false
        }
        if (heightCm != null && !isUsableHeightCm(heightCm)) return@withTransaction false
        val stored = dao.settingsOnce(GymSettings.RowId) ?: GymSettings()
        dao.upsertSettings(stored.copy(
            bodyweightGrams = weightGrams ?: stored.bodyweightGrams,
            heightCm = heightCm ?: stored.heightCm,
        ))
        true
    }

    suspend fun clearBodyMeasurement(weight: Boolean) = db.withTransaction {
        val stored = dao.settingsOnce(GymSettings.RowId) ?: return@withTransaction
        dao.upsertSettings(if (weight) stored.copy(bodyweightGrams = 0) else stored.copy(heightCm = 0))
    }

    // ------------------------------------------------------------ exercises

    suspend fun addExercise(exercise: Exercise): Long =
        dao.insertExercise(exercise.copy(isCustom = true))

    /**
     * Saves an edit. A rename is pushed into every program line that points at
     * this exercise so the plan does not keep showing the old label; **workout
     * history is deliberately left alone** — the snapshot on a logged row records
     * what the movement was called on the day it was done.
     */
    suspend fun updateExercise(exercise: Exercise) = db.withTransaction {
        dao.updateExercise(exercise.copy(updatedAt = System.currentTimeMillis()))
        dao.snapshotExerciseInPrograms(exercise.id, exercise.name, exercise.trackingType)
    }

    /**
     * Removes the movement from the library. Every set ever logged under it stays
     * exactly where it is, still labelled, with only the link cleared — the same
     * rule as deleting a budget in the Money module.
     */
    suspend fun deleteExercise(exercise: Exercise) = db.withTransaction {
        val stored = dao.exerciseById(exercise.id) ?: return@withTransaction
        dao.snapshotExerciseInPrograms(stored.id, stored.name, stored.trackingType)
        dao.detachExerciseFromWorkouts(exercise.id)
        dao.detachExerciseFromPrograms(exercise.id)
        dao.deleteExercise(exercise)
    }

    // ------------------------------------------------------------- programs

    /**
     * Creates or replaces a program and its lines in one transaction.
     *
     * The lines are rewritten wholesale rather than diffed: a program is a short
     * ordered list that the editor already holds complete, and rewriting it means
     * positions are always dense and in order with no chance of a stale row
     * surviving a reorder. Program lines are a *template* — nothing here touches a
     * workout that has already been done.
     *
     * @return the program's id, whether it was created or updated.
     */
    suspend fun saveProgram(program: Program, lines: List<ProgramExercise>): Long =
        db.withTransaction {
            val now = System.currentTimeMillis()
            val id = if (program.id == 0L) {
                dao.insertProgram(
                    program.copy(
                        createdAt = now,
                        updatedAt = now,
                        sortOrder = dao.maxProgramSortOrder() + 1,
                    ),
                )
            } else {
                val stored = dao.programById(program.id)
                dao.updateProgram(
                    program.copy(
                        createdAt = stored?.createdAt ?: now,
                        updatedAt = now,
                        sortOrder = stored?.sortOrder ?: program.sortOrder,
                    ),
                )
                program.id
            }

            val library = dao.allExercisesOnce().associateBy { it.id }
            val previousLines = dao.programExercises(id).associateBy { it.id }
            dao.deleteProgramExercises(id)
            dao.insertProgramExercises(
                lines.mapIndexed { index, line ->
                    val linked = library[line.exerciseId]
                    line.copy(
                        id = 0,
                        programId = id,
                        position = index,
                        exerciseId = linked?.id,
                        exerciseName = linked?.name ?: line.exerciseName,
                        trackingType = linked?.trackingType ?: previousLines[line.id]?.trackingType ?: line.trackingType,
                    )
                },
            )
            id
        }

    /**
     * Deletes the plan, never the training.
     *
     * Sessions that were run from this program keep their `programName` snapshot
     * and every set under them; only `programId` is cleared, so the statistics
     * screen still attributes them correctly and History still reads properly.
     */
    suspend fun deleteProgram(program: Program) = db.withTransaction {
        dao.detachProgramFromSessions(program.id)
        dao.deleteProgramExercises(program.id)
        dao.deleteProgram(program)
    }

    /** Dense renumbering, written in one `@Update` so the list never half-moves. */
    suspend fun reorderPrograms(orderedIds: List<Long>) {
        val now = System.currentTimeMillis()
        val moved = orderedIds.distinct().mapIndexedNotNull { index, id ->
            dao.programById(id)
                ?.takeIf { it.sortOrder != index }
                ?.copy(sortOrder = index, updatedAt = now)
        }
        if (moved.isNotEmpty()) dao.updatePrograms(moved)
    }

    // -------------------------------------------------------------- workouts

    /** What [startWorkout] did, stated rather than implied. */
    sealed interface StartResult {
        data class Started(val sessionId: Long) : StartResult

        /** A session was already running; nothing was created. */
        data class AlreadyActive(val sessionId: Long) : StartResult

        data class NeedsProgramRepair(val exercises: List<String>) : StartResult
    }

    /**
     * Begins a session, optionally from a program.
     *
     * The program's lines are **copied** into the session — name, targets and rest
     * — so editing the program tomorrow cannot rewrite what today's workout said
     * it was. Empty sets are pre-created to match `targetSets`, because tapping a
     * weight into a waiting row is the whole interaction; they count for nothing
     * until they are ticked.
     *
     * Refuses when a session is already active rather than creating a second one,
     * and hands back the running session's id so the caller can offer to resume it.
     */
    suspend fun startWorkout(
        program: Program?,
        startedAt: Long = System.currentTimeMillis(),
        loggedManually: Boolean = false,
        name: String? = null,
        preset: NightfallPlan? = null,
    ): StartResult = db.withTransaction {
        dao.activeSession()?.let { return@withTransaction StartResult.AlreadyActive(it.id) }

        val lines = preset?.lines ?: program?.let { dao.programExercises(it.id) }.orEmpty()
        val typesById = if (lines.isEmpty()) emptyMap()
            else dao.allExercisesOnce().associate { it.id to it.trackingType }
        val resolved = lines.map { line -> line to line.resolvedTrackingType(typesById[line.exerciseId]) }
        val unresolved = resolved.filter { it.second == null }.map { it.first.exerciseName }
        if (unresolved.isNotEmpty()) return@withTransaction StartResult.NeedsProgramRepair(unresolved)

        val settings = dao.settingsOnce(GymSettings.RowId) ?: GymSettings()
        val sessionId = dao.insertSession(
            WorkoutSession(
                programId = program?.id,
                programName = program?.name.orEmpty(),
                name = name ?: program?.name ?: DefaultWorkoutName,
                startedAt = startedAt,
                finishedAt = null,
                loggedManually = loggedManually,
            ),
        )

        if (lines.isNotEmpty()) {
            resolved.forEachIndexed { index, (line, type) ->
                val entryId = dao.insertWorkoutExercise(
                    WorkoutExercise(
                        sessionId = sessionId,
                        exerciseId = line.exerciseId,
                        exerciseName = line.exerciseName,
                        trackingType = checkNotNull(type),
                        position = index,
                        note = line.note,
                        targetSets = line.targetSets,
                        repRangeMin = line.repRangeMin,
                        repRangeMax = line.repRangeMax,
                        targetDurationSeconds = line.targetDurationSeconds,
                        restSeconds = if (line.restSeconds > 0) {
                            line.restSeconds
                        } else {
                            settings.defaultRestSeconds
                        },
                    ),
                )
                val slots = line.targetSets.coerceIn(0, MaxPreparedSets)
                if (slots > 0) {
                    dao.insertSets(
                        (0 until slots).map { position ->
                            WorkoutSet(workoutExerciseId = entryId, position = position)
                        },
                    )
                }
            }
        }
        StartResult.Started(sessionId)
    }

    /** Adds a movement to a session in progress (or to one being edited). */
    suspend fun addExerciseToSession(
        sessionId: Long,
        exercise: Exercise,
        preparedSets: Int = 1,
    ): Long = db.withTransaction {
        val settings = dao.settingsOnce(GymSettings.RowId) ?: GymSettings()
        val entryId = dao.insertWorkoutExercise(
            WorkoutExercise(
                sessionId = sessionId,
                exerciseId = exercise.id,
                exerciseName = exercise.name,
                trackingType = exercise.trackingType,
                position = dao.maxWorkoutExercisePosition(sessionId) + 1,
                restSeconds = settings.defaultRestSeconds,
            ),
        )
        val slots = preparedSets.coerceIn(0, MaxPreparedSets)
        if (slots > 0) {
            dao.insertSets(
                (0 until slots).map { WorkoutSet(workoutExerciseId = entryId, position = it) },
            )
        }
        entryId
    }

    suspend fun updateWorkoutExercise(row: WorkoutExercise) = db.withTransaction {
        val stored = dao.workoutExerciseById(row.id) ?: return@withTransaction
        dao.updateWorkoutExercise(row)
        if (row.trackingType != stored.trackingType) {
            val invalid = dao.setsFor(row.id)
                .filter { it.completed && !it.canComplete(row.trackingType) }
                .map { it.copy(completed = false) }
            if (invalid.isNotEmpty()) {
                dao.updateSets(invalid)
                clearOriginRest(stored.sessionId, invalid.map { it.id })
            }
        }
    }

    /** Removes a movement and its sets from a session, then closes the gap. */
    suspend fun removeWorkoutExercise(row: WorkoutExercise) = db.withTransaction {
        clearOriginRest(row.sessionId, dao.setsFor(row.id).map { it.id })
        dao.deleteSetsFor(row.id)
        dao.deleteWorkoutExercise(row)
        renumberWorkoutExercises(row.sessionId)
    }

    suspend fun reorderWorkoutExercises(sessionId: Long, orderedIds: List<Long>) =
        db.withTransaction {
            val moved = orderedIds.distinct().mapIndexedNotNull { index, id ->
                dao.workoutExerciseById(id)
                    ?.takeIf { it.sessionId == sessionId && it.position != index }
                    ?.copy(position = index)
            }
            if (moved.isNotEmpty()) dao.updateWorkoutExercises(moved)
        }

    /**
     * Appends a set, pre-filled from the last one entered.
     *
     * Copying the previous weight and reps is the single biggest saving in the
     * whole flow — most sets repeat the one before them — and it is only a
     * pre-fill: the new set starts unchecked, so it counts for nothing until it is
     * actually done.
     */
    suspend fun addSet(workoutExerciseId: Long): Long = db.withTransaction {
        val existing = dao.setsFor(workoutExerciseId)
        val template = existing.lastOrNull { it.completed } ?: existing.lastOrNull()
        dao.insertSet(
            WorkoutSet(
                workoutExerciseId = workoutExerciseId,
                position = (existing.maxOfOrNull { it.position } ?: -1) + 1,
                weightGrams = template?.weightGrams ?: 0L,
                reps = template?.reps ?: 0,
                // Carried for the same reason as weight and reps: a second plank
                // set is almost always the same hold as the first.
                durationSeconds = template?.durationSeconds ?: 0,
                distanceMetres = template?.distanceMetres ?: 0,
                completed = false,
                warmup = false,
                unloadedPractice = template?.unloadedPractice ?: false,
            ),
        )
    }

    suspend fun updateSet(set: WorkoutSet) = editSet(set.id) {
        set.copy(workoutExerciseId = it.workoutExerciseId, position = it.position)
    }

    suspend fun editSet(
        setId: Long,
        autoRest: Boolean = false,
        change: (WorkoutSet) -> WorkoutSet,
    ) = db.withTransaction {
        val stored = dao.setById(setId) ?: return@withTransaction
        val exercise = dao.workoutExerciseById(stored.workoutExerciseId) ?: return@withTransaction
        val proposed = change(stored)
        val updated = proposed.copy(completed = proposed.completed && proposed.canComplete(exercise.trackingType))
        dao.updateSet(updated)
        if (!updated.counts(exercise.trackingType)) {
            clearOriginRest(exercise.sessionId, listOf(setId))
        } else if (autoRest && !stored.completed) {
            val session = dao.sessionById(exercise.sessionId) ?: return@withTransaction
            if (!session.isActive) return@withTransaction
            val settings = dao.settingsOnce(GymSettings.RowId) ?: GymSettings()
            val seconds = resolveRestSeconds(exercise.restSeconds, settings.defaultRestSeconds)
            if (shouldAutoStartRest(true, stored.completed, updated.warmup, settings.autoRestEnabled, seconds)) {
                dao.updateSession(session.copy(rest = startRest(seconds, elapsedMillis(), setId).toWorkoutRest(bootKey)))
            }
        }
    }

    private suspend fun clearOriginRest(sessionId: Long, setIds: Collection<Long>) {
        val session = dao.sessionById(sessionId) ?: return
        val origin = session.rest?.fromSetId ?: return
        if (origin in setIds) dao.updateSession(session.copy(rest = null))
    }

    fun recoverRest(session: WorkoutSession, isValidOrigin: (Long) -> Boolean): RestState {
        if (!session.isActive) return RestState()
        val rest = session.rest?.recover(bootKey, elapsedMillis()) ?: return RestState()
        if (rest.fromSetId?.let(isValidOrigin) == false) return RestState()
        return rest
    }

    suspend fun startManualRest(sessionId: Long, seconds: Int) = db.withTransaction {
        val session = dao.sessionById(sessionId)?.takeIf { it.isActive } ?: return@withTransaction
        val rest = startRest(seconds, elapsedMillis(), manual = true)
        dao.updateSession(session.copy(rest = rest.toWorkoutRest(bootKey)))
    }

    suspend fun nudgeRest(sessionId: Long, deltaSeconds: Int) = db.withTransaction {
        val session = dao.sessionById(sessionId)?.takeIf { it.isActive } ?: return@withTransaction
        val now = elapsedMillis()
        val rest = session.rest?.recover(bootKey, now) ?: return@withTransaction
        dao.updateSession(session.copy(rest = adjustRest(rest, deltaSeconds, now).toWorkoutRest(bootKey)))
    }

    suspend fun clearRest(sessionId: Long) = db.withTransaction {
        val session = dao.sessionById(sessionId) ?: return@withTransaction
        if (session.rest != null) dao.updateSession(session.copy(rest = null))
    }

    suspend fun deleteSet(set: WorkoutSet) = db.withTransaction {
        dao.workoutExerciseById(set.workoutExerciseId)?.let {
            clearOriginRest(it.sessionId, listOf(set.id))
        }
        dao.deleteSet(set)
        val remaining = dao.setsFor(set.workoutExerciseId)
        val renumbered = remaining.mapIndexedNotNull { index, row ->
            row.takeIf { it.position != index }?.copy(position = index)
        }
        if (renumbered.isNotEmpty()) dao.updateSets(renumbered)
    }

    /**
     * Ends the session.
     *
     * Sets that were never touched — not completed, no weight, no reps — are the
     * empty slots the app itself created, so they are cleared out rather than left
     * as litter in the history. A set the user *typed into* but did not tick is
     * kept: that was a deliberate act, and it still counts for nothing.
     *
     * @return true when the session was finished, false when it no longer exists.
     */
    suspend fun finishWorkout(
        sessionId: Long,
        finishedAt: Long = System.currentTimeMillis(),
    ): Boolean = db.withTransaction {
        val session = dao.sessionById(sessionId) ?: return@withTransaction false
        for (entry in dao.workoutExercisesFor(sessionId)) {
            val rows = dao.setsFor(entry.id)
            /*
             * "Untouched" has to be asked of the entry's own tracking type. The
             * old test — no weight and no reps — was true of every plank set ever
             * logged, so finishing a workout would have deleted the holds along
             * with the empty slots. See `isUntouched`.
             */
            val untouched = rows.filter { it.isUntouched(entry.trackingType) }
            untouched.forEach { dao.deleteSet(it) }
            val kept = rows - untouched.toSet()
            val renumbered = kept.mapIndexedNotNull { index, row ->
                row.takeIf { it.position != index }?.copy(position = index)
            }
            if (renumbered.isNotEmpty()) dao.updateSets(renumbered)
        }
        dao.updateSession(
            session.copy(finishedAt = finishedAt.coerceAtLeast(session.startedAt), rest = null),
        )
        true
    }

    /** Saves the editable parts of a session. Its id and program link are fixed. */
    suspend fun updateSession(session: WorkoutSession) = db.withTransaction {
        val stored = dao.sessionById(session.id) ?: return@withTransaction
        dao.updateSession(
            session.copy(
                programId = stored.programId,
                programName = stored.programName,
                rest = stored.rest.takeIf { session.isActive },
                finishedAt = session.finishedAt?.coerceAtLeast(session.startedAt),
            ),
        )
    }

    /**
     * Throws the session away entirely — used by *Discard workout*, and by
     * deleting a workout from History. This is the one place in the module that
     * removes logged sets, and it only ever happens on an explicit, confirmed ask.
     */
    suspend fun deleteSession(sessionId: Long) = db.withTransaction {
        val session = dao.sessionById(sessionId) ?: return@withTransaction
        dao.deleteSetsForSession(sessionId)
        dao.deleteWorkoutExercisesFor(sessionId)
        dao.deleteSession(session)
    }

    private suspend fun renumberWorkoutExercises(sessionId: Long) {
        val rows = dao.workoutExercisesFor(sessionId)
        val renumbered = rows.mapIndexedNotNull { index, row ->
            row.takeIf { it.position != index }?.copy(position = index)
        }
        if (renumbered.isNotEmpty()) dao.updateWorkoutExercises(renumbered)
    }

    private companion object {
        /** A guard against a pathological `targetSets`, not a real-world limit. */
        const val MaxPreparedSets = 20
        const val DefaultWorkoutName = "Workout"
    }
}
