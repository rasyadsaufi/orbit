package com.squid.orbit.feature.notes.ui

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.domain.channelPath
import com.squid.orbit.feature.notes.domain.channelPathLabel
import com.squid.orbit.feature.notes.domain.formatEventWhen
import com.squid.orbit.feature.notes.domain.noteCountLabel
import com.squid.orbit.feature.notes.domain.visibleChannels
import com.squid.orbit.feature.notes.ui.components.*
import com.squid.orbit.feature.notes.ui.events.EventsState
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class WorkspaceAction(val label: String, val icon: ImageVector) {
    Note("Note", Icons.Rounded.Edit),
    BringList("Bring list", Icons.Rounded.Checklist),
    File("File", Icons.Rounded.AttachFile),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotesWorkspace(
    locked: Set<Long>,
    verifyFolder: (() -> Unit) -> Unit,
    state: NotesState,
    planner: EventsState,
    recentIds: List<Long>,
    revealParent: Long?,
    onParentRevealed: () -> Unit,
    notice: NotesNotice?,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onNewChannel: () -> Unit,
    onPlanner: () -> Unit,
    onNewEvent: () -> Unit,
    onChannel: (Channel) -> Unit,
    onChannelMenu: (Channel) -> Unit,
    onQuickAction: (WorkspaceAction) -> Unit,
) {
    val colors = OrbitTheme.colors
    var expanded by rememberSaveable { mutableStateOf(longArrayOf()) }
    LaunchedEffect(revealParent, state.channels) {
        if (revealParent != null) {
            expanded = (expanded.toList() + channelPath(state.channels, revealParent).map { it.id }).distinct().toLongArray()
            onParentRevealed()
        }
    }
    val visible = remember(state.channels, expanded) {
        val open = expanded.toSet()
        visibleChannels(state.channels.map { it.copy(expanded = it.id in open) })
    }
    val children = remember(state.channels) { state.channels.groupingBy { it.parentChannelId }.eachCount() }
    val recent = recentIds.mapNotNull(state::channelOf).filterNot { it.isFolder }
    val folderCount = state.channels.count { it.isFolder }
    Column(
        Modifier.fillMaxSize().background(colors.backgroundBottom)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            WorkspaceIcon(Icons.Rounded.ArrowBack, "Back to Orbit", onBack)
            Spacer(Modifier.weight(1f))
            WorkspaceIcon(Icons.Rounded.Search, "Search notes", onSearch)
            WorkspaceIcon(Icons.Rounded.Add, "Create new", onNewChannel, accent = true)
        }
        LazyColumn(
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            if (notice != null) {
                item(key = "workspace-notice") {
                    Text(notice.message, color = if (notice.isError) colors.expense else colors.textPrimary)
                }
            }
            item(key = "workspace-heading") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(planner.today.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault())),
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    Text("My Workspace.", style = MaterialTheme.typography.headlineMedium, color = colors.textPrimary)
                    Text("Your notes, knowledge and plans.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
            }
            item(key = "workspace-planner") { WorkspacePlanner(planner, onPlanner) }
            item(key = "workspace-stats") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkspaceStat("Channels", state.channels.size - folderCount, state.ready,
                        colors.surface, colors.textPrimary, Modifier.weight(1f))
                    WorkspaceStat("Total notes", state.noteCounts.values.sum(), state.ready,
                        colors.surface, colors.textPrimary, Modifier.weight(1f))
                }
            }
            item(key = "workspace-quick") {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Quick actions", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        WorkspaceQuick("Note", WorkspaceAction.Note.icon) { onQuickAction(WorkspaceAction.Note) }
                        WorkspaceQuick("Bring list", WorkspaceAction.BringList.icon) { onQuickAction(WorkspaceAction.BringList) }
                        WorkspaceQuick("Event", Icons.Rounded.Event, onNewEvent)
                        WorkspaceQuick("File", WorkspaceAction.File.icon) { onQuickAction(WorkspaceAction.File) }
                    }
                }
            }
            item(key = "workspace-channels") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Your channels", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    if (folderCount > 0) Text(if (folderCount == 1) "1 folder" else "$folderCount folders", color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                    WorkspaceIcon(Icons.Rounded.Add, "Add to your channels", onNewChannel)
                }
            }
            if (state.ready && visible.isEmpty()) {
                item(key = "workspace-no-channels") {
                    WorkspaceTile(colors.surface, onClick = onNewChannel) {
                        Text("Create your first channel", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
                        Text("Organise notes and files by topic.", color = colors.textSecondary)
                    }
                }
            }
            if (visible.isNotEmpty()) item(key = "workspace-tree") {
                Column(Modifier.fillMaxWidth().noteFrame()) {
                    visible.forEachIndexed { index, entry ->
                        key(entry.id) {
                            val channel = entry.channel
                            val count = children[channel.id] ?: 0
                            val own = noteCountLabel(state.noteCountOf(channel.id))
                            val detail = if (channel.id in locked) "PIN protected" else if (channel.isFolder) {
                                if (count == 1) "1 item" else "$count items"
                            } else when (count) {
                                0 -> own
                                1 -> "$own · 1 sub-channel"
                                else -> "$own · $count sub-channels"
                            }
                            val expand = {
                                expanded = if (entry.expanded) expanded.filterNot { it == channel.id }.toLongArray()
                                else expanded + channel.id
                            }
                            val toggle: () -> Unit = {
                                if (channel.id in locked && !entry.expanded) verifyFolder(expand) else expand()
                            }
                            if (index > 0) Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.hairline))
                            val tint = if (channel.isFolder) NotePalette.last() else channelColor(channel.id)
                            Row(Modifier.fillMaxWidth().channelFeedback(tint).heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                                val depth = entry.depth.coerceAtMost(4)
                                if (depth > 0) {
                                    val guide = if (colors.isDark) Color(0xFF484848) else Color(0xFFD8D5CB)
                                    Canvas(Modifier.width((depth * 9).dp).height(40.dp)) {
                                        repeat(depth) { index ->
                                            val x = (index * 9 + 5).dp.toPx()
                                            drawLine(guide, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                                        }
                                    }
                                }
                                if (entry.hasChildren || channel.isFolder) {
                                    IconButton(onClick = toggle, modifier = Modifier.size(40.dp)) {
                                        Icon(
                                            if (entry.expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowRight,
                                            if (entry.expanded) "Collapse ${channel.name}" else "Expand ${channel.name}",
                                            tint = colors.textSecondary, modifier = Modifier.size(17.dp),
                                        )
                                    }
                                } else {
                                    Spacer(Modifier.width(40.dp))
                                }
                                WorkspaceChannelLabel(
                                    channel.name, detail,
                                    if (channel.isFolder) Icons.Rounded.Folder else Icons.Rounded.Tag,
                                    Modifier.weight(1f), tint, compact = true,
                                    onClick = { if (channel.isFolder) toggle() else onChannel(channel) },
                                )
                                IconButton(onClick = { onChannelMenu(channel) }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Rounded.MoreVert, "Manage ${channel.name}", tint = colors.textSecondary,
                                        modifier = Modifier.size(19.dp))
                                }
                            }
                        }
                    }
                }
            }
            if (recent.isNotEmpty()) {
                item(key = "workspace-recent") {
                    Text("Recently opened", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary,
                        modifier = Modifier.padding(top = 8.dp))
                }
                item(key = "recent-list") {
                    Column(Modifier.fillMaxWidth().noteFrame()) {
                        recent.forEachIndexed { index, channel ->
                            if (index > 0) Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.hairline))
                            WorkspaceChannelLabel(channel.name,
                                channelPathLabel(state.channels, channel.parentChannelId).ifBlank { "Top level" },
                                Icons.Rounded.Tag, Modifier.fillMaxWidth(), channelColor(channel.id),
                                onClick = { onChannel(channel) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceIcon(icon: ImageVector, label: String, onClick: () -> Unit, accent: Boolean = false) {
    val colors = OrbitTheme.colors
    Box(Modifier.size(49.dp).noteFrame(if (accent) notesActionFill() else colors.surface, small = true)
        .clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = if (accent) NotesInk else colors.textPrimary, modifier = Modifier.size(23.dp))
    }
}

@Composable
private fun WorkspacePlanner(planner: EventsState, onClick: () -> Unit) {
    val next = planner.sections.upcoming.firstOrNull()
    WorkspaceTile(NotesLavender, onClick = onClick) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Event, null, tint = NotesInk, modifier = Modifier.size(17.dp))
                    Text("Personal Planner", style = MaterialTheme.typography.titleSmall, color = NotesInk)
                }
                if (next != null) {
                    Text(next.title, style = MaterialTheme.typography.titleLarge, color = NotesInk,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(formatEventWhen(next, planner.today) + if (next.eventTime == null) " · All day" else "",
                        style = MaterialTheme.typography.bodySmall, color = NotesInk)
                } else {
                    Text(if (planner.ready) "Nothing scheduled" else "Loading events…", color = NotesInk)
                }
                if (planner.ready) {
                    val count = planner.sections.upcoming.size
                    Text(if (count == 1) "1 upcoming event" else "$count upcoming events",
                        style = MaterialTheme.typography.bodySmall, color = NotesInk)
                }
            }
            if (next != null) {
                val date = LocalDate.ofEpochDay(next.eventDate)
                Column(
                    Modifier.background(Color.White, RoundedCornerShape(7.dp)).border(2.dp, NotesInk, RoundedCornerShape(7.dp)).padding(3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(date.format(DateTimeFormatter.ofPattern("MMM", Locale.getDefault())),
                        modifier = Modifier.background(NotesLightAccent).padding(horizontal = 10.dp, vertical = 2.dp), color = NotesInk, style = MaterialTheme.typography.bodySmall)
                    Text(date.dayOfMonth.toString(), color = NotesInk, style = MaterialTheme.typography.titleLarge)
                }
            }
        }
    }
}

@Composable
private fun WorkspaceStat(label: String, count: Int, ready: Boolean, fill: Color, ink: Color, modifier: Modifier) {
    WorkspaceTile(fill, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            val channels = label == "Channels"
            Box(Modifier.size(34.dp).background(if (channels) NotePalette[1] else NotePalette.last(), RoundedCornerShape(5.dp))
                .border(2.dp, NotesInk, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
                Icon(if (channels) Icons.Rounded.Tag else Icons.Rounded.Description, null, tint = NotesInk, modifier = Modifier.size(21.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(if (ready) count.toString() else "—", style = MaterialTheme.typography.titleLarge, color = ink)
                Text(if (ready && count == 1) { if (channels) "Channel" else "Note" } else label,
                    style = MaterialTheme.typography.bodySmall, color = ink)
            }
        }
    }
}

@Composable
private fun WorkspaceTile(
    fill: Color, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth().noteFrame(fill)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp), content = content,
    )
}

@Composable
private fun WorkspaceQuick(label: String, icon: ImageVector, onClick: () -> Unit) {
    val colors = OrbitTheme.colors
    Row(
        Modifier.noteFrame(small = true).heightIn(min = 44.dp)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 7.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(icon, null, modifier = Modifier.size(17.dp), tint = colors.textPrimary)
        Text(label, color = colors.textPrimary, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun WorkspaceChannelLabel(
    name: String, detail: String, icon: ImageVector, modifier: Modifier, badge: Color,
    compact: Boolean = false, onClick: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier.heightIn(min = 60.dp).clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = if (compact) null else NoteFill(badge), role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 4.dp else 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(36.dp).background(badge, RoundedCornerShape(6.dp)).border(2.dp, NotesInk, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = NotesInk, modifier = Modifier.size(21.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(name, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!compact) Icon(Icons.Rounded.KeyboardArrowRight, null, tint = colors.textPrimary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceDestinationSheet(
    channels: List<Channel>, action: WorkspaceAction, onClose: () -> Unit, onChoose: (Channel) -> Unit,
) {
    val colors = OrbitTheme.colors
    val tree = remember(channels) { visibleChannels(channels.map { it.copy(expanded = true) }) }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = colors.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 14.dp)) {
            Text("Choose a channel", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
            Text(action.label, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            LazyColumn(Modifier.heightIn(max = 400.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(tree.filterNot { it.channel.isFolder }, key = { it.id }) { entry ->
                    WorkspaceChannelLabel(entry.channel.name,
                        channelPathLabel(channels, entry.channel.parentChannelId).ifBlank { "Top level" },
                        Icons.Rounded.Tag,
                        Modifier.fillMaxWidth().padding(start = (entry.depth * 12).coerceAtMost(48).dp),
                        channelColor(entry.channel.id), onClick = { onChoose(entry.channel) })
                }
            }
        }
    }
}
