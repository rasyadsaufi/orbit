package com.squid.orbit.feature.gym.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.gym.domain.DayVolume
import java.time.format.TextStyle
import java.util.Locale

internal data class GymTodayColors(
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    val ink: Color,
    val muted: Color,
    val border: Color,
    val accent: Color,
    val strength: Color,
    val volume: Color,
    val fuel: Color,
    val action: Color,
    val freeWorkout: Color,
) {
    val actionInk: Color get() = Color(0xFF171717)
    val chartInk: Color get() = if (dark) accent else Color(0xFF583D64)
}

internal val GymTodayTypography = Typography()

internal fun gymTodayColors(dark: Boolean): GymTodayColors {
    return if (dark) GymTodayColors(
        true, Color(0xFF070D1C), Color(0xFF101D33), Color(0xFFF5F5F5),
        Color(0xFFA4B4CE), Color(0xFF243654), Color(0xFF65E8FF),
        Color(0xFF101D33), Color(0xFF162648), Color(0xFF101D33), Color(0xFF65E8FF), Color(0xFF101D33),
    ) else GymTodayColors(
        false, Color(0xFFFAF7EE), Color.White, Color(0xFF171717),
        Color(0xFF505050), Color(0xFF343434), Color(0xFF583D64),
        Color(0xFFE9C4E7), Color(0xFFFFDF8A), Color(0xFFB4E5F1), Color(0xFFB9A2F4), Color(0xFFB9EBCF),
    )
}

@Composable
internal fun TodayCard(
    colors: GymTodayColors,
    fill: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(19.dp)
    val action = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Column(
        modifier = modifier.clip(shape).background(fill).border(1.dp, colors.border, shape)
            .then(action).padding(14.dp),
    ) { content() }
}

@Composable
internal fun TodayIconButton(
    icon: ImageVector,
    label: String,
    colors: GymTodayColors,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(13.dp)
    IconButton(
        modifier = Modifier.size(48.dp).clip(shape).background(colors.surface)
            .border(1.dp, colors.border, shape),
        enabled = enabled,
        onClick = onClick,
    ) {
        Icon(icon, label, tint = if (enabled) colors.ink else colors.muted.copy(alpha = .48f))
    }
}

@Composable
internal fun TodayLabel(text: String, color: Color) {
    Text(text, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
}

/** Plates and axle give the workout action a distinct silhouette at small sizes. */
@Composable
internal fun BarbellIllustration(ink: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val scale = size.minDimension / 80f
        val center = Offset(size.width * .54f, size.height * .5f)
        drawLine(ink, center.copy(x = center.x - 34 * scale), center.copy(x = center.x + 34 * scale),
            strokeWidth = 3 * scale, cap = StrokeCap.Round)
        for (direction in listOf(-1, 1)) {
            for (plate in 0..2) {
                val height = (44 - plate * 9) * scale
                val x = center.x + direction * (13 + plate * 8) * scale - 3 * scale
                val top = Offset(x, center.y - height / 2f)
                drawRoundRect(ink.copy(alpha = .14f + plate * .13f), top, Size(7 * scale, height),
                    CornerRadius(3 * scale))
                drawRoundRect(ink, top, Size(7 * scale, height), CornerRadius(3 * scale),
                    style = Stroke(1.6f * scale))
            }
            val x = center.x + direction * 32 * scale
            drawLine(ink, Offset(x, center.y - 29 * scale), Offset(x, center.y - 20 * scale), 1.4f * scale)
            drawLine(ink, Offset(x - 4 * scale, center.y - 24.5f * scale),
                Offset(x + 4 * scale, center.y - 24.5f * scale), 1.4f * scale)
        }
    }
}

@Composable
internal fun SetBars(
    days: List<DayVolume>,
    selected: DayVolume?,
    colors: GymTodayColors,
    onSelect: (DayVolume) -> Unit,
) {
    val max = (days.maxOfOrNull { it.completedSets } ?: 0).coerceAtLeast(1)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        days.forEach { day ->
            val date = day.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
            val label = day.date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault())
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button) { onSelect(day) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "$date, ${day.completedSets} working sets"
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Canvas(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 2.dp)) {
                    val rounding = CornerRadius(size.width / 3f)
                    drawRoundRect(colors.ink.copy(alpha = .13f), cornerRadius = rounding)
                    if (day.completedSets > 0) {
                        val height = size.height * day.completedSets / max
                        drawRoundRect(colors.chartInk, Offset(0f, size.height - height),
                            Size(size.width, height), rounding)
                    }
                    if (selected == day) {
                        drawRoundRect(colors.ink, Offset(.5f, .5f),
                            Size(size.width - 1f, size.height - 1f), rounding, style = Stroke(1.dp.toPx()))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(label, style = MaterialTheme.typography.labelSmall, color = colors.ink)
            }
        }
    }
}

@Composable
internal fun EmptyLoadLine(colors: GymTodayColors) {
    Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(7) {
            Box(Modifier.weight(1f).height(2.dp).background(colors.ink.copy(alpha = .26f)))
        }
    }
    Text("No external load", style = MaterialTheme.typography.labelSmall, color = colors.muted)
}

@Composable
internal fun WeeklyLoadLine(days: List<DayVolume>, colors: GymTodayColors) {
    val max = days.maxOfOrNull { it.volumeGramReps } ?: 0
    if (max <= 0 || days.size < 2) return
    Canvas(
        Modifier.fillMaxWidth().height(26.dp).semantics {
            contentDescription = "Daily training load over the selected week"
        },
    ) {
        val inset = 2.dp.toPx()
        val bottom = size.height - inset
        val plotHeight = size.height - 2 * inset
        val points = days.mapIndexed { index, day ->
            Offset(
                x = inset + index * (size.width - 2 * inset) / days.lastIndex,
                y = bottom - plotHeight * (day.volumeGramReps.toDouble() / max).toFloat(),
            )
        }
        val line = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        val area = Path().apply {
            addPath(line)
            lineTo(points.last().x, bottom)
            lineTo(points.first().x, bottom)
            close()
        }
        drawPath(area, colors.chartInk.copy(alpha = .14f))
        drawPath(line, colors.chartInk, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
internal fun FuelRing(progress: Float, colors: GymTodayColors, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 6.dp.toPx()
        val bounds = size.minDimension - stroke
        repeat(16) { index ->
            val fill = (progress * 16 - index).coerceIn(0f, 1f)
            val start = -90f + index * 22.5f
            val position = Offset(stroke / 2, stroke / 2)
            val dimensions = Size(bounds, bounds)
            drawArc(colors.ink.copy(alpha = .19f), start, 14f, false, position, dimensions,
                style = Stroke(stroke, cap = StrokeCap.Round))
            if (fill > 0f) {
                drawArc(colors.chartInk, start, 14f * fill, false, position, dimensions,
                    style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
    }
}

@Composable
internal fun MacroTrack(fraction: Float, colors: GymTodayColors) {
    val shape = RoundedCornerShape(4.dp)
    Box(Modifier.fillMaxWidth().height(4.dp).clip(shape).background(colors.ink.copy(alpha = .16f))) {
        if (fraction > 0f) Box(Modifier.fillMaxWidth(fraction.coerceAtMost(1f))
            .height(4.dp).background(colors.chartInk))
    }
}
