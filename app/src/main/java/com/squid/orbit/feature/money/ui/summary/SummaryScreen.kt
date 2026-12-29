package com.squid.orbit.feature.money.ui.summary

import com.squid.orbit.feature.money.ui.components.OriginFill
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.TxnType
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.SummaryRange
import com.squid.orbit.feature.money.domain.SummaryWindow
import com.squid.orbit.feature.money.domain.TrendMode
import com.squid.orbit.feature.money.domain.activeCurrencies
import com.squid.orbit.feature.money.domain.asDateShort
import com.squid.orbit.feature.money.domain.ordered
import com.squid.orbit.feature.money.domain.summaryWindow
import com.squid.orbit.feature.money.domain.trendSeries
import com.squid.orbit.feature.money.domain.asMonthYear
import com.squid.orbit.feature.money.domain.asMoney
import com.squid.orbit.feature.money.domain.between
import com.squid.orbit.feature.money.domain.monthlySummaries
import com.squid.orbit.feature.money.domain.summarise
import com.squid.orbit.feature.money.ui.MoneyState
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.budgets.SheetHandle
import com.squid.orbit.feature.money.ui.entry.OrbitDatePickerDialog
import com.squid.orbit.feature.money.ui.components.AmountTone
import com.squid.orbit.feature.money.ui.components.AmountText
import com.squid.orbit.feature.money.ui.components.MoneyButton
import com.squid.orbit.feature.money.ui.components.MoneyEmptyState
import com.squid.orbit.feature.money.ui.components.MoneyScreenTitle
import com.squid.orbit.feature.money.ui.components.NetAmountText
import com.squid.orbit.feature.money.ui.components.SectionLabel
import com.squid.orbit.feature.money.ui.components.SegmentedToggle
import com.squid.orbit.feature.money.ui.components.SelectPill
import com.squid.orbit.feature.money.ui.components.TrendChart
import com.squid.orbit.feature.money.ui.components.TrendLegend
import java.time.LocalDate

/**
 * Where the money actually went.
 *
 * Two modes rather than two screens: **Current** answers "how is this period
 * going", **History** answers "how have periods compared". Deliberately no pie
 * chart — a ranked list of categories with proportional bars is faster to read and
 * survives having eleven categories.
 */
@Composable
fun SummaryScreen(
    viewModel: MoneyViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    var mode by remember { mutableIntStateOf(0) }
    // One range drives the whole Current tab — the totals, the category ranking
    // and the chart — so the screen never shows two periods at once.
    var range by remember { mutableStateOf(SummaryRange.ThisMonth) }
    var customWindow by remember { mutableStateOf<SummaryWindow?>(null) }

    MoneyBackground() {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(top = spacing.lg, bottom = spacing.xxl),
        ) {
            TrackerTopBar(
                onBack = onBack,
                title = "Money",
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(0),
            )

            Spacer(Modifier.height(spacing.xl))

            MoneyScreenTitle(
                text = "Summary",
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(0),
            )

            Spacer(Modifier.height(spacing.xl))

            SegmentedToggle(
                options = listOf("Current", "History"),
                selectedIndex = mode,
                onSelect = { mode = it },
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(1),
            )

            Spacer(Modifier.height(spacing.xl))

            if (state.transactions.isEmpty()) {
                MoneyEmptyState(
                    icon = Icons.Rounded.PieChart,
                    title = "Nothing to summarise",
                    message = "Once you have recorded a few things, totals and category rankings appear here.",
                    accent = colors.money,
                    modifier = Modifier.padding(horizontal = spacing.gutter),
                )
                return@Column
            }

            if (mode == 0) {
                CurrentSection(
                    viewModel = viewModel,
                    range = range,
                    customWindow = customWindow,
                    onRangeChange = { range = it },
                    onCustomWindow = {
                        customWindow = it
                        range = SummaryRange.Custom
                    },
                )
            } else {
                HistorySection(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun CurrentSection(
    viewModel: MoneyViewModel,
    range: SummaryRange,
    customWindow: SummaryWindow?,
    onRangeChange: (SummaryRange) -> Unit,
    onCustomWindow: (SummaryWindow) -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val today = remember { LocalDate.now() }
    val window = remember(range, customWindow, today) {
        summaryWindow(range, today, customWindow)
    }
    var showCustomSheet by remember { mutableStateOf(false) }

    val periodTxns = remember(state, window) {
        state.transactions.between(window.start, window.endInclusive)
    }
    val summary = remember(periodTxns) { periodTxns.summarise() }

    val byCategory = remember(periodTxns, state.categories) {
        periodTxns
            .filter { it.type == TxnType.EXPENSE }
            .groupBy { it.categoryId }
            .map { (categoryId, list) -> categoryId to list.sumOf { it.amountCents } }
            .sortedByDescending { it.second }
            .take(6)
    }
    val topAmount = byCategory.firstOrNull()?.second ?: 1L

    Column(modifier = Modifier.padding(horizontal = spacing.gutter)) {
        // Scrollable so four readable labels never have to be squeezed into
        // abbreviations on a narrow phone.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SummaryRange.entries.forEach { option ->
                SelectPill(
                    label = option.label,
                    selected = option == range,
                    onClick = {
                        if (option == SummaryRange.Custom) showCustomSheet = true
                        else onRangeChange(option)
                    },
                )
            }
        }

        if (range == SummaryRange.Custom) {
            Spacer(Modifier.height(spacing.md))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${window.start.asDateShort()} – ${window.endInclusive.asDateShort()}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Change",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.money,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = OriginFill(),
                            onClick = { showCustomSheet = true },
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        Spacer(Modifier.height(spacing.xl))

        MoneySurface(accent = colors.money, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Net cash flow".uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
                Spacer(Modifier.height(8.dp))
                NetAmountText(
                    cents = summary.netCents,
                    style = MaterialTheme.typography.headlineMedium,
                )
                Spacer(Modifier.height(4.dp))
                // Named rather than left to be inferred: this is what was earned
                // and spent, not how much the accounts moved. A balance
                // correction changes the second without touching the first.
                Text(
                    text = "Income − expenses. Transfers and balance corrections excluded.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
                Spacer(Modifier.height(18.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Money in",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                        )
                        Spacer(Modifier.height(4.dp))
                        AmountText(
                            cents = summary.incomeCents,
                            tone = AmountTone.Income,
                            showSign = false,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Money out",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                        )
                        Spacer(Modifier.height(4.dp))
                        AmountText(
                            cents = summary.expenseCents,
                            tone = AmountTone.Expense,
                            showSign = false,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(spacing.xxl))

        IncomeVsExpensesCard(
            state = state,
            window = window,
            range = range,
        )

        Spacer(Modifier.height(spacing.xxl))

        SectionLabel(text = "Where it went")
        Spacer(Modifier.height(spacing.md))

        if (byCategory.isEmpty()) {
            Text(
                text = "No spending in this period.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                byCategory.forEach { (categoryId, amount) ->
                    val category = state.categoryOf(categoryId)
                    CategoryBar(
                        name = category?.name ?: "Uncategorised",
                        amountCents = amount,
                        fraction = (amount.toFloat() / topAmount.toFloat()).coerceIn(0f, 1f),
                        color = category?.let { Color(it.colorArgb) } ?: colors.textTertiary,
                    )
                }
            }
        }
    }

    if (showCustomSheet) {
        CustomRangeSheet(
            initial = customWindow ?: window,
            onApply = {
                onCustomWindow(it)
                showCustomSheet = false
            },
            onDismiss = { showCustomSheet = false },
        )
    }
}

/**
 * Income against expenses for the selected period.
 *
 * Mode picks which lines are drawn; the currency switch appears only when the
 * period actually holds more than one, because adding unlike currencies is the
 * one thing this chart must never do.
 */
@Composable
private fun IncomeVsExpensesCard(
    state: MoneyState,
    window: SummaryWindow,
    range: SummaryRange,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    var mode by remember { mutableStateOf(TrendMode.Both) }

    val currencies = remember(state.transactions, state.accounts, window) {
        activeCurrencies(state.transactions, state.accounts, window.start, window.endInclusive)
    }
    val fallback = state.primaryAccount?.currencyCode ?: DefaultCurrencyCode
    var currency by remember { mutableStateOf(fallback) }
    // Keep the choice valid as the window moves: a currency with nothing in this
    // period would chart as a flat zero and read like a bug.
    val activeCurrency = if (currency in currencies) currency else currencies.firstOrNull() ?: fallback
    val decimals = state.accounts
        .firstOrNull { it.currencyCode == activeCurrency }
        ?.decimalPrecision ?: 2

    val series = remember(state.transactions, state.accounts, window, range, activeCurrency) {
        trendSeries(
            transactions = state.transactions,
            accounts = state.accounts,
            currencyCode = activeCurrency,
            start = window.start,
            endInclusive = window.endInclusive,
            bucket = range.chartBucket(window.start, window.endInclusive),
        )
    }

    MoneySurface(accent = colors.money, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Income vs. Expenses",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )

            Spacer(Modifier.height(spacing.lg))

            SegmentedToggle(
                options = TrendMode.entries.map { it.label },
                selectedIndex = TrendMode.entries.indexOf(mode),
                onSelect = { mode = TrendMode.entries[it] },
            )

            if (currencies.size > 1) {
                Spacer(Modifier.height(spacing.md))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    currencies.forEach { code ->
                        SelectPill(
                            label = code,
                            selected = code == activeCurrency,
                            onClick = { currency = code },
                        )
                    }
                }
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = "Shown one currency at a time — Orbit does not convert between them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }

            Spacer(Modifier.height(spacing.lg))

            if (!series.hasActivity || series.points.size < 2) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 34.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "No activity in this period",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Try another range",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                    )
                }
            } else {
                TrendLegend(
                    mode = mode,
                    incomeColor = colors.income,
                    expenseColor = colors.expense,
                )
                Spacer(Modifier.height(spacing.lg))
                TrendChart(
                    series = series,
                    mode = mode,
                    incomeColor = colors.income,
                    expenseColor = colors.expense,
                    decimals = decimals,
                )
            }
        }
    }
}

/**
 * Pick a start and an end, then apply.
 *
 * Two taps into the app's existing date picker rather than a bespoke range
 * calendar: it is the control the rest of Money already uses, and the sheet shows
 * the resulting span before anything is committed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomRangeSheet(
    initial: SummaryWindow,
    onApply: (SummaryWindow) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    var start by remember { mutableStateOf(initial.start) }
    var end by remember { mutableStateOf(initial.endInclusive) }
    var picking by remember { mutableStateOf<Int?>(null) }

    val window = SummaryWindow(start, end).ordered()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceRaised,
        contentColor = colors.textPrimary,
        dragHandle = { SheetHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = spacing.gutter)
                .padding(bottom = 28.dp),
        ) {
            Text(
                text = "Custom range",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(spacing.sm))
            Text(
                text = "Summary and the chart will cover exactly these dates.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )

            Spacer(Modifier.height(spacing.xl))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DateChip(
                    caption = "From",
                    value = window.start.asDateShort(),
                    onClick = { picking = 0 },
                    modifier = Modifier.weight(1f),
                )
                DateChip(
                    caption = "To",
                    value = window.endInclusive.asDateShort(),
                    onClick = { picking = 1 },
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(spacing.md))
            Text(
                text = "${window.days} ${if (window.days == 1L) "day" else "days"}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )

            Spacer(Modifier.height(spacing.xxl))

            MoneyButton(
                text = "Apply range",
                accent = colors.money,
                onClick = { onApply(window) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    when (picking) {
        0 -> OrbitDatePickerDialog(
            initial = start,
            onDismiss = { picking = null },
            onPick = { start = it },
        )
        1 -> OrbitDatePickerDialog(
            initial = end,
            onDismiss = { picking = null },
            onPick = { end = it },
        )
    }
}

@Composable
private fun DateChip(
    caption: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = caption.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.CalendarMonth,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
            )
        }
    }
}

@Composable
private fun CategoryBar(
    name: String,
    amountCents: Long,
    fraction: Float,
    color: Color,
) {
    val colors = OrbitTheme.colors
    val width by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(700, easing = OrbitMotion.Emphasized),
        label = "categoryBar",
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = amountCents.asMoney(),
                style = MaterialTheme.typography.labelLarge,
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(colors.surfaceElevated),
        ) {
            if (width > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(width)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(color.copy(alpha = 0.85f)),
                )
            }
        }
    }
}

@Composable
private fun HistorySection(viewModel: MoneyViewModel) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val months = remember(state) { monthlySummaries(state.transactions, months = 12) }

    Column(
        modifier = Modifier.padding(horizontal = spacing.gutter),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        months.forEach { (month, summary) ->
            MoneySurface(
                accent = null,
                shape = RoundedCornerShape(20.dp),
                padding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = month.atDay(1).asMonthYear(),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        NetAmountText(
                            cents = summary.netCents,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        AmountText(
                            cents = summary.expenseCents,
                            tone = AmountTone.Expense,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(3.dp))
                        AmountText(
                            cents = summary.incomeCents,
                            tone = AmountTone.Income,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}
