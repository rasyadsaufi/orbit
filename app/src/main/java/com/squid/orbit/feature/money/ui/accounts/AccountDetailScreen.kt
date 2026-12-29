package com.squid.orbit.feature.money.ui.accounts

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.feature.money.ui.components.moneyReadableAccent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.AccountPeriod
import com.squid.orbit.feature.money.domain.accountBalanceSeries
import com.squid.orbit.feature.money.domain.accountStats
import com.squid.orbit.feature.money.domain.balanceOf
import com.squid.orbit.feature.money.domain.categoryBreakdown
import com.squid.orbit.feature.money.domain.countFor
import com.squid.orbit.feature.money.domain.format
import com.squid.orbit.feature.money.domain.periodRange
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.budgets.SheetHandle
import com.squid.orbit.feature.money.ui.components.BalanceTrendChart
import com.squid.orbit.feature.money.ui.components.CategoryDonut
import com.squid.orbit.feature.money.ui.components.FlowBar
import com.squid.orbit.feature.money.ui.components.StatTile
import com.squid.orbit.feature.money.ui.components.MoneyButton
import com.squid.orbit.feature.money.ui.components.MoneyEmptyState
import com.squid.orbit.feature.money.ui.components.SectionLabel
import com.squid.orbit.feature.money.ui.components.SegmentedToggle
import com.squid.orbit.feature.money.ui.components.SelectPill
import kotlin.math.roundToInt

/**
 * Everything about one wallet.
 *
 * The screen is one question repeated at four resolutions: what is in it (header),
 * what moved (summary + flow bar), how it got here (balance line), and what the
 * money was for (category ring). Every figure is scoped to the period selector at
 * the top, and every figure comes from the same `MoneyCalc` functions the home
 * screen uses — the header balance here and the card on Money home cannot
 * disagree.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountDetailScreen(
    viewModel: MoneyViewModel,
    accountId: Long,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onAddTransaction: () -> Unit,
    onViewTransactions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val account = state.accountOf(accountId)
    var period by remember { mutableStateOf(AccountPeriod.AllTime) }
    var showIncoming by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }

    if (account == null) {
        // The account was deleted while this screen was open.
        MoneyBackground {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = spacing.lg),
            ) {
                TrackerTopBar(
                    onBack = onBack,
                    title = "Money",
                    modifier = Modifier.padding(horizontal = spacing.gutter),
                )
                MoneyEmptyState(
                    icon = Icons.Rounded.PieChart,
                    title = "Account not found",
                    message = "This wallet no longer exists.",
                    accent = colors.money,
                    modifier = Modifier.padding(horizontal = spacing.gutter),
                )
            }
        }
        return
    }

    val accent = Color(account.colorArgb)
    val balance = remember(state, accountId) { balanceOf(account, state.transactions) }
    val entryCount = remember(state, accountId) { countFor(account, state.transactions) }

    val (start, end) = remember(state, accountId, period) {
        periodRange(period, account, state.transactions)
    }
    val stats = remember(state, accountId, period) {
        accountStats(account, state.transactions, start, end)
    }
    val series = remember(state, accountId, period) {
        accountBalanceSeries(account, state.transactions, start, end)
    }
    val slices = remember(state, accountId, period, showIncoming) {
        categoryBreakdown(accountId, state.transactions, start, end, income = showIncoming)
    }

    MoneyBackground() {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(top = spacing.lg, bottom = spacing.xxl),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.gutter)
                    .entrance(0),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrackerTopBar(
                    onBack = onBack,
                    title = "Accounts",
                    modifier = Modifier.weight(1f),
                )
                CircleAction(icon = Icons.Rounded.Edit, label = "Edit account", onClick = onEdit)
                Spacer(Modifier.width(10.dp))
                CircleAction(
                    icon = Icons.Rounded.Add,
                    label = "Add transaction",
                    tint = moneyReadableAccent(accent),
                    onClick = onAddTransaction,
                )
            }

            Spacer(Modifier.height(spacing.xl))

            // ------------------------------------------------------------ header
            Column(
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(1),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(accent),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = account.name,
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                    )
                }
                Spacer(Modifier.height(spacing.lg))
                Text(
                    text = "Account total".uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = account.format(balance),
                        style = MaterialTheme.typography.displaySmall,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = account.currencyCode,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = buildString {
                        append(if (entryCount == 1) "1 transaction" else "$entryCount transactions")
                        if (account.openingBalanceCents != 0L) {
                            append("  ·  opened with ${account.format(account.openingBalanceCents)}")
                        }
                        if (account.isPrimary) append("  ·  primary")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }

            Spacer(Modifier.height(spacing.xxl))

            // ------------------------------------------------------------ period
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = spacing.gutter)
                    .entrance(2),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AccountPeriod.entries.forEach { option ->
                    SelectPill(
                        label = option.label,
                        selected = option == period,
                        onClick = { period = option },
                        accent = accent,
                    )
                }
            }

            Spacer(Modifier.height(spacing.xl))

            if (!stats.hasActivity) {
                MoneyEmptyState(
                    icon = Icons.Rounded.ShowChart,
                    title = "Nothing in this period",
                    message = "The balance above is still correct — there is simply no activity in the window you picked.",
                    accent = accent,
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(3),
                )
            } else {
                // --------------------------------------------------------- summary
                SectionLabel(
                    text = "In this period",
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(3),
                )
                Spacer(Modifier.height(spacing.md))
                Row(
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(3),
                    horizontalArrangement = Arrangement.spacedBy(spacing.md),
                ) {
                    StatTile(
                        label = "Money in",
                        value = account.format(stats.incomeCents),
                        valueColor = colors.income,
                        supporting = entryWord(stats.incomeCount),
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = "Money out",
                        value = account.format(stats.expenseCents),
                        valueColor = colors.expense,
                        supporting = entryWord(stats.expenseCount),
                        modifier = Modifier.weight(1f),
                    )
                }

                if (stats.transferCount > 0 || stats.adjustmentCount > 0) {
                    Spacer(Modifier.height(spacing.md))
                    Row(
                        modifier = Modifier
                            .padding(horizontal = spacing.gutter)
                            .entrance(3),
                        horizontalArrangement = Arrangement.spacedBy(spacing.md),
                    ) {
                        if (stats.adjustmentCount > 0) {
                            // Corrections get their own figure rather than
                            // hiding inside Money in / Money out.
                            StatTile(
                                label = "Corrections",
                                value = account.format(stats.adjustmentCents, signed = true),
                                valueColor = colors.money,
                                supporting = "${stats.adjustmentCount} · not income or expense",
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            StatTile(
                                label = "Transfers net",
                                value = account.format(stats.netTransferCents, signed = true),
                                valueColor = colors.textPrimary,
                                supporting = "${stats.transferCount} moved · not spending",
                                modifier = Modifier.weight(1f),
                            )
                        }
                        StatTile(
                            label = "Period change",
                            value = account.format(stats.netCents, signed = true),
                            valueColor = if (stats.netCents >= 0) colors.income else colors.expense,
                            supporting = "every kind included",
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (stats.adjustmentCount > 0 && stats.transferCount > 0) {
                        Spacer(Modifier.height(spacing.md))
                        Row(
                            modifier = Modifier
                                .padding(horizontal = spacing.gutter)
                                .entrance(3),
                            horizontalArrangement = Arrangement.spacedBy(spacing.md),
                        ) {
                            StatTile(
                                label = "Transfers net",
                                value = account.format(stats.netTransferCents, signed = true),
                                valueColor = colors.textPrimary,
                                supporting = "${stats.transferCount} moved · not spending",
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }

                Spacer(Modifier.height(spacing.xl))

                // ----------------------------------------------------- flow bar
                SectionLabel(
                    text = "Incoming vs outgoing",
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(4),
                )
                Spacer(Modifier.height(spacing.md))
                Column(
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(4),
                ) {
                    FlowBar(
                        incomingCents = stats.incomeCents + stats.transferInCents,
                        outgoingCents = stats.expenseCents + stats.transferOutCents,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        LegendDot(colors.income, "In " + account.format(stats.incomeCents + stats.transferInCents))
                        Spacer(Modifier.weight(1f))
                        LegendDot(colors.expense, "Out " + account.format(stats.expenseCents + stats.transferOutCents))
                    }
                }

                Spacer(Modifier.height(spacing.xl))

                // ------------------------------------------------- balance chart
                SectionLabel(
                    text = "Balance history",
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(5),
                )
                Spacer(Modifier.height(spacing.md))
                MoneySurface(
                    accent = accent,
                    padding = PaddingValues(start = 12.dp, end = 16.dp, top = 18.dp, bottom = 14.dp),
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(5),
                ) {
                    if (series.size < 2) {
                        Text(
                            text = "Not enough days in this period to draw a line.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    } else {
                        BalanceTrendChart(
                            points = series,
                            accent = accent,
                            currencyCode = account.currencyCode,
                            decimals = account.decimalPrecision,
                        )
                    }
                }

                Spacer(Modifier.height(spacing.xl))

                // ------------------------------------------------ category ring
                SectionLabel(
                    text = "By category",
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(6),
                )
                Spacer(Modifier.height(spacing.md))
                SegmentedToggle(
                    options = listOf("Outgoing", "Incoming"),
                    selectedIndex = if (showIncoming) 1 else 0,
                    onSelect = { showIncoming = it == 1 },
                    accent = accent,
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(6),
                )
                Spacer(Modifier.height(spacing.lg))

                if (slices.isEmpty()) {
                    Text(
                        text = if (showIncoming) "No income recorded in this period."
                        else "No spending recorded in this period.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = spacing.gutter),
                    )
                } else {
                    val sideTotal = slices.sumOf { it.amountCents }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.gutter)
                            .entrance(6),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CategoryDonut(
                            segments = slices.map { slice ->
                                val category = state.categoryOf(slice.categoryId)
                                (category?.let { Color(it.colorArgb) } ?: colors.textTertiary) to slice.fraction
                            },
                            centerLabel = if (showIncoming) "Received" else "Spent",
                            centerValue = account.format(sideTotal),
                        )

                        Spacer(Modifier.height(spacing.xl))

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(spacing.md),
                        ) {
                            slices.forEach { slice ->
                                val category = state.categoryOf(slice.categoryId)
                                CategoryRow(
                                    name = category?.name ?: "Uncategorised",
                                    tint = category?.let { Color(it.colorArgb) } ?: colors.textTertiary,
                                    amountText = account.format(slice.amountCents),
                                    percent = (slice.fraction * 100).roundToInt(),
                                    count = slice.count,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(spacing.xxl))

            Column(
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(7),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                MoneyButton(
                    text = "View all transactions",
                    accent = accent,
                    onClick = onViewTransactions,
                    modifier = Modifier.fillMaxWidth(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = OriginFill(),
                            onClick = { showDelete = true },
                        )
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Delete account",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textTertiary,
                    )
                }
            }
        }
    }

    if (showDelete) {
        ModalBottomSheet(
            onDismissRequest = { showDelete = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            DeleteAccountSheet(
                accountName = account.name,
                entryCount = entryCount,
                isPrimary = account.isPrimary,
                onConfirm = {
                    viewModel.deleteAccount(account)
                    showDelete = false
                    onBack()
                },
                onCancel = { showDelete = false },
            )
        }
    }
}

private fun entryWord(count: Int) = if (count == 1) "1 entry" else "$count entries"

@Composable
private fun CircleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color? = null,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineStrong, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint ?: colors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun LegendDot(tint: Color, label: String) {
    val colors = OrbitTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(tint),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun CategoryRow(
    name: String,
    tint: Color,
    amountText: String,
    percent: Int,
    count: Int,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(tint),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "$percent%  ·  ${entryWord(count)}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
        Text(
            text = amountText,
            style = MaterialTheme.typography.labelLarge,
            color = colors.textSecondary,
        )
    }
}
