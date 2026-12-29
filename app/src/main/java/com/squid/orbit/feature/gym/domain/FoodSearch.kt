package com.squid.orbit.feature.gym.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.gym.data.Food

/**
 * Finding a food by whatever the user happens to call it.
 *
 * ## The problem this solves
 *
 * Malaysian food has two or three names and the user will type whichever comes to
 * mind. `roti canai` is `roti prata` across the causeway. `fried rice` and `nasi
 * goreng` are the same plate. Somebody searching `ayam` should find fried chicken
 * even if the catalogue entry is titled in English.
 *
 * ## How
 *
 * Every food carries a `searchIndex`: its name, its Malay name, its brand and all
 * its aliases, lower-cased and joined. One indexed `LIKE` over that column answers
 * all of the above, instead of four queries or a scan of the whole catalogue in
 * memory. The index is derived — [searchIndexFor] is the only thing that builds
 * it, and the repository rebuilds it on every write, so it cannot fall behind the
 * fields it summarises.
 *
 * Ranking then happens in Kotlin over the handful of rows that matched, which is
 * where it belongs: SQL is good at finding candidates and bad at deciding that a
 * name beginning with the query beats a brand containing it.
 */

/** Shortest query worth running. One letter matches most of the catalogue. */
const val MinFoodSearchLength = 2

const val FoodSearchLimit = 120

/**
 * Builds a food's search index.
 *
 * Newline-separated so a match can never span two different names — searching
 * `lemak nasi` should not hit `Nasi lemak` by running off the end of one field
 * into the next.
 */
fun searchIndexFor(
    name: String,
    malayName: String = "",
    brand: String = "",
    aliases: List<String> = emptyList(),
): String = buildList {
    add(name)
    add(malayName)
    add(brand)
    addAll(aliases)
}
    .map { it.trim().lowercase() }
    .filter { it.isNotEmpty() }
    .distinct()
    .joinToString("\n")

/** The food with its derived index brought up to date. Called on every write. */
fun Food.withSearchIndex(): Food = copy(
    searchIndex = searchIndexFor(
        name = name,
        malayName = malayName,
        brand = brand,
        aliases = aliases,
    ),
)

/**
 * Escapes a query for a SQL `LIKE`.
 *
 * `%` and `_` are wildcards, so a literal one typed into the box has to be
 * escaped or searching for `100%` quietly matches everything containing `100`.
 * The backslash goes first, or escaping the others would double-escape it.
 */
fun foodLikePattern(query: String): String {
    val escaped = query.trim().lowercase()
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")
    return "%$escaped%"
}

fun isFoodSearchable(query: String): Boolean = query.trim().length >= MinFoodSearchLength

/** The same match rule as the SQL, in Kotlin — for tests and in-memory filtering. */
fun foodMatches(food: Food, query: String): Boolean {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return false
    val index = food.searchIndex.ifEmpty {
        searchIndexFor(food.name, food.malayName, food.brand, food.aliases)
    }
    return index.contains(needle)
}

/**
 * Why a food matched, which is also how strongly.
 *
 * Ordered best to worst; the ordinal *is* the ranking, so adding a reason in the
 * right place is all it takes to change the order.
 */
enum class MatchStrength { NamePrefix, NameContains, AliasPrefix, AliasContains, BrandMatch, None }

fun matchStrengthOf(food: Food, query: String): MatchStrength {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return MatchStrength.None

    val name = food.name.lowercase()
    if (name.startsWith(needle)) return MatchStrength.NamePrefix
    if (name.contains(needle)) return MatchStrength.NameContains

    val others = (listOf(food.malayName) + food.aliases)
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
    if (others.any { it.startsWith(needle) }) return MatchStrength.AliasPrefix
    if (others.any { it.contains(needle) }) return MatchStrength.AliasContains

    if (food.brand.lowercase().contains(needle)) return MatchStrength.BrandMatch
    return MatchStrength.None
}

/**
 * Orders matches the way a person expects.
 *
 * Name-prefix first, then name-contains, then the Malay name and aliases, then
 * brands. Within a tier, shorter names win — typing `nasi` should put `Nasi
 * putih` above `Nasi goreng kampung ayam` — and then alphabetical, so the order
 * is stable rather than dependent on what the database happened to return first.
 */
fun rankFoods(foods: List<Food>, query: String): List<Food> {
    val needle = query.trim()
    if (needle.isEmpty()) return foods.sortedBy { it.name.lowercase() }
    return foods
        .map { it to matchStrengthOf(it, needle) }
        .filter { (_, strength) -> strength != MatchStrength.None }
        .sortedWith(
            compareBy(
                { (_, strength) -> strength.ordinal },
                { (food, _) -> food.name.length },
                { (food, _) -> food.name.lowercase() },
            ),
        )
        .map { (food, _) -> food }
}

/** Which slice of the catalogue the Add Food screen is showing. */
enum class FoodFilter(val label: String) {
    Common("Common"),
    Recent("Recent"),
    Favourites("Favourites"),
    Custom("My foods"),
    All("All"),
}

/** The curated Common list: foods the catalogue marks, in the order it marks them. */
fun commonFoods(foods: List<Food>, limit: Int = 40): List<Food> =
    foods.filter { it.commonRank > 0 }
        .sortedWith(compareBy({ it.commonRank }, { it.name.lowercase() }))
        .take(limit)

fun customFoods(foods: List<Food>): List<Food> =
    foods.filter { it.isCustom }.sortedByDescending { it.updatedAt }

fun favouriteFoods(foods: List<Food>): List<Food> =
    foods.filter { it.favourite }.sortedBy { it.name.lowercase() }

/**
 * A suggested name for a duplicated food.
 *
 * `Nasi lemak` becomes `Nasi lemak (my version)`, and duplicating that again
 * gives `(my version 2)` rather than nesting the suffix. Small, but the
 * alternative is a list of four identically-named foods.
 */
@Immutable
data class DuplicateName(val value: String)

fun duplicateNameFor(original: String, existing: List<String>): DuplicateName {
    val base = original.trim()
    val first = "$base (my version)"
    if (existing.none { it.equals(first, ignoreCase = true) }) return DuplicateName(first)
    var n = 2
    while (true) {
        val candidate = "$base (my version $n)"
        if (existing.none { it.equals(candidate, ignoreCase = true) }) {
            return DuplicateName(candidate)
        }
        n++
    }
}
