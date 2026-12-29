package com.squid.orbit.core.designsystem.motion

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import kotlinx.coroutines.delay

/**
 * Staggered entrance used by every screen: fade up, with a touch of scale so the
 * element feels like it settles rather than slides.
 *
 * It is a plain [Modifier] rather than a wrapper composable so it never introduces
 * an extra layout node — callers can still use `weight`, `fillMaxWidth`, etc.
 *
 * @param index position in the stagger sequence (0 = first).
 */
@Composable
fun Modifier.entrance(index: Int = 0): Modifier {
    var played by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        delay(index.toLong() * OrbitMotion.EntranceStaggerMs)
        played = true
    }

    val progress by animateFloatAsState(
        targetValue = if (played) 1f else 0f,
        animationSpec = tween(
            durationMillis = OrbitMotion.EntranceDurationMs,
            easing = OrbitMotion.Emphasized,
        ),
        label = "entrance",
    )

    return this.graphicsLayer {
        alpha = progress
        translationY = (1f - progress) * OrbitMotion.EntranceTranslationDp * density
        val scale = 0.98f + 0.02f * progress
        scaleX = scale
        scaleY = scale
    }
}
