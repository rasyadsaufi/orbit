package com.squid.orbit.ask

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squid.orbit.core.designsystem.component.OrbitBentoTheme
import com.squid.orbit.core.designsystem.component.orbitBentoTokens
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.core.designsystem.theme.OrbitThemeMode
import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.gym.ui.ai.GymAiProposalHost
import com.squid.orbit.feature.gym.ui.ai.GymQueryHost
import com.squid.orbit.feature.money.ui.ai.MoneyAiProposalHost
import com.squid.orbit.feature.money.ui.ai.MoneyQueryHost
import com.squid.orbit.feature.notes.ui.ai.NotesAiProposalHost
import com.squid.orbit.feature.notes.ui.ai.NotesQueryHost

/**
 * The one global Ask Orbit entry point, wired up.
 *
 * ## What this file is
 *
 * The only place in Orbit that knows all four features at once — and the only
 * place that is allowed to. It is at the app level, beside `navigation`, for the
 * same reason `OrbitNavHost` is: something has to be able to name every
 * destination, and the choice is whether that is one file or four features
 * importing each other.
 *
 * Money does not know Gym exists. Gym does not know Notes exists. This knows all
 * of them, holds none of their repositories, and performs none of their saves.
 *
 * ## The handoff
 *
 * Two states, two things on screen:
 *
 * - Anything but [AskOrbitState.Routed] — the global sheet, asking or working or
 *   explaining a failure.
 * - [AskOrbitState.Routed] — the **owning feature's own** proposal host, mounted
 *   over it, seeded with the proposal that was already inferred. Everything from
 *   that point is the feature's: its preview, its pickers, its validation, its
 *   Confirm, its save path, its tests.
 *
 * There is no third branch, and in particular no global preview, no global
 * Confirm and no global write. [AskOrbitViewModel] holds one dependency and it
 * is `AiRepository`.
 *
 * ## Exhaustive by construction
 *
 * [RoutedFeatureHost] is a `when` over [AskOwner] with no `else`. Adding an
 * owner to that enum — which is what adding a feature to Ask Orbit means —
 * stops this file compiling until somebody says what to mount. That is the
 * other half of the §24 rule: `AskOrbitRouter.ownerOf` refuses to compile
 * without an owner for a new action, and this refuses to compile without a host
 * for a new owner.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AskOrbitHost(
    onDismiss: () -> Unit,
    onOpenOfflineAi: () -> Unit,
    onOpenCloudSettings: () -> Unit,
    suggestedModule: CloudModule?,
    /** Where "View in Money" goes. Null when the caller has nowhere to send them. */
    onOpenMoney: (() -> Unit)? = null,
    onOpenGym: (() -> Unit)? = null,
    onOpenNotes: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val dark = remember(context, systemDark) {
        val prefs = context.applicationContext.getSharedPreferences("orbit_appearance", Context.MODE_PRIVATE)
        OrbitThemeMode.fromPreference(prefs.getString("theme", null)).isDark(systemDark)
    }

    val tokenStore = remember(context) { CloudTokenStore(context) }
    val preferences = remember(context) { CloudAskPreferences(context) }
    var hasToken by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Boolean?>(null) }
    LaunchedEffect(tokenStore) {
        hasToken = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                tokenStore.read() != null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }
    val vm: AskOrbitViewModel = viewModel(
        factory = AskOrbitViewModel.Factory(tokens = tokenStore, preferences = preferences),
    )
    val state by vm.state.collectAsState()


    val routed = state as? AskOrbitState.Routed

    // One sheet at a time. The global sheet is replaced by the feature's rather
    // than layered under it: an empty bottom sheet behind a full one is a strip
    // of surface nobody can explain, and the feature's own dismissal closes the
    // whole interaction anyway.
    if (routed == null) {
        OrbitBentoTheme(dark = dark) {
            val tokens = orbitBentoTokens
            ModalBottomSheet(
                onDismissRequest = {
                    // Cancelling a global generation stops it and writes nothing —
                    // this machine has no save to undo.
                    vm.cancel()
                    onDismiss()
                },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                containerColor = tokens.background,
                contentColor = tokens.text,
                dragHandle = {
                    Box(
                        modifier = Modifier
                            .padding(top = 12.dp, bottom = 6.dp)
                            .width(40.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(tokens.outline.copy(alpha = 0.35f)),
                    )
                },
            ) {
                AskOrbitSheet(
                    state = state,
                    onCloudAsk = { prompt -> vm.askCloudAuto(prompt, suggestedModule) },
                    onQuickAsk = { prompt, action -> vm.askQuickLocal(prompt, action) },
                    preferences = preferences,
                    hasToken = hasToken,
                    cloudAuthFailure = vm.cloudAuthFailure,
                    onOpenCloudSettings = {
                        vm.reset()
                        onDismiss()
                        onOpenCloudSettings()
                    },
                    onCancel = {
                        vm.cancel()
                        onDismiss()
                    },
                    onRetry = { vm.retry() },
                    onEdit = { vm.reset() },
                    onOpenOfflineAi = {
                        onDismiss()
                        onOpenOfflineAi()
                    },
                )
            }
        }
    } else {
        RoutedFeatureHost(
            routed = routed,
            onOpenOfflineAi = {
                onDismiss()
                onOpenOfflineAi()
            },
            // Dismissing the feature's sheet clears the routed state and closes
            // the whole thing: one close, as it reads on screen.
            onFeatureDismiss = {
                vm.reset()
                onDismiss()
            },
            onOpenMoney = onOpenMoney,
            onOpenGym = onOpenGym,
            onOpenNotes = onOpenNotes,
        )
    }
}

/**
 * Mounts the feature that owns this proposal.
 *
 * The whole routing decision, as four lines. Each call is the feature's own
 * seam — a composable that lives inside that feature, builds its own view models
 * from its own graph, and opens the same sheet that feature's sparkle opens.
 *
 * The `header` each one gets is the label, so a preview that opened from Home
 * says which part of the app it is about to write to. `onView` is only passed
 * when the caller actually has somewhere to navigate.
 */
@Composable
private fun RoutedFeatureHost(
    routed: AskOrbitState.Routed,
    onOpenOfflineAi: () -> Unit,
    onFeatureDismiss: () -> Unit,
    onOpenMoney: (() -> Unit)?,
    onOpenGym: (() -> Unit)?,
    onOpenNotes: (() -> Unit)?,
) {
    val proposal = routed.proposal
    val route = routed.route
    val header: @Composable () -> Unit = { RouteLabel(route) }

    /*
     * A question and a record are the same routing decision taken twice: who
     * owns it, and what to do with it. The owner picks the feature; the intent
     * picks between that feature's draft-and-Confirm preview and its read-only
     * result card.
     *
     * The query side has no `onOpenOfflineAi` and no seed, because it runs no
     * model: by the time this composes, the single inference is already over
     * and what is left is a database read.
     */
    if (route.isQuery) {
        when (val action = proposal.action) {
            is AiAction.QueryMoney -> MoneyQueryHost(
                action = action,
                onDismiss = onFeatureDismiss,
                onView = onOpenMoney,
            )

            is AiAction.QueryNotes -> NotesQueryHost(
                action = action,
                onDismiss = onFeatureDismiss,
                onView = onOpenNotes,
            )

            // One host for both halves of Gym, as with the logging sheet.
            is AiAction.QueryGym, is AiAction.QueryNutrition -> GymQueryHost(
                action = action,
                onDismiss = onFeatureDismiss,
                onView = onOpenGym,
            )

            // Unreachable: `isQuery` is true for exactly the four above, by
            // `AskOrbitRouter.intentOf`. Rendering nothing is the safe reading
            // of a state that should not exist.
            else -> Unit
        }
        return
    }

    when (route.owner) {
        AskOwner.Money -> MoneyAiProposalHost(
            proposal = proposal,
            prompt = routed.prompt,
            onDismiss = onFeatureDismiss,
            onOpenOfflineAi = onOpenOfflineAi,
            header = header,
            onView = onOpenMoney,
        )

        AskOwner.Notes -> NotesAiProposalHost(
            proposal = proposal,
            prompt = routed.prompt,
            onDismiss = onFeatureDismiss,
            onOpenOfflineAi = onOpenOfflineAi,
            header = header,
            onView = onOpenNotes,
        )

        // One host for both halves of Gym. It reads the surface off the action,
        // so there is nothing to choose here.
        AskOwner.Gym, AskOwner.Nutrition -> GymAiProposalHost(
            proposal = proposal,
            // The sentence travels with the proposal: Gym's food draft reads
            // it, so dropping it here would lose a warning on this route only.
            prompt = routed.prompt,
            onDismiss = onFeatureDismiss,
            onOpenOfflineAi = onOpenOfflineAi,
            header = header,
            onView = onOpenGym,
        )

        // Unreachable: the machine only reaches Routed when `owner.isRoutable`,
        // and None is the one owner that is not. Rendering nothing is the safe
        // reading of a state that should not exist, rather than guessing a
        // feature to send it to — the `else → Notes` fallback this phase
        // explicitly does not have.
        AskOwner.None -> Unit
    }
}

/**
 * "MONEY · Expense", above the feature's preview.
 *
 * Shown because the person asked from Home and did not choose a feature: the
 * routing decision was Orbit's, so the routing decision is on screen, in the
 * owner's own accent, above a preview they can still cancel.
 */
@Composable
private fun RouteLabel(route: AskRoute) {
    val colors = OrbitTheme.colors
    val accent = accentFor(route.owner)

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = route.owner.label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = accent,
        )
        if (route.kind.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = "·",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = route.kind,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
        }
    }
}

/**
 * The owner's colour.
 *
 * Lives here, in the file that draws it, rather than on [AskOwner]: the router
 * is a pure table and a `Color` would drag Compose into it for no benefit.
 *
 * Nutrition has no accent of its own — it is a tab inside Gym — so it takes
 * Gym's, which is also why the two owners mount the same host above.
 */
@Composable
private fun accentFor(owner: AskOwner): Color {
    val colors = OrbitTheme.colors
    return when (owner) {
        AskOwner.Money -> colors.money
        AskOwner.Gym, AskOwner.Nutrition -> colors.gym
        AskOwner.Notes -> colors.notes
        AskOwner.None -> colors.textSecondary
    }
}
