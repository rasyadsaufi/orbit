package com.squid.orbit.feature.money.ui.budgets

import com.squid.orbit.feature.money.ui.components.*
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.BalancePoint
import com.squid.orbit.feature.money.ui.components.ChartTooltip
import com.squid.orbit.feature.money.ui.components.chartDismissOnTap
import com.squid.orbit.feature.money.ui.components.chartInspection
import com.squid.orbit.feature.money.ui.components.chartOffsets
import com.squid.orbit.feature.money.ui.components.drawInspectionMarker
import com.squid.orbit.feature.money.ui.components.rememberChartInspection
import com.squid.orbit.feature.money.ui.components.rememberMarkerReveal
import com.squid.orbit.feature.money.domain.asChartDay
import com.squid.orbit.feature.money.domain.asCompactMoney
import com.squid.orbit.feature.money.domain.formatCents
import com.squid.orbit.feature.money.domain.asShortDay
import java.time.LocalDate

/**
 * Cumulative budget progress against its goal.
 *
 * Three things share one plot, and each answers a different question:
 *
 * - the **filled line** is how much has accumulated so far,
 * - the **dotted horizontal rule** is the limit or target,
 * - the **dotted vertical rule** is today.
 *
 * Read together they say whether the line will reach the rule before the day
 * marker runs out of chart. That is the whole reason to draw it cumulatively
 * rather than as daily bars.
 *
 * Built on Canvas like the rest of Money's charts — axis labels are real
 * composables so they stay on the type ramp and respect font scale.
 */
@Composable
fun BudgetProgressChart(
    points: List<BalancePoint>,
    goalCents: Long,
    accent: Color,
    currencyCode: String,
    today: LocalDate,
    modifier: Modifier = Modifier,
    plotHeight: Int = 170,
    decimals: Int = 2,
) {
    val colors = OrbitTheme.colors.copy(textTertiary = Color(0xFFB5BBC4), textPrimary = Color.White,
        hairline = Color(0xFF424242), surface = Color(0xFF181818))
    if (points.size < 2) return

    val values = remember(points) { points.map { it.balanceCents } }
    val peak = points.maxOf { it.balanceCents }
    // The goal stays on screen even when barely started, so the gap is visible.
    val ceiling = maxOf(peak, goalCents).coerceAtLeast(1L)
    val headroom = (ceiling * 1.08).toLong().coerceAtLeast(1L)

    var started by remember(points.size, points.lastOrNull()?.balanceCents) { mutableStateOf(false) }
    LaunchedEffect(points.size, points.lastOrNull()?.balanceCents) { started = true }
    val progress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(1000, easing = OrbitMotion.Emphasized),
        label = "budgetChart",
    )

    val yLabels = remember(headroom) { (0..3).map { step -> headroom * (3 - step) / 3 } }
    val xIndices = remember(points.size) {
        listOf(0, points.size / 3, points.size * 2 / 3, points.size - 1).distinct()
    }

    val inspection = rememberChartInspection(points.size)
    val haptics = LocalHapticFeedback.current
    val markerReveal = rememberMarkerReveal(inspection.hasSelection)
    var plotSize by remember { mutableStateOf(IntSize.Zero) }
    val spansYears = remember(points) {
        points.first().date.year != points.last().date.year
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .linePanel()
            .chartDismissOnTap(inspection),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .width(64.dp)
                    .height(plotHeight.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                yLabels.forEach { value ->
                    Text(
                        text = value.asCompactMoney(currencyCode),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(plotHeight.dp)
                    .onSizeChanged { plotSize = it }
                    .chartInspection(inspection, haptics),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (size.width <= 0f || size.height <= 0f) return@Canvas
                    val w = size.width
                    val h = size.height
                    val dash = PathEffect.dashPathEffect(
                        floatArrayOf(2.dp.toPx(), 6.dp.toPx()),
                        0f,
                    )

                    repeat(4) { index ->
                        val y = h * index / 3f
                        drawLine(
                            color = colors.hairline,
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = dash,
                        )
                    }

                    fun yFor(cents: Long) = h - (cents.toFloat() / headroom.toFloat()) * h

                    // The goal line.
                    if (goalCents > 0L) {
                        drawLine(
                            color = accent.copy(alpha = 0.55f),
                            start = Offset(0f, yFor(goalCents)),
                            end = Offset(w, yFor(goalCents)),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = dash,
                        )
                    }

                    // Today, when it falls inside the window.
                    val first = points.first().date
                    val last = points.last().date
                    if (!today.isBefore(first) && !today.isAfter(last)) {
                        val span = (last.toEpochDay() - first.toEpochDay()).coerceAtLeast(1L)
                        val ratio = (today.toEpochDay() - first.toEpochDay()).toFloat() / span.toFloat()
                        drawLine(
                            color = colors.textPrimary.copy(alpha = 0.35f),
                            start = Offset(w * ratio, 0f),
                            end = Offset(w * ratio, h),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = dash,
                        )
                    }

                    // One formula for value-to-pixel, shared with the marker and
                    // the tooltip so they cannot describe different points.
                    val plotted = chartOffsets(values, 0L, headroom, w, h)
                    if (plotted.isEmpty()) return@Canvas

                    // A cumulative total is a step function; straight segments
                    // are honest about that where a spline would invent curves.
                    val line = Path().apply {
                        moveTo(plotted.first().x, plotted.first().y)
                        plotted.drop(1).forEach { lineTo(it.x, it.y) }
                    }

                    val area = Path().apply {
                        addPath(line)
                        lineTo(w, h)
                        lineTo(0f, h)
                        close()
                    }
                    drawPath(
                        path = area,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                accent.copy(alpha = 0.05f * progress),
                                Color.Transparent,
                            ),
                            startY = 0f,
                            endY = h,
                        ),
                    )

                    if (progress > 0.01f) {
                        val measure = PathMeasure().apply { setPath(line, false) }
                        val drawn = Path()
                        measure.getSegment(0f, measure.length * progress, drawn, true)
                        drawPath(
                            path = drawn,
                            color = VioletLine,
                            style = Stroke(
                                width = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }

                    val head = plotted.last()
                    drawCircle(accent.copy(alpha = 0.20f * progress), 8.dp.toPx(), head)
                    drawCircle(VioletLine, 3.5f.dp.toPx() * progress, head)

                    // Read in the draw phase: scrubbing repaints, it does not
                    // recompose, and no budget total is recalculated.
                    val selected = inspection.selectedIndex
                    if (selected in plotted.indices) {
                        drawInspectionMarker(
                            position = plotted[selected],
                            accent = VioletLine,
                            guideColor = colors.textPrimary,
                            coreColor = colors.surface,
                            reveal = markerReveal.value,
                        )
                    }
                }

                val selected = inspection.selectedIndex
                if (inspection.hasSelection && plotSize.width > 0) {
                    val anchors = chartOffsets(
                        values = values,
                        minValue = 0L,
                        span = headroom,
                        width = plotSize.width.toFloat(),
                        height = plotSize.height.toFloat(),
                    )
                    anchors.getOrNull(selected)?.let { anchor ->
                        val point = points[selected]
                        ChartTooltip(
                            // Straight from the plotted datum — never recomputed.
                            dateText = point.date.asChartDay(spansYears),
                            amountText = formatCents(point.balanceCents, currencyCode, decimals),
                            accent = VioletLine,
                            anchor = anchor,
                            plotSize = plotSize,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 72.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            xIndices.forEach { index ->
                Text(
                    text = points[index].date.asShortDay(),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }
        }
    }
}
