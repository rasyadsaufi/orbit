package com.squid.orbit.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A 4dp-based spacing scale. Feature code should reach for these instead of raw
 * dp values so vertical rhythm stays consistent as modules are added.
 */
@Immutable
data class OrbitSpacing(
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 20.dp,
    val xxl: Dp = 28.dp,
    val xxxl: Dp = 40.dp,
    /** Horizontal page gutter. */
    val gutter: Dp = 20.dp,
    /** Padding inside a card. */
    val cardPadding: Dp = 20.dp,
    /** Widest the content column is allowed to grow on tablets / desktops. */
    val contentMaxWidth: Dp = 560.dp,
)

val LocalOrbitSpacing = staticCompositionLocalOf { OrbitSpacing() }
