package com.squid.orbit.feature.gym.ui.home

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.squid.orbit.R
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** The artwork remains still. Only the independently extracted moon moves. */
@Composable
internal fun LivingMoon(dark: Boolean) {
    val character = ImageBitmap.imageResource(R.drawable.gym_ink_character)
    val moon = ImageBitmap.imageResource(R.drawable.gym_ink_moon)
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    val motionAllowed = illustrationMotionAllowed()
    var visible by remember { mutableStateOf(false) }
    var phase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(lifecycle, visible, motionAllowed) {
        phase = 0f
        if (!visible || !motionAllowed || lifecycle == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val start = withFrameNanos { it }
            while (true) {
                val elapsed = withFrameNanos { it - start }
                phase = ((elapsed % 4_200_000_000L) / 4_200_000_000.0 * 2 * PI).toFloat()
                delay(26)
            }
        }
    }

    val ink = if (dark) Color(0xFFD6D6D6) else Color(0xFF1836C4)
    val moonInk = if (dark) Color(0xFFD6E79B) else ink
    Canvas(
        Modifier.fillMaxWidth().height(184.dp).clip(RoundedCornerShape(16.dp))
            .background(if (dark) Color(0xFF202020) else Color(0xFFF0F1FB))
            .onGloballyPositioned { coordinates ->
                visible = coordinates.boundsInWindow().height > coordinates.size.height / 3f
            }
            .semantics { contentDescription = "Moon and headphone illustration" },
    ) {
        val scale = minOf(size.width / 583f, (size.height - 12.dp.toPx()) / 848f)
        val left = (size.width - 583 * scale) / 2
        val top = (size.height - 848 * scale) / 2
        val wave = if (motionAllowed) sin(phase) else 0f
        inkLayer(character, left, top, scale, ink)
        val moonLeft = left + 39 * scale
        val moonTop = top + (330 + 17 * wave) * scale
        rotate(
            degrees = 12f * wave,
            pivot = Offset(moonLeft + moon.width * scale / 2, moonTop + moon.height * scale / 2),
        ) {
            inkLayer(moon, moonLeft, moonTop, scale, moonInk)
        }
    }
}

private fun DrawScope.inkLayer(bitmap: ImageBitmap, x: Float, y: Float, scale: Float, tint: Color) {
    drawImage(
        image = bitmap,
        dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
        dstSize = IntSize(
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
        ),
        colorFilter = ColorFilter.tint(tint),
    )
}

@Composable
private fun illustrationMotionAllowed(): Boolean {
    val resolver = LocalContext.current.contentResolver
    var enabled by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f &&
                    ValueAnimator.areAnimatorsEnabled()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
        )
        observer.onChange(false)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return enabled
}
