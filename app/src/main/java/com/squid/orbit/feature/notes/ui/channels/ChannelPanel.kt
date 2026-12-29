package com.squid.orbit.feature.notes.ui.channels

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.navigationBars
import com.squid.orbit.feature.notes.domain.formatEventWhen
import com.squid.orbit.feature.notes.ui.events.EventsState
import com.squid.orbit.feature.notes.ui.components.NotesLavender
import com.squid.orbit.feature.notes.ui.components.NotesSilver
import com.squid.orbit.feature.notes.ui.components.NotesButton
import com.squid.orbit.core.designsystem.component.orbitHardShadow
import com.squid.orbit.feature.notes.ui.components.notesActionFill
import com.squid.orbit.feature.notes.ui.components.NotesInk
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.domain.VisibleChannel
import com.squid.orbit.feature.notes.ui.components.NotesEmptyState
import com.squid.orbit.feature.notes.ui.components.NotesIconButton

/**
 * The channel tree.
 *
 * The layout owes its shape to a chat app's channel sidebar — a dense list,
 * `#`-prefixed names, indentation for nesting, a chevron on anything with
 * children — because that shape is genuinely good at showing a hierarchy in a
 * narrow column. Everything else about it is Orbit: the tonal ladder, the
 * periwinkle accent, the motion. There is no branding here, no server rail, no
 * presence dot, and no voice section, because none of those mean anything in a
 * private notebook.
 *
 * ## Denser than the rest of the app, on purpose
 *
 * Rows are 40dp rather than the app's usual 56: a tree is only useful if enough
 * of it fits on screen at once to see the shape. The type sizes are unchanged —
 * density comes out of padding, never out of legibility.
 */

/** One indentation step. Four of them is the most the tree will ever draw. */
private val IndentStep = 13.dp

@Composable
fun ChannelPanel(
    planner: EventsState,
    channelCount: Int,
    totalNotes: Int,
    channels: List<VisibleChannel>,
    selectedChannelId: Long?,
    noteCountOf: (Long) -> Int,
    onSelect: (Channel) -> Unit,
    onToggleExpanded: (Channel) -> Unit,
    onChannelMenu: (Channel) -> Unit,
    onCreateRootChannel: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenEvents: () -> Unit,
    modifier: Modifier = Modifier,
    onExitNotes: (() -> Unit)? = null,
) {
    val colors = OrbitTheme.colors
    val spacing = OrbitTheme.spacing

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundBottom)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = spacing.lg, end = spacing.sm, top = spacing.lg, bottom = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onExitNotes != null) {
                NotesIconButton(
                    icon = Icons.Rounded.ArrowBack,
                    contentDescription = "Leave Notes",
                    onClick = onExitNotes,
                    size = 36,
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = "ORBIT / WORKSPACE",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            NotesIconButton(
                icon = Icons.Rounded.Search,
                contentDescription = "Search notes",
                onClick = onOpenSearch,
                size = 36,
            )
            Spacer(Modifier.width(6.dp))
            NotesIconButton(
                icon = Icons.Rounded.Add,
                contentDescription = "New channel",
                onClick = onCreateRootChannel,
                size = 36,
                tint = colors.notes,
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Notes.", style = MaterialTheme.typography.headlineMedium, color = colors.textPrimary)
                    Text("Your thoughts, plans and ideas.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    Spacer(Modifier.height(6.dp))
                    val heroShape = RoundedCornerShape(10.dp)
                    val upcoming = planner.sections.upcoming
                    Column(
                        Modifier.fillMaxWidth().padding(end = 4.dp, bottom = 4.dp)
                            .orbitHardShadow(heroShape, if (colors.isDark) Color(0xFF050505) else NotesInk, 4.dp)
                            .clip(heroShape).background(com.squid.orbit.feature.notes.ui.components.NotesLavender)
                            .border(1.dp, colors.hairlineStrong, heroShape)
                            .clickable(role = Role.Button, onClick = onOpenEvents)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Rounded.Event, contentDescription = null, tint = NotesInk)
                        Text("Personal Planner", color = NotesInk, style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Upcoming events", color = NotesInk, style = MaterialTheme.typography.bodySmall)
                            Text(if (planner.ready) upcoming.size.toString() else "—", color = NotesInk)
                        }
                        val next = upcoming.firstOrNull()
                        if (next != null) {
                            Text(formatEventWhen(next, planner.today) + if (next.eventTime == null) " · All day" else "",
                                color = NotesInk, style = MaterialTheme.typography.labelSmall)
                        } else if (planner.ready) {
                            Text("Nothing scheduled", color = NotesInk, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkspaceCount("Channels", channelCount, colors.surface, colors.textPrimary, Modifier.weight(1f))
                        WorkspaceCount("Total notes", totalNotes, if (colors.isDark) NotesSilver else NotesLavender, NotesInk, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(5.dp))
                    Text("YOUR CHANNELS", style = MaterialTheme.typography.labelMedium, color = colors.textPrimary)
                }
            }
            if (channels.isEmpty()) {
                item {
                    Text("Create a channel to start organising your notes.",
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
            items(items = channels, key = { it.id }) { entry ->
                ChannelRow(
                    entry = entry,
                    selected = entry.id == selectedChannelId,
                    noteCount = noteCountOf(entry.id),
                    onSelect = { if (entry.channel.isFolder) onToggleExpanded(entry.channel) else onSelect(entry.channel) },
                    onToggleExpanded = { onToggleExpanded(entry.channel) },
                    onMenu = { onChannelMenu(entry.channel) },
                )
            }
        }
        NotesButton(
            text = if (channels.isEmpty()) "Create your first channel" else "New channel",
            onClick = onCreateRootChannel,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            leadingIcon = Icons.Rounded.Add,
        )
    }
}

@Composable
private fun WorkspaceCount(label: String, count: Int, fill: Color, ink: Color, modifier: Modifier) {
    val shape = RoundedCornerShape(9.dp)
    Column(
        modifier.noteFrame(fill, small = true).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(count.toString(), style = MaterialTheme.typography.titleLarge, color = ink)
        Text(label, style = MaterialTheme.typography.bodySmall, color = ink)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelRow(
    entry: VisibleChannel,
    selected: Boolean,
    noteCount: Int,
    onSelect: () -> Unit,
    onToggleExpanded: () -> Unit,
    onMenu: () -> Unit,
) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(10.dp)
    val foreground = if (selected) NotesInk else colors.textPrimary
    val selectedFill = notesActionFill()
    // One chevron, rotated, rather than two icons swapped: the quarter turn is
    // what reads as "this folded", and swapping glyphs cannot be animated.
    val chevronTurn by animateFloatAsState(
        targetValue = if (entry.expanded) 90f else 0f,
        animationSpec = tween(200, easing = OrbitMotion.Standard),
        label = "chevron",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = IndentStep * entry.indent)
            .clip(shape)
            .background(
                if (selected) selectedFill else colors.surface,
            )
            .border(2.dp, colors.hairlineStrong, shape)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.Tab,
                onClick = onSelect,
                // Long press is the contextual menu, so the row itself carries no
                // permanent cluster of action icons.
                onLongClick = onMenu,
            )
            .padding(horizontal = 6.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The chevron is its own target: tapping it folds the branch, tapping
        // anywhere else opens the channel. A parent is still a real channel with
        // its own notes, so selecting it must not be hijacked by expand/collapse.
        if (entry.hasChildren || entry.channel.isFolder) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(shape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = NoteFill(),
                        role = Role.Button,
                        onClick = onToggleExpanded,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowRight,
                    contentDescription = if (entry.expanded) "Collapse" else "Expand",
                    tint = if (selected) foreground else colors.textTertiary,
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(chevronTurn),
                )
            }
        } else {
            Spacer(Modifier.width(22.dp))
        }

        Icon(
            imageVector = if (entry.channel.isFolder) Icons.Rounded.Folder else Icons.Rounded.Tag,
            contentDescription = null,
            tint = if (selected) foreground else colors.textTertiary,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = entry.channel.name,
            style = MaterialTheme.typography.bodyMedium,
            color = when {
                selected -> foreground
                entry.depth == 0 -> colors.textPrimary
                else -> colors.textSecondary
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (noteCount > 0) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = noteCount.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) foreground else colors.textTertiary,
            )
        }
    }
}

