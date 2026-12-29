package com.squid.orbit.feature.ai.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * One DAO, one row, no queries worth optimising.
 *
 * No Kotlin default arguments anywhere, matching the other four modules: Room
 * generates the implementation of each function and a default value is one more
 * thing that has to survive that generation intact. The single row's id is a
 * constant on the entity and callers pass it.
 */
@Dao
interface AiDao {

    @Query("SELECT * FROM ai_settings WHERE id = :id")
    fun observeSettings(id: Long): Flow<AiSettings?>

    @Query("SELECT * FROM ai_settings WHERE id = :id")
    suspend fun settings(id: Long): AiSettings?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSettingsIfAbsent(settings: AiSettings)

    @Upsert
    suspend fun upsertSettings(settings: AiSettings)
}
