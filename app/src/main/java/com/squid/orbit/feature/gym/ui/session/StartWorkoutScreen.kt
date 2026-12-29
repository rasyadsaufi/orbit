package com.squid.orbit.feature.gym.ui.session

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitIconTile
import com.squid.orbit.core.designsystem.component.OrbitSurface
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.domain.discardMessage
import com.squid.orbit.feature.gym.domain.FreeWorkoutLabel
import com.squid.orbit.feature.gym.domain.formatDay
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymConfirmSheet
import com.squid.orbit.feature.gym.ui.components.GymDatePickerDialog
import com.squid.orbit.feature.gym.ui.components.GymEmptyState
import com.squid.orbit.feature.gym.ui.components.GymGhostButton
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymSheetHandle
import com.squid.orbit.feature.gym.ui.components.countLabel
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The one way a session begins.
 *
 * Every entry point — the floating button, a program's *Start*, *Log past
 * workout* — lands here, so the "a workout is already running" case is handled
 * once instead of being re-implemented three times and getting it wrong twice.
 *
 * ## Resume, Discard, Cancel
 *
 * If a session is already active this screen refuses to start another and offers
 * those three. Discard is destructive and therefore confirmed; Cancel is the
 * default-safe way out. The repository enforces the same rule inside its own
 * transaction, so even a double tap cannot slip a second session past this.
 *
 * ## Logging something from last Tuesday
 *
 * [pastEntry] asks for a date first and then starts an ordinary session
 * back-dated to it. The time of day is set to midday rather than to "now"
 * because nobody remembers, and midday is the one choice that cannot accidentally
 * land the session in the day before or after once a timezone is applied.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartWorkoutScreen(
    viewModel: GymViewModel,
    pastEntry: Boolean,
    onBack: () -> Unit,
    onStarted: () -> Unit,
    onOpenActiveWorkout: () -> Unit,
    onEditProgram: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val today = remember { LocalDate.now() }
    var date by remember { mutableStateOf(today) }
    var showDatePicker by remember { mutableStateOf(false) }
    var pendingDiscardId by remember { mutableStateOf<Long?>(null) }
    var programRepair by remember { mutableStateOf<Pair<Long, List<String>>?>(null) }

    val active = state.activeSession

    fun startedAtMillis(): Long = if (!pastEntry) {
        System.currentTimeMillis()
    } else {
        date.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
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
        OrbitTopBar(
            onBack = onBack,
            title = if (pastEntry) "Log past workout" else "Start workout",
        )

        Spacer(Modifier.height(spacing.xl))

        if (active != null) {
            GymScreenTitle(
                text = "A workout is running",
                supporting = "${active.session.name} · " +
                    countLabel(active.completedSetCount, "set", "sets") + " logged so far",
                modifier = Modifier.entrance(0),
            )
            Spacer(Modifier.height(spacing.xl))
            Text(
                text = "Only one session can be open at a time, so nothing you have " +
                    "already logged can be stranded behind a second one.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.entrance(1),
            )
            Spacer(Modifier.height(spacing.xl))
            GymButton(
                text = "Resume workout",
                onClick = onOpenActiveWorkout,
                leadingIcon = Icons.Rounded.PlayArrow,
                modifier = Modifier
                    .fillMaxWidth()
                    .entrance(2),
            )
            Spacer(Modifier.height(spacing.md))
            GymGhostButton(
                text = "Discard it",
                onClick = { pendingDiscardId = active.id },
                tint = colors.expense,
                modifier = Modifier
                    .fillMaxWidth()
                    .entrance(2),
            )
            Spacer(Modifier.height(spacing.md))
            GymGhostButton(
                text = "Cancel",
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .entrance(3),
            )
        } else {
            GymScreenTitle(
                text = if (pastEntry) "Which day?" else "What are you training?",
                supporting = if (pastEntry) {
                    "The session is recorded on the day you pick. Its length is left " +
                        "blank — nobody was holding a stopwatch."
                } else {
                    "Pick a program, or start empty and add exercises as you go."
                },
                modifier = Modifier.entrance(0),
            )

            if (pastEntry) {
                Spacer(Modifier.height(spacing.xl))
                OrbitSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .entrance(1),
                    onClick = { showDatePicker = true },
                    accent = colors.gym,
                    shape = MaterialTheme.shapes.large,
                    padding = PaddingValues(18.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OrbitIconTile(
                            icon = Icons.Rounded.CalendarMonth,
                            accent = colors.gym,
                            size = 40.dp,
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = formatDay(date, today),
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Tap to change the date",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(spacing.xxl))
            GymSectionLabel(text = "Programs", modifier = Modifier.entrance(2))
            Spacer(Modifier.height(spacing.md))

            if (state.programs.isEmpty()) {
                GymEmptyState(
                    icon = Icons.Rounded.FitnessCenter,
                    title = "No programs yet",
                    message = "You can still start an empty session and add exercises " +
                        "from the library as you go.",
                    modifier = Modifier.entrance(3),
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                    state.programs.forEachIndexed { index, program ->
                        StartOption(
                            title = program.name,
                            subtitle = countLabel(
                                state.linesOf(program.id).size,
                                "exercise",
                                "exercises",
                            ),
                            accent = Color(program.colorArgb),
                            onClick = {
                                viewModel.startWorkout(
                                    program = program,
                                    startedAt = startedAtMillis(),
                                    loggedManually = pastEntry,
                                    onStarted = { onStarted() },
                                    onBlocked = { onOpenActiveWorkout() },
                                    onProgramRepair = { programRepair = program.id to it },
                                )
                            },
                            modifier = Modifier.entrance(3 + index.coerceAtMost(3)),
                        )
                    }
                }
            }

            Spacer(Modifier.height(spacing.xl))
            GymSectionLabel(text = "Or", modifier = Modifier.entrance(4))
            Spacer(Modifier.height(spacing.md))
            StartOption(
                title = FreeWorkoutLabel,
                subtitle = "Start empty and add exercises as you go",
                accent = colors.gym,
                onClick = {
                    viewModel.startWorkout(
                        program = null,
                        startedAt = startedAtMillis(),
                        loggedManually = pastEntry,
                        name = FreeWorkoutLabel,
                        onStarted = { onStarted() },
                        onBlocked = { onOpenActiveWorkout() },
                    )
                },
                modifier = Modifier.entrance(4),
            )
        }
    }

    programRepair?.let { (programId, exercises) ->
        AlertDialog(
            onDismissRequest = { programRepair = null },
            title = { Text("Replace missing exercises") },
            text = { Text("Tracking type is unknown for " + exercises.joinToString() + ". Replace those exercises before starting.") },
            confirmButton = {
                TextButton(onClick = {
                    programRepair = null
                    onEditProgram(programId)
                }) { Text("Edit program") }
            },
            dismissButton = { TextButton(onClick = { programRepair = null }) { Text("Cancel") } },
        )
    }

    if (showDatePicker) {
        GymDatePickerDialog(
            initial = date,
            onDismiss = { showDatePicker = false },
            onPick = { date = it },
            latestSelectable = today,
        )
    }

    state.sessionOf(pendingDiscardId)?.let { selected ->
        ModalBottomSheet(
            onDismissRequest = { pendingDiscardId = null },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { GymSheetHandle() },
        ) {
            GymConfirmSheet(
                title = "Discard this workout?",
                message = selected.discardMessage(),
                confirmText = "Discard workout",
                onConfirm = {
                    pendingDiscardId = null
                    viewModel.deleteSession(selected.id)
                },
                onCancel = { pendingDiscardId = null },
                cancelText = "Keep it",
            )
        }
    }
}

@Composable
private fun StartOption(
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    OrbitSurface(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        accent = accent,
        shape = MaterialTheme.shapes.large,
        padding = PaddingValues(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OrbitIconTile(icon = Icons.Rounded.PlayArrow, accent = accent, size = 42.dp)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}
