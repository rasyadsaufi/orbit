package com.squid.orbit.core.designsystem.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.squid.orbit.core.designsystem.theme.OrbitTypography

// Explicit system faces keep the bento type weights consistent across Android versions.
internal val OrbitBentoTypography = with(OrbitTypography) {
    val face = FontFamily.SansSerif
    copy(
        displayLarge = displayLarge.copy(fontFamily = face),
        headlineMedium = headlineMedium.copy(fontFamily = face),
        titleLarge = titleLarge.copy(fontFamily = face),
        titleMedium = titleMedium.copy(fontFamily = face),
        bodySmall = bodySmall.copy(fontFamily = face),
        labelLarge = labelLarge.copy(fontFamily = face),
        labelMedium = labelMedium.copy(fontFamily = face),
        labelSmall = labelSmall.copy(fontFamily = face),
    )
}

internal data class OrbitThemeTokens(
    val background: Color,
    val surface: Color,
    val text: Color,
    val secondary: Color,
    val outline: Color,
    val shadow: Color,
    val money: Color,
    val gym: Color,
    val notes: Color,
    val ask: Color,
    val isDark: Boolean,
) {
    val accentInk: Color get() = Color(0xFF111111)
    val outlineWidth: Dp get() = if (isDark) 1.dp else 2.dp
    val shadowOffset: Dp get() = 5.dp
    val gap: Dp get() = 14.dp
    val inset: Dp get() = 20.dp
    val radius: Dp get() = 10.dp
}

private val LightBento = OrbitThemeTokens(
    background = Color(0xFFFAF7EE), surface = Color.White, text = Color(0xFF111111),
    secondary = Color(0xFF666666), outline = Color(0xFF111111), shadow = Color(0xFF111111),
    money = Color(0xFFBDE986), gym = Color(0xFFB9A2F4), notes = Color(0xFFFFDA65),
    ask = Color(0xFFFF91B4), isDark = false,
)
private val DarkBento = OrbitThemeTokens(
    background = Color(0xFF121212), surface = Color(0xFF242424), text = Color(0xFFF5F5F5),
    secondary = Color(0xFFAAAAAA), outline = Color(0xFF484848), shadow = Color(0xFF050505),
    money = Color(0xFFD4D4D4), gym = Color(0xFFD4D4D4), notes = Color(0xFFD4D4D4),
    ask = Color(0xFFE8FF47), isDark = true,
)

private val LocalBentoTokens = staticCompositionLocalOf { DarkBento }

internal val orbitBentoTokens: OrbitThemeTokens
    @Composable @ReadOnlyComposable get() = LocalBentoTokens.current

@Composable
internal fun OrbitBentoTheme(dark: Boolean, content: @Composable () -> Unit) {
    val tokens = if (dark) DarkBento else LightBento
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = tokens.ask,
        onPrimary = tokens.accentInk,
        background = tokens.background,
        onBackground = tokens.text,
        surface = tokens.surface,
        onSurface = tokens.text,
        surfaceContainer = tokens.surface,
        onSurfaceVariant = tokens.secondary,
        outline = tokens.outline,
    )
    CompositionLocalProvider(LocalBentoTokens provides tokens) {
        MaterialTheme(colorScheme = scheme, typography = OrbitBentoTypography, content = content)
    }
}

internal fun Modifier.orbitHardShadow(shape: Shape, color: Color, offset: Dp): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val distance = offset.toPx()
    onDrawBehind { translate(left = distance, top = distance) { drawOutline(outline, color) } }
}

@Composable
internal fun OrbitBentoCard(
    fill: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    topInset: Dp = 16.dp,
    tabFill: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = orbitBentoTokens
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val pressOffset by animateDpAsState(if (pressed) 3.dp else 0.dp, tween(110), label = "Bento press")
    val shadow = tokens.shadowOffset
    Box(modifier.padding(end = shadow, bottom = shadow), propagateMinConstraints = true) {
        Column(
            Modifier
                .fillMaxWidth()
                .offset(x = pressOffset, y = pressOffset)
                .orbitHardShadow(shape, tokens.shadow, shadow - pressOffset)
                .clip(shape)
                .background(fill)
                .drawBehind {
                    if (tabFill != null) drawRect(tabFill, size = Size(size.width, 12.dp.toPx()))
                }
                .border(tokens.outlineWidth, tokens.outline, shape)
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
                .defaultMinSize(minHeight = 48.dp)
                .padding(start = 15.dp, top = topInset, end = 15.dp, bottom = 14.dp),
            content = content,
        )
    }
}

@Composable
internal fun OrbitFolderCard(
    fill: Color,
    tab: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val shape = remember(density) {
        val tabHeight = with(density) { 12.dp.toPx() }
        val radius = with(density) { 9.dp.toPx() }
        GenericShape { size, _ ->
            val w = size.width
            val h = size.height
            val r = minOf(radius, w / 8, h / 5)
            val tabEnd = w * 0.46f
            moveTo(0f, r)
            quadraticTo(0f, 0f, r, 0f)
            lineTo(tabEnd - r, 0f)
            quadraticTo(tabEnd, 0f, tabEnd + r / 2, tabHeight / 2)
            quadraticTo(tabEnd + r, tabHeight, tabEnd + r * 2, tabHeight)
            lineTo(w - r, tabHeight)
            quadraticTo(w, tabHeight, w, tabHeight + r)
            lineTo(w, h - r)
            quadraticTo(w, h, w - r, h)
            lineTo(r, h)
            quadraticTo(0f, h, 0f, h - r)
            close()
        }
    }
    OrbitBentoCard(fill, onClick, modifier, shape = shape, topInset = 23.dp, tabFill = tab, content = content)
}

@Composable
internal fun OrbitSectionHeader(label: String, modifier: Modifier = Modifier) {
    Text(
        text = label,
        modifier = modifier,
        color = orbitBentoTokens.text,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.4).sp),
    )
}

@Composable
internal fun OrbitQuickAction(
    label: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = orbitBentoTokens
    val shape = RoundedCornerShape(8.dp)
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val offset by animateDpAsState(if (pressed) 2.dp else 0.dp, tween(110), label = "Action press")
    val ink = if (tokens.isDark) tokens.text else tokens.accentInk
    Column(
        modifier
            .padding(end = 3.dp, bottom = 3.dp)
            .offset(offset, offset)
            .orbitHardShadow(shape, tokens.shadow, 3.dp - offset)
            .clip(shape)
            .background(if (tokens.isDark) tokens.surface else accent)
            .border(tokens.outlineWidth, tokens.outline, shape)
            .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 9.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(17.dp))
        Text(label, color = ink, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
