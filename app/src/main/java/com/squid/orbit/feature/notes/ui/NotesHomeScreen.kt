package com.squid.orbit.feature.notes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import com.squid.orbit.feature.notes.ui.events.EventsViewModel
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.squid.orbit.feature.notes.ui.components.NotesBackground
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.data.ChannelKind
import com.squid.orbit.feature.notes.data.NotesRepository
import com.squid.orbit.feature.notes.domain.childrenOf
import com.squid.orbit.feature.notes.domain.validMoveTargets
import com.squid.orbit.feature.notes.ui.channels.CreateChannelTypeSheet
import com.squid.orbit.feature.notes.ui.channels.ChannelActionSheet
import com.squid.orbit.feature.notes.ui.channels.ChannelNameSheet
import com.squid.orbit.feature.notes.ui.channels.ChannelPanel
import com.squid.orbit.feature.notes.ui.channels.DeleteChannelSheet
import com.squid.orbit.feature.notes.ui.channels.MoveChannelSheet
import com.squid.orbit.feature.notes.ui.components.NotesSheetHandle
import com.squid.orbit.feature.notes.ui.feed.ChannelScreen
import kotlinx.coroutines.launch

/**
 * The Notes module's one surface: channels on the left, the selected channel on
 * the right.
 *
 * ## Responsive, not two apps
 *
 * The same two composables are used at every size; only how they are arranged
 * changes. On a phone the channel tree is a drawer reached from the header;
 * past [WideLayoutBreakpoint] there is room for both at once, so the tree becomes
 * a permanent panel and the hamburger disappears because it would do nothing.
 * Writing a separate tablet screen would mean two implementations of channel
 * management to keep in step, and one of them would rot.
 *
 * ## All channel management lives here
 *
 * Create, rename, move, reorder and delete are owned by this screen rather than
 * by the panel, because the drawer and the channel header both need to raise
 * them and neither should own the other's sheets.
 */
private val WideLayoutBreakpoint = 720.dp

/** Which channel sheet, if any, is open. */
private sealed interface ChannelSheet {
    data class CreateType(val parent: Channel? = null) : ChannelSheet
    data class CreateItem(val parent: Channel?, val kind: Int) : ChannelSheet
    data class Menu(val channel: Channel) : ChannelSheet
    data class Rename(val channel: Channel) : ChannelSheet
    data class Move(val channel: Channel) : ChannelSheet
    data class Delete(val channel: Channel) : ChannelSheet
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotesHomeScreen(
    viewModel: NotesViewModel,
    eventsViewModel: EventsViewModel,
    onExitNotes: () -> Unit,
    onOpenSearch: (Long?) -> Unit,
    onOpenAttachment: (noteId: Long, index: Int) -> Unit,
    onOpenDocument: (attachmentId: Long) -> Unit,
    onOpenEvents: () -> Unit,
    onNewEvent: () -> Unit,
    onOpenTimeline: (Long, WorkspaceAction?) -> Unit,
    onAskOrbit: () -> Unit,
    modifier: Modifier = Modifier,
    composeOnOpen: Boolean = false,
    timelineChannelId: Long? = null,
    timelineAction: WorkspaceAction? = null,
) {
    val colors = OrbitTheme.colors
    val full by viewModel.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var locks by remember { mutableStateOf(lockIds(context)) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) locks = lockIds(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var granted by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf<(() -> Unit)?>(null) }
    val protected = remember(full.channels, locks) { protectedIds(full.channels, locks) }
    val concealed = if (granted) emptySet() else protected - locks +
        locks.filter { id -> com.squid.orbit.feature.notes.domain.channelPath(full.channels, id)
            .any { it.id != id && it.id in locks } }
    val state = full.copy(channels = full.channels.filterNot { it.id in concealed },
        visible = full.visible.filterNot { it.id in concealed })
    fun verify(block: () -> Unit) {
        request = { granted = true; block() }
    }
    fun menu(channel: com.squid.orbit.feature.notes.data.Channel, show: () -> Unit) {
        if (!granted && (channel.id in protected ||
            com.squid.orbit.feature.notes.domain.descendantIdsOf(full.channels, channel.id).any { it in locks })) verify(show)
        else show()
    }
    val allEvents by eventsViewModel.state.collectAsState()
    val planner = remember(allEvents, locks) {
        val hidden = protectedIds(allEvents.channels, locks)
        with(allEvents.sections) {
            allEvents.copy(sections = copy(
                upcoming = upcoming.filterNot { it.channelId in hidden },
                past = past.filterNot { it.channelId in hidden },
                completed = completed.filterNot { it.channelId in hidden },
            ))
        }
    }
    val notice by viewModel.notice.collectAsState()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    var revealParent by remember { mutableStateOf<Long?>(null) }
    var sheet by remember { mutableStateOf<ChannelSheet?>(null) }
    OnNotesStop { granted = false; sheet = null; request = null }
    if (timelineChannelId != null && !full.ready) return
    if (timelineChannelId != null && timelineChannelId in protected && !granted) {
        NotesPin(onExitNotes) { granted = true }
        return
    }
    request?.let { action -> NotesPin({ request = null }) { request = null; action() } }
    var deleteStats by remember { mutableStateOf<NotesRepository.BranchStats?>(null) }
    var pendingAction by rememberSaveable { mutableStateOf(if (composeOnOpen) WorkspaceAction.Note else null) }
    var entryAction by rememberSaveable { mutableStateOf(timelineAction) }
    var openedTimeline by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(timelineChannelId, state.ready, state.channels) {
        if (timelineChannelId == null || !state.ready) return@LaunchedEffect
        if (state.channelOf(timelineChannelId)?.isFolder != false) {
            onExitNotes()
        } else {
            viewModel.selectChannel(timelineChannelId)
            if (!openedTimeline) {
                viewModel.recordOpenedChannel(timelineChannelId)
                openedTimeline = true
            }
        }
    }

    // A notice is a single line of feedback, not a dialog; it clears itself.
    LaunchedEffect(notice) {
        if (notice != null) {
            kotlinx.coroutines.delay(3_500L)
            viewModel.dismissNotice()
        }
    }

    if (timelineChannelId == null) {
        val recents by viewModel.recentChannels.collectAsState()
        NotesWorkspace(
            locked = locks, verifyFolder = { toggle -> if (granted) toggle() else verify(toggle) },
            state = state, planner = planner, recentIds = recents, notice = notice, onBack = onExitNotes,
            revealParent = revealParent, onParentRevealed = { revealParent = null },
            onSearch = { onOpenSearch(null) }, onNewChannel = { sheet = ChannelSheet.CreateType() },
            onPlanner = onOpenEvents, onNewEvent = onNewEvent,
            onChannel = { onOpenTimeline(it.id, null) },
            onChannelMenu = { channel -> menu(channel) { sheet = ChannelSheet.Menu(channel) } },
            onQuickAction = { pendingAction = it },
        )
        val action = pendingAction
        if (action != null && state.ready && sheet == null) {
            if (!state.hasChannels) {
                LaunchedEffect(action) { sheet = ChannelSheet.CreateItem(null, ChannelKind.Note) }
            } else {
                WorkspaceDestinationSheet(
                    channels = state.channels, action = action,
                    onClose = { pendingAction = null },
                    onChoose = { channel ->
                        pendingAction = null
                        onOpenTimeline(channel.id, action)
                    },
                )
            }
        }
    } else BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val wide = maxWidth >= WideLayoutBreakpoint

        BackHandler(enabled = !wide && drawerState.isOpen) {
            scope.launch { drawerState.close() }
        }

        val panel: @Composable () -> Unit = {
            ChannelPanel(
                planner = planner,
                channelCount = state.channels.count { !it.isFolder },
                totalNotes = state.noteCounts.values.sum(),
                channels = state.visible,
                selectedChannelId = state.selectedChannelId,
                noteCountOf = { id -> state.branchNoteCountOf(id) },
                onSelect = { channel ->
                    if (!wide) scope.launch { drawerState.close() }
                    onOpenTimeline(channel.id, null)
                },
                onToggleExpanded = viewModel::toggleExpanded,
                onChannelMenu = { channel -> menu(channel) { sheet = ChannelSheet.Menu(channel) } },
                onCreateRootChannel = { sheet = ChannelSheet.CreateType() },
                onOpenSearch = { onOpenSearch(null) },
                onOpenEvents = {
                    if (!wide) scope.launch { drawerState.close() }
                    onOpenEvents()
                },
                onExitNotes = onExitNotes,
            )
        }

        val content: @Composable () -> Unit = {
            val selected = state.selectedChannel?.takeIf { it.id == timelineChannelId }
            NotesBackground {
                Box(modifier = Modifier.fillMaxSize()) {
                    when {
                        !state.ready -> Unit

                        selected == null -> Unit

                        else -> ChannelScreen(
                            viewModel = viewModel,
                            focusComposer = entryAction == WorkspaceAction.Note,
                            initialWorkspaceAction = entryAction?.takeUnless { it == WorkspaceAction.Note },
                            onComposerFocused = { entryAction = null },
                            channel = selected,
                            noteCount = state.noteCountOf(selected.id),
                            onOpenDrawer = if (wide) {
                                null
                            } else {
                                { scope.launch { drawerState.open() } }
                            },
                            onOpenSearch = { onOpenSearch(selected.id) },
                            onChannelMenu = { menu(selected) { sheet = ChannelSheet.Menu(selected) } },
                            onOpenAttachment = onOpenAttachment,
                            onOpenDocument = onOpenDocument,
                            onAskOrbit = onAskOrbit,
                        )
                    }

                    val current = notice
                    if (current != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 78.dp, start = 16.dp, end = 16.dp),
                        ) {
                            Text(
                                text = current.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (current.isError) {
                                    colors.expense
                                } else {
                                    colors.textPrimary
                                },
                                modifier = Modifier
                                    .background(
                                        colors.surfaceElevated,
                                        MaterialTheme.shapes.medium,
                                    )
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }
                    }
                }
            }
        }

        if (wide) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .width(300.dp)
                        .fillMaxHeight(),
                ) { panel() }
                Box(modifier = Modifier.weight(1f)) { content() }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = colors.surface,
                        drawerContentColor = colors.textPrimary,
                        // Square edge: the panel is a wall of the app, not a card.
                        drawerShape = RectangleShape,
                        modifier = Modifier.width(310.dp),
                    ) {
                        panel()
                    }
                },
                modifier = Modifier.fillMaxSize(),
            ) {
                content()
            }
        }
    }

    // ------------------------------------------------------- channel sheets

    val open = sheet
    if (open != null) {
        val dismiss: () -> Unit = {
            sheet = null
            deleteStats = null
        }
        ModalBottomSheet(
            onDismissRequest = {
                if (open is ChannelSheet.CreateItem || open is ChannelSheet.CreateType) pendingAction = null
                dismiss()
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { NotesSheetHandle() },
        ) {
            when (open) {
                is ChannelSheet.CreateType -> CreateChannelTypeSheet(
                    parent = open.parent,
                    onChoose = { kind -> sheet = ChannelSheet.CreateItem(open.parent, kind) },
                )

                is ChannelSheet.CreateItem -> {
                    val label = if (open.kind == ChannelKind.Folder) "folder" else "channel"
                    ChannelNameSheet(
                        title = "New $label",
                        confirmLabel = "Create $label",
                        parentName = open.parent?.name,
                        onConfirm = { name ->
                            val action = pendingAction
                            pendingAction = null
                            viewModel.createChannel(name, parentChannelId = open.parent?.id, select = false, kind = open.kind) { id ->
                                revealParent = open.parent?.id
                                if (action != null) onOpenTimeline(id, action)
                            }
                            dismiss()
                        },
                    )
                }

                is ChannelSheet.Menu -> {
                    val siblings = remember(state.channels, open.channel.id) {
                        childrenOf(state.channels, open.channel.parentChannelId)
                    }
                    val index = siblings.indexOfFirst { it.id == open.channel.id }
                    ChannelActionSheet(
                        locked = open.channel.id in locks,
                        onLock = {
                            dismiss()
                            val id = open.channel.id
                            val changeLock = {
                                val current = lockIds(context)
                                val updated = if (id in current) current - id else current + id
                                context.getSharedPreferences("notes_workspace", 0).edit()
                                    .putStringSet("locked", updated.map { it.toString() }.toSet()).apply()
                                locks = updated
                                granted = false
                                if (timelineChannelId != null) onExitNotes()
                            }
                            if (granted && id in locks) changeLock() else verify(changeLock)
                        },
                        channel = open.channel,
                        pathLabel = state.pathLabelOf(open.channel.parentChannelId),
                        canMove = open.channel.parentChannelId != null ||
                            validMoveTargets(state.channels, open.channel.id).isNotEmpty(),
                        canMoveUp = index > 0,
                        canMoveDown = index >= 0 && index < siblings.lastIndex,
                        onOpen = { dismiss(); onOpenTimeline(open.channel.id, null) },
                        onCreateSubChannel = { sheet = ChannelSheet.CreateItem(open.channel, ChannelKind.Note) },
                        onCreateFolder = { sheet = ChannelSheet.CreateItem(open.channel, ChannelKind.Folder) },
                        onRename = { sheet = ChannelSheet.Rename(open.channel) },
                        onMove = { sheet = ChannelSheet.Move(open.channel) },
                        onMoveUp = {
                            viewModel.reorderSiblings(swap(siblings.map { it.id }, index, index - 1))
                            dismiss()
                        },
                        onMoveDown = {
                            viewModel.reorderSiblings(swap(siblings.map { it.id }, index, index + 1))
                            dismiss()
                        },
                        onDelete = {
                            deleteStats = null
                            val confirmation = ChannelSheet.Delete(open.channel)
                            sheet = confirmation
                            viewModel.loadBranchStats(open.channel.id) {
                                if (sheet === confirmation) deleteStats = it
                            }
                        },
                    )
                }

                is ChannelSheet.Rename -> ChannelNameSheet(
                    title = if (open.channel.isFolder) "Rename folder" else "Rename channel",
                    confirmLabel = "Save name",
                    initialName = open.channel.name,
                    parentName = state.channelOf(open.channel.parentChannelId)?.name,
                    onConfirm = { name ->
                        viewModel.renameChannel(open.channel.id, name)
                        dismiss()
                    },
                )

                is ChannelSheet.Move -> MoveChannelSheet(
                    moving = open.channel,
                    onCancel = dismiss,
                    channels = state.channels,
                    onMoveTo = { target ->
                        viewModel.moveChannel(open.channel.id, target) { revealParent = target }
                        dismiss()
                    },
                )

                is ChannelSheet.Delete -> DeleteChannelSheet(
                    channel = open.channel,
                    stats = deleteStats,
                    onConfirm = {
                        deleteStats?.let { viewModel.deleteChannelBranch(open.channel.id, it) }
                        dismiss()
                    },
                    onCancel = dismiss,
                )
            }
        }
    }
}

/** Swaps two positions in a sibling order. Out-of-range moves are ignored. */
private fun swap(ids: List<Long>, from: Int, to: Int): List<Long> {
    if (from !in ids.indices || to !in ids.indices) return ids
    val mutable = ids.toMutableList()
    val moved = mutable.removeAt(from)
    mutable.add(to, moved)
    return mutable
}


