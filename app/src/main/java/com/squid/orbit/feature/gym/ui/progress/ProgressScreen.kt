package com.squid.orbit.feature.gym.ui.progress

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.HorizontalDivider
import com.squid.orbit.feature.gym.ui.home.gymTodayColors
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
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.domain.FreeWorkoutLabel
import com.squid.orbit.feature.gym.domain.SessionDetail
import com.squid.orbit.feature.gym.domain.formatVolume
import com.squid.orbit.feature.gym.domain.suffix
import com.squid.orbit.feature.gym.domain.formatVolumeCompact
import com.squid.orbit.feature.gym.domain.gymHeadline
import com.squid.orbit.feature.gym.domain.personalRecords
import com.squid.orbit.feature.gym.domain.programFrequency
import com.squid.orbit.feature.gym.domain.recentWeeks
import com.squid.orbit.feature.gym.domain.weekLabel
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.GymEmptyState
import com.squid.orbit.feature.gym.ui.components.GymGhostButton
import com.squid.orbit.feature.gym.ui.components.GymPill
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymStat
import com.squid.orbit.feature.gym.ui.components.RecordRow
import com.squid.orbit.feature.gym.ui.components.WorkoutRow
import com.squid.orbit.feature.gym.ui.components.countLabel
import java.time.LocalDate

/**
 * The Progress tab: what you did (History) and what it adds up to (Statistics).
 *
 * Two views of one dataset rather than two screens, because they answer the same
 * question at different resolutions and splitting them across the tab bar would
 * make "how has this month gone" a two-tap question.
 */
private enum class ProgressView(val label: String) {
    History("History"),
    Statistics("Statistics"),
    Runs("Runs"),
}

@Composable
fun ProgressScreen(
    viewModel: GymViewModel,
    onOpenWorkout: (Long) -> Unit,
    onLogPastWorkout: () -> Unit,
    onOpenExerciseProgress: (String) -> Unit,
    tools: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    var view by remember { mutableStateOf(ProgressView.History) }
    var programFilter by remember { mutableStateOf<String?>(null) }

    val history = state.history
    val unit = state.settings.unit

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = spacing.gutter)
            .padding(top = spacing.xxl, bottom = 120.dp),
    ) {
        GymScreenTitle(
            text = "Progress",
            supporting = if (view == ProgressView.Runs) {
                "Saved routes, pace and splits"
            } else if (history.isEmpty()) {
                "No strength or training sessions yet"
            } else {
                countLabel(history.size, "workout", "workouts") + " so far"
            },
            modifier = Modifier.entrance(0),
            trailing = tools,
        )

        Spacer(Modifier.height(spacing.xl))
        if (view != ProgressView.Runs) {
            com.squid.orbit.feature.gym.ui.home.ProgressHunter(state)
            Spacer(Modifier.height(spacing.md))
        }
        SegmentedTabs(
            options = ProgressView.entries,
            labelOf = { it.label },
            selected = view,
            onSelect = { view = it },
            modifier = Modifier.entrance(1),
        )

        Spacer(Modifier.height(spacing.xl))
        when (view) {
            ProgressView.Runs -> com.squid.orbit.feature.gym.ui.home.Jogging(historyFirst = true)
            ProgressView.History -> HistoryView(
                history = history,
                unit = unit,
                programFilter = programFilter,
                onFilterChange = { programFilter = it },
                onOpenWorkout = onOpenWorkout,
                onLogPastWorkout = onLogPastWorkout,
            )

            ProgressView.Statistics -> StatisticsView(
                sessions = state.sessions,
                firstDayOfWeek = state.settings.firstDayOfWeek,
                unit = unit,
                onOpenExerciseProgress = onOpenExerciseProgress,
            )
        }
    }
}

// ------------------------------------------------------------------ history

@Composable
private fun HistoryView(
    history: List<SessionDetail>,
    unit: WeightUnit,
    programFilter: String?,
    onFilterChange: (String?) -> Unit,
    onOpenWorkout: (Long) -> Unit,
    onLogPastWorkout: () -> Unit,
) {
    val spacing = OrbitTheme.spacing

    /*
     * Filtering by the session's *name snapshot* rather than by program id, so a
     * program that has since been deleted still groups its workouts together
     * instead of collapsing them into one anonymous bucket.
     */
    val programNames = remember(history) {
        history.map { it.session.programName.ifBlank { FreeWorkoutLabel } }
            .distinct()
            .sorted()
    }
    val filtered = remember(history, programFilter) {
        if (programFilter == null) {
            history
        } else {
            history.filter {
                it.session.programName.ifBlank { FreeWorkoutLabel } == programFilter
            }
        }
    }

    if (programNames.size > 1) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GymPill(
                label = "All programs",
                selected = programFilter == null,
                onClick = { onFilterChange(null) },
            )
            programNames.forEach { name ->
                GymPill(
                    label = name,
                    selected = programFilter == name,
                    onClick = { onFilterChange(if (programFilter == name) null else name) },
                )
            }
        }
        Spacer(Modifier.height(spacing.lg))
    }

    GymGhostButton(
        text = "Log a past workout",
        onClick = onLogPastWorkout,
        modifier = Modifier.fillMaxWidth(),
    )

    Spacer(Modifier.height(spacing.xl))

    if (filtered.isEmpty()) {
        GymEmptyState(
            icon = Icons.Rounded.History,
            title = if (history.isEmpty()) "No workouts yet" else "Nothing under that filter",
            message = if (history.isEmpty()) {
                "Finish a session and it lands here with its volume, its sets and how " +
                    "long it took."
            } else {
                "No session was recorded under that program."
            },
        )
        return
    }

    Column {
        filtered.forEach { detail ->
            WorkoutRow(
                detail = detail,
                unit = unit,
                onClick = { onOpenWorkout(detail.id) },
                explicitVolumeUnit = true,
            )
            HorizontalDivider(color = OrbitTheme.colors.hairline.copy(alpha = .35f))
        }
    }
}

// --------------------------------------------------------------- statistics

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatisticsView(
    sessions: List<SessionDetail>,
    firstDayOfWeek: Int,
    unit: WeightUnit,
    onOpenExerciseProgress: (String) -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val today = remember { LocalDate.now() }

    val headline = remember(sessions, firstDayOfWeek, today) {
        gymHeadline(sessions, firstDayOfWeek, today)
    }
    val weeks = remember(sessions, firstDayOfWeek, today) {
        recentWeeks(sessions, weeks = 8, firstDayOfWeek = firstDayOfWeek, today = today)
    }
    val frequency = remember(sessions, today) { programFrequency(sessions, 28, today) }
    val records = remember(sessions) { personalRecords(sessions) }

    if (headline.sessionsAllTime == 0) {
        GymEmptyState(
            icon = Icons.Rounded.Insights,
            title = "Nothing to measure yet",
            message = "Statistics appear once there is a finished workout to count. " +
                "Everything here is recomputed from your log — nothing is stored.",
        )
        return
    }

    TrainingSurface(
        modifier = Modifier.fillMaxWidth(),
        fill = gymTodayColors(colors.isDark).strength,
        padding = PaddingValues(14.dp),
    ) {
        Column {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GymStat(
                    label = "This week",
                    value = (formatVolume(headline.volumeThisWeekGramReps, unit, withUnit = false) + " " + unit.suffix() + " × reps"),
                    tint = colors.gym,
                )
                GymStat(label = "Sessions", value = headline.sessionsThisWeek.toString())
            }
            Spacer(Modifier.height(spacing.lg))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GymStat(label = "All time", value = headline.sessionsAllTime.toString())
                GymStat(label = "Sets", value = headline.setsAllTime.toString())
                GymStat(
                    label = "Streak",
                    value = if (headline.currentStreakWeeks == 0) {
                        "—"
                    } else {
                        countLabel(headline.currentStreakWeeks, "week", "weeks")
                    },
                )
            }
        }
    }

    // ------------------------------------------------------- volume by week

    Spacer(Modifier.height(spacing.xxl))
    GymSectionLabel(text = "8-week volume · " + unit.suffix() + " × reps")
    Spacer(Modifier.height(spacing.md))

    val peak = weeks.maxOfOrNull { it.totalGramReps } ?: 0L
    TrainingSurface(
        modifier = Modifier.fillMaxWidth(),
        padding = PaddingValues(18.dp),
    ) {
        Column {
            if (peak == 0L) Text("No external load in this period.", color = colors.textSecondary)
            else weeks.forEach { week ->
                val fraction = if (peak <= 0L) {
                    0f
                } else {
                    (week.totalGramReps.toFloat() / peak).coerceIn(0f, 1f)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = weekLabel(week.window, today),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                        modifier = Modifier.width(92.dp),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(10.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceElevated.copy(alpha = 0.6f)),
                    ) {
                        if (fraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction)
                                    .height(10.dp)
                                    .clip(CircleShape)
                                    .background(colors.gym.copy(alpha = 0.8f)),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = formatVolumeCompact(week.totalGramReps, unit),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        modifier = Modifier.width(48.dp),
                    )
                }
            }
        }
    }

    // ---------------------------------------------------- program frequency

    Spacer(Modifier.height(spacing.xxl))
    GymSectionLabel(text = "Program frequency · last 28 days")
    Spacer(Modifier.height(spacing.md))

    if (frequency.isEmpty()) {
        Text(
            text = "No sessions in the last 28 days.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textTertiary,
        )
    } else {
        TrainingSurface(
            modifier = Modifier.fillMaxWidth(),
            padding = PaddingValues(18.dp),
        ) {
            Column {
                frequency.forEach { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                            )
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceElevated.copy(alpha = 0.6f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(entry.share)
                                        .height(6.dp)
                                        .clip(CircleShape)
                                        .background(colors.gym.copy(alpha = 0.8f)),
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = countLabel(entry.sessionCount, "session", "sessions"),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------- records

    Spacer(Modifier.height(spacing.xxl))
    GymSectionLabel(text = "Personal records")
    Spacer(Modifier.height(spacing.sm))

    if (records.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Complete working sets to see records for each exercise.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textTertiary,
            )
        }
    } else {
        Column {
            records.forEach { record ->
                RecordRow(
                    record = record,
                    unit = unit,
                    onClick = { onOpenExerciseProgress(record.key) },
                )
                HorizontalDivider(color = colors.hairline.copy(alpha = .35f))
            }
        }
        Spacer(Modifier.height(spacing.md))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.EmojiEvents,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Records count completed working sets only — warm-ups are excluded.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }
}

/** Two-option segmented control. Selection is a soft accent capsule, not a fill. */
@Composable
private fun <T> SegmentedTabs(
    options: List<T>,
    labelOf: (T) -> String,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .padding(4.dp),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) colors.gym.copy(alpha = 0.16f) else colors.surfaceElevated,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(option) },
                    )
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labelOf(option),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) colors.gym else colors.textSecondary,
                )
            }
        }
    }
}
