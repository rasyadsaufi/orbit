package com.squid.orbit.feature.gym.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitIconTile
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.domain.MaxRestSeconds
import com.squid.orbit.feature.gym.domain.RestStepSeconds
import com.squid.orbit.feature.gym.domain.bodyMetricsOf
import com.squid.orbit.feature.gym.domain.formatRest
import com.squid.orbit.feature.gym.domain.heightFieldText
import com.squid.orbit.feature.gym.domain.parseHeightInput
import com.squid.orbit.feature.gym.domain.parseBodyweightInput
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymGhostButton
import androidx.compose.runtime.saveable.rememberSaveable
import com.squid.orbit.feature.gym.domain.suffix
import com.squid.orbit.feature.gym.domain.weightFieldText
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymStepper
import com.squid.orbit.feature.gym.ui.components.GymTextField
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/**
 * The module's preferences, as three cards rather than a form.
 *
 * ## Why it was rebuilt
 *
 * The previous version was a correct settings screen and a poor one: every
 * control at the same level, separated by the same large gap, each with a
 * paragraph of explanation underneath. It read as a configuration file with
 * widgets. Grouping the controls into **Training**, **Body profile** and
 * **Library** gives the eye somewhere to land, and the explanations shrink to one
 * line per card rather than one per field — the same information, a quarter of
 * the reading.
 *
 * ## Everything here is a display or default setting
 *
 * Changing the unit re-renders every weight; it never rewrites one, because
 * weights are stored in grams (see `GymEntities.kt`). Changing the first day of
 * the week re-bins the volume charts; it never moves a session. Changing the
 * default rest affects the next timer, not the exercises that already carry a
 * rest of their own. Nothing on this screen can damage a logged workout.
 *
 * ## Saving
 *
 * Display settings apply immediately. Body measurements are committed explicitly
 * so replacing a value never persists the intermediate text.
 */
@Composable
fun GymSettingsScreen(
    viewModel: GymViewModel,
    onOpenExercises: () -> Unit,
    modifier: Modifier = Modifier,
    tools: @Composable (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val settings = state.settings

    var displayName by remember { mutableStateOf(settings.displayName) }
    var weightDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var heightDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var primed by remember { mutableStateOf(false) }

    LaunchedEffect(state.ready) {
        if (state.ready && !primed) {
            displayName = settings.displayName
            primed = true
        }
    }

    val weight = weightDraft?.let { parseBodyweightInput(it, settings.unit) }
    val height = heightDraft?.let(::parseHeightInput)
    val weightInvalid = weightDraft != null && weight == null
    val heightInvalid = heightDraft != null && height == null
    val metrics = bodyMetricsOf(settings)

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = spacing.gutter)
            .padding(top = spacing.xxl, bottom = 24.dp),
    ) {
        GymScreenTitle(
            text = "Gym settings",
            trailing = tools,
            supporting = "Training defaults and body profile",
            modifier = Modifier.entrance(0),
        )

        // ---------------------------------------------------------- training

        Spacer(Modifier.height(spacing.xxl))
        SettingsCard(title = "Training", modifier = Modifier.entrance(1)) {
            SettingRow(
                label = "Weight unit",
                caption = "Display only — stored weights never change.",
            ) {
                SegmentedUnit(
                    selected = settings.unit,
                    onSelect = { entry ->
                        if (settings.unit != entry) {
                            viewModel.updateSettings(settings.copy(unit = entry))
                            // The stored grams do not move, so the field is
                            // simply re-rendered in the new unit.
                            weightDraft = null
                        }
                    },
                )
            }

            CardDivider()

            SettingRow(
                label = "Default rest",
                caption = if (settings.defaultRestSeconds <= 0) {
                    "No timer unless you start one."
                } else {
                    "Used when an exercise sets no rest of its own."
                },
            ) {
                GymStepper(
                    value = settings.defaultRestSeconds,
                    onChange = {
                        viewModel.updateSettings(settings.copy(defaultRestSeconds = it))
                    },
                    // Bounded by the module's ceiling, so this stepper cannot
                    // configure a rest the timer would refuse to start.
                    range = 0..MaxRestSeconds,
                    step = RestStepSeconds,
                    format = { if (it <= 0) "Off" else formatRest(it) },
                )
            }

            CardDivider()

            SettingRow(
                label = "Automatic rest",
                caption = "Starts the timer when you tick a working set.",
            ) {
                OrbitToggle(
                    checked = settings.autoRestEnabled,
                    onCheckedChange = {
                        viewModel.updateSettings(settings.copy(autoRestEnabled = it))
                    },
                )
            }

            CardDivider()

            Column {
                Text(
                    text = "Week starts on",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(spacing.sm))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DayOfWeek.entries.forEach { day ->
                        DayChip(
                            label = day.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                            selected = settings.firstDayOfWeek == day.value,
                            onClick = {
                                viewModel.updateSettings(
                                    settings.copy(firstDayOfWeek = day.value),
                                )
                                viewModel.resetWeek()
                            },
                        )
                    }
                }
                Spacer(Modifier.height(spacing.xs))
                Text(
                    text = "Counted in your own time zone, not UTC.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }
        }

        // ------------------------------------------------------ body profile

        Spacer(Modifier.height(spacing.lg))
        SettingsCard(title = "Body profile", modifier = Modifier.entrance(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                Column(modifier = Modifier.weight(1f)) {
                    FieldLabel("Weight")
                    Spacer(Modifier.height(spacing.xs))
                    GymTextField(
                        value = weightDraft ?: weightFieldText(settings.bodyweightGrams, settings.unit),
                        onValueChange = { weightDraft = it },
                        placeholder = settings.unit.suffix(),
                        keyboardType = KeyboardType.Decimal,
                    )
                    if (settings.bodyweightGrams > 0) {
                        GymGhostButton(text = "Clear weight", onClick = {
                            weightDraft = null
                            viewModel.clearBodyMeasurement(weight = true)
                        })
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    FieldLabel("Height")
                    Spacer(Modifier.height(spacing.xs))
                    GymTextField(
                        value = heightDraft ?: heightFieldText(settings.heightCm),
                        onValueChange = { heightDraft = it },
                        // Always centimetres, whatever the bar is measured in.
                        placeholder = "cm",
                        keyboardType = KeyboardType.Number,
                    )
                    if (settings.heightCm > 0) {
                        GymGhostButton(text = "Clear height", onClick = {
                            heightDraft = null
                            viewModel.clearBodyMeasurement(weight = false)
                        })
                    }
                }
            }

            if (weightInvalid || heightInvalid) {
                val feedback = when {
                    weightInvalid && heightInvalid -> "Enter a positive weight and a height from 1 to 300 cm."
                    weightInvalid -> "Enter a positive weight. Use Clear weight to remove it."
                    else -> "Enter a height from 1 to 300 cm. Use Clear height to remove it."
                }
                Text(feedback, style = MaterialTheme.typography.bodySmall, color = colors.expense)
            }
            GymButton(
                text = "Save measurements",
                enabled = state.ready && (weightDraft != null || heightDraft != null) && !weightInvalid && !heightInvalid,
                onClick = {
                    val savedWeightDraft = weightDraft
                    val savedHeightDraft = heightDraft
                    viewModel.saveBodyProfile(weight, height) {
                        if (weightDraft == savedWeightDraft) weightDraft = null
                        if (heightDraft == savedHeightDraft) heightDraft = null
                    }
                },
            )
            Spacer(Modifier.height(spacing.lg))
            BmiGauge(metrics = metrics)

            val missing = metrics.missingLabel
            if (missing != null) {
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = missing,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }

            Spacer(Modifier.height(spacing.sm))
            Text(
                text = "BMI is a general screening indicator, not a diagnosis. Both " +
                    "figures are optional, stay on this device, and are never uploaded.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }

        // ----------------------------------------------------------- you

        Spacer(Modifier.height(spacing.lg))
        SettingsCard(title = "Profile", modifier = Modifier.entrance(3)) {
            FieldLabel("Display name")
            Spacer(Modifier.height(spacing.xs))
            GymTextField(
                value = displayName,
                onValueChange = { text ->
                    displayName = text
                    viewModel.updateSettings(settings.copy(displayName = text.trim()))
                },
                placeholder = "Shown on Gym home (optional)",
            )
        }

        // --------------------------------------------------------- library

        Spacer(Modifier.height(spacing.lg))
        TrainingSurface(
            modifier = Modifier
                .fillMaxWidth()
                .entrance(4),
            onClick = onOpenExercises,
            accent = colors.gym,
            shape = MaterialTheme.shapes.large,
            padding = PaddingValues(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OrbitIconTile(
                    icon = Icons.Rounded.LibraryBooks,
                    accent = colors.gym,
                    size = 42.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Exercise library",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${state.exercises.size} movements",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = colors.textTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** A titled card. The heading sits above the surface so the card stays quiet. */
@Composable
private fun SettingsCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
            modifier = Modifier.padding(start = 4.dp, bottom = spacing.sm),
        )
        TrainingSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            padding = PaddingValues(18.dp),
        ) {
            Column(content = content)
        }
    }
}

/** Label and caption on the left, one control on the right. The card's unit. */
@Composable
private fun SettingRow(
    label: String,
    caption: String?,
    control: @Composable () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
            )
            if (caption != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        control()
    }
}

@Composable
private fun CardDivider() {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp)
            .height(1.dp)
            .background(colors.hairline),
    )
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = OrbitTheme.colors.textSecondary,
    )
}

/**
 * kg / lb as one segmented control rather than two loose pills.
 *
 * A pair of mutually exclusive options reads as a switch, and drawing it as a
 * switch says so before anybody taps it.
 */
@Composable
private fun SegmentedUnit(selected: WeightUnit, onSelect: (WeightUnit) -> Unit) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, shape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        WeightUnit.entries.forEach { entry ->
            val active = entry == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(11.dp))
                    .background(
                        if (active) colors.gym.copy(alpha = 0.2f) else Color.Transparent,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.RadioButton,
                        onClick = { onSelect(entry) },
                    )
                    .padding(horizontal = 16.dp, vertical = 7.dp),
            ) {
                Text(
                    text = entry.suffix(),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (active) colors.gym else colors.textTertiary,
                )
            }
        }
    }
}

/** A one-letter day chip. Seven of these fit a phone; seven `GymPill`s did not. */
@Composable
private fun DayChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(
                if (selected) colors.gym.copy(alpha = 0.2f) else colors.surfaceElevated,
            )
            .border(
                width = 1.dp,
                color = if (selected) colors.gym.copy(alpha = 0.55f) else colors.hairline,
                shape = CircleShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.gym else colors.textTertiary,
        )
    }
}

/** A switch in Orbit's own shape — Material's carries colour roles Orbit does not use. */
@Composable
private fun OrbitToggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val colors = OrbitTheme.colors
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(200, easing = OrbitMotion.Standard),
        label = "gymToggle",
    )
    Box(
        modifier = Modifier
            .width(48.dp)
            .height(28.dp)
            .clip(CircleShape)
            .background(
                if (checked) colors.gym.copy(alpha = 0.28f) else colors.surfaceElevated,
            )
            .border(
                width = 1.dp,
                color = if (checked) colors.gym.copy(alpha = 0.5f) else colors.hairline,
                shape = CircleShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 3.dp)
                .offset(x = (20 * progress).dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(if (checked) colors.gym else colors.textTertiary),
        )
    }
}
