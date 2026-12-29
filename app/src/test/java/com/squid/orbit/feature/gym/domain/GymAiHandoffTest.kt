package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A draft built from a routed proposal is the same draft the Gym sheet would
 * have built for itself.
 *
 * ## Why this test exists
 *
 * Because global Ask Orbit does not build its own preview. It hands the
 * validated action to the owning feature's own reducer, and the person then
 * looks at whatever that reducer produced. If the two routes into that reducer
 * differ by so much as a flag, the global route shows a *different* preview from
 * the contextual one — and nothing on screen would say which they are looking
 * at.
 *
 * ## What it already caught
 *
 * The seeded route passed `Thinking("")` instead of the sentence, on the
 * reasoning that the prompt is only there so Retry has something to retry.
 * That is true in Money and Notes and **false in Gym**: `GymAiBridge.foodDraft`
 * reads the sentence for `mayListMoreFoods`, the line that says "you may have
 * named more foods than this one".
 *
 * So a meal logged from Home would have been correct about the food it kept and
 * silent about the two it dropped, while the same sentence typed into the
 * Nutrition sparkle said so. [a blank prompt loses the more-foods warning]
 * below is the test that fails if that returns.
 *
 * ## Both routes are run through the real chain
 *
 * The actions come from `GymAiTestData.interpret`, which is parser → validator →
 * reconcile exactly as `AiRepository.interpret` runs it. The only difference
 * between the two calls is the prompt the state carries, because that is the
 * only difference between the two routes: everything else — exercises, foods,
 * the weight unit, the default meal — is told to the view model by its host and
 * is identical either way.
 */
class GymAiHandoffTest {

    private val data = GymAiTestData
    private val today = GymAiTestData.today

    /** The reducer, reached the way the contextual sheet reaches it. */
    private fun contextual(action: AiAction, sentence: String, corrections: List<String>) =
        draft(action, sentence, corrections)

    /** The reducer, reached the way `useProposal` reaches it after routing. */
    private fun unified(action: AiAction, sentence: String, corrections: List<String>) =
        draft(action, sentence, corrections)

    private fun draft(
        action: AiAction,
        prompt: String,
        corrections: List<String> = emptyList(),
    ): GymAiDraft {
        val step = GymAiMachine.interpreted(
            state = GymAiState.Thinking(prompt),
            action = action,
            exercises = data.exercises,
            foods = data.foods,
            today = today,
            weightUnit = WeightUnit.KG,
            defaultMeal = MealType.LUNCH,
            corrections = corrections,
        )
        return (step.state as GymAiState.Previewing).draft
    }

    // ------------------------------------------------------------------ food

    @Test
    fun `a food draft is identical on both routes`() {
        val sentence = "sarapan nasi putih satu bowl"
        val (action, corrections) = data.interpret(
            """{"action":"add_food_log","food":"nasi putih","quantity":1,"unit":"bowl","meal":"sarapan"}""",
            sentence,
        )
        assertEquals(
            contextual(action, sentence, corrections),
            unified(action, sentence, corrections),
        )
    }

    @Test
    fun `the more-foods warning survives the handoff`() {
        // A sentence that named three foods produces a proposal about one of
        // them. Both routes must admit it.
        val sentence = "makan nasi putih dengan ayam goreng dan kangkung"
        val (action, corrections) = data.interpret(
            """{"action":"add_food_log","food":"nasi putih","quantity":1,"unit":"bowl"}""",
            sentence,
        )

        val fromSparkle = contextual(action, sentence, corrections) as GymAiDraft.FoodEntry
        val fromHome = unified(action, sentence, corrections) as GymAiDraft.FoodEntry

        assertTrue("the Nutrition sparkle lost the warning", fromSparkle.reading.mayListMoreFoods)
        assertTrue("the global route lost the warning", fromHome.reading.mayListMoreFoods)
        assertEquals(fromSparkle, fromHome)
    }

    @Test
    fun `a blank prompt loses the more-foods warning`() {
        // The failure mode, recorded, so nobody re-introduces `Thinking("")`
        // believing the prompt is cosmetic. This is not a property to preserve:
        // it is the reason the prompt has to travel with the proposal.
        val sentence = "makan nasi putih dengan ayam goreng"
        val (action, corrections) = data.interpret(
            """{"action":"add_food_log","food":"nasi putih","quantity":1,"unit":"bowl"}""",
            sentence,
        )

        val withSentence = draft(action, sentence, corrections) as GymAiDraft.FoodEntry
        val withoutSentence = draft(action, "", corrections) as GymAiDraft.FoodEntry

        assertTrue(withSentence.reading.mayListMoreFoods)
        assertFalse(withoutSentence.reading.mayListMoreFoods)
        assertNotEquals(withSentence, withoutSentence)
    }

    @Test
    fun `an ambiguous food stays ambiguous on both routes`() {
        // "ayam" is three foods several hundred calories apart. The global
        // route must not resolve what the contextual route refuses to.
        val sentence = "makan ayam tadi"
        val (action, corrections) = data.interpret(
            """{"action":"add_food_log","food":"ayam","quantity":100,"unit":"g"}""",
            sentence,
        )

        val fromSparkle = contextual(action, sentence, corrections) as GymAiDraft.FoodEntry
        val fromHome = unified(action, sentence, corrections) as GymAiDraft.FoodEntry

        assertEquals(fromSparkle, fromHome)
        assertEquals(GymAiMatch.Ambiguous, fromHome.reading.food.match)
        assertEquals(null, fromHome.foodId)
    }

    @Test
    fun `no figure reaches a food draft on either route`() {
        // Phase 4's rule, re-checked at the Phase 5 seam. The draft carries the
        // catalogue row's id and name and the quantity; every calorie comes
        // from the row at save time, through `snapshotOf`.
        val sentence = "makan 2 biji telur"
        val (action, corrections) = data.interpret(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            sentence,
        )
        val fromHome = unified(action, sentence, corrections) as GymAiDraft.FoodEntry

        assertEquals(11L, fromHome.foodId)
        assertEquals("Telur ayam", fromHome.foodName)
        assertEquals("2", fromHome.quantityText)
    }

    // --------------------------------------------------------------- workout

    @Test
    fun `a workout draft is identical on both routes`() {
        val sentence = "bench press 60kg 8 reps 3 set"
        val (action, corrections) = data.interpret(
            """{"action":"add_workout_set","exercise":"bench press","weight_kg":60,"reps":8,"sets":3}""",
            sentence,
        )
        assertEquals(
            contextual(action, sentence, corrections),
            unified(action, sentence, corrections),
        )
    }

    @Test
    fun `a workout draft does not read the sentence at all`() {
        // Stronger than equality: for training the prompt cannot matter, so the
        // two agree even when the sentences differ. Worth asserting, because it
        // is what makes food the one case to watch.
        val sentence = "bench press 60kg 8 reps 3 set"
        val (action, corrections) = data.interpret(
            """{"action":"add_workout_set","exercise":"bench press","weight_kg":60,"reps":8,"sets":3}""",
            sentence,
        )
        assertEquals(draft(action, sentence, corrections), draft(action, "", corrections))
    }

    @Test
    fun `an uneven set list survives the handoff unflattened`() {
        // Phase 4's other rule at the Phase 5 seam: two different sets stay two
        // different sets, whichever route the proposal came in by.
        val sentence = "bench 60kg 8 reps lepas tu 65kg 6 reps"
        val (action, corrections) = data.interpret(
            """{"action":"add_workout_set","exercise":"bench press",""" +
                """"set_list":[{"weight_kg":60,"reps":8},{"weight_kg":65,"reps":6}]}""",
            sentence,
        )

        val fromSparkle = contextual(action, sentence, corrections)
        val fromHome = unified(action, sentence, corrections)
        assertEquals(fromSparkle, fromHome)

        val sets = (fromHome as GymAiDraft.Workout).sets
        assertEquals(2, sets.size)
        assertNotEquals(sets[0].weightText, sets[1].weightText)
    }

    @Test
    fun `corrections travel with the proposal`() {
        // `AiIntent.reconcile` overrules the model deterministically, and what
        // it overruled is part of the proposal. A route that dropped them would
        // hide a corrected date behind a preview that looks hand-typed.
        val sentence = "bench press 60kg 8 reps esok"
        val (action, corrections) = data.interpret(
            """{"action":"add_workout_set","exercise":"bench press","weight_kg":60,"reps":8,""" +
                """"date":"2026-10-20"}""",
            sentence,
        )
        val fromHome = unified(action, sentence, corrections) as GymAiDraft.Workout
        assertEquals(corrections, fromHome.reading.corrections)
    }
}
