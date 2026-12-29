package com.squid.orbit.feature.gym.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.domain.chartX
import com.squid.orbit.feature.gym.domain.chartY
import com.squid.orbit.feature.gym.domain.nearestChartIndex

/**
 * A single-series line chart with tap-to-inspect.
 *
 * Deliberately small: one series, no axes, no grid. The read-out lives under the
 * plot rather than floating over it, so it can never cover the point it is
 * describing — the same reasoning as the weekly volume chart.
 *
 * Selection is handled by [nearestChartIndex], which gives each point half a step
 * either side of itself, so the first and last points are reachable without
 * hitting an exact pixel. Nothing is selected until the chart is touched, and
 * touching the selected point again clears it.
 */
@Composable
fun ProgressLineChart(
    values: List<Float>,
    labelFor: (Int) -> String,
    modifier: Modifier = Modifier,
    accent: Color = OrbitTheme.colors.gym,
    height: Int = 150,
) {
    val colors = OrbitTheme.colors
    var selected by remember(values.size) { mutableIntStateOf(-1) }

    if (values.isEmpty()) return

    val min = values.min()
    val max = values.max()

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceElevated.copy(alpha = 0.35f))
                .padding(horizontal = 10.dp, vertical = 12.dp)
                .pointerInput(values.size) {
                    detectTapGestures { offset ->
                        val index = nearestChartIndex(offset.x, size.width.toFloat(), values.size)
                        selected = if (index == selected) -1 else index
                    }
                }
                .pointerInput(values.size) {
                    detectHorizontalDragGestures { change, _ ->
                        selected = nearestChartIndex(
                            change.position.x,
                            size.width.toFloat(),
                            values.size,
                        )
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val width = size.width
                val plotHeight = size.height
                val points = values.mapIndexed { index, value ->
                    Offset(
                        x = chartX(index, width, values.size),
                        y = chartY(value, min, max, plotHeight),
                    )
                }

                if (points.size == 1) {
                    drawCircle(color = accent, radius = 5.dp.toPx(), center = points.first())
                    return@Canvas
                }

                val line = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                val fill = Path().apply {
                    addPath(line)
                    lineTo(points.last().x, plotHeight)
                    lineTo(points.first().x, plotHeight)
                    close()
                }

                drawPath(
                    path = fill,
                    brush = Brush.verticalGradient(
                        colors = listOf(accent.copy(alpha = 0.20f), Color.Transparent),
                    ),
                )
                drawPath(path = line, color = accent, style = Stroke(width = 2.dp.toPx()))

                points.forEach { point ->
                    drawCircle(color = accent, radius = 2.5.dp.toPx(), center = point)
                }

                if (selected in points.indices) {
                    val marker = points[selected]
                    drawLine(
                        color = accent.copy(alpha = 0.35f),
                        start = Offset(marker.x, 0f),
                        end = Offset(marker.x, plotHeight),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawCircle(color = accent, radius = 5.dp.toPx(), center = marker)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (selected in values.indices) {
                    labelFor(selected)
                } else {
                    "Tap the chart for a session"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (selected in values.indices) {
                    colors.textSecondary
                } else {
                    colors.textTertiary
                },
            )
        }
    }
}
