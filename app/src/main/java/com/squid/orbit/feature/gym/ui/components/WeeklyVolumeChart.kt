package com.squid.orbit.feature.gym.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.domain.DayVolume
import com.squid.orbit.feature.gym.domain.WeekVolume
import com.squid.orbit.feature.gym.domain.dayInitial
import com.squid.orbit.feature.gym.domain.formatShortDay
import com.squid.orbit.feature.gym.domain.formatVolume
import java.time.LocalDate

/**
 * Seven bars, one week.
 *
 * ## The week is the user's week
 *
 * Every date here comes from [WeekVolume], which is built from local dates
 * starting on the day chosen in Gym Settings. Nothing in this file computes a
 * date, so the label and the bars cannot drift apart, and the chart is never a
 * UTC week pretending to be a local one.
 *
 * ## Empty days are drawn
 *
 * A rest day gets a flat track rather than being skipped. A bar chart that omits
 * the days you did nothing is a chart you cannot count across.
 */
@Composable
fun WeeklyVolumeChart(
    week: WeekVolume,
    unit: WeightUnit,
    modifier: Modifier = Modifier,
    selectedDate: LocalDate? = null,
    onSelectDate: (LocalDate?) -> Unit = {},
    today: LocalDate = LocalDate.now(),
    accent: Color = OrbitTheme.colors.gym,
) {
    val colors = OrbitTheme.colors
    val peak = week.peakGramReps

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            week.days.forEach { day ->
                VolumeBar(
                    day = day,
                    peakGramReps = peak,
                    isToday = day.date == today,
                    selected = day.date == selectedDate,
                    accent = accent,
                    onClick = {
                        onSelectDate(if (day.date == selectedDate) null else day.date)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // The read-out sits under the chart rather than floating over it: on a
        // seven-bar week there is no room for a tooltip that does not cover a bar.
        val focus = week.days.firstOrNull { it.date == selectedDate }
        Text(
            text = when {
                focus != null -> buildString {
                    append(formatShortDay(focus.date))
                    append(" · ")
                    append(formatVolume(focus.volumeGramReps, unit))
                    if (focus.completedSets > 0) {
                        append(" · ")
                        append(countLabel(focus.completedSets, "set", "sets"))
                    }
                }

                week.hasWork -> "Tap a day for its detail"
                else -> "Nothing logged this week yet"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (focus != null) colors.textSecondary else colors.textTertiary,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun VolumeBar(
    day: DayVolume,
    peakGramReps: Long,
    isToday: Boolean,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val fraction = if (peakGramReps <= 0L) {
        0f
    } else {
        (day.volumeGramReps.toFloat() / peakGramReps).coerceIn(0f, 1f)
    }
    // A worked day never renders as a hairline: below ~8% the bar stops being
    // legible as "something happened here".
    val floored = if (day.volumeGramReps > 0L) fraction.coerceAtLeast(0.08f) else 0f
    val animated by animateFloatAsState(
        targetValue = floored,
        animationSpec = tween(520),
        label = "volumeBar",
    )
    val shape = RoundedCornerShape(10.dp)

    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceElevated.copy(alpha = 0.55f))
                .then(
                    if (selected) {
                        Modifier.border(1.dp, accent.copy(alpha = 0.55f), shape)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            if (animated > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(animated)
                        .clip(shape)
                        .background(accent.copy(alpha = if (selected) 0.95f else 0.72f)),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = dayInitial(day.date.dayOfWeek),
            style = MaterialTheme.typography.labelSmall,
            color = when {
                selected -> accent
                isToday -> colors.textPrimary
                else -> colors.textTertiary
            },
        )
        Spacer(Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .size(4.dp)
                .clip(CircleShape)
                .background(if (isToday) accent else Color.Transparent),
        )
    }
}

/**
 * `‹ 12–18 May ›` with the week's total underneath.
 *
 * *Next* is disabled on the current week: there is nothing to see in the future,
 * and a button that moves to an empty chart is a button that looks broken.
 */
@Composable
fun WeekStepperHeader(
    title: String,
    subtitle: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    nextEnabled: Boolean = true,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepArrow(
            icon = Icons.Rounded.ChevronLeft,
            description = "Previous week",
            enabled = true,
            onClick = onPrevious,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        StepArrow(
            icon = Icons.Rounded.ChevronRight,
            description = "Next week",
            enabled = nextEnabled,
            onClick = onNext,
        )
    }
}

@Composable
private fun StepArrow(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated.copy(alpha = if (enabled) 1f else 0.4f))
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
            tint = if (enabled) colors.textSecondary else colors.textTertiary.copy(alpha = 0.4f),
            modifier = Modifier.size(20.dp),
        )
    }
}
