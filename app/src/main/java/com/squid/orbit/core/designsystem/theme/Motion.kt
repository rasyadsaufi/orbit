package com.squid.orbit.core.designsystem.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring

/**
 * Every animation in the app is described here so motion stays in one voice.
 *
 * The rules: nothing bounces past its target by more than a hair, nothing takes
 * longer than ~half a second, and ambient motion is slow enough that you notice it
 * only if you look for it.
 */
object OrbitMotion {

    /** Decelerating curve used for entrances and screen transitions. */
    val Emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Symmetric curve used for small state changes. */
    val Standard: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

    /** Press feedback: quick to react, settles without a visible wobble. */
    val PressSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.72f,
        stiffness = Spring.StiffnessMediumLow,
    )

    /** How far a card scales down while held. */
    const val PressedScale = 0.972f

    const val EntranceDurationMs = 520
    const val EntranceStaggerMs = 70
    const val EntranceTranslationDp = 22f

    const val ScreenEnterMs = 420
    const val ScreenExitMs = 240

    /** One full pass of the ambient background drift. */
    const val AmbientDurationMs = 22_000
}
