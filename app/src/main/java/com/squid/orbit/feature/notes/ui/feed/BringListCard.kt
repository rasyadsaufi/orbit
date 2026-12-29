package com.squid.orbit.feature.notes.ui.feed

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.domain.BringItem
import com.squid.orbit.feature.notes.domain.BringList

@Composable
fun BringListCard(
    list: BringList,
    onToggleItem: (blockIndex: Int) -> Unit,
    onItemMenu: (blockIndex: Int) -> Unit,
    onAddItem: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Presentation, not data: collapsed every time the card is built, which is
    // the state that answers the question the list is for.
    var showPacked by remember(list.startIndex) { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Header(list)

        if (list.remaining.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            list.remaining.forEach { item ->
                BringRow(
                    item = item,
                    onToggle = { onToggleItem(item.blockIndex) },
                    onMenu = { onItemMenu(item.blockIndex) },
                )
            }
        }

        if (list.done.isNotEmpty()) {
            PackedSummary(
                count = list.done.size,
                expanded = showPacked,
                onToggle = { showPacked = !showPacked },
            )
            if (showPacked) {
                list.done.forEach { item ->
                    BringRow(
                        item = item,
                        onToggle = { onToggleItem(item.blockIndex) },
                        onMenu = { onItemMenu(item.blockIndex) },
                    )
                }
            }
        }

        FooterRow(onAddItem = onAddItem, onMenu = onMenu)
    }
}

@Composable
private fun Header(list: BringList) {
    val colors = OrbitTheme.colors
    val accent = if (colors.isDark) colors.notes else Color(0xFF47783A)
    val progress by animateFloatAsState(
        targetValue = list.progress,
        animationSpec = OrbitMotion.PressSpring,
        label = "Packed progress",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(43.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxSize(),
                color = accent,
                trackColor = timelineDivider(),
                strokeWidth = 3.dp,
            )
            if (list.isComplete) {
                Icon(Icons.Rounded.Check, contentDescription = "Ready", tint = accent)
            } else {
                Text("${list.packed}/${list.total}", style = MaterialTheme.typography.bodySmall, color = colors.textPrimary)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(list.displayTitle, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            val remaining = list.total - list.packed
            val status = when {
                list.total == 0 -> "No items yet"
                list.isComplete -> "${list.packed}/${list.total} packed · Ready"
                remaining == 1 -> "1 item remaining"
                else -> "$remaining items remaining"
            }
            Text(status, style = MaterialTheme.typography.bodySmall, color = if (list.isComplete) accent else timelineSecondary())
        }
    }
}

/**
 * One thing to bring.
 *
 * The circle takes the tap; the text takes a long press, which is where editing,
 * reordering and removing live. Everything about a packed row recedes — dimmer
 * text, a quieter tick — without it becoming unreadable, because a packed list
 * is also a record of what you packed.
 */
@Composable
private fun BringRow(
    item: BringItem,
    onToggle: () -> Unit,
    onMenu: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.Checkbox,
                onClick = onToggle,
            )
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BringTick(checked = item.checked, label = item.text)
        Spacer(Modifier.width(10.dp))
        Text(
            text = item.text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (item.checked) colors.textTertiary else colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = NoteFill(),
                    role = Role.Button,
                    onClick = onMenu,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = "Options for ${item.text}",
                tint = colors.textTertiary.copy(alpha = 0.55f),
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun BringTick(checked: Boolean, label: String) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(if (checked) colors.notes.copy(alpha = 0.85f) else Color.Transparent)
            .border(
                width = 1.2.dp,
                color = if (checked) colors.notes else colors.hairlineStrong,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Unpack $label",
                tint = colors.surface,
                modifier = Modifier.size(11.dp),
            )
        }
    }
}

/** `✓ 6 packed items    Show` — the collapsed state of everything finished. */
@Composable
private fun PackedSummary(
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.Button,
                onClick = onToggle,
            )
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = null,
            tint = colors.notes.copy(alpha = 0.8f),
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (count == 1) "1 packed item" else "$count packed items",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (expanded) "Hide completed" else "Show completed",
            style = MaterialTheme.typography.labelMedium,
            color = colors.notes,
        )
    }
}

/**
 * `+ Add item` on the left, `…` on the right.
 *
 * Two targets, and only two. Rename, reset and delete all live behind the dots:
 * a card with four buttons on it stops being a list and starts being a control
 * panel, and three of those four are things you do once.
 */
@Composable
private fun FooterRow(onAddItem: () -> Unit, onMenu: () -> Unit) {
    val colors = OrbitTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = NoteFill(),
                    role = Role.Button,
                    onClick = onAddItem,
                )
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = colors.notes,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Add item",
                style = MaterialTheme.typography.labelMedium,
                color = colors.notes,
            )
        }
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = NoteFill(),
                    role = Role.Button,
                    onClick = onMenu,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = "List options",
                tint = colors.textTertiary,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

