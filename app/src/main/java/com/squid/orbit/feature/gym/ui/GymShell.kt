package com.squid.orbit.feature.gym.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.ListAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.squid.orbit.core.designsystem.component.OrbitBackground
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitSystemBars
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.ui.home.GymHomeScreen
import com.squid.orbit.feature.gym.ui.home.GymTodayColors
import com.squid.orbit.feature.gym.ui.home.gymTodayColors
import com.squid.orbit.feature.gym.ui.home.GymTodayTypography
import com.squid.orbit.feature.gym.ui.home.TodayIconButton
import com.squid.orbit.feature.gym.ui.components.TrainingBento
import com.squid.orbit.feature.gym.domain.FreeWorkoutLabel
import com.squid.orbit.feature.gym.ui.nutrition.NutritionScreen
import com.squid.orbit.feature.gym.ui.nutrition.NutritionViewModel
import com.squid.orbit.feature.gym.ui.programs.ProgramsScreen
import com.squid.orbit.feature.gym.ui.progress.ProgressScreen
import com.squid.orbit.feature.gym.ui.settings.GymSettingsScreen

/**
 * Gym tabs and the settings destination.
 *
 * A *nested* navigator, exactly as Money is: the app-level graph treats all of Gym
 * as one destination and the tab bar lives entirely inside it. Nutrition is a tab
 * here rather than a module of its own because what you eat and what you lift are
 * the same subject looked at from two sides — and because a sixth top-level
 * destination in the app would have been one too many. The flows that
 * should **cover** the tab bar — the active workout, the program editor, the
 * exercise library, a workout's detail — are destinations of the Gym graph one
 * level up, so they are never trapped behind a bar you can tap out from.
 *
 * ## The one primary action
 *
 * Money's floating button adds a transaction. Gym's starts a workout, and changes
 * to *Resume workout* while one is running — a second "start" while a session is
 * already open is the single most likely way to lose a set, so the button never
 * offers it.
 */
private enum class GymTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    Home("tab/home", "Today", Icons.Rounded.Today),
    Nutrition("tab/nutrition", "Food", Icons.Rounded.Restaurant),
    Progress("tab/progress", "Progress", Icons.Rounded.Insights),
    Programs("tab/programs", "Programs", Icons.Rounded.ListAlt),
    Settings("tab/settings", "Settings", Icons.Rounded.Settings),
}

@Composable
fun GymShell(
    viewModel: GymViewModel,
    nutritionViewModel: NutritionViewModel,
    onExitGym: () -> Unit,
    todayDark: Boolean,
    onStartWorkout: () -> Unit,
    onOpenActiveWorkout: () -> Unit,
    onCreateProgram: () -> Unit,
    onOpenProgram: (Long) -> Unit,
    onOpenExercises: () -> Unit,
    onOpenWorkout: (Long) -> Unit,
    onLogPastWorkout: () -> Unit,
    onOpenExerciseProgress: (String) -> Unit,
    onAddFood: (MealType) -> Unit,
    onOpenNutritionGoals: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val tabNav = rememberNavController()
    val backStack by tabNav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination
    val todayColors = gymTodayColors(todayDark)
    OrbitSystemBars(lightBackground = !todayDark)
    val state by viewModel.state.collectAsState()
    val hasActiveSession = state.activeSession != null

    val workoutTools: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TodayIconButton(
                Icons.Rounded.PlayArrow,
                if (hasActiveSession) "Resume workout" else "Start workout",
                todayColors,
                if (hasActiveSession) onOpenActiveWorkout else onStartWorkout,
            )
        }
    }

    OrbitBackground(accents = listOf(colors.gym, colors.gym)) {
        Box(modifier = modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f)) {
                    NavHost(
                        navController = tabNav,
                        startDestination = GymTab.Home.route,
                        // Tabs cross-fade: they have no hierarchy to imply.
                        enterTransition = { fadeIn(tween(220)) },
                        exitTransition = { fadeOut(tween(160)) },
                        popEnterTransition = { fadeIn(tween(220)) },
                        popExitTransition = { fadeOut(tween(160)) },
                    ) {
                        composable(GymTab.Home.route) {
                            TrainingBento(dark = true, compactTitle = true) {
                                GymHomeScreen(
                                    viewModel = viewModel,
                                    nutritionViewModel = nutritionViewModel,
                                    dark = todayDark,
                                    onExitGym = onExitGym,
                                    onOpenSettings = { tabNav.switchTo(GymTab.Settings) },
                                    onOpenPrograms = { tabNav.switchTo(GymTab.Programs) },
                                    onOpenProgress = { tabNav.switchTo(GymTab.Progress) },
                                    onOpenProgram = onOpenProgram,
                                    onCreateProgram = onCreateProgram,
                                    onOpenWorkout = onOpenWorkout,
                                    onResumeWorkout = onOpenActiveWorkout,
                                    onStartWorkout = onStartWorkout,
                                    onFreeWorkout = {
                                        viewModel.startWorkout(
                                            program = null,
                                            name = FreeWorkoutLabel,
                                            onStarted = { onOpenActiveWorkout() },
                                            onBlocked = { onOpenActiveWorkout() },
                                        )
                                    },
                                    onAddFood = onAddFood,
                                )
                            }
                        }
                        composable(GymTab.Nutrition.route) {
                            TrainingBento(dark = todayDark, compactTitle = true) {
                                NutritionScreen(
                                    viewModel = nutritionViewModel,
                                    onAddFood = onAddFood,
                                    onOpenGoals = onOpenNutritionGoals,
                                    tools = workoutTools,
                                )
                            }
                        }
                        composable(GymTab.Progress.route) {
                            TrainingBento(dark = todayDark, compactTitle = true) {
                                ProgressScreen(
                                    viewModel = viewModel,
                                    onOpenWorkout = onOpenWorkout,
                                    onLogPastWorkout = onLogPastWorkout,
                                    onOpenExerciseProgress = onOpenExerciseProgress,
                                    tools = workoutTools,
                                )
                            }
                        }
                        composable(GymTab.Programs.route) {
                            TrainingBento(dark = todayDark) {
                                ProgramsScreen(
                                    viewModel = viewModel,
                                    onCreateProgram = onCreateProgram,
                                    onOpenProgram = onOpenProgram,
                                    onOpenExercises = onOpenExercises,
                                    onStartProgram = onStartWorkout,
                                    onOpenActiveWorkout = onOpenActiveWorkout,
                                    tools = workoutTools,
                                )
                            }
                        }
                        composable(GymTab.Settings.route) {
                            TrainingBento(dark = todayDark, compactTitle = true) {
                                GymSettingsScreen(
                                    viewModel = viewModel,
                                    onOpenExercises = onOpenExercises,
                                    tools = workoutTools,
                                )
                            }
                        }
                    }
                }

                GymTabBar(
                    tabs = GymTab.entries,
                    todayColors = todayColors,
                    isSelected = { tab ->
                        currentRoute?.hierarchy?.any { it.route == tab.route } == true
                    },
                    onSelect = { tabNav.switchTo(it) },
                )
            }


        }
    }

}

private fun NavHostController.switchTo(tab: GymTab) {
    navigate(tab.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * Custom tab bar rather than Material's `NavigationBar`, which carries its own
 * elevation, indicator shape and colour roles — none of which match Orbit.
 */
@Composable
private fun GymTabBar(
    tabs: List<GymTab>,
    todayColors: GymTodayColors?,
    isSelected: (GymTab) -> Boolean,
    onSelect: (GymTab) -> Unit,
) {
    val colors = OrbitTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 21.dp, topEnd = 21.dp))
            .background(todayColors?.surface ?: colors.surface.copy(alpha = 0.96f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(todayColors?.border ?: colors.hairline),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(horizontal = 4.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                GymTabItem(
                    modifier = Modifier.weight(1f),
                    tab = tab,
                    selected = isSelected(tab),
                    todayColors = todayColors,
                    onClick = { onSelect(tab) },
                )
            }
        }
    }
}

@Composable
private fun GymTabItem(modifier: Modifier, tab: GymTab, selected: Boolean, todayColors: GymTodayColors?, onClick: () -> Unit) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val emphasis by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(240, easing = OrbitMotion.Standard),
        label = "gymTabEmphasis",
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            // Tightened when Nutrition became a fifth tab: five of these at the
            // old width overflowed a 360dp phone and the labels were clipped.
            .padding(horizontal = 1.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(
                    todayColors?.action?.copy(alpha = .16f * emphasis) ?: colors.gym.copy(alpha = 0.14f * emphasis),
                )
                .padding(horizontal = 13.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = tab.label,
                tint = if (selected) todayColors?.action ?: colors.gym
                    else todayColors?.muted ?: colors.textTertiary,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = tab.label,
            style = if (todayColors == null) MaterialTheme.typography.bodySmall else GymTodayTypography.labelMedium,
            color = if (selected) todayColors?.action ?: colors.textPrimary
                else todayColors?.muted ?: colors.textTertiary,
            maxLines = 1,
        )
    }
}
