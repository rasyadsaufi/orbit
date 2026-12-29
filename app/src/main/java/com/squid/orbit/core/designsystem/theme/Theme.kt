package com.squid.orbit.core.designsystem.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

val LocalOrbitColors = staticCompositionLocalOf { OrbitDarkColors }

private fun materialSchemeFrom(colors: OrbitColors) = if (colors.isDark) {
    darkColorScheme(
        primary = colors.money,
        onPrimary = Color.Black,
        background = colors.backgroundBottom,
        onBackground = colors.textPrimary,
        surface = colors.surface,
        onSurface = colors.textPrimary,
        surfaceVariant = colors.surfaceElevated,
        onSurfaceVariant = colors.textSecondary,
        outline = colors.hairlineStrong,
        outlineVariant = colors.hairline,
    )
} else {
    lightColorScheme(
        primary = colors.money,
        onPrimary = Color.White,
        background = colors.backgroundBottom,
        onBackground = colors.textPrimary,
        surface = colors.surface,
        onSurface = colors.textPrimary,
        surfaceVariant = colors.surfaceElevated,
        onSurfaceVariant = colors.textSecondary,
        outline = colors.hairlineStrong,
        outlineVariant = colors.hairline,
    )
}

/**
 * Root theme.
 *
 * Orbit is **dark-first**: [darkTheme] defaults to `true` rather than following the
 * system setting, so the app keeps its identity on a phone that is in light mode.
 * The light palette is still defined and can be switched on by passing `false` —
 * that is how the light preview works. To follow the system again, change this
 * default to `isSystemInDarkTheme()`.
 *
 * Dynamic colour is intentionally not used: the three module accents need to stay
 * stable across devices.
 */
@Composable
fun OrbitTheme(
    darkTheme: Boolean = true,
    manageSystemBars: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) OrbitDarkColors else OrbitLightColors

    if (manageSystemBars) OrbitSystemBars(lightBackground = !darkTheme)

    CompositionLocalProvider(
        LocalOrbitColors provides colors,
        LocalOrbitSpacing provides OrbitSpacing(),
    ) {
        MaterialTheme(
            colorScheme = materialSchemeFrom(colors),
            typography = OrbitTypography,
            shapes = OrbitShapes,
            content = content,
        )
    }
}

@Composable
internal fun OrbitSystemBars(lightBackground: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val window = (view.context as Activity).window
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightBackground
            isAppearanceLightNavigationBars = lightBackground
        }
    }
}

/** Entry point for Orbit's own design tokens: `OrbitTheme.colors`, `OrbitTheme.spacing`. */
object OrbitTheme {
    val colors: OrbitColors
        @Composable @ReadOnlyComposable get() = LocalOrbitColors.current

    val spacing: OrbitSpacing
        @Composable @ReadOnlyComposable get() = LocalOrbitSpacing.current
}
