package com.squid.orbit.navigation

import com.squid.orbit.feature.money.privacy.moneyPrivacyState
import com.squid.orbit.feature.money.ui.components.LocalMoneyDark
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.squid.orbit.feature.settings.*
import com.squid.orbit.feature.money.privacy.MoneyPrivacySettings
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.squid.orbit.ask.AskOrbitHost
import com.squid.orbit.ask.CloudModule
import androidx.navigation.NavDestination.Companion.hierarchy
import com.squid.orbit.core.designsystem.module.OrbitModule
import com.squid.orbit.core.designsystem.theme.OrbitThemeMode
import com.squid.orbit.core.designsystem.theme.OrbitSystemBars
import androidx.compose.runtime.rememberUpdatedState
import com.squid.orbit.feature.backup.backupScreen
import com.squid.orbit.feature.backup.data.BackupGraph
import com.squid.orbit.feature.backup.navigateToBackup
import com.squid.orbit.feature.gym.gymScreen
import com.squid.orbit.feature.gym.navigateToGym
import com.squid.orbit.feature.gym.navigateToWorkoutLog
import com.squid.orbit.feature.home.HomeRoute
import com.squid.orbit.feature.home.homeScreen
import com.squid.orbit.feature.money.moneyScreen
import com.squid.orbit.feature.money.navigateToMoney
import com.squid.orbit.feature.money.navigateToExpense
import com.squid.orbit.feature.notes.navigateToNotes
import com.squid.orbit.feature.notes.navigateToNoteComposer
import com.squid.orbit.feature.notes.notesScreen
import com.squid.orbit.feature.notes.NotesRoute
import com.squid.orbit.feature.notes.ui.components.LocalNotesDark

/**
 * Single entry point for the app's UI.
 *
 * Features never reference each other. Each one contributes a `NavGraphBuilder`
 * extension and exposes a `navigateTo…` helper; this file is the only place that
 * knows how they connect, so adding a fourth module later touches one `when`.
 */
@Composable
fun OrbitApp(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    onRestartApp: () -> Unit = {},
    themeMode: OrbitThemeMode = OrbitThemeMode.DARK,
    onThemeChange: (OrbitThemeMode) -> Unit = {},
) {
    val appearance by rememberUpdatedState(themeMode)
    val changeTheme by rememberUpdatedState(onThemeChange)
    val context = LocalContext.current.applicationContext
    val settings by remember(context) { BackupGraph.repository(context).settings }.collectAsState(initial = null)

    /*
     * Global Ask Orbit is hosted here, outside the nav graph, rather than inside
     * the Home destination.
     *
     * Two reasons. It is a sheet over whatever is on screen, not a place you
     * navigate to — so it has no route, no back entry and nothing to pop. And
     * `AskOrbitHost` is the one composable that knows all four features, which
     * makes this file the only one allowed to mount it: Home gets a lambda and
     * stays ignorant of Money, Gym and Notes, exactly as it is about the
     * display name above.
     */
    var askOrbit by remember { mutableStateOf(false) }
    val entry by navController.currentBackStackEntryAsState()
    val currentCloudModule = when {
        entry?.destination?.hierarchy?.any { it.route == com.squid.orbit.feature.money.MoneyRoute } == true ->
            CloudModule.Money
        entry?.destination?.hierarchy?.any { it.route == NotesRoute } == true -> CloudModule.Notes
        else -> null
    }
    var recentCloudModule by remember { mutableStateOf<CloudModule?>(null) }
    LaunchedEffect(currentCloudModule) {
        if (currentCloudModule != null) recentCloudModule = currentCloudModule
    }
    val entries by navController.visibleEntries.collectAsState()
    val privacyEnabled = moneyPrivacyState().enabled
    var revealSettingsToken by remember { mutableStateOf(false) }
    val protectWindow = (entry?.destination?.route == CloudSettingsRoute && revealSettingsToken) || privacyEnabled && (askOrbit || entries.any {
        val destination = it.destination
        destination.route == HomeRoute ||
            destination.parent?.route == com.squid.orbit.feature.money.MoneyRoute ||
            destination.route == "ai/playground"
    })
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect {
        val activity = view.context as? android.app.Activity
        val window = activity?.window
        if (android.os.Build.VERSION.SDK_INT >= 33) activity?.setRecentsScreenshotEnabled(!privacyEnabled)
        val flag = android.view.WindowManager.LayoutParams.FLAG_SECURE
        if (protectWindow) window?.addFlags(flag) else window?.clearFlags(flag)
    }
    OrbitSystemBars(
        lightBackground = (entry == null || entry?.destination?.route == HomeRoute || entry?.destination?.route in settingsRoutes ||
            entry?.destination?.parent?.route == com.squid.orbit.feature.money.MoneyRoute ||
            entry?.destination?.parent?.route == com.squid.orbit.feature.backup.BackupRoute ||
            entry?.destination?.parent?.route == NotesRoute) &&
            !askOrbit && !themeMode.isDark(isSystemInDarkTheme()),
    )

    androidx.compose.runtime.CompositionLocalProvider(
        LocalMoneyDark provides themeMode.isDark(isSystemInDarkTheme()),
        LocalNotesDark provides themeMode.isDark(isSystemInDarkTheme()),
    ) {
    NavHost(
        navController = navController,
        startDestination = HomeRoute,
        modifier = modifier,
        enterTransition = orbitEnter,
        exitTransition = orbitExit,
        popEnterTransition = orbitPopEnter,
        popExitTransition = orbitPopExit,
    ) {
        homeScreen(
            onOpenModule = { module ->
                when (module) {
                    OrbitModule.Money -> navController.navigateToMoney()
                    OrbitModule.Gym -> navController.navigateToGym()
                    OrbitModule.Notes -> navController.navigateToNotes()
                }
            },
            onOpenBackup = { navController.navigate(SettingsRoute) },
            onAskOrbit = { askOrbit = true },
            onAddExpense = { navController.navigateToExpense() },
            onLogWorkout = { navController.navigateToWorkoutLog() },
            onCreateNote = { navController.navigateToNoteComposer() },
            displayName = { settings?.displayName?.takeIf { it.isNotBlank() } },
            appearance = { appearance },
            onThemeChange = { changeTheme(it) },
        )

        val onBack: () -> Unit = { navController.popBackStack() }

        composable(SettingsRoute) {
            GeneralSettingsScreen(
                mode = appearance,
                onBack = onBack,
                onBackup = { navController.navigateToBackup() },
                onAi = { navController.navigate(CloudSettingsRoute) },
                onPrivacy = { navController.navigate(PrivacySettingsRoute) },
            )
        }
        composable(CloudSettingsRoute) {
            CloudSettingsScreen(appearance, onBack) { revealSettingsToken = it }
        }
        composable(AppearanceSettingsRoute) {
            AppearanceSettingsScreen(appearance, changeTheme, onBack)
        }
        composable(PrivacySettingsRoute) {
            com.squid.orbit.feature.money.ui.components.MoneyTheme(tracker = true) { MoneyPrivacySettings(onBack) }
        }

        // All three modules are nested graphs now: each contributes its own
        // internal routes and only needs the controller to wire them.
        moneyScreen(navController = navController, onExitMoney = onBack, onAskOrbit = { askOrbit = true })
        gymScreen(
            navController = navController,
            onExitGym = onBack,
            todayIsDark = { appearance.isDark(isSystemInDarkTheme()) },
        )
        notesScreen(navController = navController, onExitNotes = onBack, onAskOrbit = { askOrbit = true })

        // Backup is a fourth graph rather than a screen inside Settings,
        // because a restore is a destination with its own back behaviour and
        // its own ViewModel scope — see `BackupScreen.kt`.
        backupScreen(
            navController = navController,
            onExitBackup = onBack,
            onRestartApp = onRestartApp,
        )

    }

    if (askOrbit) {
        AskOrbitHost(
            onDismiss = { askOrbit = false },
            onOpenOfflineAi = { navController.navigate(CloudSettingsRoute) },
            onOpenCloudSettings = { navController.navigate(CloudSettingsRoute) },
            suggestedModule = currentCloudModule ?: recentCloudModule,
            // "View in …" after a save. The same `navigateTo…` helpers Home
            // uses, so there is one way into each module rather than two. Each
            // closes the sheet first: navigating with it still open would leave
            // a bottom sheet over the screen it just opened.
            onOpenMoney = {
                askOrbit = false
                navController.navigateToMoney()
            },
            onOpenGym = {
                askOrbit = false
                navController.navigateToGym()
            },
            onOpenNotes = {
                askOrbit = false
                navController.navigateToNotes()
            },
        )
    }
    }
}

