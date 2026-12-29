package com.squid.orbit.feature.gym.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.TypeConverter
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Enums are stored as their names, never their ordinals.
 *
 * An ordinal column breaks the moment someone reorders the enum; a name column
 * survives it, and an unknown name (a row written by a newer build, then opened by
 * an older one) degrades to a sane default instead of throwing.
 */
class GymConverters {

    @TypeConverter
    fun unitToString(value: WeightUnit): String = value.name

    @TypeConverter
    fun stringToUnit(value: String): WeightUnit =
        runCatching { WeightUnit.valueOf(value) }.getOrDefault(WeightUnit.KG)

    @TypeConverter
    fun muscleToString(value: MuscleGroup): String = value.name

    @TypeConverter
    fun stringToMuscle(value: String): MuscleGroup =
        runCatching { MuscleGroup.valueOf(value) }.getOrDefault(MuscleGroup.OTHER)

    @TypeConverter
    fun trackingToString(value: TrackingType): String = value.name

    /**
     * An unknown tracking type degrades to weight-and-reps rather than throwing.
     *
     * That is the shape most movements have, and a row written by a newer build
     * and opened by an older one should render as something ordinary rather than
     * crash the library screen.
     */
    @TypeConverter
    fun stringToTracking(value: String): TrackingType =
        runCatching { TrackingType.valueOf(value) }.getOrDefault(TrackingType.WEIGHT_REPS)

    @TypeConverter
    fun equipmentToString(value: Equipment): String = value.name

    @TypeConverter
    fun stringToEquipment(value: String): Equipment =
        runCatching { Equipment.valueOf(value) }.getOrDefault(Equipment.OTHER)

    // ------------------------------------------------------------ nutrition

    @TypeConverter
    fun mealTypeToString(value: MealType): String = value.name

    @TypeConverter
    fun stringToMealType(value: String): MealType =
        runCatching { MealType.valueOf(value) }.getOrDefault(MealType.SNACK)

    @TypeConverter
    fun basisToString(value: NutritionBasis): String = value.name

    @TypeConverter
    fun stringToBasis(value: String): NutritionBasis =
        runCatching { NutritionBasis.valueOf(value) }.getOrDefault(NutritionBasis.PER_100G)

    @TypeConverter
    fun sourceTypeToString(value: FoodSourceType): String = value.name

    @TypeConverter
    fun stringToSourceType(value: String): FoodSourceType =
        runCatching { FoodSourceType.valueOf(value) }.getOrDefault(FoodSourceType.CUSTOM)

    /**
     * A food's alternative names, as one delimited string.
     *
     * Newline-delimited rather than comma-delimited because a food name may well
     * contain a comma — "Nasi lemak, with egg" — and a delimiter that can appear
     * inside the values is a bug waiting for the right input.
     */
    @TypeConverter
    fun aliasesToString(value: List<String>): String =
        value.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    @TypeConverter
    fun stringToAliases(value: String): List<String> =
        value.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * One DAO for the whole module, following the Money module's shape: the UI gets a
 * few observed lists and every figure is derived from them in Kotlin
 * (`domain/WorkoutCalc.kt`) rather than in aggregate SQL.
 *
 * At personal-training scale — a few hundred sessions, a few thousand sets — that
 * is fast, and it means the volume on Gym home, the volume on Progress and the
 * volume in a workout summary are literally the same function.
 */
@Dao
interface GymDao {

    // ------------------------------------------------------------- observed

    @Query("SELECT * FROM exercises ORDER BY name COLLATE NOCASE ASC")
    fun observeExercises(): Flow<List<Exercise>>

    @Query("SELECT * FROM programs ORDER BY sortOrder ASC, createdAt ASC")
    fun observePrograms(): Flow<List<Program>>

    @Query("SELECT * FROM program_exercises ORDER BY programId ASC, position ASC")
    fun observeProgramExercises(): Flow<List<ProgramExercise>>

    @Query("SELECT * FROM workout_sessions ORDER BY startedAt DESC")
    fun observeSessions(): Flow<List<WorkoutSession>>

    @Query("SELECT * FROM workout_exercises ORDER BY sessionId ASC, position ASC")
    fun observeWorkoutExercises(): Flow<List<WorkoutExercise>>

    @Query("SELECT * FROM workout_sets ORDER BY workoutExerciseId ASC, position ASC")
    fun observeSets(): Flow<List<WorkoutSet>>

    @Query("SELECT * FROM gym_settings WHERE id = :id LIMIT 1")
    fun observeSettings(id: Long): Flow<GymSettings?>

    // ------------------------------------------------------------ exercises

    @Query("SELECT COUNT(*) FROM exercises")
    suspend fun countExercises(): Int

    /** One-shot read, used by seeding to resolve starter lines to real ids. */
    @Query("SELECT * FROM exercises")
    suspend fun allExercisesOnce(): List<Exercise>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExercises(exercises: List<Exercise>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExercise(exercise: Exercise): Long

    @Update
    suspend fun updateExercise(exercise: Exercise)

    @Delete
    suspend fun deleteExercise(exercise: Exercise)

    @Query("SELECT * FROM exercises WHERE id = :exerciseId LIMIT 1")
    suspend fun exerciseById(exerciseId: Long): Exercise?

    /** A deleted exercise must not take logged sets with it — only the link goes. */
    @Query("UPDATE workout_exercises SET exerciseId = NULL WHERE exerciseId = :exerciseId")
    suspend fun detachExerciseFromWorkouts(exerciseId: Long)

    @Query("UPDATE program_exercises SET exerciseId = NULL WHERE exerciseId = :exerciseId")
    suspend fun detachExerciseFromPrograms(exerciseId: Long)

    /** Keeps every program line's label in step with a rename. */
    @Query("UPDATE program_exercises SET exerciseName = :name, trackingType = :trackingType WHERE exerciseId = :exerciseId")
    suspend fun snapshotExerciseInPrograms(exerciseId: Long, name: String, trackingType: TrackingType)

    // ------------------------------------------------------------- programs

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProgram(program: Program): Long

    @Update
    suspend fun updateProgram(program: Program)

    @Update
    suspend fun updatePrograms(programs: List<Program>)

    @Delete
    suspend fun deleteProgram(program: Program)

    @Query("SELECT * FROM programs WHERE id = :programId LIMIT 1")
    suspend fun programById(programId: Long): Program?

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM programs")
    suspend fun maxProgramSortOrder(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProgramExercises(lines: List<ProgramExercise>)

    @Query("SELECT * FROM program_exercises WHERE programId = :programId ORDER BY position ASC")
    suspend fun programExercises(programId: Long): List<ProgramExercise>

    @Query("DELETE FROM program_exercises WHERE programId = :programId")
    suspend fun deleteProgramExercises(programId: Long)

    /** History keeps the program's *name*; only the live link is cleared. */
    @Query("UPDATE workout_sessions SET programId = NULL WHERE programId = :programId")
    suspend fun detachProgramFromSessions(programId: Long)

    // ------------------------------------------------------------- sessions

    @Query("SELECT * FROM workout_sessions WHERE finishedAt IS NULL ORDER BY startedAt DESC LIMIT 1")
    suspend fun activeSession(): WorkoutSession?

    @Query("SELECT * FROM workout_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun sessionById(sessionId: Long): WorkoutSession?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: WorkoutSession): Long

    @Update
    suspend fun updateSession(session: WorkoutSession)

    @Delete
    suspend fun deleteSession(session: WorkoutSession)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorkoutExercise(row: WorkoutExercise): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorkoutExercises(rows: List<WorkoutExercise>)

    @Update
    suspend fun updateWorkoutExercise(row: WorkoutExercise)

    @Update
    suspend fun updateWorkoutExercises(rows: List<WorkoutExercise>)

    @Delete
    suspend fun deleteWorkoutExercise(row: WorkoutExercise)

    @Query("SELECT * FROM workout_exercises WHERE id = :id LIMIT 1")
    suspend fun workoutExerciseById(id: Long): WorkoutExercise?

    @Query("SELECT * FROM workout_exercises WHERE sessionId = :sessionId ORDER BY position ASC")
    suspend fun workoutExercisesFor(sessionId: Long): List<WorkoutExercise>

    @Query("SELECT COALESCE(MAX(position), -1) FROM workout_exercises WHERE sessionId = :sessionId")
    suspend fun maxWorkoutExercisePosition(sessionId: Long): Int

    // ----------------------------------------------------------------- sets

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSet(set: WorkoutSet): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSets(sets: List<WorkoutSet>)

    @Update
    suspend fun updateSet(set: WorkoutSet)

    @Update
    suspend fun updateSets(sets: List<WorkoutSet>)

    @Delete
    suspend fun deleteSet(set: WorkoutSet)

    @Query("SELECT * FROM workout_sets WHERE id = :id LIMIT 1")
    suspend fun setById(id: Long): WorkoutSet?

    @Query("SELECT * FROM workout_sets WHERE workoutExerciseId = :workoutExerciseId ORDER BY position ASC")
    suspend fun setsFor(workoutExerciseId: Long): List<WorkoutSet>

    @Query("DELETE FROM workout_sets WHERE workoutExerciseId = :workoutExerciseId")
    suspend fun deleteSetsFor(workoutExerciseId: Long)

    @Query(
        """
        DELETE FROM workout_sets
        WHERE workoutExerciseId IN (SELECT id FROM workout_exercises WHERE sessionId = :sessionId)
        """,
    )
    suspend fun deleteSetsForSession(sessionId: Long)

    @Query("DELETE FROM workout_exercises WHERE sessionId = :sessionId")
    suspend fun deleteWorkoutExercisesFor(sessionId: Long)

    // ------------------------------------------------------------- settings

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(settings: GymSettings)

    @Query("SELECT * FROM gym_settings WHERE id = :id LIMIT 1")
    suspend fun settingsOnce(id: Long): GymSettings?
}
