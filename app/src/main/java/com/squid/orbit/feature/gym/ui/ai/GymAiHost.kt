package com.squid.orbit.feature.gym.ui.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.ai.data.AiGraph
import com.squid.orbit.feature.ai.domain.AiModels
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.GymGraph
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.domain.GymAiDraft
import com.squid.orbit.feature.gym.domain.GymAiState
import com.squid.orbit.feature.gym.domain.GymAiSurface
import com.squid.orbit.feature.gym.domain.rankFoods
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.components.ExerciseRow
import com.squid.orbit.feature.gym.ui.components.GymSheetFrame
import com.squid.orbit.feature.gym.ui.components.GymSheetHandle
import com.squid.orbit.feature.gym.ui.components.GymTextField
import com.squid.orbit.feature.gym.ui.nutrition.FoodRow
import com.squid.orbit.feature.gym.ui.nutrition.NutritionViewModel
import com.squid.orbit.feature.gym.ui.components.GymDatePickerDialog
import java.time.LocalDate

/**
 * The Gym AI sheet, wired up.
 *
 * ## Why a host rather than inlining it
 *
 * Because `GymShell` is a tab host and `NutritionScreen` already owns its own
 * sheets, and a fourth with its own view model, its own readiness check and
 * three nested pickers would put everything about Gym in one of those files.
 * This keeps the whole of Gym AI in one directory: the sheet, the view model and
 * the one call that opens it. Each entry point needs one line.
 *
 * ## Where the rows come from
 *
 * [GymViewModel] and [NutritionViewModel] — the live views of the tables every
 * Gym screen already reads. The AI view model is *told* the exercises and foods
 * rather than fetching them, so an id it resolves is an id that was on screen a
 * frame ago, and there is no second subscription to disagree with the first.
 *
 * It is also told the **active session**, which is the explicit UI context a set
 * logged mid-workout belongs in. Nothing is inferred from history.
 *
 * ## The pickers are Gym's own
 *
 * `ExerciseRow` and `FoodRow` are the components the library and the Add Food
 * screen draw their lists with, used here unchanged, and the food list is ranked
 * by `rankFoods` — the same ranking the search box uses. An id can only reach a
 * draft from a row one of these handed back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GymAiHost(
    gymViewModel: GymViewModel,
    nutritionViewModel: NutritionViewModel,
    surface: GymAiSurface,
    onDismiss: () -> Unit,
    onOpenOfflineAi: () -> Unit,
    /**
     * A proposal that was already interpreted somewhere else.
     *
     * Null for the ordinary case, where this sheet asks its own question. Set
     * when global Ask Orbit routed here, and then **no inference happens**: the
     * action is handed to the same machine `ask` would have handed it to.
     */
    seed: AiProposal? = null,
    /**
     * The sentence [seed] was read from.
     *
     * Not decoration: the food draft reads it for `mayListMoreFoods`. Passing
     * nothing here drops that warning on the global route. Ignored when [seed]
     * is null.
     */
    seedPrompt: String = "",
    /** Rendered inside the sheet, above the body. The owner label, when routed. */
    header: (@Composable () -> Unit)? = null,
    /** Offered on the success state when there is somewhere to go. */
    onView: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val context = LocalContext.current
    val gym by gymViewModel.state.collectAsState()
    val nutrition by nutritionViewModel.state.collectAsState()
    val today = remember { LocalDate.now() }

    val vm: GymAiViewModel = viewModel(
        factory = GymAiViewModel.Factory(
            ai = AiGraph.repository(context),
            gym = GymGraph.repository(context),
            nutrition = GymGraph.nutritionRepository(context),
        ),
    )
    val state by vm.state.collectAsState()

    // Re-told whenever anything changes, so an exercise created in another tab
    // is resolvable here without reopening the sheet, and so a workout started
    // while this is open is the session a confirmed set joins.
    LaunchedEffect(gym.exercises, nutrition.foods, gym.settings, gym.activeSession?.id, surface) {
        vm.useContext(
            exercises = gym.exercises,
            foods = nutrition.foods,
            weightUnit = gym.settings.unit,
            // The meal the person is looking at, which is what tapping *Add*
            // inside a meal section would have used.
            defaultMeal = mealForNow(),
            activeSessionId = gym.activeSession?.id,
            surface = surface,
        )
    }

    // Asked once the rows have arrived, because "there are no exercises" is one
    // of the answers and an empty first emission is not that.
    LaunchedEffect(gym.ready, nutrition.ready) {
        if (gym.ready && nutrition.ready) vm.checkReadiness(AiModels.Default)
    }

    // Handed over once, when the rows it resolves against have arrived. Keyed on
    // the proposal so a second routing into the same open sheet still seeds.
    LaunchedEffect(seed, seedPrompt, gym.ready, nutrition.ready) {
        if (seed != null && gym.ready && nutrition.ready) {
            vm.useProposal(seed.action, seed.corrections, today, seedPrompt)
        }
    }

    var picking by remember { mutableStateOf(Picker.None) }
    val draft = (state as? GymAiState.Previewing)?.draft

    ModalBottomSheet(
        onDismissRequest = {
            // Dismissing is cancelling: a generation in flight is stopped and
            // nothing is written. The one state that refuses is Saving, where
            // the write is already out.
            vm.cancel()
            onDismiss()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceRaised,
        contentColor = colors.textPrimary,
        dragHandle = { GymSheetHandle() },
    ) {
        GymAiSheet(
            state = state,
            header = header,
            onView = onView,
            surface = surface,
            foods = nutrition.foods,
            today = today,
            onAsk = { vm.ask(it, today) },
            onEdit = { vm.edit(it) },
            onConfirm = { vm.confirm() },
            onPickExercise = { picking = Picker.Exercise },
            onPickFood = { picking = Picker.Food },
            onPickDate = { picking = Picker.Date },
            onCancel = {
                vm.cancel()
                onDismiss()
            },
            onRetry = { vm.retry(today) },
            onOpenOfflineAi = {
                onDismiss()
                onOpenOfflineAi()
            },
            onDone = {
                vm.reset()
                onDismiss()
            },
        )
    }

    // The pickers sit outside the sheet rather than inside it: a bottom sheet
    // over a bottom sheet is a Compose fight nobody wins, and the manual screens
    // open theirs the same way.
    if (draft != null) {
        when (picking) {
            Picker.None -> Unit

            Picker.Exercise -> ModalBottomSheet(
                onDismissRequest = { picking = Picker.None },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = colors.surfaceRaised,
                contentColor = colors.textPrimary,
                dragHandle = { GymSheetHandle() },
            ) {
                ExercisePicker(
                    exercises = gym.exercises,
                    // Already narrowed when the sentence matched several: the
                    // three kinds of row rather than the whole library.
                    narrowTo = (draft as? GymAiDraft.Workout)
                        ?.reading?.exercise?.candidateIds.orEmpty(),
                    onPick = { exercise ->
                        val workout = draft as? GymAiDraft.Workout
                        if (workout != null) {
                            vm.edit(
                                workout.withExercise(
                                    id = exercise.id,
                                    name = exercise.name,
                                    // The row's own tracking type, which decides
                                    // which fields the sheet then asks for.
                                    type = exercise.trackingType,
                                ),
                            )
                        }
                        picking = Picker.None
                    },
                )
            }

            Picker.Food -> ModalBottomSheet(
                onDismissRequest = { picking = Picker.None },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = colors.surfaceRaised,
                contentColor = colors.textPrimary,
                dragHandle = { GymSheetHandle() },
            ) {
                FoodPicker(
                    foods = nutrition.foods,
                    narrowTo = (draft as? GymAiDraft.FoodEntry)
                        ?.reading?.food?.candidateIds.orEmpty(),
                    initialQuery = (draft as? GymAiDraft.FoodEntry)?.reading?.food?.said.orEmpty(),
                    onPick = { food ->
                        val entry = draft as? GymAiDraft.FoodEntry
                        if (entry != null) {
                            vm.edit(
                                entry.copy(
                                    foodId = food.id,
                                    foodName = food.name,
                                    // The unit and the amount follow the food,
                                    // through the functions the Add Food screen
                                    // opens with. A unit legal for the old food
                                    // may be meaningless for this one.
                                    unit = com.squid.orbit.feature.gym.domain
                                        .defaultUnitFor(food),
                                    quantityText = trimmed(
                                        com.squid.orbit.feature.gym.domain
                                            .defaultQuantityFor(food),
                                    ),
                                ),
                            )
                        }
                        picking = Picker.None
                    },
                )
            }

            Picker.Date -> GymDatePickerDialog(
                initial = when (draft) {
                    is GymAiDraft.Workout -> draft.date
                    is GymAiDraft.FoodEntry -> draft.date
                },
                onDismiss = { picking = Picker.None },
                onPick = { picked ->
                    vm.edit(
                        when (draft) {
                            is GymAiDraft.Workout -> draft.withDate(picked)
                            is GymAiDraft.FoodEntry -> draft.withDate(picked)
                        },
                    )
                    picking = Picker.None
                },
            )
        }
    }
}

/** Which picker is open. One value rather than three booleans that can disagree. */
private enum class Picker { None, Exercise, Food, Date }

/**
 * The library, searchable, and narrowed first when the sentence was ambiguous.
 *
 * `ExerciseRow` is the component the library screen itself uses, so a row here
 * and a row there are the same row.
 */
@Composable
private fun ExercisePicker(
    exercises: List<Exercise>,
    narrowTo: List<Long>,
    onPick: (Exercise) -> Unit,
) {
    val colors = OrbitTheme.colors
    var query by remember { mutableStateOf("") }

    val shown = remember(exercises, query, narrowTo) {
        val base = if (narrowTo.isNotEmpty() && query.isBlank()) {
            exercises.filter { it.id in narrowTo }
        } else {
            exercises
        }
        if (query.isBlank()) {
            base
        } else {
            base.filter { it.name.contains(query.trim(), ignoreCase = true) }
        }
    }

    GymSheetFrame(
        title = "Choose exercise",
        supporting = if (narrowTo.isNotEmpty() && query.isBlank()) {
            "More than one matched what you said."
        } else {
            null
        },
    ) {
        GymTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search the library",
            leadingIcon = Icons.Rounded.Search,
        )
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            if (shown.isEmpty()) {
                Text(
                    // Never an offer to create it. Adding to the library is a
                    // deliberate act on its own screen.
                    text = "Nothing matches “${query.trim()}”. Add it in the exercise " +
                        "library and it will appear here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            }
            for (exercise in shown) {
                ExerciseRow(exercise = exercise, onClick = { onPick(exercise) })
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

/**
 * The catalogue, ranked by the same function the search box uses.
 *
 * Opens on the word the sentence used, so "ayam" lands on a list of the three
 * kinds of chicken rather than on the whole catalogue.
 */
@Composable
private fun FoodPicker(
    foods: List<Food>,
    narrowTo: List<Long>,
    initialQuery: String,
    onPick: (Food) -> Unit,
) {
    val colors = OrbitTheme.colors
    var query by remember { mutableStateOf(initialQuery) }

    val shown = remember(foods, query, narrowTo) {
        when {
            query.isBlank() && narrowTo.isNotEmpty() -> foods.filter { it.id in narrowTo }
            query.isBlank() -> foods.sortedBy { it.name.lowercase() }
            else -> rankFoods(foods, query)
        }.take(80)
    }

    GymSheetFrame(
        title = "Choose food",
        supporting = if (narrowTo.isNotEmpty() && query.isBlank()) {
            "More than one food matched what you said."
        } else {
            null
        },
    ) {
        GymTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search your food list",
            leadingIcon = Icons.Rounded.Search,
        )
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            if (shown.isEmpty()) {
                Text(
                    // Never an offer to invent it, and never approximate macros.
                    text = "Nothing matches “${query.trim()}”. Add it as a food first and " +
                        "it will appear here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            }
            for (food in shown) {
                FoodRow(food = food, onClick = { onPick(food) })
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

/**
 * Which meal section the clock falls in.
 *
 * The same rough division the day already has on screen, so a sentence with no
 * meal in it lands where the person would have tapped. Editable in the preview,
 * and never a nutrition decision — only which of four headings a row sits under.
 */
private fun mealForNow(hour: Int = java.time.LocalTime.now().hour): MealType = when {
    hour < 11 -> MealType.BREAKFAST
    hour < 16 -> MealType.LUNCH
    hour < 22 -> MealType.DINNER
    else -> MealType.SNACK
}

/** `2.0` reads as `2`. Nobody writes "2.0 biji". */
private fun trimmed(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
