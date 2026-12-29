package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiNutritionMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.NutritionBasis
import com.squid.orbit.feature.gym.data.PortionUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * What a food answer actually says on screen.
 *
 * ## Why this is tested at all
 *
 * Because the engine returning the right `NutritionTotals` is only half the
 * job. The other half is whether the card built from it tells the truth — and
 * the single most important sentence in Phase 6 lives here, not in the engine:
 *
 * > 1 of 4 entries have no full macro breakdown, so this is a floor.
 *
 * Drop that line and the feature reports a protein figure that is quietly
 * short. The engine would still be correct; the app would still be wrong.
 */
class NutritionQueryCardTest {

    private val today = LocalDate.of(2026, 10, 15)

    private var nextId = 1L
    private fun log(name: String, meal: MealType, kcal: Double, protein: Double?) = FoodLog(
        id = nextId++,
        foodId = nextId,
        foodName = name,
        mealType = meal,
        epochDay = today.toEpochDay(),
        loggedAt = 1_000L * nextId,
        quantity = 100.0,
        quantityUnit = PortionUnit.GRAM.name,
        basis = NutritionBasis.PER_100G,
        basisQuantity = 100.0,
        basisUnit = PortionUnit.GRAM.name,
        caloriesKcal = kcal,
        proteinG = protein,
        carbsG = 10.0,
        fatG = 5.0,
    )

    private val withGap = listOf(
        log("Nasi putih", MealType.BREAKFAST, 130.0, 2.7),
        log("Telur", MealType.BREAKFAST, 143.0, 12.6),
        log("Kuih", MealType.SNACK, 220.0, null),
        log("Ayam goreng", MealType.DINNER, 260.0, 24.0),
    )

    private fun card(
        metric: AiNutritionMetric,
        meal: String? = null,
        period: AiQueryPeriod? = null,
        rows: List<FoodLog> = withGap,
    ) = foodCardOf(
        NutritionQueryEngine.run(AiAction.QueryNutrition(metric, meal, period), rows, today),
        today,
    )

    @Test
    fun `a protein answer says it is a floor when a food has no figure`() {
        val card = card(AiNutritionMetric.ProteinTotal)
        val caveat = assertNotNull(card.caveat).let { card.caveat!! }
        assertTrue(caveat.contains("1 of 4"))
        assertTrue(caveat.contains("floor"))
    }

    @Test
    fun `a calorie answer on the same day carries no floor caveat`() {
        // Energy is never null, so a calorie total is exact even on a day
        // where protein is not.
        assertNull(card(AiNutritionMetric.CaloriesTotal).caveat)
    }

    @Test
    fun `a complete day carries no caveat`() {
        val complete = withGap.filter { it.proteinG != null }
        assertNull(card(AiNutritionMetric.ProteinTotal, rows = complete).caveat)
    }

    @Test
    fun `an unknown macro prints as an em dash, never as zero`() {
        // `formatGrams` is the module's own printer and this is its rule.
        // A zero here would be a figure somebody could act on.
        val onlyUnknown = listOf(log("Kuih", MealType.SNACK, 220.0, null))
        val card = card(AiNutritionMetric.ProteinTotal, rows = onlyUnknown)
        assertEquals(formatGrams(null), card.headline)
    }

    @Test
    fun `an all-unknown macro says so rather than showing a floor of zero`() {
        // The second half of the same rule, and a real bug this test found:
        // a partial floor is worth showing ("at least 39 g"), a total absence
        // is not ("at least 0 g" reads as "you ate none").
        val onlyUnknown = listOf(log("Kuih", MealType.SNACK, 220.0, null))
        val card = card(AiNutritionMetric.ProteinTotal, rows = onlyUnknown)
        assertTrue(card.caveat!!.contains("None of 1 entries"))
        assertTrue(!card.caveat!!.contains("floor"))
    }

    @Test
    fun `a partial floor still shows its figure`() {
        val card = card(AiNutritionMetric.ProteinTotal)
        assertEquals(formatGrams(totalsOf(withGap).proteinG), card.headline)
        assertTrue(card.caveat!!.contains("floor"))
    }

    @Test
    fun `nothing logged says so rather than showing zero calories`() {
        val card = card(AiNutritionMetric.CaloriesTotal, rows = emptyList())
        assertNull(card.headline)
        assertEquals("Nothing logged for this day.", card.empty)
        assertTrue(card.isEmpty)
    }

    @Test
    fun `an empty meal names the meal`() {
        val card = card(AiNutritionMetric.FoodLogs, meal = "lunch")
        assertEquals("Nothing logged for lunch.", card.empty)
    }

    @Test
    fun `a multi-day question says Orbit totals a day at a time`() {
        val card = card(AiNutritionMetric.CaloriesTotal, period = AiQueryPeriod.ThisWeek)
        assertEquals("One day at a time", card.title)
        assertNull(card.headline)
    }

    @Test
    fun `a food log row shows the food, the meal and the amount`() {
        val card = card(AiNutritionMetric.FoodLogs, meal = "sarapan")
        assertEquals(2, card.rows.size)
        assertEquals("Nasi putih", card.rows[0].title)
        assertTrue(card.rows[0].supporting!!.startsWith("Breakfast"))
    }

    @Test
    fun `a day summary lists all four figures`() {
        val card = card(AiNutritionMetric.MealSummary)
        assertEquals(
            listOf("Calories", "Protein", "Carbs", "Fat"),
            card.lines.map { it.label },
        )
        // And it still carries the caveat, because the macros in it are floors.
        assertNotNull(card.caveat)
    }

    @Test
    fun `no card ever offers advice`() {
        // §34. Facts only — no coaching, however the day went.
        val banned = listOf("should", "try to", "need more", "too much", "well done")
        for (metric in AiNutritionMetric.entries) {
            val card = card(metric)
            val text = listOfNotNull(
                card.title, card.period, card.headline, card.support, card.caveat, card.empty,
            ).joinToString(" ").lowercase()
            for (word in banned) {
                assertTrue("a card said “$word”", !text.contains(word))
            }
        }
    }
}
