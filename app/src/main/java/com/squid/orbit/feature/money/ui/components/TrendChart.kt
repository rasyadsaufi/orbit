package com.squid.orbit.feature.money.ui.components

import com.squid.orbit.feature.money.ui.components.*
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.TrendMode
import com.squid.orbit.feature.money.domain.TrendPoint
import com.squid.orbit.feature.money.domain.TrendSeries
import com.squid.orbit.feature.money.domain.asCompactMoney
import com.squid.orbit.feature.money.domain.chartX
import com.squid.orbit.feature.money.domain.chartY
import com.squid.orbit.feature.money.domain.formatCents

/**
 * Income against expenses, one line each.
 *
 * The second chart shape in the module, and it shares everything it can with the
 * first: touch handling, the nearest-point rule, the selection marker and the
 * tooltip shell all come from `ChartInspector.kt`, and value-to-pixel goes
 * through the same `chartOffsets`. What is new here is only what genuinely
 * differs — two series sharing one scale, and a tooltip that reports both.
 *
 * Both lines are measured from **zero**, not from their own minimum: these are
 * totals, and a total's distance from nothing is the thing worth seeing.
 */
@Composable
fun TrendChart(
    series: TrendSeries,
    mode: TrendMode,
    incomeColor: Color,
    expenseColor: Color,
    decimals: Int,
    modifier: Modifier = Modifier,
    plotHeight: Int = 172,
) {
    val colors = OrbitTheme.colors.copy(textTertiary = Color(0xFFB5BBC4), textPrimary = Color.White,
        hairline = Color(0xFF424242), surface = Color(0xFF181818))
    val points = series.points
    if (points.size < 2) return

    val peak = series.peakFor(mode)
    // Headroom so the tallest point is not pinned to the ceiling, and a floor so a
    // period of pure zeroes still produces a sane scale rather than dividing by 0.
    val ceiling = ((peak * 1.12).toLong()).coerceAtLeast(100L)

    val incomeValues = remember(points, mode) {
        if (mode.showsIncome) points.map { it.incomeCents } else emptyList()
    }
    val expenseValues = remember(points, mode) {
        if (mode.showsExpenses) points.map { it.expenseCents } else emptyList()
    }

    var started by remember(series, mode) { mutableStateOf(false) }
    LaunchedEffect(series, mode) { started = true }
    val progress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(900, easing = OrbitMotion.Emphasized),
        label = "trendDraw",
    )

    val inspection = rememberChartInspection(points.size)
    val haptics = LocalHapticFeedback.current
    val markerReveal = rememberMarkerReveal(inspection.hasSelection)
    var plotSize by remember { mutableStateOf(IntSize.Zero) }

    val yLabels = remember(ceiling) { (0..3).map { step -> ceiling * (3 - step) / 3 } }
    val xLabelIndices = remember(points.size) {
        listOf(0, points.size / 2, points.size - 1).distinct()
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
                        text = value.asCompactMoney(series.currencyCode),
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

                    val incomePlot = chartOffsets(incomeValues, 0L, ceiling, w, h)
                    val expensePlot = chartOffsets(expenseValues, 0L, ceiling, w, h)

                    drawSeries(incomePlot, VioletLine, progress)
                    drawSeries(expensePlot, AmberLine, progress)

                    // The guide is drawn once; each visible series then gets its
                    // own dot, so Both mode marks the same bucket on both lines.
                    val selected = inspection.selectedIndex
                    val reveal = markerReveal.value
                    val guideX = incomePlot.getOrNull(selected)?.x
                        ?: expensePlot.getOrNull(selected)?.x
                    if (guideX != null && reveal > 0.01f) {
                        drawLine(
                            color = colors.textPrimary.copy(alpha = 0.30f * reveal),
                            start = Offset(guideX, 0f),
                            end = Offset(guideX, h),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(3.dp.toPx(), 5.dp.toPx()),
                                0f,
                            ),
                        )
                    }
                    incomePlot.getOrNull(selected)?.let {
                        drawSeriesMarker(it, VioletLine, colors.surface, reveal)
                    }
                    expensePlot.getOrNull(selected)?.let {
                        drawSeriesMarker(it, AmberLine, colors.surface, reveal)
                    }
                }

                val selected = inspection.selectedIndex
                val point = points.getOrNull(selected)
                if (inspection.hasSelection && point != null && plotSize.width > 0) {
                    // Anchored to the higher of the two visible values, so the
                    // label clears both dots in Both mode. Same arithmetic the
                    // lines use, from `ChartMath`.
                    val anchorValue = maxOf(
                        if (mode.showsIncome) point.incomeCents else 0L,
                        if (mode.showsExpenses) point.expenseCents else 0L,
                    )
                    TrendTooltip(
                        point = point,
                        mode = mode,
                        incomeColor = VioletLine,
                        expenseColor = AmberLine,
                        currencyCode = series.currencyCode,
                        decimals = decimals,
                        anchor = Offset(
                            x = chartX(selected, points.size, plotSize.width.toFloat()),
                            y = chartY(anchorValue, 0L, ceiling, plotSize.height.toFloat()),
                        ),
                        plotSize = plotSize,
                    )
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
            xLabelIndices.forEach { index ->
                Text(
                    text = points[index].label,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }
        }
    }
}

/** A filled area under a soft line, drawn in once by path trimming. */
private fun DrawScope.drawSeries(plotted: List<Offset>, tint: Color, progress: Float) {
    if (plotted.size < 2) return

    val line = Path().apply {
        moveTo(plotted.first().x, plotted.first().y)
        for (i in 1 until plotted.size) {
            val prev = plotted[i - 1]
            val cur = plotted[i]
            val midX = (prev.x + cur.x) / 2f
            val midY = (prev.y + cur.y) / 2f
            quadraticBezierTo(prev.x, prev.y, midX, midY)
        }
        lineTo(plotted.last().x, plotted.last().y)
    }

    val area = Path().apply {
        addPath(line)
        lineTo(size.width, size.height)
        lineTo(0f, size.height)
        close()
    }
    drawPath(
        path = area,
        brush = Brush.verticalGradient(
            colors = listOf(tint.copy(alpha = 0.16f * progress), Color.Transparent),
            startY = 0f,
            endY = size.height,
        ),
    )

    if (progress > 0.01f) {
        val measure = PathMeasure().apply { setPath(line, false) }
        val drawn = Path()
        measure.getSegment(0f, measure.length * progress, drawn, true)
        drawPath(
            path = drawn,
            color = tint,
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

/** The dot on one series at the selected bucket. */
private fun DrawScope.drawSeriesMarker(
    position: Offset,
    tint: Color,
    coreColor: Color,
    reveal: Float,
) {
    if (reveal <= 0.01f) return
    drawCircle(tint.copy(alpha = 0.18f * reveal), 10.dp.toPx() * reveal, position)
    drawCircle(coreColor, 4.5f.dp.toPx() * reveal, position)
    drawCircle(
        color = tint,
        radius = 4.5f.dp.toPx() * reveal,
        center = position,
        style = Stroke(width = 2.dp.toPx()),
    )
}

/**
 * The period and whichever figures are on screen.
 *
 * Values come straight from the plotted [TrendPoint] — the same object the lines
 * were drawn from — so the label and the line cannot report different numbers.
 */
@Composable
private fun BoxScope.TrendTooltip(
    point: TrendPoint,
    mode: TrendMode,
    incomeColor: Color,
    expenseColor: Color,
    currencyCode: String,
    decimals: Int,
    anchor: Offset,
    plotSize: IntSize,
) {
    val colors = OrbitTheme.colors
    val accent = if (mode == TrendMode.Expenses) expenseColor else incomeColor

    ChartTooltipBox(accent = accent, anchor = anchor, plotSize = plotSize) {
        Text(
            text = point.label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(4.dp))
        if (mode.showsIncome) {
            TooltipSeriesRow(
                label = "Income",
                amountText = formatCents(point.incomeCents, currencyCode, decimals),
                tint = incomeColor,
            )
        }
        if (mode.showsIncome && mode.showsExpenses) {
            Spacer(Modifier.height(2.dp))
        }
        if (mode.showsExpenses) {
            TooltipSeriesRow(
                label = "Expenses",
                amountText = formatCents(point.expenseCents, currencyCode, decimals),
                tint = expenseColor,
            )
        }
    }
}

/** Which line is which. Collapses to the one series when only one is shown. */
@Composable
fun TrendLegend(
    mode: TrendMode,
    incomeColor: Color,
    expenseColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mode.showsIncome) LegendDot(label = "Income", tint = VioletLine)
        if (mode.showsExpenses) LegendDot(label = "Expenses", tint = AmberLine)
    }
}

@Composable
private fun LegendDot(label: String, tint: Color) {
    val colors = OrbitTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(tint),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
    }
}
