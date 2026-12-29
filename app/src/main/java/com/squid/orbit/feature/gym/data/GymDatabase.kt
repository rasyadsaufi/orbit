package com.squid.orbit.feature.gym.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * `orbit-gym.db` — the Gym module's own database file.
 *
 * ## Why not a second set of tables inside `orbit-money.db`
 *
 * Because the money database holds financial history that must never be put at
 * risk by a change in an unrelated module. Sharing one file would mean every Gym
 * schema change bumps the *money* database's version and runs a migration against
 * the user's transactions. A separate file makes that impossible by construction:
 * nothing in this module opens, alters or migrates `orbit-money.db`.
 *
 * ## No destructive fallback
 *
 * Deliberately absent, matching [com.squid.orbit.feature.money.data.MoneyDatabase].
 * A training log is real history too. Every future schema change adds a
 * `Migration` in `GymMigrations.kt` and bumps the version here.
 *
 * ## Version 2 — nutrition
 *
 * The food catalogue and diary live here rather than in a database of their own:
 * what you ate and what you lifted are one subject, read on adjacent screens. The
 * 1 → 2 migration is purely additive — see `GymMigrations.kt` — so every workout
 * recorded under version 1 survives untouched.
 *
 * ## Version 3 — tracking types and the body profile
 *
 * Seven added columns: how each movement is measured, a target hold for the
 * time-based ones, seconds and metres on a set, and the auto-rest toggle and
 * height on the settings row. Additive as well — nothing is dropped, renamed or
 * retyped — and the migration then *audits* the exercises already on the device
 * rather than leaving them all as weight-and-reps.
 */
@Database(
    entities = [
        Exercise::class,
        Program::class,
        ProgramExercise::class,
        WorkoutSession::class,
        WorkoutExercise::class,
        WorkoutSet::class,
        GymSettings::class,
        Food::class,
        FoodLog::class,
        NutritionGoal::class,
        MealTemplate::class,
        MealTemplateItem::class,
    ],
    version = 5,
    exportSchema = false,
)
@TypeConverters(GymConverters::class)
abstract class GymDatabase : RoomDatabase() {

    abstract fun gymDao(): GymDao

    abstract fun nutritionDao(): NutritionDao

    companion object {
        @Volatile
        private var instance: GymDatabase? = null

        fun get(context: Context): GymDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    GymDatabase::class.java,
                    "orbit-gym.db",
                )
                    .addMigrations(*GymMigrations)
                    .build()
                    .also { instance = it }
            }
    }
}
