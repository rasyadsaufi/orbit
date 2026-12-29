package com.squid.orbit.feature.gym.ui.history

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import com.squid.orbit.feature.gym.data.WorkoutSet
import com.squid.orbit.feature.gym.domain.canComplete
import com.squid.orbit.feature.gym.domain.FreeWorkoutLabel
import com.squid.orbit.feature.gym.domain.GymHues
import com.squid.orbit.feature.gym.domain.formatDuration
import com.squid.orbit.feature.gym.domain.formatVolume
import com.squid.orbit.feature.gym.domain.suffix
import com.squid.orbit.feature.gym.domain.exerciseContribution
import com.squid.orbit.feature.gym.domain.formatSet
import com.squid.orbit.feature.gym.domain.formatWhen
import com.squid.orbit.feature.gym.domain.key
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymConfirmSheet
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymSheetHandle
import com.squid.orbit.feature.gym.ui.components.GymStat
import com.squid.orbit.feature.gym.ui.components.TinyBadge
import com.squid.orbit.feature.gym.ui.components.countLabel

/**
 * One finished workout, set by set.
 *
 * Read-only by design: corrections go through the logger (*Edit*), which is the
 * one screen that knows how to renumber sets and keep positions dense. A second
 * editing surface here would be a second chance to get that wrong.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkoutDetailScreen(
    viewModel: GymViewModel,
    sessionId: Long,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDeleted: () -> Unit,
    onOpenExerciseProgress: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val detail = state.sessionOf(sessionId)
    val unit = state.settings.unit
    var pendingDelete by remember { mutableStateOf(false) }

    if (state.ready && detail == null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = spacing.gutter),
        ) {
            Spacer(Modifier.height(spacing.sm))
            OrbitTopBar(onBack = onBack, title = "Workout")
            Spacer(Modifier.height(spacing.xxl))
            Text(
                text = "This workout no longer exists",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
            )
        }
        return
    }
    if (detail == null) return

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
                OrbitTopBar(onBack = onBack, title = "Workout")
            }
            RoundIcon(
                icon = Icons.Rounded.EditNote,
                description = "Edit workout",
                onClick = onEdit,
            )
            Spacer(Modifier.width(8.dp))
            RoundIcon(
                icon = Icons.Rounded.DeleteOutline,
                description = "Delete workout",
                tint = colors.expense,
                onClick = { pendingDelete = true },
            )
        }

        Spacer(Modifier.height(spacing.xl))
        GymScreenTitle(
            text = detail.session.name,
            supporting = formatWhen(detail.startedAt),
            modifier = Modifier.entrance(0),
        )

        if (detail.session.loggedManually) {
            Spacer(Modifier.height(spacing.sm))
            TinyBadge(text = "Logged after the fact", icon = Icons.Rounded.EditNote)
        }

        Spacer(Modifier.height(spacing.xl))
        TrainingSurface(
            modifier = Modifier
                .fillMaxWidth()
                .entrance(1),
            accent = colors.gym,
            padding = PaddingValues(18.dp),
        ) {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xxl)) {
                    GymStat(
                        label = "Volume",
                        value = (formatVolume(detail.volumeGramReps, unit, withUnit = false) + " " + unit.suffix() + " × reps"),
                        tint = colors.gym,
                    )
                    GymStat(label = "Sets", value = detail.completedSetCount.toString())
                    GymStat(
                        label = "Length",
                        value = detail.durationMillis
                            ?.takeIf { it > 0L }
                            ?.let { formatDuration(it) }
                            ?: "—",
                    )
                }
                Spacer(Modifier.height(spacing.md))
                Text(
                    text = "Program: " +
                        detail.session.programName.ifBlank { FreeWorkoutLabel },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }
        }

        if (detail.session.notes.isNotBlank()) {
            Spacer(Modifier.height(spacing.lg))
            Text(
                text = detail.session.notes,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        }

        Spacer(Modifier.height(spacing.xxl))
        GymSectionLabel(text = "Exercises", modifier = Modifier.entrance(2))
        Spacer(Modifier.height(spacing.md))

        Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
            detail.exercises.forEach { logged ->
                TrainingSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .entrance(2),
                    onClick = { onOpenExerciseProgress(logged.key()) },
                    shape = MaterialTheme.shapes.large,
                    padding = PaddingValues(16.dp),
                ) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(Color(GymHues.forName(logged.name))),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = logged.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            // In the movement's own terms — kilograms for a
                            // loaded lift, total time for a hold, reps otherwise.
                            val contribution = exerciseContribution(logged, unit)
                            if (contribution != null) {
                                Text(
                                    text = contribution,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textTertiary,
                                )
                            }
                        }

                        if (logged.sets.isEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "No sets recorded",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textTertiary,
                            )
                        } else {
                            Spacer(Modifier.height(10.dp))
                            logged.sets.forEachIndexed { index, set ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (set.warmup) {
                                            "W"
                                        } else {
                                            workingNumber(logged.sets, index).toString()
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (set.completed) {
                                            colors.gym
                                        } else {
                                            colors.textTertiary
                                        },
                                        modifier = Modifier.width(28.dp),
                                    )
                                    Text(
                                        text = formatSet(set, logged.trackingType, unit),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (set.completed) {
                                            colors.textPrimary
                                        } else {
                                            colors.textTertiary
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    when {
                                        !set.completed -> TinyBadge(text = "Not done")
                                        !set.canComplete(logged.trackingType) -> TinyBadge(text = "Excluded")
                                        set.unloadedPractice && set.weightGrams == 0L ->
                                            TinyBadge(text = "Unloaded")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(spacing.xxl))
        GymButton(
            text = "Edit this workout",
            onClick = onEdit,
            leadingIcon = Icons.Rounded.EditNote,
            modifier = Modifier
                .fillMaxWidth()
                .entrance(3),
        )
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
                title = "Delete this workout?",
                message = "${countLabel(detail.completedSetCount, "set", "sets")} and " +
                    "everything recorded with them will be removed from your history. " +
                    "This cannot be undone.",
                confirmText = "Delete workout",
                onConfirm = {
                    pendingDelete = false
                    viewModel.deleteSession(detail.id) { onDeleted() }
                },
                onCancel = { pendingDelete = false },
                cancelText = "Keep it",
            )
        }
    }
}

/** Working sets are numbered; warm-ups are not, so they do not shift the count. */
private fun workingNumber(sets: List<WorkoutSet>, index: Int): Int =
    sets.take(index + 1).count { !it.warmup }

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
