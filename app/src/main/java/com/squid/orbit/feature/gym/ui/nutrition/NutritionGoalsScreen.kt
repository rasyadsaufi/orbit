package com.squid.orbit.feature.gym.ui.nutrition

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import com.squid.orbit.feature.gym.data.NutritionGoal
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymGhostButton
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymTextField

/**
 * Daily targets — all five optional, none of them prescribed.
 *
 * ## Why nothing is calculated for you
 *
 * Orbit has no idea what anyone should eat, and the moment an app fills these
 * fields from a height, a weight and an activity dropdown it has quietly become a
 * dietary prescription. So the fields start empty and stay empty until they are
 * typed into. What a sensible figure is for a person is a question for that
 * person and, where it matters, a dietitian or a doctor.
 *
 * ## A blank target is not a zero target
 *
 * Leaving a field blank stores `null`, and the diary then simply shows the total
 * with no progress bar beside it. Setting protein alone and leaving the rest blank
 * is a perfectly ordinary way to use this, so it is the shape the storage takes:
 * every column on [NutritionGoal] is nullable, and clearing a field clears the
 * target rather than setting it to nothing-allowed.
 */
@Composable
fun NutritionGoalsScreen(
    viewModel: NutritionViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val goal = state.goal

    var calories by remember { mutableStateOf("") }
    var protein by remember { mutableStateOf("") }
    var carbs by remember { mutableStateOf("") }
    var fat by remember { mutableStateOf("") }
    var fibre by remember { mutableStateOf("") }
    var prefilled by remember { mutableStateOf(false) }

    // Filled once, from whatever is stored. After that the fields are the user's;
    // a later flow emission must not overwrite something half-typed.
    LaunchedEffect(state.ready, goal.updatedAt) {
        if (prefilled || !state.ready) return@LaunchedEffect
        calories = goalField(goal.caloriesKcal)
        protein = goalField(goal.proteinG)
        carbs = goalField(goal.carbsG)
        fat = goalField(goal.fatG)
        fibre = goalField(goal.fibreG)
        prefilled = true
    }

    val caloriesValue = calories.parseGoal()
    val proteinValue = protein.parseGoal()
    val carbsValue = carbs.parseGoal()
    val fatValue = fat.parseGoal()
    val fibreValue = fibre.parseGoal()

    val anyNegative = listOf(caloriesValue, proteinValue, carbsValue, fatValue, fibreValue)
        .any { it != null && it < 0.0 }
    val anyUnparseable = listOf(
        calories to caloriesValue,
        protein to proteinValue,
        carbs to carbsValue,
        fat to fatValue,
        fibre to fibreValue,
    ).any { (text, value) -> text.isNotBlank() && value == null }

    val canSave = !anyNegative && !anyUnparseable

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
            OrbitTopBar(onBack = onBack, title = "Daily targets")

            Spacer(Modifier.height(spacing.xl))
            GymScreenTitle(
                text = "Targets",
                supporting = if (goal.hasAnyTarget) {
                    "Shown beside each day's total."
                } else {
                    "None set — totals still work without them."
                },
                modifier = Modifier.entrance(0),
            )

            Spacer(Modifier.height(spacing.xl))
            TrainingSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .entrance(1),
                shape = MaterialTheme.shapes.large,
                padding = PaddingValues(16.dp),
            ) {
                Text(
                    text = "These are yours to choose. Orbit does not work out what you " +
                        "should be eating and does not offer an opinion on the numbers " +
                        "you put here — it only counts against them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            Spacer(Modifier.height(spacing.xl))
            GymSectionLabel(text = "Per day", modifier = Modifier.entrance(2))
            Spacer(Modifier.height(spacing.sm))
            GoalField(calories, { calories = it }, "Calories (kcal)")
            Spacer(Modifier.height(spacing.sm))
            GoalField(protein, { protein = it }, "Protein (g)")
            Spacer(Modifier.height(spacing.sm))
            GoalField(carbs, { carbs = it }, "Carbohydrates (g)")
            Spacer(Modifier.height(spacing.sm))
            GoalField(fat, { fat = it }, "Fat (g)")
            Spacer(Modifier.height(spacing.sm))
            GoalField(fibre, { fibre = it }, "Fibre (g)")

            Spacer(Modifier.height(spacing.sm))
            Text(
                text = "Leave any of them blank. A blank target is simply not shown; " +
                    "it is not treated as a target of zero.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )

            if (anyNegative) {
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = "A target cannot be negative.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.expense,
                )
            } else if (anyUnparseable) {
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = "One of those is not a number.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.expense,
                )
            }

            Spacer(Modifier.height(spacing.xxl))
            GymButton(
                text = "Save targets",
                enabled = canSave,
                onClick = {
                    viewModel.updateGoal(
                        goal.copy(
                            caloriesKcal = caloriesValue,
                            proteinG = proteinValue,
                            carbsG = carbsValue,
                            fatG = fatValue,
                            fibreG = fibreValue,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                    onBack()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .entrance(3),
            )

            if (goal.hasAnyTarget) {
                Spacer(Modifier.height(spacing.md))
                GymGhostButton(
                    text = "Clear all targets",
                    onClick = {
                        calories = ""
                        protein = ""
                        carbs = ""
                        fat = ""
                        fibre = ""
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .entrance(3),
                )
                Spacer(Modifier.height(spacing.xs))
                Text(
                    text = "Clearing empties the fields. Nothing is stored until you save.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }

            Spacer(Modifier.height(spacing.xl))
            Text(
                text = "Nothing logged is changed by any of this. Targets are a line to " +
                    "measure against, not a rule applied to the past.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
        }
    }
}

@Composable
private fun GoalField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    GymTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        keyboardType = KeyboardType.Decimal,
    )
}

/** Blank means *no target*, which is a different thing from a target of zero. */
private fun String.parseGoal(): Double? {
    val cleaned = trim().replace(',', '.')
    if (cleaned.isEmpty()) return null
    return cleaned.toDoubleOrNull()
}

private fun goalField(value: Double?): String =
    if (value == null) "" else trimTypedNumber(value)
