package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.FoodSourceType
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.NutritionBasis
import com.squid.orbit.feature.gym.data.PortionUnit

/**
 * Builders for the nutrition tests.
 *
 * Deliberately close to the real catalogue: a per-100 g staple, a per-serving
 * packaged food, and a food with only some of its macros known — the three shapes
 * every rule in the module has to hold for.
 */
object NutritionTestData {

    fun food(
        id: Long = 1L,
        name: String = "Nasi putih",
        malayName: String = "",
        brand: String = "",
        aliases: List<String> = emptyList(),
        basis: NutritionBasis = NutritionBasis.PER_100G,
        basisQuantity: Double = 100.0,
        basisUnit: String = PortionUnit.GRAM.name,
        servingLabel: String = "",
        servingSize: Double? = null,
        calories: Double = 130.0,
        protein: Double? = 2.7,
        carbs: Double? = 28.0,
        fat: Double? = 0.3,
        fibre: Double? = 0.4,
        sourceType: FoodSourceType = FoodSourceType.REFERENCE,
        isCustom: Boolean = false,
        favourite: Boolean = false,
        commonRank: Int = 0,
        updatedAt: Long = 0L,
    ): Food = Food(
        id = id,
        name = name,
        malayName = malayName,
        brand = brand,
        aliases = aliases,
        sourceType = sourceType,
        isCustom = isCustom,
        favourite = favourite,
        basis = basis,
        basisQuantity = basisQuantity,
        basisUnit = basisUnit,
        servingLabel = servingLabel,
        servingSize = servingSize,
        caloriesKcal = calories,
        proteinG = protein,
        carbsG = carbs,
        fatG = fat,
        fibreG = fibre,
        commonRank = commonRank,
        updatedAt = updatedAt,
    ).withSearchIndex()

    /** A packaged food defined per packet, with no weight given for the packet. */
    fun packetFood(
        id: Long = 2L,
        name: String = "Keropok lekor packet",
        calories: Double = 210.0,
        protein: Double? = 8.0,
        carbs: Double? = 24.0,
        fat: Double? = 9.0,
    ): Food = food(
        id = id,
        name = name,
        basis = NutritionBasis.PER_SERVING,
        basisQuantity = 1.0,
        basisUnit = PortionUnit.PACKET.name,
        servingLabel = "packet",
        servingSize = null,
        calories = calories,
        protein = protein,
        carbs = carbs,
        fat = fat,
        fibre = null,
    )

    /** A drink defined per 100 ml. */
    fun drink(id: Long = 3L, name: String = "Susu lembu"): Food = food(
        id = id,
        name = name,
        basis = NutritionBasis.PER_100ML,
        basisQuantity = 100.0,
        basisUnit = PortionUnit.MILLILITRE.name,
        calories = 61.0,
        protein = 3.2,
        carbs = 4.8,
        fat = 3.3,
        fibre = 0.0,
    )

    fun log(
        id: Long = 1L,
        food: Food = food(),
        quantity: Double = 100.0,
        unit: PortionUnit = PortionUnit.GRAM,
        meal: MealType = MealType.BREAKFAST,
        epochDay: Long = 20_000L,
        loggedAt: Long = 1_000L,
    ): FoodLog = snapshotOf(
        food = food,
        quantity = quantity,
        unit = unit,
        meal = meal,
        epochDay = epochDay,
        loggedAt = loggedAt,
        logId = id,
    )
}
