package com.squid.orbit.feature.money.ui.components

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.feature.money.privacy.maskedAmount
import com.squid.orbit.feature.money.privacy.moneyPrivacyState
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Budget
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import com.squid.orbit.feature.money.domain.CategoryIcons
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.dayHeaderAmount
import com.squid.orbit.feature.money.domain.formatCents
import com.squid.orbit.feature.money.domain.BalanceCorrectionTitle
import com.squid.orbit.feature.money.domain.BudgetPace
import com.squid.orbit.feature.money.domain.PaceKind
import com.squid.orbit.feature.money.domain.isSavings
import com.squid.orbit.feature.money.domain.activePeriod
import com.squid.orbit.feature.money.domain.paceIn
import com.squid.orbit.feature.money.domain.periodTimeProgress
import com.squid.orbit.feature.money.domain.progressIn
import com.squid.orbit.feature.money.domain.toLocalDateTime
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * A wallet at a glance: name, live balance in its own currency, and how much has
 * moved through it.
 *
 * Sized for a horizontal rail — wide enough for a five-figure balance, narrow
 * enough that a second card is always visible, so the rail reads as scrollable.
 *
 * Two states the card has to carry without shouting: **primary** (where new
 * transactions land) and **excluded** (kept out of the home total). Primary gets
 * a small accent label; excluded drops the whole card's opacity rather than
 * adding another badge.
 */
@Composable
fun AccountCard(
    account: Account,
    balanceCents: Long,
    txnCount: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val accountColor = Color(account.colorArgb)

    MoneySurface(
        onClick = onClick,
        accent = accountColor,
        shape = RoundedCornerShape(10.dp),
        padding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        modifier = modifier
            .width(178.dp)
            .padding(top = 14.dp)
            .drawBehind {
                val tab = androidx.compose.ui.geometry.Size(size.width * .48f, 20.dp.toPx())
                val start = androidx.compose.ui.geometry.Offset(8.dp.toPx(), -14.dp.toPx())
                val curve = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx())
                drawRoundRect(MoneyInk, start + androidx.compose.ui.geometry.Offset(4.dp.toPx(), 2.dp.toPx()), tab, curve)
                drawRoundRect(accountColor, start, tab, curve)
                drawRoundRect(MoneyInk, start, tab, curve, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            }
            .graphicsLayer { alpha = if (account.includeInOverview) 1f else 0.55f },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = account.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Outlined.AccountBalanceWallet, null, tint = MoneyInk,
                    modifier = Modifier.size(32.dp).background(accountColor, RoundedCornerShape(5.dp))
                        .border(2.dp, MoneyInk, RoundedCornerShape(5.dp)).padding(5.dp))
            }

            Spacer(Modifier.height(10.dp))

            NetAmountText(
                cents = balanceCents,
                style = MaterialTheme.typography.titleLarge,
                currencyCode = account.currencyCode,
                decimals = account.decimalPrecision,
            )

            Spacer(Modifier.height(6.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = account.currencyCode,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
                Text(
                    text = "  ·  ",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
                Text(
                    text = if (txnCount == 1) "1 entry" else "$txnCount entries",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }

            if (account.isPrimary || !account.includeInOverview) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (!account.includeInOverview) "Not in total" else "Primary",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (account.includeInOverview) moneyReadableAccent(accountColor) else colors.textTertiary,
                )
            }
        }
    }
}

/** Tail card of the account rail. Account creation is never buried in settings. */
@Composable
fun AddAccountCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) OrbitMotion.PressedScale else 1f,
        animationSpec = OrbitMotion.PressSpring,
        label = "addAccountScale",
    )

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .width(142.dp)
            // A fixed height: LazyRow does not support intrinsic measurement, so
            // this card cannot simply match its neighbours.
            .padding(top = 14.dp, end = 5.dp, bottom = 5.dp)
            .height(146.dp)
            .orbitHardShadow(RoundedCornerShape(9.dp), MoneyInk, 4.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(colors.surface)
            .border(2.dp, colors.hairlineStrong, RoundedCornerShape(9.dp))
            .clickable(
                interactionSource = interaction,
                indication = OriginFill(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(colors.money.copy(alpha = 0.14f))
                .border(1.dp, colors.money.copy(alpha = 0.38f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = colors.money,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Add account",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
        )
    }
}

private val budgetEdgeFormat = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())

/**
 * The budget envelope.
 *
 * Two progress ideas live in one bar: the fill is how much of the target has
 * been used or reached, the vertical tick is how far through the period we are.
 * Seeing them apart is the whole point — fill behind tick on an expense budget
 * means you are on track; fill behind tick on a savings goal means you are not.
 *
 * Wording is never shared between the two types. An expense budget is *spent*,
 * a savings budget is *saved*, and "left of" would be wrong for one of them.
 */
@Composable
fun BudgetCard(
    budget: Budget,
    transactions: List<Txn>,
    currencyCode: String,
    decimals: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onMenu: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val accent = Color(budget.colorArgb)
    val hidden = moneyPrivacyState().hidden


    // The live period — not the window the budget was created with. A monthly
    // budget rolls; its card must report on the month you are actually in.
    val today = remember { LocalDate.now() }
    val period = remember(budget, today) { activePeriod(budget, today) }
    val progress = remember(budget, transactions, period) {
        progressIn(budget, transactions, period)
    }
    val pace = remember(budget, progress, period) { paceIn(budget, progress, period, today) }
    val timeFraction = remember(period, today) { periodTimeProgress(period, today) }

    var animate by remember(budget.id) { mutableStateOf(false) }
    LaunchedEffect(budget.id, progress.amountCents) { animate = true }
    val fill by animateFloatAsState(
        targetValue = if (animate) progress.fraction else 0f,
        animationSpec = tween(900, easing = OrbitMotion.Emphasized),
        label = "budgetFill",
    )

    val barColor = when {
        progress.isOverBudget -> colors.expense
        progress.goalReached -> colors.income
        else -> accent
    }

    MoneySurface(
        onClick = onClick,
        accent = accent,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = budget.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(10.dp))
                BudgetTypeChip(budget = budget, accent = accent)
                Spacer(Modifier.weight(1f))
                if (onMenu != null) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = OriginFill(),
                                role = Role.Button,
                                onClickLabel = "Manage ${budget.name}",
                                onClick = onMenu,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Manage ${budget.name}",
                            tint = colors.textTertiary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            if (hidden) {
                Text(maskedAmount(currencyCode),
                    style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
                Text("Budget progress hidden", color = colors.textSecondary)
            } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = formatCents(progress.amountCents, currencyCode, decimals),
                    style = MaterialTheme.typography.titleLarge,
                    color = if (progress.isOverBudget) colors.expense else colors.textPrimary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = budgetProgressWording(
                        budget = budget,
                        targetText = formatCents(progress.targetCents, currencyCode, decimals),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }

            Spacer(Modifier.height(18.dp))

            BudgetProgressBar(fill = fill, timeFraction = timeFraction, barColor = barColor)

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = period.start.format(budgetEdgeFormat),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
                Text(
                    text = "${(progress.rawFraction * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )
                Text(
                    text = period.endInclusive.format(budgetEdgeFormat),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = budgetPaceWording(budget, pace) { cents ->
                    formatCents(cents, currencyCode, decimals)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (progress.isOverBudget) colors.expense else colors.textTertiary,
            )
            }
        }
    }
}

/** Fill = target used. Tick = today. Two different facts in one bar. */
@Composable
fun BudgetProgressBar(
    fill: Float,
    timeFraction: Float,
    barColor: Color,
    modifier: Modifier = Modifier,
    height: Int = 12,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated),
    ) {
        if (fill > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fill)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(barColor),
            )
        }
        if (timeFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(timeFraction)
                    .fillMaxHeight(),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(colors.textPrimary.copy(alpha = 0.55f)),
                )
            }
        }
    }
}

@Composable
fun BudgetTypeChip(budget: Budget, accent: Color, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    Text(
        text = if (budget.isSavings) "SAVINGS" else "EXPENSE",
        style = MaterialTheme.typography.labelSmall,
        color = moneyReadableAccent(accent),
        modifier = modifier
            .clip(RoundedCornerShape(7.dp))
            .background(accent.copy(alpha = if (colors.isDark) 0.12f else 0.09f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

/** "saved of RM2,500" / "spent of RM1,000" — never "left of" for both. */
fun budgetProgressWording(budget: Budget, targetText: String): String =
    if (budget.isSavings) "saved of $targetText" else "spent of $targetText"

/** The daily line. Different sentence per type, and per outcome. */
fun budgetPaceWording(
    budget: Budget,
    pace: BudgetPace,
    format: (Long) -> String,
): String {
    val dayWord = if (pace.daysLeft == 1L) "day" else "days"
    return when (pace.kind) {
        PaceKind.GoalReached -> "Goal reached"
        PaceKind.OverBudget -> "Over budget"
        PaceKind.PeriodFinished -> "Period finished"
        PaceKind.NoTarget -> "No target set"
        PaceKind.OnTrack -> if (budget.isSavings) {
            "Save ${format(pace.perDayCents)}/day for ${pace.daysLeft} more $dayWord"
        } else {
            "About ${format(pace.perDayCents)}/day left for ${pace.daysLeft} more $dayWord"
        }
    }
}

private val rowTimeFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())

/**
 * One transaction. Icon carries the category, the chips carry the account and
 * budget, the amount carries the direction — nothing is repeated twice.
 */
@Composable
fun TransactionRow(
    txn: Txn,
    categoryName: String?,
    categoryIconKey: String?,
    categoryColor: Color?,
    accountName: String?,
    toAccountName: String?,
    budgetName: String?,
    modifier: Modifier = Modifier,
    currencyCode: String = DefaultCurrencyCode,
    decimals: Int = 2,
    onClick: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val hidden = moneyPrivacyState().hidden
    val isTransfer = txn.type == TxnType.TRANSFER
    // A correction is a system record, not something you did with money, so it
    // gets its own icon, its own label and its own colour.
    val isAdjustment = txn.type == TxnType.ADJUSTMENT
    val tint = when {
        isTransfer -> colors.textSecondary
        isAdjustment -> colors.money
        else -> categoryColor ?: colors.money
    }
    val interaction = remember { MutableInteractionSource() }
    // Rows open the editor now, so they have to feel tappable. A soft surface
    // tint and a hair of scale rather than a Material ripple, which would be
    // the loudest thing on the screen.
    val pressed by interaction.collectIsPressedAsState()
    val press by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 1f else 0f,
        animationSpec = OrbitMotion.PressSpring,
        label = "rowPress",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surfacePressed.copy(alpha = colors.surfacePressed.alpha * press))
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = OriginFill(tint),
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(androidx.compose.ui.graphics.lerp(tint, Color.White, .25f))
                .border(2.dp, MoneyInk, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when {
                    isTransfer -> Icons.Rounded.SwapHoriz
                    isAdjustment -> Icons.Rounded.Tune
                    else -> CategoryIcons.icon(categoryIconKey ?: "other")
                },
                contentDescription = null,
                tint = MoneyInk,
                modifier = Modifier.size(22.dp),
            )
        }

        Spacer(Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = when {
                    isAdjustment -> BalanceCorrectionTitle
                    hidden -> if (isTransfer) "Transfer" else categoryName ?: "Transaction"
                    else -> txn.title.ifBlank {
                        if (isTransfer) "Transfer" else categoryName ?: "Untitled"
                    }
                },
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val trail = when {
                    isTransfer -> listOfNotNull(
                        accountName?.let { from -> toAccountName?.let { "$from → $it" } ?: from },
                    )
                    // Says in the row itself why the figure is not spending.
                    isAdjustment -> listOfNotNull(accountName, "not income or expense")
                    else -> listOfNotNull(accountName, budgetName)
                }
                trail.forEach { MetaChip(it) }
                if (trail.isEmpty()) {
                    Text(
                        text = txn.timestamp.toLocalDateTime().format(rowTimeFormat),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                    )
                }
            }
        }

        Spacer(Modifier.width(10.dp))

        AmountText(
            cents = txn.amountCents,
            tone = when (txn.type) {
                TxnType.INCOME -> AmountTone.Income
                TxnType.EXPENSE -> AmountTone.Expense
                TxnType.TRANSFER -> AmountTone.Neutral
                TxnType.ADJUSTMENT -> AmountTone.Adjustment
            },
            style = MaterialTheme.typography.titleMedium,
            showSign = !isTransfer,
            currencyCode = currencyCode,
            decimals = decimals,
        )
    }
}

@Composable
private fun MetaChip(text: String) {
    val colors = OrbitTheme.colors
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textTertiary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(colors.surfaceElevated)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * Day separator in a grouped transaction list, with that day's cash flow on the
 * right.
 *
 * The figure itself — signed, and absent when nothing moved — is
 * [dayHeaderAmount], in the domain, where it can be tested. What is decided here
 * is only how it looks.
 *
 * Signed rather than coloured: this row is a quiet separator above the records
 * themselves, and tinting every one of them income-green or expense-red would
 * turn a month of browsing into a wall of traffic lights. The `+` and `−` say it
 * at the weight the row deserves.
 */
@Composable
fun DayHeaderRow(
    label: String,
    netCents: Long,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textTertiary,
            modifier = Modifier.weight(1f),
        )
        val amount = if (moneyPrivacyState().hidden) maskedAmount("MYR") else dayHeaderAmount(netCents)
        if (amount != null) {
            Text(
                text = amount,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }
}
