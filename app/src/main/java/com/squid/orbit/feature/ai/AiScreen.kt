package com.squid.orbit.feature.ai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import com.squid.orbit.feature.ai.data.AiGraph
import com.squid.orbit.feature.ai.ui.AiPlaygroundScreen
import com.squid.orbit.feature.ai.ui.AiSettingsScreen
import com.squid.orbit.feature.ai.ui.AiViewModel

/**
 * The AI module's public surface.
 *
 * Same contract as Money, Gym, Notes and Backup: one destination to the rest of
 * the app, a nested graph inside, and a `navigateTo…` helper. `OrbitNavHost`
 * learns one more line and nothing else changes.
 *
 * ## Why the view model is scoped to the graph
 *
 * A download runs across both screens and a loaded model is a gigabyte of
 * flash-read nobody wants repeated. Scoping to the graph means walking from
 * settings to the playground and back keeps both, and leaving the module
 * entirely releases them — which is also exactly when they should be released.
 */
const val AiRoute = "ai"

private const val SettingsRoute = "ai/settings"
private const val PlaygroundRoute = "ai/playground"

fun NavController.navigateToAi(navOptions: NavOptions? = null) {
    navigate(AiRoute, navOptions)
}

fun NavGraphBuilder.aiScreen(
    navController: NavHostController,
    onExitAi: () -> Unit,
) {
    navigation(route = AiRoute, startDestination = SettingsRoute) {

        composable(route = SettingsRoute) { entry ->
            AiSettingsScreen(
                viewModel = entry.aiViewModel(navController),
                onBack = onExitAi,
                onOpenPlayground = { navController.navigate(PlaygroundRoute) },
            )
        }

        composable(route = PlaygroundRoute) { entry ->
            AiPlaygroundScreen(
                viewModel = entry.aiViewModel(navController),
                onBack = { navController.popBackStack() },
            )
        }
    }
}

/** The one [AiViewModel] for the module, scoped to the graph's back-stack entry. */
@Composable
private fun NavBackStackEntry.aiViewModel(navController: NavHostController): AiViewModel {
    val graphEntry = remember(this) { navController.getBackStackEntry(AiRoute) }
    val context = LocalContext.current.applicationContext
    val factory = remember(context) {
        AiViewModel.Factory(
            repo = AiGraph.repository(context),
            // The one Android call the benchmark needs. Kept here rather than
            // inside the view model so the measurement arithmetic stays
            // testable off a device; getTotalPss is the figure that actually
            // counts a memory-mapped 1.2 GB model, which the Java heap does not.
            memoryKb = {
                // Debug.getMemoryInfo rather than
                // ActivityManager.getProcessMemoryInfo: the latter is
                // rate-limited for ordinary apps, so sampling it once per
                // benchmark case returns the same cached figure every time —
                // which is exactly what the first baseline showed, five runs
                // reporting an identical 1912 MB. This one reads the calling
                // process and is not throttled.
                runCatching {
                    val info = android.os.Debug.MemoryInfo()
                    android.os.Debug.getMemoryInfo(info)
                    info.totalPss
                }.getOrNull()
            },
        )
    }
    return viewModel(viewModelStoreOwner = graphEntry, factory = factory)
}
