package com.squid.orbit.feature.money.ui.components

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
import androidx.compose.ui.Alignment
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
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.asChartDay
import com.squid.orbit.feature.money.domain.asCompactMoney
import com.squid.orbit.feature.money.domain.formatCents
import com.squid.orbit.feature.money.domain.asShortDay

/**
 * Net worth over time.
 *
 * A plain line on purpose. Axis labels are real composables rather than canvas
 * text, which keeps them on the app's type ramp and correctly sized for the
 * user's font scale.
 *
 * The line draws itself in once via path trimming, the same technique the Money
 * card motif on the home screen uses — the two are meant to rhyme.
 *
 * Point inspection — tap, scrub, tooltip — comes from `ChartInspector.kt`, shared
 * with the budget chart rather than written twice. Nothing is selected until the
 * user touches the plot.
 */
@Composable
fun BalanceTrendChart(
    points: List<BalancePoint>,
    accent: Color,
    modifier: Modifier = Modifier,
    plotHeight: Int = 156,
    currencyCode: String = DefaultCurrencyCode,
    decimals: Int = 2,
) {
    val colors = OrbitTheme.colors.copy(textTertiary = Color(0xFFB5BBC4), textPrimary = Color.White,
        hairline = Color(0xFF424242), surface = Color(0xFF181818))
    if (points.size < 2) return

    val values = remember(points) { points.map { it.balanceCents } }
    val rawMin = values.min()
    val rawMax = values.max()
    // A flat line should sit in the middle of the plot, not on its floor.
    val pad = ((rawMax - rawMin) * 0.12).toLong().coerceAtLeast(100L)
    val minValue = rawMin - pad
    val maxValue = rawMax + pad
    val span = (maxValue - minValue).coerceAtLeast(1L)

    var started by remember(points.size) { mutableStateOf(false) }
    LaunchedEffect(points.firstOrNull()?.date, points.size) { started = true }
    val progress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(1100, easing = OrbitMotion.Emphasized),
        label = "chartDraw",
    )

    val yLabels = remember(minValue, maxValue) {
        (0..3).map { step ->
            minValue + (span * (3 - step) / 3)
        }
    }
    val xLabelIndices = remember(points.size) {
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
        fun amount(cents: Long) = formatCents(cents, currencyCode, decimals, signed = cents < 0L)
        Text("Current Balance", color = colors.textTertiary, style = MaterialTheme.typography.labelSmall)
        Text(amount(values.last()), color = Color.White,
            style = MaterialTheme.typography.titleLarge)
        Text("High  " + amount(rawMax), color = Color(0xFF58CAFF), style = MaterialTheme.typography.bodySmall)
        Text("Low  " + amount(rawMin), color = AmberLine, style = MaterialTheme.typography.bodySmall)
        Text("Change  " + amount(values.last() - values.first()), style = MaterialTheme.typography.bodySmall,
            color = if (values.last() < values.first()) Color(0xFFFF697C) else Color(0xFF51DCAF))
        Spacer(Modifier.height(14.dp))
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

                    // Dotted guides, one per y label.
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

                    // One formula for value-to-pixel, shared with the marker
                    // and the tooltip so they cannot describe different points.
                    val plotted = chartOffsets(values, minValue, span, w, h)
                    if (plotted.isEmpty()) return@Canvas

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
                        lineTo(w, h)
                        lineTo(0f, h)
                        close()
                    }
                    drawPath(
                        path = area,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                VioletLine.copy(alpha = 0.04f * progress),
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
                    drawCircle(
                        color = accent.copy(alpha = 0.05f * progress),
                        radius = 8.dp.toPx(),
                        center = head,
                    )
                    drawCircle(
                        color = VioletLine,
                        radius = 3.5f.dp.toPx() * progress,
                        center = head,
                    )

                    // Read in the draw phase: scrubbing repaints, it does not
                    // recompose, and no total is recalculated.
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
                        minValue = minValue,
                        span = span,
                        width = plotSize.width.toFloat(),
                        height = plotSize.height.toFloat(),
                    )
                    anchors.getOrNull(selected)?.let { anchor ->
                        val point = points[selected]
                        ChartTooltip(
                            // Straight from the plotted datum — never recomputed.
                            dateText = point.date.asChartDay(spansYears),
                            amountText = amount(point.balanceCents),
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
            xLabelIndices.forEach { index ->
                Text(
                    text = points[index].date.asShortDay(),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }
        }
    }
}

/** Shown in place of the chart before there is anything to plot. */
@Composable
fun FlatChartPlaceholder(
    accent: Color,
    modifier: Modifier = Modifier,
    plotHeight: Int = 120,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(plotHeight.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val dash = PathEffect.dashPathEffect(
                floatArrayOf(2.dp.toPx(), 6.dp.toPx()),
                0f,
            )
            repeat(4) { index ->
                val y = size.height * index / 3f
                drawLine(
                    color = colors.hairline,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dash,
                )
            }
            drawLine(
                color = accent.copy(alpha = 0.35f),
                start = Offset(0f, size.height * 0.62f),
                end = Offset(size.width, size.height * 0.62f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        Text(
            text = "Your balance line starts once you record something",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}
