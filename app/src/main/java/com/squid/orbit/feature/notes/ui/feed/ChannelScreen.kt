package com.squid.orbit.feature.notes.ui.feed

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import com.squid.orbit.feature.notes.ui.components.NotesInk
import com.squid.orbit.feature.notes.ui.components.notesActionFill
import com.squid.orbit.feature.notes.ui.share.NotesShareHost
import com.squid.orbit.feature.notes.ui.share.NotesShareSelection
import com.squid.orbit.feature.notes.ui.share.bringShareText
import com.squid.orbit.feature.notes.ui.share.noteShareText
import com.squid.orbit.feature.notes.ui.share.originalExport
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.Backpack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import com.squid.orbit.feature.notes.ui.WorkspaceAction
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.AttachmentType
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.data.NoteWithAttachments
import com.squid.orbit.feature.notes.domain.BringItem
import com.squid.orbit.feature.notes.domain.BringList
import com.squid.orbit.feature.notes.domain.BringTitleMaxLength
import com.squid.orbit.feature.notes.domain.appendBringList
import com.squid.orbit.feature.notes.domain.bringListAt
import com.squid.orbit.feature.notes.domain.bringListsIn
import com.squid.orbit.feature.notes.domain.deleteNoteMessage
import com.squid.orbit.feature.notes.domain.formatDayDivider
import com.squid.orbit.feature.notes.domain.localDateOf
import com.squid.orbit.feature.notes.domain.noteCountLabel
import com.squid.orbit.feature.notes.domain.renderBringList
import com.squid.orbit.feature.notes.ui.NotesViewModel
import com.squid.orbit.feature.notes.ui.components.NotesConfirmSheet
import com.squid.orbit.feature.notes.ui.components.NotesEmptyState
import com.squid.orbit.feature.notes.ui.components.NotesIconButton
import com.squid.orbit.feature.notes.domain.PdfLimits
import com.squid.orbit.feature.notes.ui.components.NotesOptionGroupLabel
import com.squid.orbit.feature.notes.ui.components.NotesOptionRow
import com.squid.orbit.feature.notes.ui.components.NotesSheetFrame
import com.squid.orbit.feature.notes.ui.components.NotesSheetHandle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The selected channel: its header, its notes, and the composer.
 *
 * ## Reading order
 *
 * Oldest at the top, newest at the bottom, composer underneath — the order a
 * transcript is read in, and the order that puts what you just wrote next to
 * where you wrote it. Opening a channel lands on the most recent note. New notes
 * scroll into view **only when you were already at the bottom**: if you have
 * scrolled up to read something from March, nothing yanks you away from it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelScreen(
    viewModel: NotesViewModel,
    channel: Channel,
    noteCount: Int,
    onOpenDrawer: (() -> Unit)?,
    onOpenSearch: () -> Unit,
    onChannelMenu: () -> Unit,
    onOpenAttachment: (noteId: Long, index: Int) -> Unit,
    /** Opens the PDF workspace for one document attachment. */
    onOpenDocument: (attachmentId: Long) -> Unit,
    onAskOrbit: () -> Unit,
    modifier: Modifier = Modifier,
    focusComposer: Boolean = false,
    initialWorkspaceAction: WorkspaceAction? = null,
    onComposerFocused: () -> Unit = {},
) {
    val colors = OrbitTheme.colors
    val context = LocalContext.current
    val observedFeed by viewModel.feed.collectAsState()
    val feed = remember(channel.id, observedFeed) {
        observedFeed.filter { it.note.channelId == channel.id }
    }
    val notesById = remember(feed) { feed.associateBy { it.id } }
    val pendingByChannel by viewModel.pending.collectAsState()
    val pending = pendingByChannel[channel.id].orEmpty()
    val importing by viewModel.importing.collectAsState()
    val sending by viewModel.sending.collectAsState()
    val documentMarks by viewModel.documentMarks.collectAsState()
    val focusNoteId by viewModel.focusNoteId.collectAsState()

    var draft by remember(channel.id) { mutableStateOf(TextFieldValue()) }
    var editingNoteId by remember(channel.id) { mutableLongStateOf(0L) }
    var replyToNoteId by remember(channel.id) { mutableStateOf<Long?>(null) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var menuNoteId by remember { mutableLongStateOf(0L) }
    var deleteNoteId by remember { mutableLongStateOf(0L) }
    var bringSheet by remember { mutableStateOf<BringSheet?>(null) }
    LaunchedEffect(initialWorkspaceAction) {
        when (initialWorkspaceAction) {
            WorkspaceAction.BringList -> bringSheet = BringSheet.Create
            WorkspaceAction.File -> showAttachSheet = true
            else -> return@LaunchedEffect
        }
        onComposerFocused()
    }
    val listState = rememberLazyListState()

    val canStartReply = editingNoteId == 0L && !sending
    val pickImages = rememberLauncherForActivityResult(
        // The system photo picker: no storage permission, and the app only ever
        // sees the items that were chosen.
        ActivityResultContracts.PickMultipleVisualMedia(MaxPickedItems),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) viewModel.attach(channel.id, uris, AttachmentType.IMAGE)
    }
    val pickVideos = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MaxPickedItems),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) viewModel.attach(channel.id, uris, AttachmentType.VIDEO)
    }

    /*
     * The system document picker, asked for PDFs only.
     *
     * `OpenDocument` rather than `GetContent`, because it returns a URI backed
     * by a real provider that can be opened for reading — which is what the copy
     * needs — and because it needs no storage permission of any kind. The MIME
     * filter is the picker's own, so the user sees documents and not their photo
     * library; the type is checked again on arrival, since a filter is a
     * suggestion to the provider rather than a guarantee.
     *
     * One at a time. A note can hold several PDFs, but they are picked one by
     * one: unlike photos, where choosing twelve at once is the normal case, a
     * document is chosen deliberately and multi-select mostly produces
     * accidents.
     */
    val pickPdf = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.attach(channel.id, listOf(uri), AttachmentType.PDF)
    }

    // Landing on the newest note when a channel opens.
    LaunchedEffect(channel.id, feed.isNotEmpty()) {
        if (feed.isNotEmpty() && focusNoteId == null) listState.scrollToItem(feed.lastIndex)
    }

    /*
     * Quotes and search results target the same list, including notes outside
     * the composed viewport. Wait for the target's row when switching channels.
     */
    val focusIndex = if (focusNoteId == null) -1 else feed.indexOfFirst { it.id == focusNoteId }
    LaunchedEffect(channel.id, focusNoteId, focusIndex) {
        if (focusIndex < 0) return@LaunchedEffect
        // A manual drag can cancel the animation. The highlight still expires.
        coroutineScope { launch { listState.animateScrollToItem(focusIndex) }.join() }
        delay(2_000L)
        viewModel.clearFocusedNote()
    }

    // Following new notes down, but only from the bottom.
    LaunchedEffect(feed.size) {
        if (feed.isEmpty() || focusNoteId != null) return@LaunchedEffect
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        if (lastVisible >= feed.lastIndex - 1) {
            listState.animateScrollToItem(feed.lastIndex)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        ChannelHeader(
            channel = channel,
            noteCount = noteCount,
            onOpenDrawer = onOpenDrawer,
            onOpenSearch = onOpenSearch,
            onAskOrbit = onAskOrbit,
            onMenu = onChannelMenu,
        )

        Box(modifier = Modifier.weight(1f)) {
            if (feed.isEmpty()) {
                NotesEmptyState(
                    icon = Icons.Rounded.Tag,
                    title = "#${channel.name}",
                    message = "This is the beginning of this channel. Write the first " +
                        "note below — it stays on this device.",
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 6.dp,
                        end = 6.dp,
                        top = 8.dp,
                        bottom = 16.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(items = feed, key = { _, item -> item.id }) { index, item ->
                        // The divider is drawn by the first note of each day
                        // rather than as its own list entry, so the index of a
                        // note is its index in the feed and scrolling stays exact.
                        val day = localDateOf(item.note.createdAt)
                        val previousDay = feed.getOrNull(index - 1)
                            ?.let { localDateOf(it.note.createdAt) }
                        if (previousDay != day) DayDivider(label = formatDayDivider(day))

                        val original = item.note.replyToNoteId?.let(notesById::get)
                        NoteRow(
                            item = item,
                            previewFileFor = viewModel::previewFileFor,
                            onOpenAttachment = { attachmentIndex ->
                                onOpenAttachment(item.id, attachmentIndex)
                            },
                            onOpenLink = { url -> openLink(context, url) },
                            onToggleCheck = { blockIndex ->
                                viewModel.toggleChecklistItem(item.id, blockIndex)
                            },
                            onBringAction = { action ->
                                when (action) {
                                    // The one action that writes straight through:
                                    // ticking is the whole point of the card, and
                                    // putting a sheet in front of it would be absurd.
                                    is BringCardAction.ToggleItem ->
                                        viewModel.toggleBringItem(item.id, action.blockIndex)

                                    is BringCardAction.AddItem ->
                                        bringSheet = BringSheet.AddItem(item.id, action.startIndex)

                                    is BringCardAction.ListMenu ->
                                        bringSheet = BringSheet.ListMenu(item.id, action.startIndex)

                                    is BringCardAction.ItemMenu ->
                                        bringSheet = BringSheet.ItemMenu(item.id, action.blockIndex)
                                }
                            },
                            onMenu = { menuNoteId = item.id },
                            onReply = if (canStartReply) ({ replyToNoteId = item.id }) else null,
                            replyOriginal = original,
                            onOpenReplyOriginal = original?.let { target ->
                                { viewModel.openNote(channel.id, target.id) }
                            },
                            highlighted = editingNoteId == item.id || focusNoteId == item.id,
                            onOpenDocument = onOpenDocument,
                            annotationCountFor = { id -> documentMarks[id] ?: 0 },
                        )
                    }
                }
            }
        }

        NoteComposer(
            value = draft,
            focusRequested = focusComposer,
            onFocused = onComposerFocused,
            onValueChange = { draft = it },
            pending = pending,
            pendingFileFor = viewModel::pendingFileFor,
            importing = importing,
            sending = sending,
            editing = editingNoteId != 0L,
            onAttachClick = { showAttachSheet = true },
            onRemovePending = { viewModel.removePending(channel.id, it) },
            onCancelEdit = {
                editingNoteId = 0L
                draft = TextFieldValue()
            },
            onSend = {
                val body = draft.text
                if (editingNoteId != 0L) {
                    val id = editingNoteId
                    viewModel.updateNote(id, body) {
                        editingNoteId = 0L
                        draft = TextFieldValue()
                    }
                } else {
                    val originalId = replyToNoteId
                    viewModel.sendNote(channel.id, body, originalId) {
                        draft = TextFieldValue()
                        if (replyToNoteId == originalId) replyToNoteId = null
                    }
                }
            },
            placeholder = "Write a note...",
            replyPreview = replyToNoteId?.let { id ->
                {
                    val original = notesById[id]
                    NoteQuote(
                        original = original,
                        onOpen = original?.let { { viewModel.openNote(channel.id, id) } },
                        onDismiss = { replyToNoteId = null },
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
                    )
                }
            },
        )
    }

    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { NotesSheetHandle() },
        ) {
            NotesSheetFrame(
                title = "Add to this note",
                supporting = "A file is copied into this app, so the note keeps " +
                    "working even if the original is moved or deleted.",
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    NotesOptionGroupLabel(text = "Lists")
                    NotesOptionRow(
                        icon = Icons.Rounded.Backpack,
                        label = "Bring list",
                        supporting = "Things to take with you, counted",
                        onClick = {
                            showAttachSheet = false
                            bringSheet = BringSheet.Create
                        },
                    )

                    NotesOptionGroupLabel(text = "Media")
                    NotesOptionRow(
                        icon = Icons.Rounded.Image,
                        label = "Add images",
                        onClick = {
                            showAttachSheet = false
                            pickImages.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                ),
                            )
                        },
                    )
                    NotesOptionRow(
                        icon = Icons.Rounded.Videocam,
                        label = "Add videos",
                        onClick = {
                            showAttachSheet = false
                            pickVideos.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.VideoOnly,
                                ),
                            )
                        },
                    )

                    /*
                     * Its own group rather than a third row under Media.
                     *
                     * A document is not media: it is not shown in the grid, it
                     * does not open in the viewer, and what you do with it —
                     * read it, write on it — has nothing in common with looking
                     * at a photo. Grouping it with images and videos would
                     * promise the behaviour of the two rows above it.
                     */
                    NotesOptionGroupLabel(text = "Documents")
                    NotesOptionRow(
                        icon = Icons.Rounded.PictureAsPdf,
                        label = "Add PDF",
                        supporting = "Read and annotate it inside Orbit",
                        onClick = {
                            showAttachSheet = false
                            pickPdf.launch(arrayOf(PdfLimits.MimeType))
                        },
                    )
                }
            }
        }
    }

    var shareSelection by remember { mutableStateOf<NotesShareSelection?>(null) }
    NotesShareHost(shareSelection) { shareSelection = null }

    val menuNote = feed.firstOrNull { it.id == menuNoteId }
    if (menuNote != null) {
        ModalBottomSheet(
            onDismissRequest = { menuNoteId = 0L },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { NotesSheetHandle() },
        ) {
            NotesSheetFrame(title = "Note") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    NotesOptionRow(
                        icon = Icons.Rounded.Share,
                        label = "Share",
                        onClick = {
                            shareSelection = NotesShareSelection(
                                "Share note",
                                noteShareText(menuNote.note.body),
                                menuNote.attachments.map { originalExport(it, viewModel.fileFor(it)) },
                            )
                            menuNoteId = 0L
                        },
                    )
                    if (canStartReply) {
                        NotesOptionRow(
                            icon = Icons.AutoMirrored.Rounded.Reply,
                            label = "Reply",
                            onClick = {
                                replyToNoteId = menuNote.id
                                menuNoteId = 0L
                            },
                        )
                    }
                    NotesOptionRow(
                        icon = Icons.Rounded.Edit,
                        label = "Edit",
                        onClick = {
                            replyToNoteId = null
                            editingNoteId = menuNote.id
                            // Caret at the end, so editing starts where the
                            // writing stopped rather than at character zero.
                            draft = TextFieldValue(
                                text = menuNote.note.body,
                                selection = TextRange(menuNote.note.body.length),
                            )
                            menuNoteId = 0L
                        },
                    )
                    NotesOptionRow(
                        icon = Icons.Rounded.AutoAwesome,
                        label = "Ask Orbit",
                        onClick = {
                            onAskOrbit()
                            menuNoteId = 0L
                        },
                    )
                    NotesOptionRow(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "Delete",
                        tint = colors.expense,
                        onClick = {
                            deleteNoteId = menuNote.id
                            menuNoteId = 0L
                        },
                    )
                }
            }
        }
    }

    BringSheetHost(
        sheet = bringSheet,
        onShare = { shareSelection = NotesShareSelection("Share bring list", bringShareText(it)) },
        feed = feed,
        onDismiss = { bringSheet = null },
        onOpen = { bringSheet = it },
        viewModel = viewModel,
        onCreateInDraft = { title, items ->
            /*
             * A list made while composing goes into the note being written. If
             * the composer is empty it is posted immediately. During a reply,
             * edit or media copy, keep the list in the draft for review.
             */
            val fence = renderBringList(title, items)
            if (editingNoteId != 0L || replyToNoteId != null || importing || sending || pending.isNotEmpty()) {
                draft = appendToDraft(draft, fence)
            } else if (draft.text.isBlank()) {
                viewModel.sendNote(channel.id, fence) { draft = TextFieldValue() }
            } else {
                val body = appendBringList(draft.text, title, items)
                viewModel.sendNote(channel.id, body) { draft = TextFieldValue() }
            }
        },
    )

    val doomed = feed.firstOrNull { it.id == deleteNoteId }
    if (doomed != null) {
        ModalBottomSheet(
            onDismissRequest = { deleteNoteId = 0L },
            sheetState = rememberModalBottomSheetState(),
            containerColor = colors.surfaceRaised,
            contentColor = colors.textPrimary,
            dragHandle = { NotesSheetHandle() },
        ) {
            NotesConfirmSheet(
                title = "Delete this note?",
                message = deleteNoteMessage(
                    attachments = doomed.attachments.size,
                    // Marks on this note's documents go with them, so the
                    // confirmation says so rather than letting a term's worth of
                    // annotation disappear behind the word "attachments".
                    marks = doomed.attachments
                        .filter { it.isPdf }
                        .sumOf { documentMarks[it.id] ?: 0 },
                ),
                confirmText = "Delete note",
                onConfirm = {
                    val id = doomed.id
                    deleteNoteId = 0L
                    if (editingNoteId == id) {
                        editingNoteId = 0L
                        draft = TextFieldValue()
                    }
                    viewModel.deleteNote(id)
                },
                onCancel = { deleteNoteId = 0L },
                cancelText = "Keep it",
            )
        }
    }
}

@Composable
private fun ChannelHeader(
    channel: Channel,
    noteCount: Int,
    onOpenDrawer: (() -> Unit)?,
    onAskOrbit: () -> Unit,
    onOpenSearch: () -> Unit,
    onMenu: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface.copy(alpha = 0.96f))
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenDrawer != null) {
                NotesIconButton(
                    icon = Icons.Rounded.Menu,
                    contentDescription = "Channels",
                    background = notesActionFill(),
                    tint = NotesInk,
                    onClick = onOpenDrawer,
                    size = 38,
                )
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                imageVector = Icons.Rounded.Tag,
                contentDescription = null,
                tint = colors.notes,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(noteCountLabel(noteCount), style = MaterialTheme.typography.bodySmall, color = timelineSecondary())
            }
            NotesIconButton(
                icon = Icons.Rounded.AutoAwesome,
                contentDescription = "Ask Orbit",
                onClick = onAskOrbit,
                size = 38,
                tint = colors.notes,
            )
            Spacer(Modifier.width(4.dp))
            NotesIconButton(
                icon = Icons.Rounded.Search,
                contentDescription = "Search this channel",
                onClick = onOpenSearch,
                size = 38,
            )
            Spacer(Modifier.width(4.dp))
            NotesIconButton(
                icon = Icons.Rounded.MoreVert,
                contentDescription = "Channel options",
                onClick = onMenu,
                size = 38,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.hairline),
        )
    }
}

/** Which bring-list sheet is open, and what it is about. */
private sealed interface BringSheet {
    /** Making a new list, into whatever is being composed. */
    data object Create : BringSheet

    data class ListMenu(val noteId: Long, val startIndex: Int) : BringSheet
    data class Rename(val noteId: Long, val startIndex: Int) : BringSheet
    data class AddItem(val noteId: Long, val startIndex: Int) : BringSheet
    data class ItemMenu(val noteId: Long, val blockIndex: Int) : BringSheet
    data class EditItem(val noteId: Long, val blockIndex: Int) : BringSheet
    data class ConfirmDelete(val noteId: Long, val startIndex: Int) : BringSheet
}

/**
 * The one `ModalBottomSheet` every bring-list interaction goes through.
 *
 * ## Why they are re-read from the feed rather than carried
 *
 * A sheet holds *indices*, never a copy of the list. When it needs the list it
 * looks it up in the feed, which is the database's own current answer. If the
 * note changed since the sheet opened — edited elsewhere, or the list deleted —
 * the lookup comes back empty and the sheet closes rather than acting on
 * something that no longer exists. It is the same rule the domain functions
 * follow one layer down, and between the two a stale tap can only ever do
 * nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BringSheetHost(
    sheet: BringSheet?,
    onShare: (com.squid.orbit.feature.notes.domain.BringList) -> Unit,
    feed: List<NoteWithAttachments>,
    viewModel: NotesViewModel,
    onDismiss: () -> Unit,
    onOpen: (BringSheet) -> Unit,
    onCreateInDraft: (title: String, items: List<String>) -> Unit,
) {
    if (sheet == null) return
    val colors = OrbitTheme.colors

    fun bodyOf(noteId: Long): String? = feed.firstOrNull { it.id == noteId }?.note?.body
    fun listIn(noteId: Long, startIndex: Int): BringList? =
        bodyOf(noteId)?.let { bringListAt(it, startIndex) }

    fun itemIn(noteId: Long, blockIndex: Int): Pair<BringList, BringItem>? {
        val body = bodyOf(noteId) ?: return null
        val list = bringListsIn(body).firstOrNull { l ->
            l.items.any { it.blockIndex == blockIndex }
        } ?: return null
        return list to list.items.first { it.blockIndex == blockIndex }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceRaised,
        contentColor = colors.textPrimary,
        dragHandle = { NotesSheetHandle() },
    ) {
        when (sheet) {
            BringSheet.Create -> BringListCreateSheet(
                onCancel = onDismiss,
                onCreate = { title, items ->
                    onDismiss()
                    onCreateInDraft(title, items)
                },
            )

            is BringSheet.ListMenu -> {
                val list = listIn(sheet.noteId, sheet.startIndex)
                if (list == null) {
                    // The note moved on while the sheet was open. Leaving is the
                    // only honest answer, and it happens in an effect rather than
                    // in composition — writing state while composing is how a
                    // recomposition loop starts.
                    LaunchedEffect(Unit) { onDismiss() }
                } else {
                    BringListMenuSheet(
                        list = list,
                        onShare = { onDismiss(); onShare(list) },
                        onAddItem = {
                            onOpen(BringSheet.AddItem(sheet.noteId, sheet.startIndex))
                        },
                        onRename = {
                            onOpen(BringSheet.Rename(sheet.noteId, sheet.startIndex))
                        },
                        onReset = {
                            onDismiss()
                            viewModel.resetBringList(sheet.noteId, sheet.startIndex)
                        },
                        onDelete = {
                            onOpen(BringSheet.ConfirmDelete(sheet.noteId, sheet.startIndex))
                        },
                    )
                }
            }

            is BringSheet.Rename -> {
                val list = listIn(sheet.noteId, sheet.startIndex)
                if (list == null) {
                    // The note moved on while the sheet was open. Leaving is the
                    // only honest answer, and it happens in an effect rather than
                    // in composition — writing state while composing is how a
                    // recomposition loop starts.
                    LaunchedEffect(Unit) { onDismiss() }
                } else {
                    BringTextSheet(
                        heading = "Rename list",
                        confirmLabel = "Save name",
                        placeholder = "Interview essentials",
                        initial = list.title,
                        maxLength = BringTitleMaxLength,
                        onCancel = onDismiss,
                        onConfirm = { name ->
                            onDismiss()
                            viewModel.renameBringList(sheet.noteId, sheet.startIndex, name)
                        },
                    )
                }
            }

            is BringSheet.AddItem -> BringTextSheet(
                heading = "Add item",
                confirmLabel = "Add",
                placeholder = "Something to bring",
                supporting = listIn(sheet.noteId, sheet.startIndex)?.displayTitle,
                onCancel = onDismiss,
                onConfirm = { text ->
                    onDismiss()
                    viewModel.addBringItem(sheet.noteId, sheet.startIndex, text)
                },
            )

            is BringSheet.ItemMenu -> {
                val found = itemIn(sheet.noteId, sheet.blockIndex)
                if (found == null) {
                    LaunchedEffect(Unit) { onDismiss() }
                } else {
                    val (list, item) = found
                    val position = list.items.indexOfFirst { it.blockIndex == item.blockIndex }
                    BringItemMenuSheet(
                        item = item,
                        canMoveUp = position > 0,
                        canMoveDown = position >= 0 && position < list.items.lastIndex,
                        onEdit = {
                            onOpen(BringSheet.EditItem(sheet.noteId, sheet.blockIndex))
                        },
                        onMoveUp = {
                            onDismiss()
                            viewModel.moveBringItem(sheet.noteId, sheet.blockIndex, up = true)
                        },
                        onMoveDown = {
                            onDismiss()
                            viewModel.moveBringItem(sheet.noteId, sheet.blockIndex, up = false)
                        },
                        onDelete = {
                            onDismiss()
                            viewModel.deleteBringItem(sheet.noteId, sheet.blockIndex)
                        },
                    )
                }
            }

            is BringSheet.EditItem -> {
                val found = itemIn(sheet.noteId, sheet.blockIndex)
                if (found == null) {
                    LaunchedEffect(Unit) { onDismiss() }
                } else {
                    BringTextSheet(
                        heading = "Edit item",
                        confirmLabel = "Save",
                        placeholder = "Something to bring",
                        initial = found.second.text,
                        onCancel = onDismiss,
                        onConfirm = { text ->
                            onDismiss()
                            viewModel.editBringItem(sheet.noteId, sheet.blockIndex, text)
                        },
                    )
                }
            }

            is BringSheet.ConfirmDelete -> {
                val list = listIn(sheet.noteId, sheet.startIndex)
                NotesConfirmSheet(
                    title = "Delete this list?",
                    message = "“${list?.displayTitle ?: "This list"}” and its " +
                        "${list?.total ?: 0} items are removed from the note. If the note " +
                        "has nothing else in it, the note goes too. This cannot be undone.",
                    confirmText = "Delete list",
                    onConfirm = {
                        onDismiss()
                        viewModel.deleteBringList(sheet.noteId, sheet.startIndex)
                    },
                    onCancel = onDismiss,
                    cancelText = "Keep it",
                )
            }
        }
    }
}

/**
 * Puts a rendered list at the end of whatever is in the composer.
 *
 * Only used while editing an existing note, where the change has to wait for
 * Save rather than posting something new.
 */
private fun appendToDraft(draft: TextFieldValue, block: String): TextFieldValue {
    val existing = draft.text.trimEnd()
    val text = if (existing.isEmpty()) block else "$existing\n\n$block"
    return TextFieldValue(text = text, selection = TextRange(text.length))
}

/** Opens an address in whatever browser the device uses. Never rendered in-app. */
private fun openLink(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure { if (it !is ActivityNotFoundException) throw it }
}

/** Ten at a time is plenty for one note and keeps the import loop bounded. */
private const val MaxPickedItems = 10

