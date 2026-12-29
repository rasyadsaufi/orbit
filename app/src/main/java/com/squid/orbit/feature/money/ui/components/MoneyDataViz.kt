package com.squid.orbit.feature.money.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/**
 * Small data visualisations shared across Money.
 *
 * These started in the Accounts package and moved here the moment Budgets needed
 * the same donut and the same stat tile — a feature importing from a sibling
 * feature is the smell that says a component has outgrown its home.
 */

/**
 * Incoming against outgoing for a period, as one proportional bar.
 *
 * A bar rather than two numbers because the *ratio* is the point: whether the
 * month took more than it gave is readable at a glance, before reading a digit.
 */
@Composable
fun FlowBar(
    incomingCents: Long,
    outgoingCents: Long,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val total = (incomingCents + outgoingCents).coerceAtLeast(1L)
    val incomingShare = incomingCents.toFloat() / total.toFloat()

    val animated by animateFloatAsState(
        targetValue = incomingShare,
        animationSpec = tween(700, easing = OrbitMotion.Emphasized),
        label = "flowBar",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(14.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated),
    ) {
        if (animated > 0.001f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animated)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(colors.income),
            )
        }
        if (animated < 0.999f) {
            Spacer(Modifier.width(if (animated > 0.001f) 3.dp else 0.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(colors.expense),
            )
        }
    }
}

/**
 * Category distribution.
 *
 * A donut rather than a pie: the hole carries the total, which is the number
 * people actually want, and the ring reads as proportion without inviting anyone
 * to compare wedge areas. Segments are separated by a small gap so neighbouring
 * hues never blur into each other on a dark surface.
 */
@Composable
fun CategoryDonut(
    segments: List<Pair<Color, Float>>,
    centerLabel: String,
    centerValue: String,
    modifier: Modifier = Modifier,
    diameter: Int = 168,
) {
    val colors = OrbitTheme.colors

    var started by remember(segments.size, centerValue) { mutableStateOf(false) }
    LaunchedEffect(segments.size, centerValue) { started = true }
    val progress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(850, easing = OrbitMotion.Emphasized),
        label = "donut",
    )

    Box(
        modifier = modifier.size(diameter.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = size.minDimension * 0.15f
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            val topLeft = Offset(inset, inset)

            drawArc(
                color = colors.surfaceElevated,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke),
            )

            // 2° of breathing room between segments.
            val gap = if (segments.size > 1) 2f else 0f
            var angle = -90f
            segments.forEach { (color, fraction) ->
                val sweep = (fraction * 360f - gap).coerceAtLeast(0f) * progress
                if (sweep > 0f) {
                    drawArc(
                        color = color,
                        startAngle = angle,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Butt),
                    )
                }
                angle += fraction * 360f
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = centerLabel.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = centerValue,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
        }
    }
}

/** A labelled figure. Used in rows of two or three in the account header area. */
@Composable
fun StatTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
    supporting: String? = null,
) {
    val colors = OrbitTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = valueColor,
        )
        if (supporting != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = supporting,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }
}
