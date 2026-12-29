package com.squid.orbit.feature.ai.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * `orbit-ai.db` — the AI module's own database file.
 *
 * Fifth of five, and deliberately outside the set that gets backed up. See
 * `AiEntities` for why that separation is structural rather than a rule
 * somebody has to remember.
 *
 * No destructive fallback. Every future schema change adds a `Migration` in
 * `AiMigrations.kt` and bumps the version here.
 */
@Database(
    entities = [AiSettings::class],
    version = 1,
    exportSchema = false,
)
abstract class AiDatabase : RoomDatabase() {

    abstract fun aiDao(): AiDao

    companion object {
        @Volatile
        private var instance: AiDatabase? = null

        fun get(context: Context): AiDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AiDatabase::class.java,
                    "orbit-ai.db",
                )
                    .addMigrations(*AiMigrations)
                    .build()
                    .also { instance = it }
            }
    }
}
