package com.squid.orbit.core.designsystem.motif

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import kotlinx.coroutines.delay

/**
 * Motifs are the decorative, data-free graphics that give each module its own
 * visual language. They are abstractions of what a module will eventually show —
 * never stand-ins for real values, and never labelled with numbers.
 */

@Composable
private fun rememberMotifProgress(delayMs: Long, durationMs: Int): Float {
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(delayMs)
        started = true
    }
    val progress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(durationMillis = durationMs, easing = OrbitMotion.Emphasized),
        label = "motif",
    )
    return progress
}

/**
 * Money: an abstract cash-flow line that draws itself in once, sitting on three
 * hairline guides. Deliberately unlabelled.
 */
@Composable
fun SparklineMotif(
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val progress = rememberMotifProgress(delayMs = 240, durationMs = 1000)

    Canvas(modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val w = size.width
        val h = size.height
        val hairline = 1.dp.toPx()

        listOf(0.28f, 0.58f, 0.88f).forEach { fraction ->
            drawLine(
                color = colors.hairline,
                start = Offset(0f, h * fraction),
                end = Offset(w, h * fraction),
                strokeWidth = hairline,
            )
        }

        val points = listOf(
            0.00f to 0.78f,
            0.15f to 0.64f,
            0.29f to 0.71f,
            0.44f to 0.44f,
            0.58f to 0.52f,
            0.73f to 0.26f,
            0.87f to 0.33f,
            1.00f to 0.10f,
        ).map { (x, y) -> Offset(x * w, y * h) }

        val line = smoothPathThrough(points)

        // Soft wash beneath the line. Kept low so the stroke — not the fill — is
        // what the eye lands on against graphite.
        val area = Path().apply {
            addPath(line)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(
            path = area,
            brush = Brush.verticalGradient(
                colors = listOf(accent.copy(alpha = 0.22f * progress), Color.Transparent),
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
                color = accent,
                style = Stroke(
                    width = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }

        val head = points.last()
        drawCircle(color = accent.copy(alpha = 0.20f * progress), radius = 7.dp.toPx(), center = head)
        drawCircle(color = accent, radius = 3.dp.toPx() * progress, center = head)
    }
}

/**
 * Gym: a progress ring that sweeps open once. The gap is intentional — an
 * unfinished ring reads as "in progress" without claiming a value.
 */
@Composable
fun RingMotif(
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val progress = rememberMotifProgress(delayMs = 300, durationMs = 1100)

    Canvas(modifier) {
        if (size.minDimension <= 0f) return@Canvas
        val stroke = 5.dp.toPx()
        val diameter = size.minDimension
        val topLeft = Offset(
            x = (size.width - diameter) / 2f + stroke / 2f,
            y = (size.height - diameter) / 2f + stroke / 2f,
        )
        val arcSize = Size(diameter - stroke, diameter - stroke)

        // The unfilled track needs to be readable on graphite without competing
        // with the accent arc, so it uses the stronger hairline.
        drawArc(
            color = colors.hairlineStrong,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )

        drawArc(
            color = accent,
            startAngle = -96f,
            sweepAngle = 244f * progress,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )

        // Inner tick ring, one step quieter.
        val innerInset = stroke * 2.6f
        drawArc(
            color = accent.copy(alpha = 0.34f),
            startAngle = -96f,
            sweepAngle = 132f * progress,
            useCenter = false,
            topLeft = Offset(topLeft.x + innerInset, topLeft.y + innerInset),
            size = Size(
                (arcSize.width - innerInset * 2f).coerceAtLeast(0f),
                (arcSize.height - innerInset * 2f).coerceAtLeast(0f),
            ),
            style = Stroke(width = stroke * 0.5f, cap = StrokeCap.Round),
        )
    }
}

/**
 * Notes: stacked sheets with a few text rules on the top sheet. The rules fan in
 * from the left so the stack feels written rather than printed.
 */
@Composable
fun PagesMotif(
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val progress = rememberMotifProgress(delayMs = 280, durationMs = 900)

    Canvas(modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val sheetW = size.width * 0.74f
        val sheetH = size.height * 0.80f
        val corner = CornerRadius(10.dp.toPx(), 10.dp.toPx())
        val baseX = size.width - sheetW
        val baseY = size.height - sheetH

        // Two sheets behind, nudged up-left. Outlines only, so they recede.
        repeat(2) { index ->
            val step = (2 - index).toFloat()
            drawRoundRect(
                color = if (index == 0) colors.hairline else colors.hairlineStrong,
                topLeft = Offset(baseX - step * 9.dp.toPx(), baseY - step * 7.dp.toPx()),
                size = Size(sheetW, sheetH),
                cornerRadius = corner,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        // Front sheet: one tonal step up, then tinted — same recipe as an icon tile.
        drawRoundRect(
            color = colors.surfaceElevated,
            topLeft = Offset(baseX, baseY),
            size = Size(sheetW, sheetH),
            cornerRadius = corner,
        )
        drawRoundRect(
            color = accent.copy(alpha = if (colors.isDark) 0.12f else 0.08f),
            topLeft = Offset(baseX, baseY),
            size = Size(sheetW, sheetH),
            cornerRadius = corner,
        )
        drawRoundRect(
            color = accent.copy(alpha = 0.34f),
            topLeft = Offset(baseX, baseY),
            size = Size(sheetW, sheetH),
            cornerRadius = corner,
            style = Stroke(width = 1.dp.toPx()),
        )

        // Text rules.
        val ruleWidths = listOf(0.62f, 0.78f, 0.44f)
        val ruleHeight = 3.dp.toPx()
        val startX = baseX + sheetW * 0.14f
        ruleWidths.forEachIndexed { index, fraction ->
            val ruleProgress = ((progress - index * 0.16f) / 0.6f).coerceIn(0f, 1f)
            if (ruleProgress <= 0f) return@forEachIndexed
            drawRoundRect(
                color = accent.copy(alpha = if (index == 0) 0.85f else 0.40f),
                topLeft = Offset(startX, baseY + sheetH * (0.26f + index * 0.20f)),
                size = Size(sheetW * fraction * 0.72f * ruleProgress, ruleHeight),
                cornerRadius = CornerRadius(ruleHeight / 2f, ruleHeight / 2f),
            )
        }
    }
}

/** Quadratic smoothing through a set of points — enough curvature to feel drawn. */
private fun smoothPathThrough(points: List<Offset>): Path {
    val path = Path()
    if (points.isEmpty()) return path
    path.moveTo(points.first().x, points.first().y)
    if (points.size == 1) return path

    for (i in 1 until points.size) {
        val previous = points[i - 1]
        val current = points[i]
        val midX = (previous.x + current.x) / 2f
        val midY = (previous.y + current.y) / 2f
        path.quadraticBezierTo(previous.x, previous.y, midX, midY)
    }
    path.lineTo(points.last().x, points.last().y)
    return path
}
