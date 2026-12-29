package com.squid.orbit.feature.gym.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.squid.orbit.core.designsystem.component.OrbitSurface
import com.squid.orbit.core.designsystem.theme.LocalOrbitColors
import com.squid.orbit.core.designsystem.theme.OrbitDarkColors
import com.squid.orbit.core.designsystem.theme.OrbitLightColors
import com.squid.orbit.core.designsystem.theme.OrbitSystemBars
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.ui.home.GymTodayTypography
import com.squid.orbit.feature.gym.ui.home.gymTodayColors

internal val LocalTrainingBento = staticCompositionLocalOf { false }

@Composable
internal fun TrainingBento(dark: Boolean, compactTitle: Boolean = false, content: @Composable () -> Unit) {
    val palette = gymTodayColors(dark)
    val base = if (dark) OrbitDarkColors else OrbitLightColors
    val colors = base.copy(
        backgroundTop = palette.background,
        backgroundMid = palette.background,
        backgroundBottom = palette.background,
        surface = palette.surface,
        surfaceRaised = palette.surface,
        surfaceElevated = if (dark) Color(0xFF192B47) else Color(0xFFF5F1E7),
        surfacePressed = palette.ink.copy(alpha = .10f),
        hairline = palette.border,
        hairlineStrong = palette.border,
        textPrimary = palette.ink,
        textSecondary = palette.muted,
        textTertiary = palette.muted,
        gym = palette.chartInk,
        expense = if (dark) Color(0xFFFF969C) else Color(0xFF982D3E),
        ambientStrength = 0f,
    )
    val scheme = if (dark) darkColorScheme() else lightColorScheme()
    OrbitSystemBars(lightBackground = !dark)
    CompositionLocalProvider(LocalOrbitColors provides colors, LocalTrainingBento provides true) {
        MaterialTheme(
            colorScheme = scheme.copy(
                primary = palette.chartInk,
                onPrimary = if (dark) Color.Black else Color.White,
                background = palette.background,
                onBackground = palette.ink,
                surface = palette.surface,
                onSurface = palette.ink,
                surfaceVariant = colors.surfaceElevated,
                onSurfaceVariant = palette.muted,
                outline = palette.border,
                error = colors.expense,
            ),
            typography = if (compactTitle) GymTodayTypography.copy(
                displaySmall = GymTodayTypography.displaySmall.copy(fontSize = 29.sp, lineHeight = 34.sp),
            ) else GymTodayTypography,
            shapes = Shapes(large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(20.dp)),
        ) {
            Box(Modifier.fillMaxSize().background(palette.background)) { content() }
        }
    }
}

@Composable
internal fun TrainingSurface(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape = MaterialTheme.shapes.large,
    accent: Color? = null,
    padding: PaddingValues = PaddingValues(OrbitTheme.spacing.cardPadding),
    fill: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    if (!LocalTrainingBento.current) {
        OrbitSurface(modifier, onClick, shape, accent, padding, content = content)
        return
    }
    val colors = OrbitTheme.colors
    Box(
        modifier.clip(shape).then(if(fill == null && colors.isDark)
            Modifier.background(androidx.compose.ui.graphics.Brush.linearGradient(
                listOf(Color(0xff111f38),Color(0xff0b1325))))
            else Modifier.background(fill ?: colors.surface)).border(1.dp, colors.hairline, shape)
            .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
            .padding(padding),
        content = content,
    )
}
