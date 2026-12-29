package com.squid.orbit.feature.money.ui.home

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.feature.money.privacy.BalancePrivacyEye
import com.squid.orbit.feature.money.privacy.maskedAmount
import com.squid.orbit.feature.money.privacy.moneyPrivacyState
import com.squid.orbit.feature.money.ui.components.MoneyInk
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.balanceOf
import com.squid.orbit.feature.money.domain.balanceSeriesForAccounts
import com.squid.orbit.feature.money.domain.countFor
import com.squid.orbit.feature.money.domain.formatCents
import com.squid.orbit.feature.money.domain.totalsByCurrency
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.components.AccountCard
import com.squid.orbit.feature.money.ui.components.AddAccountCard
import com.squid.orbit.feature.money.ui.components.BalanceTrendChart
import com.squid.orbit.feature.money.ui.components.BudgetCard
import com.squid.orbit.feature.money.ui.components.FlatChartPlaceholder
import com.squid.orbit.feature.money.ui.components.MoneyEmptyState
import com.squid.orbit.feature.money.ui.components.SectionLabel
import com.squid.orbit.feature.money.ui.components.TransactionRow

/**
 * Money home.
 *
 * Reads top to bottom as one question answered four ways: what do I have
 * (balance + accounts), what am I allowed to spend (budget), where is it heading
 * (chart), what just happened (recent). Anything with no data yet shows a real
 * empty state — never a placeholder number.
 *
 * ## Currency honesty
 *
 * The headline total is the balance of the **primary account's currency only**.
 * If other currencies exist they are listed underneath as separate figures.
 * Orbit has no exchange rates, so it will not add unlike currencies into one
 * number — see `totalsByCurrency`.
 */
@Composable
fun MoneyHomeScreen(
    viewModel: MoneyViewModel,
    onExitMoney: () -> Unit,
    onSeeAllTransactions: () -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenBudget: (Long) -> Unit,
    onCreateBudget: () -> Unit,
    onOpenAccount: (Long) -> Unit,
    onAddAccount: () -> Unit,
    onManageAccounts: () -> Unit,
    onOpenTransaction: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val hidden = moneyPrivacyState().hidden
    val state by viewModel.state.collectAsState()

    val totals = remember(state) { totalsByCurrency(state.accounts, state.transactions) }
    val headlineCurrency = state.primaryAccount
        ?.takeIf { it.includeInOverview }
        ?.currencyCode
        ?: totals.keys.firstOrNull()
        ?: DefaultCurrencyCode
    val headlinePrecision = state.primaryAccount?.decimalPrecision ?: 2
    val headlineTotal = totals[headlineCurrency] ?: 0L
    val otherTotals = totals.filterKeys { it != headlineCurrency }

    val headlineAccounts = remember(state, headlineCurrency) {
        state.overviewAccounts.filter { it.currencyCode == headlineCurrency }
    }
    val series = remember(state, headlineCurrency) {
        balanceSeriesForAccounts(headlineAccounts, state.transactions, days = 30)
    }
    val recent = remember(state) { state.transactions.take(6) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .verticalScroll(rememberScrollState())
            .padding(top = spacing.lg, bottom = 120.dp),
    ) {
        TrackerTopBar(
            onBack = onExitMoney,
            title = "Orbit",
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(0),
        )

        Text("Money.", color = colors.textPrimary, style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(horizontal = spacing.gutter, vertical = 12.dp))

        MoneySurface(
            fill = if (colors.isDark) Color(0xFFD4D4D4) else Color.White,
            modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.gutter),
        ) {
        Column(
            modifier = Modifier
                .entrance(1).fillMaxWidth(),
        ) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("TOTAL BALANCE", Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MoneyInk)
                BalancePrivacyEye(MoneyInk)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (hidden) maskedAmount(headlineCurrency)
                    else formatCents(headlineTotal, headlineCurrency, headlinePrecision, signed = headlineTotal < 0L),
                style = MaterialTheme.typography.displaySmall,
                color = MoneyInk,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = when {
                    state.accounts.isEmpty() -> "No accounts yet"
                    else -> {
                        val counted = headlineAccounts.size
                        val accountLabel = if (counted == 1) "1 account" else "$counted accounts"
                        val totalLabel = if (counted != state.accounts.size) " · ${state.accounts.size} total" else ""
                        "$headlineCurrency · across $accountLabel$totalLabel"
                    }
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MoneyInk,
            )

            // Other currencies are listed, never summed into the figure above.
            if (otherTotals.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    otherTotals.forEach { (code, cents) ->
                        val precision = state.accounts
                            .firstOrNull { it.currencyCode == code }?.decimalPrecision ?: 2
                        Text(
                            text = if (hidden) maskedAmount(code)
                                else formatCents(cents, code, precision, signed = cents < 0L),
                            style = MaterialTheme.typography.labelMedium,
                            color = MoneyInk,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .padding(horizontal = 2.dp),
                        )
                    }
                }
            }
        }
        }

        Spacer(Modifier.height(spacing.lg))

        // ------------------------------------------------------------ accounts
        SectionLabel(
            text = "Accounts",
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(2),
            trailing = {
                Text(
                    text = "Manage",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.money,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = OriginFill(),
                            onClick = onManageAccounts,
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            },
        )
        Spacer(Modifier.height(spacing.md))

        if (state.overviewAccounts.isEmpty()) {
            MoneyEmptyState(
                icon = Icons.Rounded.AccountBalanceWallet,
                title = if (state.accounts.isEmpty()) "No accounts yet" else "Every account is hidden",
                message = if (state.accounts.isEmpty()) {
                    "Create a wallet and your records get somewhere to live."
                } else {
                    "Your wallets still exist with their balances intact — they are just hidden from this carousel. Unhide one in Accounts."
                },
                accent = colors.money,
                actionLabel = if (state.accounts.isEmpty()) "Create account" else "Manage accounts",
                onAction = if (state.accounts.isEmpty()) onAddAccount else onManageAccounts,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(2),
            )
        } else {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .entrance(2),
                contentPadding = PaddingValues(horizontal = spacing.gutter),
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                items(state.overviewAccounts, key = { it.id }) { account ->
                    AccountCard(
                        account = account,
                        balanceCents = balanceOf(account, state.transactions),
                        txnCount = countFor(account, state.transactions),
                        onClick = { onOpenAccount(account.id) },
                    )
                }
                item(key = "add-account") {
                    AddAccountCard(onClick = onAddAccount)
                }
            }
        }

        Spacer(Modifier.height(spacing.lg))

        // -------------------------------------------------------------- budget
        val featured = state.featuredBudget
        if (featured != null && hidden) {
            MoneySurface(onClick = { onOpenBudget(featured.id) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.gutter)) {
                Column {
                    Text(featured.name, color = colors.textPrimary, style = MaterialTheme.typography.titleMedium)
                    Text("Budget amounts hidden", color = colors.textSecondary)
                }
            }
        } else if (featured != null) {
            SectionLabel(
                text = "Budget",
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(3),
            )
            Spacer(Modifier.height(spacing.md))
            BudgetCard(
                budget = featured,
                transactions = state.transactions,
                currencyCode = headlineCurrency,
                decimals = headlinePrecision,
                // The card opens the budget it is showing, not the tab — the
                // same rule as everywhere else budgets are tapped.
                onClick = { onOpenBudget(featured.id) },
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(3),
            )
        } else {
            MoneySurface(
                accent = colors.money,
                onClick = onOpenBudgets,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(3),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("No budget on show", color = colors.textPrimary,
                        style = MaterialTheme.typography.titleMedium)
                    Text("Feature a spending limit or savings target.", color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall)
                    com.squid.orbit.feature.money.ui.components.MoneyButton(
                        text = "Create a budget", accent = colors.money, onClick = onCreateBudget,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        Spacer(Modifier.height(spacing.lg))

        // --------------------------------------------------------------- chart
        SectionLabel(
            text = "Balance · last 30 days",
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(4),
        )
        Spacer(Modifier.height(spacing.md))
        MoneySurface(
            accent = colors.money,
            fill = if (hidden) colors.surface else Color(0xFF181818),
            padding = PaddingValues(if (hidden) 14.dp else 0.dp),
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(4),
        ) {
            if (hidden) {
                Text("Balance history hidden", color = colors.textSecondary)
            } else if (state.transactions.isEmpty() || series.size < 2) {
                FlatChartPlaceholder(accent = colors.money)
            } else {
                BalanceTrendChart(
                    points = series,
                    accent = colors.money,
                    currencyCode = headlineCurrency,
                    decimals = headlinePrecision,
                )
            }
        }

        Spacer(Modifier.height(spacing.lg))

        // ---------------------------------------------------------- recent list
        SectionLabel(
            text = "Recent",
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(5),
            trailing = {
                Text(
                    text = "See all",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.money,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = OriginFill(),
                            onClick = onSeeAllTransactions,
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            },
        )

        if (recent.isEmpty()) {
            MoneyEmptyState(
                icon = Icons.Rounded.ReceiptLong,
                title = "Nothing recorded yet",
                message = "Tap the + button to add your first expense, income or transfer.",
                accent = colors.money,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(5),
            )
        } else {
            MoneySurface(modifier = Modifier.padding(horizontal = spacing.gutter).entrance(5), padding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Column {
                    recent.forEach { txn ->
                        val category = state.categoryOf(txn.categoryId)
                        val owner = state.accountOf(txn.accountId)
                        TransactionRow(
                            txn = txn,
                            categoryName = category?.name,
                            categoryIconKey = category?.iconKey,
                            categoryColor = category?.let { Color(it.colorArgb) },
                            accountName = owner?.name,
                            toAccountName = state.accountOf(txn.toAccountId)?.name,
                            budgetName = state.budgetOf(txn.budgetId)?.name,
                            currencyCode = owner?.currencyCode ?: DefaultCurrencyCode,
                            decimals = owner?.decimalPrecision ?: 2,
                            onClick = { onOpenTransaction(txn.id) },
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(spacing.lg))

        // ------------------------------------------------------ money calendar
        if (!hidden) MoneyActivitySection(
            state = state,
            onOpenTransaction = onOpenTransaction,
            modifier = Modifier.entrance(6),
        )
    }
}
