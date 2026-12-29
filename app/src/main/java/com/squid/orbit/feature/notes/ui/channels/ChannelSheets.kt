package com.squid.orbit.feature.notes.ui.channels

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SubdirectoryArrowRight
import androidx.compose.material.icons.rounded.Tag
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.data.ChannelKind
import com.squid.orbit.feature.notes.domain.visibleChannels
import com.squid.orbit.feature.notes.domain.MoveCheck
import com.squid.orbit.feature.notes.domain.canMove
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.IconButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.squid.orbit.feature.notes.data.NotesRepository
import com.squid.orbit.feature.notes.domain.channelPathLabel
import com.squid.orbit.feature.notes.domain.formatFileSize
import com.squid.orbit.feature.notes.domain.isValidChannelName
import com.squid.orbit.feature.notes.domain.normaliseChannelName
import com.squid.orbit.feature.notes.domain.validMoveTargets
import com.squid.orbit.feature.notes.ui.components.NotesGhostButton
import com.squid.orbit.feature.notes.ui.components.NotesButton
import com.squid.orbit.feature.notes.ui.components.NotesConfirmSheet
import com.squid.orbit.feature.notes.ui.components.NotesSheetFrame
import com.squid.orbit.feature.notes.ui.components.NotesTextField

/**
 * Everything you can do to a channel, as bottom-sheet bodies.
 *
 * Channel management lives in contextual sheets rather than in a row of icons on
 * every row: a tree with five permanent buttons per line is unreadable at the
 * density a tree needs. Long-press a channel and this is what opens.
 */

/** The contextual menu: what a long press on a channel offers. */
@Composable
fun ChannelActionSheet(
    locked: Boolean,
    onLock: () -> Unit,
    channel: Channel,
    pathLabel: String,
    canMove: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onOpen: () -> Unit,
    onCreateSubChannel: () -> Unit,
    onCreateFolder: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    NotesSheetFrame(
        title = channel.name,
        supporting = pathLabel.ifBlank { "Top level" },
    ) {
        Column(
            modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (!channel.isFolder) {
                ActionRow(Icons.Rounded.SubdirectoryArrowRight, "Open channel", onClick = onOpen)
            }
            ActionRow(Icons.Rounded.Lock, if (locked) "Remove PIN lock" else "Lock with Money PIN", onClick = onLock)
            if (channel.canContainChildren) {
                ActionRow(
                    icon = Icons.Rounded.SubdirectoryArrowRight,
                    label = if (channel.isFolder) "Create channel inside" else "Create sub-channel inside ${channel.name}",
                    onClick = onCreateSubChannel,
                )
                ActionRow(Icons.Rounded.Folder, "Create folder inside", onClick = onCreateFolder)
            }
            ActionRow(
                icon = Icons.Rounded.Edit,
                label = "Rename",
                onClick = onRename,
            )
            ActionRow(
                icon = Icons.Rounded.DriveFileMove,
                label = "Move",
                enabled = canMove,
                onClick = onMove,
            )
            ActionRow(
                icon = Icons.Rounded.KeyboardArrowUp,
                label = "Move up",
                enabled = canMoveUp,
                onClick = onMoveUp,
            )
            ActionRow(
                icon = Icons.Rounded.KeyboardArrowDown,
                label = "Move down",
                enabled = canMoveDown,
                onClick = onMoveDown,
            )
            Spacer(Modifier.height(6.dp))
            ActionRow(
                icon = Icons.Rounded.DeleteOutline,
                label = if (channel.isFolder) "Delete folder" else "Delete channel",
                tint = OrbitTheme.colors.expense,
                onClick = onDelete,
            )
        }
    }
}

/**
 * Create, and rename. One form, because they ask the same question.
 *
 * When [parentName] is present the sheet says so plainly — "inside Projects" —
 * rather than leaving the user to work out where the new channel will land.
 */
@Composable
fun ChannelNameSheet(
    title: String,
    confirmLabel: String,
    initialName: String = "",
    parentName: String? = null,
    onConfirm: (String) -> Unit,
) {
    val colors = OrbitTheme.colors
    var name by remember { mutableStateOf(initialName) }
    val valid = isValidChannelName(name)
    val preview = normaliseChannelName(name)

    NotesSheetFrame(
        title = title,
        supporting = parentName?.let { "Inside $it" } ?: "At the top level",
    ) {
        NotesTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = "Channel name",
            leadingIcon = Icons.Rounded.Tag,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (valid) {
                "Will appear as  #$preview"
            } else {
                "Spaces become hyphens, so the name reads as one tag."
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(20.dp))
        NotesButton(
            text = confirmLabel,
            onClick = { onConfirm(name) },
            enabled = valid,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Where a channel may be moved.
 *
 * The list is built by `validMoveTargets`, which removes the channel itself and
 * everything under it — so the move that would break the tree is not offered in
 * the first place, rather than being offered and then refused. The repository
 * still re-checks; this is the friendly half of the same rule.
 */
@Composable
fun MoveChannelSheet(
    moving: Channel,
    channels: List<Channel>,
    onMoveTo: (Long?) -> Unit,
    onCancel: () -> Unit,
) {
    var selected by rememberSaveable(moving.id) { mutableStateOf<Long?>(null) }
    var hasSelection by rememberSaveable(moving.id) { mutableStateOf(false) }
    var expanded by rememberSaveable(moving.id) { mutableStateOf(longArrayOf()) }
    val tree = remember(channels, expanded) {
        val open = expanded.toSet()
        visibleChannels(channels.map { it.copy(expanded = it.id in open) })
    }
    val allowed = hasSelection && canMove(channels, moving.id, selected) == MoveCheck.Allowed
    NotesSheetFrame(title = "Move ${moving.name}", supporting = "Its contents and descendants move with it.") {
        LazyColumn(Modifier.heightIn(max = 310.dp)) {
            item {
                ActionRow(Icons.Rounded.ArrowUpward, "Top level", enabled = moving.parentChannelId != null,
                    onClick = { selected = null; hasSelection = true })
            }
            items(tree, key = { it.id }) { entry ->
                val target = entry.channel
                val canChoose = canMove(channels, moving.id, target.id) == MoveCheck.Allowed
                Row(Modifier.fillMaxWidth().padding(start = (entry.depth * 9).coerceAtMost(36).dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (entry.hasChildren) {
                        IconButton(onClick = {
                            expanded = if (entry.expanded) expanded.filterNot { it == entry.id }.toLongArray()
                                else expanded + entry.id
                        }) {
                            Icon(
                                if (entry.expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowRight,
                                if (entry.expanded) "Collapse ${target.name}" else "Expand ${target.name}",
                            )
                        }
                    } else Spacer(Modifier.width(48.dp))
                    ActionRow(
                        icon = if (target.isFolder) Icons.Rounded.Folder else Icons.Rounded.Tag,
                        label = target.name,
                        supporting = channelPathLabel(channels, target.parentChannelId).ifBlank { "Top level" },
                        enabled = canChoose, onClick = { selected = target.id; hasSelection = true },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (hasSelection) {
            Text("Destination: " + channelPathLabel(channels, selected).ifBlank { "Top level" },
                color = OrbitTheme.colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NotesGhostButton("Cancel", onCancel, Modifier.weight(1f))
            NotesButton("Move", { onMoveTo(selected) }, Modifier.weight(1f), enabled = allowed)
        }
    }
}

@Composable
internal fun CreateChannelTypeSheet(parent: Channel?, onChoose: (Int) -> Unit) {
    NotesSheetFrame(
        title = "Create new",
        supporting = parent?.let { "Inside ${it.name}" } ?: "At the top level",
    ) {
        ActionRow(Icons.Rounded.Folder, "New folder",
            supporting = "Organise channels and nested folders.", onClick = { onChoose(ChannelKind.Folder) })
        ActionRow(Icons.Rounded.Tag, "New channel",
            supporting = "Write notes, create lists and attach files.", onClick = { onChoose(ChannelKind.Note) })
    }
}

/**
 * The delete confirmation, stated in figures.
 *
 * This module takes **option B**: recursive deletion is offered, but only behind
 * a confirmation that says exactly what will go — how many channels, how many
 * notes, how many files and how many megabytes. Refusing to delete a parent until
 * it was emptied by hand would have been safer still, but it turns "throw away
 * this old project" into an afternoon of manual tidying, and people work around
 * safety that expensive.
 *
 * What is never done is deleting a branch from a single tap with no figures.
 */
@Composable
fun DeleteChannelSheet(
    channel: Channel,
    stats: NotesRepository.BranchStats?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = OrbitTheme.colors

    var finalStep by remember(channel.id, stats) { mutableStateOf(false) }
    var acknowledged by remember(channel.id, stats) { mutableStateOf(false) }
    val target = if (channel.isFolder) "folder" else "channel"
    NotesConfirmSheet(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        title = if (finalStep) "Permanently delete ${channel.name}?" else "Delete $target ${channel.name}?",
        message = when {
            stats == null -> "Checking affected content…"
            finalStep -> "This cannot be undone. All items listed below will be removed from Orbit."
            stats.isEmpty -> "This empty $target will be removed."
            else -> "Includes all nested folders, channels, notes and Orbit’s copies of attachments. " +
                "Events stay in Personal Planner without a channel." +
                if (stats.pdfCount > 0) " PDF annotations may remain." else ""
        },
        confirmEnabled = stats != null && stats.channelCount > 0 && (!finalStep || acknowledged),
        confirmText = if (finalStep) "Delete permanently" else "Continue to confirmation",
        onConfirm = {
            if (!finalStep) finalStep = true
            else if (acknowledged) onConfirm()
        },
        onCancel = onCancel,
        cancelText = "Cancel",
        detail = if (stats == null) {
            null
        } else {
            {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .noteEntrance().clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceElevated.copy(alpha = 0.7f))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (finalStep) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(acknowledged, { acknowledged = it })
                            StatLine("I understand this will permanently delete the $target and its contents.")
                        }
                    }
                    StatLine(
                        label = if (stats.channelCount == 2) "1 descendant" else "${(stats.channelCount - 1).coerceAtLeast(0)} descendants",
                    )
                    StatLine(if (stats.noteCount == 1) "1 note" else "${stats.noteCount} notes")
                    if (stats.attachmentCount > 0) {
                        StatLine(
                            label = "${stats.attachmentCount} attachments · " +
                                formatFileSize(stats.mediaBytes),
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun StatLine(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = OrbitTheme.colors.textPrimary,
    )
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
    tint: Color = OrbitTheme.colors.textSecondary,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else colors.textTertiary.copy(alpha = 0.4f),
            modifier = Modifier.size(19.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) colors.textPrimary else colors.textTertiary.copy(alpha = 0.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (supporting != null) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}



