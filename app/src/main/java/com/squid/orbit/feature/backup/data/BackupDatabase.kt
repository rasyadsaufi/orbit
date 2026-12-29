package com.squid.orbit.feature.backup.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * `orbit-backup.db` — the fourth database, and the only one that is never itself
 * backed up.
 *
 * It holds this device's settings, the connected account and its cached view of
 * the backup folder. None of that belongs in an archive: an archive containing a record of
 * its own creation would, on restore, overwrite the very rows that say what was
 * just restored, and a backup taken on one phone would tell another phone that
 * *it* had synced. So [com.squid.orbit.feature.backup.domain.BackupModule] lists
 * three modules and this file is not one of them.
 *
 * No destructive fallback, deliberately — same rule as the other three. Every
 * future schema change adds a `Migration` in `BackupMigrations.kt` and bumps the
 * version here.
 *
 * ## Why this starts at 2
 *
 * Version 1 went out in three different shapes while the number stayed at 1,
 * which is a mistake Room catches on open and refuses to work around. The 1 → 2
 * migration exists to carry those devices across; see `BackupMigrations.kt`.
 * Version 3 adds the owner's display name.
 */
@Database(
    entities = [
        BackupSettings::class,
        CloudAccountRow::class,
        KnownBackupRow::class,
    ],
    version = 3,
    exportSchema = false,
)
@TypeConverters(BackupConverters::class)
abstract class BackupDatabase : RoomDatabase() {

    abstract fun backupDao(): BackupDao

    companion object {
        const val FileName = "orbit-backup.db"

        @Volatile
        private var instance: BackupDatabase? = null

        fun get(context: Context): BackupDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    BackupDatabase::class.java,
                    FileName,
                )
                    .addMigrations(*BackupMigrations)
                    .build()
                    .also { instance = it }
            }
    }
}
