package com.squid.orbit.feature.backup.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migrations for `orbit-backup.db`.
 *
 * ## Why there is a 1 → 2 at all
 *
 * Because version 1 was shipped three different ways, which is my fault. The
 * first cut of this module had a `sync_revisions` table and a `localRevision`
 * column on `backup_settings`, both belonging to a sync engine that was later
 * removed; `reauthRequired` was added afterwards. All of that happened while
 * the version number stayed at 1.
 *
 * Room does not let that slide, and it is right not to. It stores a hash of the
 * schema in `room_master_table` and compares it on open, so a database created
 * by any of those earlier builds fails with *"Room cannot verify the data
 * integrity"* the first time something touches it — which, for this module, is
 * the moment the Data Backup screen opens.
 *
 * Version 2 exists to give those devices a way forward. On a phone that never
 * ran an earlier build there is no database yet, and Room creates the version 2
 * schema directly without any of this running.
 *
 * ## Why it rebuilds the table rather than altering it
 *
 * `localRevision` has to go, and SQLite could not drop a column until 3.35,
 * which is Android 14 — well above this app's minimum. The portable answer is
 * the old one: make the new table, copy what belongs in it, drop the old, take
 * its name.
 *
 * The copy is driven by `PRAGMA table_info` rather than a fixed column list,
 * because the migration has to cope with all three shapes version 1 ever had
 * and cannot know which one it is looking at. Columns the two tables share come
 * across; a `NOT NULL` column the old table never had is written with the same
 * default the entity declares, because SQLite will not accept the row
 * otherwise and Room's generated DDL carries no `DEFAULT` clauses.
 *
 * Nothing here is irreplaceable — a backup schedule, a retention choice, a
 * record of the last run — but losing somebody's settings during an update is
 * still a rude thing to do when carrying them over costs one `INSERT`.
 *
 * `cloud_accounts` and `known_backups` are untouched: their shape never
 * changed.
 */
val MIGRATION_BACKUP_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // The sync engine is gone. Its table goes with it.
        db.execSQL("DROP TABLE IF EXISTS `sync_revisions`")

        // These never changed shape, but creating-if-absent rules out a device
        // whose earlier build somehow lacked one.
        db.execSQL(CreateAccountsV2)
        db.execSQL(CreateKnownBackupsV2)

        val existing = columnsOf(db, "backup_settings")
        if (existing.isEmpty()) {
            db.execSQL(CreateSettingsV2)
            return
        }

        /*
         * Every column of the new table gets something: the old value where
         * there was one, the entity's own default where the column is new and
         * NOT NULL, and nothing at all where it is nullable.
         */
        val selected = mutableListOf<String>()
        val targets = mutableListOf<String>()
        for (column in SettingsColumnsV2) {
            when {
                column in existing -> {
                    targets += "`$column`"
                    selected += "`$column`"
                }

                SettingsDefaults.containsKey(column) -> {
                    targets += "`$column`"
                    selected += SettingsDefaults.getValue(column)
                }
                // Nullable and absent: leave it out and let it be null.
            }
        }

        db.execSQL("ALTER TABLE `backup_settings` RENAME TO `backup_settings_old`")
        db.execSQL(CreateSettingsV2)
        db.execSQL(
            "INSERT INTO `backup_settings` (${targets.joinToString(", ")}) " +
                "SELECT ${selected.joinToString(", ")} FROM `backup_settings_old`",
        )
        db.execSQL("DROP TABLE `backup_settings_old`")
    }
}

/**
 * Adds the owner's display name.
 *
 * A plain `ADD COLUMN`, which is all SQLite needs and all Room expects. The
 * `DEFAULT ''` is required — SQLite refuses to add a `NOT NULL` column without
 * one — and does not upset Room's schema check, because the entity declares no
 * default of its own and Room only compares defaults when the entity has one.
 *
 * Empty means "never configured", which the greeting reads as `Owner`.
 */
val MIGRATION_BACKUP_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `backup_settings` ADD COLUMN `displayName` TEXT NOT NULL DEFAULT ''")
    }
}

val BackupMigrations: Array<Migration> = arrayOf(MIGRATION_BACKUP_1_2, MIGRATION_BACKUP_2_3)

/**
 * The version 2 shape of `backup_settings`, copied exactly from the DDL Room
 * generates for the current entity.
 *
 * Exactly, because a migration that leaves a column nullable where Room expects
 * `NOT NULL` passes the migration and then fails the identity check on the next
 * open — the same crash, one step later and much harder to place.
 */
private const val CreateSettingsV2 =
    "CREATE TABLE IF NOT EXISTS `backup_settings` (" +
        "`id` INTEGER NOT NULL, " +
        "`autoBackupEnabled` INTEGER NOT NULL, " +
        "`frequency` TEXT NOT NULL, " +
        "`wifiOnly` INTEGER NOT NULL, " +
        "`whileChargingOnly` INTEGER NOT NULL, " +
        "`includeMoney` INTEGER NOT NULL, " +
        "`includeGym` INTEGER NOT NULL, " +
        "`includeNotes` INTEGER NOT NULL, " +
        "`includeNotesMedia` INTEGER NOT NULL, " +
        "`retentionKeepCount` INTEGER NOT NULL, " +
        "`deviceInstallId` TEXT NOT NULL, " +
        "`lastBackupAt` INTEGER, " +
        "`lastBackupName` TEXT, " +
        "`lastBackupSizeBytes` INTEGER, " +
        "`lastFailureAt` INTEGER, " +
        "`lastFailureMessage` TEXT, " +
        "`reauthRequired` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`))"

private const val CreateAccountsV2 =
    "CREATE TABLE IF NOT EXISTS `cloud_accounts` (" +
        "`accountId` TEXT NOT NULL, " +
        "`email` TEXT, " +
        "`displayName` TEXT, " +
        "`connectedAt` INTEGER NOT NULL, " +
        "`isActive` INTEGER NOT NULL, " +
        "PRIMARY KEY(`accountId`))"

private const val CreateKnownBackupsV2 =
    "CREATE TABLE IF NOT EXISTS `known_backups` (" +
        "`accountId` TEXT NOT NULL, " +
        "`backupId` TEXT NOT NULL, " +
        "`name` TEXT NOT NULL, " +
        "`sizeBytes` INTEGER NOT NULL, " +
        "`createdAt` INTEGER NOT NULL, " +
        "`deviceInstallId` TEXT, " +
        "`deviceLabel` TEXT, " +
        "`seenAt` INTEGER NOT NULL, " +
        "PRIMARY KEY(`accountId`, `backupId`))"

/** Every column version 2 has, in the order the table declares them. */
private val SettingsColumnsV2 = listOf(
    "id",
    "autoBackupEnabled",
    "frequency",
    "wifiOnly",
    "whileChargingOnly",
    "includeMoney",
    "includeGym",
    "includeNotes",
    "includeNotesMedia",
    "retentionKeepCount",
    "deviceInstallId",
    "lastBackupAt",
    "lastBackupName",
    "lastBackupSizeBytes",
    "lastFailureAt",
    "lastFailureMessage",
    "reauthRequired",
)

/**
 * SQL literals for the `NOT NULL` columns, matching [BackupSettings]' own
 * defaults.
 *
 * Only consulted for a column the old table did not have. Nullable columns are
 * deliberately absent: there is nothing to say about a value that is allowed to
 * be missing.
 */
private val SettingsDefaults: Map<String, String> = mapOf(
    "id" to BackupSettings.RowId.toString(),
    "autoBackupEnabled" to "0",
    "frequency" to "'${BackupFrequency.WEEKLY.name}'",
    "wifiOnly" to "1",
    "whileChargingOnly" to "0",
    "includeMoney" to "1",
    "includeGym" to "1",
    "includeNotes" to "1",
    "includeNotesMedia" to "1",
    "retentionKeepCount" to "5",
    "deviceInstallId" to "''",
    "reauthRequired" to "0",
)

/** The column names a table actually has right now, whatever version made it. */
private fun columnsOf(db: SupportSQLiteDatabase, table: String): Set<String> {
    val names = mutableSetOf<String>()
    db.query("PRAGMA table_info(`$table`)").use { cursor ->
        val nameColumn = cursor.getColumnIndex("name")
        if (nameColumn < 0) return names
        while (cursor.moveToNext()) {
            names += cursor.getString(nameColumn)
        }
    }
    return names
}
