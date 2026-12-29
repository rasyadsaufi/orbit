package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiParseResult
import com.squid.orbit.feature.ai.domain.AiParser
import com.squid.orbit.feature.ai.domain.AiValidationResult
import com.squid.orbit.feature.ai.domain.AiValidator
import com.squid.orbit.feature.gym.data.Equipment
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.FoodSourceType
import com.squid.orbit.feature.gym.data.MuscleGroup
import com.squid.orbit.feature.gym.data.NutritionBasis
import com.squid.orbit.feature.gym.data.PortionUnit
import com.squid.orbit.feature.gym.data.TrackingType
import org.junit.Assert.assertTrue
import java.time.LocalDate

/**
 * Fixtures for the Gym and Nutrition AI tests.
 *
 * ## Why the model's output is written out by hand
 *
 * Because the model is not here, and a test that mocked it would be asserting
 * what this file believes the model does. What *is* real is the JSON shape
 * taught by `AiPrompts.structuredSystem` — every string below is either a worked
 * example from that prompt or the same shape — so the tests start from the
 * string and run it through `AiParser`, `AiValidator` and `AiIntent.reconcile`
 * exactly as `AiRepository.interpret` does. Everything downstream of the model
 * is the shipping code.
 *
 * ## Why the fixtures are small and named like real rows
 *
 * One exercise per tracking type, and a handful of foods with genuinely
 * different bases — per-100 g rice, a per-piece egg, three kinds of chicken that
 * differ only by cooking method. The chicken is the point: it is the ambiguity
 * that matters in a Malaysian food diary, and it is several hundred calories
 * wide.
 */
internal object GymAiTestData {

    val today: LocalDate = LocalDate.of(2026, 10, 7)

    // ------------------------------------------------------------ exercises

    fun exercise(
        id: Long,
        name: String,
        tracking: TrackingType = TrackingType.WEIGHT_REPS,
    ) = Exercise(
        id = id,
        name = name,
        muscleGroup = MuscleGroup.OTHER,
        equipment = Equipment.OTHER,
        trackingType = tracking,
    )

    /** One of each tracking type, named as the seeded library names them. */
    val exercises: List<Exercise> = listOf(
        exercise(1, "Bench Press", TrackingType.WEIGHT_REPS),
        exercise(2, "Back Squat", TrackingType.WEIGHT_REPS),
        exercise(3, "Pull-Up", TrackingType.BODYWEIGHT_REPS),
        exercise(4, "Burpee", TrackingType.REPS_ONLY),
        exercise(5, "Plank", TrackingType.DURATION),
        exercise(6, "Treadmill Run", TrackingType.DISTANCE_DURATION),
        exercise(7, "Lat Pulldown", TrackingType.WEIGHT_REPS),
        exercise(8, "Barbell Row", TrackingType.WEIGHT_REPS),
    )

    // ----------------------------------------------------------------- food

    /** A per-100 g food with a known serving size, so bowls are legal. */
    val riceWhite = Food(
        id = 10,
        name = "Nasi putih",
        malayName = "Nasi putih",
        aliases = listOf("white rice", "steamed rice"),
        sourceType = FoodSourceType.REFERENCE,
        isCustom = false,
        basis = NutritionBasis.PER_100G,
        basisQuantity = 100.0,
        basisUnit = PortionUnit.GRAM.name,
        servingLabel = PortionUnit.BOWL.name,
        servingSize = 180.0,
        caloriesKcal = 130.0,
        proteinG = 2.7,
        carbsG = 28.2,
        fatG = 0.3,
    ).withSearchIndex()

    /** A per-serving food measured in pieces — "2 biji telur". */
    val egg = Food(
        id = 11,
        name = "Telur ayam",
        malayName = "Telur",
        aliases = listOf("egg", "chicken egg"),
        sourceType = FoodSourceType.REFERENCE,
        isCustom = false,
        basis = NutritionBasis.PER_SERVING,
        basisQuantity = 1.0,
        basisUnit = PortionUnit.PIECE.name,
        servingLabel = PortionUnit.PIECE.name,
        servingSize = 1.0,
        caloriesKcal = 72.0,
        proteinG = 6.3,
        carbsG = 0.4,
        fatG = 4.8,
    ).withSearchIndex()

    /**
     * Three kinds of chicken, differing only in how they were cooked.
     *
     * The whole reason food resolution refuses to break a tie. Nobody can tell
     * from "ayam" which of these was eaten, and the gap between them is large.
     */
    val chickenFried = Food(
        id = 12,
        name = "Ayam goreng",
        malayName = "Ayam goreng",
        aliases = listOf("fried chicken"),
        sourceType = FoodSourceType.ESTIMATE,
        isCustom = false,
        basis = NutritionBasis.PER_100G,
        basisQuantity = 100.0,
        basisUnit = PortionUnit.GRAM.name,
        caloriesKcal = 260.0,
        proteinG = 24.0,
        carbsG = 8.0,
        fatG = 15.0,
    ).withSearchIndex()

    val chickenGrilled = chickenFried.copy(
        id = 13,
        name = "Ayam panggang",
        malayName = "Ayam panggang",
        aliases = listOf("grilled chicken"),
        caloriesKcal = 180.0,
        fatG = 7.0,
    ).withSearchIndex()

    val chickenBoiled = chickenFried.copy(
        id = 14,
        name = "Ayam rebus",
        malayName = "Ayam rebus",
        aliases = listOf("boiled chicken"),
        caloriesKcal = 150.0,
        fatG = 4.0,
    ).withSearchIndex()

    /** A food with no serving size, so portion units are illegal for it. */
    val kangkung = Food(
        id = 15,
        name = "Kangkung",
        malayName = "Kangkung",
        sourceType = FoodSourceType.REFERENCE,
        isCustom = false,
        basis = NutritionBasis.PER_100G,
        basisQuantity = 100.0,
        basisUnit = PortionUnit.GRAM.name,
        servingSize = null,
        caloriesKcal = 19.0,
        proteinG = 2.6,
        carbsG = 3.1,
        fatG = 0.2,
    ).withSearchIndex()

    val foods: List<Food> = listOf(
        riceWhite, egg, chickenFried, chickenGrilled, chickenBoiled, kangkung,
    )

    // ------------------------------------------------------- the real chain

    /**
     * Parser → validator → reconcile, exactly as `AiRepository.interpret` runs
     * it. Returns the action and the deterministic corrections beside it.
     */
    fun interpret(
        modelOutput: String,
        prompt: String,
        today: LocalDate = this.today,
    ): Pair<AiAction, List<String>> {
        val parsed = AiParser.parse(modelOutput)
        assertTrue("the fixture did not parse: $parsed", parsed is AiParseResult.Parsed)
        val json = (parsed as AiParseResult.Parsed).json

        val validated = AiValidator.validate(json, today)
        assertTrue("the validator rejected the fixture: $validated", validated is AiValidationResult.Accepted)
        val action = (validated as AiValidationResult.Accepted).action

        val read = com.squid.orbit.feature.ai.domain.AiIntent.reconcile(action, prompt, today)
        return read.action to read.corrections
    }
}
