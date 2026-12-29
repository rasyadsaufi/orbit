package com.squid.orbit.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme

/**
 * Small capsule label. Used for status ("Coming soon") and for the neutral chips
 * that hint at what a module will eventually hold.
 *
 * Neutral pills sit on `surfaceElevated` so they read as raised off the card they
 * are on. Accent pills keep a dark body and take their colour from a low-opacity
 * fill, an outline and the dot — never a saturated background.
 *
 * @param accent when provided, the pill is tinted and shows a leading dot.
 */
@Composable
fun OrbitPill(
    text: String,
    modifier: Modifier = Modifier,
    accent: Color? = null,
) {
    val colors = OrbitTheme.colors

    val background = if (accent != null) {
        accent.copy(alpha = if (colors.isDark) 0.12f else 0.09f)
    } else {
        colors.surfaceElevated
    }
    val outline = if (accent != null) {
        accent.copy(alpha = if (colors.isDark) 0.28f else 0.20f)
    } else {
        colors.hairline
    }

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(background)
            .border(1.dp, outline, CircleShape)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (accent != null) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = accent ?: colors.textSecondary,
        )
    }
}
