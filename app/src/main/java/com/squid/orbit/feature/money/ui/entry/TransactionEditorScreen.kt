package com.squid.orbit.feature.money.ui.entry

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.feature.money.ui.components.moneyReadableAccent
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.ui.semantics.Role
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.TrackerTile
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.EnterableTxnTypes
import com.squid.orbit.feature.money.data.entryLabel
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import com.squid.orbit.feature.money.domain.CategoryIcons
import com.squid.orbit.feature.money.domain.Currencies
import com.squid.orbit.feature.money.domain.DefaultCurrencyCode
import com.squid.orbit.feature.money.domain.assignableFor
import com.squid.orbit.feature.money.domain.asDateField
import com.squid.orbit.feature.money.domain.asTimeField
import com.squid.orbit.feature.money.domain.formatCents
import com.squid.orbit.feature.money.domain.parseAmountToCents
import com.squid.orbit.feature.money.domain.toLocalDateTime
import com.squid.orbit.feature.money.domain.txnIsSaveable
import com.squid.orbit.feature.money.domain.toEpochMillis
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.budgets.SheetHandle
import com.squid.orbit.feature.money.ui.components.MoneyButton
import com.squid.orbit.feature.money.ui.components.MoneyTextField
import com.squid.orbit.feature.money.ui.components.SectionLabel
import com.squid.orbit.feature.money.ui.components.SegmentedToggle
import com.squid.orbit.feature.money.ui.components.SelectPill
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * The one screen where data actually gets created.
 *
 * All three kinds live here rather than in three screens, because they share
 * eighty per cent of their fields — and because switching from Expense to Transfer
 * halfway through typing an amount should not lose what you typed.
 *
 * What changes per type:
 * - **Expense** — category and an optional expense budget.
 * - **Income** — category from the income set, and an optional *savings* budget:
 *   money set aside is income, so that is where a savings target is fed.
 * - **Transfer** — a second account, no category, no budget. It never counts as
 *   spending or saving anywhere in the app.
 *
 * The budget `+` on Budget detail opens this same screen with the direction and
 * the budget already chosen; there is no second entry form for budgets.
 *
 * ## One form, two modes
 *
 * Passing an [editingId] turns the same screen into **Edit transaction**: the
 * fields arrive pre-filled from the stored row, the action saves in place, and a
 * trash action appears. There is deliberately no second editor — every field,
 * every picker and every validation rule would otherwise have to be kept in step
 * across two files.
 *
 * The id is the argument, not the row: the screen always reads the authoritative
 * record out of the observed state rather than trusting something a navigation
 * argument carried across.
 *
 * ## Balance corrections are protected
 *
 * A [TxnType.ADJUSTMENT] row opens in a restricted mode — its amount, kind and
 * account are fixed, because it exists to reconcile a wallet and restating it
 * would silently move a balance the user already settled. Date, title and notes
 * stay editable. The repository enforces the same rule, so the restriction is
 * real and not merely hidden UI.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionEditorScreen(
    viewModel: MoneyViewModel,
    initialType: TxnType,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    editingId: Long? = null,
    preselectedAccountId: Long? = null,
    preselectedBudgetId: Long? = null,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val linked by androidx.compose.runtime.produceState<Boolean?>(null, editingId) {
        value = editingId != null && com.squid.orbit.feature.money.data.MoneyDatabase
            .get(app).commitments().linked(editingId)
    }
    val isEditing = editingId != null
    val editing = state.txnOf(editingId)
    // A correction may only have its date and words changed.
    val locked = editing?.type == TxnType.ADJUSTMENT

    var type by remember { mutableStateOf(initialType) }
    var amountText by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf<Long?>(null) }
    var toAccountId by remember { mutableStateOf<Long?>(null) }
    var categoryId by remember { mutableStateOf<Long?>(null) }
    var budgetId by remember { mutableStateOf(preselectedBudgetId) }
    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var time by remember { mutableStateOf(LocalTime.now()) }

    var showCategorySheet by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf(false) }
    var pendingDiscard by remember { mutableStateOf(false) }

    // Filled once, the moment the row arrives from Room. Keyed on the id so a
    // later emission of the same row (a balance recompute elsewhere) never
    // overwrites what the user is currently typing.
    var prefilled by remember(editingId) { mutableStateOf(false) }
    LaunchedEffect(editing?.id) {
        val row = editing ?: return@LaunchedEffect
        if (prefilled) return@LaunchedEffect
        type = row.type
        amountText = formatCents(
            cents = row.amountCents,
            currencyCode = state.accountOf(row.accountId)?.currencyCode ?: DefaultCurrencyCode,
            decimals = state.accountOf(row.accountId)?.decimalPrecision ?: 2,
            withSymbol = false,
            // A correction can be negative and the sign is the whole meaning.
            // It is read-only in that mode, so nothing has to parse it back.
            signed = row.type == TxnType.ADJUSTMENT,
        )
        accountId = row.accountId
        toAccountId = row.toAccountId
        categoryId = row.categoryId
        budgetId = row.budgetId
        title = row.title
        notes = row.notes
        val at = row.timestamp.toLocalDateTime()
        date = at.toLocalDate()
        time = at.toLocalTime()
        prefilled = true
    }

    // Sensible defaults once the accounts load, without stomping on a manual
    // choice. Done in an effect rather than in the composition body so it is a
    // one-shot assignment, not a write that happens on every recomposition.
    //
    // Precedence: the account this screen was opened from (Account Detail's +),
    // then the user's primary account, then whatever exists.
    LaunchedEffect(state.accounts, isEditing) {
        if (isEditing) return@LaunchedEffect
        if (accountId == null) {
            accountId = preselectedAccountId
                ?: state.primaryAccount?.id
                ?: state.accounts.firstOrNull()?.id
        }
        if (toAccountId == null) {
            toAccountId = state.accounts.firstOrNull { it.id != accountId }?.id
        }
    }

    val accent = when (type) {
        TxnType.EXPENSE -> colors.expense
        TxnType.INCOME -> colors.income
        // ADJUSTMENT is unreachable here — the toggle offers only the three
        // enterable kinds — but the branch keeps the `when` exhaustive.
        TxnType.TRANSFER, TxnType.ADJUSTMENT -> colors.textSecondary
    }

    // The symbol follows the account being posted to, so an entry in a USD wallet
    // never gets typed against an RM sign.
    val entryAccount = state.accountOf(accountId) ?: state.primaryAccount
    val currencySymbol = Currencies.symbolOf(entryAccount?.currencyCode ?: DefaultCurrencyCode)
    val entryDecimals = entryAccount?.decimalPrecision ?: 2

    val categoryPool = if (type == TxnType.INCOME) state.incomeCategories else state.expenseCategories
    val selectedCategory = state.categoryOf(categoryId)
    val amountCents = parseAmountToCents(amountText)

    // The rule itself lives in the domain, because the Money AI sheet is a
    // second surface that proposes a row and has to agree with this form about
    // what is saveable. Two copies of it would drift.
    val valid = txnIsSaveable(
        type = type,
        amountCents = amountCents,
        accountId = accountId,
        toAccountId = toAccountId,
        categoryId = categoryId,
        locked = locked,
    )

    /** The row the form currently describes. One place builds it: save and dirty both read it. */
    fun draft(): Txn = Txn(
        id = editing?.id ?: 0L,
        type = type,
        amountCents = amountCents ?: 0L,
        accountId = accountId ?: 0L,
        toAccountId = if (type == TxnType.TRANSFER) toAccountId else null,
        categoryId = if (type == TxnType.TRANSFER) null else categoryId,
        budgetId = if (type == TxnType.TRANSFER) null else budgetId,
        title = title.trim(),
        notes = notes.trim(),
        timestamp = LocalDateTime.of(date, time).toEpochMillis(),
    )

    // Only a form that actually differs is worth interrupting the back gesture
    // for. In create mode that means anything typed at all.
    val dirty = if (editing != null) {
        val d = draft()
        val o = editing
        d.type != o.type || d.amountCents != o.amountCents || d.accountId != o.accountId ||
            d.toAccountId != o.toAccountId || d.categoryId != o.categoryId ||
            d.budgetId != o.budgetId || d.title != o.title || d.notes != o.notes ||
            d.timestamp != o.timestamp
    } else {
        amountText.isNotBlank() || title.isNotBlank() || notes.isNotBlank() || categoryId != null
    }

    val leave: () -> Unit = { if (dirty) pendingDiscard = true else onDone() }
    BackHandler(enabled = dirty) { pendingDiscard = true }

    if (linked == true && editing != null) {
        EditorNotice(title = editing.title, message = "Commitment payment · " + editing.notes +
            "\n\nTo reverse this expense, open More → Commitments and choose Undo on the matching payment.", onBack = onDone)
        return
    }
    // ------------------------------------------------------------- guard states
    if (isEditing && (!state.ready || linked == null)) {
        EditorNotice(title = "Loading transaction…", message = null, onBack = onDone)
        return
    }
    if (isEditing && editing == null) {
        EditorNotice(
            title = "Transaction not found",
            message = "It may have been deleted from another screen.",
            onBack = onDone,
        )
        return
    }

    MoneyBackground() {
        Column(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(top = spacing.lg, bottom = spacing.xxl),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.gutter)
                    .entrance(0),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrackerTopBar(
                    onBack = leave,
                    title = "Money",
                    modifier = Modifier.weight(1f),
                )
                if (isEditing) {
                    DeleteAction(onClick = { pendingDelete = true })
                }
            }

            Spacer(Modifier.height(spacing.xl))

            Text(
                text = when {
                    isEditing -> "Edit transaction"
                    type == TxnType.TRANSFER -> "Transfer balance"
                    else -> "Add transaction"
                },
                style = MaterialTheme.typography.displaySmall,
                color = colors.textPrimary,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(0),
            )

            if (locked) {
                Spacer(Modifier.height(spacing.md))
                Text(
                    text = "This is a balance correction. Its amount and account are fixed — changing them would restate a balance you already reconciled. The date and the words are yours to edit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(0),
                )
            }

            Spacer(Modifier.height(spacing.xl))

            if (!locked) SegmentedToggle(
                options = EnterableTxnTypes.map { it.entryLabel() },
                selectedIndex = EnterableTxnTypes.indexOf(type).coerceAtLeast(0),
                onSelect = { index ->
                    type = EnterableTxnTypes[index]
                    categoryId = null
                    // A budget only accepts one direction, so a selection that no
                    // longer fits the new type is dropped rather than carried over
                    // into a budget it could never contribute to.
                    val stillAssignable = state.budgets
                        .assignableFor(type)
                        .any { it.id == budgetId }
                    if (!stillAssignable) budgetId = null
                },
                accent = accent,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(1),
            )

            Spacer(Modifier.height(spacing.xl))

            // ------------------------------------------------------------ amount
            MoneySurface(
                accent = accent,
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(1),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = when {
                            locked -> "Correction"
                            type == TxnType.EXPENSE -> "Amount out"
                            type == TxnType.INCOME -> "Amount in"
                            else -> "Amount to move"
                        }.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = currencySymbol,
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textTertiary,
                        )
                        Spacer(Modifier.size(10.dp))
                        Box {
                            if (locked) {
                                // Shown, not editable: the figure is the whole
                                // point of a correction.
                                Text(
                                    text = amountText.ifBlank { "0" },
                                    style = MaterialTheme.typography.displaySmall,
                                    color = colors.textSecondary,
                                )
                            } else {
                                if (amountText.isEmpty()) {
                                    Text(
                                        text = if (entryDecimals == 0) "0" else "0.00",
                                        style = MaterialTheme.typography.displaySmall,
                                        color = colors.textTertiary,
                                    )
                                }
                                BasicTextField(
                                    value = amountText,
                                    onValueChange = { input ->
                                        amountText = input.filter { it.isDigit() || it == '.' }
                                    },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.displaySmall.copy(
                                        color = moneyReadableAccent(accent),
                                        textAlign = TextAlign.Start,
                                    ),
                                    cursorBrush = SolidColor(accent),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Decimal,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(spacing.xl))

            // --------------------------------------------------------- when
            Row(
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(2),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                IconPill(
                    icon = Icons.Rounded.CalendarMonth,
                    label = if (date == LocalDate.now()) "Today" else date.asDateField(),
                    onClick = { showDatePicker = true },
                )
                IconPill(
                    icon = Icons.Rounded.Schedule,
                    label = LocalDateTime.of(date, time).asTimeField(),
                    onClick = { showTimePicker = true },
                )
            }

            Spacer(Modifier.height(spacing.xl))

            // ------------------------------------------------------- accounts
            SectionLabel(
                text = when {
                    locked -> "Account · fixed"
                    type == TxnType.TRANSFER -> "From"
                    else -> "Account"
                },
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(2),
            )
            Spacer(Modifier.height(spacing.sm))
            AccountPillRow(
                accounts = state.accounts.map { it.id to it.name },
                colorOf = { id -> state.accountOf(id)?.let { Color(it.colorArgb) } },
                selectedId = accountId,
                onSelect = { if (!locked) accountId = it },
                accent = accent,
            )

            if (type == TxnType.TRANSFER) {
                Spacer(Modifier.height(spacing.lg))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.gutter),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.height(spacing.sm))
                SectionLabel(
                    text = "To",
                    modifier = Modifier.padding(horizontal = spacing.gutter),
                )
                Spacer(Modifier.height(spacing.sm))
                AccountPillRow(
                    accounts = state.accounts
                        .filter { it.id != accountId }
                        .map { it.id to it.name },
                    colorOf = { id -> state.accountOf(id)?.let { Color(it.colorArgb) } },
                    selectedId = toAccountId,
                    onSelect = { toAccountId = it },
                    accent = accent,
                )
            } else if (!locked) {
                Spacer(Modifier.height(spacing.xl))

                // ----------------------------------------------------- category
                SectionLabel(
                    text = "Category",
                    modifier = Modifier.padding(horizontal = spacing.gutter),
                )
                Spacer(Modifier.height(spacing.sm))
                CategorySelectorRow(
                    name = selectedCategory?.name,
                    iconKey = selectedCategory?.iconKey,
                    tint = selectedCategory?.let { Color(it.colorArgb) } ?: colors.textTertiary,
                    onClick = { showCategorySheet = true },
                    modifier = Modifier.padding(horizontal = spacing.gutter),
                )

                val assignableBudgets = state.budgets.assignableFor(type)
                if (assignableBudgets.isNotEmpty()) {
                    Spacer(Modifier.height(spacing.xl))
                    SectionLabel(
                        text = if (type == TxnType.INCOME) "Savings budget" else "Budget",
                        modifier = Modifier.padding(horizontal = spacing.gutter),
                    )
                    Spacer(Modifier.height(spacing.sm))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = spacing.gutter),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SelectPill(
                            label = "No budget",
                            selected = budgetId == null,
                            onClick = { budgetId = null },
                            accent = accent,
                        )
                        assignableBudgets.forEach { budget ->
                            SelectPill(
                                label = budget.name,
                                selected = budgetId == budget.id,
                                onClick = { budgetId = budget.id },
                                accent = accent,
                                leadingDot = Color(budget.colorArgb),
                            )
                        }
                    }
                    Spacer(Modifier.height(spacing.sm))
                    Text(
                        text = "Assigning a budget here is final: the entry counts toward that budget only, never toward another one through its category rules.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(horizontal = spacing.gutter),
                    )
                }
            }

            Spacer(Modifier.height(spacing.xl))

            // ------------------------------------------------------ free text
            Column(
                modifier = Modifier.padding(horizontal = spacing.gutter),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                MoneyTextField(
                    value = title,
                    onValueChange = { title = it },
                    placeholder = "Title",
                    leadingIcon = Icons.Rounded.Title,
                    accent = accent,
                )
                MoneyTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    placeholder = "Notes",
                    leadingIcon = Icons.Rounded.Notes,
                    singleLine = false,
                    minHeight = 92,
                    accent = accent,
                )
            }

            Spacer(Modifier.height(spacing.xxl))

            MoneyButton(
                text = when {
                    isEditing -> "Save changes"
                    type == TxnType.INCOME -> "Record income"
                    type == TxnType.EXPENSE -> "Record expense"
                    else -> "Move balance"
                },
                accent = accent,
                enabled = valid,
                onClick = {
                    // Update carries the stored id, so an edit can only ever
                    // rewrite the row it opened — never leave a copy behind.
                    if (isEditing) viewModel.updateTransaction(draft())
                    else viewModel.addTransaction(draft())
                    onDone()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.gutter),
            )
        }
    }

    if (showCategorySheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCategorySheet = false },
            sheetState = sheetState,
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            CategoryPickerSheet(
                categories = categoryPool,
                selectedId = categoryId,
                onSelect = { category ->
                    categoryId = category.id
                    showCategorySheet = false
                },
            )
        }
    }

    if (showDatePicker) {
        OrbitDatePickerDialog(
            initial = date,
            onDismiss = { showDatePicker = false },
            onPick = { date = it },
        )
    }

    if (showTimePicker) {
        OrbitTimePickerDialog(
            initial = time,
            onDismiss = { showTimePicker = false },
            onPick = { time = it },
        )
    }

    val doomed = editing
    if (pendingDelete && doomed != null) {
        ModalBottomSheet(
            onDismissRequest = { pendingDelete = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            ConfirmSheet(
                title = "Delete transaction?",
                message = when (doomed.type) {
                    TxnType.TRANSFER ->
                        "The move is undone: both accounts go back to what they held before it."
                    TxnType.ADJUSTMENT ->
                        "The correction is undone, so this account's balance returns to what the ledger alone says."
                    else ->
                        "It is removed for good. Balances, budgets, summaries and the activity calendar all recalculate without it."
                },
                confirmText = "Delete",
                confirmAccent = colors.expense,
                cancelText = "Cancel",
                onConfirm = {
                    viewModel.deleteTransaction(doomed)
                    pendingDelete = false
                    onDone()
                },
                onCancel = { pendingDelete = false },
            )
        }
    }

    if (pendingDiscard) {
        ModalBottomSheet(
            onDismissRequest = { pendingDiscard = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            ConfirmSheet(
                title = "Discard changes?",
                message = "What you have typed here has not been saved.",
                confirmText = "Discard",
                confirmAccent = colors.expense,
                cancelText = "Keep editing",
                onConfirm = {
                    pendingDiscard = false
                    onDone()
                },
                onCancel = { pendingDiscard = false },
            )
        }
    }
}

/** Standing in for the form while the row is loading, or when it is gone. */
@Composable
private fun EditorNotice(title: String, message: String?, onBack: () -> Unit) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    MoneyBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = spacing.lg),
        ) {
            TrackerTopBar(
                onBack = onBack,
                title = "Money",
                modifier = Modifier.padding(horizontal = spacing.gutter),
            )
            Spacer(Modifier.height(spacing.xxl))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                modifier = Modifier.padding(horizontal = spacing.gutter),
            )
            if (message != null) {
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = spacing.gutter),
                )
            }
        }
    }
}

/** The trash in the header. Never destructive on its own — it only asks. */
@Composable
private fun DeleteAction(onClick: () -> Unit) {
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
                onClickLabel = "Delete transaction",
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.DeleteOutline,
            contentDescription = "Delete transaction",
            tint = colors.expense,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Two-button confirmation, in the module's sheet language. */
@Composable
private fun ConfirmSheet(
    title: String,
    message: String,
    confirmText: String,
    confirmAccent: Color,
    cancelText: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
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
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(spacing.md))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(spacing.xl))
        MoneyButton(
            text = confirmText,
            accent = confirmAccent,
            onClick = onConfirm,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(spacing.md))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = OriginFill(),
                    onClick = onCancel,
                )
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = cancelText,
                style = MaterialTheme.typography.labelLarge,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun IconPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceElevated)
            .border(2.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun AccountPillRow(
    accounts: List<Pair<Long, String>>,
    colorOf: (Long) -> Color?,
    selectedId: Long?,
    onSelect: (Long) -> Unit,
    accent: Color,
) {
    val spacing = OrbitTheme.spacing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = spacing.gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        accounts.forEach { (id, name) ->
            SelectPill(
                label = name,
                selected = id == selectedId,
                onClick = { onSelect(id) },
                accent = accent,
                leadingDot = colorOf(id),
            )
        }
    }
}

@Composable
private fun CategorySelectorRow(
    name: String?,
    iconKey: String?,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceElevated)
            .border(2.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                onClick = onClick,
            )
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackerTile(
            icon = CategoryIcons.icon(iconKey ?: "other"),
            accent = tint,
            size = 40.dp,
        )
        Spacer(Modifier.size(12.dp))
        Text(
            text = name ?: "Choose a category",
            style = MaterialTheme.typography.bodyLarge,
            color = if (name == null) colors.textTertiary else colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}
