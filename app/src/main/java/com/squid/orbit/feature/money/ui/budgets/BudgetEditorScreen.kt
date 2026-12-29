package com.squid.orbit.feature.money.ui.budgets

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.TrackerTile
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.Budget
import com.squid.orbit.feature.money.data.BudgetType
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.domain.BudgetPeriodUnit
import com.squid.orbit.feature.money.domain.CategoryIcons
import com.squid.orbit.feature.money.domain.Currencies
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.OrbitHues
import com.squid.orbit.feature.money.domain.budgetEndFor
import com.squid.orbit.feature.money.domain.budgetPerDayAllowance
import com.squid.orbit.feature.money.domain.endDate
import com.squid.orbit.feature.money.domain.formatCents
import com.squid.orbit.feature.money.domain.parseAmountToCents
import com.squid.orbit.feature.money.domain.taggedToBudget
import com.squid.orbit.feature.money.domain.startDate
import com.squid.orbit.feature.money.domain.unit
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.components.MoneyButton
import com.squid.orbit.feature.money.ui.components.MoneyTextField
import com.squid.orbit.feature.money.ui.components.MoneyScreenTitle
import com.squid.orbit.feature.money.ui.components.SectionLabel
import com.squid.orbit.feature.money.ui.components.SegmentedToggle
import com.squid.orbit.feature.money.ui.components.SelectPill
import com.squid.orbit.feature.money.ui.entry.OrbitDatePickerDialog
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Create or edit one budget. **The only budget editor in the app** — the pencil on
 * Budget detail, *Edit budget* in the management sheet and the `+` on the Budgets
 * tab all arrive here.
 *
 * ## Expense and savings are not the same object wearing two labels
 *
 * The segmented control at the top switches what the budget *counts*: expenses, or
 * income. Everything downstream follows from it — the amount is a limit or a
 * target, the category list is drawn from the expense or the income set, and the
 * wording never says "left of" for both. Switching type clears the category rules,
 * because an income category cannot be a spending rule and the reverse.
 *
 * ## Period rule versus concrete window
 *
 * `/ 1 month beginning 1 September` is a rule. The stored budget also carries the
 * concrete window that rule produced. Editing recomputes the window only when the
 * start, the count or the unit is actually touched — reopening a budget and
 * pressing Save never silently shifts its dates.
 *
 * ## Nothing here writes a running total
 *
 * Saving a budget writes the plan and nothing else. No transaction is created,
 * amended or tagged, and no `currentAmount` is stored anywhere; progress is
 * recomputed from the ledger on every read (`domain/BudgetCalc.kt`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetEditorScreen(
    viewModel: MoneyViewModel,
    budgetId: Long?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val existing = state.budgetOf(budgetId)
    val isEditing = existing != null

    // Budgets carry no currency of their own — they are read in the currency of
    // the wallet the user treats as primary, never a hard-coded one.
    val currencyCode = state.primaryAccount?.currencyCode ?: DefaultCurrencyCode
    val decimals = state.primaryAccount?.decimalPrecision ?: 2
    val currencySymbol = Currencies.symbolOf(currencyCode)

    var type by remember(existing?.id) {
        mutableStateOf(existing?.type ?: BudgetType.EXPENSE)
    }
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var amountText by remember(existing?.id) {
        mutableStateOf(
            existing?.takeIf { it.limitCents > 0L }
                ?.let { formatCents(it.limitCents, currencyCode, decimals, withSymbol = false) }
                .orEmpty(),
        )
    }
    var periodCount by remember(existing?.id) { mutableStateOf(existing?.periodCount ?: 1) }
    var periodUnit by remember(existing?.id) {
        mutableStateOf(existing?.unit ?: BudgetPeriodUnit.Month)
    }
    var start by remember(existing?.id) {
        mutableStateOf(existing?.startDate ?: LocalDate.now().withDayOfMonth(1))
    }
    var hue by remember(existing?.id) { mutableStateOf(existing?.colorArgb ?: OrbitHues.Teal) }
    var categoryIds by remember(existing?.id) {
        mutableStateOf(existing?.categoryIds.orEmpty().toSet())
    }
    var featured by remember(existing?.id) { mutableStateOf(existing?.featured ?: false) }

    // Null until the period rule is touched, so an untouched edit keeps the exact
    // window the budget already had rather than re-deriving it.
    var keptEnd by remember(existing?.id) { mutableStateOf(existing?.endDate) }

    var showPeriodSheet by remember { mutableStateOf(false) }
    var showCategorySheet by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf(false) }

    val accent = Color(hue)
    val isSavings = type == BudgetType.SAVINGS
    val end = keptEnd ?: budgetEndFor(start, periodCount, periodUnit)
    val amountCents = parseAmountToCents(amountText) ?: 0L
    val days = (end.toEpochDay() - start.toEpochDay() + 1).coerceAtLeast(1L)
    val perDay = budgetPerDayAllowance(amountCents, days)
    val valid = name.isNotBlank() && amountCents > 0L

    val categoryPool = if (isSavings) state.incomeCategories else state.expenseCategories
    val chosenCategories = categoryPool.filter { it.id in categoryIds }

    MoneyBackground() {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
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
                    onBack = onDone,
                    title = "Budgets",
                    modifier = Modifier.weight(1f),
                )
                if (isEditing) {
                    CircleAction(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "Delete budget",
                        tint = colors.expense,
                        onClick = { pendingDelete = true },
                    )
                }
            }

            Spacer(Modifier.height(spacing.xl))

            MoneyScreenTitle(
                text = if (isEditing) "Edit budget" else "New budget",
                supporting = existing?.let { budget ->
                    val count = state.transactions.taggedToBudget(budget.id)
                    "$count contributing ${if (count == 1) "transaction" else "transactions"}"
                },
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(0),
            )

            Spacer(Modifier.height(spacing.xl))

            // -------------------------------------------------------------- type
            SegmentedToggle(
                options = listOf("Expense budget", "Savings budget"),
                selectedIndex = if (isSavings) 1 else 0,
                onSelect = { index ->
                    val next = if (index == 1) BudgetType.SAVINGS else BudgetType.EXPENSE
                    if (next != type) {
                        type = next
                        // Expense rules cannot survive as savings rules: the two
                        // draw from different category sets entirely.
                        categoryIds = emptySet()
                    }
                },
                accent = accent,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(1),
            )

            Spacer(Modifier.height(spacing.md))

            Text(
                text = if (isSavings) {
                    "Counts income you put aside. Transfers between your own accounts never count."
                } else {
                    "Counts what you spend. Transfers between your own accounts never count."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(1),
            )

            Spacer(Modifier.height(spacing.xl))

            // ------------------------------------------------------------ amount
            MoneySurface(
                accent = accent,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(1),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = if (isSavings) "SAVINGS TARGET" else "SPENDING LIMIT",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = currencySymbol,
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textTertiary,
                        )
                        Spacer(Modifier.size(10.dp))
                        Box {
                            if (amountText.isEmpty()) {
                                Text(
                                    text = if (decimals == 0) "0" else "0.00",
                                    style = MaterialTheme.typography.displaySmall,
                                    color = colors.textTertiary,
                                )
                            }
                            BasicTextField(
                                value = amountText,
                                onValueChange = { input ->
                                    amountText = input.filter { it.isDigit() || it == '.' }
                                },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.displaySmall.copy(
                                    color = moneyReadableAccent(accent),
                                    textAlign = TextAlign.Start,
                                ),
                                cursorBrush = SolidColor(accent),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Decimal,
                                ),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "/ $periodCount ${periodUnit.label(periodCount)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }

            Spacer(Modifier.height(spacing.xl))

            Column(
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(2),
            ) {
                // ---------------------------------------------------------- name
                SectionLabel(text = "Name")
                Spacer(Modifier.height(spacing.sm))
                MoneyTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = if (isSavings) "Emergency fund, Japan trip…" else "Groceries, Fuel, Eating out…",
                    accent = accent,
                )

                Spacer(Modifier.height(spacing.xl))

                // -------------------------------------------------------- period
                SectionLabel(text = "Period")
                Spacer(Modifier.height(spacing.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ValueChip(
                        icon = Icons.Rounded.Tune,
                        label = "/ $periodCount ${periodUnit.label(periodCount)}",
                        onClick = { showPeriodSheet = true },
                    )
                    ValueChip(
                        icon = Icons.Rounded.CalendarMonth,
                        label = "beginning ${start.format(startFormat)}",
                        onClick = { showDatePicker = true },
                    )
                }
                Spacer(Modifier.height(spacing.md))
                Text(
                    text = buildString {
                        append("Period: ")
                        append(start.format(windowFormat))
                        append(" – ")
                        append(end.format(windowFormat))
                        if (amountCents > 0L) {
                            append(" · ")
                            append(formatCents(perDay, currencyCode, decimals))
                            append(if (isSavings) "/day to save" else "/day to spend")
                            append(" across $days ${if (days == 1L) "day" else "days"}")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )

                Spacer(Modifier.height(spacing.xl))

                // -------------------------------------------------------- colour
                SectionLabel(text = "Colour")
                Spacer(Modifier.height(spacing.md))
                BudgetColorRow(selected = hue, onSelect = { hue = it })

                Spacer(Modifier.height(spacing.xl))

                // ---------------------------------------------------- categories
                SectionLabel(text = "Category rules")
                Spacer(Modifier.height(spacing.sm))
                CategoryRuleRow(
                    title = if (isSavings) "Set Category Saving Goals" else "Set Category Spending Limits",
                    chosen = chosenCategories,
                    accent = accent,
                    onClick = { showCategorySheet = true },
                )
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = if (categoryIds.isEmpty()) {
                        "With no rules, only transactions you assign to this budget by hand will count."
                    } else {
                        "Transactions in these categories count automatically. One you assign to another budget by hand never counts here as well."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )

                Spacer(Modifier.height(spacing.xl))

                // ----------------------------------------------------- home slot
                ToggleRow(
                    label = "Show on Money home",
                    supporting = "Money home features one budget at a time",
                    checked = featured,
                    accent = accent,
                    onToggle = { featured = !featured },
                )

                Spacer(Modifier.height(spacing.xxl))

                MoneyButton(
                    text = if (isEditing) "Save changes" else "Create budget",
                    accent = accent,
                    enabled = valid,
                    onClick = {
                        val draft = Budget(
                            id = existing?.id ?: 0L,
                            name = name.trim(),
                            limitCents = amountCents,
                            startEpochDay = start.toEpochDay(),
                            endEpochDay = end.toEpochDay(),
                            colorArgb = hue,
                            featured = featured,
                            type = type,
                            periodCount = periodCount,
                            periodUnit = periodUnit.key,
                            categoryIds = categoryIds.toList().sorted(),
                            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                        )
                        if (existing == null) viewModel.addBudget(draft)
                        else viewModel.updateBudget(draft)
                        onDone()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (showPeriodSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPeriodSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            PeriodSheet(
                count = periodCount,
                unit = periodUnit,
                accent = accent,
                onCount = {
                    periodCount = it
                    keptEnd = null
                },
                onUnit = {
                    periodUnit = it
                    keptEnd = null
                },
                onDone = { showPeriodSheet = false },
            )
        }
    }

    if (showCategorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showCategorySheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            CategoryRulesSheet(
                title = if (isSavings) "Set Category Saving Goals" else "Set Category Spending Limits",
                categories = categoryPool,
                selected = categoryIds,
                accent = accent,
                onToggle = { id ->
                    categoryIds = if (id in categoryIds) categoryIds - id else categoryIds + id
                },
                onClear = { categoryIds = emptySet() },
                onDone = { showCategorySheet = false },
            )
        }
    }

    if (showDatePicker) {
        OrbitDatePickerDialog(
            initial = start,
            onDismiss = { showDatePicker = false },
            onPick = {
                start = it
                keptEnd = null
            },
        )
    }

    if (pendingDelete && existing != null) {
        ModalBottomSheet(
            onDismissRequest = { pendingDelete = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            DeleteBudgetSheet(
                budget = existing,
                contributionCount = state.transactions.taggedToBudget(existing.id),
                onConfirm = {
                    viewModel.deleteBudget(existing)
                    pendingDelete = false
                    onDone()
                },
                onCancel = { pendingDelete = false },
            )
        }
    }
}

private val startFormat = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private val windowFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

@Composable
private fun CircleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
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
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** A tappable field that shows its current value rather than a generic label. */
@Composable
private fun ValueChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
        )
    }
}

/**
 * One scrollable row of hues. Deliberately a separate component from the account
 * swatch grid: a budget picks its colour beside two other chips, not in a block.
 */
@Composable
private fun BudgetColorRow(selected: Int, onSelect: (Int) -> Unit) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OrbitHues.all.forEach { argb ->
            val hue = Color(argb)
            val isSelected = argb == selected
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(hue.copy(alpha = if (isSelected) 0.95f else 0.55f))
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) colors.textPrimary.copy(alpha = 0.75f) else colors.hairline,
                        shape = CircleShape,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = OriginFill(),
                        role = Role.RadioButton,
                        onClick = { onSelect(argb) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = colors.backgroundBottom,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryRuleRow(
    title: String,
    chosen: List<Category>,
    accent: Color,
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
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (chosen.isEmpty()) {
                    "No categories selected"
                } else {
                    chosen.joinToString(", ") { it.name }
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (chosen.isEmpty()) colors.textTertiary else accent,
                maxLines = 2,
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = if (chosen.isEmpty()) "Set" else "${chosen.size}",
            style = MaterialTheme.typography.labelMedium,
            color = moneyReadableAccent(accent),
        )
    }
}

@Composable
private fun ToggleRow(
    label: String,
    supporting: String,
    checked: Boolean,
    accent: Color,
    onToggle: () -> Unit,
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
                role = Role.Switch,
                onClick = onToggle,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
        Spacer(Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .size(width = 46.dp, height = 28.dp)
                .clip(CircleShape)
                .background(
                    if (checked) accent.copy(alpha = if (colors.isDark) 0.24f else 0.18f)
                    else colors.surface,
                )
                .border(
                    width = 1.dp,
                    color = if (checked) accent.copy(alpha = 0.5f) else colors.hairlineStrong,
                    shape = CircleShape,
                )
                .padding(4.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (checked) accent else colors.textTertiary),
            )
        }
    }
}

@Composable
private fun PeriodSheet(
    count: Int,
    unit: BudgetPeriodUnit,
    accent: Color,
    onCount: (Int) -> Unit,
    onUnit: (BudgetPeriodUnit) -> Unit,
    onDone: () -> Unit,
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
            text = "Period",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.sm))
        Text(
            text = "How long one run of this budget lasts. Changing it re-dates the current window from the start date.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )

        Spacer(Modifier.height(spacing.xl))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            StepperButton(
                icon = Icons.Rounded.Remove,
                label = "Shorter",
                enabled = count > 1,
                onClick = { onCount((count - 1).coerceAtLeast(1)) },
            )
            Text(
                text = "$count ${unit.label(count)}",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            StepperButton(
                icon = Icons.Rounded.Add,
                label = "Longer",
                enabled = count < 24,
                onClick = { onCount((count + 1).coerceAtMost(24)) },
            )
        }

        Spacer(Modifier.height(spacing.xl))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BudgetPeriodUnit.entries.forEach { option ->
                SelectPill(
                    label = option.plural.replaceFirstChar { it.uppercase() },
                    selected = option == unit,
                    onClick = { onUnit(option) },
                    accent = accent,
                )
            }
        }

        Spacer(Modifier.height(spacing.xxl))

        MoneyButton(
            text = "Done",
            accent = accent,
            onClick = onDone,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun StepperButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                enabled = enabled,
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) colors.textPrimary else colors.textTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Which categories feed the budget automatically.
 *
 * The list is drawn from the real category table — expense categories for an
 * expense budget, income categories for a savings budget — never a hard-coded set.
 */
@Composable
private fun CategoryRulesSheet(
    title: String,
    categories: List<Category>,
    selected: Set<Long>,
    accent: Color,
    onToggle: (Long) -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit,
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
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.sm))
        Text(
            text = "Pick the categories this budget counts. A transaction you assign to a budget by hand always wins, and never counts twice.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )

        Spacer(Modifier.height(spacing.lg))

        if (categories.isEmpty()) {
            Text(
                text = "No categories of this kind yet. Add one from More → Categories.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textTertiary,
                modifier = Modifier.padding(vertical = 20.dp),
            )
        } else {
            Column(
                modifier = Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                categories.forEach { category ->
                    CategoryRuleCell(
                        category = category,
                        selected = category.id in selected,
                        accent = accent,
                        onClick = { onToggle(category.id) },
                    )
                }
            }
        }

        Spacer(Modifier.height(spacing.xl))

        MoneyButton(
            text = "Done",
            accent = accent,
            onClick = onDone,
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
                    onClick = onClear,
                )
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Clear all rules",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun CategoryRuleCell(
    category: Category,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) accent.copy(alpha = if (colors.isDark) 0.12f else 0.09f)
                else colors.surfaceElevated,
            )
            .border(
                width = 1.dp,
                color = if (selected) accent.copy(alpha = 0.42f) else colors.hairline,
                shape = RoundedCornerShape(16.dp),
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                role = Role.Checkbox,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackerTile(
            icon = CategoryIcons.icon(category.iconKey),
            accent = Color(category.colorArgb),
            size = 38.dp,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = category.name,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = moneyReadableAccent(accent),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
