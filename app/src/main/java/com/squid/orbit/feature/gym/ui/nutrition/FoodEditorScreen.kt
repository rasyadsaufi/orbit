package com.squid.orbit.feature.gym.ui.nutrition

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.FoodSourceType
import com.squid.orbit.feature.gym.data.NutritionBasis
import com.squid.orbit.feature.gym.data.PortionUnit
import com.squid.orbit.feature.gym.domain.atwaterEstimate
import com.squid.orbit.feature.gym.domain.formatKcal
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymPill
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymTextField
import kotlin.math.abs

/**
 * Creating a food of your own, and editing one.
 *
 * This is the screen that makes the rest honest. No catalogue can know what the
 * chicken wrap from the shop near your office contains, and guessing on your
 * behalf would be worse than useless — so you enter the numbers off the label or
 * the receipt, and they are yours.
 *
 * ## What it refuses, and what it does not
 *
 * Negative values are rejected: they are a typo, never a recipe. A name and a
 * calorie figure are required; every macro is optional, and leaving one blank
 * stores it as genuinely unknown rather than as zero.
 *
 * It does **not** enforce `calories = 4p + 4c + 9f`. Real labels break that
 * identity all the time — fibre, sugar alcohols, rounding, different analytical
 * methods — and an app that "corrects" a transcribed label is inventing data. The
 * Atwater figure is shown as a hint when it is far off, which catches a misplaced
 * decimal point without overruling anyone.
 */
@Composable
fun FoodEditorScreen(
    viewModel: NutritionViewModel,
    foodId: Long?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val editing = foodId != null
    val stored = state.foodOf(foodId)

    var name by remember { mutableStateOf("") }
    var brand by remember { mutableStateOf("") }
    var malayName by remember { mutableStateOf("") }
    var basis by remember { mutableStateOf(NutritionBasis.PER_SERVING) }
    var servingLabel by remember { mutableStateOf("serving") }
    var servingSize by remember { mutableStateOf("") }
    var calories by remember { mutableStateOf("") }
    var protein by remember { mutableStateOf("") }
    var carbs by remember { mutableStateOf("") }
    var fat by remember { mutableStateOf("") }
    var fibre by remember { mutableStateOf("") }
    var prefilled by remember { mutableStateOf(false) }

    LaunchedEffect(stored?.id, state.ready) {
        if (prefilled) return@LaunchedEffect
        if (editing) {
            val record = stored ?: return@LaunchedEffect
            name = record.name
            brand = record.brand
            malayName = record.malayName
            basis = record.basis
            servingLabel = record.servingLabel.ifBlank { "serving" }
            servingSize = if (record.basis == NutritionBasis.PER_SERVING) ""
                else record.servingSize?.let(::trimTypedNumber).orEmpty()
            calories = numberField(record.caloriesKcal)
            protein = numberFieldOrBlank(record.proteinG)
            carbs = numberFieldOrBlank(record.carbsG)
            fat = numberFieldOrBlank(record.fatG)
            fibre = numberFieldOrBlank(record.fibreG)
            prefilled = true
        } else if (state.ready) {
            prefilled = true
        }
    }

    val caloriesValue = calories.parseNumber()
    val proteinValue = protein.parseNumber()
    val carbsValue = carbs.parseNumber()
    val fatValue = fat.parseNumber()
    val fibreValue = fibre.parseNumber()

    val anyNegative = listOf(caloriesValue, proteinValue, carbsValue, fatValue, fibreValue)
        .any { it != null && it < 0.0 }
    val portion = PortionUnit.find(servingLabel)?.takeUnless {
        it == PortionUnit.GRAM || it == PortionUnit.MILLILITRE
    }
    val portionSize = parseFoodQuantity(servingSize)
    val validPortion = when {
        basis == NutritionBasis.PER_SERVING -> portion != null
        servingSize.isBlank() -> true
        else -> portion != null && portionSize != null
    }
    val canSave = validPortion && name.isNotBlank() && caloriesValue != null && caloriesValue >= 0.0 && !anyNegative

    if (editing && state.ready && stored == null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = spacing.gutter),
        ) {
            Spacer(Modifier.height(spacing.sm))
            OrbitTopBar(onBack = onDone, title = "Food")
            Spacer(Modifier.height(spacing.xxl))
            Text(
                text = "This food no longer exists",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
            )
        }
        return
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = spacing.gutter)
                .padding(bottom = 48.dp),
        ) {
            Spacer(Modifier.height(spacing.sm))
            OrbitTopBar(
                onBack = onDone,
                title = if (editing) "Edit food" else "New food",
            )

            Spacer(Modifier.height(spacing.xl))
            GymScreenTitle(
                text = name.ifBlank { "Untitled food" },
                supporting = "Your numbers, kept on this device.",
                modifier = Modifier.entrance(0),
            )

            Spacer(Modifier.height(spacing.xl))
            GymTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = "Food name",
                modifier = Modifier.entrance(1),
            )
            Spacer(Modifier.height(spacing.md))
            GymTextField(
                value = brand,
                onValueChange = { brand = it },
                placeholder = "Brand or shop (optional)",
                modifier = Modifier.entrance(1),
            )
            Spacer(Modifier.height(spacing.md))
            GymTextField(
                value = malayName,
                onValueChange = { malayName = it },
                placeholder = "Malay name (optional) — helps you find it later",
                modifier = Modifier.entrance(1),
            )

            // -------------------------------------------------------- basis

            Spacer(Modifier.height(spacing.xl))
            GymSectionLabel(text = "The numbers below are per", modifier = Modifier.entrance(2))
            Spacer(Modifier.height(spacing.sm))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .entrance(2),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasisPill("100 g", basis == NutritionBasis.PER_100G) {
                    basis = NutritionBasis.PER_100G
                }
                BasisPill("100 ml", basis == NutritionBasis.PER_100ML) {
                    basis = NutritionBasis.PER_100ML
                }
                BasisPill("A serving", basis == NutritionBasis.PER_SERVING) {
                    basis = NutritionBasis.PER_SERVING
                }
            }

            Spacer(Modifier.height(spacing.md))
            GymTextField(
                value = servingLabel,
                onValueChange = { servingLabel = it },
                placeholder = "Portion unit (e.g. serving, packet, piece, bowl)",
            )
            if (basis != NutritionBasis.PER_SERVING) {
                val unitLabel = if (basis == NutritionBasis.PER_100G) "g" else "ml"
                Spacer(Modifier.height(spacing.sm))
                GymTextField(
                    value = servingSize,
                    onValueChange = { servingSize = it },
                    placeholder = "Optional " + unitLabel + " per portion",
                    keyboardType = KeyboardType.Decimal,
                )
            }
            if (!validPortion) {
                Text(
                    text = "Choose a supported portion name and enter a positive size when required.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.expense,
                )
            }

            // ---------------------------------------------------- nutrition

            Spacer(Modifier.height(spacing.xl))
            GymSectionLabel(text = "Nutrition", modifier = Modifier.entrance(3))
            Spacer(Modifier.height(spacing.sm))
            NumberField(calories, { calories = it }, "Calories (kcal)", required = true)
            Spacer(Modifier.height(spacing.sm))
            NumberField(protein, { protein = it }, "Protein (g)")
            Spacer(Modifier.height(spacing.sm))
            NumberField(carbs, { carbs = it }, "Carbohydrates (g)")
            Spacer(Modifier.height(spacing.sm))
            NumberField(fat, { fat = it }, "Fat (g)")
            Spacer(Modifier.height(spacing.sm))
            NumberField(fibre, { fibre = it }, "Fibre (g)")

            Spacer(Modifier.height(spacing.sm))
            Text(
                text = "Leave a field blank if the label does not give it. Blank is " +
                    "stored as “not known”, which is more useful than a zero.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )

            if (anyNegative) {
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = "Nutrition values cannot be negative.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.expense,
                )
            }

            // A hint, never a rule. See the class note.
            val atwater = atwaterEstimate(proteinValue, carbsValue, fatValue)
            if (atwater != null && caloriesValue != null && caloriesValue > 0 &&
                abs(atwater - caloriesValue) > caloriesValue * 0.25
            ) {
                Spacer(Modifier.height(spacing.md))
                TrainingSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    padding = PaddingValues(14.dp),
                ) {
                    Text(
                        text = "Those macros work out to about ${formatKcal(atwater)}, " +
                            "which is some way from the ${formatKcal(caloriesValue)} " +
                            "you entered. Labels do differ, so this may be perfectly " +
                            "right — it is worth a second look for a stray decimal point.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            Spacer(Modifier.height(spacing.xxl))
            GymButton(
                text = if (editing) "Save changes" else "Create food",
                enabled = canSave,
                onClick = {
                    val food = Food(
                        id = stored?.id ?: 0L,
                        name = name.trim(),
                        malayName = malayName.trim(),
                        brand = brand.trim(),
                        aliases = stored?.aliases ?: emptyList(),
                        sourceType = FoodSourceType.CUSTOM,
                        sourceName = "",
                        isCustom = true,
                        favourite = stored?.favourite ?: false,
                        basis = basis,
                        basisQuantity = if (basis == NutritionBasis.PER_SERVING) 1.0 else 100.0,
                        basisUnit = when (basis) {
                            NutritionBasis.PER_100G -> PortionUnit.GRAM.name
                            NutritionBasis.PER_100ML -> PortionUnit.MILLILITRE.name
                            NutritionBasis.PER_SERVING -> (portion ?: PortionUnit.SERVING).name
                        },
                        servingLabel = if (basis == NutritionBasis.PER_SERVING || portionSize != null) {
                            portion?.label.orEmpty()
                        } else "",
                        servingSize = portionSize.takeUnless { basis == NutritionBasis.PER_SERVING },
                        caloriesKcal = caloriesValue ?: 0.0,
                        proteinG = proteinValue,
                        carbsG = carbsValue,
                        fatG = fatValue,
                        fibreG = fibreValue,
                    )
                    if (editing) {
                        viewModel.updateCustomFood(food) { onDone() }
                    } else {
                        viewModel.createCustomFood(food) { onDone() }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .entrance(4),
            )
        }
    }
}

@Composable
private fun BasisPill(label: String, selected: Boolean, onClick: () -> Unit) {
    GymPill(label = label, selected = selected, onClick = onClick)
}

@Composable
private fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    required: Boolean = false,
) {
    GymTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = if (required) "$placeholder — required" else placeholder,
        keyboardType = KeyboardType.Decimal,
    )
}

/** Accepts a comma as the decimal mark; blank means *not given*, not zero. */
private fun String.parseNumber(): Double? {
    val cleaned = trim().replace(',', '.')
    if (cleaned.isEmpty()) return null
    return cleaned.toDoubleOrNull()
}

private fun numberField(value: Double): String = trimTypedNumber(value)

private fun numberFieldOrBlank(value: Double?): String =
    if (value == null) "" else trimTypedNumber(value)
