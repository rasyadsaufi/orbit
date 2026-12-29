package com.squid.orbit.feature.gym.ui.nutrition

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.MealOrder
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.PortionUnit
import com.squid.orbit.feature.gym.data.label
import com.squid.orbit.feature.gym.domain.Nutrients
import com.squid.orbit.feature.gym.domain.baseNutrients
import com.squid.orbit.feature.gym.domain.formatGrams
import com.squid.orbit.feature.gym.domain.formatKcal
import com.squid.orbit.feature.gym.domain.quantityPortionUnit
import com.squid.orbit.feature.gym.domain.FoodUnits
import com.squid.orbit.feature.gym.domain.foodUnits
import com.squid.orbit.feature.gym.domain.isValidQuantity
import com.squid.orbit.feature.gym.domain.nutrients
import com.squid.orbit.feature.gym.domain.withQuantity
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymGhostButton
import com.squid.orbit.feature.gym.ui.components.GymPill
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymTextField

/**
 * Choosing how much, and seeing what it comes to.
 *
 * Shared between logging a new food and correcting one already logged, so the two
 * cannot drift apart — the second is the more dangerous of the pair, because a
 * correction must rescale the entry's own snapshot rather than re-reading a food
 * that may have been edited since.
 *
 * The totals under the field update as it is typed, which is the point: the
 * question a person is actually asking is "what does *this much* come to", and
 * making them commit before finding out is the wrong order.
 */
@Composable
fun QuantityPicker(
    quantityText: String,
    onQuantityChange: (String) -> Unit,
    unit: PortionUnit,
    allowedUnits: List<PortionUnit>,
    onUnitChange: (PortionUnit) -> Unit,
    conversion: String? = null,
    modifier: Modifier = Modifier,
) {
    val spacing = OrbitTheme.spacing
    Column(modifier = modifier.fillMaxWidth()) {
        GymSectionLabel(text = "Quantity (" + unit.label + ")")
        Spacer(Modifier.height(spacing.sm))
        GymTextField(
            value = quantityText,
            onValueChange = onQuantityChange,
            placeholder = "Amount",
            keyboardType = KeyboardType.Decimal,
        )
        if (conversion != null) {
            Text(conversion, style = MaterialTheme.typography.bodySmall, color = OrbitTheme.colors.textSecondary)
        }
        if (allowedUnits.size > 1) {
            Spacer(Modifier.height(spacing.sm))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                allowedUnits.forEach { candidate ->
                    GymPill(
                        label = candidate.label,
                        selected = candidate == unit,
                        onClick = { onUnitChange(candidate) },
                    )
                }
            }
        }
    }
}

/** The live figures for the chosen amount. `—` where the source never said. */
@Composable
fun NutrientPreview(nutrients: Nutrients, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = formatKcal(nutrients.caloriesKcal, withUnit = false),
                style = MaterialTheme.typography.displaySmall,
                color = colors.gym,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "kcal",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textTertiary,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        Spacer(Modifier.height(spacing.md))
        PreviewRow("Protein", nutrients.proteinG)
        PreviewRow("Carbs", nutrients.carbsG)
        PreviewRow("Fat", nutrients.fatG)
        if (nutrients.fibreG != null) {
            PreviewRow("Fibre", nutrients.fibreG)
        }
        if (!nutrients.hasCompleteMacros) {
            Spacer(Modifier.height(spacing.sm))
            Text(
                text = "A dash means the source did not give that value — not that " +
                    "there is none of it.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
        }
    }
}

@Composable
private fun PreviewRow(
    label: String,
    value: Double?,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatGrams(value),
            style = MaterialTheme.typography.bodyMedium,
            color = if (value == null) colors.textTertiary else colors.textPrimary,
        )
    }
}

/**
 * Correcting an entry already in the diary.
 *
 * Rescaling uses the entry's **own snapshot** — [FoodLog.baseNutrients] and its
 * stored basis — so changing "1 bowl" to "1.5 bowls" cannot pull in a figure that
 * has been edited since. A day in March stays a day in March.
 */
@Composable
fun LoggedFoodEditor(
    log: FoodLog,
    onSave: (Double, PortionUnit) -> Unit,
    onMove: (MealType) -> Unit,
    onDeleteRequested: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    var quantityText by remember(log.id) {
        mutableStateOf(trimTypedNumber(log.quantity))
    }
    var unit by remember(log.id) { mutableStateOf(log.quantityPortionUnit()) }

    val definition = log.foodUnits()
    val legacyUnit = log.quantityPortionUnit().takeUnless { it in definition.units }
    val units = legacyUnit?.let(::listOf) ?: definition.units
    val quantity = parseFoodQuantity(quantityText)
    val preview = quantity?.let { amount ->
        if (legacyUnit != null) log.withQuantity(amount, unit).nutrients()
        else definition.factor(amount, unit)?.let { log.baseNutrients().scaledBy(it) }
    }?.takeIf { it.isFinite() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 28.dp),
    ) {
        Text(
            text = log.foodName,
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        if (log.brandName.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = log.brandName,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textTertiary,
            )
        }

        Spacer(Modifier.height(spacing.xl))
        QuantityPicker(
            quantityText = quantityText,
            onQuantityChange = { quantityText = it },
            unit = unit,
            allowedUnits = units,
            onUnitChange = { target ->
                quantityText = convertedQuantityText(definition, quantityText, unit, target)
                unit = target
            },
            conversion = definition.conversionLabel(),
        )

        Spacer(Modifier.height(spacing.xl))
        if (preview != null) {
            NutrientPreview(preview)
        } else {
            Text(
                text = "Enter an amount.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textTertiary,
            )
        }

        Spacer(Modifier.height(spacing.xl))
        GymSectionLabel(text = "Meal")
        Spacer(Modifier.height(spacing.sm))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MealOrder.forEach { meal ->
                GymPill(
                    label = meal.label(),
                    selected = meal == log.mealType,
                    onClick = { onMove(meal) },
                )
            }
        }

        Spacer(Modifier.height(spacing.xxl))
        QuantitySaveButton("Save changes", definition, quantity, unit, preview != null, onSave)
        Spacer(Modifier.height(spacing.md))
        GymGhostButton(
            text = "Remove from this day",
            onClick = onDeleteRequested,
            tint = colors.expense,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

internal fun parseFoodQuantity(text: String): Double? =
    text.replace(',', '.').toDoubleOrNull()?.takeIf(::isValidQuantity)

internal fun convertedQuantityText(
    definition: FoodUnits, text: String, from: PortionUnit, to: PortionUnit,
): String = parseFoodQuantity(text)?.let {
    definition.convert(it, from, to)?.let(::trimTypedNumber)
} ?: text

internal fun FoodUnits.conversionLabel(): String? {
    val physical = physicalUnit ?: return null
    val portion = units.firstOrNull { it != physical } ?: return null
    val size = convert(1.0, portion, physical) ?: return null
    return "1 " + portion.label + " = " + trimTypedNumber(size) + " " + physical.label
}

@Composable
internal fun QuantitySaveButton(
    title: String,
    definition: FoodUnits,
    quantity: Double?,
    unit: PortionUnit,
    canSave: Boolean,
    onSave: (Double, PortionUnit) -> Unit,
) {
    var pending by remember { mutableStateOf<Pair<Double, PortionUnit>?>(null) }
    GymButton(
        text = title,
        enabled = canSave && quantity != null,
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            val amount = quantity ?: return@GymButton
            if (definition.largeQuantityMessage(amount, unit) != null) pending = amount to unit
            else onSave(amount, unit)
        },
    )
    pending?.let { (amount, chosenUnit) ->
        LargeQuantityDialog(
            message = definition.largeQuantityMessage(amount, chosenUnit).orEmpty(),
            onDismiss = { pending = null },
            onConfirm = {
                pending = null
                onSave(amount, chosenUnit)
            },
        )
    }
}

internal fun FoodUnits.largeQuantityMessage(amount: Double, unit: PortionUnit): String? {
    val physical = physicalUnit
    val equivalent = physical?.let { convert(amount, unit, it) }
    // Confirm bulk entries over 2 kg/2 L, or over 20 portions when size is unknown.
    if (!(equivalent?.let { it > 2_000.0 } ?: (amount > 20.0))) return null
    val selected = trimTypedNumber(amount) + " " + if (amount == 1.0) unit.label else unit.plural
    val detail = when {
        equivalent == null -> "An equivalent mass or volume is unavailable."
        unit == physical -> "This exceeds 2,000 " + unit.label + "."
        else -> "That equals " + trimTypedNumber(equivalent) + " " + physical?.label + "."
    }
    return "Save " + selected + "? " + detail
}

@Composable
internal fun LargeQuantityDialog(message: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirm large quantity") },
        text = { Text(message) },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Save quantity") } },
    )
}

fun trimTypedNumber(value: Double): String =
    if (value.isFinite()) java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
    else ""
