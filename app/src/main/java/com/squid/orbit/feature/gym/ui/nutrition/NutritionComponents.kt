package com.squid.orbit.feature.gym.ui.nutrition

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.squid.orbit.feature.gym.ui.home.FuelRing
import com.squid.orbit.feature.gym.ui.home.gymTodayColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.FoodLog
import com.squid.orbit.feature.gym.data.NutritionGoal
import com.squid.orbit.feature.gym.domain.GymHues
import com.squid.orbit.feature.gym.domain.NutritionTotals
import com.squid.orbit.feature.gym.domain.formatGrams
import com.squid.orbit.feature.gym.domain.formatKcal
import com.squid.orbit.feature.gym.domain.formatQuantity
import com.squid.orbit.feature.gym.domain.foodSummaryLine
import com.squid.orbit.feature.gym.domain.nutrients
import com.squid.orbit.feature.gym.domain.targetProgress

/**
 * The repeated pieces of the nutrition screens.
 *
 * Three restrained accents for the three macros, and the module's own terracotta
 * for energy. Deliberately not the four-colour ring of a commercial tracker:
 * these sit on the same graphite surfaces as the rest of Orbit, and the colour is
 * there to tell three bars apart, not to decorate.
 */
internal object MacroHue {
    val Protein = Color(GymHues.Teal)
    val Carbs = Color(GymHues.Amber)
    val Fat = Color(GymHues.Periwinkle)
}

/** `‹  Today  ›` with the full date underneath, so "Today" still says which day. */
@Composable
fun DateStepper(
    title: String,
    subtitle: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPickDate: () -> Unit,
    modifier: Modifier = Modifier,
    nextEnabled: Boolean = true,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepArrow(Icons.Rounded.ChevronLeft, "Previous day", true, onPrevious)
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onPickDate,
                )
                .padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
        StepArrow(Icons.Rounded.ChevronRight, "Next day", nextEnabled, onNext)
    }
}

@Composable
private fun StepArrow(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated.copy(alpha = if (enabled) 1f else 0.4f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) colors.textSecondary else colors.textTertiary.copy(alpha = 0.4f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * The day's figures.
 *
 * Targets are optional throughout: with none set this is four plain numbers, and
 * the bars simply do not appear. Nothing here suggests what a target should be.
 *
 * When any entry came from a source that did not give a full macro breakdown, the
 * card says so. A tracker that adds zero for an unknown fat value is telling you
 * that you ate no fat, which is worse than admitting it does not know.
 */
@Composable
fun DailySummaryCard(
    totals: NutritionTotals,
    goal: NutritionGoal,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    val palette = gymTodayColors(colors.isDark)
    TrainingSurface(
        modifier = modifier.fillMaxWidth(),
        fill = palette.fuel,
        padding = PaddingValues(16.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Calories", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
                    Text(formatKcal(totals.caloriesKcal), style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary)
                    val target = goal.caloriesKcal?.takeIf { it.isFinite() && it > 0 }
                    Text(
                        if (target != null) "Target " + formatKcal(target)
                        else if (totals.isEmpty) "No food logged" else "Logged intake",
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    )
                }
                val progress = targetProgress(totals.caloriesKcal, goal.caloriesKcal?.takeIf { it.isFinite() })
                if (progress != null) {
                    Spacer(Modifier.width(8.dp))
                    FuelRing(progress.coerceIn(0f, 1f), palette, Modifier.size(64.dp))
                }
            }

            Spacer(Modifier.height(14.dp))
            val metrics = listOf(
                Triple("Protein", totals.proteinG, goal.proteinG),
                Triple("Carbs", totals.carbsG, goal.carbsG),
                Triple("Fat", totals.fatG, goal.fatG),
                Triple("Fibre", totals.fibreG, goal.fibreG),
            )
            metrics.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEach { (label, value, target) ->
                        MacroRow(label, value, target, colors.gym, Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(9.dp))
            }

            if (!totals.macrosComplete) {
                Spacer(Modifier.height(spacing.md))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${totals.entriesMissingMacros} of ${totals.entryCount} " +
                            "entries have no full macro breakdown, so these are a floor.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun MacroRow(label: String, value: Double, target: Double?, tint: Color, modifier: Modifier) {
    val colors = OrbitTheme.colors
    val savedTarget = target?.takeIf { it.isFinite() && it > 0 }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        Text(
            if (savedTarget == null) formatGrams(value)
            else formatGrams(value, withUnit = false) + " / " + formatGrams(savedTarget),
            style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary,
        )
        targetProgress(value, savedTarget)?.let { MacroBar(progress = it, tint = tint) }
    }
}

@Composable
private fun MacroBar(progress: Float, tint: Color) {
    val colors = OrbitTheme.colors
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(520, easing = OrbitMotion.Emphasized),
        label = "macroBar",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated.copy(alpha = 0.7f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animated)
                .height(6.dp)
                .clip(CircleShape)
                // Over the target keeps the bar full and recolours it, rather
                // than letting it run past the end of its own track.
                .background(if (progress > 1f) colors.gym else tint),
        )
    }
}

/** One logged food inside a meal section. */
@Composable
fun FoodLogRow(
    log: FoodLog,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val nutrients = log.nutrients()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = log.foodName,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    append(formatQuantity(log))
                    if (log.brandName.isNotBlank()) append(" · ${log.brandName}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = formatKcal(nutrients.caloriesKcal),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
    }
}

/** One food in the catalogue, in a picker list. */
@Composable
fun FoodRow(
    food: Food,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = food.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (food.isEstimate) {
                    Spacer(Modifier.width(8.dp))
                    EstimateBadge()
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    if (food.subtitle.isNotBlank()) append("${food.subtitle} · ")
                    append(foodSummaryLine(food))
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

/**
 * The marker on a prepared dish whose figures genuinely vary.
 *
 * Not decoration: a generic value for a cooked dish is an average of recipes that
 * differ by hundreds of calories, and saying so is the difference between a
 * useful number and a false one.
 */
@Composable
fun EstimateBadge(modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = "estimate",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
    }
}

/** The three macros of one portion, on one line. */
@Composable
fun MacroTriple(
    proteinG: Double?,
    carbsG: Double?,
    fatG: Double?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        MacroChip("P", proteinG, MacroHue.Protein)
        MacroChip("C", carbsG, MacroHue.Carbs)
        MacroChip("F", fatG, MacroHue.Fat)
    }
}

@Composable
private fun MacroChip(letter: String, value: Double?, tint: Color) {
    val colors = OrbitTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = letter, style = MaterialTheme.typography.labelSmall, color = tint)
        Spacer(Modifier.width(4.dp))
        Text(
            text = formatGrams(value),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
    }
}
