package com.squid.orbit.feature.gym.data

import android.content.Context
import com.squid.orbit.feature.gym.domain.hasValidNutrition
import com.squid.orbit.feature.gym.domain.withSearchIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads the bundled food catalogue out of `assets/nutrition/foods.json`.
 *
 * ## Why a file rather than a Kotlin list
 *
 * Because the numbers in it are not the app's to invent. A food-composition
 * figure should come from a named source, be checkable against that source, and
 * be correctable without touching code. Keeping the catalogue as data means real
 * MyFCD values can be typed in by someone who has looked them up, with the
 * provenance recorded alongside — see the README next to the file.
 *
 * ## Parsing rules, and why they are strict
 *
 * A malformed entry is **skipped**, not defaulted. An entry missing its energy
 * value, or carrying a negative macro, is a mistake in the file; silently
 * substituting zero would put a wrong number in front of someone deciding what to
 * eat. Skipping is loud in the only way that matters — the food is not there.
 *
 * A missing *macro*, on the other hand, is legitimate and is preserved as null:
 * sources are often incomplete, and "not known" is information the rest of the
 * module handles honestly.
 */
object FoodCatalogue {

    private const val AssetPath = "nutrition/foods.json"

    /** One food as it appears in the file, before it meets the database. */
    data class Entry(
        val externalId: String,
        val revision: Int,
        val food: Food,
    )

    data class Parsed(
        val catalogueVersion: Int,
        val entries: List<Entry>,
        /** Entries the file contained but which could not be used, and why. */
        val skipped: List<String>,
    )

    suspend fun load(context: Context): Parsed = withContext(Dispatchers.IO) {
        val raw = runCatching {
            context.assets.open(AssetPath).bufferedReader().use { it.readText() }
        }.getOrNull() ?: return@withContext Parsed(0, emptyList(), listOf("$AssetPath not found"))

        parse(raw)
    }

    /**
     * Pure, so the file's contents can be checked without a device.
     *
     * Deliberately separate from [load]: reading an asset needs Android, parsing
     * JSON does not, and the parsing is the part with rules worth testing.
     */
    fun parse(raw: String): Parsed {
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: return Parsed(0, emptyList(), listOf("file is not valid JSON"))

        val version = root.optInt("catalogueVersion", 0)
        val array: JSONArray = root.optJSONArray("foods")
            ?: return Parsed(version, emptyList(), listOf("no \"foods\" array"))

        val entries = mutableListOf<Entry>()
        val skipped = mutableListOf<String>()
        val seenIds = mutableSetOf<String>()

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i)
            if (item == null) {
                skipped += "entry $i is not an object"
                continue
            }

            val externalId = item.optString("externalId").trim()
            val name = item.optString("name").trim()

            when {
                externalId.isEmpty() -> {
                    skipped += "entry $i has no externalId"
                    continue
                }

                !seenIds.add(externalId) -> {
                    // A duplicate id would make the upsert ambiguous: two rows in
                    // the file both claiming to be the same food.
                    skipped += "$externalId appears more than once"
                    continue
                }

                name.isEmpty() -> {
                    skipped += "$externalId has no name"
                    continue
                }

                !item.has("caloriesKcal") -> {
                    skipped += "$externalId has no caloriesKcal"
                    continue
                }
            }

            val food = Food(
                name = name,
                malayName = item.optString("malayName").trim(),
                brand = item.optString("brand").trim(),
                aliases = item.optJSONArray("aliases").toStringList(),
                sourceType = parseSourceType(item.optString("sourceType")),
                sourceName = item.optString("sourceName").trim(),
                sourceReference = item.optString("sourceReference").trim(),
                sourceDate = item.optString("sourceDate").trim(),
                isCustom = false,
                basis = parseBasis(item.optString("basis")),
                basisQuantity = item.optDouble("basisQuantity", 100.0),
                basisUnit = parseUnit(item.optString("basisUnit"), item.optString("basis")),
                servingLabel = item.optString("servingLabel").trim(),
                servingSize = item.optNullableDouble("servingSize"),
                caloriesKcal = item.optDouble("caloriesKcal", 0.0),
                proteinG = item.optNullableDouble("proteinG"),
                carbsG = item.optNullableDouble("carbsG"),
                fatG = item.optNullableDouble("fatG"),
                fibreG = item.optNullableDouble("fibreG"),
                externalId = externalId,
                catalogueRevision = item.optInt("revision", 1),
                commonRank = item.optInt("commonRank", 0),
            ).withSearchIndex()

            if (!hasValidNutrition(food)) {
                skipped += "$externalId has an invalid or negative value"
                continue
            }

            entries += Entry(externalId, food.catalogueRevision, food)
        }

        return Parsed(version, entries, skipped)
    }

    private fun parseBasis(raw: String): NutritionBasis =
        runCatching { NutritionBasis.valueOf(raw.trim().uppercase()) }
            .getOrDefault(NutritionBasis.PER_100G)

    private fun parseSourceType(raw: String): FoodSourceType =
        runCatching { FoodSourceType.valueOf(raw.trim().uppercase()) }
            // A catalogue entry that forgets to say is treated as an estimate
            // rather than as a sourced reference: the cautious default.
            .getOrDefault(FoodSourceType.ESTIMATE)

    /** The basis unit follows the basis unless the file says otherwise. */
    private fun parseUnit(rawUnit: String, rawBasis: String): String {
        if (rawUnit.isNotBlank()) return PortionUnit.of(rawUnit.trim()).name
        return when (parseBasis(rawBasis)) {
            NutritionBasis.PER_100G -> PortionUnit.GRAM.name
            NutritionBasis.PER_100ML -> PortionUnit.MILLILITRE.name
            NutritionBasis.PER_SERVING -> PortionUnit.SERVING.name
        }
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length())
            .mapNotNull { optString(it)?.trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * A number, or null when the key is absent — as opposed to zero.
     *
     * `optDouble` cannot express the difference, and the difference is the whole
     * point: an omitted fat value means nobody knows, not that there is none.
     */
    private fun JSONObject.optNullableDouble(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val value = optDouble(key, Double.NaN)
        return if (value.isNaN()) null else value
    }
}
