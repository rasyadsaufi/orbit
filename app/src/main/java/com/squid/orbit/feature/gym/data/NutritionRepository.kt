package com.squid.orbit.feature.gym.data

import android.content.Context
import androidx.room.withTransaction
import com.squid.orbit.feature.gym.domain.duplicateNameFor
import com.squid.orbit.feature.gym.domain.foodLikePattern
import com.squid.orbit.feature.gym.domain.hasValidNutrition
import com.squid.orbit.feature.gym.domain.nutrientsFor
import com.squid.orbit.feature.gym.domain.snapshotOf
import com.squid.orbit.feature.gym.domain.rankFoods
import com.squid.orbit.feature.gym.domain.withSearchIndex
import kotlinx.coroutines.flow.Flow

/**
 * The nutrition seam over [NutritionDao].
 *
 * Separate from `GymRepository` despite sharing a database, because they share
 * nothing else: one is about sets and programs, the other about food. Splitting
 * them keeps two long files instead of one enormous one, and makes it obvious
 * which half a change belongs to.
 *
 * ## Three rules enforced here
 *
 * 1. **The search index is derived.** Every write goes through `withSearchIndex`,
 *    so the column that search reads can never fall behind the names it
 *    summarises.
 * 2. **Built-in foods are not editable.** [updateFood] refuses them. Wanting a
 *    different version is normal — that is what [duplicateAsCustom] is for.
 * 3. **History is immutable.** Deleting a food detaches it from the diary and
 *    leaves every logged entry, with its snapshot, exactly where it was.
 */
class NutritionRepository(
    private val db: GymDatabase,
    private val appContext: Context,
) {

    private val dao: NutritionDao = db.nutritionDao()

    val foods: Flow<List<Food>> = dao.observeFoods()
    val customFoods: Flow<List<Food>> = dao.observeCustomFoods()
    val favouriteFoods: Flow<List<Food>> = dao.observeFavouriteFoods()
    val goal: Flow<NutritionGoal?> = dao.observeGoal(NutritionGoal.RowId)
    val templates: Flow<List<MealTemplate>> = dao.observeTemplates()

    fun recentFoods(limit: Int = 30): Flow<List<Food>> = dao.observeRecentFoods(limit)

    fun frequentFoods(limit: Int = 30): Flow<List<Food>> = dao.observeFrequentFoods(limit)

    /** One day of the diary. Opening a date reads that date and nothing else. */
    fun logsOn(epochDay: Long): Flow<List<FoodLog>> = dao.observeLogsOn(epochDay)

    // ------------------------------------------------------------ catalogue

    /**
     * Brings the bundled catalogue into the database.
     *
     * Runs on every launch and is cheap when nothing has changed: a food is only
     * written when it is new, or when the file's `revision` is higher than the
     * stored one. Everything the user owns is preserved across an update — the
     * row's id, so diary entries keep pointing at it, its `favourite` flag, and
     * its creation date.
     *
     * Custom foods are untouched by construction: this only ever looks up rows by
     * `externalId`, and a custom food has none.
     *
     * @return how many foods were inserted or updated, and anything the file got
     *         wrong, so a bad edit is visible rather than silent.
     */
    suspend fun syncCatalogue(): CatalogueSync {
        val parsed = FoodCatalogue.load(appContext)
        if (parsed.entries.isEmpty()) {
            return CatalogueSync(0, 0, parsed.skipped)
        }

        var inserted = 0
        var updated = 0

        db.withTransaction {
            for (entry in parsed.entries) {
                val stored = dao.foodByExternalId(entry.externalId)
                if (stored == null) {
                    dao.insertFood(entry.food)
                    inserted++
                    continue
                }
                if (entry.revision <= stored.catalogueRevision) continue

                dao.updateFood(
                    entry.food.copy(
                        id = stored.id,
                        favourite = stored.favourite,
                        createdAt = stored.createdAt,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                updated++
            }
        }

        return CatalogueSync(inserted, updated, parsed.skipped)
    }

    data class CatalogueSync(
        val inserted: Int,
        val updated: Int,
        val problems: List<String>,
    )

    suspend fun foodById(foodId: Long): Food? = dao.foodById(foodId)

    suspend fun countFoods(): Int = dao.countFoods()

    /**
     * Searches name, Malay name, brand and aliases in one indexed query, then
     * ranks the handful of matches in Kotlin.
     *
     * The split is deliberate: SQL is good at finding candidates and bad at
     * deciding that a name starting with the query beats a brand containing it.
     */
    suspend fun searchFoods(query: String, limit: Int = 120): List<Food> {
        val matches = dao.searchFoods(foodLikePattern(query), limit)
        return rankFoods(matches, query)
    }

    /** Creates a food of the user's own. Always custom, always editable. */
    suspend fun createCustomFood(food: Food): Long? {
        val prepared = food.copy(
            isCustom = true,
            sourceType = FoodSourceType.CUSTOM,
            externalId = null,
            catalogueRevision = 0,
            commonRank = 0,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
        ).withSearchIndex()
        if (!hasValidNutrition(prepared)) return null
        return dao.insertFood(prepared)
    }

    /**
     * Saves an edit to a custom food.
     *
     * Refuses built-in foods outright. Reference data that anybody can overwrite
     * in place stops being reference data — and the diary is unaffected either
     * way, because every entry carries its own snapshot.
     *
     * @return false when the food is built-in, missing, or the figures are invalid.
     */
    suspend fun updateCustomFood(food: Food): Boolean = db.withTransaction {
        val stored = dao.foodById(food.id) ?: return@withTransaction false
        if (!stored.isCustom) return@withTransaction false

        val prepared = food.copy(
            id = stored.id,
            isCustom = true,
            sourceType = FoodSourceType.CUSTOM,
            externalId = null,
            createdAt = stored.createdAt,
            updatedAt = System.currentTimeMillis(),
        ).withSearchIndex()
        if (!hasValidNutrition(prepared)) return@withTransaction false

        dao.updateFood(prepared)
        true
    }

    /**
     * Copies a food into an editable one of the user's own.
     *
     * The answer to "the nasi lemak at my mamak is not this nasi lemak": rather
     * than overwriting a reference figure, take a copy and make it yours. The name
     * gets a suffix so the list does not fill with identical entries.
     */
    suspend fun duplicateAsCustom(foodId: Long): Long? = db.withTransaction {
        val original = dao.foodById(foodId) ?: return@withTransaction null
        val existingNames = dao.searchFoods(foodLikePattern(original.name), 50).map { it.name }
        val name = duplicateNameFor(original.name, existingNames).value

        dao.insertFood(
            original.copy(
                id = 0,
                name = name,
                isCustom = true,
                sourceType = FoodSourceType.CUSTOM,
                sourceName = "",
                sourceReference = "Copied from “${original.name}”",
                sourceDate = "",
                externalId = null,
                catalogueRevision = 0,
                commonRank = 0,
                favourite = false,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
            ).withSearchIndex(),
        )
    }

    /**
     * Removes a food from the catalogue without touching the diary.
     *
     * Every entry logged from it keeps its name and its nutrition snapshot; only
     * the link is cleared. A day in March cannot change because a food was
     * deleted in September.
     *
     * Built-in foods cannot be deleted — the next catalogue sync would simply put
     * them back, which would be a confusing thing to watch happen.
     */
    suspend fun deleteCustomFood(foodId: Long): Boolean = db.withTransaction {
        val stored = dao.foodById(foodId) ?: return@withTransaction false
        if (!stored.isCustom) return@withTransaction false
        dao.detachFoodFromLogs(foodId)
        dao.detachFoodFromTemplates(foodId)
        dao.deleteFood(stored)
        true
    }

    suspend fun logCountFor(foodId: Long): Int = dao.countLogsFor(foodId)

    suspend fun setFavourite(foodId: Long, favourite: Boolean) =
        dao.setFavourite(foodId, favourite, System.currentTimeMillis())

    // ---------------------------------------------------------------- diary

    /** Writes one entry. The snapshot is built by the caller via `snapshotOf`. */
    suspend fun addLog(log: FoodLog): Long = dao.insertLog(log)

    suspend fun logById(logId: Long): FoodLog? = dao.logById(logId)

    /**
     * Saves a change to an entry — its quantity, its meal, or its date.
     *
     * The nutrition snapshot on the stored row is carried over unchanged rather
     * than taken from what the caller passed, so an edit can move or rescale an
     * entry but can never rewrite what the food was worth when it was eaten.
     */
    suspend fun updateLog(log: FoodLog): Boolean = db.withTransaction {
        val stored = dao.logById(log.id) ?: return@withTransaction false
        dao.updateLog(
            log.copy(
                id = stored.id,
                foodId = stored.foodId,
                foodName = stored.foodName,
                brandName = stored.brandName,
                basis = stored.basis,
                basisQuantity = stored.basisQuantity,
                basisUnit = stored.basisUnit,
                servingLabel = stored.servingLabel,
                servingSize = stored.servingSize,
                caloriesKcal = stored.caloriesKcal,
                proteinG = stored.proteinG,
                carbsG = stored.carbsG,
                fatG = stored.fatG,
                fibreG = stored.fibreG,
                sourceType = stored.sourceType,
                loggedAt = stored.loggedAt,
            ),
        )
        true
    }

    suspend fun deleteLog(logId: Long) {
        val stored = dao.logById(logId) ?: return
        dao.deleteLog(stored)
    }

    suspend fun loggedDays(limit: Int = 400): List<Long> = dao.loggedDays(limit)

    // ---------------------------------------------------------------- goals

    suspend fun updateGoal(goal: NutritionGoal) =
        dao.upsertGoal(goal.copy(id = NutritionGoal.RowId, updatedAt = System.currentTimeMillis()))

    suspend fun goalOnce(): NutritionGoal? = dao.goalOnce(NutritionGoal.RowId)

    // ------------------------------------------------------------ templates

    /**
     * Meal templates — the data layer.
     *
     * The tables, these operations and the entities exist so templates need no
     * migration when their UI is built. The editing screens are deliberately not
     * in this pass: the brief put food logging first and said not to spend it on
     * templates, and that was the right call.
     */
    suspend fun saveTemplate(template: MealTemplate, items: List<MealTemplateItem>): Long =
        db.withTransaction {
            val now = System.currentTimeMillis()
            val id = dao.insertTemplate(
                template.copy(
                    createdAt = if (template.id == 0L) now else template.createdAt,
                    updatedAt = now,
                ),
            )
            dao.deleteTemplateItems(id)
            dao.insertTemplateItems(
                items.mapIndexed { index, item -> item.copy(id = 0, templateId = id, position = index) },
            )
            id
        }

    suspend fun templateItems(templateId: Long): List<MealTemplateItem> =
        dao.templateItems(templateId)

    suspend fun deleteTemplate(template: MealTemplate) = db.withTransaction {
        dao.deleteTemplateItems(template.id)
        dao.deleteTemplate(template)
    }

    /**
     * Applies a template to a meal, taking a fresh snapshot of each food.
     *
     * A template is a plan, not a record: it holds live food ids, so applying it
     * logs today's figures. The immutable snapshot is taken here, at the moment
     * the entries are written.
     */
    suspend fun applyTemplate(
        templateId: Long,
        meal: MealType,
        epochDay: Long,
    ): Int = db.withTransaction {
        val items = dao.templateItems(templateId)
        if (items.isEmpty()) return@withTransaction 0
        val entries = items.map { item ->
            val food = item.foodId?.let { dao.foodById(it) } ?: return@withTransaction 0
            val unit = PortionUnit.find(item.quantityUnit) ?: return@withTransaction 0
            if (food.nutrientsFor(item.quantity, unit) == null) return@withTransaction 0
            snapshotOf(food, item.quantity, unit, meal, epochDay)
        }
        entries.forEach { dao.insertLog(it) }
        entries.size
    }
}
