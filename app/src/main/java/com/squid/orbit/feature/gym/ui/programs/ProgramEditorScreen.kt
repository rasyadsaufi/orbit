package com.squid.orbit.feature.gym.ui.programs

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.Program
import com.squid.orbit.feature.gym.data.ProgramExercise
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.domain.GymHues
import com.squid.orbit.feature.gym.domain.MaxRestSeconds
import com.squid.orbit.feature.gym.domain.RestPresets
import com.squid.orbit.feature.gym.domain.RestStepSeconds
import com.squid.orbit.feature.gym.domain.formatRest
import com.squid.orbit.feature.gym.domain.formatSetDuration
import com.squid.orbit.feature.gym.domain.resolvedTrackingType
import com.squid.orbit.feature.gym.domain.targetIsDuration
import com.squid.orbit.feature.gym.domain.label
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.AddTile
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymGhostButton
import com.squid.orbit.feature.gym.ui.components.GymConfirmSheet
import com.squid.orbit.feature.gym.ui.components.GymLink
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymPill
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymSheetFrame
import com.squid.orbit.feature.gym.ui.components.GymSheetHandle
import com.squid.orbit.feature.gym.ui.components.GymStepper
import com.squid.orbit.feature.gym.ui.components.GymTextField
import com.squid.orbit.feature.gym.ui.components.countLabel

/**
 * One screen for creating a program and for editing one.
 *
 * The same decision the Money module made for transactions: two near-identical
 * forms drift apart, and the second one is always the one that forgets a field.
 * [programId] null means "new"; everything else follows from that.
 *
 * ## Editing a program is not editing history
 *
 * Starting a program **copies** its lines into the session, so every change made
 * here applies to the next workout and to none of the ones already done. That is
 * why this screen never warns about affecting past sessions — it cannot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgramEditorScreen(
    viewModel: GymViewModel,
    programId: Long?,
    onDone: () -> Unit,
    onOpenExercises: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val isEditing = programId != null
    val stored = state.programOf(programId)

    var name by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var colorArgb by remember { mutableIntStateOf(GymHues.Terracotta) }
    val lines = remember { mutableStateListOf<ProgramExercise>() }
    var prefilled by remember { mutableStateOf(false) }
    var expandedIndex by remember { mutableIntStateOf(-1) }
    var showPicker by remember { mutableStateOf(false) }
    var replaceIndex by remember { mutableIntStateOf(-1) }
    var pendingDelete by remember { mutableStateOf(false) }
    var pendingDiscard by remember { mutableStateOf(false) }

    /*
     * Prefill once, keyed on the record's identity rather than on every state
     * emission: without the guard, a live database update would overwrite what the
     * user is in the middle of typing.
     */
    LaunchedEffect(stored?.id, state.ready) {
        if (prefilled) return@LaunchedEffect
        if (isEditing) {
            val record = stored ?: return@LaunchedEffect
            name = record.name
            notes = record.notes
            colorArgb = record.colorArgb
            lines.clear()
            lines.addAll(state.linesOf(record.id))
            prefilled = true
        } else if (state.ready) {
            prefilled = true
        }
    }

    val canSave = name.isNotBlank() && lines.isNotEmpty()
    val dirty = if (isEditing) {
        stored != null && (
            name != stored.name ||
                notes != stored.notes ||
                colorArgb != stored.colorArgb ||
                !sameLines(lines, state.linesOf(stored.id))
            )
    } else {
        name.isNotBlank() || notes.isNotBlank() || lines.isNotEmpty()
    }

    BackHandler(enabled = dirty) { pendingDiscard = true }

    if (isEditing && state.ready && stored == null) {
        // Deleted from under us — say so rather than showing an empty form that
        // would silently create a second program on save.
        MissingProgramNotice(onBack = onDone)
        return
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
                    title = if (isEditing) "Edit program" else "New program",
                )
            }
            if (isEditing) {
                DeleteAction(onClick = { pendingDelete = true })
            }
        }

        Spacer(Modifier.height(spacing.xl))
        GymScreenTitle(
            text = name.ifBlank { "Untitled program" },
            supporting = countLabel(lines.size, "exercise", "exercises"),
            modifier = Modifier.entrance(0),
        )

        Spacer(Modifier.height(spacing.xl))
        GymTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = "Program name",
            modifier = Modifier.entrance(1),
        )

        Spacer(Modifier.height(spacing.md))
        GymTextField(
            value = notes,
            onValueChange = { notes = it },
            placeholder = "Notes (optional)",
            singleLine = false,
            minHeight = 76,
            modifier = Modifier.entrance(1),
        )

        Spacer(Modifier.height(spacing.xl))
        GymSectionLabel(text = "Colour", modifier = Modifier.entrance(2))
        Spacer(Modifier.height(spacing.md))
        ColorRow(
            selected = colorArgb,
            onSelect = { colorArgb = it },
            modifier = Modifier.entrance(2),
        )

        // ---------------------------------------------------------- exercises

        Spacer(Modifier.height(spacing.xxl))
        GymSectionLabel(
            text = "Exercises",
            modifier = Modifier.entrance(3),
            trailing = { GymLink(text = "Library", onClick = onOpenExercises) },
        )
        Spacer(Modifier.height(spacing.md))

        if (lines.isEmpty()) {
            Text(
                text = "A program needs at least one exercise. Add them in the order you " +
                    "want to train them.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textTertiary,
                modifier = Modifier.entrance(3),
            )
            Spacer(Modifier.height(spacing.md))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                lines.forEachIndexed { index, line ->
                    ProgramLineCard(
                        line = line,
                        trackingType = line.resolvedTrackingType(state.exerciseOf(line.exerciseId)?.trackingType),
                        detached = state.exerciseOf(line.exerciseId) == null,
                        onReplace = {
                            replaceIndex = index
                            showPicker = true
                        },
                        position = index,
                        total = lines.size,
                        expanded = expandedIndex == index,
                        onToggle = { expandedIndex = if (expandedIndex == index) -1 else index },
                        onChange = { updated -> lines[index] = updated },
                        onMove = { delta ->
                            moveLine(lines, index, delta)
                            expandedIndex = -1
                        },
                        onRemove = {
                            lines.removeAt(index)
                            expandedIndex = -1
                        },
                    )
                }
            }
            Spacer(Modifier.height(spacing.md))
        }

        AddTile(
            label = "Add exercise",
            onClick = { replaceIndex = -1; showPicker = true },
            modifier = Modifier.entrance(4),
        )

        Spacer(Modifier.height(spacing.xxl))
        GymButton(
            text = if (isEditing) "Save changes" else "Create program",
            onClick = {
                viewModel.saveProgram(
                    Program(
                        id = stored?.id ?: 0L,
                        name = name.trim(),
                        notes = notes.trim(),
                        colorArgb = colorArgb,
                        sortOrder = stored?.sortOrder ?: 0,
                    ),
                    lines.toList(),
                    onSaved = onDone,
                )
            },
            enabled = canSave,
            modifier = Modifier
                .fillMaxWidth()
                .entrance(5),
        )
        if (!canSave) {
            Spacer(Modifier.height(spacing.sm))
            Text(
                text = "Give it a name and at least one exercise.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }

    if (showPicker) {
        ModalBottomSheet(
            onDismissRequest = { showPicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { GymSheetHandle() },
        ) {
            ExercisePickerSheet(
                exercises = state.exercises,
                onPick = { exercise ->
                    val previous = lines.getOrNull(replaceIndex)
                    val replacement = ProgramExercise(
                        programId = stored?.id ?: 0L,
                        exerciseId = exercise.id,
                        exerciseName = exercise.name,
                        position = previous?.position ?: lines.size,
                        targetSets = previous?.targetSets ?: 3,
                        restSeconds = previous?.restSeconds ?: 0,
                        note = previous?.note.orEmpty(),
                        trackingType = exercise.trackingType,
                    )
                    if (previous == null) lines.add(replacement) else lines[replaceIndex] = replacement
                    showPicker = false
                },
            )
        }
    }

    if (pendingDelete && stored != null) {
        ModalBottomSheet(
            onDismissRequest = { pendingDelete = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { GymSheetHandle() },
        ) {
            GymConfirmSheet(
                title = "Delete this program?",
                message = "The plan goes. Every workout you have already done with it " +
                    "stays exactly as it is — its name, its exercises and its sets are " +
                    "kept in your history.",
                confirmText = "Delete program",
                onConfirm = {
                    pendingDelete = false
                    viewModel.deleteProgram(stored)
                    onDone()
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
                message = "What you have changed here has not been saved.",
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

/** Moves a line one slot, in place. Out-of-range moves are simply ignored. */
private fun moveLine(lines: SnapshotStateList<ProgramExercise>, index: Int, delta: Int) {
    val target = index + delta
    if (target !in lines.indices) return
    val moved = lines.removeAt(index)
    lines.add(target, moved)
}

/**
 * Compares the edited list with the stored one, ignoring ids and positions —
 * position is implied by order, and a freshly added line has no id yet.
 */
private fun sameLines(edited: List<ProgramExercise>, stored: List<ProgramExercise>): Boolean {
    if (edited.size != stored.size) return false
    return edited.indices.all { index ->
        val a = edited[index]
        val b = stored[index]
        a.exerciseId == b.exerciseId &&
            a.exerciseName == b.exerciseName &&
            a.targetSets == b.targetSets &&
            a.repRangeMin == b.repRangeMin &&
            a.repRangeMax == b.repRangeMax &&
            a.targetDurationSeconds == b.targetDurationSeconds &&
            a.restSeconds == b.restSeconds &&
            a.note == b.note
    }
}

@Composable
private fun ProgramLineCard(
    line: ProgramExercise,
    trackingType: TrackingType?,
    detached: Boolean,
    onReplace: () -> Unit,
    position: Int,
    total: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onChange: (ProgramExercise) -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val accent = colors.gym

    TrainingSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        padding = PaddingValues(14.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = (position + 1).toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = accent,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = line.exerciseName,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = when {
                            trackingType == null -> "Tracking type unknown. Replace this exercise to start."
                            detached -> lineSummary(line, trackingType) + " · Removed from library"
                            else -> lineSummary(line, trackingType)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                    )
                }
                IconAction(
                    icon = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    description = if (expanded) "Collapse" else "Edit targets",
                    onClick = onToggle,
                )
            }

            if (detached) {
                GymGhostButton(text = "Replace exercise", onClick = onReplace)
            }
            if (expanded) {
                Spacer(Modifier.height(spacing.lg))
                TargetRow(label = "Sets") {
                    GymStepper(
                        value = line.targetSets,
                        onChange = { onChange(line.copy(targetSets = it)) },
                        range = 1..12,
                    )
                }
                /*
                 * A target in the movement's own terms. A rep range on a plank is
                 * the mistake that put "Target 1 reps" on the workout screen, so
                 * a time-based line is simply not offered one.
                 */
                if (trackingType?.targetIsDuration == true) {
                    Spacer(Modifier.height(spacing.sm))
                    TargetRow(label = "Hold for") {
                        GymStepper(
                            value = line.targetDurationSeconds,
                            onChange = { onChange(line.copy(targetDurationSeconds = it)) },
                            range = 0..600,
                            step = 5,
                            format = { if (it <= 0) "None" else formatSetDuration(it) },
                        )
                    }
                } else if (trackingType != null) {
                    Spacer(Modifier.height(spacing.sm))
                    TargetRow(label = "Reps from") {
                        GymStepper(
                            value = line.repRangeMin,
                            onChange = {
                                onChange(
                                    line.copy(
                                        repRangeMin = it,
                                        repRangeMax = maxOf(it, line.repRangeMax),
                                    ),
                                )
                            },
                            range = 1..50,
                        )
                    }
                    Spacer(Modifier.height(spacing.sm))
                    TargetRow(label = "Reps to") {
                        GymStepper(
                            value = line.repRangeMax,
                            onChange = {
                                onChange(
                                    line.copy(
                                        repRangeMax = it,
                                        repRangeMin = minOf(it, line.repRangeMin),
                                    ),
                                )
                            },
                            range = 1..50,
                        )
                    }
                }

                /*
                 * Rest between sets — level 2 of the hierarchy. "Default" is a
                 * real choice and it is what zero means: defer to Gym Settings.
                 * The ceiling is the module's five minutes, so the stepper cannot
                 * reach a value the timer would refuse to start.
                 */
                Spacer(Modifier.height(spacing.lg))
                GymSectionLabel(text = "Rest between sets")
                Spacer(Modifier.height(spacing.sm))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GymPill(
                        label = "Default",
                        selected = line.restSeconds <= 0,
                        onClick = { onChange(line.copy(restSeconds = 0)) },
                    )
                    RestPresets.forEach { preset ->
                        GymPill(
                            label = formatRest(preset),
                            selected = line.restSeconds == preset,
                            onClick = { onChange(line.copy(restSeconds = preset)) },
                        )
                    }
                }
                Spacer(Modifier.height(spacing.sm))
                TargetRow(label = "Fine tune") {
                    GymStepper(
                        value = line.restSeconds,
                        onChange = { onChange(line.copy(restSeconds = it)) },
                        range = 0..MaxRestSeconds,
                        step = RestStepSeconds,
                        format = { if (it <= 0) "Default" else formatRest(it) },
                    )
                }
                Spacer(Modifier.height(spacing.md))
                GymTextField(
                    value = line.note,
                    onValueChange = { onChange(line.copy(note = it)) },
                    placeholder = "Note for this exercise (optional)",
                    keyboardType = KeyboardType.Text,
                )

                Spacer(Modifier.height(spacing.md))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(
                        icon = Icons.Rounded.KeyboardArrowUp,
                        description = "Move up",
                        enabled = position > 0,
                        onClick = { onMove(-1) },
                    )
                    IconAction(
                        icon = Icons.Rounded.KeyboardArrowDown,
                        description = "Move down",
                        enabled = position < total - 1,
                        onClick = { onMove(1) },
                    )
                    Spacer(Modifier.weight(1f))
                    IconAction(
                        icon = Icons.Rounded.Close,
                        description = "Remove exercise",
                        tint = colors.expense,
                        onClick = onRemove,
                    )
                }
            }
        }
    }
}

/** `3 sets · 6–8 reps · rest 2m 30s`, or `3 sets · 0:45 · rest 1m` for a hold. */
private fun lineSummary(line: ProgramExercise, trackingType: TrackingType): String = buildString {
    append(countLabel(line.targetSets, "set", "sets"))
    val target = if (trackingType.targetIsDuration) {
        line.targetDurationSeconds.takeIf { it > 0 }?.let { formatSetDuration(it) }
    } else {
        when {
            line.repRangeMin <= 0 && line.repRangeMax <= 0 -> null
            line.repRangeMin == line.repRangeMax -> "${line.repRangeMin} reps"
            else -> "${line.repRangeMin}–${line.repRangeMax} reps"
        }
    }
    if (target != null) {
        append(" · ")
        append(target)
    }
    append(" · rest ")
    append(if (line.restSeconds > 0) formatRest(line.restSeconds) else "default")
}

@Composable
private fun TargetRow(label: String, control: @Composable () -> Unit) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        control()
    }
}

@Composable
private fun IconAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = OrbitTheme.colors.textSecondary,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated.copy(alpha = if (enabled) 1f else 0.35f))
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
            tint = if (enabled) tint else colors.textTertiary.copy(alpha = 0.4f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun DeleteAction(onClick: () -> Unit) {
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
            imageVector = Icons.Rounded.DeleteOutline,
            contentDescription = "Delete program",
            tint = colors.expense,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun ColorRow(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GymHues.all.forEach { hue ->
            val isSelected = hue == selected
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(hue).copy(alpha = 0.22f))
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) Color(hue) else colors.hairline,
                        shape = CircleShape,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onSelect(hue) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(Color(hue)),
                )
            }
        }
    }
}

/** Library picker with a search box — the library gets long quickly. */
@Composable
private fun ExercisePickerSheet(
    exercises: List<Exercise>,
    onPick: (Exercise) -> Unit,
) {
    val colors = OrbitTheme.colors
    var query by remember { mutableStateOf("") }
    val filtered = remember(exercises, query) {
        if (query.isBlank()) {
            exercises
        } else {
            exercises.filter { it.name.contains(query.trim(), ignoreCase = true) }
        }
    }

    GymSheetFrame(title = "Add exercise") {
        GymTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search",
            leadingIcon = Icons.Rounded.Search,
        )
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            if (filtered.isEmpty()) {
                Text(
                    text = "Nothing matches “${query.trim()}”. Add it in the exercise " +
                        "library and it will appear here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            }
            filtered.forEach { exercise ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onPick(exercise) }
                        .padding(vertical = 12.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(GymHues.forName(exercise.name))),
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = exercise.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = "${exercise.muscleGroup.label()} · " +
                                exercise.equipment.label(),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MissingProgramNotice(onBack: () -> Unit) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = spacing.gutter),
    ) {
        Spacer(Modifier.height(spacing.sm))
        OrbitTopBar(onBack = onBack, title = "Program")
        Spacer(Modifier.height(spacing.xxl))
        Text(
            text = "This program no longer exists",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.sm))
        Text(
            text = "It was deleted while this screen was open. Your workout history is " +
                "unaffected.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
    }
}
