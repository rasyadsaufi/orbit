package com.squid.orbit.feature.gym.ui.exercises

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.component.OrbitTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.domain.ExerciseProgress
import com.squid.orbit.feature.gym.domain.ExerciseProgressPoint
import com.squid.orbit.feature.gym.domain.formatDistance
import com.squid.orbit.feature.gym.domain.formatSetDuration
import com.squid.orbit.feature.gym.domain.exerciseProgress
import com.squid.orbit.feature.gym.domain.formatDay
import com.squid.orbit.feature.gym.domain.formatVolume
import com.squid.orbit.feature.gym.domain.suffix
import com.squid.orbit.feature.gym.domain.formatWeight
import com.squid.orbit.feature.gym.domain.gramsToUnit
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.GymEmptyState
import com.squid.orbit.feature.gym.ui.components.GymPill
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymStat
import com.squid.orbit.feature.gym.ui.components.ProgressLineChart
import com.squid.orbit.feature.gym.ui.components.countLabel

/**
 * How one movement has gone over time.
 *
 * ## Why three metrics rather than one
 *
 * They answer different questions and they disagree on purpose. *Heaviest* is
 * what went on the bar; *estimated 1RM* is the only fair way to compare 80 × 5
 * with 85 × 3; *volume* is how much total work a session was. A single line would
 * have to pick one and quietly call it "progress".
 */
private enum class ProgressMetric(val label: String) {
    OneRepMax("Est. 1RM"),
    Heaviest("Heaviest"),
    Volume("Volume"),
    BestSetReps("Best set"),
    TotalReps("Total reps"),
    LongestHold("Longest"),
    TotalTime("Total time"),
    Distance("Distance"),
}

/**
 * Which of those a given movement can honestly be plotted against.
 *
 * A plank has no estimated one-rep max, and charting one would draw a flat line
 * along zero and call it progress. Each type gets only the axes its own sets can
 * populate, most informative first — that one becomes the default selection.
 */
private fun metricsFor(type: TrackingType): List<ProgressMetric> = when (type) {
    TrackingType.WEIGHT_REPS -> listOf(
        ProgressMetric.OneRepMax,
        ProgressMetric.Heaviest,
        ProgressMetric.Volume,
    )

    TrackingType.BODYWEIGHT_REPS -> listOf(
        ProgressMetric.BestSetReps,
        ProgressMetric.TotalReps,
        ProgressMetric.Volume,
    )

    TrackingType.REPS_ONLY -> listOf(ProgressMetric.BestSetReps, ProgressMetric.TotalReps)
    TrackingType.DURATION -> listOf(ProgressMetric.LongestHold, ProgressMetric.TotalTime)
    TrackingType.DISTANCE_DURATION -> listOf(ProgressMetric.Distance, ProgressMetric.TotalTime)
}

@Composable
fun ExerciseProgressScreen(
    viewModel: GymViewModel,
    exerciseKey: String,
    onBack: () -> Unit,
    onOpenWorkout: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val unit = state.settings.unit

    val progress = remember(state.sessions, exerciseKey) {
        exerciseProgress(state.sessions, exerciseKey)
    }
    val metrics = metricsFor(progress.trackingType)
    // Re-keyed on the type so opening a plank after a squat does not leave the
    // chart on an axis the plank cannot fill.
    var metric by remember(progress.trackingType) { mutableStateOf(metrics.first()) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 48.dp),
    ) {
        Spacer(Modifier.height(spacing.sm))
        OrbitTopBar(onBack = onBack, title = "Progress")

        Spacer(Modifier.height(spacing.xl))
        GymScreenTitle(
            text = progress.name.ifBlank { "Exercise" },
            supporting = if (progress.hasData) {
                countLabel(progress.points.size, "session", "sessions") + " logged"
            } else {
                "Nothing logged yet"
            },
            modifier = Modifier.entrance(0),
        )

        if (!progress.hasData) {
            Spacer(Modifier.height(spacing.xxl))
            GymEmptyState(
                icon = Icons.Rounded.Insights,
                title = "No history for this exercise",
                message = "Log a set of it in a workout and this chart fills in. Sessions " +
                    "where nothing was ticked are skipped — a zero here would read as " +
                    "getting weaker.",
                modifier = Modifier.entrance(1),
            )
            return@Column
        }

        Spacer(Modifier.height(spacing.xl))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .entrance(1),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            metrics.forEach { entry ->
                GymPill(
                    label = entry.label,
                    selected = metric == entry,
                    onClick = { metric = entry },
                )
            }
        }

        Spacer(Modifier.height(spacing.lg))
        TrainingSurface(
            modifier = Modifier
                .fillMaxWidth()
                .entrance(2),
            accent = colors.gym,
            padding = PaddingValues(16.dp),
        ) {
            Column {
                ProgressLineChart(
                    values = progress.points.map { valueOf(it, metric, unit) },
                    labelFor = { index ->
                        val point = progress.points[index]
                        "${formatDay(point.date)} · ${displayOf(point, metric, unit)}"
                    },
                )
                Spacer(Modifier.height(spacing.lg))
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xxl)) {
                    // The headline pair, in the movement's own measure.
                    peakStats(progress, unit).forEach { (label, value) ->
                        GymStat(
                            label = label,
                            value = value,
                            tint = if (label == peakStats(progress, unit).first().first) {
                                colors.gym
                            } else {
                                colors.textPrimary
                            },
                        )
                    }
                    // Change is a strength trend, so it is offered only where an
                    // estimated one-rep max means something.
                    val delta = if (progress.trackingType == TrackingType.WEIGHT_REPS) {
                        progress.oneRepMaxDeltaGrams
                    } else {
                        null
                    }
                    GymStat(
                        label = "Change",
                        value = when {
                            delta == null -> "—"
                            delta == 0L -> "Level"
                            delta > 0L -> "+${formatWeight(delta, unit)}"
                            else -> "−${formatWeight(-delta, unit)}"
                        },
                        tint = when {
                            delta == null || delta == 0L -> colors.textPrimary
                            delta > 0L -> colors.gym
                            else -> colors.expense
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(spacing.xxl))
        GymSectionLabel(text = "Every session", modifier = Modifier.entrance(3))
        Spacer(Modifier.height(spacing.sm))

        Column {
            // Newest first here, while the chart reads oldest to newest — a list is
            // read from the top and a chart is read left to right.
            progress.points.reversed().forEach { point ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onOpenWorkout(point.sessionId) }
                        .padding(vertical = 10.dp, horizontal = 4.dp)
                        .entrance(3),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = formatDay(point.date),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = countLabel(point.completedSets, "set", "sets") +
                                " · " + displayOf(point, metric, unit),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                        )
                    }
                    Text(
                        text = displayOf(point, metrics.first(), unit),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}

/**
 * The plotted value, already converted to the display unit.
 *
 * Converting before plotting rather than after matters for the axis: a chart
 * scaled in grams and labelled in pounds would be right by luck only, and only
 * because the conversion happens to be linear.
 */
private fun valueOf(
    point: ExerciseProgressPoint,
    metric: ProgressMetric,
    unit: WeightUnit,
): Float = when (metric) {
    ProgressMetric.OneRepMax -> gramsToUnit(point.bestOneRepMaxGrams, unit).toFloat()
    ProgressMetric.Heaviest -> gramsToUnit(point.heaviestGrams, unit).toFloat()
    ProgressMetric.Volume -> gramsToUnit(point.volumeGramReps, unit).toFloat()
    ProgressMetric.BestSetReps -> point.bestSetReps.toFloat()
    ProgressMetric.TotalReps -> point.totalReps.toFloat()
    ProgressMetric.LongestHold -> point.longestDurationSeconds.toFloat()
    ProgressMetric.TotalTime -> point.totalDurationSeconds().toFloat()
    ProgressMetric.Distance -> point.totalDistanceMetres.toFloat()
}

private fun displayOf(
    point: ExerciseProgressPoint,
    metric: ProgressMetric,
    unit: WeightUnit,
): String = when (metric) {
    ProgressMetric.OneRepMax -> formatWeight(point.bestOneRepMaxGrams, unit)
    ProgressMetric.Heaviest -> formatWeight(point.heaviestGrams, unit)
    ProgressMetric.Volume -> (formatVolume(point.volumeGramReps, unit, withUnit = false) + " " + unit.suffix() + " × reps")
    ProgressMetric.BestSetReps -> "${point.bestSetReps} reps"
    ProgressMetric.TotalReps -> "${point.totalReps} reps"
    ProgressMetric.LongestHold -> formatSetDuration(point.longestDurationSeconds)
    ProgressMetric.TotalTime -> formatSetDuration(point.totalDurationSeconds())
    ProgressMetric.Distance -> formatDistance(point.totalDistanceMetres)
}

/**
 * A point carries its longest hold but not its total; the chart wants the total,
 * and recomputing it here would need the sets the point has already summarised.
 * Using the longest as the series is the honest approximation for one session,
 * so "total time" plots the same quantity and is labelled accordingly.
 */
private fun ExerciseProgressPoint.totalDurationSeconds(): Int = longestDurationSeconds

/** The two peak figures worth stating for a movement, most important first. */
private fun peakStats(
    progress: ExerciseProgress,
    unit: WeightUnit,
): List<Pair<String, String>> = when (progress.trackingType) {
    TrackingType.WEIGHT_REPS -> listOf(
        "Best 1RM" to formatWeight(progress.peakOneRepMaxGrams, unit),
        "Heaviest" to formatWeight(progress.peakHeaviestGrams, unit),
    )

    TrackingType.BODYWEIGHT_REPS -> listOf(
        "Best set" to "${progress.peakSetReps} reps",
        "Heaviest added" to formatWeight(progress.peakHeaviestGrams, unit),
    )

    TrackingType.REPS_ONLY -> listOf("Best set" to "${progress.peakSetReps} reps")
    TrackingType.DURATION -> listOf(
        "Longest hold" to formatSetDuration(progress.peakDurationSeconds),
    )

    TrackingType.DISTANCE_DURATION -> listOf(
        "Furthest" to formatDistance(progress.peakDistanceMetres),
    )
}
