package com.squid.orbit.feature.money.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material3.TextButton
import com.squid.orbit.feature.money.domain.dailyActivity
import com.squid.orbit.feature.money.ui.components.SelectPill
import java.time.YearMonth
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.DailyMoneyActivity
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.asDayHeader
import com.squid.orbit.feature.money.domain.formatCents
import com.squid.orbit.feature.money.ui.MoneyState
import com.squid.orbit.feature.money.ui.budgets.SheetHandle
import com.squid.orbit.feature.money.ui.components.SectionLabel
import com.squid.orbit.feature.money.ui.components.TransactionRow
import java.time.LocalDate

/**
 * The money calendar at the foot of Money home.
 *
 * One square per day, coloured by what that day did to the user's money, and
 * tappable to see the entries behind it. It answers a question the lists above it
 * cannot: *when* does money move, and in which direction.
 *
 * Everything on screen is derived from the same observed transaction list the rest
 * of the module reads — see `domain/MoneyActivity.kt`. Adding, editing or deleting
 * a transaction moves the square on the next Room emission, with no refresh.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoneyActivitySection(
    state: MoneyState,
    onOpenTransaction: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    val today = remember { LocalDate.now() }
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    val calendar = remember(state.transactions, state.accounts, month) {
        dailyActivity(state.transactions, state.accounts, month.atDay(1), month.atEndOfMonth())
    }
    var selected by remember { mutableStateOf<LocalDate?>(null) }

    Column(modifier = modifier.fillMaxWidth()) {
        SectionLabel(
            text = "Money activity",
            modifier = Modifier.padding(horizontal = spacing.gutter),
        )
        Spacer(Modifier.height(spacing.xs))
        Text(
            text = "Your financial activity over time",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
            modifier = Modifier.padding(horizontal = spacing.gutter),
        )

        Spacer(Modifier.height(spacing.md))

        MoneySurface(
            accent = colors.money,
            modifier = Modifier.padding(horizontal = spacing.gutter),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                MonthlyActivity(month, calendar, today, { month = it }, { selected = it })
            }
        }
    }

    val day = selected
    if (day != null) {
        ModalBottomSheet(
            onDismissRequest = { selected = null },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            DayActivitySheet(
                date = day,
                activity = calendar[day],
                state = state,
                onOpenTransaction = { id ->
                    // Close the day sheet first; the editor is a full screen.
                    selected = null
                    onOpenTransaction(id)
                },
            )
        }
    }
}

@Composable
private fun MonthlyActivity(
    month: YearMonth, days: Map<LocalDate, DailyMoneyActivity>, today: LocalDate,
    change: (YearMonth) -> Unit, select: (LocalDate) -> Unit,
) {
    val colors = OrbitTheme.colors
    var skyline by remember { mutableStateOf(false) }
    var angle by remember { mutableStateOf(-9f) }
    val lift by animateFloatAsState(if (skyline) 1f else 0f, tween(540), label = "skyline")
    val counts = (1..month.lengthOfMonth()).map { days[month.atDay(it)]?.transactionCount ?: 0 }
    val peak = counts.max().coerceAtLeast(1)
    val first = month.atDay(1).dayOfWeek.value % 7
    var streak = 0
    var longest = 0
    counts.forEachIndexed { i, count ->
        if (!month.atDay(i + 1).isAfter(today)) {
            streak = if (count > 0) streak + 1 else 0
            longest = maxOf(longest, streak)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { change(month.minusMonths(1)) }) { Text("‹") }
        Text(month.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy")),
            color = colors.textPrimary, style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = { change(month.plusMonths(1)) }) { Text("›") }
    }
    Text(if (counts.sum() == 1) "1 transaction" else "${counts.sum()} transactions", color = colors.textSecondary)
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SelectPill(label = "Grid", selected = !skyline, onClick = { skyline = false })
        SelectPill(label = "Skyline", selected = skyline, onClick = { skyline = true })
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)
        .pointerInput(skyline) {
            if (skyline) detectHorizontalDragGestures { _, dx ->
                angle = (angle + dx * .09f).coerceIn(-19f, 19f)
            }
        }
        .graphicsLayer {
            rotationX = 43f * lift
            rotationZ = angle * lift
            scaleX = 1f - .15f * lift
            cameraDistance = 20f * density
        }) {
        Row(Modifier.fillMaxWidth()) {
            listOf("Su","Mo","Tu","We","Th","Fr","Sa").forEach {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(it, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        repeat((first + counts.size + 6) / 7) { week ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { col ->
                    val i = week * 7 + col - first
                    Box(Modifier.weight(1f).height(42.dp).padding(2.dp)) {
                        if (i in counts.indices) {
                            val date = month.atDay(i + 1)
                            val n = counts[i]
                            val tone = when (n) {
                                0 -> if (colors.isDark) Color(0xFF363636) else Color(0xFFEBEDF0)
                                1 -> Color(0xFFAFE4BE)
                                2 -> Color(0xFF68CE87)
                                3 -> Color(0xFF2EB757)
                                else -> Color(0xFF13833C)
                            }
                            val shape = RoundedCornerShape(5.dp)
                            val rise = 30f * lift * n / peak
                            Box(Modifier.fillMaxWidth().height(38.dp)
                                .semantics { contentDescription = "$date, $n transactions" }
                                .clickable { select(date) }) {
                                if (rise > 0f) Canvas(Modifier.fillMaxWidth().height(38.dp)) {
                                    val height = rise.dp.toPx()
                                    drawRect(Color(0xFF167246), topLeft = androidx.compose.ui.geometry.Offset(0f, -height),
                                        size = androidx.compose.ui.geometry.Size(size.width, size.height + height))
                                }
                                Box(Modifier.fillMaxWidth().height(38.dp)
                                    .graphicsLayer { translationY = -rise.dp.toPx() }
                                    .background(tone, shape)
                                    .then(if (today == date) Modifier.border(2.dp, colors.textPrimary, shape) else Modifier),
                                    contentAlignment = Alignment.Center) {
                                    Text((i + 1).toString(), style = MaterialTheme.typography.labelMedium,
                                        color = if (n >= 4 || n == 0 && colors.isDark) Color.White else Color.Black)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    fun duration(n: Int) = if (n == 1) "1 day" else "$n days"
    Text("Current streak  ${duration(streak)}   ·   Longest  ${duration(longest)}",
        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    if (counts.sum() > 0) Text("Busiest day  $peak on ${month.atDay(counts.indexOf(peak) + 1)}",
        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
}

/**
 * One day's entries.
 *
 * The date and its result up top, then the transactions themselves in the same
 * rows the Transactions tab uses — a day is inspected here, not re-designed.
 */
@Composable
private fun DayActivitySheet(
    date: LocalDate,
    activity: DailyMoneyActivity?,
    state: MoneyState,
    onOpenTransaction: (Long) -> Unit,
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
            text = date.asDayHeader(),
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )

        if (activity == null || !activity.hasActivity) {
            Spacer(Modifier.height(spacing.sm))
            Text(
                text = "No financial activity",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textTertiary,
            )
            Spacer(Modifier.height(spacing.lg))
            return@Column
        }

        Spacer(Modifier.height(spacing.xs))
        DayNetLine(activity = activity, state = state)

        val extras = buildList {
            if (activity.transferCount > 0) {
                val word = if (activity.transferCount == 1) "transfer" else "transfers"
                add("${activity.transferCount} $word")
            }
            if (activity.adjustmentByCurrency.isNotEmpty()) add("balance corrections")
        }
        if (extras.isNotEmpty()) {
            Spacer(Modifier.height(spacing.xs))
            Text(
                // Says why the net does not match the rows below it.
                text = "${extras.joinToString(" and ")} shown below, not counted in the total",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }

        Spacer(Modifier.height(spacing.lg))

        Column(
            modifier = Modifier
                .heightIn(max = 400.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            activity.transactions.forEach { txn ->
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

/**
 * The day's result.
 *
 * A single-currency day gets one figure. A day that touched two currencies gets
 * one line each — adding them would require a rate this app deliberately does not
 * have.
 */
@Composable
private fun DayNetLine(activity: DailyMoneyActivity, state: MoneyState) {
    val colors = OrbitTheme.colors

    fun decimalsFor(code: String): Int =
        state.accounts.firstOrNull { it.currencyCode == code }?.decimalPrecision ?: 2

    fun toneOf(net: Long): Color = when {
        net > 0L -> colors.income
        net < 0L -> colors.expense
        else -> colors.textSecondary
    }

    val nets = activity.netByCurrency
    when {
        // Only transfers and corrections: nothing was earned or spent.
        nets.isEmpty() -> {
            val code = fallbackCurrency(activity, state)
            Text(
                text = formatCents(0L, code, decimalsFor(code)),
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textSecondary,
            )
        }

        nets.size == 1 -> {
            val (code, net) = nets.entries.first()
            Text(
                text = formatCents(net, code, decimalsFor(code), signed = true),
                style = MaterialTheme.typography.headlineSmall,
                color = toneOf(net),
            )
        }

        else -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            nets.entries.sortedBy { it.key }.forEach { (code, net) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = code,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                        modifier = Modifier.width(46.dp),
                    )
                    Text(
                        text = formatCents(net, code, decimalsFor(code), signed = true),
                        style = MaterialTheme.typography.titleMedium,
                        color = toneOf(net),
                    )
                }
            }
        }
    }
}

/** For a day of transfers and corrections only, report in the account's currency. */
private fun fallbackCurrency(activity: DailyMoneyActivity, state: MoneyState): String =
    activity.transactions.firstOrNull()
        ?.let { txn -> state.accountOf(txn.accountId)?.currencyCode }
        ?: state.primaryAccount?.currencyCode
        ?: DefaultCurrencyCode
