package com.squid.orbit.feature.notes.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.domain.BringItem
import com.squid.orbit.feature.notes.domain.BringItemMaxLength
import com.squid.orbit.feature.notes.domain.BringList
import com.squid.orbit.feature.notes.domain.BringTitleMaxLength
import com.squid.orbit.feature.notes.domain.isStorableBringTitle
import com.squid.orbit.feature.notes.domain.sanitiseBringItem
import com.squid.orbit.feature.notes.ui.components.NotesButton
import com.squid.orbit.feature.notes.ui.components.NotesGhostButton
import com.squid.orbit.feature.notes.ui.components.NotesIconButton
import com.squid.orbit.feature.notes.ui.components.NotesOptionRow
import com.squid.orbit.feature.notes.ui.components.NotesSectionLabel
import com.squid.orbit.feature.notes.ui.components.NotesSheetFrame
import com.squid.orbit.feature.notes.ui.components.NotesTextField

/**
 * The sheets a bring list needs: making one, and everything you can do to one
 * afterwards.
 *
 * All of them are sheet *bodies*. The `ModalBottomSheet` around them belongs to
 * the screen, which already owns one for attachments and one for the note menu,
 * and having three components each trying to open their own would put two sheets
 * on screen at once the first time two of them were true.
 */

/**
 * Making a list: a name, and as many blank items as you care to fill in.
 *
 * ## Why three empty rows rather than one
 *
 * Because the thing being described is a list, and one field with an "add"
 * button underneath asks you to press a button between every item. Three blank
 * rows say "keep going" without anyone having to press anything, and blank ones
 * are dropped on the way out, so leaving two empty costs nothing.
 *
 * The name is the only requirement. A list with no items is a perfectly good
 * thing to create at the moment you realise you will need one.
 */
@Composable
fun BringListCreateSheet(
    onCancel: () -> Unit,
    onCreate: (title: String, items: List<String>) -> Unit,
) {
    val spacing = OrbitTheme.spacing
    var title by remember { mutableStateOf("") }
    var items by remember { mutableStateOf(listOf("", "", "")) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    val canCreate = isStorableBringTitle(title)

    NotesSheetFrame(
        title = "New bring list",
        supporting = "A short, countable list of things to take with you. It lives " +
            "inside this note.",
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            NotesTextField(
                value = title,
                onValueChange = { title = it.take(BringTitleMaxLength) },
                placeholder = "Interview essentials",
                modifier = Modifier.focusRequester(focus),
            )

            Spacer(Modifier.height(spacing.lg))
            NotesSectionLabel(text = "Items")
            Spacer(Modifier.height(spacing.sm))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                items.forEachIndexed { index, value ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NotesTextField(
                            value = value,
                            onValueChange = { typed ->
                                items = items.toMutableList().also {
                                    it[index] = typed.take(BringItemMaxLength)
                                }
                            },
                            placeholder = "Something to bring",
                            modifier = Modifier.weight(1f),
                        )
                        // Only offered past the third row: removing one of the
                        // three starting blanks is what the blanks are for.
                        if (items.size > 3) {
                            Spacer(Modifier.width(6.dp))
                            NotesIconButton(
                                icon = Icons.Rounded.Close,
                                contentDescription = "Remove this row",
                                onClick = {
                                    items = items.toMutableList().also { it.removeAt(index) }
                                },
                                size = 34,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(spacing.md))
            NotesGhostButton(
                text = "Add another item",
                onClick = { items = items + "" },
                leadingIcon = Icons.Rounded.Add,
                tint = OrbitTheme.colors.notes,
            )

            Spacer(Modifier.height(spacing.xl))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                NotesGhostButton(
                    text = "Cancel",
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                )
                NotesButton(
                    text = "Add",
                    onClick = {
                        onCreate(title, items.map(::sanitiseBringItem).filter { it.isNotEmpty() })
                    },
                    enabled = canCreate,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * One text field and one button.
 *
 * Renaming a list, adding an item and editing an item are the same interaction
 * with different words, so they are the same sheet with different words. Three
 * near-identical sheets is three places for the confirm button to drift.
 */
@Composable
fun BringTextSheet(
    heading: String,
    confirmLabel: String,
    placeholder: String,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit,
    initial: String = "",
    supporting: String? = null,
    maxLength: Int = BringItemMaxLength,
    allowBlank: Boolean = false,
) {
    val spacing = OrbitTheme.spacing
    var text by remember(heading, initial) { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    NotesSheetFrame(title = heading, supporting = supporting) {
        Column(modifier = Modifier.fillMaxWidth()) {
            NotesTextField(
                value = text,
                onValueChange = { text = it.take(maxLength) },
                placeholder = placeholder,
                modifier = Modifier.focusRequester(focus),
            )
            Spacer(Modifier.height(spacing.xl))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                NotesGhostButton(
                    text = "Cancel",
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                )
                NotesButton(
                    text = confirmLabel,
                    onClick = { onConfirm(text) },
                    enabled = allowBlank || text.isNotBlank(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * The list's own menu.
 *
 * Reset is offered only when there is something to reset, and delete is the last
 * row and the only red one — the usual arrangement, because the thing you least
 * want to hit by accident should be furthest from where your thumb already is.
 */
@Composable
fun BringListMenuSheet(
    list: BringList,
    onAddItem: () -> Unit,
    onRename: () -> Unit,
    onReset: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = OrbitTheme.colors
    NotesSheetFrame(
        title = list.displayTitle,
        supporting = if (list.total == 0) {
            "Nothing in this list yet"
        } else {
            "${list.packed} of ${list.total} packed"
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            NotesOptionRow(
                icon = Icons.Rounded.Add,
                label = "Add item",
                onClick = onAddItem,
            )
            NotesOptionRow(
                icon = Icons.Rounded.Edit,
                label = "Rename list",
                onClick = onRename,
            )
            NotesOptionRow(
                icon = Icons.Rounded.Share,
                label = "Share list",
                onClick = onShare,
            )
            NotesOptionRow(
                icon = Icons.Rounded.RestartAlt,
                label = "Reset checks",
                supporting = if (list.packed == 0) "Nothing is packed" else null,
                enabled = list.packed > 0,
                onClick = onReset,
            )
            NotesOptionRow(
                icon = Icons.Rounded.DeleteOutline,
                label = "Delete list",
                tint = colors.expense,
                onClick = onDelete,
            )
        }
    }
}

/** One item's menu: rename it, move it, take it out. */
@Composable
fun BringItemMenuSheet(
    item: BringItem,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = OrbitTheme.colors
    NotesSheetFrame(
        title = item.text,
        supporting = if (item.checked) "Packed" else "Not packed yet",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            NotesOptionRow(
                icon = Icons.Rounded.Edit,
                label = "Edit item",
                onClick = onEdit,
            )
            NotesOptionRow(
                icon = Icons.Rounded.ArrowUpward,
                label = "Move up",
                enabled = canMoveUp,
                onClick = onMoveUp,
            )
            NotesOptionRow(
                icon = Icons.Rounded.ArrowDownward,
                label = "Move down",
                enabled = canMoveDown,
                onClick = onMoveDown,
            )
            NotesOptionRow(
                icon = Icons.Rounded.DeleteOutline,
                label = "Remove item",
                tint = colors.expense,
                onClick = onDelete,
            )
        }
    }
}
