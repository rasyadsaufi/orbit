package com.squid.orbit.feature.money.ui.budgets

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.feature.money.ui.components.moneyReadableAccent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DonutSmall
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.Budget
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.taggedToBudget
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.components.BudgetCard
import com.squid.orbit.feature.money.ui.components.MoneyButton
import com.squid.orbit.feature.money.ui.components.MoneyEmptyState
import com.squid.orbit.feature.money.ui.components.MoneyScreenTitle

/**
 * The budget list.
 *
 * Two distinct gestures, so neither can be hit by accident:
 *
 * - **Tapping the card body** opens Budget detail — the thing you actually want
 *   most of the time.
 * - **Tapping the ⋮ on the card** opens the management sheet: edit, show/hide on
 *   Money home, delete.
 *
 * The older behaviour, where the whole card opened a two-item sheet, meant there
 * was no way to *look* at a budget at all.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetsScreen(
    onBack: () -> Unit,
    viewModel: MoneyViewModel,
    onOpenBudget: (Long) -> Unit,
    onCreateBudget: () -> Unit,
    onEditBudget: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    var menuBudget by remember { mutableStateOf<Budget?>(null) }
    var pendingDelete by remember { mutableStateOf<Budget?>(null) }

    // Budgets have no currency of their own; they are read in the currency of
    // the wallet the user treats as primary.
    val currencyCode = state.primaryAccount?.currencyCode ?: DefaultCurrencyCode
    val decimals = state.primaryAccount?.decimalPrecision ?: 2

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = spacing.xl),
    ) {
        com.squid.orbit.feature.money.ui.components.TrackerTopBar(onBack,
            Modifier.padding(horizontal = spacing.gutter), "Money")
        Spacer(Modifier.height(spacing.lg))
        MoneyScreenTitle(
            text = "Budgets",
            supporting = if (state.budgets.isEmpty()) null
            else "${state.budgets.size} active",
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(0),
        )

        Spacer(Modifier.height(spacing.xl))

        if (state.budgets.isEmpty()) {
            MoneyEmptyState(
                icon = Icons.Rounded.DonutSmall,
                title = "No budgets yet",
                message = "A budget is either a spending limit or a savings target over a period. Assign transactions to it and watch where it gets to.",
                accent = colors.money,
                actionLabel = "New budget",
                onAction = onCreateBudget,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(1),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .entrance(1),
                contentPadding = PaddingValues(
                    start = spacing.gutter,
                    end = spacing.gutter,
                    bottom = 120.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                items(state.budgets.size, key = { state.budgets[it].id }) { index ->
                    val budget = state.budgets[index]
                    BudgetCard(
                        budget = budget,
                        transactions = state.transactions,
                        currencyCode = currencyCode,
                        decimals = decimals,
                        onClick = { onOpenBudget(budget.id) },
                        onMenu = { menuBudget = budget },
                    )
                }
                item(key = "add-budget") {
                    AddBudgetTile(onClick = onCreateBudget)
                }
            }
        }
    }

    val selected = menuBudget
    if (selected != null) {
        ModalBottomSheet(
            onDismissRequest = { menuBudget = null },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            BudgetActionsSheet(
                budget = selected,
                onEdit = {
                    menuBudget = null
                    onEditBudget(selected.id)
                },
                onToggleFeatured = {
                    viewModel.setBudgetFeatured(selected.id, !selected.featured)
                    menuBudget = null
                },
                onDelete = {
                    menuBudget = null
                    pendingDelete = selected
                },
            )
        }
    }

    val doomed = pendingDelete
    if (doomed != null) {
        ModalBottomSheet(
            onDismissRequest = { pendingDelete = null },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            DeleteBudgetSheet(
                budget = doomed,
                contributionCount = state.transactions.taggedToBudget(doomed.id),
                onConfirm = {
                    viewModel.deleteBudget(doomed)
                    pendingDelete = null
                },
                onCancel = { pendingDelete = null },
            )
        }
    }
}

@Composable
internal fun SheetHandle() {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 4.dp)
                .clip(CircleShape)
                .background(colors.hairlineStrong),
        )
    }
}

@Composable
private fun AddBudgetTile(onClick: () -> Unit) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(84.dp)
            .clip(RoundedCornerShape(24.dp))
            .border(1.dp, colors.hairlineStrong, RoundedCornerShape(24.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                role = Role.Button,
                onClick = onClick,
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = null,
            tint = colors.money,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "New budget",
            style = MaterialTheme.typography.labelLarge,
            color = colors.textSecondary,
        )
    }
}

/** Edit first, because it is what you came for; delete last and separated. */
@Composable
private fun BudgetActionsSheet(
    budget: Budget,
    onEdit: () -> Unit,
    onToggleFeatured: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val accent = Color(budget.colorArgb)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 28.dp),
    ) {
        Text(
            text = budget.name,
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.lg))

        SheetAction(
            icon = Icons.Rounded.Edit,
            label = "Edit budget",
            supporting = "Type, amount, period, categories and colour",
            tint = moneyReadableAccent(accent),
            onClick = onEdit,
        )
        Spacer(Modifier.height(spacing.sm))
        SheetAction(
            icon = if (budget.featured) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
            label = if (budget.featured) "Hide from Money home" else "Show on Money home",
            supporting = "Money home features one budget at a time",
            tint = colors.money,
            onClick = onToggleFeatured,
        )
        Spacer(Modifier.height(spacing.sm))
        SheetAction(
            icon = Icons.Rounded.DeleteOutline,
            label = "Delete budget",
            supporting = "Transactions are kept",
            tint = colors.expense,
            onClick = onDelete,
        )
    }
}

@Composable
private fun SheetAction(
    icon: ImageVector,
    label: String,
    supporting: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = supporting,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }
}

/**
 * Deleting a budget is deleting a *plan*, not a record. The sheet says so,
 * because the two are easy to confuse when money is involved.
 */
@Composable
internal fun DeleteBudgetSheet(
    budget: Budget,
    contributionCount: Int,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 28.dp),
    ) {
        Text(
            text = "Delete “${budget.name}”?",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.md))
        Text(
            text = buildString {
                append("The budget is removed. ")
                if (contributionCount > 0) {
                    append("Its $contributionCount contributing ")
                    append(if (contributionCount == 1) "transaction stays" else "transactions stay")
                    append(" in your records with their amounts, dates and categories — they simply stop being tagged to a budget. ")
                } else {
                    append("No transactions are attached to it. ")
                }
                append("Account balances are unaffected.")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(spacing.xl))
        MoneyButton(
            text = "Delete budget",
            accent = colors.expense,
            onClick = onConfirm,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(spacing.md))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = OriginFill(),
                    onClick = onCancel,
                )
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Keep it",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textSecondary,
            )
        }
    }
}
