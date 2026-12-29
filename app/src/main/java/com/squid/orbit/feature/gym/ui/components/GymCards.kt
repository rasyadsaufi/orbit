package com.squid.orbit.feature.gym.ui.components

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitIconTile
import com.squid.orbit.core.designsystem.component.OrbitSurface
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.Program
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.domain.GymHues
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.domain.PersonalRecord
import com.squid.orbit.feature.gym.domain.personalRecordHeadline
import com.squid.orbit.feature.gym.domain.SessionDetail
import com.squid.orbit.feature.gym.domain.formatDuration
import com.squid.orbit.feature.gym.domain.formatVolume
import com.squid.orbit.feature.gym.domain.formatWhen
import com.squid.orbit.feature.gym.domain.label

/**
 * The repeated rows and cards of the Gym module.
 *
 * Everything here is presentational. Not one of these composables computes a
 * total — every figure arrives already derived from `domain/`, which is what stops
 * the same number being calculated three slightly different ways on three screens.
 */

/** A plan, on Programs and on Gym home. */
@Composable
fun ProgramCard(
    program: Program,
    exerciseCount: Int,
    sessionCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onStart: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val bento = LocalTrainingBento.current
    val accent = if (bento) colors.gym else Color(program.colorArgb)
    val palette = com.squid.orbit.feature.gym.ui.home.gymTodayColors(colors.isDark)

    TrainingSurface(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        accent = accent,
        shape = MaterialTheme.shapes.large,
        padding = PaddingValues(16.dp),
        fill = palette.strength.takeIf { bento },
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OrbitIconTile(
                    icon = Icons.Rounded.FitnessCenter,
                    accent = if (bento && !colors.isDark) Color(program.colorArgb) else accent,
                    size = 42.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = program.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = buildString {
                            append(countLabel(exerciseCount, "exercise", "exercises"))
                            append(" · ")
                            append(
                                if (sessionCount == 0) {
                                    "not trained yet"
                                } else {
                                    countLabel(sessionCount, "session", "sessions")
                                },
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                if (onStart != null) {
                    Spacer(Modifier.width(10.dp))
                    GymGhostButton(text = "Start", onClick = onStart, tint = accent)
                }
            }
            if (program.notes.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = program.notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * One finished workout, as it appears in Recent workouts and in History.
 *
 * The three figures are volume, sets and duration — the only three that answer
 * "what was that session" without opening it. A manually logged session has no
 * honest duration, so it shows a dash rather than a made-up number.
 */
@Composable
fun WorkoutRow(
    detail: SessionDetail,
    unit: WeightUnit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    explicitVolumeUnit: Boolean = false,
) {
    val colors = OrbitTheme.colors
    val accent = colors.gym

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OrbitIconTile(icon = Icons.Rounded.FitnessCenter, accent = accent, size = 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = detail.session.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (detail.session.loggedManually) {
                    Spacer(Modifier.width(8.dp))
                    TinyBadge(text = "Logged", icon = Icons.Rounded.EditNote)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = formatWhen(detail.startedAt),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = buildString {
                    append(formatVolume(detail.volumeGramReps, unit))
                    if (explicitVolumeUnit) append(" × reps")
                    append(" · ")
                    append(countLabel(detail.completedSetCount, "set", "sets"))
                    val duration = detail.durationMillis
                    if (duration != null && duration > 0L) {
                        append(" · ")
                        append(formatDuration(duration))
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** A movement in the library. */
@Composable
fun ExerciseRow(
    exercise: Exercise,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
    supporting: String? = null,
) {
    val colors = OrbitTheme.colors
    val accent = if (LocalTrainingBento.current) colors.gym else Color(GymHues.forName(exercise.name))

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(accent),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = exercise.name,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = supporting
                    ?: "${exercise.muscleGroup.label()} · ${exercise.equipment.label()}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

/** A personal record, on the statistics screen. */
@Composable
fun RecordRow(
    record: PersonalRecord,
    unit: WeightUnit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val accent = Color(GymHues.forName(record.name))

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(accent),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = record.name,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                // The movement's own record — heaviest bar, longest hold, best
                // set — or the set count when it has not set one yet. Never a
                // weight figure for something that is not measured in weight.
                text = personalRecordHeadline(record, unit)
                    ?.let { headline ->
                        if (record.trackingType == TrackingType.WEIGHT_REPS) {
                            "$headline × ${record.heaviestReps}"
                        } else {
                            headline
                        }
                    }
                    ?: countLabel(record.totalSets, "set", "sets"),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Dashed "add" affordance used at the end of a list. */
@Composable
fun AddTile(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = OrbitTheme.colors.gym,
) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(shape)
            .border(1.dp, colors.hairlineStrong, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = colors.textSecondary,
        )
    }
}

/** Small inline marker: "Logged", "Warm-up", "PR". */
@Composable
fun TinyBadge(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tint: Color = OrbitTheme.colors.textTertiary,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(text = text, style = MaterialTheme.typography.labelSmall, color = tint)
    }
}

/** `1 set` / `4 sets` — English plurals in one place rather than nine. */
fun countLabel(count: Int, singular: String, plural: String): String =
    "$count ${if (count == 1) singular else plural}"
