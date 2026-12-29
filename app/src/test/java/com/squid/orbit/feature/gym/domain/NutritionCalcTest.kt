package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.FoodSourceType
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.NutritionBasis
import com.squid.orbit.feature.gym.data.PortionUnit
import com.squid.orbit.feature.gym.domain.NutritionTestData.drink
import com.squid.orbit.feature.gym.domain.NutritionTestData.food
import com.squid.orbit.feature.gym.domain.NutritionTestData.log
import com.squid.orbit.feature.gym.domain.NutritionTestData.packetFood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NutritionCalcTest {

    private val tolerance = 0.0001

    // ------------------------------------------------------------- scaling

    @Test
    fun `150 g of a per-100 g food is one and a half times its figures`() {
        val rice = food()
        val n = rice.nutrientsFor(150.0, PortionUnit.GRAM)
        assertNotNull(n)
        assertEquals(195.0, n!!.caloriesKcal, tolerance)
        assertEquals(4.05, n.proteinG!!, tolerance)
        assertEquals(42.0, n.carbsG!!, tolerance)
    }

    @Test
    fun `100 g of a per-100 g food is exactly its figures`() {
        val n = food().nutrientsFor(100.0, PortionUnit.GRAM)!!
        assertEquals(130.0, n.caloriesKcal, tolerance)
    }

    @Test
    fun `two servings of a per-serving food is twice its figures`() {
        val packet = packetFood()
        val n = packet.nutrientsFor(2.0, PortionUnit.PACKET)!!
        assertEquals(420.0, n.caloriesKcal, tolerance)
        assertEquals(16.0, n.proteinG!!, tolerance)
    }

    @Test
    fun `one serving of a per-serving food is its figures unchanged`() {
        val n = packetFood().nutrientsFor(1.0, PortionUnit.PACKET)!!
        assertEquals(210.0, n.caloriesKcal, tolerance)
    }

    @Test
    fun `a portion unit of a per-100 g food uses the declared serving size`() {
        // A bowl of this rice is 180 g, so a bowl is 1.8 of the 100 g basis.
        val rice = food(servingSize = 180.0, servingLabel = "bowl")
        val n = rice.nutrientsFor(1.0, PortionUnit.BOWL)!!
        assertEquals(234.0, n.caloriesKcal, tolerance)
    }

    @Test
    fun `an untyped legacy serving size cannot imply grams or millilitres`() {
        val withoutSize = packetFood()
        assertNull(withoutSize.nutrientsFor(50.0, PortionUnit.GRAM))

        val withSize = food(
            basis = NutritionBasis.PER_SERVING,
            basisQuantity = 1.0,
            basisUnit = PortionUnit.PACKET.name,
            servingLabel = "packet",
            servingSize = 100.0,
            calories = 210.0,
        )
        assertNull(withSize.nutrientsFor(50.0, PortionUnit.GRAM))
        assertNull(withSize.nutrientsFor(50.0, PortionUnit.MILLILITRE))
        assertEquals(listOf(PortionUnit.PACKET), allowedUnitsFor(withSize))
    }

    @Test
    fun `millilitres of a food defined by mass is not a conversion`() {
        assertNull(
            scaleFactor(
                basis = NutritionBasis.PER_100G,
                basisQuantity = 100.0,
                basisUnit = PortionUnit.GRAM,
                servingSize = null,
                quantity = 100.0,
                quantityUnit = PortionUnit.MILLILITRE,
            ),
        )
    }

    @Test
    fun `a drink scales by millilitres`() {
        val n = drink().nutrientsFor(250.0, PortionUnit.MILLILITRE)!!
        assertEquals(152.5, n.caloriesKcal, tolerance)
    }

    @Test
    fun `a negative quantity has no scale factor`() {
        assertNull(food().nutrientsFor(-10.0, PortionUnit.GRAM))
    }

    @Test
    fun `a zero basis quantity has no scale factor`() {
        assertNull(
            scaleFactor(
                basis = NutritionBasis.PER_100G,
                basisQuantity = 0.0,
                basisUnit = PortionUnit.GRAM,
                servingSize = null,
                quantity = 100.0,
                quantityUnit = PortionUnit.GRAM,
            ),
        )
    }

    @Test
    fun `a unit is offered only when it converts`() {
        val packetOnly = packetFood()
        val units = allowedUnitsFor(packetOnly)
        assertTrue(units.contains(PortionUnit.PACKET))
        assertFalse(units.contains(PortionUnit.GRAM))
        assertFalse(units.contains(PortionUnit.MILLILITRE))

        // Everything offered must actually produce a figure.
        units.forEach { unit -> assertNotNull(packetOnly.nutrientsFor(1.0, unit)) }
    }

    @Test
    fun `a per-100 g food with a serving size offers both grams and portions`() {
        val rice = food(servingSize = 180.0, servingLabel = "bowl")
        val units = allowedUnitsFor(rice)
        assertTrue(units.contains(PortionUnit.GRAM))
        assertTrue(units.contains(PortionUnit.BOWL))
        units.forEach { unit -> assertNotNull(rice.nutrientsFor(1.0, unit)) }
    }

    @Test
    fun `the default amount is a serving where one is known`() {
        assertEquals(100.0, defaultQuantityFor(food()), tolerance)
        assertEquals(1.0, defaultQuantityFor(food(servingSize = 180.0, servingLabel = "bowl")), tolerance)
        assertEquals(1.0, defaultQuantityFor(packetFood()), tolerance)
        assertEquals(PortionUnit.PACKET, defaultUnitFor(packetFood()))
        assertEquals(PortionUnit.GRAM, defaultUnitFor(food()))
    }

    @Test
    fun `rice uses only defined units and preserves nutrients when converted`() {
        val rice = food(servingSize = 180.0, servingLabel = "bowl")
        val units = rice.foodUnits()
        val bowl = PortionUnit.BOWL
        val gram = PortionUnit.GRAM
        assertEquals(listOf(gram, bowl), units.units)
        assertEquals(bowl, defaultUnitFor(rice))
        assertNull(rice.nutrientsFor(1.0, PortionUnit.CUP))
        assertNull(rice.nutrientsFor(1.0, PortionUnit.MILLILITRE))
        assertEquals(234.0, rice.nutrientsFor(180.0, gram)!!.caloriesKcal, tolerance)
        assertEquals(117.0, rice.nutrientsFor(0.5, bowl)!!.caloriesKcal, tolerance)
        assertEquals(468.0, rice.nutrientsFor(2.0, bowl)!!.caloriesKcal, tolerance)
        assertEquals(42_120.0, rice.nutrientsFor(180.0, bowl)!!.caloriesKcal, tolerance)
        assertEquals(90.0, units.convert(0.5, bowl, gram)!!, tolerance)
        assertEquals(2.0, units.convert(360.0, gram, bowl)!!, tolerance)
        val expected = rice.nutrientsFor(1.0, bowl)
        assertEquals(expected, rice.nutrientsFor(units.convert(1.0, bowl, gram)!!, gram))
        var quantity = 0.123456789
        repeat(100) { quantity = units.convert(units.convert(quantity, bowl, gram)!!, gram, bowl)!! }
        assertEquals(0.123456789, quantity, 1e-12)
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach {
            assertNull(rice.nutrientsFor(it, bowl))
        }
    }

    @Test
    fun `custom volume portions have no implicit gram conversion`() {
        val beverage = drink().copy(servingLabel = "cup", servingSize = 250.0, isCustom = true)
        val units = beverage.foodUnits()
        assertEquals(listOf(PortionUnit.MILLILITRE, PortionUnit.CUP), units.units)
        assertEquals(250.0, units.convert(1.0, PortionUnit.CUP, PortionUnit.MILLILITRE)!!, tolerance)
        assertNull(units.convert(1.0, PortionUnit.CUP, PortionUnit.GRAM))
    }

    // ----------------------------------------------------- unknown vs zero

    @Test
    fun `a macro the source never gave stays unknown rather than becoming zero`() {
        val partial = food(protein = 4.0, carbs = null, fat = null, fibre = null)
        val n = partial.nutrientsFor(200.0, PortionUnit.GRAM)!!
        assertEquals(8.0, n.proteinG!!, tolerance)
        assertNull(n.carbsG)
        assertNull(n.fatG)
        assertFalse(n.hasCompleteMacros)
    }

    @Test
    fun `a day counts how many entries lack a full breakdown`() {
        val complete = log(id = 1L, food = food())
        val partial = log(
            id = 2L,
            food = food(id = 9L, name = "Mystery kuih", carbs = null),
            meal = MealType.SNACK,
        )
        val totals = totalsOf(listOf(complete, partial))
        assertEquals(2, totals.entryCount)
        assertEquals(1, totals.entriesMissingMacros)
        assertFalse(totals.macrosComplete)
    }

    // -------------------------------------------------------- aggregation

    @Test
    fun `a day total is the sum of its entries`() {
        val logs = listOf(
            log(id = 1L, quantity = 200.0),
            log(id = 2L, food = packetFood(), quantity = 1.0, unit = PortionUnit.PACKET),
        )
        val totals = totalsOf(logs)
        assertEquals(260.0 + 210.0, totals.caloriesKcal, tolerance)
        assertEquals(5.4 + 8.0, totals.proteinG, tolerance)
    }

    @Test
    fun `the four meal subtotals add up to the day`() {
        val logs = listOf(
            log(id = 1L, meal = MealType.BREAKFAST, quantity = 100.0),
            log(id = 2L, meal = MealType.LUNCH, quantity = 200.0),
            log(id = 3L, meal = MealType.DINNER, quantity = 150.0),
            log(id = 4L, meal = MealType.SNACK, quantity = 50.0),
        )
        val day = nutritionDay(LocalDate.of(2026, 3, 14), logs)
        val summed = day.sections.sumOf { it.totals.caloriesKcal }
        assertEquals(day.totals.caloriesKcal, summed, tolerance)
        assertEquals(4, day.sections.size)
    }

    @Test
    fun `sections come back in meal order even when nothing is logged`() {
        val day = nutritionDay(LocalDate.of(2026, 3, 14), emptyList())
        assertEquals(
            listOf(MealType.BREAKFAST, MealType.LUNCH, MealType.DINNER, MealType.SNACK),
            day.sections.map { it.meal },
        )
        assertTrue(day.isEmpty)
        assertTrue(day.sections.all { it.isEmpty })
    }

    @Test
    fun `entries within a meal are ordered by when they were logged`() {
        val logs = listOf(
            log(id = 3L, loggedAt = 3_000L),
            log(id = 1L, loggedAt = 1_000L),
            log(id = 2L, loggedAt = 2_000L),
        )
        val breakfast = mealSections(logs).first { it.meal == MealType.BREAKFAST }
        assertEquals(listOf(1L, 2L, 3L), breakfast.entries.map { it.id })
    }

    // ---------------------------------------------- the snapshot, and time

    @Test
    fun `an entry keeps the food's figures even after the food changes`() {
        val original = food(calories = 130.0, protein = 2.7)
        val entry = log(food = original, quantity = 100.0)

        // The catalogue entry is later corrected. The diary must not move.
        @Suppress("UNUSED_VARIABLE")
        val corrected = original.copy(caloriesKcal = 999.0, proteinG = 99.0)

        assertEquals(130.0, entry.nutrients().caloriesKcal, tolerance)
        assertEquals(2.7, entry.nutrients().proteinG!!, tolerance)
    }

    @Test
    fun `an entry survives its food being deleted`() {
        val entry = log().copy(foodId = null)
        assertEquals(130.0, entry.nutrients().caloriesKcal, tolerance)
        assertEquals("Nasi putih", entry.foodName)
    }

    @Test
    fun `rescaling an entry uses its own snapshot`() {
        val entry = log(food = packetFood(), quantity = 1.0, unit = PortionUnit.PACKET)
        val doubled = entry.withQuantity(2.0)
        assertEquals(420.0, doubled.nutrients().caloriesKcal, tolerance)
        // Nothing about the stored nutrition changed — only the amount.
        assertEquals(entry.caloriesKcal, doubled.caloriesKcal, tolerance)
        assertEquals(entry.basisQuantity, doubled.basisQuantity, tolerance)
    }

    @Test
    fun `moving an entry changes its meal and day but not its nutrition`() {
        val entry = log(meal = MealType.BREAKFAST, epochDay = 20_000L)
        val moved = entry.movedTo(meal = MealType.DINNER, epochDay = 20_001L)
        assertEquals(MealType.DINNER, moved.mealType)
        assertEquals(20_001L, moved.epochDay)
        assertEquals(entry.nutrients().caloriesKcal, moved.nutrients().caloriesKcal, tolerance)
    }

    @Test
    fun `the logged day is the one passed in, not the clock`() {
        val day = LocalDate.of(2026, 1, 1).toEpochDay()
        val entry = log(epochDay = day, loggedAt = 0L)
        assertEquals(day, entry.epochDay)
        assertEquals(LocalDate.of(2026, 1, 1), epochDayToDate(entry.epochDay))
    }

    @Test
    fun `a meal logged just before midnight belongs to that local day`() {
        // 23:50 local on the 14th and 00:10 local on the 15th are different days,
        // whatever the UTC instants behind them happen to be.
        val late = log(id = 1L, epochDay = localEpochDay(LocalDate.of(2026, 3, 14)))
        val early = log(id = 2L, epochDay = localEpochDay(LocalDate.of(2026, 3, 15)))
        assertEquals(1L, early.epochDay - late.epochDay)

        val fourteenth = listOf(late, early).filter {
            it.epochDay == LocalDate.of(2026, 3, 14).toEpochDay()
        }
        assertEquals(listOf(1L), fourteenth.map { it.id })

        // And the day each one is shown under follows from that alone.
        assertEquals(LocalDate.of(2026, 3, 14), epochDayToDate(late.epochDay))
        assertEquals(LocalDate.of(2026, 3, 15), epochDayToDate(early.epochDay))
    }

    @Test
    fun `the snapshot records how trustworthy the figure was`() {
        val estimated = food(sourceType = FoodSourceType.ESTIMATE)
        assertTrue(log(food = estimated).isEstimate())
        assertFalse(log(food = food()).isEstimate())
    }

    // --------------------------------------------------------- validation

    @Test
    fun `negative nutrition values are rejected`() {
        assertFalse(isValidNutritionValue(-1.0))
        assertFalse(hasValidNutrition(food(calories = -5.0)))
        assertFalse(hasValidNutrition(food(protein = -0.1)))
        assertFalse(hasValidNutrition(food(basisQuantity = 0.0)))
        assertFalse(hasValidNutrition(food(name = "  ")))
    }

    @Test
    fun `an unknown macro is valid — it is absence, not a bad number`() {
        assertTrue(isValidNutritionValue(null))
        assertTrue(hasValidNutrition(food(protein = null, carbs = null, fat = null)))
    }

    @Test
    fun `calories are not forced to match the macros`() {
        // A real label: fibre and rounding put this well off 4p + 4c + 9f, and it
        // is accepted exactly as transcribed.
        val labelled = food(calories = 250.0, protein = 5.0, carbs = 30.0, fat = 2.0)
        assertTrue(hasValidNutrition(labelled))
        assertEquals(250.0, labelled.caloriesKcal, tolerance)
        assertEquals(158.0, atwaterEstimate(5.0, 30.0, 2.0)!!, tolerance)
    }

    @Test
    fun `the Atwater hint needs all three macros`() {
        assertNull(atwaterEstimate(null, 30.0, 2.0))
        assertNull(atwaterEstimate(5.0, null, 2.0))
        assertNull(atwaterEstimate(5.0, 30.0, null))
    }

    @Test
    fun `a quantity of zero is not a quantity`() {
        assertFalse(isValidQuantity(0.0))
        assertFalse(isValidQuantity(-1.0))
        assertTrue(isValidQuantity(0.5))
    }
}
