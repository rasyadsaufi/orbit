package com.squid.orbit.feature.money.ui.more

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.feature.money.ui.components.TuckYellow
import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.feature.money.privacy.MoneyPrivacySettings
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RateReview
import androidx.compose.material.icons.rounded.Settings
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
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.TrackerTile
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.domain.CategoryIcons
import com.squid.orbit.feature.money.domain.OrbitHues
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.budgets.SheetHandle
import com.squid.orbit.feature.money.ui.components.MoneyButton
import com.squid.orbit.feature.money.ui.components.MoneyScreenTitle
import com.squid.orbit.feature.money.ui.components.MoneyTextField
import com.squid.orbit.feature.money.ui.components.SectionLabel
import com.squid.orbit.feature.money.ui.components.SelectPill
import com.squid.orbit.feature.money.ui.entry.CategoryGrid

/**
 * Everything reachable from More that is not the Summary or the Accounts hub.
 *
 * Categories is a real editor; the rest are structured stubs. They exist now so
 * the navigation, the back behaviour and the layout are settled — filling one in
 * later is a body swap, not a new screen.
 *
 * Accounts deliberately does *not* live here any more: it has its own screens
 * under `ui/accounts/`, reachable from Money home as well as from More, so there
 * is only ever one way to create or edit a wallet.
 */
@Composable
fun MoneyUtilityScreen(
    viewModel: MoneyViewModel,
    utilityKey: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (utilityKey) {
        MoneyUtility.Commitments -> com.squid.orbit.feature.money.privacy.MoneyPrivacyGate(onBack) {
            CommitmentsScreen(viewModel, onBack, modifier)
        }
        MoneyUtility.Categories -> CategoriesScreen(viewModel, onBack, modifier)
        MoneyUtility.Settings -> MoneyPrivacySettings(onBack)
        else -> UtilityStubScreen(utilityKey, onBack, modifier)
    }
}

// ----------------------------------------------------------------- categories

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoriesScreen(
    viewModel: MoneyViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()
    var showCreate by remember { mutableStateOf(false) }

    UtilityScaffold(
        title = "Categories",
        supporting = "${state.categories.size} in use",
        accent = Color(OrbitHues.Mauve),
        onBack = onBack,
        modifier = modifier,
    ) {
        SectionLabel(text = "Spending")
        Spacer(Modifier.height(spacing.md))
        CategoryGrid(
            categories = state.expenseCategories,
            selectedId = null,
            onSelect = {},
            onAddNew = { showCreate = true },
        )

        Spacer(Modifier.height(spacing.xxl))

        SectionLabel(text = "Income")
        Spacer(Modifier.height(spacing.md))
        CategoryGrid(
            categories = state.incomeCategories,
            selectedId = null,
            onSelect = {},
        )
    }

    if (showCreate) {
        ModalBottomSheet(
            onDismissRequest = { showCreate = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            CreateCategorySheet(
                nextSortOrder = (state.categories.maxOfOrNull { it.sortOrder } ?: 0) + 1,
                onCreate = {
                    viewModel.addCategory(it)
                    showCreate = false
                },
            )
        }
    }
}

@Composable
private fun CreateCategorySheet(
    nextSortOrder: Int,
    onCreate: (Category) -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    var name by remember { mutableStateOf("") }
    var iconKey by remember { mutableStateOf(CategoryIcons.keys.first()) }
    var hue by remember { mutableStateOf(OrbitHues.Coral) }
    var forIncome by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 24.dp),
    ) {
        Text(
            text = "New category",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.lg))
        MoneyTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = "Name",
        )
        Spacer(Modifier.height(spacing.xl))

        SectionLabel(text = "Icon")
        Spacer(Modifier.height(spacing.sm))
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CategoryIcons.keys.forEach { key ->
                val selected = key == iconKey
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .orbitHardShadow(RoundedCornerShape(7.dp), Color.Black, 4.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(
                            if (selected) TuckYellow else colors.surfaceElevated,
                        )
                        .border(
                            width = 2.dp, color = colors.hairlineStrong, shape = RoundedCornerShape(7.dp),
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = OriginFill(),
                            onClick = { iconKey = key },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = CategoryIcons.icon(key),
                        contentDescription = key,
                        tint = if (selected) Color.Black else colors.textPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(30.dp))
        SectionLabel(text = "Colour")
        Spacer(Modifier.height(spacing.sm))
        SwatchRow(selected = hue, onSelect = { hue = it })

        Spacer(Modifier.height(spacing.xl))
        SelectPill(
            label = if (forIncome) "Income category" else "Spending category",
            selected = true,
            onClick = { forIncome = !forIncome },
            accent = Color(hue),
        )

        Spacer(Modifier.height(spacing.xxl))
        MoneyButton(
            text = "Add category",
            accent = Color(hue),
            enabled = name.isNotBlank(),
            onClick = {
                onCreate(
                    Category(
                        name = name.trim(),
                        iconKey = iconKey,
                        colorArgb = hue,
                        forIncome = forIncome,
                        sortOrder = nextSortOrder,
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ---------------------------------------------------------------- stub screens

private data class StubCopy(val title: String, val icon: ImageVector, val body: String)

private fun stubCopyFor(key: String): StubCopy = when (key) {
    MoneyUtility.Settings -> StubCopy(
        "Settings",
        Icons.Rounded.Settings,
        "Currency, first day of the week and data export will live here. Nothing to configure yet — the module has one currency and one device.",
    )
    MoneyUtility.Calendar -> StubCopy(
        "Calendar",
        Icons.Rounded.CalendarMonth,
        "A month grid with spend per day. The data is already recorded; this is the view of it that has not been built.",
    )
    MoneyUtility.Activity -> StubCopy(
        "Activity log",
        Icons.Rounded.History,
        "A running record of edits and deletions, so a wrong number can be traced back.",
    )
    MoneyUtility.Help -> StubCopy(
        "Help & FAQ",
        Icons.Rounded.HelpOutline,
        "How budgets count spending, why transfers are not expenses, and what happens when an account is deleted.",
    )
    MoneyUtility.Feedback -> StubCopy(
        "Notes to self",
        Icons.Rounded.RateReview,
        "A scratchpad for what this module still needs — kept here rather than in a separate app.",
    )
    else -> StubCopy(
        "About Money",
        Icons.Rounded.Info,
        "Phase 2 of Orbit. Local-first, no account, no sync, no analytics. Your records never leave this device.",
    )
}

@Composable
private fun UtilityStubScreen(
    utilityKey: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val copy = stubCopyFor(utilityKey)

    UtilityScaffold(
        title = copy.title,
        supporting = null,
        accent = colors.money,
        onBack = onBack,
        modifier = modifier,
    ) {
        MoneySurface(accent = colors.money, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                TrackerTile(icon = copy.icon, accent = colors.money, size = 52.dp)
                Spacer(Modifier.height(spacing.lg))
                Text(
                    text = "Not built yet",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = copy.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- shared parts

@Composable
internal fun UtilityScaffold(
    title: String,
    supporting: String?,
    accent: Color,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val spacing = OrbitTheme.spacing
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
                text = title,
                supporting = supporting,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(0),
            )
            Spacer(Modifier.height(spacing.xl))
            Column(
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(1),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun SwatchRow(selected: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OrbitHues.all.forEach { argb ->
            val swatch = Color(argb)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(swatch.copy(alpha = 0.22f))
                    .border(
                        width = if (selected == argb) 2.dp else 1.dp,
                        color = swatch.copy(alpha = if (selected == argb) 0.9f else 0.35f),
                        shape = CircleShape,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = OriginFill(),
                        onClick = { onSelect(argb) },
                    ),
            )
        }
    }
}

