package com.squid.orbit.feature.gym.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.GymRepository
import com.squid.orbit.feature.gym.data.GymSettings
import com.squid.orbit.feature.gym.data.Program
import com.squid.orbit.feature.gym.data.ProgramExercise
import com.squid.orbit.feature.gym.data.WorkoutExercise
import com.squid.orbit.feature.gym.data.WorkoutSession
import com.squid.orbit.feature.gym.data.WorkoutSet
import com.squid.orbit.feature.gym.domain.RestState
import com.squid.orbit.feature.gym.domain.SessionDetail
import com.squid.orbit.feature.gym.domain.active
import com.squid.orbit.feature.gym.domain.buildSessions
import com.squid.orbit.feature.gym.domain.finished
import com.squid.orbit.feature.gym.domain.resolveRestSeconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * One state object for the whole Gym module: the library, the plans, the log and
 * the settings, observed live.
 *
 * Exactly the shape `MoneyState` has, and for the same reason — every screen
 * derives what it needs with the functions in `domain/`, so the weekly volume on
 * Gym home, the total on a workout summary and the figure on Progress are the same
 * number by construction rather than by discipline.
 */
@Immutable
data class GymState(
    val ready: Boolean = false,
    val exercises: List<Exercise> = emptyList(),
    val programs: List<Program> = emptyList(),
    val programExercises: List<ProgramExercise> = emptyList(),
    val sessions: List<SessionDetail> = emptyList(),
    val settings: GymSettings = GymSettings(),
) {
    /** The session being trained right now, if there is one. At most one exists. */
    val activeSession: SessionDetail? get() = sessions.active()

    /** Everything already completed, newest first. */
    val history: List<SessionDetail> get() = sessions.finished()

    fun programOf(id: Long?): Program? = programs.firstOrNull { it.id == id }
    fun exerciseOf(id: Long?): Exercise? = exercises.firstOrNull { it.id == id }
    fun sessionOf(id: Long?): SessionDetail? = sessions.firstOrNull { it.id == id }

    fun linesOf(programId: Long?): List<ProgramExercise> =
        programExercises.filter { it.programId == programId }.sortedBy { it.position }

    /** How many finished sessions a program has produced. Shown on its card. */
    fun sessionCountFor(programId: Long): Int =
        history.count { it.session.programId == programId }
}

/** Bundles the four "reference" flows so the whole state fits in two combines. */
private data class GymLibrary(
    val exercises: List<Exercise>,
    val programs: List<Program>,
    val programExercises: List<ProgramExercise>,
    val settings: GymSettings,
)

class GymViewModel(private val repo: GymRepository) : ViewModel() {

    val state: StateFlow<GymState> = combine(
        combine(
            repo.exercises,
            repo.programs,
            repo.programExercises,
            repo.settings,
        ) { exercises, programs, lines, settings ->
            GymLibrary(exercises, programs, lines, settings ?: GymSettings())
        },
        combine(
            repo.sessions,
            repo.workoutExercises,
            repo.sets,
        ) { sessions, entries, sets -> buildSessions(sessions, entries, sets) },
    ) { library, sessions ->
        GymState(
            ready = true,
            exercises = library.exercises,
            programs = library.programs,
            programExercises = library.programExercises,
            sessions = sessions,
            settings = library.settings,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GymState(),
    )

    /**
     * Which week Gym home is showing: 0 = this week, −1 = last week.
     *
     * Held here rather than in the screen so stepping back three weeks survives a
     * trip into a workout and back.
     */
    private val _weekOffset = MutableStateFlow(0)
    val weekOffset: StateFlow<Int> = _weekOffset.asStateFlow()

    val rest: StateFlow<RestState> = state.map { gym ->
        val active = gym.activeSession ?: return@map RestState()
        repo.recoverRest(active.session) { origin ->
            active.exercises.any { exercise -> exercise.completedSets.any { it.id == origin } }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RestState())

    init {
        viewModelScope.launch { repo.seedIfEmpty() }
    }

    fun stepWeek(delta: Int) {
        _weekOffset.value = _weekOffset.value + delta
    }

    fun resetWeek() {
        _weekOffset.value = 0
    }

    // ------------------------------------------------------------- settings

    fun saveBodyProfile(weightGrams: Long?, heightCm: Int?, onSaved: () -> Unit) = viewModelScope.launch {
        if (repo.saveBodyProfile(weightGrams, heightCm)) onSaved()
    }

    fun clearBodyMeasurement(weight: Boolean) =
        viewModelScope.launch { repo.clearBodyMeasurement(weight) }

    fun updateSettings(settings: GymSettings) =
        viewModelScope.launch { repo.updateSettings(settings) }

    // ------------------------------------------------------------ exercises

    fun addExercise(exercise: Exercise) = viewModelScope.launch { repo.addExercise(exercise) }

    fun updateExercise(exercise: Exercise) =
        viewModelScope.launch { repo.updateExercise(exercise) }

    /** History keeps every set ever logged under it; only the link is removed. */
    fun deleteExercise(exercise: Exercise, onDeleted: () -> Unit) =
        viewModelScope.launch {
            repo.deleteExercise(exercise)
            onDeleted()
        }

    // ------------------------------------------------------------- programs

    fun saveProgram(program: Program, lines: List<ProgramExercise>, onSaved: () -> Unit) =
        viewModelScope.launch {
            repo.saveProgram(program, lines)
            onSaved()
        }

    /** Removes the plan. Workouts already done keep their name and their sets. */
    fun deleteProgram(program: Program) = viewModelScope.launch { repo.deleteProgram(program) }

    fun reorderPrograms(orderedIds: List<Long>) =
        viewModelScope.launch { repo.reorderPrograms(orderedIds) }

    // -------------------------------------------------------------- workouts

    /**
     * Starts a session unless one is already running.
     *
     * The repository is the authority — it checks inside the same transaction that
     * writes the session, so two taps in quick succession cannot produce two
     * workouts. [onBlocked] fires when there was already one, so the screen can
     * offer Resume / Discard instead of silently doing nothing.
     */
    fun startWorkout(
        program: Program?,
        startedAt: Long = System.currentTimeMillis(),
        loggedManually: Boolean = false,
        name: String? = null,
        onStarted: (Long) -> Unit = {},
        onBlocked: (Long) -> Unit = {},
        onProgramRepair: (List<String>) -> Unit = {},
    ) = viewModelScope.launch {
        when (val result = repo.startWorkout(program, startedAt, loggedManually, name)) {
            is GymRepository.StartResult.Started -> {
                onStarted(result.sessionId)
            }

            is GymRepository.StartResult.AlreadyActive -> onBlocked(result.sessionId)
            is GymRepository.StartResult.NeedsProgramRepair -> onProgramRepair(result.exercises)
        }
    }

    fun startPreset(plan: com.squid.orbit.feature.gym.data.NightfallPlan, open: () -> Unit) = viewModelScope.launch {
        when (repo.startWorkout(null, name = plan.title, preset = plan)) {
            is GymRepository.StartResult.NeedsProgramRepair -> Unit
            else -> open()
        }
    }

    fun addExerciseToSession(sessionId: Long, exercise: Exercise) =
        viewModelScope.launch { repo.addExerciseToSession(sessionId, exercise) }

    fun updateWorkoutExercise(row: WorkoutExercise) =
        viewModelScope.launch { repo.updateWorkoutExercise(row) }

    fun removeWorkoutExercise(row: WorkoutExercise) =
        viewModelScope.launch { repo.removeWorkoutExercise(row) }

    fun reorderWorkoutExercises(sessionId: Long, orderedIds: List<Long>) =
        viewModelScope.launch { repo.reorderWorkoutExercises(sessionId, orderedIds) }

    fun addSet(workoutExerciseId: Long) = viewModelScope.launch { repo.addSet(workoutExerciseId) }

    fun editSet(setId: Long, change: (WorkoutSet) -> WorkoutSet) =
        viewModelScope.launch { repo.editSet(setId, change = change) }

    fun deleteSet(set: WorkoutSet) = viewModelScope.launch { repo.deleteSet(set) }

    fun setCompleted(setId: Long, completed: Boolean) = viewModelScope.launch {
        repo.editSet(setId, autoRest = true) { it.copy(completed = completed) }
    }

    /**
     * The rest the timer would start at for a given exercise, right now.
     *
     * Levels 2 → 1 of the hierarchy, resolved against live settings. The rest
     * sheet opens on this value so the presets show what is about to happen
     * rather than an arbitrary default.
     */
    fun restSecondsForExercise(exerciseRestSeconds: Int): Int {
        val resolved = resolveRestSeconds(
            exerciseRestSeconds,
            state.value.settings.defaultRestSeconds,
        )
        return if (resolved > 0) resolved else DefaultManualRestSeconds
    }

    /**
     * Finishes the session.
     *
     * A session that was typed in after the fact has no honest duration — nobody
     * was holding a stopwatch last Tuesday — so its end is recorded as its start
     * and the UI shows "—" rather than inventing a plausible-looking 52 minutes.
     */
    fun finishWorkout(session: WorkoutSession, onFinished: (Long) -> Unit = {}) =
        viewModelScope.launch {
            val finishedAt = if (session.loggedManually) {
                session.startedAt
            } else {
                System.currentTimeMillis()
            }
            if (repo.finishWorkout(session.id, finishedAt)) {
                onFinished(session.id)
            }
        }

    fun updateSession(session: WorkoutSession) =
        viewModelScope.launch { repo.updateSession(session) }

    /** Discard, and delete-from-history. Always behind an explicit confirmation. */
    fun deleteSession(sessionId: Long, onDeleted: () -> Unit = {}) = viewModelScope.launch {
        repo.deleteSession(sessionId)
        onDeleted()
    }

    // ----------------------------------------------------------- rest timer

    fun nudgeRest(sessionId: Long, deltaSeconds: Int) = viewModelScope.launch {
        repo.nudgeRest(sessionId, deltaSeconds)
    }

    fun startManualRest(sessionId: Long, seconds: Int) = viewModelScope.launch {
        repo.startManualRest(sessionId, seconds)
    }

    fun clearRest(sessionId: Long) = viewModelScope.launch {
        repo.clearRest(sessionId)
    }

    private companion object {
        /** Where the manual sheet opens when rest timers are switched off entirely. */
        const val DefaultManualRestSeconds = 90
    }

    class Factory(private val repo: GymRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(GymViewModel::class.java)) {
                "Unknown ViewModel: ${modelClass.name}"
            }
            return GymViewModel(repo) as T
        }
    }
}
