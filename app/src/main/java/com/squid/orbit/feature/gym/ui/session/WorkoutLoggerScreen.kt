package com.squid.orbit.feature.gym.ui.session

import androidx.activity.compose.BackHandler
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.data.WorkoutSet
import com.squid.orbit.feature.gym.domain.discardMessage
import com.squid.orbit.feature.gym.domain.completionError
import com.squid.orbit.feature.gym.domain.GymHues
import com.squid.orbit.feature.gym.domain.MaxRestSeconds
import com.squid.orbit.feature.gym.domain.MinRestSeconds
import com.squid.orbit.feature.gym.domain.RestPresets
import com.squid.orbit.feature.gym.domain.LoggedExercise
import com.squid.orbit.feature.gym.domain.RestJumpSeconds
import com.squid.orbit.feature.gym.domain.RestStepSeconds
import com.squid.orbit.feature.gym.domain.SessionDetail
import com.squid.orbit.feature.gym.domain.canExtendRest
import com.squid.orbit.feature.gym.domain.clampRestSeconds
import com.squid.orbit.feature.gym.domain.digitsFromDuration
import com.squid.orbit.feature.gym.domain.distanceFieldText
import com.squid.orbit.feature.gym.domain.durationFromDigits
import com.squid.orbit.feature.gym.domain.exerciseContribution
import com.squid.orbit.feature.gym.domain.filterExercises
import com.squid.orbit.feature.gym.domain.formatClock
import com.squid.orbit.feature.gym.domain.formatDuration
import com.squid.orbit.feature.gym.domain.formatPrevious
import com.squid.orbit.feature.gym.domain.formatRest
import com.squid.orbit.feature.gym.domain.formatVolume
import com.squid.orbit.feature.gym.domain.key
import com.squid.orbit.feature.gym.domain.label
import com.squid.orbit.feature.gym.domain.parseDistanceInput
import com.squid.orbit.feature.gym.domain.parseWeightInput
import com.squid.orbit.feature.gym.domain.previousPerformance
import com.squid.orbit.feature.gym.domain.restRemainingSeconds
import com.squid.orbit.feature.gym.domain.restProgress
import com.squid.orbit.feature.gym.ui.home.gymTodayColors
import androidx.compose.ui.text.font.FontWeight
import com.squid.orbit.feature.gym.domain.typedDurationDigits
import com.squid.orbit.feature.gym.domain.usesDistance
import com.squid.orbit.feature.gym.domain.usesDuration
import com.squid.orbit.feature.gym.domain.usesReps
import com.squid.orbit.feature.gym.domain.usesWeight
import com.squid.orbit.feature.gym.domain.weightFieldText
import com.squid.orbit.feature.gym.domain.weightIsOptional
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.AddTile
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymConfirmSheet
import com.squid.orbit.feature.gym.ui.components.GymLink
import com.squid.orbit.feature.gym.ui.components.GymPill
import com.squid.orbit.feature.gym.ui.components.GymSheetFrame
import com.squid.orbit.feature.gym.ui.components.GymSheetHandle
import com.squid.orbit.feature.gym.ui.components.GymStat
import com.squid.orbit.feature.gym.ui.components.GymStepper
import com.squid.orbit.feature.gym.ui.components.GymTextField
import com.squid.orbit.feature.gym.ui.components.TinyBadge
import kotlinx.coroutines.delay

/**
 * Where sets are actually logged — both for the workout happening right now and
 * for one already finished that is being corrected.
 *
 * ## One screen, two modes
 *
 * [sessionId] null means "the active session"; a value means "this finished
 * session, being edited". The difference is small and deliberate: an edit has no
 * rest timer and no elapsed clock (both are about a workout in progress), and its
 * primary action is *Save* rather than *Finish*. Everything else — the set rows,
 * the previous-performance line, adding and removing exercises — is the same code,
 * because two nearly-identical loggers would drift apart and the second one would
 * be the one that forgets to renumber a set.
 *
 * ## Nothing is buffered
 *
 * Every keystroke and every tick is written straight to the database. There is no
 * "save the workout" step that could lose an hour of lifting if the app is killed
 * — *Finish* only stamps the end time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkoutLoggerScreen(
    viewModel: GymViewModel,
    sessionId: Long?,
    onBack: () -> Unit,
    onFinished: (Long) -> Unit,
    onDiscarded: () -> Unit,
    onOpenExercises: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val activeRest by viewModel.rest.collectAsState()
    val rest = if (sessionId == null) activeRest else com.squid.orbit.feature.gym.domain.RestState()

    val editing = sessionId != null
    val detail = if (editing) state.sessionOf(sessionId) else state.activeSession

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var elapsedNow by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var showPicker by remember { mutableStateOf(false) }
    var pendingDiscardId by remember { mutableStateOf<Long?>(null) }
    var pendingFinish by remember { mutableStateOf(false) }
    var menuForExercise by remember { mutableIntStateOf(-1) }
    var showRestPicker by remember { mutableStateOf(false) }

    /*
     * One ticker for the whole screen, and only while something actually counts:
     * a live session's elapsed clock or a running rest timer. An edit of a
     * finished workout starts no coroutine at all.
     */
    val needsTicker = !editing && detail != null
    LaunchedEffect(needsTicker, rest.isRunning) {
        while (needsTicker || rest.isRunning) {
            now = System.currentTimeMillis()
            elapsedNow = SystemClock.elapsedRealtime()
            delay(1_000L)
        }
    }

    BackHandler(enabled = true) { onBack() }

    if (state.ready && detail == null) {
        NoSessionNotice(editing = editing, onBack = onBack)
        return
    }
    if (detail == null) return

    val unit = state.settings.unit
    val restSeconds = restRemainingSeconds(rest, elapsedNow)

    Column(
        modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).navigationBarsPadding().imePadding()
            .padding(horizontal = spacing.gutter),
    ) {
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
        ) {
            Spacer(Modifier.height(spacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f)) {
                    OrbitTopBar(
                        onBack = onBack,
                        title = if (editing) "Edit workout" else "Workout",
                    )
                }
                /*
                 * Manual rest sits beside the title rather than under it: it is
                 * reachable without scrolling from anywhere in the workout, and
                 * it is an icon rather than a button because it is a convenience,
                 * not the screen's job. Hidden while editing a finished session —
                 * a timer for a workout that ended last Tuesday is meaningless.
                 */
                if (!editing) {
                    RoundIcon(
                        icon = Icons.Rounded.Timer,
                        description = "Start a rest timer",
                        tint = colors.gym,
                        onClick = { showRestPicker = true },
                    )
                    Spacer(Modifier.width(8.dp))
                }
                RoundIcon(
                    icon = Icons.Rounded.DeleteOutline,
                    description = if (editing) "Delete workout" else "Discard workout",
                    tint = colors.expense,
                    onClick = { pendingDiscardId = detail.id },
                )
            }

            Spacer(Modifier.height(spacing.xl))
            SessionHeaderCard(
                detail = detail,
                unit = unit,
                elapsedMillis = if (editing) null else now - detail.startedAt,
            )

            // ---------------------------------------------------- exercises

            Spacer(Modifier.height(spacing.xl))
            if (detail.exercises.isEmpty()) {
                Text(
                    text = "Nothing in this session yet. Add the first exercise below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textTertiary,
                )
                Spacer(Modifier.height(spacing.md))
            }

            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                detail.exercises.forEachIndexed { index, logged ->
                    val previous = remember(state.sessions, logged.entry.id, detail.id) {
                        previousPerformance(
                            sessions = state.sessions,
                            key = logged.key(),
                            beforeMillis = detail.startedAt,
                            excludeSessionId = detail.id,
                        )
                    }
                    ExerciseCard(
                        logged = logged,
                        position = index,
                        total = detail.exercises.size,
                        unit = unit,
                        previousLine = previous?.let { formatPrevious(it, unit) }
                            ?.takeIf { it.isNotBlank() },
                        menuOpen = menuForExercise == index,
                        onToggleMenu = {
                            menuForExercise = if (menuForExercise == index) -1 else index
                        },
                        onSetChanged = viewModel::editSet,
                        onToggleCompleted = { set, done ->
                            if (editing) {
                                viewModel.editSet(set.id) { it.copy(completed = done) }
                            } else {
                                viewModel.setCompleted(set.id, done)
                            }
                        },
                        onDeleteSet = viewModel::deleteSet,
                        onAddSet = { viewModel.addSet(logged.entry.id) },
                        onMove = { delta ->
                            val ids = detail.exercises.map { it.entry.id }.toMutableList()
                            val target = index + delta
                            if (target in ids.indices) {
                                val moved = ids.removeAt(index)
                                ids.add(target, moved)
                                viewModel.reorderWorkoutExercises(detail.id, ids)
                            }
                            menuForExercise = -1
                        },
                        onRemove = {
                            menuForExercise = -1
                            viewModel.removeWorkoutExercise(logged.entry)
                        },
                        modifier = Modifier.entrance(index.coerceAtMost(4)),
                    )
                }
            }

            Spacer(Modifier.height(spacing.lg))
            AddTile(label = "Add exercise", onClick = { showPicker = true })

            Spacer(Modifier.height(spacing.xxl))
            GymButton(
                text = if (editing) "Save workout" else "Finish workout",
                onClick = {
                    if (!editing && detail.isEmpty) pendingFinish = true else finish(
                        viewModel = viewModel,
                        detail = detail,
                        editing = editing,
                        onFinished = onFinished,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (!editing) {
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = "Every set is saved the moment you type it. Finishing only " +
                        "records when you stopped.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }
        }
        if (!editing && restSeconds != null && restSeconds > 0) {
            Spacer(Modifier.height(4.dp))
            RestBar(
                secondsLeft = restSeconds,
                progress = restProgress(rest, elapsedNow),
                canExtend = canExtendRest(rest, elapsedNow),
                onAdjust = { viewModel.nudgeRest(detail.id, it) },
                onSkip = { viewModel.clearRest(detail.id) },
            )
            Spacer(Modifier.height(8.dp))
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
            LoggerExercisePicker(
                exercises = state.exercises,
                onPick = { exercise ->
                    viewModel.addExerciseToSession(detail.id, exercise)
                    showPicker = false
                },
                onOpenLibrary = {
                    showPicker = false
                    onOpenExercises()
                },
            )
        }
    }

    if (showRestPicker) {
        ModalBottomSheet(
            onDismissRequest = { showRestPicker = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { GymSheetHandle() },
        ) {
            RestPickerSheet(
                // Opens on what the timer *would* start at for the first exercise
                // in the session, so the sheet reflects this workout rather than
                // a generic default.
                initialSeconds = viewModel.restSecondsForExercise(
                    detail.exercises.firstOrNull()?.entry?.restSeconds ?: 0,
                ),
                onStart = { seconds ->
                    viewModel.startManualRest(detail.id, seconds)
                    showRestPicker = false
                },
                onCancel = { showRestPicker = false },
            )
        }
    }

    if (pendingFinish) {
        ModalBottomSheet(
            onDismissRequest = { pendingFinish = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { GymSheetHandle() },
        ) {
            GymConfirmSheet(
                title = "Finish with nothing logged?",
                message = "No set has been ticked, so this workout would be recorded as " +
                    "zero volume. You can go back and tick what you did, or finish it " +
                    "anyway.",
                confirmText = "Finish anyway",
                confirmAccent = colors.gym,
                onConfirm = {
                    pendingFinish = false
                    finish(viewModel, detail, editing, onFinished)
                },
                onCancel = { pendingFinish = false },
                cancelText = "Go back",
            )
        }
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
                title = if (editing) "Delete this workout?" else "Discard this workout?",
                message = selected.discardMessage(),
                confirmText = if (editing) "Delete workout" else "Discard workout",
                onConfirm = {
                    pendingDiscardId = null
                    viewModel.deleteSession(selected.id) { onDiscarded() }
                },
                onCancel = { pendingDiscardId = null },
                cancelText = "Keep it",
            )
        }
    }
}

private fun finish(
    viewModel: GymViewModel,
    detail: SessionDetail,
    editing: Boolean,
    onFinished: (Long) -> Unit,
) {
    if (editing) {
        onFinished(detail.id)
    } else {
        viewModel.finishWorkout(detail.session) { onFinished(it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionHeaderCard(
    detail: SessionDetail,
    unit: WeightUnit,
    elapsedMillis: Long?,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    TrainingSurface(
        modifier = Modifier.fillMaxWidth(),
        fill = gymTodayColors(colors.isDark).strength,
        padding = PaddingValues(14.dp),
    ) {
        Column {
            Text(
                text = detail.session.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Black,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(spacing.lg))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GymStat(
                    label = "Volume",
                    value = formatVolume(detail.volumeGramReps, unit),
                    tint = colors.gym,
                )
                GymStat(label = "Sets", value = detail.completedSetCount.toString())
                val recorded = detail.durationMillis
                GymStat(
                    label = if (elapsedMillis == null) "Length" else "Elapsed",
                    value = when {
                        elapsedMillis != null -> formatDuration(elapsedMillis)
                        recorded != null -> formatDuration(recorded)
                        else -> "—"
                    },
                )
            }
        }
    }
}

/**
 * The rest countdown, and what can be done to it.
 *
 * Four controls, and they fit: `−15s` and `+15s` for a nudge, `+1m` for when
 * fifteen seconds at a time is tedious, and *Skip* at the far end where a
 * destructive-ish action belongs. The `+` chips grey out at the five-minute
 * ceiling rather than silently doing nothing, so the limit is visible at the
 * moment somebody reaches it instead of being a tap that appears broken.
 *
 * The bar disappears on its own at zero rather than sitting at 0:00 — a timer
 * that has finished is not information.
 *
 * Everything here is the **one-off** override. It moves this interval and writes
 * to nothing: the program's rest and the settings default are exactly as they
 * were when the next set is ticked.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RestBar(
    secondsLeft: Int,
    progress: Float,
    canExtend: Boolean,
    onAdjust: (Int) -> Unit,
    onSkip: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val palette = gymTodayColors(colors.isDark)
    TrainingSurface(
        modifier = Modifier.fillMaxWidth(),
        fill = palette.volume,
        padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Timer, null, tint = colors.gym, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Rest · " + formatClock(secondsLeft), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black, color = colors.textPrimary, modifier = Modifier.weight(1f))
                SmallChip(label = "Skip", onClick = onSkip)
            }
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.textPrimary.copy(alpha = .15f))) {
                if (progress < 1f) Box(Modifier.fillMaxWidth((1f - progress).coerceIn(0f, 1f))
                    .height(4.dp).background(colors.gym))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallChip(label = "−15s") { onAdjust(-RestStepSeconds) }
                SmallChip(label = "+15s", enabled = canExtend) { onAdjust(RestStepSeconds) }
                SmallChip(label = "+1m", enabled = canExtend) { onAdjust(RestJumpSeconds) }
            }
        }
    }
}

@Composable
private fun SmallChip(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated.copy(alpha = if (enabled) 1f else 0.4f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) colors.textSecondary else colors.textTertiary.copy(alpha = 0.5f),
        )
    }
}

/**
 * Choosing how long to rest for.
 *
 * Presets first, because the answer is almost always one of them, with a stepper
 * underneath for the cases where it is not. The ceiling is [MaxRestSeconds] and
 * the stepper's `+` stops there rather than letting a held finger walk past it —
 * the failure this guards is a fat-fingered fifty-minute timer that looks like a
 * bug.
 */
@Composable
private fun RestPickerSheet(
    initialSeconds: Int,
    onStart: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    val colors = OrbitTheme.colors
    var seconds by remember { mutableIntStateOf(clampRestSeconds(initialSeconds)) }

    GymSheetFrame(title = "Rest") {
        Text(
            text = "Starts a timer now. Nothing about your program changes.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RestPresets.forEach { preset ->
                GymPill(
                    label = formatRest(preset),
                    selected = seconds == preset,
                    onClick = { seconds = preset },
                )
            }
        }

        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = formatRest(seconds),
                    style = MaterialTheme.typography.displaySmall,
                    color = colors.gym,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Up to ${formatRest(MaxRestSeconds)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }
            GymStepper(
                value = seconds,
                onChange = { seconds = clampRestSeconds(it) },
                range = MinRestSeconds..MaxRestSeconds,
                step = RestStepSeconds,
                format = { formatRest(it) },
            )
        }

        Spacer(Modifier.height(22.dp))
        GymButton(
            text = "Start resting",
            onClick = { onStart(seconds) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            GymLink(text = "Not now", onClick = onCancel, accent = colors.textSecondary)
        }
    }
}

@Composable
private fun ExerciseCard(
    logged: LoggedExercise,
    position: Int,
    total: Int,
    unit: WeightUnit,
    previousLine: String?,
    menuOpen: Boolean,
    onToggleMenu: () -> Unit,
    onSetChanged: (Long, (WorkoutSet) -> WorkoutSet) -> Unit,
    onToggleCompleted: (WorkoutSet, Boolean) -> Unit,
    onDeleteSet: (WorkoutSet) -> Unit,
    onAddSet: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val accent = colors.gym

    TrainingSurface(
        modifier = modifier.fillMaxWidth(),
        accent = accent,
        shape = MaterialTheme.shapes.large,
        padding = PaddingValues(12.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = logged.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val hint = logged.targetLabel
                    if (hint != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Target $hint",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                        )
                    }
                }
                RoundIcon(
                    icon = Icons.Rounded.MoreHoriz,
                    description = "Exercise options",
                    onClick = onToggleMenu,
                )
            }

            if (menuOpen) {
                Spacer(Modifier.height(spacing.md))
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    RoundIcon(
                        icon = Icons.Rounded.KeyboardArrowUp,
                        description = "Move up",
                        enabled = position > 0,
                        onClick = { onMove(-1) },
                    )
                    RoundIcon(
                        icon = Icons.Rounded.KeyboardArrowDown,
                        description = "Move down",
                        enabled = position < total - 1,
                        onClick = { onMove(1) },
                    )
                    Spacer(Modifier.weight(1f))
                    RoundIcon(
                        icon = Icons.Rounded.Close,
                        description = "Remove from workout",
                        tint = colors.expense,
                        onClick = onRemove,
                    )
                }
            }

            if (previousLine != null) {
                Spacer(Modifier.height(spacing.md))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surfaceElevated.copy(alpha = 0.6f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Last time",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = previousLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(spacing.md))
            SetHeaderRow(type = logged.trackingType, unit = unit, trailingWidth = 132)

            logged.sets.forEachIndexed { index, set ->
                SetRow(
                    set = set,
                    type = logged.trackingType,
                    ordinal = workingOrdinal(logged.sets, index),
                    unit = unit,
                    onChanged = { change -> onSetChanged(set.id, change) },
                    onToggleCompleted = onToggleCompleted,
                    onDelete = { onDeleteSet(set) },
                )
            }

            Spacer(Modifier.height(spacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                GymLink(text = "+ Add set", onClick = onAddSet)
                Spacer(Modifier.weight(1f))
                /*
                 * What this exercise contributed, in its own terms: kilograms for
                 * a loaded movement, total time for a hold, reps for a bodyweight
                 * set. A plank used to report "0 kg" here, which read as a failure
                 * rather than as a measurement the number could not express.
                 */
                val contribution = exerciseContribution(logged, unit)
                if (contribution != null) {
                    Text(
                        text = contribution,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textTertiary,
                    )
                }
            }
        }
    }
}

/**
 * Working sets are numbered 1, 2, 3 and warm-ups are not numbered at all.
 *
 * If warm-ups took numbers, "set 3" would mean a different thing depending on how
 * many warm-ups preceded it, and the number on screen would stop matching the
 * number in the program's target.
 */
private fun workingOrdinal(sets: List<WorkoutSet>, index: Int): Int? {
    if (sets[index].warmup) return null
    return sets.take(index + 1).count { !it.warmup }
}

/**
 * One set, rendered in whatever its exercise is measured in.
 *
 * The text fields hold their own string state keyed on the set's id **and the
 * unit**, so a live database emission cannot yank a half-typed number out from
 * under the keyboard, and flipping kg → lb re-renders the field rather than
 * leaving a kilogram figure labelled as pounds.
 *
 * There is one row shape and five fillings. Nothing is drawn and then hidden:
 * a plank row contains a time field and no others, so there is no invisible zero
 * anywhere in this screen waiting to be summed into a total.
 */
@Composable
private fun SetRow(
    set: WorkoutSet,
    type: TrackingType,
    ordinal: Int?,
    unit: WeightUnit,
    onChanged: ((WorkoutSet) -> WorkoutSet) -> Unit,
    onToggleCompleted: (WorkoutSet, Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val colors = OrbitTheme.colors

    var weightText by remember(set.id, unit) {
        mutableStateOf(weightFieldText(set.weightGrams, unit))
    }
    var repsText by remember(set.id) {
        mutableStateOf(if (set.reps == 0) "" else set.reps.toString())
    }
    var durationDigits by remember(set.id) {
        mutableStateOf(digitsFromDuration(set.durationSeconds))
    }
    var distanceText by remember(set.id) {
        mutableStateOf(distanceFieldText(set.distanceMetres))
    }

    var showError by rememberSaveable(set.id) { mutableStateOf(false) }
    val error = set.completionError(type)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(modifier = Modifier.width(30.dp), contentAlignment = Alignment.Center) {
            if (set.warmup) {
                TinyBadge(text = "W", icon = Icons.Rounded.LocalFireDepartment)
            } else {
                Text(
                    text = ordinal?.toString() ?: "\u2013",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (set.completed) colors.gym else colors.textTertiary,
                )
            }
        }

        if (type.usesDistance) {
            NumberCell(
                value = distanceText,
                onValueChange = { text ->
                    distanceText = text
                    showError = showError || set.completed
                    onChanged { current ->
                        current.copy(distanceMetres = parseDistanceInput(text) ?: 0)
                    }
                },
                placeholder = "0",
                decimal = true,
                modifier = Modifier.weight(1f),
            )
        }

        if (type.usesWeight) {
            NumberCell(
                value = weightText,
                onValueChange = { text ->
                    weightText = text
                    showError = showError || set.completed
                    onChanged { current ->
                        current.copy(weightGrams = parseWeightInput(text, unit) ?: if (text.isBlank()) 0L else -1L)
                    }
                },
                // A blank box on a pull-up means "no belt", not "zero kilograms".
                placeholder = if (type.weightIsOptional) "\u2014" else "0",
                decimal = true,
                modifier = Modifier.weight(1f),
            )
        }

        if (type.usesReps) {
            NumberCell(
                value = repsText,
                onValueChange = { text ->
                    val digits = text.take(4)
                    repsText = digits
                    showError = showError || set.completed
                    onChanged { current ->
                        current.copy(reps = digits.toIntOrNull() ?: 0)
                    }
                },
                placeholder = "0",
                decimal = false,
                modifier = Modifier.weight(1f),
            )
        }

        if (type.usesDuration) {
            DurationCell(
                digits = durationDigits,
                onDigitsChange = { raw ->
                    val digits = typedDurationDigits(raw)
                    durationDigits = digits
                    showError = showError || set.completed
                    onChanged { current ->
                        current.copy(durationSeconds = durationFromDigits(digits))
                    }
                },
                seconds = durationFromDigits(durationDigits),
                modifier = Modifier.weight(1f),
            )
        }

        CompleteToggle(
            completed = set.completed,
            onClick = {
                showError = !set.completed
                onToggleCompleted(set, !set.completed)
            },
        )
        RoundIcon(
            icon = Icons.Rounded.LocalFireDepartment,
            description = if (set.warmup) "Make this a working set" else "Mark as warm-up",
            size = 36,
            tint = if (set.warmup) colors.gym else colors.textTertiary,
            onClick = { onChanged { it.copy(warmup = !it.warmup) } },
        )
        RoundIcon(
            icon = Icons.Rounded.Close,
            description = "Delete set",
            size = 36,
            tint = colors.expense,
            onClick = onDelete,
        )
    }
    if (type == TrackingType.WEIGHT_REPS && set.weightGrams == 0L) {
        Text(
            text = if (set.unloadedPractice) "✓ Unloaded practice" else "Unloaded practice",
            style = MaterialTheme.typography.labelMedium,
            color = if (set.unloadedPractice) colors.gym else colors.textSecondary,
            modifier = Modifier.clip(RoundedCornerShape(7.dp))
                .background(if (set.unloadedPractice) colors.gym.copy(alpha = .15f) else colors.surfaceElevated)
                .toggleable(value = set.unloadedPractice, role = Role.Checkbox) { selected ->
                    showError = set.completed
                    onChanged { it.copy(unloadedPractice = selected) }
                }.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
    if (error != null && (showError || set.completed)) {
        Text(
            text = if (set.completed) "Recorded set excluded from totals. " + error else error,
            style = MaterialTheme.typography.bodySmall,
            color = colors.expense,
        )
    }
}

@Composable
private fun CompleteToggle(completed: Boolean, onClick: () -> Unit) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(shape)
            .background(
                if (completed) colors.gym.copy(alpha = 0.22f) else colors.surfaceElevated,
            )
            .border(
                width = 1.dp,
                color = if (completed) colors.gym.copy(alpha = 0.6f) else colors.hairline,
                shape = shape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Checkbox,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = if (completed) "Mark set not done" else "Mark set done",
            tint = if (completed) colors.gym else colors.textTertiary.copy(alpha = 0.5f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun RoundIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Int = 36,
    tint: Color = OrbitTheme.colors.textSecondary,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = modifier
            .size(size.dp)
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
            modifier = Modifier.size((size * 0.5f).dp),
        )
    }
}

@Composable
private fun LoggerExercisePicker(
    exercises: List<Exercise>,
    onPick: (Exercise) -> Unit,
    onOpenLibrary: () -> Unit,
) {
    val colors = OrbitTheme.colors
    var query by remember { mutableStateOf("") }
    val filtered = remember(exercises, query) { filterExercises(exercises, query) }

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
                .heightIn(max = 400.dp)
                .verticalScroll(rememberScrollState()),
        ) {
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
            if (filtered.isEmpty()) {
                Text(
                    text = "Nothing matches. Add it to the library first.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        GymLink(text = "Open exercise library", onClick = onOpenLibrary)
    }
}

@Composable
private fun NoSessionNotice(editing: Boolean, onBack: () -> Unit) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = spacing.gutter),
    ) {
        Spacer(Modifier.height(spacing.sm))
        OrbitTopBar(onBack = onBack, title = "Workout")
        Spacer(Modifier.height(spacing.xxl))
        Text(
            text = if (editing) "This workout no longer exists" else "No workout is running",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.sm))
        Text(
            text = if (editing) {
                "It was deleted while this screen was open."
            } else {
                "Start one from the Programs tab or the button on Gym home."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
    }
}
