package com.squid.orbit.feature.money.ui.ai

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import com.squid.orbit.feature.money.privacy.HiddenMoneySheet
import com.squid.orbit.feature.money.privacy.moneyPrivacyState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squid.orbit.core.designsystem.component.OrbitBentoTheme
import com.squid.orbit.core.designsystem.component.orbitBentoTokens
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.core.designsystem.theme.OrbitThemeMode
import com.squid.orbit.feature.ai.data.AiGraph
import com.squid.orbit.feature.ai.domain.AiModels
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.money.data.MoneyGraph
import com.squid.orbit.feature.money.data.TxnType
import com.squid.orbit.feature.money.domain.MoneyAiState
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.budgets.SheetHandle
import com.squid.orbit.feature.money.ui.entry.AccountPickerSheet
import com.squid.orbit.feature.money.ui.entry.CategoryPickerSheet
import com.squid.orbit.feature.money.ui.entry.OrbitDatePickerDialog
import java.time.LocalDate

/**
 * The Money AI sheet, wired up.
 *
 * ## Why a host rather than inlining it into MoneyShell
 *
 * Because `MoneyShell` is a tab host, and a sheet with its own view model, its
 * own readiness check and three nested pickers would make that file the place
 * where everything about Money lives. This keeps the whole of Money AI in one
 * directory: the sheet, the view model and the one call that opens it.
 *
 * `MoneyShell` needs one line.
 *
 * ## Where the rows come from
 *
 * [MoneyViewModel]'s state, which is the one live view of the four tables every
 * Money screen already reads. The AI view model is *told* the accounts and
 * categories rather than fetching them, so an id it resolves is an id that was
 * on screen a frame ago — and there is no second subscription to disagree with
 * the first.
 *
 * ## The pickers are Money's own
 *
 * `CategoryPickerSheet` and `AccountPickerSheet` are the components the manual
 * entry form opens, used here unchanged. A category chosen in this sheet and one
 * chosen in that form are chosen from the same list, by the same code, and both
 * hand back a real row.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoneyAiHost(
    moneyViewModel: MoneyViewModel,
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
     * Carried so a seeded draft is built in exactly the state a draft this
     * sheet asked for itself would be. Ignored when [seed] is null.
     */
    seedPrompt: String = "",
    /** Rendered inside the sheet, above the body. The owner label, when routed. */
    header: (@Composable () -> Unit)? = null,
    /** Offered on the success state when there is somewhere to go. */
    onView: (() -> Unit)? = null,
) {
    // Allow only explicit new transaction drafts. MoneyQueryHost guards every read.
    val newEntry = seed?.action is com.squid.orbit.feature.ai.domain.AiAction.AddExpense ||
        seed?.action is com.squid.orbit.feature.ai.domain.AiAction.AddIncome
    if (moneyPrivacyState().hidden && !newEntry) {
        HiddenMoneySheet(onDismiss)
        return
    }
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val dark = remember(context, systemDark) {
        val prefs = context.applicationContext.getSharedPreferences("orbit_appearance", Context.MODE_PRIVATE)
        OrbitThemeMode.fromPreference(prefs.getString("theme", null)).isDark(systemDark)
    }
    val money by moneyViewModel.state.collectAsState()
    val today = remember { LocalDate.now() }

    val vm: MoneyAiViewModel = viewModel(
        factory = MoneyAiViewModel.Factory(
            ai = AiGraph.repository(context),
            money = MoneyGraph.repository(context),
        ),
    )
    val state by vm.state.collectAsState()

    // Re-told whenever the tables change, so an account created in another tab
    // is resolvable here without reopening the sheet.
    LaunchedEffect(money.accounts, money.categories) {
        vm.useLedger(money.accounts, money.categories)
    }

    // Asked once the rows have arrived, because "there are no accounts" is one
    // of the answers and an empty first emission is not that. Never downloads
    // anything: it reads what is on disk and decides what the sheet may offer.
    LaunchedEffect(money.ready) {
        if (money.ready) vm.checkReadiness(AiModels.Default)
    }

    // Handed over once, when the rows it resolves against have arrived. Keyed on
    // the proposal so a second routing into the same open sheet still seeds.
    LaunchedEffect(seed, seedPrompt, money.ready) {
        if (seed != null && money.ready) {
            vm.useProposal(seed.action, seed.corrections, today, seedPrompt)
        }
    }

    var picking by remember { mutableStateOf(Picker.None) }

    val draft = (state as? MoneyAiState.Previewing)?.draft

    OrbitTheme(darkTheme = dark) {
        OrbitBentoTheme(dark = dark) {
            val tokens = orbitBentoTokens
            ModalBottomSheet(
                onDismissRequest = {
                    // Dismissing is cancelling: a generation in flight is stopped and
                    // nothing is written. The one state that refuses is Saving, where
                    // the insert is already out.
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
                MoneyAiSheet(
                    state = state,
                    header = header,
                    onView = onView,
                    accounts = money.accounts,
                    categories = money.categories,
                    today = today,
                    onAsk = { vm.ask(it, today) },
                    onEdit = { vm.edit(it) },
                    onConfirm = { vm.confirm() },
                    onPickAccount = { picking = Picker.Account },
                    onPickCategory = { picking = Picker.Category },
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
        }
    }

    val colors = OrbitTheme.colors

    // The pickers sit outside the sheet rather than inside it: a bottom sheet
    // over a bottom sheet is a Compose fight nobody wins, and the manual form
    // opens them the same way.
    if (draft != null) {
        when (picking) {
            Picker.None -> Unit

            Picker.Account -> com.squid.orbit.feature.money.ui.components.MoneyTheme(tracker = true) {
                val palette = OrbitTheme.colors
                ModalBottomSheet(
                    onDismissRequest = { picking = Picker.None },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    containerColor = palette.backgroundBottom,
                    contentColor = palette.textPrimary,
                    dragHandle = { SheetHandle() },
                ) {
                    AccountPickerSheet(
                        title = "Select account",
                        trackerStyle = true,
                        accounts = money.accounts,
                        // The balance shown beside each wallet comes from the same
                        // `balanceOf` every other screen uses, because the picker
                        // takes the ledger rather than a precomputed map.
                        transactions = money.transactions,
                        selectedId = draft.accountId,
                        onSelect = {
                            vm.edit(draft.withAccount(it.id))
                            picking = Picker.None
                        },
                    )
                }
            }

            Picker.Category -> ModalBottomSheet(
                onDismissRequest = { picking = Picker.None },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = colors.surfaceRaised,
                contentColor = colors.textPrimary,
                dragHandle = { SheetHandle() },
            ) {
                CategoryPickerSheet(
                    // The right pool for the direction, exactly as the manual
                    // form picks it: income categories are not offered for an
                    // expense and the reverse.
                    categories = if (draft.type == TxnType.INCOME) {
                        money.incomeCategories
                    } else {
                        money.expenseCategories
                    },
                    selectedId = draft.categoryId,
                    onSelect = {
                        vm.edit(draft.withCategory(it.id))
                        picking = Picker.None
                    },
                )
            }

            Picker.Date -> OrbitDatePickerDialog(
                initial = draft.date,
                onDismiss = { picking = Picker.None },
                onPick = {
                    vm.edit(draft.withDate(it))
                    picking = Picker.None
                },
            )
        }
    }
}

/** Which picker is open. One value rather than three booleans that can disagree. */
private enum class Picker { None, Account, Category, Date }
