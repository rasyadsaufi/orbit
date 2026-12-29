package com.squid.orbit.feature.notes.ui.components

import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitBentoTypography
import com.squid.orbit.core.designsystem.theme.LocalOrbitColors
import com.squid.orbit.core.designsystem.theme.OrbitDarkColors
import com.squid.orbit.core.designsystem.theme.OrbitLightColors
import com.squid.orbit.core.designsystem.theme.OrbitTheme

internal val LocalNotesDark = staticCompositionLocalOf { true }
internal val NotesInk = Color(0xFF111111)
internal val NotesLightAccent = Color(0xFFFFD223)
private val NotesTypography = with(OrbitBentoTypography) {
    val face = FontFamily.SansSerif
    copy(
        headlineMedium = headlineMedium.copy(fontFamily = face, fontSize = 36.sp, fontWeight = FontWeight.Black),
        titleMedium = titleMedium.copy(fontFamily = face, fontWeight = FontWeight.ExtraBold),
        titleLarge = titleLarge.copy(fontFamily = face, fontWeight = FontWeight.Black),
        displaySmall = displaySmall.copy(fontFamily = face, fontWeight = FontWeight.Black),
        bodyLarge = bodyLarge.copy(fontFamily = face),
        bodyMedium = bodyMedium.copy(fontFamily = face),
        titleSmall = titleSmall.copy(fontFamily = face, fontWeight = FontWeight.ExtraBold),
    )
}

@Composable
internal fun NotesTheme(content: @Composable () -> Unit) {
    val dark = LocalNotesDark.current
    val background = if (dark) Color(0xFF121212) else Color(0xFFFDF8F2)
    val surface = if (dark) Color(0xFF242424) else Color.White
    val primary = if (dark) Color(0xFFFFD223) else NotesLightAccent
    val text = if (dark) Color(0xFFF5F5F5) else NotesInk
    val secondary = if (dark) Color(0xFFAAAAAA) else Color(0xFF555555)
    val outline = if (dark) Color(0xFF484848) else NotesInk
    val colors = (if (dark) OrbitDarkColors else OrbitLightColors).copy(
        backgroundTop = background, backgroundMid = background, backgroundBottom = background,
        surface = surface, surfaceRaised = surface,
        surfaceElevated = if (dark) Color(0xFF303030) else Color(0xFFFFFFFF),
        hairline = outline, hairlineStrong = outline, seatShade = Color.Transparent,
        textPrimary = text, textSecondary = secondary, textTertiary = secondary,
        notes = if (dark) primary else Color(0xFF181716),
        income = if (dark) Color(0xFF74DC98) else Color(0xFF247443),
        expense = if (dark) Color(0xFFFF8585) else Color(0xFFB83B46),
        ambientStrength = 0f,
    )
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = if (dark) primary else colors.notes,
        onPrimary = if (dark) NotesInk else Color.White,
        primaryContainer = primary, onPrimaryContainer = NotesInk,
        background = background, onBackground = text,
        surface = surface, onSurface = text, surfaceVariant = colors.surfaceElevated,
        surfaceContainer = surface, surfaceContainerHigh = surface, onSurfaceVariant = secondary,
        outline = outline, error = colors.expense,
    )
    CompositionLocalProvider(LocalOrbitColors provides colors, androidx.compose.foundation.LocalIndication provides NoteFill()) {
        MaterialTheme(
            colorScheme = scheme, typography = NotesTypography,
            shapes = MaterialTheme.shapes.copy(
                small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(9.dp),
                large = RoundedCornerShape(10.dp), extraLarge = RoundedCornerShape(10.dp),
            ),
            content = content,
        )
    }
}

@Composable
internal fun NotesBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) = Box(modifier.fillMaxSize().background(OrbitTheme.colors.backgroundBottom), content = content)



@Composable
internal fun notesActionFill(): Color =
    if (OrbitTheme.colors.isDark) Color(0xFFFFD223) else NotesLightAccent

internal val NotesLavender = Color(0xFFE6DEFE)
internal val NotesPdfBlue = Color(0xFFD6E8FF)
internal val NotesBringGreen = Color(0xFFDDF0C2)
internal val NotesReplyYellow = Color(0xFFFFF0BC)
internal val NotesReplyOlive = Color(0xFF353B20)
internal val NotesComposerCream = Color(0xFFFDF8F2)
internal val NotesSilver = Color(0xFFD4D4D4)
