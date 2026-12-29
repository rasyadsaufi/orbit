package com.squid.orbit.feature.money.ui.accounts

import com.squid.orbit.feature.money.ui.components.OriginFill
import com.squid.orbit.feature.money.privacy.maskedAmount
import com.squid.orbit.feature.money.privacy.moneyPrivacyState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.money.ui.components.MoneyBackground
import com.squid.orbit.feature.money.ui.components.MoneySurface
import com.squid.orbit.feature.money.ui.components.TrackerTopBar
import com.squid.orbit.core.designsystem.motion.entrance
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.domain.balanceOf
import com.squid.orbit.feature.money.domain.canBeHidden
import com.squid.orbit.feature.money.domain.moved
import com.squid.orbit.feature.money.domain.countFor
import com.squid.orbit.feature.money.domain.format
import com.squid.orbit.feature.money.domain.inDisplayOrder
import com.squid.orbit.feature.money.domain.matchingName
import com.squid.orbit.feature.money.ui.MoneyViewModel
import com.squid.orbit.feature.money.ui.budgets.SheetHandle
import com.squid.orbit.feature.money.ui.components.MoneyEmptyState
import com.squid.orbit.feature.money.ui.components.MoneyScreenTitle
import com.squid.orbit.feature.money.ui.components.MoneyTextField
import kotlin.math.abs

/** Row height plus the gap below it — the distance one drag step moves. */
private val RowHeight = 92.dp
private val RowGap = 12.dp

/**
 * Accounts Management: the one place where wallets are created, ordered, hidden,
 * starred, edited and removed.
 *
 * It replaced the earlier "Select accounts" screen rather than sitting beside it,
 * so there is exactly one management destination and no duplicate route.
 *
 * ## Primary and visibility are separate ideas
 *
 * **Primary** is where new transactions land by default and whose currency is the
 * headline on Money home. **Visible** is whether the wallet shows in the home
 * carousel and counts toward the home total. They are independent — except that
 * the primary account cannot be hidden, because the home headline is derived from
 * it and a hidden-but-headline account is a contradiction the user cannot see or
 * fix from the home screen. Hiding it is blocked with an inline explanation
 * rather than silently moving the star.
 *
 * ## Reordering
 *
 * Drag the handle. Rather than pull in a reorderable-list dependency, the list is
 * a plain `Column` of fixed-height rows and the handle accumulates vertical drag;
 * each time the accumulated distance passes one row, the working list swaps two
 * neighbours. The new order is written to Room once, on drag end. The handle
 * disappears while a search filter is active, because reordering a filtered list
 * has no well-defined meaning.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsManagementScreen(
    viewModel: MoneyViewModel,
    onBack: () -> Unit,
    onAddAccount: () -> Unit,
    onEditAccount: (Long) -> Unit,
    onOpenAccount: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing
    val state by viewModel.state.collectAsState()

    var query by rememberSaveable { mutableStateOf("") }
    var infoDismissed by rememberSaveable { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Account?>(null) }
    var blockedHideName by remember { mutableStateOf<String?>(null) }

    // Working copy so a drag can reorder locally before anything is persisted.
    var order by remember { mutableStateOf(state.accounts.inDisplayOrder()) }
    var draggingId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(state.accounts) {
        if (draggingId == null) order = state.accounts.inDisplayOrder()
    }

    val filtered = remember(order, query) { order.matchingName(query) }
    val searching = query.isNotBlank()

    // The panel explains a concept; once there is more than one wallet it has
    // clearly been understood, so it retires itself.
    val showInfo = !infoDismissed && state.accounts.size <= 1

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
                text = "Accounts",
                supporting = accountsSubtitle(state.accounts),
                modifier = Modifier
                    .padding(horizontal = spacing.gutter)
                    .entrance(0),
            )

            Spacer(Modifier.height(spacing.xl))

            // ------------------------------------------------------ search + add
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.gutter)
                    .entrance(1),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                MoneyTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Search accounts…",
                    leadingIcon = Icons.Rounded.Search,
                    modifier = Modifier.weight(1f),
                )
                SquareAction(
                    icon = Icons.Rounded.Add,
                    label = "New account",
                    tint = colors.money,
                    onClick = onAddAccount,
                )
            }

            if (showInfo) {
                Spacer(Modifier.height(spacing.lg))
                InfoPanel(
                    onDismiss = { infoDismissed = true },
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(2),
                )
            }

            Spacer(Modifier.height(spacing.lg))

            when {
                state.accounts.isEmpty() -> MoneyEmptyState(
                    icon = Icons.Rounded.Add,
                    title = "No accounts yet",
                    message = "Create a wallet — cash, a bank account, a savings pot — and your records get somewhere to live.",
                    accent = colors.money,
                    actionLabel = "Create account",
                    onAction = onAddAccount,
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .entrance(2),
                )

                filtered.isEmpty() -> Text(
                    text = "No account matches “${query.trim()}”.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier
                        .padding(horizontal = spacing.gutter)
                        .padding(vertical = spacing.xl),
                )

                else -> {
                    val stepPx = with(LocalDensity.current) { (RowHeight + RowGap).toPx() }
                    Column(
                        modifier = Modifier
                            .padding(horizontal = spacing.gutter)
                            .entrance(2),
                        verticalArrangement = Arrangement.spacedBy(RowGap),
                    ) {
                        filtered.forEach { account ->
                            AccountManagementRow(
                                account = account,
                                balanceText = if (moneyPrivacyState().hidden)
                                    maskedAmount(account.currencyCode)
                                else account.format(balanceOf(account, state.transactions)),
                                entryCount = countFor(account, state.transactions),
                                dragging = draggingId == account.id,
                                reorderable = !searching && order.size > 1,
                                onOpen = { onOpenAccount(account.id) },
                                onEdit = { onEditAccount(account.id) },
                                onMakePrimary = {
                                    if (!account.isPrimary) viewModel.setPrimaryAccount(account.id)
                                },
                                onToggleVisible = {
                                    if (account.includeInOverview && !account.canBeHidden()) {
                                        blockedHideName = account.name
                                    } else {
                                        viewModel.setIncludedInOverview(
                                            account.id,
                                            !account.includeInOverview,
                                        )
                                    }
                                },
                                onDelete = { pendingDelete = account },
                                onDragStart = { draggingId = account.id },
                                onDragStep = { direction ->
                                    val from = order.indexOfFirst { it.id == account.id }
                                    val to = from + direction
                                    val next = order.moved(from, to)
                                    val changed = next !== order
                                    if (changed) order = next
                                    changed
                                },
                                onDragEnd = {
                                    draggingId = null
                                    viewModel.reorderAccounts(order.map { it.id })
                                },
                                stepPx = stepPx,
                            )
                        }
                    }
                }
            }

            if (blockedHideName != null) {
                Spacer(Modifier.height(spacing.lg))
                Text(
                    text = "“$blockedHideName” is your primary account, so it stays visible on Money home. Star another account first, then hide this one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.expense,
                    modifier = Modifier.padding(horizontal = spacing.gutter),
                )
            }

            Spacer(Modifier.height(spacing.xl))

            Text(
                text = "Hiding a wallet only removes it from the Money home carousel and total. Nothing is deleted and no balance changes.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
                modifier = Modifier.padding(horizontal = spacing.gutter),
            )
        }
    }

    val doomed = pendingDelete
    if (doomed != null) {
        ModalBottomSheet(
            onDismissRequest = { pendingDelete = null },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { SheetHandle() },
        ) {
            DeleteAccountSheet(
                accountName = doomed.name,
                entryCount = countFor(doomed, state.transactions),
                isPrimary = doomed.isPrimary,
                onConfirm = {
                    viewModel.deleteAccount(doomed)
                    pendingDelete = null
                },
                onCancel = { pendingDelete = null },
            )
        }
    }
}

private fun accountsSubtitle(accounts: List<Account>): String? {
    if (accounts.isEmpty()) return null
    val hidden = accounts.count { !it.includeInOverview }
    val base = if (accounts.size == 1) "1 wallet" else "${accounts.size} wallets"
    return if (hidden == 0) base else "$base · $hidden hidden from home"
}

/**
 * One wallet, with its four actions spaced for thumbs rather than crammed.
 *
 * The card body opens the account's detail screen; the pencil-free design is
 * deliberate here — editing is a long tap target on the name area via [onEdit]'s
 * dedicated button, so an accidental brush never opens a form.
 */
@Composable
private fun AccountManagementRow(
    account: Account,
    balanceText: String,
    entryCount: Int,
    dragging: Boolean,
    reorderable: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onMakePrimary: () -> Unit,
    onToggleVisible: () -> Unit,
    onDelete: () -> Unit,
    onDragStart: () -> Unit,
    onDragStep: (Int) -> Boolean,
    onDragEnd: () -> Unit,
    stepPx: Float,
) {
    val colors = OrbitTheme.colors
    val tint = Color(account.colorArgb)
    val lift by animateFloatAsState(
        targetValue = if (dragging) 1f else 0f,
        animationSpec = tween(180, easing = OrbitMotion.Standard),
        label = "dragLift",
    )
    var accumulated by remember { mutableStateOf(0f) }

    MoneySurface(
        accent = tint,
        onClick = onOpen,
        shape = RoundedCornerShape(22.dp),
        padding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(RowHeight)
            .graphicsLayer {
                val s = 1f + 0.02f * lift
                scaleX = s
                scaleY = s
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (reorderable) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .pointerInput(account.id) {
                            detectDragGestures(
                                onDragStart = {
                                    accumulated = 0f
                                    onDragStart()
                                },
                                onDragEnd = {
                                    accumulated = 0f
                                    onDragEnd()
                                },
                                onDragCancel = {
                                    accumulated = 0f
                                    onDragEnd()
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    accumulated += dragAmount.y
                                    // Swap one neighbour per row crossed, keeping
                                    // the remainder so a long drag keeps moving.
                                    while (abs(accumulated) >= stepPx) {
                                        val direction = if (accumulated > 0) 1 else -1
                                        val moved = onDragStep(direction)
                                        accumulated -= direction * stepPx
                                        if (!moved) {
                                            accumulated = 0f
                                            break
                                        }
                                    }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DragIndicator,
                        contentDescription = "Reorder ${account.name}",
                        tint = if (dragging) tint else colors.textTertiary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                Spacer(Modifier.width(6.dp))
            }

            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(tint),
            )

            Spacer(Modifier.width(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = OriginFill(),
                        onClickLabel = "Edit ${account.name}",
                        onClick = onEdit,
                    )
                    .padding(vertical = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = account.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (account.includeInOverview) colors.textPrimary
                        else colors.textSecondary,
                    )
                    if (account.isPrimary) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "PRIMARY",
                            style = MaterialTheme.typography.labelSmall,
                            color = tint,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "$balanceText ${account.currencyCode}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = buildString {
                        append(if (entryCount == 1) "1 transaction" else "$entryCount transactions")
                        if (!account.includeInOverview) append("  ·  hidden")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }

            RowAction(
                icon = if (account.isPrimary) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                label = if (account.isPrimary) "${account.name} is the primary account"
                else "Set ${account.name} as primary",
                tint = if (account.isPrimary) tint else colors.textTertiary,
                enabled = !account.isPrimary,
                onClick = onMakePrimary,
            )
            RowAction(
                icon = if (account.includeInOverview) Icons.Rounded.Visibility
                else Icons.Rounded.VisibilityOff,
                label = if (account.includeInOverview) "Hide ${account.name} from Money home"
                else "Show ${account.name} on Money home",
                tint = if (account.includeInOverview) colors.textSecondary else colors.textTertiary,
                onClick = onToggleVisible,
            )
            RowAction(
                icon = Icons.Rounded.DeleteOutline,
                label = "Delete ${account.name}",
                tint = colors.textTertiary,
                onClick = onDelete,
            )
        }
    }
}

/** 44dp touch target with a 20dp glyph — comfortably above the Android minimum. */
@Composable
private fun RowAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                enabled = enabled,
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SquareAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(tint.copy(alpha = if (colors.isDark) 0.16f else 0.12f))
            .border(1.dp, tint.copy(alpha = 0.40f), RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = OriginFill(),
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** Compact, dismissible, and retires itself once a second wallet exists. */
@Composable
private fun InfoPanel(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    MoneySurface(
        accent = colors.money,
        shape = RoundedCornerShape(20.dp),
        padding = PaddingValues(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "What accounts are",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Where your money sits — cash, a bank account, savings, investments. Every transaction belongs to one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = OriginFill(),
                        role = Role.Button,
                        onClickLabel = "Dismiss",
                        onClick = onDismiss,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss",
                    tint = colors.textTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
