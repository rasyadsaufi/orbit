package com.squid.orbit.feature.gym.ui.exercises

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.Equipment
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.MuscleGroup
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.domain.exerciseKey
import com.squid.orbit.feature.gym.domain.ExerciseProgress
import com.squid.orbit.feature.gym.domain.exerciseProgress
import com.squid.orbit.feature.gym.domain.formatDistance
import com.squid.orbit.feature.gym.domain.formatSetDuration
import com.squid.orbit.feature.gym.domain.describe
import com.squid.orbit.feature.gym.domain.formatWeight
import com.squid.orbit.feature.gym.domain.isExerciseNameTaken
import com.squid.orbit.feature.gym.domain.label
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymConfirmSheet
import com.squid.orbit.feature.gym.ui.components.GymPill
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymSheetHandle
import com.squid.orbit.feature.gym.ui.components.GymStat
import com.squid.orbit.feature.gym.ui.components.GymTextField
import com.squid.orbit.feature.gym.ui.components.countLabel

/**
 * One form for adding a movement and for editing one — the same create/edit
 * decision the program editor and the Money transaction editor make.
 *
 * When the exercise already has history, the form also shows what has been logged
 * under it and a way through to its progress chart, because "what do I usually do
 * for this" is the question you actually have when you open it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExerciseEditorScreen(
    viewModel: GymViewModel,
    exerciseId: Long?,
    onDone: () -> Unit,
    onOpenProgress: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val isEditing = exerciseId != null
    val stored = state.exerciseOf(exerciseId)

    var name by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(MuscleGroup.OTHER) }
    var equipment by remember { mutableStateOf(Equipment.OTHER) }
    var tracking by remember { mutableStateOf(TrackingType.WEIGHT_REPS) }
    var prefilled by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf(false) }
    var pendingDiscard by remember { mutableStateOf(false) }

    LaunchedEffect(stored?.id, state.ready) {
        if (prefilled) return@LaunchedEffect
        if (isEditing) {
            val record = stored ?: return@LaunchedEffect
            name = record.name
            notes = record.notes
            group = record.muscleGroup
            equipment = record.equipment
            tracking = record.trackingType
            prefilled = true
        } else if (state.ready) {
            prefilled = true
        }
    }

    val dirty = if (isEditing) {
        stored != null && (
            name != stored.name ||
                notes != stored.notes ||
                group != stored.muscleGroup ||
                equipment != stored.equipment ||
                tracking != stored.trackingType
            )
    } else {
        name.isNotBlank() || notes.isNotBlank()
    }
    val duplicate = isExerciseNameTaken(state.exercises, name, ignoreId = stored?.id)
    val canSave = name.isNotBlank()

    BackHandler(enabled = dirty) { pendingDiscard = true }

    if (isEditing && state.ready && stored == null) {
        MissingExerciseNotice(onBack = onDone)
        return
    }

    val key = exerciseKey(stored?.id, stored?.name.orEmpty())
    val progress = remember(state.sessions, key) {
        if (stored == null) null else exerciseProgress(state.sessions, key, stored.name)
    }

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
                OrbitTopBar(
                    onBack = { if (dirty) pendingDiscard = true else onDone() },
                    title = if (isEditing) "Exercise" else "New exercise",
                )
            }
            if (isEditing) {
                RoundIcon(
                    icon = Icons.Rounded.DeleteOutline,
                    description = "Delete exercise",
                    tint = colors.expense,
                    onClick = { pendingDelete = true },
                )
            }
        }

        Spacer(Modifier.height(spacing.xl))
        GymScreenTitle(
            text = name.ifBlank { "Untitled exercise" },
            supporting = "${group.label()} · ${equipment.label()}",
            modifier = Modifier.entrance(0),
        )

        Spacer(Modifier.height(spacing.xl))
        GymTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = "Exercise name",
            modifier = Modifier.entrance(1),
        )
        if (duplicate) {
            Spacer(Modifier.height(spacing.xs))
            Text(
                text = "Another exercise already has this name. That is allowed — they " +
                    "will just be tracked separately.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }

        Spacer(Modifier.height(spacing.xl))
        GymSectionLabel(text = "Muscle group", modifier = Modifier.entrance(2))
        Spacer(Modifier.height(spacing.sm))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .entrance(2),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MuscleGroup.entries.forEach { entry ->
                GymPill(
                    label = entry.label(),
                    selected = group == entry,
                    onClick = { group = entry },
                )
            }
        }

        Spacer(Modifier.height(spacing.xl))
        GymSectionLabel(text = "Equipment", modifier = Modifier.entrance(3))
        Spacer(Modifier.height(spacing.sm))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .entrance(3),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Equipment.entries.forEach { entry ->
                GymPill(
                    label = entry.label(),
                    selected = equipment == entry,
                    onClick = { equipment = entry },
                )
            }
        }

        /*
         * What the movement is measured in. This is the field that decides which
         * boxes the workout screen shows for it, so it sits with the other
         * defining properties rather than being buried under Notes.
         */
        Spacer(Modifier.height(spacing.xl))
        GymSectionLabel(text = "Tracked as", modifier = Modifier.entrance(4))
        Spacer(Modifier.height(spacing.sm))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .entrance(4),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TrackingType.entries.forEach { entry ->
                GymPill(
                    label = entry.label(),
                    selected = tracking == entry,
                    onClick = { tracking = entry },
                )
            }
        }
        Spacer(Modifier.height(spacing.xs))
        Text(
            text = tracking.describe(),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
        )
        if (isEditing && stored != null && tracking != stored.trackingType) {
            Spacer(Modifier.height(spacing.xs))
            Text(
                text = "Workouts you have already logged keep the measurements they " +
                    "were recorded with. Only new sets use this.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }

        Spacer(Modifier.height(spacing.xl))
        GymTextField(
            value = notes,
            onValueChange = { notes = it },
            placeholder = "Notes — cues, machine settings (optional)",
            singleLine = false,
            minHeight = 84,
            modifier = Modifier.entrance(4),
        )

        if (progress != null && progress.hasData) {
            Spacer(Modifier.height(spacing.xxl))
            GymSectionLabel(text = "Your history", modifier = Modifier.entrance(5))
            Spacer(Modifier.height(spacing.md))
            TrainingSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .entrance(5),
                onClick = { onOpenProgress(progress.key) },
                accent = colors.gym,
                padding = PaddingValues(18.dp),
            ) {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.xxl)) {
                        GymStat(
                            label = "Sessions",
                            value = progress.points.size.toString(),
                        )
                        /*
                         * The headline is whatever this movement's record
                         * actually is: the heaviest bar, the longest hold, the
                         * biggest set. "Heaviest: 0 kg" under Plank was the same
                         * category error as the rep count on its set rows.
                         */
                        val best = progressHeadline(progress, state.settings.unit)
                        if (best != null) {
                            GymStat(
                                label = best.first,
                                value = best.second,
                                tint = colors.gym,
                            )
                        }
                    }
                    Spacer(Modifier.height(spacing.md))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Insights,
                            contentDescription = null,
                            tint = colors.gym,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "See progress over time",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.gym,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(spacing.xxl))
        GymButton(
            text = if (isEditing) "Save changes" else "Add exercise",
            onClick = {
                val edited = Exercise(
                    id = stored?.id ?: 0L,
                    name = name.trim(),
                    muscleGroup = group,
                    equipment = equipment,
                    trackingType = tracking,
                    notes = notes.trim(),
                    isCustom = stored?.isCustom ?: true,
                    createdAt = stored?.createdAt ?: System.currentTimeMillis(),
                )
                if (isEditing) viewModel.updateExercise(edited) else viewModel.addExercise(edited)
                onDone()
            },
            enabled = canSave,
            modifier = Modifier
                .fillMaxWidth()
                .entrance(6),
        )
    }

    if (pendingDelete && stored != null) {
        val loggedSets = remember(state.sessions, stored.id) {
            state.sessions.sumOf { detail ->
                detail.exercises
                    .filter { it.entry.exerciseId == stored.id }
                    .sumOf { it.sets.size }
            }
        }
        ModalBottomSheet(
            onDismissRequest = { pendingDelete = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { GymSheetHandle() },
        ) {
            GymConfirmSheet(
                title = "Remove from the library?",
                message = if (loggedSets > 0) {
                    "Programs keep a copy of this exercise. The " +
                        "${countLabel(loggedSets, "set", "sets")} already logged " +
                        "stay in your workout records, still named “${stored.name}”."
                } else {
                    "Programs that use this exercise keep a copy with its tracking type."
                },
                confirmText = "Remove",
                onConfirm = {
                    pendingDelete = false
                    viewModel.deleteExercise(stored, onDeleted = onDone)
                },
                onCancel = { pendingDelete = false },
                cancelText = "Keep it",
            )
        }
    }

    if (pendingDiscard) {
        ModalBottomSheet(
            onDismissRequest = { pendingDiscard = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { GymSheetHandle() },
        ) {
            GymConfirmSheet(
                title = "Discard changes?",
                message = "What you have typed here has not been saved.",
                confirmText = "Discard",
                onConfirm = {
                    pendingDiscard = false
                    onDone()
                },
                onCancel = { pendingDiscard = false },
                cancelText = "Keep editing",
            )
        }
    }
}

/**
 * The one figure worth putting on an exercise's history card, and its label.
 *
 * Null when the movement has no record to state — which is not "zero", and is
 * why the caller gets nothing to draw rather than a zero to draw.
 */
private fun progressHeadline(
    progress: ExerciseProgress,
    unit: WeightUnit,
): Pair<String, String>? = when (progress.trackingType) {
    TrackingType.WEIGHT_REPS ->
        progress.peakHeaviestGrams.takeIf { it > 0L }
            ?.let { "Heaviest" to formatWeight(it, unit) }

    TrackingType.BODYWEIGHT_REPS -> when {
        progress.peakHeaviestGrams > 0L ->
            "Heaviest added" to "+${formatWeight(progress.peakHeaviestGrams, unit)}"

        progress.peakSetReps > 0 -> "Best set" to "${progress.peakSetReps} reps"
        else -> null
    }

    TrackingType.REPS_ONLY ->
        progress.peakSetReps.takeIf { it > 0 }?.let { "Best set" to "$it reps" }

    TrackingType.DURATION ->
        progress.peakDurationSeconds.takeIf { it > 0 }
            ?.let { "Longest hold" to formatSetDuration(it) }

    TrackingType.DISTANCE_DURATION ->
        progress.peakDistanceMetres.takeIf { it > 0 }
            ?.let { "Furthest" to formatDistance(it) }
}

@Composable
private fun RoundIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    tint: Color = OrbitTheme.colors.textSecondary,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(40.dp)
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
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun MissingExerciseNotice(onBack: () -> Unit) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = spacing.gutter),
    ) {
        Spacer(Modifier.height(spacing.sm))
        OrbitTopBar(onBack = onBack, title = "Exercise")
        Spacer(Modifier.height(spacing.xxl))
        Text(
            text = "This exercise no longer exists",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.sm))
        Text(
            text = "It was removed from the library while this screen was open. Any sets " +
                "logged under it are still in your history.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
    }
}
