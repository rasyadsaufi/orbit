package com.squid.orbit.feature.money

import com.squid.orbit.feature.money.privacy.MoneyPrivacyGate
import com.squid.orbit.feature.money.ui.components.MoneyTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import com.squid.orbit.feature.money.data.MoneyGraph
import com.squid.orbit.feature.money.data.TxnType
import com.squid.orbit.feature.money.domain.entryTypeForAdd
import com.squid.orbit.feature.money.ui.MoneyShell
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.accounts.AccountDetailScreen
import com.squid.orbit.feature.money.ui.accounts.AccountEditorScreen
import com.squid.orbit.feature.money.ui.accounts.AccountsManagementScreen
import com.squid.orbit.feature.money.ui.budgets.BudgetDetailScreen
import com.squid.orbit.feature.money.ui.budgets.BudgetEditorScreen
import com.squid.orbit.feature.money.ui.entry.TransactionEditorScreen
import com.squid.orbit.feature.money.ui.more.MoneyUtilityScreen
import com.squid.orbit.feature.money.ui.summary.SummaryScreen
import com.squid.orbit.feature.money.ui.transactions.TransactionsScreen

/**
 * The Money module's public surface.
 *
 * To the rest of the app, Money is a single destination: `OrbitNavHost` calls
 * [moneyScreen] and knows nothing about what is inside.
 *
 * ## Why a nested graph
 *
 * The four tabs live in an inner `NavHost` inside [MoneyShell] so the tab bar
 * persists while switching between them. The flows that should *cover* the tab
 * bar — adding a transaction, the summary, and everything under Accounts — are
 * destinations of this graph instead, one level up.
 *
 * ## Why the ViewModel is scoped to the graph
 *
 * [MoneyViewModel] is obtained against the graph's own back-stack entry, so every
 * screen in the module shares one instance and one set of database flows. Create
 * an account in the editor and the rail behind it is already correct — no
 * refreshing, no result passing.
 *
 * ## Route naming
 *
 * Account and budget routes use a hyphenated prefix (`money/account-new`,
 * `money/accounts-manage`, `money/budget-new`) rather than a path segment under
 * `money/account/` or `money/budget/`, so a literal like "new" can never be
 * matched as an `{accountId}` or `{budgetId}` argument.
 *
 * There is exactly one management destination. The earlier "select accounts"
 * screen was replaced rather than kept alongside, so Home's *Manage*, More →
 * *Accounts* and the New Account pencil all land in the same place.
 */
const val MoneyRoute = "money"

private const val TabsRoute = "money/tabs"
private const val AddRoute = "money/add/{type}?accountId={accountId}&budgetId={budgetId}"
private const val SummaryRoute = "money/summary"
private const val UtilityRoute = "money/utility/{key}"
private const val AccountsManageRoute = "money/accounts-manage"
private const val AccountNewRoute = "money/account-new"
private const val AccountDetailRoute = "money/account/{accountId}"
private const val AccountEditRoute = "money/account/{accountId}/edit"
private const val AccountTxnsRoute = "money/account/{accountId}/transactions"
private const val BudgetNewRoute = "money/budget-new"
private const val BudgetDetailRoute = "money/budget/{budgetId}"
private const val BudgetEditRoute = "money/budget/{budgetId}/edit"
private const val TxnEditRoute = "money/transaction/{txnId}/edit"

private const val ArgType = "type"
private const val ArgKey = "key"
private const val ArgAccountId = "accountId"
private const val ArgBudgetId = "budgetId"
private const val ArgTxnId = "txnId"

/** Sentinel for "no account was preselected" — Bundle has no nullable Long. */
private const val NoAccount = -1L

/** Same trick for the budget a transaction is being added to. */
private const val NoBudget = -1L

fun NavController.navigateToMoney(navOptions: NavOptions? = null) {
    navigate(MoneyRoute, navOptions)
}

fun NavController.navigateToExpense() {
    navigate("money/add/${TxnType.EXPENSE.name}") { launchSingleTop = true }
}

fun NavGraphBuilder.moneyScreen(
    navController: NavHostController,
    onExitMoney: () -> Unit,
    onAskOrbit: () -> Unit,
) {
    navigation(route = MoneyRoute, startDestination = TabsRoute) {

        moneyDestination(route = TabsRoute) { entry ->
            MoneyShell(
                viewModel = entry.moneyViewModel(navController),
                onExitMoney = onExitMoney,
                onAddTransaction = { type -> navController.navigate("money/add/${type.name}") },
                onOpenSummary = { navController.navigate(SummaryRoute) },
                onOpenUtility = { key -> navController.navigate("money/utility/$key") },
                onOpenAccount = { id -> navController.navigate("money/account/$id") },
                onAddAccount = { navController.navigate(AccountNewRoute) },
                onManageAccounts = { navController.navigate(AccountsManageRoute) },
                onOpenBudget = { id -> navController.navigate("money/budget/$id") },
                onCreateBudget = { navController.navigate(BudgetNewRoute) },
                onEditBudget = { id -> navController.navigate("money/budget/$id/edit") },
                onOpenTransaction = { id -> navController.navigate("money/transaction/$id/edit") },
                onAskOrbit = onAskOrbit,
            )
        }

        moneyDestination(
            route = AddRoute,
            arguments = listOf(
                navArgument(ArgType) { type = NavType.StringType },
                navArgument(ArgAccountId) {
                    type = NavType.LongType
                    defaultValue = NoAccount
                },
                navArgument(ArgBudgetId) {
                    type = NavType.LongType
                    defaultValue = NoBudget
                },
            ),
        ) { entry ->
            val requested = entry.arguments?.getString(ArgType)
            val txnType = runCatching { TxnType.valueOf(requested ?: "") }
                .getOrDefault(TxnType.EXPENSE)
            val preselected = entry.arguments
                ?.getLong(ArgAccountId, NoAccount)
                ?.takeIf { it != NoAccount }
            val preselectedBudget = entry.arguments
                ?.getLong(ArgBudgetId, NoBudget)
                ?.takeIf { it != NoBudget }

            TransactionEditorScreen(
                viewModel = entry.moneyViewModel(navController),
                initialType = txnType,
                onDone = { navController.popBackStack() },
                preselectedAccountId = preselected,
                preselectedBudgetId = preselectedBudget,
            )
        }

        moneyDestination(route = SummaryRoute) { entry ->
            SummaryScreen(
                viewModel = entry.moneyViewModel(navController),
                onBack = { navController.popBackStack() },
            )
        }

        moneyDestination(
            route = UtilityRoute,
            arguments = listOf(navArgument(ArgKey) { type = NavType.StringType }),
        ) { entry ->
            MoneyUtilityScreen(
                viewModel = entry.moneyViewModel(navController),
                utilityKey = entry.arguments?.getString(ArgKey).orEmpty(),
                onBack = { navController.popBackStack() },
            )
        }

        // ------------------------------------------------------------ accounts

        moneyDestination(route = AccountsManageRoute) { entry ->
            AccountsManagementScreen(
                viewModel = entry.moneyViewModel(navController),
                onBack = { navController.popBackStack() },
                onAddAccount = { navController.navigate(AccountNewRoute) },
                onEditAccount = { id -> navController.navigate("money/account/$id/edit") },
                onOpenAccount = { id -> navController.navigate("money/account/$id") },
            )
        }

        moneyDestination(route = AccountNewRoute) { entry ->
            AccountEditorScreen(
                viewModel = entry.moneyViewModel(navController),
                accountId = null,
                onDone = { navController.popBackStack() },
                // The pencil manages all accounts; it never edits this form.
                // launchSingleTop stops New Account → manage → + → New Account
                // stacking a second copy of the same screen.
                onManageAccounts = {
                    navController.navigate(AccountsManageRoute) { launchSingleTop = true }
                },
            )
        }

        moneyDestination(
            route = AccountDetailRoute,
            arguments = listOf(navArgument(ArgAccountId) { type = NavType.LongType }),
        ) { entry ->
            val id = entry.arguments?.getLong(ArgAccountId) ?: NoAccount
            AccountDetailScreen(
                viewModel = entry.moneyViewModel(navController),
                accountId = id,
                onBack = { navController.popBackStack() },
                onEdit = { navController.navigate("money/account/$id/edit") },
                onAddTransaction = {
                    navController.navigate("money/add/${TxnType.EXPENSE.name}?accountId=$id")
                },
                onViewTransactions = { navController.navigate("money/account/$id/transactions") },
            )
        }

        moneyDestination(
            route = AccountEditRoute,
            arguments = listOf(navArgument(ArgAccountId) { type = NavType.LongType }),
        ) { entry ->
            AccountEditorScreen(
                viewModel = entry.moneyViewModel(navController),
                accountId = entry.arguments?.getLong(ArgAccountId),
                onDone = { navController.popBackStack() },
                onManageAccounts = {
                    navController.navigate(AccountsManageRoute) { launchSingleTop = true }
                },
            )
        }

        moneyDestination(
            route = AccountTxnsRoute,
            arguments = listOf(navArgument(ArgAccountId) { type = NavType.LongType }),
        ) { entry ->
            TransactionsScreen(
                viewModel = entry.moneyViewModel(navController),
                accountFilterId = entry.arguments?.getLong(ArgAccountId),
                onBack = { navController.popBackStack() },
                onOpenTransaction = { txnId ->
                    navController.navigate("money/transaction/$txnId/edit")
                },
            )
        }

        // ------------------------------------------------------------- budgets

        moneyDestination(route = BudgetNewRoute) { entry ->
            BudgetEditorScreen(
                viewModel = entry.moneyViewModel(navController),
                budgetId = null,
                onDone = { navController.popBackStack() },
            )
        }

        moneyDestination(
            route = BudgetDetailRoute,
            arguments = listOf(navArgument(ArgBudgetId) { type = NavType.LongType }),
        ) { entry ->
            val id = entry.arguments?.getLong(ArgBudgetId) ?: NoBudget
            val viewModel = entry.moneyViewModel(navController)
            val budget = viewModel.state.collectAsState().value.budgetOf(id)

            BudgetDetailScreen(
                viewModel = viewModel,
                budgetId = id,
                onBack = { navController.popBackStack() },
                onEdit = { navController.navigate("money/budget/$id/edit") },
                // The + reuses the one Add Transaction screen, with the direction
                // and the budget already chosen — savings budgets take income,
                // expense budgets take expenses.
                onAddTransaction = {
                    val entryType = budget?.entryTypeForAdd() ?: TxnType.EXPENSE
                    navController.navigate("money/add/${entryType.name}?budgetId=$id")
                },
                onOpenTransaction = { txnId ->
                    navController.navigate("money/transaction/$txnId/edit")
                },
            )
        }

        // ---------------------------------------------------------- transactions

        /*
         * The id is the argument, never the row: the editor reads the
         * authoritative record from the shared state, so it can never show a
         * stale copy that navigation carried across.
         */
        moneyDestination(
            route = TxnEditRoute,
            arguments = listOf(navArgument(ArgTxnId) { type = NavType.LongType }),
        ) { entry ->
            TransactionEditorScreen(
                viewModel = entry.moneyViewModel(navController),
                initialType = TxnType.EXPENSE,
                editingId = entry.arguments?.getLong(ArgTxnId),
                onDone = { navController.popBackStack() },
            )
        }

        moneyDestination(
            route = BudgetEditRoute,
            arguments = listOf(navArgument(ArgBudgetId) { type = NavType.LongType }),
        ) { entry ->
            BudgetEditorScreen(
                viewModel = entry.moneyViewModel(navController),
                budgetId = entry.arguments?.getLong(ArgBudgetId),
                onDone = { navController.popBackStack() },
            )
        }
    }
}

/**
 * Resolves the one [MoneyViewModel] shared by the whole module, scoped to the
 * Money graph's back-stack entry so it is cleared when you leave Money entirely.
 */
@Composable
private fun NavBackStackEntry.moneyViewModel(navController: NavHostController): MoneyViewModel {
    val graphEntry = remember(this) { navController.getBackStackEntry(MoneyRoute) }
    val context = LocalContext.current.applicationContext
    val factory = remember(context) {
        MoneyViewModel.Factory(MoneyGraph.repository(context))
    }
    return viewModel(viewModelStoreOwner = graphEntry, factory = factory)
}

private fun NavGraphBuilder.moneyDestination(
    route: String,
    arguments: List<androidx.navigation.NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) = composable(route = route, arguments = arguments) { entry ->
    MoneyTheme(tracker = true) {
        if (route == TabsRoute || route == UtilityRoute || route == AccountsManageRoute || route == AccountTxnsRoute) {
            content(entry)
        } else {
            val controller = androidx.compose.ui.platform.LocalContext.current
            MoneyPrivacyGate(
                onBack = { (controller as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.onBackPressed() },
            ) { content(entry) }
        }
    }
}
