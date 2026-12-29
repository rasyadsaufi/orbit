package com.squid.orbit.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/**
 * The module icon container: tinted dark glass rather than a coloured chip.
 *
 * It is built the same way as [OrbitSurface], one rung further up the ladder — the
 * base is `surfaceElevated`, so the tile is visibly lighter than the card it sits
 * on even before any colour is added. On top of that goes a low-opacity accent
 * fill, a soft highlight from the top-left, and an outline that is brightest at the
 * top. The icon itself is the only fully saturated thing in the tile.
 *
 * Corner radius scales with the tile so a large tile on a placeholder screen keeps
 * the same squircle feel as the small one on a card.
 */
@Composable
fun OrbitIconTile(
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    contentDescription: String? = null,
) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(size * 0.36f)

    val fillAlpha = if (colors.isDark) 0.16f else 0.12f
    val highlightAlpha = if (colors.isDark) 0.18f else 0.10f
    val rimAlpha = if (colors.isDark) 0.42f else 0.24f
    val rimFadeAlpha = if (colors.isDark) 0.14f else 0.12f

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(color = colors.surfaceElevated)
            .drawBehind {
                drawRect(color = accent.copy(alpha = fillAlpha))

                val radius = this.size.maxDimension
                val center = Offset(0f, 0f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = highlightAlpha), Color.Transparent),
                        center = center,
                        radius = radius,
                    ),
                    radius = radius,
                    center = center,
                )
            }
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = rimAlpha),
                        accent.copy(alpha = rimFadeAlpha),
                    ),
                ),
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = accent,
            modifier = Modifier.size(size * 0.48f),
        )
    }
}
