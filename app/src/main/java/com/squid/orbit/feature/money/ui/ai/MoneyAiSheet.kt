package com.squid.orbit.feature.money.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.TxnType
import com.squid.orbit.feature.money.data.entryLabel
import com.squid.orbit.feature.money.domain.Currencies
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.MoneyAiDraft
import com.squid.orbit.feature.money.domain.MoneyAiMatch
import com.squid.orbit.feature.money.domain.MoneyAiState
import com.squid.orbit.feature.money.domain.asDateField
import com.squid.orbit.feature.money.domain.explain
import com.squid.orbit.feature.money.domain.needsChoosing
import com.squid.orbit.feature.money.domain.offersSetup
import com.squid.orbit.feature.money.ui.components.MoneyButton
import com.squid.orbit.feature.money.ui.components.MoneyTextField
import com.squid.orbit.feature.money.ui.components.SectionLabel
import com.squid.orbit.feature.money.ui.components.SegmentedToggle
import com.squid.orbit.feature.money.ui.components.SelectPill
import java.time.LocalDate

/**
 * Ask Orbit, inside Money.
 *
 * ## What it is, and what it is not
 *
 * One text field, one preview, one Save. It is not a chat: there is no history,
 * no follow-up, and the only thing a reply can be is a transaction a person then
 * checks. Money already has a perfectly good form for typing a transaction, and
 * this exists for the case where saying it is faster — which means the preview,
 * not the conversation, is the product.
 *
 * ## Suggestion versus fact
 *
 * The rule the layout serves: **nothing the model produced is presented as
 * settled.** The amount and the words it read are shown as editable fields, and
 * every resolved id says how it was arrived at — "suggested" for a category Orbit
 * inferred from a word, the account's own name for one the sentence named, and a
 * plain prompt to choose where Orbit would otherwise be guessing. A sentence that
 * named a wallet the person does not have says so by name rather than quietly
 * posting somewhere else.
 *
 * ## It performs no save
 *
 * Every button here calls the view model. The pickers it opens are the Money
 * module's own `CategoryPickerSheet` and `AccountPickerSheet`, so a category
 * chosen here and one chosen in the manual form are chosen from the same list by
 * the same component.
 */
@Composable
fun MoneyAiSheet(
    state: MoneyAiState,
    accounts: List<Account>,
    categories: List<Category>,
    today: LocalDate,
    onAsk: (String) -> Unit,
    onEdit: (MoneyAiDraft) -> Unit,
    onConfirm: () -> Unit,
    onPickAccount: () -> Unit,
    onPickCategory: () -> Unit,
    onPickDate: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpenOfflineAi: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Drawn above the body, when something outside this sheet routed into it.
     *
     * A slot rather than a parameter, so this file keeps knowing nothing about
     * routing: global Ask Orbit passes the "MONEY · Expense" label it already
     * has, and the contextual sparkle passes nothing.
     */
    header: (@Composable () -> Unit)? = null,
    /** Offered beside Done, when the caller has somewhere to send the person. */
    onView: (() -> Unit)? = null,
) {
    header?.let {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = OrbitTheme.spacing.gutter)) {
            it()
            Spacer(Modifier.height(OrbitTheme.spacing.sm))
        }
    }
    when (state) {
        is MoneyAiState.Unavailable -> UnavailableBody(state, onOpenOfflineAi, onCancel, modifier)
        is MoneyAiState.Thinking -> ThinkingBody(state, onCancel, modifier)
        is MoneyAiState.Saving -> SavingBody(modifier)
        is MoneyAiState.Done -> DoneBody(state, onDone, onView, modifier)
        is MoneyAiState.Failed -> FailedBody(state, onRetry, onCancel, modifier)
        is MoneyAiState.Previewing -> PreviewBody(
            state = state,
            accounts = accounts,
            categories = categories,
            today = today,
            onEdit = onEdit,
            onConfirm = onConfirm,
            onPickAccount = onPickAccount,
            onPickCategory = onPickCategory,
            onPickDate = onPickDate,
            onCancel = onCancel,
            modifier = modifier,
        )
        MoneyAiState.Idle -> AskBody(onAsk, modifier)
    }
}

@Composable
private fun SheetColumn(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val spacing = OrbitTheme.spacing
    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .imePadding()
            .padding(horizontal = spacing.gutter)
            .padding(bottom = 28.dp),
    ) { content() }
}

// -------------------------------------------------------------------- asking

@Composable
private fun AskBody(onAsk: (String) -> Unit, modifier: Modifier) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    var text by remember { mutableStateOf("") }

    SheetColumn(modifier) {
        Header("Ask Orbit")
        Spacer(Modifier.height(spacing.xs))
        Text(
            text = "Say it however you say it. Orbit writes the transaction and you check it before it saves.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )

        Spacer(Modifier.height(spacing.lg))
        MoneyTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = "aku spend rm50 minyak tadi",
            singleLine = false,
            minHeight = 88,
        )

        Spacer(Modifier.height(spacing.lg))
        MoneyButton(
            text = "Ask",
            accent = colors.money,
            enabled = text.isNotBlank(),
            onClick = { onAsk(text) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ThinkingBody(state: MoneyAiState.Thinking, onCancel: () -> Unit, modifier: Modifier) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    SheetColumn(modifier) {
        Header("Reading that")
        Spacer(Modifier.height(spacing.sm))
        Text(
            text = state.prompt,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(spacing.md))
        Text(
            // Honest about the cost. A 1.7B model on a phone CPU is not instant
            // and a spinner that implies otherwise reads as a hang.
            text = "This runs entirely on your phone, so it takes a few seconds.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(spacing.lg))
        TextButton(onClick = onCancel) { Text("Stop") }
    }
}

@Composable
private fun SavingBody(modifier: Modifier) {
    val spacing = OrbitTheme.spacing
    SheetColumn(modifier) {
        Header("Saving")
        Spacer(Modifier.height(spacing.sm))
        Text(
            text = "Writing it to your ledger.",
            style = MaterialTheme.typography.bodyMedium,
            color = OrbitTheme.colors.textSecondary,
        )
        Spacer(Modifier.height(spacing.lg))
    }
}

@Composable
private fun DoneBody(
    state: MoneyAiState.Done,
    onDone: () -> Unit,
    onView: (() -> Unit)?,
    modifier: Modifier,
) {
    val spacing = OrbitTheme.spacing
    SheetColumn(modifier) {
        Header(state.message)
        Spacer(Modifier.height(spacing.lg))
        MoneyButton(
            text = "Done",
            accent = OrbitTheme.colors.money,
            onClick = onDone,
            modifier = Modifier.fillMaxWidth(),
        )
        // Only when the caller has a route. Navigation after a save is offered,
        // never required — most of the time the person is done.
        if (onView != null) {
            Spacer(Modifier.height(spacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = onView) { Text("View in Money") }
            }
        }
    }
}

@Composable
private fun FailedBody(
    state: MoneyAiState.Failed,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    SheetColumn(modifier) {
        Header("Orbit couldn't record that")
        Spacer(Modifier.height(spacing.sm))
        for (reason in state.reasons) {
            Text(
                text = reason,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(spacing.xs))
        }
        if (state.diagnostic.isNotBlank()) {
            Spacer(Modifier.height(spacing.xs))
            Text(
                // Counts and a cause, never the model's words. A person
                // reporting a problem can read it off the screen.
                text = state.diagnostic,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
        }
        Spacer(Modifier.height(spacing.lg))
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            if (state.prompt.isNotBlank()) {
                TextButton(onClick = onRetry) { Text("Try again") }
            }
            TextButton(onClick = onCancel) { Text("Close") }
        }
    }
}

@Composable
private fun UnavailableBody(
    state: MoneyAiState.Unavailable,
    onOpenOfflineAi: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    SheetColumn(modifier) {
        Header("Ask Orbit")
        Spacer(Modifier.height(spacing.sm))
        Text(
            text = state.reason.explain(),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(spacing.lg))
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            if (state.reason.offersSetup) {
                TextButton(onClick = onOpenOfflineAi) { Text("Open Offline AI") }
            }
            TextButton(onClick = onCancel) { Text("Close") }
        }
    }
}

// ------------------------------------------------------------------ preview

@Composable
private fun PreviewBody(
    state: MoneyAiState.Previewing,
    accounts: List<Account>,
    categories: List<Category>,
    today: LocalDate,
    onEdit: (MoneyAiDraft) -> Unit,
    onConfirm: () -> Unit,
    onPickAccount: () -> Unit,
    onPickCategory: () -> Unit,
    onPickDate: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val draft = state.draft

    val accent = if (draft.type == TxnType.INCOME) colors.income else colors.expense
    val account = accounts.firstOrNull { it.id == draft.accountId }
    val category = categories.firstOrNull { it.id == draft.categoryId }
    val symbol = Currencies.symbolOf(account?.currencyCode ?: DefaultCurrencyCode)

    SheetColumn(modifier) {
        Column(
            modifier = Modifier
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Header(if (draft.type == TxnType.INCOME) "Record income" else "Record an expense")

            // What was said, so the preview can be checked against it rather
            // than taken on trust.
            Spacer(Modifier.height(spacing.xs))
            Text(
                text = "from “${state.prompt}”",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )

            Spacer(Modifier.height(spacing.lg))
            SectionLabel("Type")
            Spacer(Modifier.height(spacing.xs))
            // The same two-way toggle the manual form uses, over the two
            // kinds a sentence can produce. Transfer is absent because a
            // sentence cannot name two accounts, and Correction because a
            // correction is an accounting act rather than a thing said.
            val kinds = listOf(TxnType.EXPENSE, TxnType.INCOME)
            SegmentedToggle(
                options = kinds.map { it.entryLabel() },
                selectedIndex = kinds.indexOf(draft.type).coerceAtLeast(0),
                onSelect = { onEdit(draft.withType(kinds[it])) },
                accent = accent,
            )

            Spacer(Modifier.height(spacing.lg))
            SectionLabel("Amount")
            Spacer(Modifier.height(spacing.xs))
            MoneyTextField(
                value = draft.amountText,
                onValueChange = { onEdit(draft.withAmount(it)) },
                placeholder = symbol,
                keyboardType = KeyboardType.Decimal,
                accent = accent,
            )

            Spacer(Modifier.height(spacing.lg))
            SectionLabel("For")
            Spacer(Modifier.height(spacing.xs))
            MoneyTextField(
                value = draft.description,
                onValueChange = { onEdit(draft.withDescription(it)) },
                placeholder = "What it was for",
                leadingIcon = Icons.Rounded.Title,
                accent = accent,
            )

            Spacer(Modifier.height(spacing.lg))
            SectionLabel("Account")
            Spacer(Modifier.height(spacing.xs))
            SelectPill(
                label = account?.name ?: "Choose account",
                selected = account != null,
                onClick = onPickAccount,
                accent = accent,
                leadingDot = account?.let { Color(it.colorArgb) },
            )
            ResolutionNote(
                match = draft.reading.account.match,
                said = draft.reading.account.said,
                chosen = account != null,
                kind = "account",
            )

            Spacer(Modifier.height(spacing.lg))
            SectionLabel("Category")
            Spacer(Modifier.height(spacing.xs))
            SelectPill(
                label = category?.name ?: "Choose category",
                selected = category != null,
                onClick = onPickCategory,
                accent = accent,
                leadingDot = category?.let { Color(it.colorArgb) },
            )
            ResolutionNote(
                match = draft.reading.category.match,
                said = draft.reading.category.said,
                chosen = category != null,
                kind = "category",
            )

            Spacer(Modifier.height(spacing.lg))
            SectionLabel("Date")
            Spacer(Modifier.height(spacing.xs))
            SelectPill(
                label = dateLabel(draft.date, today),
                selected = true,
                onClick = onPickDate,
                accent = accent,
            )

            // Deterministic overrides, shown rather than hidden. A model that
            // wrote the wrong date and was corrected is something worth seeing.
            for (correction in draft.reading.corrections) {
                Spacer(Modifier.height(spacing.xs))
                Text(
                    text = "Orbit corrected: $correction",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }

            if (state.problems.isNotEmpty()) {
                Spacer(Modifier.height(spacing.lg))
                for (problem in state.problems) {
                    Text(
                        text = problem,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(spacing.xs))
                }
            }
        }

        Spacer(Modifier.height(spacing.lg))
        MoneyButton(
            text = if (draft.type == TxnType.INCOME) "Record income" else "Record expense",
            accent = accent,
            // The Money domain's own rule decides this, through the same
            // function the manual form calls.
            enabled = state.canConfirm,
            onClick = onConfirm,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(spacing.xs))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

/**
 * One line saying where a resolved id came from, or why there is none.
 *
 * The whole of the suggestion-versus-fact rule, in a label. Nothing is printed
 * once a person has made the choice themselves — at that point it is their
 * field, not Orbit's reading of a sentence.
 */
@Composable
private fun ResolutionNote(
    match: MoneyAiMatch,
    said: String?,
    chosen: Boolean,
    kind: String,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    val note = when {
        // Resolved, and from a word rather than a name: a suggestion.
        chosen && match == MoneyAiMatch.Inferred -> "Suggested — check it"
        chosen && match == MoneyAiMatch.OnlyOne -> "Your only account"
        chosen && match == MoneyAiMatch.Named -> null
        match == MoneyAiMatch.Unknown && said != null -> "No $kind called “$said”"
        match == MoneyAiMatch.Ambiguous && said != null -> "More than one $kind matches “$said”"
        match.needsChoosing -> null
        else -> null
    }

    if (note != null) {
        Spacer(Modifier.height(spacing.xs))
        Text(
            text = note,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
    }
}

/** "Today", "Yesterday", or the date, as the manual form writes it. */
private fun dateLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    today.plusDays(1) -> "Tomorrow"
    else -> date.asDateField()
}

@Composable
private fun Header(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        color = OrbitTheme.colors.textPrimary,
    )
}

/** The sparkle the entry point uses. Named here so one icon choice exists. */
val MoneyAiIcon = Icons.Rounded.AutoAwesome
