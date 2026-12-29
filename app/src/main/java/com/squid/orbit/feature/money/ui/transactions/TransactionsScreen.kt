package com.squid.orbit.feature.money.ui.transactions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.asDayHeader
import com.squid.orbit.feature.money.domain.forAccount
import com.squid.orbit.feature.money.domain.groupedByDay
import com.squid.orbit.feature.money.domain.inMonth
import com.squid.orbit.feature.money.domain.summarise
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.components.DayHeaderRow
import com.squid.orbit.feature.money.ui.components.MoneyEmptyState
import com.squid.orbit.feature.money.ui.components.MoneyScreenTitle
import com.squid.orbit.feature.money.ui.components.MonthStrip
import com.squid.orbit.feature.money.ui.components.SummaryStrip
import com.squid.orbit.feature.money.ui.components.TransactionRow

/**
 * Browsing, not analysis.
 *
 * Month first, then one line of totals, then the records themselves. The month
 * selection lives in the ViewModel so switching tabs and coming back keeps your
 * place.
 */
@Composable
fun TransactionsScreen(
    viewModel: MoneyViewModel,
    modifier: Modifier = Modifier,
    accountFilterId: Long? = null,
    onBack: (() -> Unit)? = null,
    onOpenTransaction: ((Long) -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    val month by viewModel.selectedMonth.collectAsState()

    val filterAccount = state.accountOf(accountFilterId)
    val scoped = remember(state, accountFilterId) {
        if (accountFilterId == null) state.transactions
        else state.transactions.forAccount(accountFilterId)
    }
    val monthTxns = remember(scoped, month) { scoped.inMonth(month) }
    val summary = remember(monthTxns) { monthTxns.summarise() }
    val groups = remember(monthTxns) { monthTxns.groupedByDay() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = spacing.xl),
    ) {
        if (onBack != null) {
            TrackerTopBar(
                onBack = onBack,
                title = filterAccount?.name ?: "Money",
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(0),
            )
            Spacer(Modifier.height(spacing.lg))
        }

        MoneyScreenTitle(
            text = "Transactions",
            supporting = filterAccount?.let { "Filtered to ${it.name}" },
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(0),
        )

        Spacer(Modifier.height(spacing.lg))

        MonthStrip(
            selected = month,
            onSelect = viewModel::selectMonth,
            modifier = Modifier
                .padding(horizontal = spacing.md)
                .entrance(1),
        )

        Spacer(Modifier.height(spacing.md))

        SummaryStrip(
            summary = summary,
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(2),
        )

        if (groups.isEmpty()) {
            MoneyEmptyState(
                icon = Icons.Rounded.ReceiptLong,
                title = "Nothing this month",
                message = "Records you add for this period will be grouped by day here.",
                accent = colors.money,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(3),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .entrance(3),
                contentPadding = PaddingValues(
                    start = spacing.gutter,
                    end = spacing.gutter,
                    bottom = 120.dp,
                ),
            ) {
                groups.forEach { group ->
                    item(key = "day-${group.date}") {
                        DayHeaderRow(
                            label = group.date.asDayHeader(),
                            netCents = group.netCents,
                        )
                    }
                    items(
                        count = group.entries.size,
                        key = { index -> "txn-${group.entries[index].id}" },
                    ) { index ->
                        val txn = group.entries[index]
                        val category = state.categoryOf(txn.categoryId)
                        val owner = state.accountOf(txn.accountId)
                        com.squid.orbit.feature.money.ui.components.MoneySurface(
                            modifier = Modifier.padding(bottom = 6.dp), padding = PaddingValues(0.dp),
                        ) {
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
                                onClick = { onOpenTransaction?.invoke(txn.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}
