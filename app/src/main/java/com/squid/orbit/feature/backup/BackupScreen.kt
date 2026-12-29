package com.squid.orbit.feature.backup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavOptions
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.navArgument
import com.squid.orbit.feature.backup.data.BackupGraph
import com.squid.orbit.feature.backup.ui.BackupViewModel
import com.squid.orbit.feature.backup.ui.BackupsListScreen
import com.squid.orbit.feature.backup.ui.DataBackupScreen
import com.squid.orbit.feature.backup.ui.RestoreScreen

/**
 * The backup module's public surface.
 *
 * Same contract as Money, Gym and Notes: one destination to the rest of the app,
 * a nested graph inside, and a `navigateTo…` helper. `OrbitNavHost` learns one
 * more line and nothing else changes.
 *
 * ## Why the ViewModel is scoped to the graph
 *
 * A restore is planned on one screen and confirmed on another, and the plan is
 * built against a specific downloaded archive. Scoping the ViewModel to the
 * graph means the confirmation screen is looking at the same prepared restore
 * the list handed it — not re-deriving one from an id, which is how you end up
 * confirming a plan for a backup that has since been refreshed away.
 */
const val BackupRoute = "backup"

private const val HomeRoute = "backup/home"
private const val ListRoute = "backup/list"
private const val RestoreRoute = "backup/restore/{backupId}"

private const val ArgBackupId = "backupId"

fun NavController.navigateToBackup(navOptions: NavOptions? = null) {
    navigate(BackupRoute, navOptions)
}

fun NavGraphBuilder.backupScreen(
    navController: NavHostController,
    onExitBackup: () -> Unit,
    onRestartApp: () -> Unit,
) {
    navigation(route = BackupRoute, startDestination = HomeRoute) {

        val back: () -> Unit = { navController.popBackStack() }

        composable(route = HomeRoute) { entry ->
            com.squid.orbit.feature.money.ui.components.MoneyTheme(tracker = true) {
                DataBackupScreen(
                    viewModel = entry.backupViewModel(navController),
                    onBack = onExitBackup,
                    onOpenBackups = { navController.navigate(ListRoute) },
                )
            }
        }

        composable(route = ListRoute) { entry ->
            com.squid.orbit.feature.money.ui.components.MoneyTheme(tracker = true) {
                BackupsListScreen(
                    viewModel = entry.backupViewModel(navController),
                    onBack = back,
                    onOpenRestore = { backupId ->
                        navController.navigate("backup/restore/$backupId")
                    },
                )
            }
        }

        composable(
            route = RestoreRoute,
            arguments = listOf(navArgument(ArgBackupId) { type = NavType.StringType }),
        ) { entry ->
            val viewModel = entry.backupViewModel(navController)
            val backupId = entry.arguments?.getString(ArgBackupId).orEmpty()

            // Downloading and checking starts as soon as the screen opens, and
            // is keyed to the id so returning to a different backup re-prepares
            // rather than showing the previous one's plan.
            LaunchedEffect(backupId) {
                if (backupId.isNotEmpty()) viewModel.prepareRestore(backupId)
            }

            com.squid.orbit.feature.money.ui.components.MoneyTheme(tracker = true) {
                RestoreScreen(
                    viewModel = viewModel,
                    onBack = back,
                    onRestartApp = onRestartApp,
                )
            }
        }
    }
}

/**
 * The one [BackupViewModel] for the module, scoped to the graph's back-stack
 * entry so it is cleared when you leave backup entirely — which is also when a
 * downloaded-but-unused archive is dropped from scratch.
 */
@Composable
private fun NavBackStackEntry.backupViewModel(navController: NavHostController): BackupViewModel {
    val graphEntry = remember(this) { navController.getBackStackEntry(BackupRoute) }
    val context = LocalContext.current.applicationContext
    val factory = remember(context) { BackupViewModel.Factory(BackupGraph.repository(context)) }
    return viewModel(viewModelStoreOwner = graphEntry, factory = factory)
}
