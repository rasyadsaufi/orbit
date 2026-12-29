package com.squid.orbit.feature.notes.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal val NotePalette = listOf(Color(0xFF9080FC), Color(0xFF54D275), Color(0xFFFF6794),
    Color(0xFFC6E718), Color(0xFF84D8F8), Color(0xFFFFDD82))

internal fun channelColor(id: Long) = NotePalette[Math.floorMod(id, NotePalette.size.toLong()).toInt()]

@Composable
internal fun Modifier.noteFrame(fill: Color = OrbitTheme.colors.surface, small: Boolean = false): Modifier {
    val shape = RoundedCornerShape(8.dp)
    val depth = if (small) 3.dp else 5.dp
    return padding(end = depth, bottom = depth).orbitHardShadow(shape, Color.Black, depth)
        .clip(shape).background(fill).border(2.dp, OrbitTheme.colors.hairlineStrong, shape)
}

internal data class NoteFill(val color: Color = NotesLightAccent) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): androidx.compose.ui.node.DelegatableNode = NoteFillNode(interactionSource, color)
}

private class NoteFillNode(val source: InteractionSource, val tint: Color) : Modifier.Node(), DrawModifierNode {
    private val fraction = Animatable(0f)
    private var origin = Offset.Zero
    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collectLatest { event ->
                when (event) {
                    is PressInteraction.Press -> {
                        origin = event.pressPosition
                        fraction.snapTo(0f)
                        fraction.animateTo(1f, tween(230))
                    }
                    is PressInteraction.Release -> {
                        fraction.animateTo(1f, tween(100))
                        fraction.animateTo(0f, tween(180))
                    }
                    is PressInteraction.Cancel -> fraction.animateTo(0f, tween(80))
                }
            }
        }
    }
    override fun ContentDrawScope.draw() {
        if (fraction.value > 0f) clipRect {
            drawCircle(tint.copy(alpha = .42f), fraction.value * size.maxDimension * 1.45f, origin)
        }
        drawContent()
    }
}

// Observe the whole row without consuming gestures owned by the tree controls.
@Composable
internal fun Modifier.channelFeedback(color: Color): Modifier {
    val source = remember { MutableInteractionSource() }
    return indication(source, NoteFill(color)).pointerInput(source) {
        awaitPointerEventScope {
            var press: PressInteraction.Press? = null
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                if (change.changedToDownIgnoreConsumed()) {
                    press = PressInteraction.Press(change.position)
                    source.tryEmit(press)
                } else if (press != null && !change.pressed) {
                    source.tryEmit(PressInteraction.Release(press))
                    press = null
                } else if (press != null && (change.position - press.pressPosition).getDistance() > viewConfiguration.touchSlop) {
                    source.tryEmit(PressInteraction.Cancel(press))
                    press = null
                }
            }
        }
    }
}

@Composable
internal fun Modifier.noteEntrance(index: Int = 0): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(210, index.coerceIn(0, 6) * 30)) }
    return graphicsLayer {
        alpha = progress.value
        translationY = -8.dp.toPx() * (1f - progress.value)
        scaleX = .97f + .03f * progress.value
        scaleY = scaleX
    }
}
