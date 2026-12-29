package com.squid.orbit.core.designsystem.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/**
 * The app's canvas: a three-stop graphite wash plus two very soft accent glows
 * that drift slowly.
 *
 * The wash is lit at the top and deepest at the bottom, which gives the whole page
 * a direction of light for the cards to agree with. The third stop exists only to
 * stop the gradient banding on OLED panels, where an 8-bit two-stop ramp across
 * this little luminance range is visible as stripes.
 *
 * Glow opacity is held at 9%/7%. The screen has to still read as *dark* at a
 * glance — the drift should be something you notice only if you stare.
 */
@Composable
fun OrbitBackground(
    modifier: Modifier = Modifier,
    accents: List<Color> = emptyList(),
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = OrbitTheme.colors
    val glowColors = accents.ifEmpty { listOf(colors.money, colors.notes) }

    val transition = rememberInfiniteTransition(label = "ambient")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(OrbitMotion.AmbientDurationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "drift",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to colors.backgroundTop,
                        0.52f to colors.backgroundMid,
                        1f to colors.backgroundBottom,
                    ),
                )

                val strength = colors.ambientStrength
                val primaryGlow = glowColors.first()
                val secondaryGlow = glowColors.getOrElse(1) { primaryGlow }

                glow(
                    color = primaryGlow.copy(alpha = 0.09f * strength),
                    center = Offset(
                        x = size.width * (0.10f + 0.07f * drift),
                        y = size.height * (-0.02f + 0.05f * drift),
                    ),
                    radius = size.minDimension * 1.25f,
                )

                glow(
                    color = secondaryGlow.copy(alpha = 0.07f * strength),
                    center = Offset(
                        x = size.width * (0.96f - 0.09f * drift),
                        y = size.height * (0.88f + 0.05f * drift),
                    ),
                    radius = size.minDimension * 1.10f,
                )
            },
        content = content,
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.glow(
    color: Color,
    center: Offset,
    radius: Float,
) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color, Color.Transparent),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}
