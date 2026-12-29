package com.squid.orbit.feature.money.ui.components

import androidx.compose.foundation.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.interaction.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.OrbitBentoTypography
import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.core.designsystem.theme.LocalOrbitColors
import com.squid.orbit.core.designsystem.theme.OrbitDarkColors
import com.squid.orbit.core.designsystem.theme.OrbitLightColors
import com.squid.orbit.core.designsystem.theme.OrbitTheme

internal val LocalMoneyDark = staticCompositionLocalOf { true }
internal val MoneyInk = Color(0xFF111111)
internal val MoneyLightAccent = Color(0xFFBDE986)
private val MoneyTypography = with(OrbitBentoTypography) {
    val face = FontFamily.SansSerif
    copy(
        displaySmall = displaySmall.copy(fontFamily = face, fontWeight = FontWeight.Black),
        bodyLarge = bodyLarge.copy(fontFamily = face),
        bodyMedium = bodyMedium.copy(fontFamily = face),
        titleSmall = titleSmall.copy(fontFamily = face),
    )
}

@Composable
internal fun moneyReadableAccent(accent: Color): Color {
    val colors = OrbitTheme.colors
    val a = accent.luminance()
    val b = colors.surface.luminance()
    return if ((maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= 4.5f) accent else colors.textPrimary
}

@Composable
internal fun MoneyTheme(tracker: Boolean = false, content: @Composable () -> Unit) {
    val dark = LocalMoneyDark.current
    val background = if (dark) Color(0xFF121212) else if (tracker) Color(0xFFFDF8F2) else Color(0xFFFAF7EE)
    val surface = if (dark) Color(0xFF242424) else Color.White
    val primary = if (tracker) TuckYellow else if (dark) Color(0xFFE8FF47) else MoneyLightAccent
    val text = if (dark) Color(0xFFF5F5F5) else MoneyInk
    val secondary = if (dark) Color(0xFFAAAAAA) else Color(0xFF555555)
    val outline = if (dark) Color(0xFF484848) else MoneyInk
    val colors = (if (dark) OrbitDarkColors else OrbitLightColors).copy(
        backgroundTop = background, backgroundMid = background, backgroundBottom = background,
        surface = surface, surfaceRaised = surface,
        surfaceElevated = if (dark) Color(0xFF303030) else if (tracker) Color.White else Color(0xFFF5F2E9),
        hairline = outline, hairlineStrong = outline, seatShade = Color.Transparent,
        textPrimary = text, textSecondary = secondary, textTertiary = secondary,
        money = if (dark) primary else if (tracker) MoneyInk else Color(0xFF315A17),
        income = if (dark) Color(0xFF74DC98) else Color(0xFF247443),
        expense = if (dark) Color(0xFFFF8585) else Color(0xFFB83B46),
        ambientStrength = 0f,
    )
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = if (dark) primary else colors.money,
        onPrimary = if (dark) MoneyInk else Color.White,
        primaryContainer = primary, onPrimaryContainer = MoneyInk,
        background = background, onBackground = text,
        surface = surface, onSurface = text, surfaceVariant = colors.surfaceElevated,
        surfaceContainer = surface, surfaceContainerHigh = surface, onSurfaceVariant = secondary,
        outline = outline, error = colors.expense,
    )
    CompositionLocalProvider(LocalOrbitColors provides colors, LocalTracker provides tracker,
        LocalIndication provides if (tracker) OriginFill() else LocalIndication.current) {
        MaterialTheme(
            colorScheme = scheme, typography = if (!tracker) MoneyTypography else with(MoneyTypography) {
                copy(headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Black, fontSize = 36.sp),
                    titleMedium = titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                    titleSmall = titleSmall.copy(fontWeight = FontWeight.Bold),
                    labelLarge = labelLarge.copy(fontWeight = FontWeight.ExtraBold))
            },
            shapes = MaterialTheme.shapes.copy(
                small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(9.dp),
                large = RoundedCornerShape(10.dp), extraLarge = RoundedCornerShape(10.dp),
            ),
            content = content,
        )
    }
}

@Composable
internal fun MoneyBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) = Box(modifier.fillMaxSize().background(OrbitTheme.colors.backgroundBottom), content = content)

@Composable
internal fun MoneySurface(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    accent: Color? = null,
    padding: PaddingValues = PaddingValues(OrbitTheme.spacing.cardPadding),
    contentAlignment: Alignment = Alignment.TopStart,
    fill: Color = OrbitTheme.colors.surface,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = OrbitTheme.colors
    val frame = if (LocalTracker.current) RoundedCornerShape(9.dp) else shape
    val offset = if (colors.isDark) 3.dp else 5.dp
    val shadow = if (colors.isDark) Color(0xFF050505) else MoneyInk
    Box(modifier.padding(end = offset, bottom = offset)) {
        Box(
            Modifier.fillMaxWidth().orbitHardShadow(frame, shadow, offset).clip(frame)
                .background(fill).border(if (colors.isDark) 1.dp else 2.dp, colors.hairlineStrong, frame)
                .then(if (onClick == null) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, OriginFill(accent ?: TuckYellow), role = Role.Button, onClick = onClick))
                .padding(padding), contentAlignment = contentAlignment,
            content = content,
        )
    }
}

internal val LocalTracker = staticCompositionLocalOf { false }
internal val TuckYellow = Color(0xFFFFD223)
internal val VioletLine = Color(0xFFBB53FF)
internal val AmberLine = Color(0xFFFFB539)

// Listen to existing presses so dragging a list still cancels its row click.
internal data class OriginFill(val tint: Color = TuckYellow) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource) = FillNode(interactionSource, tint)
}
internal class FillNode(private val source: InteractionSource, private val tint: Color) :
    Modifier.Node(), DrawModifierNode {
    private val radius = Animatable(0f)
    private var origin = Offset.Zero
    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collectLatest { event ->
                when (event) {
                    is PressInteraction.Press -> {
                        origin = event.pressPosition
                        radius.snapTo(0f)
                        radius.animateTo(1f, tween(260))
                    }
                    is PressInteraction.Cancel -> radius.animateTo(0f, tween(90))
                    is PressInteraction.Release -> {
                        radius.animateTo(1f, tween(100))
                        radius.animateTo(0f, tween(190))
                    }
                }
            }
        }
    }
    override fun ContentDrawScope.draw() {
        if (radius.value > 0f) clipRect {
            drawCircle(tint.copy(alpha = .31f), radius.value * size.maxDimension * 1.45f, origin)
        }
        drawContent()
    }
}

internal fun Modifier.linePanel() = background(Color(0xFF181818), RoundedCornerShape(9.dp)).padding(12.dp)

@Composable
internal fun TrackerTopBar(onBack: () -> Unit, modifier: Modifier = Modifier, title: String? = null) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(48.dp).orbitHardShadow(shape, MoneyInk, 4.dp).clip(shape)
            .background(colors.surface).border(2.dp, colors.hairlineStrong, shape)
            .clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) {
            androidx.compose.material3.Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = colors.textPrimary)
        }
        if (title != null) androidx.compose.material3.Text(title, color = colors.textPrimary,
            style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun TrackerTile(icon: androidx.compose.ui.graphics.vector.ImageVector, accent: Color,
    size: androidx.compose.ui.unit.Dp) {
    val shape = RoundedCornerShape(6.dp)
    val tileColor = if (accent == MoneyInk || accent.luminance() < .035f) TuckYellow else androidx.compose.ui.graphics.lerp(accent, Color.White, .24f)
    Box(Modifier.size(size).background(tileColor, shape)
        .border(2.dp, MoneyInk, shape), contentAlignment = Alignment.Center) {
        androidx.compose.material3.Icon(icon, null, Modifier.size(size * .56f), tint = MoneyInk)
    }
}
