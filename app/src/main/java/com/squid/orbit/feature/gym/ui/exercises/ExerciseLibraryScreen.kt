package com.squid.orbit.feature.gym.ui.exercises

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import androidx.compose.foundation.layout.PaddingValues
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.MuscleGroup
import com.squid.orbit.feature.gym.domain.filterExercises
import com.squid.orbit.feature.gym.domain.label
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.AddTile
import com.squid.orbit.feature.gym.ui.components.ExerciseRow
import com.squid.orbit.feature.gym.ui.components.GymEmptyState
import com.squid.orbit.feature.gym.ui.components.GymPill
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymTextField
import com.squid.orbit.feature.gym.ui.components.TinyBadge
import com.squid.orbit.feature.gym.ui.components.countLabel

/**
 * Every movement the app knows about.
 *
 * Seeded rows and rows the user typed are the same kind of thing and are listed
 * together; **Custom** is a filter, not a section, so a library of forty
 * exercises does not split into two lists that have to be searched separately.
 */
@Composable
fun ExerciseLibraryScreen(
    viewModel: GymViewModel,
    onBack: () -> Unit,
    onCreateExercise: () -> Unit,
    onOpenExercise: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf<MuscleGroup?>(null) }
    var customOnly by remember { mutableStateOf(false) }

    val filtered = remember(state.exercises, query, group, customOnly) {
        filterExercises(state.exercises, query, group, customOnly)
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
        OrbitTopBar(onBack = onBack, title = "Library")

        Spacer(Modifier.height(spacing.xl))
        GymScreenTitle(
            text = "Exercises",
            supporting = countLabel(state.exercises.size, "movement", "movements"),
            modifier = Modifier.entrance(0),
        )

        Spacer(Modifier.height(spacing.xl))
        GymTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search exercises",
            leadingIcon = Icons.Rounded.Search,
            modifier = Modifier.entrance(1),
        )

        Spacer(Modifier.height(spacing.md))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .entrance(1),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GymPill(
                label = "All",
                selected = group == null && !customOnly,
                onClick = {
                    group = null
                    customOnly = false
                },
            )
            GymPill(
                label = "Custom",
                selected = customOnly,
                onClick = { customOnly = !customOnly },
            )
            MuscleGroup.entries.forEach { entry ->
                GymPill(
                    label = entry.label(),
                    selected = group == entry,
                    onClick = { group = if (group == entry) null else entry },
                )
            }
        }

        Spacer(Modifier.height(spacing.xl))
        GymSectionLabel(
            text = if (filtered.size == state.exercises.size) {
                "All exercises"
            } else {
                countLabel(filtered.size, "match", "matches")
            },
            modifier = Modifier.entrance(2),
        )
        Spacer(Modifier.height(spacing.sm))

        if (filtered.isEmpty()) {
            GymEmptyState(
                icon = Icons.Rounded.LibraryBooks,
                title = if (state.exercises.isEmpty()) "Library is empty" else "No matches",
                message = if (state.exercises.isEmpty()) {
                    "Add the movements you actually train. They are ordinary records — " +
                        "rename or remove any of them at any time."
                } else {
                    "Nothing here fits those filters. Add it as a custom exercise and it " +
                        "joins the list."
                },
                actionLabel = "New exercise",
                onAction = onCreateExercise,
                modifier = Modifier.entrance(3),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                filtered.forEach { exercise ->
                    TrainingSurface(
                        modifier = Modifier.fillMaxWidth(),
                        padding = PaddingValues(horizontal = 8.dp),
                    ) {
                        ExerciseRow(
                            exercise = exercise,
                            onClick = { onOpenExercise(exercise.id) },
                            trailing = if (exercise.isCustom) {
                                { TinyBadge(text = "Custom") }
                            } else null,
                        )
                    }
                }
            }
            Spacer(Modifier.height(spacing.lg))
            AddTile(label = "New exercise", onClick = onCreateExercise)
        }

        Spacer(Modifier.height(spacing.lg))
        Text(
            text = "Deleting an exercise never deletes the sets you logged under it — " +
                "those keep the name they were recorded with.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
        )
    }
}
