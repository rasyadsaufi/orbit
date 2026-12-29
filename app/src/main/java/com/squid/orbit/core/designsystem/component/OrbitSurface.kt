package com.squid.orbit.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/**
 * The single card primitive the whole app is built from.
 *
 * On a dark background a drop shadow does almost nothing, so depth here is built
 * out of light instead — five layers, drawn bottom to top:
 *
 * 1. **Tonal body** — a vertical gradient from `surfaceRaised` down to `surface`.
 *    The card is lighter than the page at its top edge and nearly meets it at the
 *    bottom, which alone is enough to read as "raised".
 * 2. **Accent wash** — the module's colour at ~7% across the upper half, fading
 *    out. This is light *falling on* the surface; the surface itself stays dark.
 * 3. **Corner glow** — a soft radial of the same accent bleeding in from the
 *    top-right, around 12%.
 * 4. **Seat shade** — a dark gradient across the bottom, so the card sits into the
 *    page rather than hovering over it. This replaces the drop shadow.
 * 5. **Edge light** — a 1dp outline whose top edge carries the accent at ~45% and
 *    decays to a neutral hairline by mid-card, like a lit rim.
 *
 * Press feedback is a damped spring scale plus a barely-there highlight.
 * Pass `onClick = null` for a static surface.
 */
@Composable
fun OrbitSurface(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    accent: Color? = null,
    padding: PaddingValues = PaddingValues(OrbitTheme.spacing.cardPadding),
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = OrbitTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val interactive = onClick != null

    val scale by animateFloatAsState(
        targetValue = if (pressed && interactive) OrbitMotion.PressedScale else 1f,
        animationSpec = OrbitMotion.PressSpring,
        label = "pressScale",
    )
    val pressHighlight by animateFloatAsState(
        targetValue = if (pressed && interactive) 1f else 0f,
        animationSpec = tween(durationMillis = 140, easing = OrbitMotion.Standard),
        label = "pressHighlight",
    )

    // How hard the accent is allowed to hit the surface. Restrained on purpose:
    // these are the numbers to turn down first if anything looks glowy.
    val washAlpha = if (colors.isDark) 0.070f else 0.045f
    val glowAlpha = if (colors.isDark) 0.12f else 0.07f
    val rimAlpha = if (colors.isDark) 0.45f else 0.22f
    val rimFadeAlpha = if (colors.isDark) 0.14f else 0.08f

    val edgeLight = if (accent != null) {
        Brush.verticalGradient(
            0f to accent.copy(alpha = rimAlpha),
            0.16f to accent.copy(alpha = rimFadeAlpha),
            0.55f to colors.hairline,
            1f to colors.hairline,
        )
    } else {
        Brush.verticalGradient(
            0f to colors.hairlineStrong,
            0.5f to colors.hairline,
            1f to colors.hairline,
        )
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    listOf(colors.surfaceRaised, colors.surface),
                ),
            )
            .drawBehind {
                if (accent != null) {
                    // 2 — accent wash over the upper half
                    val washHeight = size.height * 0.55f
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(accent.copy(alpha = washAlpha), Color.Transparent),
                            startY = 0f,
                            endY = washHeight,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(size.width, washHeight),
                    )

                    // 3 — corner glow
                    val radius = size.maxDimension * 0.85f
                    val center = Offset(size.width * 0.96f, -size.height * 0.12f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = glowAlpha), Color.Transparent),
                            center = center,
                            radius = radius,
                        ),
                        radius = radius,
                        center = center,
                    )
                }

                // 4 — seat shade along the bottom, standing in for a drop shadow
                val shadeTop = size.height * 0.6f
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, colors.seatShade),
                        startY = shadeTop,
                        endY = size.height,
                    ),
                    topLeft = Offset(0f, shadeTop),
                    size = Size(size.width, size.height - shadeTop),
                )

                if (pressHighlight > 0f) {
                    drawRect(
                        color = colors.surfacePressed.copy(
                            alpha = colors.surfacePressed.alpha * pressHighlight,
                        ),
                    )
                }
            }
            // 5 — edge light
            .border(width = 1.dp, brush = edgeLight, shape = shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(padding),
        contentAlignment = contentAlignment,
        content = content,
    )
}
