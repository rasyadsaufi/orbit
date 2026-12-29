package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.NutritionBasis
import com.squid.orbit.feature.gym.data.PortionUnit
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How nutrition reads on screen.
 *
 * Two principles, both about not overstating what is known:
 *
 * - **Energy is whole.** `338 kcal`, never `337.6 kcal`. A tenth of a kilocalorie
 *   is far below the accuracy of any food figure, and printing it implies a
 *   precision the number does not have.
 * - **Macros get one decimal, and only when it matters.** `31 g`, `4.5 g`,
 *   never `31.0 g`.
 */

/** `1,842` — grouped, whole. */
fun formatKcal(value: Double, withUnit: Boolean = true): String {
    val rounded = if (value.isNaN() || value.isInfinite()) 0L else value.roundToInt().toLong()
    val number = String.format(Locale.US, "%,d", rounded)
    return if (withUnit) "$number kcal" else number
}

/** `126 g`, `4.5 g`, `—` when the figure is genuinely unknown. */
fun formatGrams(value: Double?, withUnit: Boolean = true): String {
    if (value == null || value.isNaN() || value.isInfinite()) return "—"
    val number = trimDecimal(value, decimals = 1)
    return if (withUnit) "$number g" else number
}

/** A logged amount: `1 packet`, `1.5 bowls`, `150 g`. */
fun formatQuantity(quantity: Double, unit: PortionUnit): String {
    val number = trimDecimal(quantity, decimals = 2)
    val plural = quantity > 1.0 && abs(quantity - 1.0) > 0.0001
    // "150 g" never pluralises; "1.5 bowls" does.
    val label = when (unit) {
        PortionUnit.GRAM, PortionUnit.MILLILITRE -> unit.label
        else -> if (plural) unit.plural else unit.label
    }
    return "$number $label"
}

fun formatQuantity(log: FoodLog): String =
    formatQuantity(log.quantity, log.quantityPortionUnit())

/** `Per 100 g`, `Per 100 ml`, `Per packet` — what the stored figures describe. */
fun basisLabel(food: Food): String = when (food.basis) {
    NutritionBasis.PER_100G -> "Per ${trimDecimal(food.basisQuantity, 0)} g"
    NutritionBasis.PER_100ML -> "Per ${trimDecimal(food.basisQuantity, 0)} ml"
    NutritionBasis.PER_SERVING -> {
        val name = food.servingLabel.ifBlank { "serving" }
        if (abs(food.basisQuantity - 1.0) < 0.0001) {
            "Per $name"
        } else {
            "Per ${trimDecimal(food.basisQuantity, 2)} $name"
        }
    }
}

/** The one-line summary under a food's name in a list. */
fun foodSummaryLine(food: Food): String {
    val energy = formatKcal(food.caloriesKcal)
    val basis = when (food.basis) {
        NutritionBasis.PER_100G -> "per 100 g"
        NutritionBasis.PER_100ML -> "per 100 ml"
        NutritionBasis.PER_SERVING -> "per ${food.servingLabel.ifBlank { "serving" }}"
    }
    return "$energy · $basis"
}

// ------------------------------------------------------------------- dates

private val DayMonth = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault())
private val DayMonthYear = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault())

/** `Today`, `Yesterday`, `Fri, 25 Sep`, or with a year once it is not this one. */
fun formatDiaryDate(date: LocalDate, today: LocalDate = LocalDate.now()): String = when {
    date == today -> "Today"
    date == today.minusDays(1) -> "Yesterday"
    date == today.plusDays(1) -> "Tomorrow"
    date.year == today.year -> date.format(DayMonth)
    else -> date.format(DayMonthYear)
}

/** The smaller line under it, so `Today` still says which day it is. */
fun formatDiaryDateDetail(date: LocalDate, today: LocalDate = LocalDate.now()): String =
    if (date.year == today.year) date.format(DayMonth) else date.format(DayMonthYear)

/**
 * The local day a moment belongs to.
 *
 * Every diary date in this module goes through here. A meal eaten at 11pm belongs
 * to that day, not to the UTC day it might fall in — see [FoodLog.epochDay], which
 * is fixed at log time for exactly this reason.
 */
fun localEpochDay(date: LocalDate = LocalDate.now()): Long = date.toEpochDay()

fun epochDayToDate(epochDay: Long): LocalDate = LocalDate.ofEpochDay(epochDay)

// ------------------------------------------------------------------ targets

/**
 * How far along a target a figure is, 0f–1f for the bar, uncapped for the label.
 *
 * Null when no target is set, which the UI renders as a plain number with nothing
 * to compare it against — there is no default target, because prescribing one
 * would be dietary advice.
 */
fun targetProgress(value: Double, target: Double?): Float? {
    if (target == null || target <= 0.0) return null
    return (value / target).toFloat()
}

/** `1,842 / 2,200 kcal`, or just `1,842 kcal` when no target is set. */
fun formatAgainstTarget(value: Double, target: Double?, unit: String): String {
    val left = if (unit == "kcal") formatKcal(value, withUnit = false) else trimDecimal(value, 1)
    if (target == null || target <= 0.0) return "$left $unit"
    val right = if (unit == "kcal") formatKcal(target, withUnit = false) else trimDecimal(target, 1)
    return "$left / $right $unit"
}

/** What is left of a target, or what has been exceeded. Null with no target. */
fun remainingAgainstTarget(value: Double, target: Double?): Double? {
    if (target == null || target <= 0.0) return null
    return target - value
}

private fun trimDecimal(value: Double, decimals: Int): String {
    val safe = if (value.isNaN() || value.isInfinite()) 0.0 else value
    val text = String.format(Locale.US, "%,.${decimals}f", safe)
    if (!text.contains('.')) return text
    return text.trimEnd('0').trimEnd('.')
}
