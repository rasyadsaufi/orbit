package com.squid.orbit.feature.money.ui.components

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.feature.money.ui.components.TuckYellow
import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.feature.money.privacy.maskedAmount
import com.squid.orbit.feature.money.privacy.moneyPrivacyState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ArrowDropUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.PeriodSummary
import com.squid.orbit.feature.money.domain.asMoney
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Out / in / net for a period, in one strip.
 *
 * Deliberately not three cards: this is supporting information above a list, and
 * giving it card weight would compete with the list itself.
 *
 * ## Why every number here is now named
 *
 * It used to be two arrows and an `=`, which left the third figure to be guessed
 * at — and the obvious guess, "this is how much my accounts moved", is the one
 * thing it is not. It is income minus expenses, with transfers and balance
 * corrections excluded, so it says so: **Net cash flow**. Correcting a wallet's
 * balance changes what you hold without being either earning or spending, and
 * this strip is about the second.
 */
@Composable
fun SummaryStrip(
    summary: PeriodSummary,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val hidden = moneyPrivacyState().hidden
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(end = 4.dp, bottom = 5.dp)
            .orbitHardShadow(RoundedCornerShape(8.dp), Color.Black, 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceElevated)
            .border(2.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        SummaryCell(
            modifier = Modifier.weight(1f),
            label = "Money in",
            icon = Icons.Rounded.ArrowDropUp,
            amount = if (hidden) maskedAmount("MYR") else summary.incomeCents.asMoney(),
            tint = colors.income,
        )
        StripDivider()
        SummaryCell(
            modifier = Modifier.weight(1f),
            label = "Money out",
            icon = Icons.Rounded.ArrowDropDown,
            amount = if (hidden) maskedAmount("MYR") else summary.expenseCents.asMoney(),
            tint = colors.expense,
        )
        StripDivider()
        Column(Modifier.weight(1.12f), horizontalAlignment = Alignment.End) {
            StripLabel(text = "Net cash flow")
            Spacer(Modifier.height(2.dp))
            NetAmountText(
                cents = summary.netCents,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun StripDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 5.dp)
            .size(width = 1.dp, height = 26.dp)
            .background(OrbitTheme.colors.hairline),
    )
}

@Composable
private fun StripLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = OrbitTheme.colors.textTertiary,
        maxLines = 1,
    )
}

@Composable
private fun SummaryCell(modifier: Modifier, label: String, icon: ImageVector, amount: String, tint: Color) {
    Column(modifier) {
        StripLabel(text = label)
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(12.dp),
            )
            Spacer(Modifier.width(2.dp))
            Text(
                text = amount,
                style = MaterialTheme.typography.labelLarge,
                color = tint,
            )
        }
    }
}

/**
 * Browse one month at a time with swipe or the adjacent controls.
 */
@Composable
fun MonthStrip(
    selected: YearMonth,
    onSelect: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
    monthsBack: Int = 24,
    monthsForward: Int = 3,
) {
    val current = remember { YearMonth.now() }
    val months = remember(current) {
        (-monthsBack..monthsForward).map { current.plusMonths(it.toLong()) }
    }
    val selectedIndex = months.indexOf(selected).coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = selectedIndex) { months.size }
    LaunchedEffect(selectedIndex) {
        if (pager.currentPage != selectedIndex) pager.animateScrollToPage(selectedIndex)
    }
    LaunchedEffect(pager.settledPage) {
        if (pager.settledPage != selectedIndex && !pager.isScrollInProgress)
            onSelect(months[pager.settledPage])
    }
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        MonthArrow("‹", selectedIndex > 0) { onSelect(selected.minusMonths(1)) }
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(months[page].format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())),
                    style = MaterialTheme.typography.titleMedium, color = OrbitTheme.colors.textPrimary)
            }
        }
        MonthArrow("›", selectedIndex < months.lastIndex) { onSelect(selected.plusMonths(1)) }
    }
}

@Composable
private fun MonthArrow(label: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val colors = OrbitTheme.colors
    Box(Modifier.size(46.dp).orbitHardShadow(shape, MoneyInk, 4.dp)
        .clip(shape).background(colors.surface).border(2.dp, colors.hairlineStrong, shape)
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.headlineMedium,
            color = colors.textPrimary.copy(alpha = if (enabled) 1f else .35f))
    }
}

/** Two-option capsule, used for Current / History on the Summary screen. */
@Composable
fun SegmentedToggle(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = OrbitTheme.colors.money,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier.fillMaxWidth().padding(end = 4.dp, bottom = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        options.forEachIndexed { index, label ->
            val isSelected = index == selectedIndex
            val interaction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .orbitHardShadow(RoundedCornerShape(8.dp), MoneyInk, 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSelected) TuckYellow else colors.surface)
                    .border(2.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
                    .clickable(
                        interactionSource = interaction,
                        indication = OriginFill(accent),
                        onClick = { onSelect(index) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) MoneyInk else colors.textPrimary,
                )
            }
        }
    }
}

/** Small manual lerp so components do not need the graphics lerp import. */
private fun lerpColor(from: Color, to: Color, fraction: Float): Color = Color(
    red = from.red + (to.red - from.red) * fraction,
    green = from.green + (to.green - from.green) * fraction,
    blue = from.blue + (to.blue - from.blue) * fraction,
    alpha = from.alpha + (to.alpha - from.alpha) * fraction,
)
