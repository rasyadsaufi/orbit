package com.squid.orbit.feature.gym.ui.session

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import com.squid.orbit.feature.gym.ui.home.gymTodayColors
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
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.gym.ui.components.TrainingSurface
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.domain.exerciseContribution
import com.squid.orbit.feature.gym.domain.formatDuration
import com.squid.orbit.feature.gym.domain.formatVolume
import com.squid.orbit.feature.gym.domain.formatWeight
import com.squid.orbit.feature.gym.domain.formatWhen
import com.squid.orbit.feature.gym.domain.personalRecordHeadline
import com.squid.orbit.feature.gym.domain.recordsSetIn
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.GymButton
import com.squid.orbit.feature.gym.ui.components.GymScreenTitle
import com.squid.orbit.feature.gym.ui.components.GymSectionLabel
import com.squid.orbit.feature.gym.ui.components.GymStat
import com.squid.orbit.feature.gym.ui.components.countLabel

/**
 * What just happened, shown once, immediately after finishing.
 *
 * Everything on it is derived from the session that was saved — nothing is
 * carried across from the logger, so the figures here are the same ones History
 * will show tomorrow.
 *
 * ## The PR badges are real
 *
 * A record is claimed only when the session genuinely beat the rest of the
 * history, compared with itself excluded (`recordsSetIn`). A first-ever session
 * legitimately sets records for everything in it, and that is what it says.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkoutSummaryScreen(
    viewModel: GymViewModel,
    sessionId: Long,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val detail = state.sessionOf(sessionId)
    val unit = state.settings.unit

    // Back from the summary goes where Done goes: the workout is already saved,
    // so there is nothing here to return *to*.
    BackHandler(enabled = true) { onDone() }

    if (detail == null) {
        Box(Modifier.fillMaxSize()) {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = spacing.gutter, vertical = spacing.xxl),
            ) {
                Text(
                    text = "Workout saved",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(spacing.lg))
                GymButton(text = "Done", onClick = onDone, modifier = Modifier.fillMaxWidth())
            }
        }
        return
    }

    val records = remember(state.sessions, detail.id) {
        recordsSetIn(detail, state.sessions)
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = spacing.gutter)
                .padding(top = spacing.xxxl, bottom = 48.dp),
        ) {
            GymScreenTitle(
                text = "Workout complete",
                supporting = "${detail.session.name} · ${formatWhen(detail.startedAt)}",
                modifier = Modifier.entrance(0),
            )

            Spacer(Modifier.height(spacing.xl))
            TrainingSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .entrance(1),
                fill = gymTodayColors(colors.isDark).strength,
                padding = PaddingValues(16.dp),
            ) {
                Column {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        GymStat(
                            label = "Volume",
                            value = formatVolume(detail.volumeGramReps, unit),
                            tint = colors.gym,
                            valueStyle = MaterialTheme.typography.titleLarge,
                        )
                        GymStat(
                            label = "Sets",
                            value = detail.completedSetCount.toString(),
                            valueStyle = MaterialTheme.typography.titleLarge,
                        )
                    }
                    Spacer(Modifier.height(spacing.lg))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        GymStat(
                            label = "Exercises",
                            value = detail.workedExerciseCount.toString(),
                        )
                        GymStat(
                            label = "Reps",
                            value = detail.totalReps.toString(),
                        )
                        GymStat(
                            label = "Length",
                            value = detail.durationMillis
                                ?.takeIf { it > 0L }
                                ?.let { formatDuration(it) }
                                ?: "—",
                        )
                    }
                }
            }

            if (records.isNotEmpty()) {
                Spacer(Modifier.height(spacing.xxl))
                GymSectionLabel(
                    text = countLabel(records.size, "new record", "new records"),
                    modifier = Modifier.entrance(2),
                )
                Spacer(Modifier.height(spacing.md))
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    records.forEach { record ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .entrance(2),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.EmojiEvents,
                                contentDescription = null,
                                tint = colors.gym,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = record.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            val headline = personalRecordHeadline(record, unit)
                            if (headline != null) {
                                Text(
                                    text = if (record.trackingType == TrackingType.WEIGHT_REPS) {
                                        "$headline × ${record.heaviestReps}"
                                    } else {
                                        headline
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.gym,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(spacing.xxl))
            GymSectionLabel(text = "What you did", modifier = Modifier.entrance(3))
            Spacer(Modifier.height(spacing.md))

            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                detail.exercises.forEach { logged ->
                    TrainingSurface(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(12.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = logged.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (logged.isUnworked) {
                                    colors.textTertiary
                                } else {
                                    colors.textPrimary
                                },
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (logged.isUnworked) {
                                    "Not completed"
                                } else {
                                    countLabel(logged.completedSets.size, "set", "sets") +
                                        " · " + (exerciseContribution(logged, unit) ?: "—")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textTertiary,
                            )
                        }
                        if (!logged.isUnworked && logged.heaviestGrams > 0L) {
                            Text(
                                // Only shown where a bar weight exists at all.
                                text = formatWeight(logged.heaviestGrams, unit),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                            )
                        }
                        }
                    }
                }
            }

            Spacer(Modifier.height(spacing.xxxl))
            GymButton(
                text = "Done",
                onClick = onDone,
                modifier = Modifier
                    .fillMaxWidth()
                    .entrance(4),
            )
        }
    }
}
