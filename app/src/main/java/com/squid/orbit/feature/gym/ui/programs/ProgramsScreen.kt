package com.squid.orbit.feature.gym.ui.programs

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitIconTile
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.AddTile
import com.squid.orbit.feature.gym.ui.components.GymEmptyState
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.ProgramCard

/**
 * The plans tab: every program, plus the way into the exercise library.
 *
 * Starting a program from here goes through the same chooser the floating button
 * uses, so the "a workout is already running" case is handled in exactly one
 * place rather than being re-implemented per entry point.
 */
@Composable
fun ProgramsScreen(
    viewModel: GymViewModel,
    onCreateProgram: () -> Unit,
    onOpenProgram: (Long) -> Unit,
    onOpenExercises: () -> Unit,
    onStartProgram: () -> Unit,
    onOpenActiveWorkout: () -> Unit,
    modifier: Modifier = Modifier,
    tools: @Composable (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val active = state.activeSession

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = spacing.gutter)
            .padding(top = spacing.xxl, bottom = 120.dp),
    ) {
        GymScreenTitle(
            text = "Programs",
            trailing = tools,
            supporting = "Reusable plans. Editing one never changes a workout you " +
                "have already done.",
            modifier = Modifier.entrance(0),
        )

        Spacer(Modifier.height(spacing.xxl))

        if (active == null) {
            GymSectionLabel(text = "Nightfall · quick start")
            com.squid.orbit.feature.gym.data.NightfallPlan.entries.forEach { plan ->
                Spacer(Modifier.height(spacing.md))
                com.squid.orbit.feature.gym.ui.home.Action("Start  ·  " + plan.title) {
                    viewModel.startPreset(plan, onOpenActiveWorkout)
                }
                Text(plan.lines.joinToString(" · ") { it.exerciseName }, color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 5.dp))
            }
            Spacer(Modifier.height(spacing.xl))
        }

        if (state.programs.isEmpty()) {
            GymEmptyState(
                icon = Icons.Rounded.FitnessCenter,
                title = "No programs yet",
                message = "Build one from the exercise library — pick the movements, set " +
                    "the targets, and it is a single tap to start from then on.",
                actionLabel = "New program",
                onAction = onCreateProgram,
                modifier = Modifier.entrance(1),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                state.programs.forEachIndexed { index, program ->
                    ProgramCard(
                        program = program,
                        exerciseCount = state.linesOf(program.id).size,
                        sessionCount = state.sessionCountFor(program.id),
                        onClick = { onOpenProgram(program.id) },
                        onStart = if (active == null) onStartProgram else onOpenActiveWorkout,
                        modifier = Modifier.entrance(1 + index.coerceAtMost(4)),
                    )
                }
            }
        }

        Spacer(Modifier.height(spacing.lg))
        AddTile(
            label = "New program",
            onClick = onCreateProgram,
            modifier = Modifier.entrance(2),
        )

        Spacer(Modifier.height(spacing.xxl))
        GymSectionLabel(text = "Library", modifier = Modifier.entrance(3))
        Spacer(Modifier.height(spacing.md))

        TrainingSurface(
            modifier = Modifier
                .fillMaxWidth()
                .entrance(3),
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
                        text = "Exercises",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${state.exercises.size} movements · add your own",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}
