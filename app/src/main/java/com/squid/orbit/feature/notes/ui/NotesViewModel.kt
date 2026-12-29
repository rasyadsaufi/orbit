package com.squid.orbit.feature.notes.ui

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.data.AttachmentType
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.data.ChannelKind
import com.squid.orbit.feature.notes.data.NoteWithAttachments
import com.squid.orbit.feature.notes.data.NotesMediaStore
import com.squid.orbit.feature.notes.data.NotesRepository
import com.squid.orbit.feature.notes.data.PendingAttachment
import com.squid.orbit.feature.notes.domain.MoveCheck
import com.squid.orbit.feature.notes.domain.SearchResults
import com.squid.orbit.feature.notes.domain.VisibleChannel
import com.squid.orbit.feature.notes.domain.buildNoteHits
import com.squid.orbit.feature.notes.domain.channelPathLabel
import com.squid.orbit.feature.notes.domain.descendantIdsOf
import com.squid.orbit.feature.notes.domain.isSearchable
import com.squid.orbit.feature.notes.domain.searchChannels
import com.squid.orbit.feature.notes.domain.visibleChannels
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * The channel tree, the current selection, and everything hanging off it.
 *
 * Note that this state deliberately does **not** hold every note in the
 * database — only the channels, which are few, and the per-channel counts, which
 * are one aggregate query. The feed for the selected channel arrives on its own
 * flow, so opening a channel reads that channel.
 */
@Immutable
data class NotesState(
    val ready: Boolean = false,
    val channels: List<Channel> = emptyList(),
    val visible: List<VisibleChannel> = emptyList(),
    val noteCounts: Map<Long, Int> = emptyMap(),
    val selectedChannelId: Long? = null,
) {
    val hasChannels: Boolean get() = channels.any { !it.isFolder }

    val selectedChannel: Channel?
        get() = channels.firstOrNull { it.id == selectedChannelId }

    fun channelOf(id: Long?): Channel? = channels.firstOrNull { it.id == id }

    fun noteCountOf(id: Long): Int = noteCounts[id] ?: 0

    /** Notes in the channel plus everything under it — shown on a parent row. */
    fun branchNoteCountOf(id: Long): Int {
        val branch = descendantIdsOf(channels, id) + id
        return branch.sumOf { noteCountOf(it) }
    }

    fun pathLabelOf(id: Long?): String = channelPathLabel(channels, id)
}

/** Something that happened and is worth one line of feedback. */
@Immutable
data class NotesNotice(val message: String, val isError: Boolean = false)

class NotesViewModel(
    private val repo: NotesRepository,
    private val workspacePreferences: android.content.SharedPreferences? = null,
) : ViewModel() {
    private val _recentChannels = MutableStateFlow(
        workspacePreferences?.getString("recent_channels", "").orEmpty()
            .split(',').mapNotNull(String::toLongOrNull).distinct().take(3),
    )
    val recentChannels = _recentChannels.asStateFlow()

    fun recordOpenedChannel(id: Long) = saveRecentChannels(
        (listOf(id) + _recentChannels.value.filterNot { it == id }).take(3),
    )

    private fun saveRecentChannels(ids: List<Long>) {
        if (ids == _recentChannels.value) return
        _recentChannels.value = ids
        workspacePreferences?.edit()?.putString("recent_channels", ids.joinToString(","))?.apply()
    }


    private val _selectedChannelId = MutableStateFlow<Long?>(null)

    val state: StateFlow<NotesState> = combine(
        repo.channels,
        repo.noteCounts,
        _selectedChannelId,
    ) { channels, counts, selected ->
        val resolved = selected?.takeIf { id -> channels.any { it.id == id && !it.isFolder } }
        NotesState(
            ready = true,
            channels = channels,
            visible = visibleChannels(channels),
            noteCounts = counts.associate { it.channelId to it.noteCount },
            selectedChannelId = resolved,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = NotesState(),
    )

    /**
     * The feed for whichever channel is open.
     *
     * Rebuilt when the selection changes and never before. This is the one place
     * note bodies and attachment rows enter memory at all.
     */
    private val _feed = MutableStateFlow<List<NoteWithAttachments>>(emptyList())
    val feed: StateFlow<List<NoteWithAttachments>> = _feed.asStateFlow()

    private var feedJob: kotlinx.coroutines.Job? = null

    /**
     * How many marks each document in the open channel carries.
     *
     * Its own flow rather than a field on the attachment rows, because the count
     * lives in another table and changes for a different reason: drawing on a
     * PDF must update its badge without re-emitting the whole feed, and opening
     * a channel with no PDFs in it must cost nothing.
     */
    private val _documentMarks = MutableStateFlow<Map<Long, Int>>(emptyMap())
    val documentMarks: StateFlow<Map<Long, Int>> = _documentMarks.asStateFlow()

    private var marksJob: kotlinx.coroutines.Job? = null

    /** Files already copied in for the note being composed, not yet saved. */
    private val _pending = MutableStateFlow<Map<Long, List<PendingAttachment>>>(emptyMap())
    val pending: StateFlow<Map<Long, List<PendingAttachment>>> = _pending.asStateFlow()

    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing.asStateFlow()

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    private val _notice = MutableStateFlow<NotesNotice?>(null)
    val notice: StateFlow<NotesNotice?> = _notice.asStateFlow()

    private val _focusNoteId = MutableStateFlow<Long?>(null)
    val focusNoteId: StateFlow<Long?> = _focusNoteId.asStateFlow()

    private val _search = MutableStateFlow(SearchResults())
    val search: StateFlow<SearchResults> = _search.asStateFlow()

    init {
        // Keep the feed pointed at the current selection for the module's lifetime.
        viewModelScope.launch {
            state.collect { current ->
                if (current.ready) {
                    val valid = current.channels.mapTo(mutableSetOf()) { it.id }
                    saveRecentChannels(_recentChannels.value.filter { current.channelOf(it)?.isFolder == false })
                    val removed = _pending.value.filterKeys { it !in valid }
                    if (removed.isNotEmpty()) {
                        _pending.value -= removed.keys
                        repo.discardImported(removed.values.flatten())
                    }
                }
                val id = current.selectedChannelId
                if (id != watchingChannelId) watchChannel(id)
            }
        }
    }

    private var watchingChannelId: Long? = null

    private fun watchChannel(channelId: Long?) {
        watchingChannelId = channelId
        feedJob?.cancel()
        marksJob?.cancel()
        _feed.value = emptyList()
        _documentMarks.value = emptyMap()
        if (channelId == null) return
        feedJob = viewModelScope.launch {
            repo.feedFor(channelId).collect { _feed.value = it }
        }
        marksJob = viewModelScope.launch {
            repo.documentMarkCounts(channelId).collect { _documentMarks.value = it }
        }
    }

    fun selectChannel(channelId: Long) {
        if (_selectedChannelId.value == channelId) return
        _selectedChannelId.value = channelId
    }

    /**
     * Opens a specific note, from a search result.
     *
     * The channel changes and the note id is left in [focusNoteId] for the feed
     * to scroll to and briefly highlight. Held here rather than passed through
     * navigation so the feed can wait for the channel's rows to actually arrive
     * before trying to scroll to a row that is not loaded yet.
     */
    fun openNote(channelId: Long, noteId: Long) {
        _selectedChannelId.value = channelId
        _focusNoteId.value = noteId
    }

    fun clearFocusedNote() {
        _focusNoteId.value = null
    }

    fun dismissNotice() {
        _notice.value = null
    }

    // ------------------------------------------------------------- channels

    fun createChannel(
        name: String,
        parentChannelId: Long?,
        select: Boolean = true,
        kind: Int = ChannelKind.Note,
        onCreated: (Long) -> Unit = {},
    ) =
        viewModelScope.launch {
            val id = repo.createChannel(name, parentChannelId, kind)
            if (id == null) {
                _notice.value = NotesNotice("That channel could not be created.", isError = true)
                return@launch
            }
            // A new child is useless behind a collapsed parent.
            parentChannelId?.let { repo.setChannelExpanded(it, true) }
            if (select) _selectedChannelId.value = id
            state.first { it.channelOf(id) != null }
            onCreated(id)
        }

    fun renameChannel(channelId: Long, name: String) = viewModelScope.launch {
        if (!repo.renameChannel(channelId, name)) {
            _notice.value = NotesNotice("A channel needs a name.", isError = true)
        }
    }

    /**
     * Re-parents a channel, and says plainly when it will not.
     *
     * The verdict comes from the repository, which re-checks against the stored
     * rows — so this cannot be talked into an illegal move by a stale screen.
     */
    fun moveChannel(channelId: Long, newParentId: Long?, onMoved: () -> Unit = {}) = viewModelScope.launch {
        when (repo.moveChannel(channelId, newParentId)) {
            MoveCheck.Allowed -> {
                newParentId?.let { repo.setChannelExpanded(it, true) }
                onMoved()
            }

            MoveCheck.AlreadyThere -> Unit

            MoveCheck.IntoItself -> _notice.value =
                NotesNotice("A channel cannot be moved inside itself.", isError = true)

            MoveCheck.IntoOwnDescendant -> _notice.value = NotesNotice(
                "That would put the channel inside one of its own sub-channels, " +
                    "which would detach the whole branch.",
                isError = true,
            )

            MoveCheck.Incompatible -> _notice.value = NotesNotice("That item cannot hold children.", isError = true)

            MoveCheck.Missing -> _notice.value =
                NotesNotice("That channel no longer exists.", isError = true)
        }
    }

    fun toggleExpanded(channel: Channel) = viewModelScope.launch {
        repo.setChannelExpanded(channel.id, !channel.expanded)
    }

    fun reorderSiblings(orderedIds: List<Long>) =
        viewModelScope.launch { repo.reorderSiblings(orderedIds) }

    /** Reads what a delete would destroy, so the confirmation can state figures. */
    fun loadBranchStats(channelId: Long, onLoaded: (NotesRepository.BranchStats) -> Unit) =
        viewModelScope.launch { onLoaded(repo.branchStats(channelId)) }

    fun deleteChannelBranch(channelId: Long, reviewed: NotesRepository.BranchStats) = viewModelScope.launch {
        val removed = reviewed.channels
        val stats = repo.deleteChannelBranch(channelId, reviewed)
        if (stats.channelCount == 0) {
            _notice.value = NotesNotice("Contents changed. Review the folder or channel again before deleting.", isError = true)
            return@launch
        }
        workspacePreferences?.let { prefs ->
            val remaining = prefs.getStringSet("locked", emptySet()).orEmpty() - removed.map { it.toString() }.toSet()
            prefs.edit().putStringSet("locked", remaining).apply()
        }
        _notice.value = NotesNotice(
            buildString {
                append("Deleted ")
                append(if (stats.channelCount == 1) "the channel" else "${stats.channelCount} channels")
                if (stats.noteCount > 0) append(" and ${stats.noteCount} notes")
            },
        )
    }

    // ---------------------------------------------------------------- notes

    fun sendNote(channelId: Long, body: String, replyToNoteId: Long? = null, onSent: () -> Unit = {}) =
        viewModelScope.launch {
            if (_importing.value || _sending.value) return@launch
            val attachments = _pending.value[channelId].orEmpty()
            // The repository owns these copies from this point. A draft
            // dismissal or removal during the write must not delete them.
            _sending.value = true
            _pending.value = _pending.value - channelId
            try {
                val id = repo.addNote(channelId, body, attachments, replyToNoteId)
                if (id == null) {
                    _notice.value = NotesNotice("That note could not be saved.", isError = true)
                } else {
                    onSent()
                }
            } finally {
                _sending.value = false
            }
        }

    fun updateNote(noteId: Long, body: String, onSaved: () -> Unit = {}) =
        viewModelScope.launch {
            if (repo.updateNoteBody(noteId, body)) {
                onSaved()
            } else {
                _notice.value = NotesNotice(
                    "A note needs some text, or an attachment.",
                    isError = true,
                )
            }
        }

    /**
     * Ticks or unticks one checklist item in a posted note.
     *
     * Fire-and-forget on purpose: the feed is observing the database, so the box
     * redraws when the row lands. No optimistic local copy means no way for the
     * screen and the note to disagree about what is ticked.
     */
    fun toggleChecklistItem(noteId: Long, blockIndex: Int) =
        viewModelScope.launch { repo.toggleNoteChecklistItem(noteId, blockIndex) }

    fun deleteNote(noteId: Long) = viewModelScope.launch {
        repo.deleteNote(noteId)
        if (_focusNoteId.value == noteId) clearFocusedNote()
    }

    // ---------------------------------------------------------- bring lists

    /**
     * Everything a bring list can have done to it, by the same fire-and-forget
     * rule as the checkbox above: the feed is observing the database, so the
     * card redraws when the row lands and there is no optimistic copy to drift.
     */
    fun toggleBringItem(noteId: Long, blockIndex: Int) =
        viewModelScope.launch { repo.toggleBringItem(noteId, blockIndex) }

    fun addBringItem(noteId: Long, startIndex: Int, text: String) =
        viewModelScope.launch { repo.insertBringItem(noteId, startIndex, text) }

    fun editBringItem(noteId: Long, blockIndex: Int, text: String) =
        viewModelScope.launch { repo.setBringItemText(noteId, blockIndex, text) }

    fun deleteBringItem(noteId: Long, blockIndex: Int) =
        viewModelScope.launch { repo.removeBringItem(noteId, blockIndex) }

    fun moveBringItem(noteId: Long, blockIndex: Int, up: Boolean) =
        viewModelScope.launch { repo.shiftBringItem(noteId, blockIndex, up) }

    fun renameBringList(noteId: Long, startIndex: Int, title: String) =
        viewModelScope.launch { repo.setBringListTitle(noteId, startIndex, title) }

    fun resetBringList(noteId: Long, startIndex: Int) =
        viewModelScope.launch { repo.resetBringList(noteId, startIndex) }

    fun deleteBringList(noteId: Long, startIndex: Int) =
        viewModelScope.launch { repo.removeBringList(noteId, startIndex) }

    fun deleteAttachment(attachmentId: Long) =
        viewModelScope.launch { repo.deleteAttachment(attachmentId) }

    // ---------------------------------------------------------------- media

    /**
     * Copies picked files in, one at a time, and reports what failed.
     *
     * One bad file does not spoil the batch: the ones that copied are kept, the
     * one that did not produces a message and no row. That is the difference
     * between a note that is missing a picture and a note that does not exist.
     */
    fun attach(channelId: Long, uris: List<Uri>, type: AttachmentType) = viewModelScope.launch {
        if (uris.isEmpty() || _importing.value || _sending.value) return@launch
        _importing.value = true
        val added = mutableListOf<PendingAttachment>()
        var failures = 0
        var firstError: String? = null

        for (uri in uris) {
            when (val result = repo.importMedia(uri, type)) {
                is NotesMediaStore.ImportResult.Success ->
                    added += PendingAttachment(type, result.imported)

                is NotesMediaStore.ImportResult.Failure -> {
                    failures++
                    if (firstError == null) firstError = result.message
                }
            }
        }

        if (added.isNotEmpty()) {
            if (state.value.channelOf(channelId) == null) {
                repo.discardImported(added)
            } else {
                _pending.value += channelId to (_pending.value[channelId].orEmpty() + added)
            }
        }
        _importing.value = false

        if (failures > 0) {
            _notice.value = NotesNotice(
                if (failures == 1) {
                    firstError ?: "That file could not be added."
                } else {
                    "$failures files could not be added."
                },
                isError = true,
            )
        }
    }

    /** Removes one file from the composer and deletes the copy that was made. */
    fun removePending(channelId: Long, attachment: PendingAttachment) {
        val attachments = _pending.value[channelId].orEmpty()
        if (attachment !in attachments) return
        _pending.value += channelId to (attachments - attachment)
        repo.discardImported(listOf(attachment))
    }

    fun fileFor(attachment: Attachment): File? = repo.fileFor(attachment)

    fun previewFileFor(attachment: Attachment): File? = repo.previewFileFor(attachment)

    /**
     * The same thing for a file the composer is still holding.
     *
     * A separate name rather than an overload: the composer passes this as a
     * function reference, and a reference to an overloaded name cannot be
     * resolved against the expected type — which is exactly the error this
     * replaces.
     */
    fun pendingFileFor(pending: PendingAttachment): File? =
        repo.previewFileFor(pending.toAttachment(0L, 0L))

    /** One-shot read for a media viewer opened by id from the nav graph. */
    fun loadAttachments(noteId: Long, onLoaded: (List<Attachment>) -> Unit) =
        viewModelScope.launch { onLoaded(repo.attachmentsFor(noteId)) }

    fun loadAttachment(attachmentId: Long, onLoaded: (Attachment?) -> Unit) =
        viewModelScope.launch { onLoaded(repo.attachmentById(attachmentId)) }

    // --------------------------------------------------------------- search

    /**
     * Runs a search. Bodies are matched in SQL; channel names in memory.
     *
     * Named `runSearch` and not `search`: a function and the `search` state it
     * writes to cannot share a name without making every call site ambiguous to
     * read, and arguably to resolve.
     *
     * [scopeChannelId] narrows it to one channel **and everything under it**,
     * which is what "search in this channel" means when channels nest — the
     * alternative would ignore the sub-channels the user is looking at.
     */
    fun runSearch(query: String, scopeChannelId: Long? = null) = viewModelScope.launch {
        val trimmed = query.trim()
        if (!isSearchable(trimmed)) {
            _search.value = SearchResults(query = trimmed)
            return@launch
        }
        _search.value = SearchResults(query = trimmed, searching = true)

        val channels = state.value.channels
        val scope = scopeChannelId?.let { id -> (descendantIdsOf(channels, id) + id).toList() }
        val notes = if (scope == null) {
            repo.searchNotes(trimmed)
        } else {
            repo.searchNotesIn(scope, trimmed)
        }

        // Channel names and events are only searched globally; inside a channel
        // the question is "which note said this", not "which channel is called
        // this" — and an event may belong to no channel at all, so scoping it to
        // one would silently hide the very events that have no home.
        val global = scopeChannelId == null

        _search.value = SearchResults(
            query = trimmed,
            channels = if (global) searchChannels(channels.filterNot { it.isFolder }, trimmed) else emptyList(),
            notes = buildNoteHits(notes, channels, trimmed),
            events = if (global) repo.searchEvents(trimmed) else emptyList(),
            searching = false,
        )
    }

    fun clearSearch() {
        _search.value = SearchResults()
    }

    override fun onCleared() {
        // A draft that never became a note must not leave its files behind when
        // the module is closed.
        val dropped = _pending.value.values.flatten()
        if (dropped.isNotEmpty()) repo.discardImported(dropped)
        super.onCleared()
    }

    class Factory(
        private val repo: NotesRepository,
        private val workspacePreferences: android.content.SharedPreferences? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(NotesViewModel::class.java)) {
                "Unknown ViewModel: ${modelClass.name}"
            }
            return NotesViewModel(repo, workspacePreferences) as T
        }
    }
}

