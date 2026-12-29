package com.squid.orbit.feature.money.ui

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.feature.money.ui.components.TuckYellow
import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.feature.money.ui.components.MoneyInk
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DonutSmall
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.TxnType
import com.squid.orbit.feature.money.ui.ai.MoneyAiIcon
import com.squid.orbit.feature.money.ui.budgets.BudgetsScreen
import com.squid.orbit.feature.money.ui.home.MoneyHomeScreen
import com.squid.orbit.feature.money.ui.more.MoreScreen
import com.squid.orbit.feature.money.ui.transactions.TransactionsScreen

/**
 * The four tabs of the Money module.
 *
 * This is a *nested* navigator: the app-level graph treats all of Money as one
 * destination, and the tab bar lives entirely inside it. Full-screen flows — Add
 * Transaction, Summary, the More detail pages — are deliberately app-level
 * routes so they cover the tab bar instead of appearing trapped behind it.
 */
private enum class MoneyTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    Home("tab/home", "Home", Icons.Rounded.Home),
    Transactions("tab/transactions", "Transactions", Icons.Rounded.ReceiptLong),
    Budgets("tab/budgets", "Budgets", Icons.Rounded.DonutSmall),
    More("tab/more", "More", Icons.Rounded.MoreHoriz),
}

@Composable
fun MoneyShell(
    viewModel: MoneyViewModel,
    onExitMoney: () -> Unit,
    onAddTransaction: (TxnType) -> Unit,
    onOpenSummary: () -> Unit,
    onOpenUtility: (String) -> Unit,
    onOpenAccount: (Long) -> Unit,
    onAddAccount: () -> Unit,
    onManageAccounts: () -> Unit,
    onOpenBudget: (Long) -> Unit,
    onCreateBudget: () -> Unit,
    onEditBudget: (Long) -> Unit,
    onOpenTransaction: (Long) -> Unit,
    onAskOrbit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val tabNav = rememberNavController()
    val backStack by tabNav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination


    MoneyBackground() {
        Box(modifier = modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f)) {
                    NavHost(
                        navController = tabNav,
                        startDestination = MoneyTab.Home.route,
                        // Tabs cross-fade. A slide would imply a hierarchy the
                        // four tabs do not have.
                        enterTransition = { fadeIn(tween(220)) },
                        exitTransition = { fadeOut(tween(160)) },
                        popEnterTransition = { fadeIn(tween(220)) },
                        popExitTransition = { fadeOut(tween(160)) },
                    ) {
                        composable(MoneyTab.Home.route) {
                            MoneyHomeScreen(
                                viewModel = viewModel,
                                onExitMoney = onExitMoney,
                                onSeeAllTransactions = { tabNav.switchTo(MoneyTab.Transactions) },
                                onOpenBudgets = { tabNav.switchTo(MoneyTab.Budgets) },
                                onOpenBudget = onOpenBudget,
                                onCreateBudget = onCreateBudget,
                                onOpenAccount = onOpenAccount,
                                onAddAccount = onAddAccount,
                                onManageAccounts = onManageAccounts,
                                onOpenTransaction = onOpenTransaction,
                            )
                        }
                        composable(MoneyTab.Transactions.route) {
                            TransactionsScreen(
                                onBack = { tabNav.switchTo(MoneyTab.Home) },
                                viewModel = viewModel,
                                onOpenTransaction = onOpenTransaction,
                            )
                        }
                        composable(MoneyTab.Budgets.route) {
                            BudgetsScreen(
                                onBack = { tabNav.switchTo(MoneyTab.Home) },
                                viewModel = viewModel,
                                onOpenBudget = onOpenBudget,
                                onCreateBudget = onCreateBudget,
                                onEditBudget = onEditBudget,
                            )
                        }
                        composable(MoneyTab.More.route) {
                            MoreScreen(
                                onBack = { tabNav.switchTo(MoneyTab.Home) },
                                onOpenSummary = onOpenSummary,
                                onOpenAccounts = onManageAccounts,
                                onOpenUtility = onOpenUtility,
                            )
                        }
                    }
                }

                MoneyTabBar(
                    tabs = MoneyTab.entries,
                    isSelected = { tab ->
                        currentRoute?.hierarchy?.any { it.route == tab.route } == true
                    },
                    onSelect = { tabNav.switchTo(it) },
                )
            }

            Row(
                modifier = Modifier.align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(end = 20.dp, bottom = 102.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AskOrbitButton(onClick = onAskOrbit)
                Spacer(Modifier.size(16.dp))
                AddTransactionFab(onClick = { onAddTransaction(TxnType.EXPENSE) })
            }
        }
    }

}

private fun androidx.navigation.NavHostController.switchTo(tab: MoneyTab) {
    navigate(tab.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * Custom tab bar rather than Material's `NavigationBar`: the default carries its
 * own elevation, indicator shape and colour roles, none of which match Orbit.
 * Selection here is a soft accent capsule behind the icon.
 */
@Composable
private fun MoneyTabBar(
    tabs: List<MoneyTab>,
    isSelected: (MoneyTab) -> Boolean,
    onSelect: (MoneyTab) -> Unit,
) {
    val colors = OrbitTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface.copy(alpha = 0.96f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.hairline),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                MoneyTabItem(
                    tab = tab,
                    selected = isSelected(tab),
                    onClick = { onSelect(tab) },
                )
            }
        }
    }
}

@Composable
private fun MoneyTabItem(tab: MoneyTab, selected: Boolean, onClick: () -> Unit) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }


    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(2.dp, if (selected) MoneyInk else Color.Transparent, RoundedCornerShape(8.dp))
            .background(if (selected) { if (colors.isDark) colors.money else TuckYellow } else Color.Transparent)
            .clickable(
                interactionSource = interaction,
                indication = OriginFill(),
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 3.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = tab.label,
                tint = if (selected) MoneyInk else colors.textTertiary,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = tab.label,
            style = MaterialTheme.typography.bodySmall,
            color = if (selected) MoneyInk else colors.textTertiary,
        )
    }
}

/**
 * Ask Orbit: a compact sparkle beside the + rather than a chat tab.
 *
 * Deliberately secondary — smaller, quieter, and above the primary action. The
 * model is a shortcut for the times when saying it is faster than typing it,
 * and a feature that announced itself more loudly than the form that always
 * works would be overselling a 1.7B model.
 */
@Composable
private fun AskOrbitButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = OrbitMotion.PressSpring,
        label = "askScale",
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .size(46.dp)
            .orbitHardShadow(RoundedCornerShape(9.dp), MoneyInk, 4.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(colors.surfaceElevated)
            .border(2.dp, colors.hairlineStrong, RoundedCornerShape(9.dp))
            .clickable(
                interactionSource = interaction,
                indication = OriginFill(),
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = MoneyAiIcon,
            contentDescription = "Ask Orbit",
            tint = colors.money,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** The one primary action in the module. */
@Composable
private fun AddTransactionFab(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = OrbitMotion.PressSpring,
        label = "fabScale",
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .size(56.dp)
            .orbitHardShadow(RoundedCornerShape(9.dp), MoneyInk, 4.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (colors.isDark) colors.money else TuckYellow)
            .border(1.dp, colors.hairlineStrong, RoundedCornerShape(9.dp))
            .clickable(
                interactionSource = interaction,
                indication = OriginFill(),
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = "Add transaction",
            tint = MoneyInk,
            modifier = Modifier.size(26.dp),
        )
    }
}
