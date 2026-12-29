package com.squid.orbit.feature.money.ui.ai

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.money.data.MoneyGraph
import com.squid.orbit.feature.money.ui.MoneyViewModel

/**
 * Money's side of the global Ask Orbit handoff.
 *
 * ## What this is for
 *
 * [MoneyAiHost] needs a [MoneyViewModel] — the live view of the four Money
 * tables that every Money screen reads — and inside the Money module that
 * instance is scoped to the Money nav graph. Global Ask Orbit is at the app
 * level, where there is no Money graph to scope to, and it must not be given
 * one: the whole point of the routing layer is that it knows no feature's
 * repository.
 *
 * So Money supplies it. This file is eleven lines of wiring that lives *inside*
 * the Money feature, names Money's own graph, and hands the app layer back a
 * composable it can call with nothing but a proposal.
 *
 * It is the "minimum reusable host seam" rather than a second preview: there is
 * no UI here, no draft, no validation and no save. Everything below this call
 * is the same code the Money sparkle runs.
 *
 * ## The cost, stated
 *
 * This creates a second [MoneyViewModel] for as long as the sheet is open, so
 * the four Room flows are briefly collected twice. Both copies read the same
 * database and neither writes, so there is nothing to drift; it is a little
 * redundant work while a bottom sheet is on screen, in exchange for the app
 * layer holding no repository at all. That trade is the right way round.
 */
@Composable
fun MoneyAiProposalHost(
    proposal: AiProposal,
    /** The sentence [proposal] was read from. See `MoneyAiHost.seedPrompt`. */
    prompt: String,
    onDismiss: () -> Unit,
    onOpenOfflineAi: () -> Unit,
    header: (@Composable () -> Unit)? = null,
    onView: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val moneyViewModel: MoneyViewModel = viewModel(
        factory = MoneyViewModel.Factory(MoneyGraph.repository(context)),
    )

    MoneyAiHost(
        moneyViewModel = moneyViewModel,
        onDismiss = onDismiss,
        onOpenOfflineAi = onOpenOfflineAi,
        // The one thing that makes this a handoff rather than a second ask.
        seed = proposal,
        seedPrompt = prompt,
        header = header,
        onView = onView,
    )
}
