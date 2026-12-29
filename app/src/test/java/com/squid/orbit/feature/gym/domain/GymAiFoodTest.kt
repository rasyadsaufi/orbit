package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.PortionUnit
import com.squid.orbit.feature.gym.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sentence to food draft to diary entry.
 *
 * ## The rule this file exists to prove
 *
 * **Every calorie and every macro on a saved entry comes from a row in Orbit's
 * own catalogue.** Not "should", not "is checked" — there is no parameter
 * anywhere on this path through which a different number could arrive. The
 * proposal has no calorie field, the draft has no calorie field, and the plan
 * calls `snapshotOf`, which takes a `Food` and copies its figures.
 *
 * The tests below check that from both ends: that the figures on a planned entry
 * equal the catalogue row's, and that changing the catalogue row changes them.
 */
class GymAiFoodTest {

    private val today = GymAiTestData.today
    private val exercises = GymAiTestData.exercises
    private val foods = GymAiTestData.foods

    private fun draft(
        modelOutput: String,
        prompt: String,
        catalogue: List<com.squid.orbit.feature.gym.data.Food> = foods,
        meal: MealType = MealType.LUNCH,
    ): GymAiDraft.FoodEntry {
        val (action, corrections) = GymAiTestData.interpret(modelOutput, prompt)
        val built = GymAiBridge.draftFrom(
            action = action,
            exercises = exercises,
            foods = catalogue,
            today = today,
            weightUnit = WeightUnit.KG,
            defaultMeal = meal,
            prompt = prompt,
            corrections = corrections,
        )
        assertTrue("expected a food draft, got $built", built is GymAiDraft.FoodEntry)
        return built as GymAiDraft.FoodEntry
    }

    private fun entry(
        draft: GymAiDraft.FoodEntry,
        food: com.squid.orbit.feature.gym.data.Food,
    ): com.squid.orbit.feature.gym.data.FoodLog {
        val plan = GymAiBridge.plan(draft, food, loggedAtMillis = 1_000L)
        assertTrue("expected a plan, got $plan", plan is GymAiPlan.Ready)
        return ((plan as GymAiPlan.Ready).save as GymAiSave.LogFood).log
    }

    // ------------------------------------------------------- the basic case

    @Test
    fun `aku makan 2 biji telur resolves the food, the quantity and the unit`() {
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
        )

        assertEquals(11L, d.foodId)
        assertEquals("Telur ayam", d.foodName)
        assertEquals("2", d.quantityText)
        assertEquals(PortionUnit.PIECE, d.unit)
        assertEquals(today, d.date)
        assertTrue(d.canConfirm)
        assertTrue(d.problems().isEmpty())
    }

    @Test
    fun `the saved entry's nutrition is the catalogue row's, not the model's`() {
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
        )
        val log = entry(d, GymAiTestData.egg)

        // Field by field, against the row. A model that "knows" an egg is
        // 70 kcal has no way to have influenced any of these.
        assertEquals(GymAiTestData.egg.caloriesKcal, log.caloriesKcal, 0.0001)
        assertEquals(GymAiTestData.egg.proteinG!!, log.proteinG!!, 0.0001)
        assertEquals(GymAiTestData.egg.carbsG!!, log.carbsG!!, 0.0001)
        assertEquals(GymAiTestData.egg.fatG!!, log.fatG!!, 0.0001)
        assertEquals(GymAiTestData.egg.basis, log.basis)
        assertEquals(GymAiTestData.egg.basisQuantity, log.basisQuantity, 0.0001)
        assertEquals(GymAiTestData.egg.sourceType, log.sourceType)
        assertEquals(11L, log.foodId)
        assertEquals("Telur ayam", log.foodName)
    }

    @Test
    fun `correcting the catalogue row changes what the entry would carry`() {
        // The other direction of the same proof: the figures track the row,
        // because they come from it. Nothing is baked in anywhere upstream.
        val corrected = GymAiTestData.egg.copy(caloriesKcal = 65.0, proteinG = 5.9)
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
        )
        val log = entry(d, corrected)
        assertEquals(65.0, log.caloriesKcal, 0.0001)
        assertEquals(5.9, log.proteinG!!, 0.0001)
    }

    @Test
    fun `the totals a person reads are computed by the Nutrition engine`() {
        // Two eggs of a 72 kcal per-piece food. The 144 is `nutrients()`
        // multiplying the snapshot, not anything this path worked out.
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
        )
        val log = entry(d, GymAiTestData.egg)
        assertEquals(144.0, log.nutrients().caloriesKcal, 0.001)
        assertEquals(12.6, log.nutrients().proteinG!!, 0.001)
    }

    @Test
    fun `the entry lands on the right day and meal`() {
        val d = draft(
            """{"action":"add_food_log","food":"nasi lemak","quantity":1,"unit":"packet","meal":"breakfast"}""",
            "sarapan nasi lemak satu bungkus",
            catalogue = foods + GymAiTestData.riceWhite.copy(
                id = 40,
                name = "Nasi lemak",
                malayName = "Nasi lemak",
                aliases = emptyList(),
                servingLabel = PortionUnit.PACKET.name,
                servingSize = 230.0,
            ).withSearchIndex(),
        )
        assertEquals(40L, d.foodId)
        assertEquals(MealType.BREAKFAST, d.meal)
        assertTrue(d.reading.mealWasSaid)
    }

    // ---------------------------------------------------------- ambiguity

    @Test
    fun `aku makan ayam leaves the food unresolved with three candidates`() {
        val d = draft("""{"action":"add_food_log","food":"ayam","quantity":1}""", "aku makan ayam")

        assertNull("a cooking method was guessed", d.foodId)
        assertTrue(!d.canConfirm)
        assertTrue(d.problems().any { it.contains("More than one") })
        assertEquals(3, d.reading.food.candidateIds.size)
        // And nothing can be planned, whichever row is offered.
        assertTrue(GymAiBridge.plan(d, GymAiTestData.chickenFried) is GymAiPlan.Refused)
    }

    @Test
    fun `a food nobody has is named rather than substituted`() {
        val d = draft(
            """{"action":"add_food_log","food":"wagyu katsu sando","quantity":1}""",
            "aku makan wagyu katsu sando",
        )
        assertNull(d.foodId)
        assertTrue(d.problems().any { it.contains("wagyu katsu sando") })
        assertTrue(d.problems().any { it.contains("add it first") })
    }

    @Test
    fun `an unmatched prepared dish does not get approximate macros`() {
        // §15: Orbit has no Roti canai in this catalogue, so the answer is "not
        // found" rather than a figure the model remembers from somewhere.
        val d = draft(
            """{"action":"add_food_log","food":"roti canai","quantity":2,"unit":"keping"}""",
            "aku makan 2 keping roti canai",
        )
        assertNull(d.foodId)
        assertTrue(!d.canConfirm)
        assertTrue(GymAiBridge.plan(d, null) is GymAiPlan.Refused)
    }

    // ----------------------------------------------------------- quantity

    @Test
    fun `aku makan nasi resolves the food and uses the manual default quantity`() {
        val d = draft("""{"action":"add_food_log","food":"nasi putih"}""", "aku makan nasi putih")

        assertEquals(10L, d.foodId)
        assertTrue("the sentence gave no quantity", !d.reading.quantityWasSaid)
        // Not invented — `defaultQuantityFor` and `defaultUnitFor` are what the
        // Add Food screen already fills in when you tap this food.
        assertEquals(defaultQuantityFor(GymAiTestData.riceWhite), d.quantity!!, 0.0001)
        assertEquals(defaultUnitFor(GymAiTestData.riceWhite), d.unit)
        assertTrue(d.canConfirm)
    }

    @Test
    fun `a fractional quantity survives to the entry`() {
        val d = draft(
            """{"action":"add_food_log","food":"nasi putih","quantity":1.5,"unit":"mangkuk"}""",
            "aku makan 1.5 mangkuk nasi putih",
        )
        assertEquals(1.5, d.quantity!!, 0.0001)
        assertEquals(PortionUnit.BOWL, d.unit)
        assertEquals(1.5, entry(d, GymAiTestData.riceWhite).quantity, 0.0001)
    }

    @Test
    fun `an edited quantity is what gets written`() {
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
        )
        val log = entry(d.withQuantity("3"), GymAiTestData.egg)
        assertEquals(3.0, log.quantity, 0.0001)
        // And the figures still come from the row, unscaled on it.
        assertEquals(GymAiTestData.egg.caloriesKcal, log.caloriesKcal, 0.0001)
        assertEquals(216.0, log.nutrients().caloriesKcal, 0.001)
    }

    @Test
    fun `an unreadable quantity disables Save`() {
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
        )
        for (text in listOf("", "   ", "abc", "-1", "0")) {
            val broken = d.withQuantity(text)
            assertTrue("\"$text\" was accepted", !broken.canConfirm)
            assertTrue(
                "\"$text\" was planned",
                GymAiBridge.plan(broken, GymAiTestData.egg) is GymAiPlan.Refused,
            )
        }
    }

    // --------------------------------------------------------------- units

    @Test
    fun `a unit the food cannot be measured in falls back to its own default`() {
        // Kangkung is per-100 g with no serving size, so "mangkuk" has no
        // honest conversion. Rather than inventing one, the draft opens on the
        // unit the manual screen would have opened on.
        val d = draft(
            """{"action":"add_food_log","food":"kangkung","quantity":1,"unit":"mangkuk"}""",
            "aku makan 1 mangkuk kangkung",
            catalogue = foods,
        )
        assertEquals(15L, d.foodId)
        assertEquals(defaultUnitFor(GymAiTestData.kangkung), d.unit)
        assertEquals(PortionUnit.GRAM, d.unit)
    }

    @Test
    fun `a planned entry re-checks the unit against the food it will be written against`() {
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
        )
        // PIECE is legal for the egg and illegal for kangkung. Handing the plan
        // the wrong row refuses rather than converting.
        assertTrue(GymAiBridge.plan(d, GymAiTestData.egg) is GymAiPlan.Ready)
        assertTrue(GymAiBridge.plan(d, GymAiTestData.kangkung) is GymAiPlan.Refused)
    }

    @Test
    fun `a plan is refused when the row is a different food with a compatible unit`() {
        // The gap the previous version of this test missed. Kangkung and nasi
        // putih are both per-100 g, so grams are legal for both and the unit
        // gate lets a swap through — only the id check catches it, and without
        // it the entry would carry rice's calories under kangkung's name.
        val d = draft(
            """{"action":"add_food_log","food":"kangkung","quantity":200,"unit":"g"}""",
            "aku makan 200g kangkung",
        )
        assertEquals(15L, d.foodId)
        assertTrue(PortionUnit.GRAM in allowedUnitsFor(GymAiTestData.riceWhite))
        assertTrue(
            "a different food with a legal unit was planned",
            GymAiBridge.plan(d, GymAiTestData.riceWhite) is GymAiPlan.Refused,
        )
    }

    @Test
    fun `a plan is refused when the row does not match the draft`() {
        // The guard against a stale draft: the id on screen and the row being
        // written have to be the same food, or the figures would be somebody
        // else's.
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
        )
        assertTrue(GymAiBridge.plan(d, GymAiTestData.chickenFried) is GymAiPlan.Refused)
        assertTrue(GymAiBridge.plan(d, null) is GymAiPlan.Refused)
    }

    @Test
    fun `grams are accepted for a per-100g food`() {
        val d = draft(
            """{"action":"add_food_log","food":"kangkung","quantity":200,"unit":"g"}""",
            "aku makan 200g kangkung",
        )
        assertEquals(PortionUnit.GRAM, d.unit)
        assertEquals(200.0, entry(d, GymAiTestData.kangkung).quantity, 0.0001)
        assertEquals(38.0, entry(d, GymAiTestData.kangkung).nutrients().caloriesKcal, 0.001)
    }

    // ---------------------------------------------------------- the meal

    @Test
    fun `no meal in the sentence uses the one the person is looking at`() {
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
            meal = MealType.DINNER,
        )
        assertEquals(MealType.DINNER, d.meal)
        assertTrue(!d.reading.mealWasSaid)
        assertEquals(MealType.SNACK, d.withMeal(MealType.SNACK).meal)
    }

    // -------------------------------------------------------- several foods

    @Test
    fun `a sentence naming several foods says so rather than losing them`() {
        // `add_food_log` carries one food. Saving the egg and silently dropping
        // the rice and the chicken is the failure that looks like success.
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 telur dengan nasi dan ayam",
        )
        assertTrue("the sentence's other foods went unremarked", d.reading.mayListMoreFoods)
        // The food that *was* read is still correct and still saveable.
        assertTrue(d.canConfirm)
        assertEquals(11L, d.foodId)
    }

    @Test
    fun `an ordinary sentence carries no such warning`() {
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
        )
        assertTrue(!d.reading.mayListMoreFoods)
    }

    // ---------------------------------------------------------------- dates

    @Test
    fun `semalam puts the entry on yesterday`() {
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji","date":"2026-10-20"}""",
            "semalam aku makan 2 biji telur",
        )
        assertEquals(today.minusDays(1), d.date)
        assertEquals(today.minusDays(1).toEpochDay(), entry(d, GymAiTestData.egg).epochDay)
        assertTrue(d.reading.corrections.isNotEmpty())
    }

    @Test
    fun `the day is fixed at log time and not derived from the clock`() {
        val d = draft(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 biji telur",
        ).withDate(today.minusDays(5))
        val log = entry(d, GymAiTestData.egg)
        assertEquals(today.minusDays(5).toEpochDay(), log.epochDay)
        assertEquals(1_000L, log.loggedAt)
    }
}
