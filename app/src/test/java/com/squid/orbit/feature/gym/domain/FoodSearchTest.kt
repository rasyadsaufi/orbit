package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.domain.NutritionTestData.food
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FoodSearchTest {

    private val nasiPutih = food(
        id = 1L,
        name = "White rice, cooked",
        malayName = "Nasi putih",
        aliases = listOf("steamed rice", "plain rice"),
        commonRank = 1,
    )

    private val ayam = food(
        id = 2L,
        name = "Chicken breast, skinless",
        malayName = "Dada ayam tanpa kulit",
        aliases = listOf("ayam", "chicken"),
        commonRank = 2,
    )

    private val roti = food(
        id = 3L,
        name = "Roti canai",
        malayName = "Roti canai",
        aliases = listOf("roti prata", "paratha"),
    )

    private val branded = food(
        id = 4L,
        name = "Wholemeal loaf",
        brand = "Gardenia",
        isCustom = true,
    )

    private val all = listOf(nasiPutih, ayam, roti, branded)

    // --------------------------------------------------------- the index

    @Test
    fun `the index carries every name a food goes by`() {
        val index = nasiPutih.searchIndex
        assertTrue(index.contains("white rice, cooked"))
        assertTrue(index.contains("nasi putih"))
        assertTrue(index.contains("steamed rice"))
    }

    @Test
    fun `the index is newline separated so a match cannot span two names`() {
        // "cooked nasi" exists only by running off the end of the name into the
        // Malay name, and must not match.
        assertFalse(foodMatches(nasiPutih, "cooked nasi"))
        assertTrue(foodMatches(nasiPutih, "nasi"))
    }

    @Test
    fun `blank fields do not leave empty lines in the index`() {
        val bare = food(id = 9L, name = "Tempe", malayName = "", brand = "", aliases = emptyList())
        assertEquals("tempe", bare.searchIndex)
    }

    @Test
    fun `the index is rebuilt from the fields, not appended to`() {
        val renamed = nasiPutih.copy(name = "Brown rice").withSearchIndex()
        assertTrue(renamed.searchIndex.contains("brown rice"))
        assertFalse(renamed.searchIndex.contains("white rice"))
    }

    // ------------------------------------------------- Malay and English

    @Test
    fun `a Malay query finds an English-titled food`() {
        assertTrue(foodMatches(nasiPutih, "nasi"))
        assertTrue(foodMatches(ayam, "ayam"))
    }

    @Test
    fun `an English query finds a Malay-titled food`() {
        assertTrue(foodMatches(roti, "paratha"))
        assertTrue(foodMatches(nasiPutih, "rice"))
    }

    @Test
    fun `search ignores case`() {
        assertTrue(foodMatches(ayam, "AYAM"))
        assertTrue(foodMatches(ayam, "Ayam"))
    }

    @Test
    fun `a brand is searchable`() {
        assertTrue(foodMatches(branded, "gardenia"))
    }

    // ------------------------------------------------------------ ranking

    @Test
    fun `a name that starts with the query beats one that merely contains it`() {
        val rotiJohn = food(id = 5L, name = "Roti john")
        val someRoti = food(id = 6L, name = "Sardine roti bun")
        val ranked = rankFoods(listOf(someRoti, rotiJohn), "roti")
        assertEquals(listOf(5L, 6L), ranked.map { it.id })
    }

    @Test
    fun `a name match beats an alias match, which beats a brand match`() {
        val byName = food(id = 5L, name = "Rice cake")
        val byAlias = food(id = 6L, name = "Lemang", aliases = listOf("glutinous rice roll"))
        val byBrand = food(id = 7L, name = "Crackers", brand = "Rice Co")
        val ranked = rankFoods(listOf(byBrand, byAlias, byName), "rice")
        assertEquals(listOf(5L, 6L, 7L), ranked.map { it.id })
    }

    @Test
    fun `within a tier the shorter name comes first`() {
        val short = food(id = 5L, name = "Nasi putih")
        val long = food(id = 6L, name = "Nasi goreng kampung with ayam")
        val ranked = rankFoods(listOf(long, short), "nasi")
        assertEquals(listOf(5L, 6L), ranked.map { it.id })
    }

    @Test
    fun `non-matches are dropped rather than ranked last`() {
        val ranked = rankFoods(all, "ayam")
        assertEquals(listOf(2L), ranked.map { it.id })
    }

    @Test
    fun `an empty query returns everything in name order`() {
        val ranked = rankFoods(all, "  ")
        assertEquals(all.size, ranked.size)
        assertEquals(
            ranked.map { it.name.lowercase() },
            ranked.map { it.name.lowercase() }.sorted(),
        )
    }

    @Test
    fun `matchStrength reports None when nothing matches`() {
        assertEquals(MatchStrength.None, matchStrengthOf(nasiPutih, "durian"))
    }

    // ------------------------------------------------------- the SQL side

    @Test
    fun `a percent sign in the query is escaped rather than treated as a wildcard`() {
        assertEquals("%100\\%%", foodLikePattern("100%"))
        assertEquals("%a\\_b%", foodLikePattern("a_b"))
    }

    @Test
    fun `a backslash is escaped before the wildcards are`() {
        assertEquals("%a\\\\b%", foodLikePattern("a\\b"))
    }

    @Test
    fun `a query is trimmed and lower-cased on the way into the pattern`() {
        assertEquals("%nasi%", foodLikePattern("  Nasi  "))
    }

    @Test
    fun `one letter is not worth searching`() {
        assertFalse(isFoodSearchable("a"))
        assertFalse(isFoodSearchable(" "))
        assertTrue(isFoodSearchable("ay"))
        assertEquals(2, MinFoodSearchLength)
    }

    // ---------------------------------------------------------- the slices

    @Test
    fun `Common is the curated list in its curated order`() {
        val common = commonFoods(all)
        assertEquals(listOf(1L, 2L), common.map { it.id })
    }

    @Test
    fun `a food with no common rank is not Common`() {
        assertFalse(commonFoods(all).any { it.id == roti.id })
    }

    @Test
    fun `My foods holds only the user's own, newest first`() {
        val older = food(id = 8L, isCustom = true, name = "Old one", updatedAt = 10L)
        val newer = food(id = 9L, isCustom = true, name = "New one", updatedAt = 20L)
        val custom = customFoods(listOf(nasiPutih, older, newer))
        assertEquals(listOf(9L, 8L), custom.map { it.id })
    }

    @Test
    fun `Favourites holds only starred foods, in name order`() {
        val b = food(id = 8L, name = "Betik", favourite = true)
        val a = food(id = 9L, name = "Ayam", favourite = true)
        val favourites = favouriteFoods(listOf(nasiPutih, b, a))
        assertEquals(listOf(9L, 8L), favourites.map { it.id })
    }

    // ------------------------------------------------------- duplicating

    @Test
    fun `duplicating suggests a distinct name`() {
        assertEquals(
            "Nasi lemak (my version)",
            duplicateNameFor("Nasi lemak", emptyList()).value,
        )
    }

    @Test
    fun `duplicating twice numbers the suffix rather than nesting it`() {
        val existing = listOf("Nasi lemak", "Nasi lemak (my version)")
        assertEquals(
            "Nasi lemak (my version 2)",
            duplicateNameFor("Nasi lemak", existing).value,
        )
    }

    @Test
    fun `the suggested name keeps counting past two`() {
        val existing = listOf(
            "Nasi lemak (my version)",
            "Nasi lemak (my version 2)",
            "NASI LEMAK (MY VERSION 3)",
        )
        assertEquals(
            "Nasi lemak (my version 4)",
            duplicateNameFor("Nasi lemak", existing).value,
        )
    }
}
