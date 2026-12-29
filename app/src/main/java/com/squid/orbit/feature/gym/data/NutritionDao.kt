package com.squid.orbit.feature.gym.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * The nutrition half of the Gym module's persistence.
 *
 * ## What is observed and what is queried
 *
 * The diary is observed **one day at a time**: opening a date reads that date, not
 * a year of meals. The catalogue is queried on demand — searching hits an indexed
 * `LIKE` over `searchIndex` rather than pulling every food into memory to filter,
 * which is what keeps search usable as the catalogue grows from dozens of foods to
 * the thousands the import path is designed for.
 *
 * Recent and frequent foods are **derived from the diary**, not counted into a
 * column. A `timesUsed` counter is a second source of truth that drifts the first
 * time an entry is deleted; `GROUP BY foodId` over the log cannot.
 */
@Dao
interface NutritionDao {
    @Query("SELECT DISTINCT epochDay FROM food_logs")
    fun hunterMealDays(): Flow<List<Long>>

    // ----------------------------------------------------------- catalogue

    @Query("SELECT * FROM foods ORDER BY name COLLATE NOCASE ASC")
    fun observeFoods(): Flow<List<Food>>

    @Query("SELECT * FROM foods WHERE id = :foodId LIMIT 1")
    suspend fun foodById(foodId: Long): Food?

    @Query("SELECT * FROM foods WHERE externalId = :externalId LIMIT 1")
    suspend fun foodByExternalId(externalId: String): Food?

    @Query("SELECT COUNT(*) FROM foods")
    suspend fun countFoods(): Int

    /**
     * Name, Malay name, brand and every alias in one indexed match.
     *
     * `searchIndex` is a lower-cased concatenation of all of them, maintained on
     * write, so "nasi", "rice" and "prata" are one query rather than four.
     */
    @Query(
        """
        SELECT * FROM foods
        WHERE searchIndex LIKE :pattern ESCAPE '\'
        ORDER BY name COLLATE NOCASE ASC
        LIMIT :limit
        """,
    )
    suspend fun searchFoods(pattern: String, limit: Int): List<Food>

    @Query("SELECT * FROM foods WHERE isCustom = 1 ORDER BY updatedAt DESC")
    fun observeCustomFoods(): Flow<List<Food>>

    @Query("SELECT * FROM foods WHERE favourite = 1 ORDER BY name COLLATE NOCASE ASC")
    fun observeFavouriteFoods(): Flow<List<Food>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFood(food: Food): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFoods(foods: List<Food>)

    @Update
    suspend fun updateFood(food: Food)

    @Delete
    suspend fun deleteFood(food: Food)

    @Query("UPDATE foods SET favourite = :favourite, updatedAt = :now WHERE id = :foodId")
    suspend fun setFavourite(foodId: Long, favourite: Boolean, now: Long)

    /**
     * A deleted food must not take the diary with it.
     *
     * Only the link is cleared; every logged entry keeps its own name and its own
     * nutrition snapshot, so last month's totals do not move.
     */
    @Query("UPDATE food_logs SET foodId = NULL WHERE foodId = :foodId")
    suspend fun detachFoodFromLogs(foodId: Long)

    @Query("UPDATE meal_template_items SET foodId = NULL WHERE foodId = :foodId")
    suspend fun detachFoodFromTemplates(foodId: Long)

    @Query("SELECT COUNT(*) FROM food_logs WHERE foodId = :foodId")
    suspend fun countLogsFor(foodId: Long): Int

    // --------------------------------------------------------------- diary

    @Query(
        """
        SELECT * FROM food_logs
        WHERE epochDay = :epochDay
        ORDER BY mealType ASC, loggedAt ASC, id ASC
        """,
    )
    fun observeLogsOn(epochDay: Long): Flow<List<FoodLog>>

    @Query("SELECT * FROM food_logs WHERE id = :logId LIMIT 1")
    suspend fun logById(logId: Long): FoodLog?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: FoodLog): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLogs(logs: List<FoodLog>)

    @Update
    suspend fun updateLog(log: FoodLog)

    @Delete
    suspend fun deleteLog(log: FoodLog)

    /**
     * Distinct foods, most recently eaten first.
     *
     * `MAX(loggedAt)` per food, so a food eaten yesterday and again today appears
     * once, at today's position. Entries whose food has since been deleted are
     * excluded — there is nothing to log again.
     */
    @Query(
        """
        SELECT f.* FROM foods f
        INNER JOIN (
            SELECT foodId, MAX(loggedAt) AS lastUsed
            FROM food_logs
            WHERE foodId IS NOT NULL
            GROUP BY foodId
        ) recent ON recent.foodId = f.id
        ORDER BY recent.lastUsed DESC
        LIMIT :limit
        """,
    )
    fun observeRecentFoods(limit: Int): Flow<List<Food>>

    /**
     * Foods by how often they have been logged.
     *
     * Derived the same way and for the same reason — no counter column to drift.
     */
    @Query(
        """
        SELECT f.* FROM foods f
        INNER JOIN (
            SELECT foodId, COUNT(*) AS uses
            FROM food_logs
            WHERE foodId IS NOT NULL
            GROUP BY foodId
        ) freq ON freq.foodId = f.id
        ORDER BY freq.uses DESC, f.name COLLATE NOCASE ASC
        LIMIT :limit
        """,
    )
    fun observeFrequentFoods(limit: Int): Flow<List<Food>>

    /** Days that have at least one entry, for marking the date picker later. */
    @Query("SELECT DISTINCT epochDay FROM food_logs ORDER BY epochDay DESC LIMIT :limit")
    suspend fun loggedDays(limit: Int): List<Long>

    // --------------------------------------------------------------- goals

    @Query("SELECT * FROM nutrition_goals WHERE id = :id LIMIT 1")
    fun observeGoal(id: Long): Flow<NutritionGoal?>

    @Query("SELECT * FROM nutrition_goals WHERE id = :id LIMIT 1")
    suspend fun goalOnce(id: Long): NutritionGoal?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGoal(goal: NutritionGoal)

    // ----------------------------------------------------------- templates

    @Query("SELECT * FROM meal_templates ORDER BY name COLLATE NOCASE ASC")
    fun observeTemplates(): Flow<List<MealTemplate>>

    @Query("SELECT * FROM meal_template_items ORDER BY templateId ASC, position ASC")
    fun observeTemplateItems(): Flow<List<MealTemplateItem>>

    @Query("SELECT * FROM meal_template_items WHERE templateId = :templateId ORDER BY position ASC")
    suspend fun templateItems(templateId: Long): List<MealTemplateItem>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTemplate(template: MealTemplate): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTemplateItems(items: List<MealTemplateItem>)

    @Query("DELETE FROM meal_template_items WHERE templateId = :templateId")
    suspend fun deleteTemplateItems(templateId: Long)

    @Delete
    suspend fun deleteTemplate(template: MealTemplate)
}
