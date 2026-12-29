package com.squid.orbit.feature.money.ui.accounts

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UnfoldMore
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.domain.Currencies
import com.squid.orbit.feature.money.domain.CurrencyInfo
import com.squid.orbit.feature.money.domain.OrbitHues
import com.squid.orbit.feature.money.domain.SupportedPrecisions
import com.squid.orbit.feature.money.domain.balanceOf
import com.squid.orbit.feature.money.domain.countFor
import com.squid.orbit.feature.money.domain.formatCents
import com.squid.orbit.feature.money.domain.parseAmountToCents
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.budgets.SheetHandle
import com.squid.orbit.feature.money.ui.components.MoneyButton
import com.squid.orbit.feature.money.ui.components.MoneyScreenTitle
import com.squid.orbit.feature.money.ui.components.MoneyTextField
import com.squid.orbit.feature.money.ui.components.SectionLabel
import com.squid.orbit.feature.money.ui.components.SelectPill

/**
 * Create or edit one wallet.
 *
 * One screen for both, because the fields are identical and the only differences
 * are the title, the button verb, and the safety rules that apply once an
 * account has history:
 *
 * - **Currency is locked** once transactions exist. Orbit has no exchange rates,
 *   so re-labelling an account from MYR to USD would silently reinterpret every
 *   stored amount. Blocking is the safe option; the note on screen says why.
 * - **Precision stays editable** always, because it is a display setting only —
 *   amounts are stored as hundredths regardless (see `MoneyFormat.kt`).
 *
 * ## Current balance means the same thing on both screens
 *
 * The field asks one question — *how much is in this wallet?* — and the preview
 * always shows the answer that will exist after Save. What changes is how it is
 * honoured:
 *
 * - **New account** → it becomes the opening balance. The wallet reads that
 *   figure straight away, and income stays at zero: the money existed before
 *   tracking began, so calling it a payday would be a lie.
 * - **Existing account** → the difference between the ledger's balance and the
 *   figure typed is written as one signed **balance correction**. The opening
 *   balance is not touched, so no past month's report changes meaning.
 *
 * This is the fix for the bug where editing the field appeared to do nothing: it
 * used to edit the *opening* balance while the preview showed only that opening
 * figure and Account Detail showed opening + ledger. Two meanings of "balance",
 * two screens, no agreement.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountEditorScreen(
    viewModel: MoneyViewModel,
    accountId: Long?,
    onDone: () -> Unit,
    onManageAccounts: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val existing = state.accountOf(accountId)
    val isEditing = existing != null
    val txnCount = existing?.let { countFor(it, state.transactions) } ?: 0
    val currencyLocked = isEditing && txnCount > 0

    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var hue by remember(existing?.id) { mutableStateOf(existing?.colorArgb ?: OrbitHues.Jade) }
    var currency by remember(existing?.id) {
        mutableStateOf(Currencies.of(existing?.currencyCode ?: "MYR"))
    }
    var precision by remember(existing?.id) { mutableStateOf(existing?.decimalPrecision ?: 2) }

    // What the ledger says this wallet holds right now — the same figure Account
    // Detail, Money home and Accounts Management show, from the same function.
    val currentBalanceCents = remember(existing?.id, state.transactions, state.accounts) {
        existing?.let { balanceOf(it, state.transactions) } ?: 0L
    }

    // The field is seeded with that balance, so an untouched Save is a no-op
    // rather than a silent correction down to zero.
    var balanceText by remember(existing?.id) {
        mutableStateOf(
            existing?.let {
                formatCents(currentBalanceCents, it.currencyCode, it.decimalPrecision, withSymbol = false)
            }.orEmpty(),
        )
    }

    var showCurrencySheet by remember { mutableStateOf(false) }

    val accent = Color(hue)
    val desiredCents = parseAmountToCents(balanceText) ?: 0L
    val adjustmentCents = if (isEditing) desiredCents - currentBalanceCents else 0L
    // A malformed entry is not the same as "zero": refuse rather than silently
    // correcting the wallet down to nothing.
    val balanceParsed = balanceText.isBlank() || parseAmountToCents(balanceText) != null
    val valid = name.isNotBlank() && balanceParsed

    MoneyBackground() {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(top = spacing.lg, bottom = spacing.xxl),
        ) {
            // The action lives only in create mode. On an edit screen a pencil
            // would read as "edit this account", which is what the whole screen
            // already is — here it means "manage all of them".
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.gutter)
                    .entrance(0),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrackerTopBar(
                    onBack = onDone,
                    title = "Accounts",
                    modifier = Modifier.weight(1f),
                )
                if (!isEditing) {
                    ManageAccountsAction(onClick = onManageAccounts)
                }
            }

            Spacer(Modifier.height(spacing.xl))

            MoneyScreenTitle(
                text = if (isEditing) "Edit account" else "New account",
                supporting = if (isEditing) "$txnCount ${if (txnCount == 1) "entry" else "entries"} recorded" else null,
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
                SectionLabel(text = "Name")
                Spacer(Modifier.height(spacing.sm))
                MoneyTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "Cash, Maybank, Emergency fund…",
                    accent = accent,
                )

                Spacer(Modifier.height(spacing.xl))

                SectionLabel(text = "Colour")
                Spacer(Modifier.height(spacing.md))
                AccountColorPicker(selected = hue, onSelect = { hue = it })

                Spacer(Modifier.height(spacing.xl))

                SectionLabel(text = "Currency")
                Spacer(Modifier.height(spacing.sm))
                CurrencyRow(
                    currency = currency,
                    locked = currencyLocked,
                    onClick = { if (!currencyLocked) showCurrencySheet = true },
                )
                if (currencyLocked) {
                    Spacer(Modifier.height(spacing.sm))
                    Text(
                        text = "Currency is fixed once an account has entries. Orbit does not convert between currencies, so changing it would re-label history rather than convert it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                    )
                }

                Spacer(Modifier.height(spacing.xl))

                SectionLabel(text = "Decimals")
                Spacer(Modifier.height(spacing.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SupportedPrecisions.forEach { option ->
                        SelectPill(
                            label = if (option == 0) "0 — whole numbers" else "2 — RM 0.00",
                            selected = option == precision,
                            onClick = { precision = option },
                            accent = accent,
                        )
                    }
                }

                Spacer(Modifier.height(spacing.xl))

                SectionLabel(text = "Current balance")
                Spacer(Modifier.height(spacing.sm))
                MoneyTextField(
                    value = balanceText,
                    onValueChange = { balanceText = it },
                    placeholder = "0",
                    keyboardType = KeyboardType.Decimal,
                    leadingIcon = null,
                    accent = accent,
                )
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = if (isEditing) {
                        "Adjust this to match the account's real balance. Any difference is recorded as a balance correction, and never counts as income or expense."
                    } else {
                        "How much is currently in this account? This becomes the account's opening balance and is not counted as income."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )

                if (isEditing && balanceParsed) {
                    Spacer(Modifier.height(spacing.md))
                    CorrectionNote(
                        currentText = formatCents(currentBalanceCents, currency.code, precision),
                        adjustmentText = formatCents(adjustmentCents, currency.code, precision, signed = true),
                        adjustmentCents = adjustmentCents,
                        accent = accent,
                    )
                }

                Spacer(Modifier.height(spacing.xxl))

                // Shows the balance that will exist after Save — never a figure
                // the committed result would contradict.
                PreviewCard(
                    name = name.ifBlank { "Account name" },
                    accent = accent,
                    balanceText = formatCents(desiredCents, currency.code, precision),
                    currencyCode = currency.code,
                )

                Spacer(Modifier.height(spacing.xxl))

                MoneyButton(
                    text = if (isEditing) "Save changes" else "Create account",
                    accent = accent,
                    enabled = valid,
                    onClick = {
                        if (existing != null) {
                            // Metadata and the correction go together, in one
                            // database transaction, with the delta recomputed
                            // there from the stored rows.
                            viewModel.setAccountBalance(
                                account = existing.copy(
                                    name = name.trim(),
                                    colorArgb = hue,
                                    currencyCode = if (currencyLocked) existing.currencyCode else currency.code,
                                    decimalPrecision = precision,
                                ),
                                desiredBalanceCents = desiredCents,
                            )
                        } else {
                            // For a new wallet the balance *is* the starting
                            // position, so it goes straight in as the opening
                            // balance — no synthetic income row.
                            viewModel.addAccount(
                                Account(
                                    name = name.trim(),
                                    colorArgb = hue,
                                    openingBalanceCents = desiredCents,
                                    currencyCode = currency.code,
                                    decimalPrecision = precision,
                                ),
                            )
                        }
                        onDone()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (showCurrencySheet) {
        ModalBottomSheet(
            onDismissRequest = { showCurrencySheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            CurrencyPickerSheet(
                selected = currency,
                onSelect = {
                    currency = it
                    showCurrencySheet = false
                },
            )
        }
    }
}

/**
 * Says out loud what Save is about to write.
 *
 * A balance correction is a record that appears in the account's history, so it
 * should never be a surprise — the screen states the figure before it is
 * committed, and says plainly when nothing needs correcting.
 */
@Composable
private fun CorrectionNote(
    currentText: String,
    adjustmentText: String,
    adjustmentCents: Long,
    accent: Color,
) {
    val colors = OrbitTheme.colors
    val none = adjustmentCents == 0L
    val tint = if (none) colors.textTertiary else accent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (none) colors.surfaceElevated
                else accent.copy(alpha = if (colors.isDark) 0.10f else 0.08f),
            )
            .border(
                width = 1.dp,
                color = if (none) colors.hairline else accent.copy(alpha = 0.34f),
                shape = RoundedCornerShape(16.dp),
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = if (none) Icons.Rounded.Check else Icons.Rounded.Tune,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(11.dp))
        Text(
            text = if (none) {
                "Matches the recorded balance of $currentText. Nothing will be corrected."
            } else {
                "Recorded balance is $currentText. Saving records a balance correction of $adjustmentText — your income and expense totals stay as they are."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (none) colors.textTertiary else colors.textSecondary,
        )
    }
}

/** Opens Accounts Management — not an editor for the form on this screen. */
@Composable
private fun ManageAccountsAction(onClick: () -> Unit) {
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
                onClickLabel = "Manage all accounts",
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.EditNote,
            contentDescription = "Manage all accounts",
            tint = colors.textSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun CurrencyRow(
    currency: CurrencyInfo,
    locked: Boolean,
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
                enabled = !locked,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = currency.symbol,
            style = MaterialTheme.typography.titleMedium,
            color = colors.textSecondary,
            modifier = Modifier.width(44.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = currency.code,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
            )
            Text(
                text = currency.name,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
        Icon(
            imageVector = if (locked) Icons.Rounded.Lock else Icons.Rounded.UnfoldMore,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Static, searchable currency list. No network, no rates. */
@Composable
private fun CurrencyPickerSheet(
    selected: CurrencyInfo,
    onSelect: (CurrencyInfo) -> Unit,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    var query by remember { mutableStateOf("") }
    val results = remember(query) { Currencies.search(query) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 24.dp),
    ) {
        Text(
            text = "Currency",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.lg))
        MoneyTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search code or name",
            leadingIcon = Icons.Rounded.Search,
        )
        Spacer(Modifier.height(spacing.md))
        Column(
            modifier = Modifier
                .heightIn(max = 380.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (results.isEmpty()) {
                Text(
                    text = "No currency matches “$query”.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            }
            results.forEach { info ->
                val isSelected = info.code == selected.code
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (isSelected) colors.money.copy(alpha = 0.12f) else colors.surfaceElevated,
                        )
                        .border(
                            width = 1.dp,
                            color = if (isSelected) colors.money.copy(alpha = 0.4f) else colors.hairline,
                            shape = RoundedCornerShape(16.dp),
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = OriginFill(),
                            onClick = { onSelect(info) },
                        )
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = info.symbol,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (isSelected) colors.money else colors.textSecondary,
                        modifier = Modifier.width(44.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = info.code,
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = info.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                        )
                    }
                }
            }
        }
    }
}

/** Live preview so the colour and precision choices are visible before saving. */
@Composable
private fun PreviewCard(
    name: String,
    accent: Color,
    balanceText: String,
    currencyCode: String,
) {
    val colors = OrbitTheme.colors
    MoneySurface(
        accent = accent,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Preview".uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Spacer(Modifier.size(10.dp))
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = balanceText,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = currencyCode,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }
}
