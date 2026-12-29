package com.squid.orbit.feature.gym.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.FoodSourceType
import com.squid.orbit.feature.gym.data.MealOrder
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.NutritionBasis
import com.squid.orbit.feature.gym.data.PortionUnit
import java.time.LocalDate

/**
 * Every nutrition figure in the app is produced here, once.
 *
 * Two rules hold the whole module together:
 *
 * 1. **Nothing is stored multiplied.** A diary entry keeps the food's per-basis
 *    figures and a quantity; what a portion actually came to is computed on read.
 *    There is no `totalCalories` column anywhere, so there is no second number to
 *    drift from the first when a quantity is corrected.
 * 2. **Unknown is not zero.** A source that gives energy but not fat yields a null
 *    fat, and a day's fat total then says "incomplete" rather than quietly
 *    reporting a figure that is missing a meal's worth of it.
 */

/** A set of nutrients. Nulls mean *not known* — never *none*. */
@Immutable
data class Nutrients(
    val caloriesKcal: Double = 0.0,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fibreG: Double? = null,
) {
    val hasCompleteMacros: Boolean
        get() = proteinG != null && carbsG != null && fatG != null

    fun scaledBy(factor: Double): Nutrients = Nutrients(
        caloriesKcal = caloriesKcal * factor,
        proteinG = proteinG?.times(factor),
        carbsG = carbsG?.times(factor),
        fatG = fatG?.times(factor),
        fibreG = fibreG?.times(factor),
    )

    fun isFinite(): Boolean = listOf(caloriesKcal, proteinG, carbsG, fatG, fibreG)
        .all { it == null || it.isFinite() }

    companion object {
        val Empty = Nutrients()
    }
}

/**
 * What a unit measures. Named portions require a food-specific conversion.
 */
enum class UnitKind { MASS, VOLUME, PORTION }

fun PortionUnit.kind(): UnitKind = when (this) {
    PortionUnit.GRAM -> UnitKind.MASS
    PortionUnit.MILLILITRE -> UnitKind.VOLUME
    else -> UnitKind.PORTION
}

/**
 * Legacy multiplier for existing diary snapshots. Keep the historical
 * interpretation of their stored unit and size. New food choices use [FoodUnits].
 */
fun scaleFactor(
    basis: NutritionBasis,
    basisQuantity: Double,
    basisUnit: PortionUnit,
    servingSize: Double?,
    quantity: Double,
    quantityUnit: PortionUnit,
): Double? {
    if (basisQuantity <= 0.0) return null
    if (quantity < 0.0 || quantity.isNaN() || quantity.isInfinite()) return null

    val from = quantityUnit.kind()
    val to = basisUnit.kind()

    return when {
        // Legacy logs used any named portion as the food's own portion.
        from == to -> quantity / basisQuantity

        // A weight or a volume of something defined per serving.
        to == UnitKind.PORTION && servingSize != null && servingSize > 0.0 ->
            (quantity / servingSize) / basisQuantity

        // Portions of something defined per 100 g or per 100 ml.
        from == UnitKind.PORTION && servingSize != null && servingSize > 0.0 ->
            (quantity * servingSize) / basisQuantity

        // Mass of a volume-based food, or the reverse. Without a density this is
        // not a conversion, it is a guess.
        else -> null
    }
}

/** The food's own nutrition, per its basis. */
fun Food.baseNutrients(): Nutrients =
    Nutrients(caloriesKcal, proteinG, carbsG, fatG, fibreG)

/** The snapshot a diary entry carries, per the basis it was logged against. */
fun FoodLog.baseNutrients(): Nutrients =
    Nutrients(caloriesKcal, proteinG, carbsG, fatG, fibreG)

fun Food.basisPortionUnit(): PortionUnit = PortionUnit.of(basisUnit)

fun FoodLog.basisPortionUnit(): PortionUnit = PortionUnit.of(basisUnit)

fun FoodLog.quantityPortionUnit(): PortionUnit = PortionUnit.of(quantityUnit)

/**
 * What a quantity of this food comes to — the live preview, before logging.
 *
 * Null when the unit cannot be converted; the caller should not have offered it.
 */
fun Food.nutrientsFor(quantity: Double, unit: PortionUnit): Nutrients? {
    val factor = foodUnits().factor(quantity, unit) ?: return null
    return baseNutrients().scaledBy(factor).takeIf { it.isFinite() }
}

/**
 * What a diary entry came to.
 *
 * Computed from the entry's **own snapshot**, never from the catalogue — which is
 * what makes a day in March keep saying what it said in March after the food has
 * been edited, or deleted outright.
 */
fun FoodLog.nutrients(): Nutrients {
    val factor = scaleFactor(
        basis = basis,
        basisQuantity = basisQuantity,
        basisUnit = basisPortionUnit(),
        servingSize = servingSize,
        quantity = quantity,
        quantityUnit = quantityPortionUnit(),
    ) ?: return Nutrients.Empty
    return baseNutrients().scaledBy(factor)
}

/** Food-specific units. An untyped per-serving size cannot define mass or volume. */
class FoodUnits(
    private val basisUnit: PortionUnit,
    private val basisQuantity: Double,
    servingLabel: String,
    servingSize: Double?,
) {
    private val portion = PortionUnit.find(servingLabel)?.takeIf { it.kind() == UnitKind.PORTION }
    private val size = servingSize?.takeIf(::isValidQuantity)
    val units: List<PortionUnit> = listOfNotNull(
        basisUnit,
        portion.takeIf { basisUnit.kind() != UnitKind.PORTION && size != null },
    )
    val physicalUnit = basisUnit.takeIf { it.kind() != UnitKind.PORTION }

    fun factor(quantity: Double, unit: PortionUnit): Double? {
        if (!isValidQuantity(basisQuantity) || !isValidQuantity(quantity)) return null
        val amount = inBasisUnits(unit)?.let { quantity * it } ?: return null
        return (amount / basisQuantity).takeIf(::isValidQuantity)
    }

    fun convert(quantity: Double, from: PortionUnit, to: PortionUnit): Double? {
        val source = inBasisUnits(from) ?: return null
        val target = inBasisUnits(to) ?: return null
        return (quantity * (source / target)).takeIf(::isValidQuantity)
    }

    private fun inBasisUnits(unit: PortionUnit): Double? = when {
        unit == basisUnit -> 1.0
        unit in units -> size
        else -> null
    }
}

fun Food.foodUnits() = FoodUnits(basisPortionUnit(), basisQuantity, servingLabel, servingSize)

fun FoodLog.foodUnits() = FoodUnits(basisPortionUnit(), basisQuantity, servingLabel, servingSize)

fun allowedUnitsFor(food: Food): List<PortionUnit> = food.foodUnits().units

fun defaultQuantityFor(food: Food): Double =
    if (defaultUnitFor(food).kind() == UnitKind.PORTION) 1.0 else food.basisQuantity

fun defaultUnitFor(food: Food): PortionUnit = allowedUnitsFor(food).last()

// --------------------------------------------------------------- aggregation

/**
 * A day's or a meal's figures.
 *
 * [entriesMissingMacros] is the honest part: it counts entries whose source never
 * gave a full macro breakdown, so the UI can say the protein figure is a floor
 * rather than a total. A tracker that silently treats unknown as zero is telling
 * you that you ate no fat.
 */
@Immutable
data class NutritionTotals(
    val caloriesKcal: Double = 0.0,
    val proteinG: Double = 0.0,
    val carbsG: Double = 0.0,
    val fatG: Double = 0.0,
    val fibreG: Double = 0.0,
    val entryCount: Int = 0,
    val entriesMissingMacros: Int = 0,
) {
    val isEmpty: Boolean get() = entryCount == 0
    val macrosComplete: Boolean get() = entriesMissingMacros == 0

    /** Any fibre worth showing. Fibre is optional throughout and often absent. */
    val hasFibre: Boolean get() = fibreG > 0.0
}

fun totalsOf(logs: List<FoodLog>): NutritionTotals {
    var calories = 0.0
    var protein = 0.0
    var carbs = 0.0
    var fat = 0.0
    var fibre = 0.0
    var incomplete = 0

    for (log in logs) {
        val n = log.nutrients()
        calories += n.caloriesKcal
        protein += n.proteinG ?: 0.0
        carbs += n.carbsG ?: 0.0
        fat += n.fatG ?: 0.0
        fibre += n.fibreG ?: 0.0
        if (!n.hasCompleteMacros) incomplete++
    }

    return NutritionTotals(
        caloriesKcal = calories,
        proteinG = protein,
        carbsG = carbs,
        fatG = fat,
        fibreG = fibre,
        entryCount = logs.size,
        entriesMissingMacros = incomplete,
    )
}

/** One day's entries, split into the four sections, in the order they are shown. */
fun mealSections(logs: List<FoodLog>): List<MealSection> {
    val byMeal = logs.groupBy { it.mealType }
    return MealOrder.map { meal ->
        val entries = byMeal[meal].orEmpty().sortedWith(
            compareBy({ it.loggedAt }, { it.id }),
        )
        MealSection(meal = meal, entries = entries, totals = totalsOf(entries))
    }
}

/** One meal, its entries, and its subtotal — derived from the same entries. */
@Immutable
data class MealSection(
    val meal: MealType,
    val entries: List<FoodLog>,
    val totals: NutritionTotals,
) {
    val isEmpty: Boolean get() = entries.isEmpty()
}

/** A whole day. The daily figure is the sum of the same rows the meals show. */
@Immutable
data class NutritionDay(
    val date: LocalDate,
    val sections: List<MealSection> = emptyList(),
    val totals: NutritionTotals = NutritionTotals(),
) {
    val isEmpty: Boolean get() = totals.isEmpty
}

fun nutritionDay(date: LocalDate, logs: List<FoodLog>): NutritionDay =
    NutritionDay(date = date, sections = mealSections(logs), totals = totalsOf(logs))

// --------------------------------------------------------------- validation

/**
 * Whether a typed nutrition figure is usable.
 *
 * Negative energy and negative macros are rejected outright — they are not a
 * quirky recipe, they are a typo. Everything else is allowed through, including
 * combinations where the calories do not equal `4p + 4c + 9f`: real labels differ
 * from that identity because of fibre, sugar alcohols, rounding and the
 * analytical method used, and "correcting" a user's transcription of a real label
 * would be the app inventing data.
 */
fun isValidNutritionValue(value: Double?): Boolean {
    if (value == null) return true
    return !value.isNaN() && !value.isInfinite() && value >= 0.0
}

fun isValidQuantity(value: Double): Boolean =
    !value.isNaN() && !value.isInfinite() && value > 0.0

/** Every figure on a food, checked together. */
fun hasValidNutrition(food: Food): Boolean =
    isValidNutritionValue(food.caloriesKcal) &&
        isValidNutritionValue(food.proteinG) &&
        isValidNutritionValue(food.carbsG) &&
        isValidNutritionValue(food.fatG) &&
        isValidNutritionValue(food.fibreG) &&
        food.basisQuantity > 0.0 &&
        food.name.isNotBlank()

/**
 * The energy those macros would imply, by the Atwater factors.
 *
 * Offered as a *hint* in the custom-food editor and never enforced. It exists so
 * a mistyped decimal point is visible, not so the app can overrule a label.
 */
fun atwaterEstimate(proteinG: Double?, carbsG: Double?, fatG: Double?): Double? {
    if (proteinG == null || carbsG == null || fatG == null) return null
    return 4.0 * proteinG + 4.0 * carbsG + 9.0 * fatG
}

// ----------------------------------------------------------------- snapshot

/**
 * Builds the diary entry for a food, copying everything needed to survive the
 * food being edited or deleted later.
 *
 * [epochDay] is passed in rather than taken from the clock so the caller decides
 * which day this belongs to — which is what makes logging onto a past date, and
 * moving an entry between days, ordinary operations rather than special cases.
 */
fun snapshotOf(
    food: Food,
    quantity: Double,
    unit: PortionUnit,
    meal: MealType,
    epochDay: Long,
    loggedAt: Long = System.currentTimeMillis(),
    logId: Long = 0L,
): FoodLog = FoodLog(
    id = logId,
    foodId = food.id.takeIf { it != 0L },
    foodName = food.name,
    brandName = food.brand,
    mealType = meal,
    epochDay = epochDay,
    loggedAt = loggedAt,
    quantity = quantity,
    quantityUnit = unit.name,
    basis = food.basis,
    basisQuantity = food.basisQuantity,
    basisUnit = food.basisUnit,
    servingLabel = food.servingLabel,
    servingSize = food.servingSize,
    caloriesKcal = food.caloriesKcal,
    proteinG = food.proteinG,
    carbsG = food.carbsG,
    fatG = food.fatG,
    fibreG = food.fibreG,
    sourceType = food.sourceType,
)

/**
 * Re-quantifies an existing entry **without** consulting the catalogue.
 *
 * This is the operation behind "change 1 bowl to 1.5 bowls". It deliberately
 * rescales the entry's own snapshot: correcting a portion must not quietly pull
 * in a figure that has been edited since, or an old day would change because a
 * recent typo was fixed.
 */
fun FoodLog.withQuantity(quantity: Double, unit: PortionUnit = quantityPortionUnit()): FoodLog =
    copy(quantity = quantity, quantityUnit = unit.name)

/** Moving an entry to another meal, or another day. Nutrition is untouched. */
fun FoodLog.movedTo(meal: MealType = mealType, epochDay: Long = this.epochDay): FoodLog =
    copy(mealType = meal, epochDay = epochDay)

/** True when the entry's figures came from a generic estimate rather than a source. */
fun FoodLog.isEstimate(): Boolean = sourceType == FoodSourceType.ESTIMATE
