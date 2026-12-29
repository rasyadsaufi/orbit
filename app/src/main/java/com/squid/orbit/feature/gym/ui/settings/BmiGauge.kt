package com.squid.orbit.feature.gym.ui.settings

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.domain.BmiBand
import com.squid.orbit.feature.gym.domain.BmiGaugeMax
import com.squid.orbit.feature.gym.domain.BmiGaugeMin
import com.squid.orbit.feature.gym.domain.BodyMetrics
import com.squid.orbit.feature.gym.domain.bmiGaugeFraction
import com.squid.orbit.feature.gym.domain.formatBmi
import com.squid.orbit.feature.gym.domain.label
import com.squid.orbit.feature.gym.domain.range
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * A semi-circular BMI gauge, in Orbit's own language.
 *
 * ## What it is not
 *
 * Not the clip-art dial: no rainbow, no black plastic needle, no `EXTREMELY
 * OBESE` in red capitals. That graphic works by alarming you, and an app you open
 * after training should not do that. This is the same *function* — four bands,
 * one indicator — drawn as a thin arc in the module's own palette, with a single
 * restrained label underneath.
 *
 * ## The colours
 *
 * Deliberately low-contrast and close together: the healthy band takes the Gym
 * accent, the two adjacent bands a muted neutral, and the far band a soft amber
 * that is a *hue* change rather than a warning. The point is to show where a
 * number sits, not to grade the person holding the phone.
 *
 * ## The indicator
 *
 * A slim marker on the arc plus a dot, animated with a critically-damped spring
 * so a changed weight glides rather than snaps — and never overshoots and wobbles
 * back, which on a health figure reads as the app being unsure.
 *
 * ## When there is nothing to show
 *
 * The arc renders in a flat neutral and no indicator is drawn at all. There is no
 * zero position, because [BodyMetrics.bmi] is null rather than 0.0 — the gauge
 * physically cannot point at "BMI 0".
 */
@Composable
fun BmiGauge(
    metrics: BodyMetrics,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val bmi = metrics.bmi

    val target = bmi?.let { bmiGaugeFraction(it) } ?: 0f
    val fraction by animateFloatAsState(
        targetValue = target,
        // Critically damped: it settles, it does not bounce.
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "bmiNeedle",
    )

    val bandColours = mapOf(
        BmiBand.UNDERWEIGHT to colors.textTertiary.copy(alpha = 0.55f),
        BmiBand.HEALTHY to colors.gym,
        BmiBand.OVERWEIGHT to colors.textSecondary.copy(alpha = 0.7f),
        BmiBand.OBESITY to Color(0xFFD9A05B),
    )
    val inactive = colors.hairlineStrong

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // A half-disc plus room for the figure that sits inside it.
                .aspectRatio(2.1f),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(160.dp)) {
                val stroke = 14.dp.toPx()
                val radius = min(size.width / 2f, size.height) - stroke
                val centre = Offset(size.width / 2f, size.height)
                val arcSize = Size(radius * 2f, radius * 2f)
                val topLeft = Offset(centre.x - radius, centre.y - radius)

                // The track, always drawn, so an empty gauge still reads as a gauge.
                drawArc(
                    color = inactive.copy(alpha = 0.5f),
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )

                if (metrics.isComplete) {
                    BmiBand.entries.forEach { band ->
                        val span = band.range()
                        val from = gaugeFractionOf(span.start)
                        val to = gaugeFractionOf(span.endInclusive)
                        // A hair of inset between bands so the boundaries read.
                        val startAngle = 180f + from * 180f + 1f
                        val sweep = ((to - from) * 180f - 2f).coerceAtLeast(2f)
                        drawArc(
                            color = bandColours.getValue(band),
                            startAngle = startAngle,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Butt),
                        )
                    }

                    // The indicator: a slim spoke across the band, and a dot on it.
                    val angle = Math.PI * (1f + fraction)
                    val cosA = cos(angle).toFloat()
                    val sinA = sin(angle).toFloat()
                    val inner = radius - stroke * 0.85f
                    val outer = radius + stroke * 0.25f
                    drawLine(
                        color = colors.textPrimary,
                        start = Offset(centre.x + cosA * inner, centre.y + sinA * inner),
                        end = Offset(centre.x + cosA * outer, centre.y + sinA * outer),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = colors.textPrimary,
                        radius = 5.dp.toPx(),
                        center = Offset(centre.x + cosA * radius, centre.y + sinA * radius),
                    )
                }
            }

            // The number lives inside the arc, which is the whole point of a
            // half-disc: the reading and its scale occupy the same place.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(bottom = 6.dp),
            ) {
                Text(
                    text = "BMI",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = bmi?.let { formatBmi(it) } ?: "—",
                    style = MaterialTheme.typography.displaySmall,
                    color = if (bmi == null) colors.textTertiary else colors.textPrimary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = metrics.band?.label() ?: "Not enough to calculate",
                    style = MaterialTheme.typography.bodySmall,
                    color = metrics.band?.let { bandColours.getValue(it) } ?: colors.textTertiary,
                    textAlign = TextAlign.Center,
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = BmiGaugeMin.toInt().toString(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
            Text(
                text = BmiGaugeMax.toInt().toString(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
        }

        if (metrics.isComplete) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BmiBand.entries.forEach { band ->
                    LegendChip(
                        label = band.label(),
                        colour = bandColours.getValue(band),
                        active = metrics.band == band,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun LegendChip(
    label: String,
    colour: Color,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(MaterialTheme.shapes.small)
                .background(colour.copy(alpha = if (active) 1f else 0.35f)),
        )
        Spacer(Modifier.height(5.dp))
        Text(
            // "Healthy range" is two words wide in a quarter of a phone, so the
            // legend uses the first word and the caption above carries the rest.
            text = label.substringBefore(' '),
            style = MaterialTheme.typography.labelSmall,
            color = if (active) colors.textSecondary else colors.textTertiary,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/** Same mapping as `bmiGaugeFraction`, for the band edges the arc is drawn from. */
private fun gaugeFractionOf(bmi: Double): Float =
    (((bmi - BmiGaugeMin) / (BmiGaugeMax - BmiGaugeMin)).toFloat()).coerceIn(0f, 1f)
