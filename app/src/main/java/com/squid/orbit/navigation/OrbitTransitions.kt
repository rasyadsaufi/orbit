package com.squid.orbit.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry
import com.squid.orbit.core.designsystem.theme.OrbitMotion

/**
 * Screen transitions are shallow on purpose: a short horizontal nudge plus a
 * fraction of scale, so forward and back read differently without the screens
 * appearing to fly. The outgoing screen recedes slightly rather than sliding away,
 * which keeps the layered-surface feel across a navigation.
 */

internal val orbitEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    fadeIn(animationSpec = tween(OrbitMotion.ScreenEnterMs, easing = OrbitMotion.Emphasized)) +
        slideInHorizontally(
            animationSpec = tween(OrbitMotion.ScreenEnterMs, easing = OrbitMotion.Emphasized),
        ) { fullWidth -> fullWidth / 12 } +
        scaleIn(
            animationSpec = tween(OrbitMotion.ScreenEnterMs, easing = OrbitMotion.Emphasized),
            initialScale = 0.97f,
        )
}

internal val orbitExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    fadeOut(animationSpec = tween(OrbitMotion.ScreenExitMs, easing = OrbitMotion.Standard)) +
        scaleOut(
            animationSpec = tween(OrbitMotion.ScreenEnterMs, easing = OrbitMotion.Standard),
            targetScale = 0.985f,
        )
}

internal val orbitPopEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    fadeIn(animationSpec = tween(OrbitMotion.ScreenEnterMs, easing = OrbitMotion.Emphasized)) +
        scaleIn(
            animationSpec = tween(OrbitMotion.ScreenEnterMs, easing = OrbitMotion.Emphasized),
            initialScale = 0.99f,
        )
}

internal val orbitPopExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    fadeOut(animationSpec = tween(OrbitMotion.ScreenExitMs, easing = OrbitMotion.Standard)) +
        slideOutHorizontally(
            animationSpec = tween(OrbitMotion.ScreenExitMs, easing = OrbitMotion.Standard),
        ) { fullWidth -> fullWidth / 10 }
}
