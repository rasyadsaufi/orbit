package com.squid.orbit.feature.money.ui.entry

import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.feature.money.ui.components.MoneyInk
import com.squid.orbit.feature.money.ui.components.TuckYellow
import androidx.compose.ui.graphics.graphicsLayer
import com.squid.orbit.feature.money.ui.components.OriginFill
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.PaddingValues
import com.squid.orbit.feature.money.ui.components.MoneySurface
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.domain.CategoryIcons
import com.squid.orbit.feature.money.domain.balanceOf
import com.squid.orbit.feature.money.domain.format

/**
 * The category grid.
 *
 * Four across, tinted dark-glass tiles rather than flat colour swatches — the same
 * recipe as every other icon container in Orbit, so the picker feels like part of
 * the app rather than a palette that wandered in.
 *
 * Shared by the Add Transaction sheet and the Categories library screen.
 */
@Composable
fun CategoryGrid(
    categories: List<Category>,
    selectedId: Long?,
    onSelect: (Category) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = 4,
    onAddNew: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val cells: List<Category?> = categories + if (onAddNew != null) listOf(null) else emptyList()
        cells.chunked(columns).forEachIndexed { index, row ->
            Row(
                modifier = Modifier.fillMaxWidth().pickerEntrance(index),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { category ->
                    if (category == null) {
                        AddCell(
                            onClick = { onAddNew?.invoke() },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        CategoryCell(
                            category = category,
                            selected = category.id == selectedId,
                            onClick = { onSelect(category) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                repeat(columns - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CategoryCell(
    category: Category,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val tint = Color(category.colorArgb)
    val shape = RoundedCornerShape(8.dp)

    Column(
        modifier = modifier.clickable(
            interactionSource = remember0(),
            indication = OriginFill(),
            onClick = onClick,
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .orbitHardShadow(shape, MoneyInk, 4.dp)
                .clip(shape)
                .background(if (selected) TuckYellow else androidx.compose.ui.graphics.lerp(tint, Color.White, .3f))
                .border(2.dp, MoneyInk, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = CategoryIcons.icon(category.iconKey),
                contentDescription = null,
                tint = MoneyInk,
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = category.name,
            style = MaterialTheme.typography.bodySmall,
            color = if (selected) colors.textPrimary else colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun AddCell(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = modifier.clickable(
            interactionSource = remember0(),
            indication = OriginFill(),
            onClick = onClick,
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .orbitHardShadow(shape, MoneyInk, 4.dp)
                .clip(shape)
                .background(colors.surface)
                .border(2.dp, colors.hairlineStrong, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "New category",
                tint = colors.textTertiary,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "New",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
        )
    }
}

/** Bottom-sheet body for choosing a category. */
@Composable
fun CategoryPickerSheet(
    categories: List<Category>,
    selectedId: Long?,
    onSelect: (Category) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 28.dp),
    ) {
        Text(
            text = "Select category",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.xl))
        Column(
            modifier = Modifier
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            CategoryGrid(
                categories = categories,
                selectedId = selectedId,
                onSelect = onSelect,
            )
        }
    }
}

/**
 * Bottom-sheet body for choosing an account.
 *
 * It takes the transaction list rather than a pre-built balance map: the figure
 * shown here comes from `balanceOf`, the same function Money home, Account Detail
 * and Accounts Management use. The old map had a fallback to the raw opening
 * balance, which was a second way of answering "what is in this wallet" and
 * therefore a second way of being wrong.
 */
@Composable
fun AccountPickerSheet(
    title: String,
    accounts: List<Account>,
    transactions: List<Txn>,
    selectedId: Long?,
    onSelect: (Account) -> Unit,
    modifier: Modifier = Modifier,
    trackerStyle: Boolean = false,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 28.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = if (trackerStyle) FontWeight.Black else null,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.lg))
        Column(
            modifier = Modifier
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            accounts.forEachIndexed { index, account ->
                val tint = Color(account.colorArgb)
                val selected = account.id == selectedId
                val amount = if (com.squid.orbit.feature.money.privacy.moneyPrivacyState().hidden)
                    "••••••" else account.format(balanceOf(account, transactions))
                if (trackerStyle) {
                    val ink = if (selected) MoneyInk else colors.textPrimary
                    MoneySurface(
                        modifier = Modifier.fillMaxWidth().pickerEntrance(index),
                        fill = if (selected) TuckYellow else colors.surface,
                        padding = PaddingValues(14.dp),
                        onClick = { onSelect(account) },
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val shape = RoundedCornerShape(7.dp)
                            Box(Modifier.size(36.dp).background(androidx.compose.ui.graphics.lerp(tint, Color.White, .25f), shape)
                                .border(2.dp, MoneyInk, shape), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.AccountBalanceWallet, null, tint = MoneyInk, modifier = Modifier.size(21.dp))
                            }
                            Spacer(Modifier.size(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(account.name, color = ink, fontWeight = FontWeight.ExtraBold,
                                    style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(amount, color = ink, fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                            if (selected) Icon(Icons.Rounded.Check, "Selected", tint = MoneyInk)
                        }
                    }
                } else Row(
                    modifier = Modifier
                        .fillMaxWidth().pickerEntrance(index)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (selected) tint.copy(alpha = 0.14f) else colors.surfaceElevated,
                        )
                        .border(
                            width = 1.dp,
                            color = if (selected) tint.copy(alpha = 0.5f) else colors.hairline,
                            shape = RoundedCornerShape(8.dp),
                        )
                        .clickable(
                            interactionSource = remember0(),
                            indication = OriginFill(),
                            onClick = { onSelect(account) },
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(tint),
                    )
                    Spacer(Modifier.size(12.dp))
                    Text(
                        text = account.name,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = amount,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}

/** Tiny helper so every clickable in this file does not repeat the same remember. */
@Composable
private fun remember0(): MutableInteractionSource =
    androidx.compose.runtime.remember { MutableInteractionSource() }

@Composable
private fun Modifier.pickerEntrance(index: Int): Modifier {
    val progress = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        progress.animateTo(1f, androidx.compose.animation.core.tween(210, index.coerceAtMost(6) * 32))
    }
    return graphicsLayer {
        alpha = progress.value
        translationY = -8.dp.toPx() * (1f - progress.value)
        scaleX = .97f + .03f * progress.value
        scaleY = scaleX
    }
}
