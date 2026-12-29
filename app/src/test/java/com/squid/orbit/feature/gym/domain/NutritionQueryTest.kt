package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiNutritionMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.PortionUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Answering questions about food, and the one semantic that must not break.
 *
 * ## The floor
 *
 * `totalsOf` adds `0.0` for a macro the catalogue does not know, and counts the
 * row in `entriesMissingMacros`. So a protein figure is a **floor, not a
 * total** — the existing Nutrition screen says exactly that, in those words.
 *
 * A query layer that reported `NutritionTotals.proteinG` as "your protein
 * today" would be stating a number that is confidently short, with nothing on
 * screen admitting it. [a macro figure knows when it is a floor] is the test
 * that keeps the caveat attached to the figure.
 *
 * ## No model ever supplies a number
 *
 * Every figure here comes from a `FoodLog` snapshot taken by `snapshotOf` at
 * the moment the person logged it. There is no path in this feature by which a
 * model's idea of what is in an egg could become a figure.
 */
class NutritionQueryTest {

    private val today = LocalDate.of(2026, 10, 15)
    private val day = today.toEpochDay()

    private var nextId = 1L

    /** A log row with a complete snapshot. */
    private fun log(
        name: String,
        meal: MealType,
        kcal: Double,
        protein: Double?,
        grams: Double = 100.0,
        epochDay: Long = day,
    ) = FoodLog(
        id = nextId++,
        foodId = nextId,
        foodName = name,
        mealType = meal,
        epochDay = epochDay,
        loggedAt = 1_000L * nextId,
        quantity = grams,
        quantityUnit = PortionUnit.GRAM.name,
        basis = com.squid.orbit.feature.gym.data.NutritionBasis.PER_100G,
        basisQuantity = 100.0,
        basisUnit = PortionUnit.GRAM.name,
        caloriesKcal = kcal,
        proteinG = protein,
        carbsG = 10.0,
        fatG = 5.0,
    )

    private val logs = listOf(
        log("Nasi putih", MealType.BREAKFAST, 130.0, 2.7),
        log("Telur", MealType.BREAKFAST, 143.0, 12.6),
        // The one with no protein figure. Its calories are still exact.
        log("Kuih", MealType.SNACK, 220.0, null),
        log("Ayam goreng", MealType.DINNER, 260.0, 24.0),
    )

    private fun ask(
        metric: AiNutritionMetric,
        meal: String? = null,
        period: AiQueryPeriod? = null,
        rows: List<FoodLog> = logs,
    ) = NutritionQueryEngine.run(
        AiAction.QueryNutrition(metric, meal, period),
        rows,
        today,
    )

    private fun answered(outcome: NutritionQueryOutcome): NutritionQueryResult =
        (outcome as NutritionQueryOutcome.Answered).result

    // --------------------------------------------------------------- totals

    @Test
    fun `berapa calorie aku hari ni is the day's logged energy`() {
        val result = answered(ask(AiNutritionMetric.CaloriesTotal))
        // Asserted against the domain's own sum, not a hand-added number.
        assertEquals(totalsOf(logs).caloriesKcal, result.totals.caloriesKcal, 0.001)
        assertEquals(AiQueryPeriod.Today, result.period)
        assertEquals(today, result.date)
    }

    @Test
    fun `berapa protein aku hari ni comes from the logged snapshots`() {
        val result = answered(ask(AiNutritionMetric.ProteinTotal))
        assertEquals(totalsOf(logs).proteinG, result.totals.proteinG, 0.001)
    }

    @Test
    fun `a macro figure knows when it is a floor`() {
        // The semantic that must not break. One of the four foods has no
        // protein figure, so the sum is short — and the result says so.
        val result = answered(ask(AiNutritionMetric.ProteinTotal))
        assertFalse(result.totals.macrosComplete)
        assertEquals(1, result.totals.entriesMissingMacros)
        assertTrue(result.macroFigureIsFloor)
    }

    @Test
    fun `calories are never a floor`() {
        // `caloriesKcal` is non-null on every food and every log, so an energy
        // figure is never short for want of a value — even on the same day
        // where protein is.
        val result = answered(ask(AiNutritionMetric.CaloriesTotal))
        assertFalse(result.totals.macrosComplete)
        assertFalse(result.macroFigureIsFloor)
    }

    @Test
    fun `a complete day is not flagged as a floor`() {
        val complete = logs.filter { it.proteinG != null }
        val result = answered(ask(AiNutritionMetric.ProteinTotal, rows = complete))
        assertTrue(result.totals.macrosComplete)
        assertFalse(result.macroFigureIsFloor)
    }

    @Test
    fun `an unknown macro is never treated as zero by this layer`() {
        // Stated explicitly: the engine does no coalescing of its own. Whatever
        // `totalsOf` does with a null is what happens, and the missing count
        // is what carries the fact forward.
        val onlyUnknown = listOf(log("Kuih", MealType.SNACK, 220.0, null))
        val result = answered(ask(AiNutritionMetric.ProteinTotal, rows = onlyUnknown))
        assertEquals(1, result.totals.entriesMissingMacros)
        assertTrue(result.macroFigureIsFloor)
        // And the energy is still exact.
        assertEquals(220.0, result.totals.caloriesKcal, 0.001)
    }

    // ----------------------------------------------------------------- meals

    @Test
    fun `apa aku makan breakfast hari ni is that meal's real entries`() {
        val result = answered(ask(AiNutritionMetric.FoodLogs, meal = "sarapan"))
        assertEquals(MealType.BREAKFAST, result.meal)
        assertEquals(listOf("Nasi putih", "Telur"), result.entries.map { it.foodName })
    }

    @Test
    fun `a meal total covers only that meal`() {
        val result = answered(ask(AiNutritionMetric.CaloriesTotal, meal = "dinner"))
        assertEquals(260.0, result.totals.caloriesKcal, 0.001)
        assertEquals(1, result.totals.entryCount)
    }

    @Test
    fun `a meal word Orbit does not know is refused`() {
        val outcome = ask(AiNutritionMetric.CaloriesTotal, meal = "brunch")
        val no = outcome as NutritionQueryOutcome.Unanswerable
        assertEquals(NutritionQueryUnanswerable.UnknownMeal, no.why)
        assertEquals("brunch", no.said)
    }

    @Test
    fun `a day summary carries every meal section`() {
        val result = answered(ask(AiNutritionMetric.MealSummary))
        // `mealSections` always returns four, empty ones included.
        assertEquals(4, result.sections.size)
        assertEquals(mealSections(logs), result.sections)
    }

    // --------------------------------------------------------------- periods

    @Test
    fun `no period stated means today`() {
        assertEquals(AiQueryPeriod.Today, NutritionQueryEngine.DefaultPeriod)
        assertEquals(today, answered(ask(AiNutritionMetric.CaloriesTotal)).date)
    }

    @Test
    fun `yesterday is a day Nutrition can answer for`() {
        assertTrue(NutritionQueryEngine.supports(AiQueryPeriod.Yesterday))
        val result = answered(ask(AiNutritionMetric.CaloriesTotal, period = AiQueryPeriod.Yesterday))
        assertEquals(today.minusDays(1), result.date)
    }

    @Test
    fun `a multi-day period is refused rather than approximated`() {
        // Nutrition stores and sums one day at a time — `logsOn(epochDay)` is
        // the only read and `totalsOf` the only sum. Answering "this week"
        // would mean writing a second nutrition aggregate, which is the one
        // thing this phase must not create. So it says so instead.
        for (period in listOf(
            AiQueryPeriod.ThisWeek,
            AiQueryPeriod.LastWeek,
            AiQueryPeriod.ThisMonth,
            AiQueryPeriod.LastMonth,
            AiQueryPeriod.AllTime,
        )) {
            assertFalse(NutritionQueryEngine.supports(period))
            val outcome = ask(AiNutritionMetric.CaloriesTotal, period = period)
            val no = outcome as NutritionQueryOutcome.Unanswerable
            assertEquals(NutritionQueryUnanswerable.PeriodNotSupported, no.why)
            assertEquals(period, no.period)
        }
    }

    @Test
    fun `the day to read is settled before any row is fetched`() {
        // So an unsupported period costs no database read at all.
        val fine = AiAction.QueryNutrition(AiNutritionMetric.CaloriesTotal, period = AiQueryPeriod.Yesterday)
        assertEquals(today.minusDays(1), NutritionQueryEngine.dayFor(fine, today))

        val bad = AiAction.QueryNutrition(AiNutritionMetric.CaloriesTotal, period = AiQueryPeriod.ThisWeek)
        assertNull(NutritionQueryEngine.dayFor(bad, today))
    }

    // ------------------------------------------------------------ empty data

    @Test
    fun `nothing logged is empty rather than a confident zero`() {
        val result = answered(ask(AiNutritionMetric.CaloriesTotal, rows = emptyList()))
        assertTrue(result.isEmpty)
        assertEquals(0, result.totals.entryCount)
    }

    // ------------------------------------------------------------- read only

    @Test
    fun `running a query changes nothing`() {
        val before = logs.map { it.copy() }
        for (metric in AiNutritionMetric.entries) {
            ask(metric)
            ask(metric, meal = "sarapan")
            ask(metric, period = AiQueryPeriod.Yesterday)
        }
        assertEquals(before, logs)
    }
}
