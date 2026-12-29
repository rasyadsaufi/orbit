package com.squid.orbit.feature.money.ui.budgets

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.feature.money.ui.components.moneyReadableAccent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.DonutSmall
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.TrackerTile
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.CategoryIcons
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.asDayHeader
import com.squid.orbit.feature.money.domain.budgetCategoryBreakdown
import com.squid.orbit.feature.money.domain.budgetCumulativeSeries
import com.squid.orbit.feature.money.domain.formatCents
import com.squid.orbit.feature.money.domain.groupedByDay
import com.squid.orbit.feature.money.domain.isSavings
import com.squid.orbit.feature.money.domain.scheduleLabel
import com.squid.orbit.feature.money.domain.taggedToBudget
import com.squid.orbit.feature.money.domain.activePeriod
import com.squid.orbit.feature.money.domain.contributionsIn
import com.squid.orbit.feature.money.domain.paceIn
import com.squid.orbit.feature.money.domain.periodTimeProgress
import com.squid.orbit.feature.money.domain.progressIn
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.components.BudgetProgressBar
import com.squid.orbit.feature.money.ui.components.BudgetTypeChip
import com.squid.orbit.feature.money.ui.components.CategoryDonut
import com.squid.orbit.feature.money.ui.components.DayHeaderRow
import com.squid.orbit.feature.money.ui.components.MoneyEmptyState
import com.squid.orbit.feature.money.ui.components.SectionLabel
import com.squid.orbit.feature.money.ui.components.TransactionRow
import com.squid.orbit.feature.money.ui.components.budgetPaceWording
import com.squid.orbit.feature.money.ui.components.budgetProgressWording
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val heroDateFormat = DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())

/**
 * Everything about one budget.
 *
 * Top to bottom the screen answers: where am I against the plan (hero), what is
 * using it up (donut and category rows), how did it get here (cumulative chart),
 * and which records are responsible (transactions). The `+` adds another real
 * transaction toward it — never a number typed straight into the budget.
 *
 * The budget's own colour tints the hero band, the bar, the chart line and the
 * ring, and nothing else; the rest of the screen stays on Orbit's graphite.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetDetailScreen(
    viewModel: MoneyViewModel,
    budgetId: Long,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onAddTransaction: () -> Unit,
    onOpenTransaction: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val budget = state.budgetOf(budgetId)
    var showMenu by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf(false) }

    if (budget == null) {
        MoneyBackground {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = spacing.lg),
            ) {
                TrackerTopBar(
                    onBack = onBack,
                    title = "Budgets",
                    modifier = Modifier.padding(horizontal = spacing.gutter),
                )
                MoneyEmptyState(
                    icon = Icons.Rounded.DonutSmall,
                    title = "Budget not found",
                    message = "This budget no longer exists.",
                    accent = colors.money,
                    modifier = Modifier.padding(horizontal = spacing.gutter),
                )
            }
        }
        return
    }

    val accent = Color(budget.colorArgb)
    val currencyCode = state.primaryAccount?.currencyCode ?: DefaultCurrencyCode
    val decimals = state.primaryAccount?.decimalPrecision ?: 2
    fun money(cents: Long) = formatCents(cents, currencyCode, decimals)

    val today = remember { LocalDate.now() }
    // Resolved once and handed to every section below, so the hero, the donut,
    // the chart and the list are guaranteed to be describing the same window.
    val period = remember(budget, today) { activePeriod(budget, today) }
    val progress = remember(budget, state.transactions, period) {
        progressIn(budget, state.transactions, period)
    }
    val pace = remember(budget, progress, period) { paceIn(budget, progress, period, today) }
    val slices = remember(budget, state.transactions, period) {
        budgetCategoryBreakdown(budget, state.transactions, period)
    }
    val series = remember(budget, state.transactions, period) {
        budgetCumulativeSeries(budget, state.transactions, period)
    }
    val contributions = remember(budget, state.transactions, period) {
        contributionsIn(budget, state.transactions, period)
    }
    val groups = remember(contributions) { contributions.groupedByDay() }

    val barColor = when {
        progress.isOverBudget -> colors.expense
        progress.goalReached -> colors.income
        else -> accent
    }

    MoneyBackground() {
        Box(modifier = modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .verticalScroll(rememberScrollState())
                    .padding(top = spacing.lg, bottom = 120.dp),
            ) {
                // ------------------------------------------------------- header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.gutter)
                        .entrance(0),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrackerTopBar(
                        onBack = onBack,
                        title = "Budgets",
                        modifier = Modifier.weight(1f),
                    )
                    CircleAction(
                        icon = Icons.Rounded.Edit,
                        label = "Edit budget",
                        onClick = onEdit,
                    )
                    Spacer(Modifier.width(10.dp))
                    CircleAction(
                        icon = Icons.Rounded.MoreVert,
                        label = "Budget options",
                        onClick = { showMenu = true },
                    )
                }

                Spacer(Modifier.height(spacing.xl))

                // --------------------------------------------------- hero band
                BudgetHero(
                    name = budget.name,
                    typeChip = { BudgetTypeChip(budget = budget, accent = accent) },
                    accent = accent,
                    barColor = barColor,
                    amountText = money(progress.amountCents),
                    wording = budgetProgressWording(budget, money(progress.targetCents)),
                    remainingText = if (progress.isOverBudget) {
                        "${money(-progress.remainingCents)} over the limit"
                    } else {
                        "${money(progress.remainingCents)} " +
                            if (budget.isSavings) "still to save" else "still available"
                    },
                    percentText = "${(progress.rawFraction * 100).roundToInt()}%",
                    startText = period.start.format(heroDateFormat),
                    endText = period.endInclusive.format(heroDateFormat),
                    periodNote = if (period.index == 0) null else budget.scheduleLabel(),
                    fillFraction = progress.fraction,
                    timeFraction = periodTimeProgress(period, today),
                    paceText = budgetPaceWording(budget, pace) { money(it) },
                    isOver = progress.isOverBudget,
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(1),
                )

                Spacer(Modifier.height(spacing.xxl))

                if (!progress.hasActivity) {
                    MoneyEmptyState(
                        icon = Icons.Rounded.DonutSmall,
                        title = "No activity yet",
                        message = if (budget.categoryIds.isEmpty()) {
                            "Nothing has been recorded toward this budget. Add a transaction with +, or set category rules in Edit so matching entries count automatically."
                        } else {
                            "Nothing has been recorded toward this budget in this period yet."
                        },
                        accent = accent,
                        actionLabel = if (budget.categoryIds.isEmpty()) "Set category rules" else null,
                        onAction = if (budget.categoryIds.isEmpty()) onEdit else null,
                        modifier = Modifier
                            .padding(horizontal = spacing.gutter)
                            .entrance(2),
                    )
                } else {
                    // ------------------------------------------------- categories
                    SectionLabel(
                        text = if (budget.isSavings) "Where it came from" else "Where it went",
                        modifier = Modifier
                            .padding(horizontal = spacing.gutter)
                            .entrance(2),
                    )
                    Spacer(Modifier.height(spacing.lg))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.gutter)
                            .entrance(2),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CategoryDonut(
                            segments = slices.map { slice ->
                                val category = state.categoryOf(slice.categoryId)
                                (category?.let { Color(it.colorArgb) } ?: accent) to slice.fraction
                            },
                            centerLabel = if (budget.isSavings) "Saved" else "Spent",
                            centerValue = money(progress.amountCents),
                        )

                        Spacer(Modifier.height(spacing.xl))

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(spacing.md),
                        ) {
                            slices.forEach { slice ->
                                val category = state.categoryOf(slice.categoryId)
                                BudgetCategoryRow(
                                    name = category?.name ?: "Uncategorised",
                                    iconKey = category?.iconKey ?: "other",
                                    tint = category?.let { Color(it.colorArgb) } ?: accent,
                                    amountText = money(slice.amountCents),
                                    shareText = "${(slice.fraction * 100).roundToInt()}% of " +
                                        if (budget.isSavings) "saving" else "spending",
                                    countText = if (slice.count == 1) "1 transaction"
                                    else "${slice.count} transactions",
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(spacing.xxl))

                    // ------------------------------------------------------ chart
                    SectionLabel(
                        text = "Progress over the period",
                        modifier = Modifier
                            .padding(horizontal = spacing.gutter)
                            .entrance(3),
                    )
                    Spacer(Modifier.height(spacing.md))
                    MoneySurface(
                        accent = accent,
                        padding = PaddingValues(start = 12.dp, end = 16.dp, top = 18.dp, bottom = 14.dp),
                        modifier = Modifier
                            .padding(horizontal = spacing.gutter)
                            .entrance(3),
                    ) {
                        if (series.size < 2) {
                            Text(
                                text = "This period is too short to draw a line.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                            )
                        } else {
                            BudgetProgressChart(
                                points = series,
                                goalCents = budget.limitCents,
                                accent = accent,
                                currencyCode = currencyCode,
                                decimals = decimals,
                                today = today,
                            )
                        }
                    }

                    Spacer(Modifier.height(spacing.xxl))

                    // ----------------------------------------------- transactions
                    SectionLabel(
                        text = "Contributing transactions",
                        modifier = Modifier
                            .padding(horizontal = spacing.gutter)
                            .entrance(4),
                    )

                    Column(
                        modifier = Modifier
                            .padding(horizontal = spacing.gutter)
                            .entrance(4),
                    ) {
                        groups.forEach { group ->
                            DayHeaderRow(
                                label = group.date.asDayHeader(),
                                netCents = 0L,
                            )
                            group.entries.forEach { txn ->
                                val category = state.categoryOf(txn.categoryId)
                                val owner = state.accountOf(txn.accountId)
                                TransactionRow(
                                    txn = txn,
                                    categoryName = category?.name,
                                    categoryIconKey = category?.iconKey,
                                    categoryColor = category?.let { Color(it.colorArgb) },
                                    accountName = owner?.name,
                                    toAccountName = null,
                                    budgetName = budget.name,
                                    currencyCode = owner?.currencyCode ?: currencyCode,
                                    decimals = owner?.decimalPrecision ?: decimals,
                                    onClick = { onOpenTransaction(txn.id) },
                                )
                            }
                        }

                        Spacer(Modifier.height(spacing.lg))

                        Text(
                            text = "Total toward this budget: ${money(progress.amountCents)} · " +
                                if (progress.contributionCount == 1) "1 transaction"
                                else "${progress.contributionCount} transactions",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                        )
                    }
                }
            }

            // The one primary action. It opens the entry form; it never writes
            // a number into the budget.
            BudgetFab(
                accent = accent,
                label = if (budget.isSavings) "Add income toward ${budget.name}"
                else "Add expense against ${budget.name}",
                onClick = onAddTransaction,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(end = 20.dp, bottom = 24.dp),
            )
        }
    }

    if (showMenu) {
        ModalBottomSheet(
            onDismissRequest = { showMenu = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            BudgetDetailMenuSheet(
                featured = budget.featured,
                accent = accent,
                onEdit = {
                    showMenu = false
                    onEdit()
                },
                onToggleFeatured = {
                    viewModel.setBudgetFeatured(budget.id, !budget.featured)
                    showMenu = false
                },
                onDelete = {
                    showMenu = false
                    pendingDelete = true
                },
            )
        }
    }

    if (pendingDelete) {
        ModalBottomSheet(
            onDismissRequest = { pendingDelete = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            DeleteBudgetSheet(
                budget = budget,
                contributionCount = state.transactions.taggedToBudget(budget.id),
                onConfirm = {
                    viewModel.deleteBudget(budget)
                    pendingDelete = false
                    onBack()
                },
                onCancel = { pendingDelete = false },
            )
        }
    }
}

/**
 * The hero band.
 *
 * Tinted with the budget's colour so the screen is identifiably *this* budget,
 * at an alpha low enough that the graphite underneath still reads as the app.
 */
@Composable
private fun BudgetHero(
    name: String,
    typeChip: @Composable () -> Unit,
    accent: Color,
    barColor: Color,
    amountText: String,
    wording: String,
    remainingText: String,
    percentText: String,
    startText: String,
    endText: String,
    periodNote: String?,
    fillFraction: Float,
    timeFraction: Float,
    paceText: String,
    isOver: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors

    var animate by remember(name, amountText) { mutableStateOf(false) }
    LaunchedEffect(name, amountText) { animate = true }
    val fill by animateFloatAsState(
        targetValue = if (animate) fillFraction else 0f,
        animationSpec = tween(900, easing = OrbitMotion.Emphasized),
        label = "heroFill",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                        accent.copy(alpha = if (colors.isDark) 0.05f else 0.04f),
                    ),
                ),
            )
            .border(1.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(28.dp))
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = name,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(10.dp))
            typeChip()
        }

        Spacer(Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = amountText,
                style = MaterialTheme.typography.displaySmall,
                color = if (isOver) colors.expense else accent,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = wording,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textSecondary,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }

        Spacer(Modifier.height(4.dp))

        Text(
            text = remainingText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isOver) colors.expense else colors.textSecondary,
        )

        Spacer(Modifier.height(20.dp))

        BudgetProgressBar(fill = fill, timeFraction = timeFraction, barColor = barColor, height = 14)

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = startText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
            Text(
                text = percentText,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
            )
            Text(
                text = endText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                // Says why the dates are not the ones the budget was created
                // with, once its schedule has rolled past the first window.
                text = periodNote ?: "the marker is today",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = paceText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isOver) colors.expense else colors.textSecondary,
        )
    }
}

@Composable
private fun BudgetCategoryRow(
    name: String,
    iconKey: String,
    tint: Color,
    amountText: String,
    shareText: String,
    countText: String,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackerTile(
            icon = CategoryIcons.icon(iconKey),
            accent = tint,
            size = 42.dp,
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = shareText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = amountText,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = countText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }
}

@Composable
private fun BudgetDetailMenuSheet(
    featured: Boolean,
    accent: Color,
    onEdit: () -> Unit,
    onToggleFeatured: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        MenuRow(Icons.Rounded.Edit, "Edit budget", accent, onEdit)
        MenuRow(
            icon = Icons.Rounded.Category,
            label = if (featured) "Hide from Money home" else "Show on Money home",
            tint = colors.money,
            onClick = onToggleFeatured,
        )
        MenuRow(Icons.Rounded.DonutSmall, "Delete budget", colors.expense, onDelete)
    }
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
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
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun CircleAction(icon: ImageVector, label: String, onClick: () -> Unit) {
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
            tint = colors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun BudgetFab(
    accent: Color,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = OrbitMotion.PressSpring,
        label = "budgetFab",
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .size(60.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(accent.copy(alpha = if (colors.isDark) 0.18f else 0.14f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .clickable(
                interactionSource = interaction,
                indication = OriginFill(),
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = label,
            tint = moneyReadableAccent(accent),
            modifier = Modifier.size(26.dp),
        )
    }
}
