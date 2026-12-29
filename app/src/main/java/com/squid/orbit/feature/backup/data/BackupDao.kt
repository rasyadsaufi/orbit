package com.squid.orbit.feature.backup.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.TypeConverter
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Stored as the enum name, never the ordinal — see `GymDao` for the reasoning. */
class BackupConverters {

    @TypeConverter
    fun frequencyToString(value: BackupFrequency): String = value.name

    @TypeConverter
    fun stringToFrequency(value: String): BackupFrequency =
        runCatching { BackupFrequency.valueOf(value) }.getOrDefault(BackupFrequency.WEEKLY)
}

/**
 * One DAO for the backup module.
 *
 * Everything here is small — one settings row, a handful of accounts, a cached
 * listing — so it is all observed whole, the way Money and Gym do it.
 */
@Dao
interface BackupDao {

    // --------------------------------------------------------------- settings

    // No Kotlin default arguments anywhere in this DAO: Room generates the
    // implementation of each function, and a default value is one more thing
    // that has to survive that generation intact. The single row's id is a
    // constant on the entity; callers pass it.
    @Query("SELECT * FROM backup_settings WHERE id = :id")
    fun observeSettings(id: Long): Flow<BackupSettings?>

    @Query("SELECT * FROM backup_settings WHERE id = :id")
    suspend fun settings(id: Long): BackupSettings?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSettingsIfAbsent(settings: BackupSettings)

    @Upsert
    suspend fun upsertSettings(settings: BackupSettings)

    // --------------------------------------------------------------- accounts

    @Query("SELECT * FROM cloud_accounts WHERE isActive = 1 LIMIT 1")
    fun observeActiveAccount(): Flow<CloudAccountRow?>

    @Query("SELECT * FROM cloud_accounts WHERE isActive = 1 LIMIT 1")
    suspend fun activeAccount(): CloudAccountRow?

    @Upsert
    suspend fun upsertAccount(account: CloudAccountRow)

    @Query("UPDATE cloud_accounts SET isActive = (accountId = :accountId)")
    suspend fun makeActive(accountId: String)

    @Query("UPDATE cloud_accounts SET isActive = 0")
    suspend fun clearActiveAccount()

    @Query("DELETE FROM cloud_accounts WHERE accountId = :accountId")
    suspend fun forgetAccount(accountId: String)

    // --------------------------------------------------------- cached listing

    @Query("SELECT * FROM known_backups WHERE accountId = :accountId ORDER BY createdAt DESC")
    fun observeKnownBackups(accountId: String): Flow<List<KnownBackupRow>>

    @Upsert
    suspend fun upsertKnownBackups(rows: List<KnownBackupRow>)

    @Query("DELETE FROM known_backups WHERE accountId = :accountId AND backupId NOT IN (:keep)")
    suspend fun pruneKnownBackups(accountId: String, keep: List<String>)

    @Query("DELETE FROM known_backups WHERE accountId = :accountId")
    suspend fun forgetKnownBackups(accountId: String)

    @Query("DELETE FROM known_backups WHERE accountId = :accountId AND backupId = :backupId")
    suspend fun forgetKnownBackup(accountId: String, backupId: String)
}
