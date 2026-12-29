package com.squid.orbit.feature.money.ui.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RateReview
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.TrackerTile
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.OrbitHues
import com.squid.orbit.feature.money.ui.components.MoneyScreenTitle
import com.squid.orbit.feature.money.ui.components.SectionLabel

/** Keys are routed by [com.squid.orbit.feature.money.ui.more.MoneyUtilityScreen]. */
object MoneyUtility {
    const val Commitments = "commitments"
    const val Accounts = "accounts"
    const val Categories = "categories"
    const val Settings = "settings"
    const val Calendar = "calendar"
    const val Activity = "activity"
    const val Help = "help"
    const val Feedback = "feedback"
    const val About = "about"
}

private data class UtilityItem(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val hue: Int,
)

/**
 * The drawer for everything that is not a daily action.
 *
 * Two tiers on purpose: the things that change your data (summary, accounts,
 * categories) get full-width rows; everything else sits in a quieter grid so the
 * screen does not read as one long undifferentiated list.
 */
@Composable
fun MoreScreen(
    onBack: () -> Unit,
    onOpenSummary: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenUtility: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    val grid = listOf(
        UtilityItem(MoneyUtility.Settings, "Settings", Icons.Rounded.Settings, OrbitHues.Slate),
        UtilityItem(MoneyUtility.Calendar, "Calendar", Icons.Rounded.CalendarMonth, OrbitHues.Sky),
        UtilityItem(MoneyUtility.Activity, "Activity log", Icons.Rounded.History, OrbitHues.Periwinkle),
        UtilityItem(MoneyUtility.Help, "Help & FAQ", Icons.Rounded.HelpOutline, OrbitHues.Teal),
        UtilityItem(MoneyUtility.Feedback, "Notes to self", Icons.Rounded.RateReview, OrbitHues.Sand),
        UtilityItem(MoneyUtility.About, "About Money", Icons.Rounded.Info, OrbitHues.Olive),
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .verticalScroll(rememberScrollState())
            .padding(top = spacing.xl, bottom = 120.dp),
    ) {
        com.squid.orbit.feature.money.ui.components.TrackerTopBar(onBack,
            Modifier.padding(horizontal = spacing.gutter), "Money")
        Spacer(Modifier.height(spacing.lg))
        MoneyScreenTitle(
            text = "More",
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(0),
        )

        Spacer(Modifier.height(spacing.xl))

        Column(
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(1),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            PrimaryRow(
                icon = Icons.Rounded.PieChart,
                accent = colors.money,
                title = "Spending summary",
                subtitle = "Totals by period, current and past",
                onClick = onOpenSummary,
            )
            PrimaryRow(
                icon = Icons.Rounded.AccountBalanceWallet,
                accent = Color(OrbitHues.Teal),
                title = "Accounts",
                subtitle = "Wallets, balances and opening amounts",
                onClick = onOpenAccounts,
            )
            PrimaryRow(
                icon = Icons.Rounded.Category,
                accent = Color(OrbitHues.Mauve),
                title = "Categories",
                subtitle = "What your spending gets filed under",
                onClick = { onOpenUtility(MoneyUtility.Categories) },
            )
            PrimaryRow(
                icon = Icons.Rounded.CalendarMonth,
                accent = Color(OrbitHues.Sky),
                title = "Commitments",
                subtitle = "Monthly bills, loans and payment history",
                onClick = { onOpenUtility(MoneyUtility.Commitments) },
            )
        }

        Spacer(Modifier.height(spacing.xxl))

        SectionLabel(
            text = "Utilities",
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(2),
        )

        Spacer(Modifier.height(spacing.md))

        Column(
            modifier = Modifier
                .padding(horizontal = spacing.gutter)
                .entrance(2),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            grid.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                    pair.forEach { item ->
                        GridTile(
                            item = item,
                            onClick = { onOpenUtility(item.key) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PrimaryRow(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    MoneySurface(
        onClick = onClick,
        accent = accent,
        shape = RoundedCornerShape(22.dp),
        padding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TrackerTile(icon = icon, accent = accent, size = 44.dp)
            Spacer(Modifier.size(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun GridTile(
    item: UtilityItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val accent = Color(item.hue)
    MoneySurface(
        onClick = onClick,
        accent = accent,
        shape = RoundedCornerShape(20.dp),
        padding = androidx.compose.foundation.layout.PaddingValues(14.dp),
        modifier = modifier.height(104.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TrackerTile(icon = item.icon, accent = accent, size = 38.dp)
            Spacer(Modifier.weight(1f))
            Text(
                text = item.label,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
            )
        }
    }
}
