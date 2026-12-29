package com.squid.orbit.feature.gym

import android.net.Uri
import androidx.compose.runtime.Composable
import com.squid.orbit.feature.gym.ui.components.TrainingBento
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
import com.squid.orbit.feature.gym.data.GymGraph
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.ui.GymShell
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.exercises.ExerciseEditorScreen
import com.squid.orbit.feature.gym.ui.exercises.ExerciseLibraryScreen
import com.squid.orbit.feature.gym.ui.exercises.ExerciseProgressScreen
import com.squid.orbit.feature.gym.ui.history.WorkoutDetailScreen
import com.squid.orbit.feature.gym.ui.nutrition.AddFoodScreen
import com.squid.orbit.feature.gym.ui.nutrition.FoodDetailScreen
import com.squid.orbit.feature.gym.ui.nutrition.FoodEditorScreen
import com.squid.orbit.feature.gym.ui.nutrition.NutritionGoalsScreen
import com.squid.orbit.feature.gym.ui.nutrition.NutritionViewModel
import com.squid.orbit.feature.gym.ui.programs.ProgramEditorScreen
import com.squid.orbit.feature.gym.ui.session.StartWorkoutScreen
import com.squid.orbit.feature.gym.ui.session.WorkoutLoggerScreen
import com.squid.orbit.feature.gym.ui.session.WorkoutSummaryScreen

/**
 * The Gym module's public surface.
 *
 * To the rest of the app, Gym is a single destination: `OrbitNavHost` calls
 * [gymScreen] and knows nothing about what is inside — the same contract Money
 * has, so the two modules stay genuinely independent.
 *
 * ## Why a nested graph
 *
 * The four tabs live in an inner `NavHost` inside `GymShell` so the tab bar
 * persists while switching between them. Everything that should *cover* the tab
 * bar is a destination of this graph instead, one level up: the active workout,
 * the program editor, the exercise library, a workout's detail.
 *
 * ## Why the ViewModel is scoped to the graph
 *
 * One [GymViewModel] is obtained against the graph's own back-stack entry, so
 * every screen shares one instance and one set of database flows. Tick a set in
 * the logger and the weekly total behind it is already right — no refreshing, no
 * result passing.
 *
 * ## Route naming
 *
 * Hyphenated literals (`gym/program-new`, `gym/exercise-new`) rather than a path
 * segment under `gym/program/`, so a literal like "new" can never be matched as a
 * `{programId}`. The exercise-progress key is a query argument because the key
 * itself contains a colon (`id:12`), which has no business in a path segment.
 */
const val GymRoute = "gym"

private const val TabsRoute = "gym/tabs"
private const val StartRoute = "gym/start?past={past}"
private const val ActiveWorkoutRoute = "gym/workout-active"
private const val WorkoutEditRoute = "gym/workout/{sessionId}/edit"
private const val WorkoutSummaryRoute = "gym/workout/{sessionId}/summary"
private const val WorkoutDetailRoute = "gym/workout/{sessionId}"
private const val ProgramNewRoute = "gym/program-new"
private const val ProgramEditRoute = "gym/program/{programId}"
private const val ExercisesRoute = "gym/exercises"
private const val ExerciseNewRoute = "gym/exercise-new"
private const val ExerciseEditRoute = "gym/exercise/{exerciseId}"
private const val ExerciseProgressRoute = "gym/exercise-progress?key={key}"
private const val AddFoodRoute = "gym/nutrition/add/{meal}"
private const val FoodDetailRoute = "gym/nutrition/food/{foodId}?meal={meal}"
private const val FoodNewRoute = "gym/nutrition/food-new"
private const val FoodEditRoute = "gym/nutrition/food/{foodId}/edit"
private const val NutritionGoalsRoute = "gym/nutrition/goals"

private const val ArgPast = "past"
private const val ArgSessionId = "sessionId"
private const val ArgProgramId = "programId"
private const val ArgExerciseId = "exerciseId"
private const val ArgKey = "key"
private const val ArgMeal = "meal"
private const val ArgFoodId = "foodId"

/** Sentinel for "no id was supplied" — a Bundle has no nullable Long. */
private const val NoId = -1L

fun NavController.navigateToGym(navOptions: NavOptions? = null) {
    navigate(GymRoute, navOptions)
}

fun NavController.navigateToWorkoutLog() {
    navigateToGym()
    navigate("gym/start?past=false") { launchSingleTop = true }
}

fun NavGraphBuilder.gymScreen(
    navController: NavHostController,
    onExitGym: () -> Unit,
    todayIsDark: @Composable () -> Boolean,
) {
    navigation(route = GymRoute, startDestination = TabsRoute) {

        val back: () -> Unit = { navController.popBackStack() }

        composable(route = TabsRoute) { entry ->
            GymShell(
                viewModel = entry.gymViewModel(navController),
                nutritionViewModel = entry.nutritionViewModel(navController),
                onExitGym = onExitGym,
                todayDark = true,
                onAddFood = { meal ->
                    navController.navigate("gym/nutrition/add/${meal.name}")
                },
                onOpenNutritionGoals = { navController.navigate(NutritionGoalsRoute) },
                onStartWorkout = { navController.navigate("gym/start?past=false") },
                onOpenActiveWorkout = { navController.navigate(ActiveWorkoutRoute) },
                onCreateProgram = { navController.navigate(ProgramNewRoute) },
                onOpenProgram = { id -> navController.navigate("gym/program/$id") },
                onOpenExercises = { navController.navigate(ExercisesRoute) },
                onOpenWorkout = { id -> navController.navigate("gym/workout/$id") },
                onLogPastWorkout = { navController.navigate("gym/start?past=true") },
                onOpenExerciseProgress = { key ->
                    navController.navigate("gym/exercise-progress?key=${Uri.encode(key)}")
                },
            )
        }

        // ------------------------------------------------------------ workouts

        composable(
            route = StartRoute,
            arguments = listOf(
                navArgument(ArgPast) {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { entry ->
            val pastEntry = entry.arguments?.getBoolean(ArgPast) ?: false
            val chooser: @Composable () -> Unit = {
                StartWorkoutScreen(
                    viewModel = entry.gymViewModel(navController),
                    pastEntry = pastEntry,
                    onBack = back,
                    onStarted = {
                        // The chooser is replaced, not stacked: backing out of a
                        // workout should land on the tabs, not on "start a workout".
                        navController.navigate(ActiveWorkoutRoute) {
                            popUpTo(StartRoute) { inclusive = true }
                        }
                    },
                    onEditProgram = { id -> navController.navigate("gym/program/$id") },
                    onOpenActiveWorkout = {
                        navController.navigate(ActiveWorkoutRoute) {
                            popUpTo(StartRoute) { inclusive = true }
                        }
                    },
                )
            }
            TrainingBento(dark = true, compactTitle = true, content = chooser)
        }

        /*
         * The active workout takes no id. There is at most one running session and
         * the repository is what guarantees that, so the screen reads it from the
         * shared state rather than carrying an id that navigation could make stale.
         */
        composable(route = ActiveWorkoutRoute) { entry ->
            TrainingBento(dark = true) {
                WorkoutLoggerScreen(
                    viewModel = entry.gymViewModel(navController),
                    sessionId = null,
                    onBack = back,
                    onFinished = { id ->
                        navController.navigate("gym/workout/$id/summary") {
                            popUpTo(ActiveWorkoutRoute) { inclusive = true }
                        }
                    },
                    onDiscarded = back,
                    onOpenExercises = { navController.navigate(ExercisesRoute) },
                )
            }
        }

        /* The same logger, pointed at a session that has already been finished. */
        composable(
            route = WorkoutEditRoute,
            arguments = listOf(navArgument(ArgSessionId) { type = NavType.LongType }),
        ) { entry ->
            TrainingBento(dark = true) {
                WorkoutLoggerScreen(
                    viewModel = entry.gymViewModel(navController),
                    sessionId = entry.arguments?.getLong(ArgSessionId),
                    onBack = back,
                    onFinished = { back() },
                    onDiscarded = {
                        // The session is gone, so its detail page is gone with it.
                        navController.popBackStack(TabsRoute, inclusive = false)
                    },
                    onOpenExercises = { navController.navigate(ExercisesRoute) },
                )
            }
        }

        composable(
            route = WorkoutSummaryRoute,
            arguments = listOf(navArgument(ArgSessionId) { type = NavType.LongType }),
        ) { entry ->
            TrainingBento(dark = true) {
                WorkoutSummaryScreen(
                    viewModel = entry.gymViewModel(navController),
                    sessionId = entry.arguments?.getLong(ArgSessionId) ?: NoId,
                    onDone = { navController.popBackStack(TabsRoute, inclusive = false) },
                )
            }
        }

        composable(
            route = WorkoutDetailRoute,
            arguments = listOf(navArgument(ArgSessionId) { type = NavType.LongType }),
        ) { entry ->
            val id = entry.arguments?.getLong(ArgSessionId) ?: NoId
            TrainingBento(dark = true, compactTitle = true) {
                WorkoutDetailScreen(
                    viewModel = entry.gymViewModel(navController),
                    sessionId = id,
                    onBack = back,
                    onEdit = { navController.navigate("gym/workout/$id/edit") },
                    onDeleted = back,
                    onOpenExerciseProgress = { key ->
                        navController.navigate("gym/exercise-progress?key=${Uri.encode(key)}")
                    },
                )
            }
        }

        // ------------------------------------------------------------ programs

        composable(route = ProgramNewRoute) { entry ->
            TrainingBento(dark = true) {
                ProgramEditorScreen(
                    viewModel = entry.gymViewModel(navController),
                    programId = null,
                    onDone = back,
                    onOpenExercises = { navController.navigate(ExercisesRoute) },
                )
            }
        }

        composable(
            route = ProgramEditRoute,
            arguments = listOf(navArgument(ArgProgramId) { type = NavType.LongType }),
        ) { entry ->
            TrainingBento(dark = true) {
                ProgramEditorScreen(
                    viewModel = entry.gymViewModel(navController),
                    programId = entry.arguments?.getLong(ArgProgramId),
                    onDone = back,
                    onOpenExercises = { navController.navigate(ExercisesRoute) },
                )
            }
        }

        // ----------------------------------------------------------- exercises

        composable(route = ExercisesRoute) { entry ->
            TrainingBento(dark = true) {
                ExerciseLibraryScreen(
                    viewModel = entry.gymViewModel(navController),
                    onBack = back,
                    onCreateExercise = { navController.navigate(ExerciseNewRoute) },
                    onOpenExercise = { id -> navController.navigate("gym/exercise/$id") },
                )
            }
        }

        composable(route = ExerciseNewRoute) { entry ->
            TrainingBento(dark = true) {
                ExerciseEditorScreen(
                    viewModel = entry.gymViewModel(navController),
                    exerciseId = null,
                    onDone = back,
                    onOpenProgress = { key ->
                        navController.navigate("gym/exercise-progress?key=${Uri.encode(key)}")
                    },
                )
            }
        }

        composable(
            route = ExerciseEditRoute,
            arguments = listOf(navArgument(ArgExerciseId) { type = NavType.LongType }),
        ) { entry ->
            TrainingBento(dark = true) {
                ExerciseEditorScreen(
                    viewModel = entry.gymViewModel(navController),
                    exerciseId = entry.arguments?.getLong(ArgExerciseId),
                    onDone = back,
                    onOpenProgress = { key ->
                        navController.navigate("gym/exercise-progress?key=${Uri.encode(key)}")
                    },
                )
            }
        }

        composable(
            route = ExerciseProgressRoute,
            arguments = listOf(
                navArgument(ArgKey) {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { entry ->
            TrainingBento(dark = true, compactTitle = true) {
                ExerciseProgressScreen(
                    viewModel = entry.gymViewModel(navController),
                    exerciseKey = entry.arguments?.getString(ArgKey).orEmpty(),
                    onBack = back,
                    onOpenWorkout = { id -> navController.navigate("gym/workout/$id") },
                )
            }
        }

        // ----------------------------------------------------------- nutrition

        /*
         * The meal travels in the route rather than in shared state. Picking a
         * food is a short flow that can be abandoned at any point, and a meal
         * held in a ViewModel would survive that abandonment and put the next
         * food in the wrong section.
         */
        composable(
            route = AddFoodRoute,
            arguments = listOf(navArgument(ArgMeal) { type = NavType.StringType }),
        ) { entry ->
            val meal = mealOf(entry.arguments?.getString(ArgMeal))
            TrainingBento(dark = true, compactTitle = true) {
                AddFoodScreen(
                    viewModel = entry.nutritionViewModel(navController),
                    meal = meal,
                    onBack = back,
                    onOpenFood = { id ->
                        navController.navigate("gym/nutrition/food/$id?meal=${meal.name}")
                    },
                    onCreateFood = { navController.navigate(FoodNewRoute) },
                )
            }
        }

        composable(
            route = FoodDetailRoute,
            arguments = listOf(
                navArgument(ArgFoodId) { type = NavType.LongType },
                navArgument(ArgMeal) {
                    type = NavType.StringType
                    defaultValue = MealType.SNACK.name
                },
            ),
        ) { entry ->
            TrainingBento(dark = true, compactTitle = true) {
                FoodDetailScreen(
                    viewModel = entry.nutritionViewModel(navController),
                    foodId = entry.arguments?.getLong(ArgFoodId) ?: NoId,
                    meal = mealOf(entry.arguments?.getString(ArgMeal)),
                    onBack = back,
                    onEditFood = { id -> navController.navigate("gym/nutrition/food/$id/edit") },
                    // Logging ends the whole pick-a-food flow, so the diary is what
                    // comes back — not the list the food was chosen from.
                    onLogged = { navController.popBackStack(TabsRoute, inclusive = false) },
                )
            }
        }

        composable(route = FoodNewRoute) { entry ->
            TrainingBento(dark = true, compactTitle = true) {
                FoodEditorScreen(
                    viewModel = entry.nutritionViewModel(navController),
                    foodId = null,
                    onDone = back,
                )
            }
        }

        composable(
            route = FoodEditRoute,
            arguments = listOf(navArgument(ArgFoodId) { type = NavType.LongType }),
        ) { entry ->
            TrainingBento(dark = true, compactTitle = true) {
                FoodEditorScreen(
                    viewModel = entry.nutritionViewModel(navController),
                    foodId = entry.arguments?.getLong(ArgFoodId),
                    onDone = back,
                )
            }
        }

        composable(route = NutritionGoalsRoute) { entry ->
            TrainingBento(dark = true, compactTitle = true) {
                NutritionGoalsScreen(
                    viewModel = entry.nutritionViewModel(navController),
                    onBack = back,
                )
            }
        }
    }
}

/** An unrecognised meal argument becomes a snack rather than a crash. */
private fun mealOf(raw: String?): MealType =
    MealType.entries.firstOrNull { it.name == raw } ?: MealType.SNACK

/**
 * Resolves the one [GymViewModel] shared by the whole module, scoped to the Gym
 * graph's back-stack entry so it is cleared when you leave Gym entirely.
 */
@Composable
private fun NavBackStackEntry.gymViewModel(navController: NavHostController): GymViewModel {
    val graphEntry = remember(this) { navController.getBackStackEntry(GymRoute) }
    val context = LocalContext.current.applicationContext
    val factory = remember(context) { GymViewModel.Factory(GymGraph.repository(context)) }
    return viewModel(viewModelStoreOwner = graphEntry, factory = factory)
}

/**
 * The one [NutritionViewModel], scoped the same way.
 *
 * Separate from [GymViewModel] rather than folded into it: the two watch entirely
 * different tables, and a food diary that reloads because a set was ticked would
 * be a bug with no upside. They share a database and nothing else.
 */
@Composable
private fun NavBackStackEntry.nutritionViewModel(
    navController: NavHostController,
): NutritionViewModel {
    val graphEntry = remember(this) { navController.getBackStackEntry(GymRoute) }
    val context = LocalContext.current.applicationContext
    val factory = remember(context) {
        NutritionViewModel.Factory(GymGraph.nutritionRepository(context))
    }
    return viewModel(viewModelStoreOwner = graphEntry, factory = factory)
}
