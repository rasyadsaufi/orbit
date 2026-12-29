package com.squid.orbit.feature.gym.ui.ai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.gym.data.GymGraph
import com.squid.orbit.feature.gym.domain.GymAiSurface
import com.squid.orbit.feature.gym.ui.GymViewModel
import com.squid.orbit.feature.gym.ui.nutrition.NutritionViewModel

/**
 * Gym and Nutrition's side of the global Ask Orbit handoff.
 *
 * ## What this is for
 *
 * [GymAiHost] needs three things the app layer cannot supply: a [GymViewModel],
 * a [NutritionViewModel] and a [GymAiSurface]. The first two are the live views
 * of the Gym tables, scoped inside the Gym module to the Gym nav graph; the app
 * level has no Gym graph to scope to and must not be given one, because the
 * whole point of the routing layer is that it knows no feature's repository.
 *
 * So Gym supplies them. This file is wiring that lives *inside* the Gym feature,
 * names Gym's own graph, and hands the app layer back a composable it can call
 * with nothing but a proposal.
 *
 * It is the minimum reusable host seam rather than a second preview: no UI here,
 * no draft, no validation, no save. Everything below this call is the same code
 * the Gym and Nutrition sparkles run — the same sheet, the same exercise and
 * food pickers, the same tracking-mode logic, and the same refusal to invent a
 * calorie.
 *
 * ## The surface comes from the action, not from a screen
 *
 * One request, one action, and the action already says which half of Gym it
 * belongs to: `add_workout_set` is Training and `add_food_log` is Nutrition. So
 * the surface is read off the action rather than asked for, which is the same
 * rule `AskOrbitRouter` uses to get here in the first place and means the global
 * flow cannot land a food log on the training surface.
 *
 * Anything else reaching this file is a routing bug, not a user error: the
 * router sends only those two actions here. [GymAiSurface.Training] is the
 * fallback because an unexpected action produces no draft on either surface, and
 * the sheet then says it did not understand — which is true — rather than
 * crashing.
 *
 * ## The cost, stated
 *
 * This creates a second [GymViewModel] and a second [NutritionViewModel] for as
 * long as the sheet is open, so those Room flows are briefly collected twice.
 * Both copies read the same database and neither writes, so there is nothing to
 * drift; it is a little redundant work while a bottom sheet is on screen, in
 * exchange for the app layer holding no repository at all. That trade is the
 * right way round.
 */
@Composable
fun GymAiProposalHost(
    proposal: AiProposal,
    /**
     * The sentence [proposal] was read from.
     *
     * Required rather than defaulted, because the food draft reads it: a
     * caller that forgets it silently loses the "there may be more foods"
     * warning, which is the one thing about this handoff that can lose data.
     */
    prompt: String,
    onDismiss: () -> Unit,
    onOpenOfflineAi: () -> Unit,
    header: (@Composable () -> Unit)? = null,
    onView: (() -> Unit)? = null,
) {
    val context = LocalContext.current

    val gymViewModel: GymViewModel = viewModel(
        factory = GymViewModel.Factory(GymGraph.repository(context)),
    )
    val nutritionViewModel: NutritionViewModel = viewModel(
        factory = NutritionViewModel.Factory(GymGraph.nutritionRepository(context)),
    )

    val surface = remember(proposal.action) { surfaceFor(proposal.action) }

    GymAiHost(
        gymViewModel = gymViewModel,
        nutritionViewModel = nutritionViewModel,
        surface = surface,
        onDismiss = onDismiss,
        onOpenOfflineAi = onOpenOfflineAi,
        // The one thing that makes this a handoff rather than a second ask.
        seed = proposal,
        seedPrompt = prompt,
        header = header,
        onView = onView,
    )
}

/**
 * Which half of Gym an action belongs to.
 *
 * Exhaustive on purpose rather than `if (action is AddFoodLog)`: when a future
 * action is added to [AiAction] this `when` stops compiling until somebody
 * decides which surface it belongs on, in the same way `AskOrbitRouter.ownerOf`
 * stops compiling until somebody decides which feature owns it.
 *
 * That is not a hypothetical. Phase 6's four query actions landed here as a
 * compile error, which is the mechanism working — though it worked late, because
 * this is a Compose file and the off-device harness cannot compile one, so the
 * error surfaced on the device rather than in a test run. The lesson recorded
 * next to the rule: an exhaustive `when` in a UI file is still worth having, but
 * only the real build enforces it.
 *
 * The query actions never arrive. `AskOrbitHost` sends a question to
 * [com.squid.orbit.feature.gym.ui.ai.GymQueryHost] before the write dispatch is
 * reached, and this host only ever receives a write. They are listed because
 * Kotlin requires it, and they are listed where they honestly belong — a food
 * question with Nutrition, a training question with Training — so that if the
 * routing ever does change, the surface is already right.
 */
private fun surfaceFor(action: AiAction): GymAiSurface = when (action) {
    is AiAction.AddFoodLog,
    is AiAction.QueryNutrition,
    -> GymAiSurface.Nutrition

    is AiAction.AddWorkoutSet,
    is AiAction.QueryGym,
    -> GymAiSurface.Training

    is AiAction.AddExpense,
    is AiAction.AddIncome,
    is AiAction.AddNote,
    is AiAction.AddEvent,
    is AiAction.AddBringList,
    is AiAction.AddChecklist,
    is AiAction.SuggestItems,
    is AiAction.QueryMoney,
    is AiAction.QueryNotes,
    AiAction.None,
    -> GymAiSurface.Training
}
