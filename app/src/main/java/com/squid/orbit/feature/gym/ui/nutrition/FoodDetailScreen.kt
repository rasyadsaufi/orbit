package com.squid.orbit.feature.gym.ui.nutrition

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.label
import com.squid.orbit.feature.gym.domain.foodUnits
import com.squid.orbit.feature.gym.domain.basisLabel
import com.squid.orbit.feature.gym.domain.defaultQuantityFor
import com.squid.orbit.feature.gym.domain.defaultUnitFor
import com.squid.orbit.feature.gym.domain.nutrientsFor
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymConfirmSheet
import com.squid.orbit.feature.gym.ui.components.GymGhostButton
import com.squid.orbit.feature.gym.ui.components.GymSheetFrame
import com.squid.orbit.feature.gym.ui.components.GymSheetHandle
import com.squid.orbit.feature.gym.ui.components.countLabel

/**
 * One food: how much of it, what that comes to, and into which meal.
 *
 * ## Built-in foods are read-only here, on purpose
 *
 * Reference data that anyone can overwrite in place stops being reference data.
 * Wanting a different version is normal — the nasi lemak at your mamak is not the
 * nasi lemak in a composition table — so the offer is **Duplicate as custom**,
 * which hands back an ordinary editable food of your own.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoodDetailScreen(
    viewModel: NutritionViewModel,
    foodId: Long,
    meal: MealType,
    onBack: () -> Unit,
    onEditFood: (Long) -> Unit,
    onLogged: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val food = state.foodOf(foodId)

    var showSource by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf(false) }
    var logCount by remember(foodId) { mutableIntStateOf(0) }

    if (state.ready && food == null) {
        MissingFoodNotice(onBack = onBack)
        return
    }
    if (food == null) return

    var quantityText by remember(food.id) {
        mutableStateOf(trimTypedNumber(defaultQuantityFor(food)))
    }
    var unit by remember(food.id) { mutableStateOf(defaultUnitFor(food)) }

    val definition = food.foodUnits()
    val quantity = parseFoodQuantity(quantityText)
    val preview = quantity?.let { food.nutrientsFor(it, unit) }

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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f)) {
                    OrbitTopBar(onBack = onBack, title = "Food")
                }
                RoundAction(
                    icon = if (food.favourite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    description = if (food.favourite) "Remove from favourites" else "Favourite",
                    tint = if (food.favourite) colors.gym else colors.textSecondary,
                    onClick = { viewModel.toggleFavourite(food) },
                )
                if (food.isCustom) {
                    Spacer(Modifier.width(6.dp))
                    RoundAction(
                        icon = Icons.Rounded.Edit,
                        description = "Edit food",
                        onClick = { onEditFood(food.id) },
                    )
                }
            }

            Spacer(Modifier.height(spacing.xl))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = food.name,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                    modifier = Modifier
                        .weight(1f)
                        .entrance(0),
                )
                if (food.isEstimate) {
                    Spacer(Modifier.width(8.dp))
                    EstimateBadge()
                }
            }
            if (food.subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = food.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textTertiary,
                )
            }

            Spacer(Modifier.height(spacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = basisLabel(food),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
                Spacer(Modifier.width(8.dp))
                RoundAction(
                    icon = Icons.Rounded.Info,
                    description = "Where this data came from",
                    size = 28,
                    onClick = { showSource = true },
                )
            }

            if (food.isEstimate) {
                Spacer(Modifier.height(spacing.md))
                TrainingSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    padding = PaddingValues(14.dp),
                ) {
                    Text(
                        text = "A typical figure for this dish. Real plates vary a lot " +
                            "with recipe, oil and portion — if you eat a particular " +
                            "version often, duplicate this and put your own numbers in.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            Spacer(Modifier.height(spacing.xl))
            QuantityPicker(
                quantityText = quantityText,
                onQuantityChange = { quantityText = it },
                unit = unit,
                allowedUnits = definition.units,
                onUnitChange = { target ->
                    quantityText = convertedQuantityText(definition, quantityText, unit, target)
                    unit = target
                },
                conversion = definition.conversionLabel(),
                modifier = Modifier.entrance(1),
            )

            Spacer(Modifier.height(spacing.xl))
            if (preview != null) {
                NutrientPreview(preview, modifier = Modifier.entrance(2))
            } else {
                Text(
                    text = "Enter an amount to see what it comes to.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textTertiary,
                )
            }

            Spacer(Modifier.height(spacing.xxl))
            QuantitySaveButton("Add to " + meal.label(), definition, quantity, unit, preview != null) { amount, chosenUnit ->
                viewModel.logFood(food, amount, chosenUnit, meal) { onLogged() }
            }

            Spacer(Modifier.height(spacing.md))
            GymGhostButton(
                text = "Duplicate as my own food",
                onClick = { viewModel.duplicateAsCustom(food.id) { id -> onEditFood(id) } },
                leadingIcon = Icons.Rounded.ContentCopy,
                modifier = Modifier.fillMaxWidth(),
            )

            if (food.isCustom) {
                Spacer(Modifier.height(spacing.md))
                GymGhostButton(
                    text = "Delete this food",
                    onClick = {
                        viewModel.loadLogCount(food.id) { logCount = it }
                        pendingDelete = true
                    },
                    tint = colors.expense,
                    leadingIcon = Icons.Rounded.DeleteOutline,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (showSource) {
        ModalBottomSheet(
            onDismissRequest = { showSource = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { GymSheetHandle() },
        ) {
            GymSheetFrame(title = "Where this came from") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SourceLine("Source", food.sourceName.ifBlank { "Entered by you" })
                    if (food.sourceReference.isNotBlank()) {
                        SourceLine("Reference", food.sourceReference)
                    }
                    if (food.sourceDate.isNotBlank()) SourceLine("Date", food.sourceDate)
                    SourceLine("Basis", basisLabel(food))
                    SourceLine(
                        "Reliability",
                        when {
                            food.isCustom -> "Your own figures."
                            food.isEstimate -> "Typical estimate — varies by preparation."
                            else -> "Reference composition value."
                        },
                    )
                }
            }
        }
    }

    if (pendingDelete) {
        ModalBottomSheet(
            onDismissRequest = { pendingDelete = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { GymSheetHandle() },
        ) {
            GymConfirmSheet(
                title = "Delete ${food.name}?",
                message = if (logCount > 0) {
                    "It is removed from the catalogue. The " +
                        "${countLabel(logCount, "diary entry", "diary entries")} you " +
                        "already logged from it stay exactly as they are — each one " +
                        "keeps its own copy of the numbers."
                } else {
                    "It is removed from the catalogue. Nothing has been logged from it."
                },
                confirmText = "Delete food",
                onConfirm = {
                    pendingDelete = false
                    viewModel.deleteCustomFood(food.id) { onBack() }
                },
                onCancel = { pendingDelete = false },
                cancelText = "Keep it",
            )
        }
    }
}

@Composable
private fun SourceLine(label: String, value: String) {
    val colors = OrbitTheme.colors
    Column {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun RoundAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    size: Int = 40,
    tint: Color = OrbitTheme.colors.textSecondary,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size((size * 0.5f).dp),
        )
    }
}

@Composable
private fun MissingFoodNotice(onBack: () -> Unit) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = spacing.gutter),
    ) {
        Spacer(Modifier.height(spacing.sm))
        OrbitTopBar(onBack = onBack, title = "Food")
        Spacer(Modifier.height(spacing.xxl))
        Text(
            text = "This food no longer exists",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.sm))
        Text(
            text = "It was deleted while this screen was open. Anything you logged " +
                "from it is still in your diary.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
    }
}
