package com.squid.orbit.feature.notes.data

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.room.withTransaction
import com.squid.orbit.feature.notes.domain.PdfEdit
import com.squid.orbit.feature.notes.domain.normaliseNoteBody
import com.squid.orbit.feature.notes.domain.toggleChecklistAt
import com.squid.orbit.feature.notes.domain.MoveCheck
import com.squid.orbit.feature.notes.domain.branchIdsDeepestFirst
import com.squid.orbit.feature.notes.domain.canMove
import com.squid.orbit.feature.notes.domain.addBringItem
import com.squid.orbit.feature.notes.domain.appendBringList
import com.squid.orbit.feature.notes.domain.deleteBringItem
import com.squid.orbit.feature.notes.domain.deleteBringList
import com.squid.orbit.feature.notes.domain.editBringItem
import com.squid.orbit.feature.notes.domain.likePattern
import com.squid.orbit.feature.notes.domain.moveBringItem
import com.squid.orbit.feature.notes.domain.renameBringList
import com.squid.orbit.feature.notes.domain.resetBringChecks
import com.squid.orbit.feature.notes.domain.toggleBringItemAt
import com.squid.orbit.feature.notes.domain.normaliseChannelName
import com.squid.orbit.feature.notes.domain.sanitiseEventDetails
import com.squid.orbit.feature.notes.domain.sanitiseEventLocation
import com.squid.orbit.feature.notes.domain.sanitiseEventTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * The seam over [NotesDao], and the only place that owns both the database and
 * the files on disk.
 *
 * That pairing is the point. A note's row and its media are two halves of one
 * thing, and every operation that can separate them — deleting a note, deleting a
 * branch, failing an import — lives here so the two halves can be kept in step.
 * Nothing above this layer knows where a file is or when it is removed.
 *
 * ## Three invariants
 *
 * 1. **The hierarchy stays a tree.** [moveChannel] re-checks the rule against the
 *    rows inside its own transaction, not against whatever the screen was
 *    showing.
 * 2. **A branch is never half-deleted.** Rows go in one transaction; the files go
 *    afterwards, so a crash can only ever leave files behind — never rows
 *    pointing at files that are gone.
 * 3. **Only the app's own copies are ever deleted.** Every path goes through
 *    [NotesMediaStore], which refuses anything outside its own directory.
 */
class NotesRepository(
    private val db: NotesDatabase,
    private val appContext: Context,
) {

    private val dao: NotesDao = db.notesDao()

    /**
     * A scope for writes that must survive the screen that asked for them.
     *
     * ## The one problem it solves
     *
     * The PDF workspace batches in-place changes — a text box being dragged
     * produces a change per frame, and writing each one would be sixty writes a
     * second. Batching means there is always a moment where work is pending, and
     * the moment that matters most is the one where the user presses Back.
     *
     * A `viewModelScope.launch` at that point is cancelled before it runs: the
     * scope is torn down as part of leaving, so the flush that leaving triggers
     * writes nothing. That is the single worst way for this to fail, because it
     * only loses work when the user does the normal thing.
     *
     * So the repository — which is a singleton living as long as the process —
     * owns a scope that no screen can cancel. [SupervisorJob] so one failed
     * write cannot take the others with it, and `Dispatchers.IO` because every
     * use is a database write.
     *
     * Used only for finishing work already begun. Nothing starts a long task
     * here, and nothing here is observed, so there is no lifecycle for it to be
     * wrong about.
     */
    private val detachedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Runs a write on a scope the caller's lifecycle cannot cancel.
     *
     * Deliberately returns nothing. A caller that wanted the result would want
     * to wait for it, and waiting is exactly what the screen being torn down
     * cannot do.
     */
    fun saveDetached(block: suspend NotesRepository.() -> Unit) {
        detachedScope.launch { block() }
    }

    val channels: Flow<List<Channel>> = dao.observeChannels()
    val noteCounts: Flow<List<ChannelNoteCount>> = dao.observeNoteCounts()

    /**
     * The feed for one channel, notes and their files already stitched together.
     *
     * Scoped to the channel on purpose: opening `NAS` must not read `AGAMOB`'s
     * attachments, let alone the whole database's.
     */
    fun feedFor(channelId: Long): Flow<List<NoteWithAttachments>> = combine(
        dao.observeNotesIn(channelId),
        dao.observeAttachmentsIn(channelId),
    ) { notes, attachments ->
        val byNote = attachments.groupBy { it.noteId }
        notes.map { note -> NoteWithAttachments(note, byNote[note.id].orEmpty()) }
    }

    // ------------------------------------------------------------- channels

    suspend fun channelCount(): Int = dao.countChannels()

    /**
     * Creates a channel, at the end of its parent's children.
     *
     * The name is normalised but duplicates are allowed: two different branches
     * may each legitimately want a `notes` channel, and refusing that would make
     * the app argue with its owner about their own filing system.
     */
    suspend fun createChannel(name: String, parentChannelId: Long?, kind: Int = ChannelKind.Note): Long? =
        db.withTransaction {
            val clean = normaliseChannelName(name)
            if (clean.isEmpty() || kind !in ChannelKind.Legacy..ChannelKind.Note) return@withTransaction null
            if (parentChannelId != null && dao.channelById(parentChannelId)?.canContainChildren != true) {
                return@withTransaction null
            }
            val now = System.currentTimeMillis()
            dao.insertChannel(
                Channel(
                    name = clean,
                    parentChannelId = parentChannelId,
                    sortOrder = dao.maxSortOrderIn(parentChannelId) + 1,
                    expanded = kind != ChannelKind.Folder,
                    kind = kind,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }

    suspend fun renameChannel(channelId: Long, name: String): Boolean = db.withTransaction {
        val clean = normaliseChannelName(name)
        if (clean.isEmpty()) return@withTransaction false
        val stored = dao.channelById(channelId) ?: return@withTransaction false
        dao.updateChannel(stored.copy(name = clean, updatedAt = System.currentTimeMillis()))
        true
    }

    /**
     * Re-parents a channel, if that keeps the hierarchy a tree.
     *
     * The check runs **here**, against the rows read inside this transaction,
     * rather than trusting the screen's copy of the tree. A move picker built a
     * second ago from state that has since changed is exactly how an illegal move
     * would otherwise slip through.
     */
    suspend fun moveChannel(channelId: Long, newParentId: Long?): MoveCheck =
        db.withTransaction {
            val current = dao.allChannelsOnce()
            val verdict = canMove(current, channelId, newParentId)
            if (verdict !is MoveCheck.Allowed) return@withTransaction verdict

            val moving = current.first { it.id == channelId }
            dao.updateChannel(
                moving.copy(
                    parentChannelId = newParentId,
                    sortOrder = dao.maxSortOrderIn(newParentId) + 1,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            MoveCheck.Allowed
        }

    suspend fun setChannelExpanded(channelId: Long, expanded: Boolean) =
        dao.setChannelExpanded(channelId, expanded, System.currentTimeMillis())

    /**
     * Rewrites `sortOrder` densely across one set of siblings.
     *
     * Dense renumbering rather than patching single rows, so the order can never
     * drift into duplicates or gaps — and it is one `@Update`, so the tree never
     * renders half-moved.
     */
    suspend fun reorderSiblings(orderedIds: List<Long>) = db.withTransaction {
        val now = System.currentTimeMillis()
        val moved = orderedIds.distinct().mapIndexedNotNull { index, id ->
            dao.channelById(id)
                ?.takeIf { it.sortOrder != index }
                ?.copy(sortOrder = index, updatedAt = now)
        }
        if (moved.isNotEmpty()) dao.updateChannels(moved)
    }

    /** What deleting a branch would actually destroy. Shown before it happens. */
    @Immutable
    data class BranchStats(
        val channelCount: Int,
        val noteCount: Int,
        val attachmentCount: Int,
        val mediaBytes: Long,
        val pdfCount: Int = 0,
        val channels: Set<Long> = emptySet(),
        val noteIds: Set<Long> = emptySet(),
        val attachmentIds: Set<Long> = emptySet(),
    ) {
        val hasChildren: Boolean get() = channelCount > 1
        val isEmpty: Boolean get() = noteCount == 0 && channelCount == 1
    }

    suspend fun branchStats(channelId: Long): BranchStats {
        val all = dao.allChannelsOnce()
        val branch = branchIdsDeepestFirst(all, channelId)
        val notes = dao.notesInChannels(branch)
        val attachments = if (notes.isEmpty()) {
            emptyList()
        } else {
            dao.attachmentsForNotes(notes.map { it.id })
        }
        return BranchStats(
            channelCount = branch.size,
            channels = branch.toSet(),
            noteIds = notes.map { it.id }.toSet(),
            attachmentIds = attachments.map { it.id }.toSet(),
            noteCount = notes.size,
            attachmentCount = attachments.size,
            mediaBytes = attachments.sumOf { it.sizeBytes },
            pdfCount = attachments.count { it.isPdf },
        )
    }

    /**
     * Deletes a channel and everything beneath it.
     *
     * Only ever reached from an explicit confirmation that has been shown the
     * figures from [branchStats]. Rows go first, in one transaction, deepest
     * channel first so no surviving row ever points at a missing parent; the
     * files are removed after the transaction commits.
     *
     * The order matters for the failure case. If the process dies between the two
     * steps the result is orphaned files — recoverable, and findable with
     * `NotesMediaStore.orphanedFiles`. The other order would leave rows pointing
     * at media that no longer exists, which looks like corruption to the user.
     */
    suspend fun deleteChannelBranch(channelId: Long, reviewed: BranchStats): BranchStats {
        val result = db.withTransaction {
            val all = dao.allChannelsOnce()
            if (all.none { it.id == channelId }) return@withTransaction null
            val branch = branchIdsDeepestFirst(all, channelId)
            val noteIds = dao.notesInChannels(branch).map { it.id }
            val attachments = if (noteIds.isEmpty()) emptyList() else dao.attachmentsForNotes(noteIds)
            if (reviewed.channels != branch.toSet() || reviewed.noteIds != noteIds.toSet() ||
                reviewed.attachmentIds != attachments.map { it.id }.toSet() ||
                reviewed.mediaBytes != attachments.sumOf { it.sizeBytes }) return@withTransaction null
            if (noteIds.isNotEmpty()) {
                dao.deleteAttachmentsForNotes(noteIds)
                dao.deleteNotesInChannels(branch)
            }
            // Events survive removal of their filing channel.
            dao.detachEventsFromChannels(branch, System.currentTimeMillis())
            val byId = all.associateBy { it.id }
            dao.deleteChannels(branch.mapNotNull(byId::get))
            BranchStats(
                channelCount = branch.size,
                noteCount = noteIds.size,
                attachmentCount = attachments.size,
                mediaBytes = attachments.sumOf { it.sizeBytes },
                pdfCount = attachments.count { it.isPdf },
            ) to attachments
        } ?: return BranchStats(0, 0, 0, 0)

        NotesMediaStore.delete(appContext, result.second)
        return result.first
    }

    // ---------------------------------------------------------------- notes

    /**
     * Writes a note and its already-imported files.
     *
     * The files are copied in **before** this is called, so the composer can show
     * previews and so a failed copy never produces an attachment row at all. If
     * the row write then fails, the copies made for this note are removed here —
     * that is the only way they could be left behind, and it is covered.
     */
    suspend fun addNote(
        channelId: Long,
        body: String,
        pending: List<PendingAttachment> = emptyList(),
        replyToNoteId: Long? = null,
    ): Long? {
        if (body.isBlank() && pending.isEmpty()) return null
        return try {
            db.withTransaction {
                require(dao.channelById(channelId)?.isFolder == false)
                // A deleted original is allowed; a note in another channel is not.
                val original = replyToNoteId?.let { dao.noteById(it) }
                require(original == null || original.channelId == channelId)
                val now = System.currentTimeMillis()
                val noteId = dao.insertNote(
                    Note(
                        channelId = channelId,
                        body = normaliseNoteBody(body.trim()),
                        createdAt = now,
                        updatedAt = now,
                        replyToNoteId = replyToNoteId,
                    ),
                )
                if (pending.isNotEmpty()) {
                    dao.insertAttachments(pending.map { it.toAttachment(noteId, now) })
                }
                noteId
            }
        } catch (error: Exception) {
            NotesMediaStore.delete(appContext, pending.map { it.toAttachment(0L, 0L) })
            null
        }
    }

    /**
     * Saves an edit in place.
     *
     * The id comes from the stored row, so saving can only ever update — it can
     * never leave a near-duplicate beside the original. `createdAt` is preserved,
     * which is what makes `isEdited` mean something.
     */
    /**
     * Ticks or unticks one checklist item.
     *
     * Deliberately **not** [updateNoteBody]: that stamps `updatedAt`, which is
     * what makes a note say "· edited". Ticking a box off a shopping list is not
     * editing the note, and every tap marking it edited would make the marker
     * meaningless within a day. The body changes; the timestamps do not.
     *
     * Returns false when the index is not a checklist line — a tap that arrived
     * after the note was edited out from under it changes nothing.
     */
    suspend fun toggleNoteChecklistItem(noteId: Long, blockIndex: Int): Boolean =
        rewriteBody(noteId, stamp = false) { toggleChecklistAt(it, blockIndex) }

    // ---------------------------------------------------------- bring lists

    /**
     * Ticking a packing item.
     *
     * Deliberately the same unstamped rewrite as a checklist tick — see
     * [rewriteBody] — because packing your bag is not editing your note.
     */
    suspend fun toggleBringItem(noteId: Long, blockIndex: Int): Boolean =
        rewriteBody(noteId, stamp = false) { toggleBringItemAt(it, blockIndex) }

    /** Unticks a whole list. State, not content, so it does not stamp either. */
    suspend fun resetBringList(noteId: Long, startIndex: Int): Boolean =
        rewriteBody(noteId, stamp = false) { resetBringChecks(it, startIndex) }

    suspend fun addBringList(noteId: Long, title: String, items: List<String>): Boolean =
        rewriteBody(noteId) { appendBringList(it, title, items) }

    suspend fun insertBringItem(noteId: Long, startIndex: Int, text: String): Boolean =
        rewriteBody(noteId) { addBringItem(it, startIndex, text) }

    suspend fun setBringItemText(noteId: Long, blockIndex: Int, text: String): Boolean =
        rewriteBody(noteId) { editBringItem(it, blockIndex, text) }

    suspend fun removeBringItem(noteId: Long, blockIndex: Int): Boolean =
        rewriteBody(noteId) { deleteBringItem(it, blockIndex) }

    suspend fun shiftBringItem(noteId: Long, blockIndex: Int, up: Boolean): Boolean =
        rewriteBody(noteId) { moveBringItem(it, blockIndex, up) }

    suspend fun setBringListTitle(noteId: Long, startIndex: Int, title: String): Boolean =
        rewriteBody(noteId) { renameBringList(it, startIndex, title) }

    /**
     * Removes a list, and the note with it when that is all the note was.
     *
     * A note whose only content was one packing list has nothing left to be once
     * the list is gone — leaving an empty row in the feed would be the app
     * disagreeing with the user about what they just deleted. A note that also
     * has text or photos keeps both.
     */
    suspend fun removeBringList(noteId: Long, startIndex: Int): Boolean {
        val note = dao.noteById(noteId) ?: return false
        val updated = deleteBringList(note.body, startIndex)
        if (updated == note.body) return false
        if (updated.isBlank() && dao.attachmentsFor(noteId).isEmpty()) {
            deleteNote(noteId)
            return true
        }
        return db.withTransaction {
            dao.updateNote(note.copy(body = updated, updatedAt = System.currentTimeMillis()))
            true
        }
    }

    /**
     * One note's body, rewritten by [change], in a transaction.
     *
     * [stamp] is the difference between "I changed this note" and "I changed my
     * mind about a box in it". Ticking must not stamp, or every note with a
     * checklist in it says "· edited" within a day and the marker stops meaning
     * anything. A rewrite that produces the same text writes nothing at all.
     */
    private suspend fun rewriteBody(
        noteId: Long,
        stamp: Boolean = true,
        change: (String) -> String,
    ): Boolean = db.withTransaction {
        val stored = dao.noteById(noteId) ?: return@withTransaction false
        val updated = change(stored.body)
        if (updated == stored.body) return@withTransaction false
        dao.updateNote(
            if (stamp) {
                stored.copy(body = updated, updatedAt = System.currentTimeMillis())
            } else {
                stored.copy(body = updated)
            },
        )
        true
    }

    suspend fun updateNoteBody(noteId: Long, body: String): Boolean = db.withTransaction {
        val stored = dao.noteById(noteId) ?: return@withTransaction false
        // Normalised on the way in: `1. 3. 7.` becomes `1. 2. 3.`, so an edit
        // that deleted a middle item leaves the list correctly numbered.
        val trimmed = normaliseNoteBody(body.trim())
        val attachments = dao.attachmentsFor(noteId)
        if (trimmed.isEmpty() && attachments.isEmpty()) return@withTransaction false
        if (trimmed == stored.body) return@withTransaction true
        dao.updateNote(
            stored.copy(body = trimmed, updatedAt = System.currentTimeMillis()),
        )
        true
    }

    /** Removes a note, its attachment rows, and the app's copies of its files. */
    suspend fun deleteNote(noteId: Long) {
        val note = dao.noteById(noteId) ?: return
        val attachments = dao.attachmentsFor(noteId)
        // Collected before the rows go: afterwards there is no way to know which
        // files belonged to which document's annotations.
        val documentIds = attachments.filter { it.isPdf }.map { it.id }
        val annotationAssets = if (documentIds.isEmpty()) {
            emptyList()
        } else {
            dao.annotationAssetPaths(documentIds)
        }

        db.withTransaction {
            if (documentIds.isNotEmpty()) {
                dao.deleteAnnotationsForAttachments(documentIds)
                dao.deleteDocStateForAttachments(documentIds)
            }
            if (attachments.isNotEmpty()) dao.deleteAttachmentsForNotes(listOf(noteId))
            dao.deleteNote(note)
        }
        NotesMediaStore.delete(appContext, attachments)
        NotesMediaStore.deletePaths(appContext, annotationAssets)
    }

    /**
     * Removes one file from a note.
     *
     * If it was the note's last attachment and the note has no text, the note
     * itself goes too — an empty row with nothing in it is not something the user
     * asked to keep.
     *
     * ## A PDF takes its annotations and their images with it
     *
     * All three in one transaction, then the files. There is no foreign key
     * doing this — see `NotesMigrations` — because a cascade can delete rows and
     * cannot delete a file, and a half-done job here means either annotations
     * belonging to a document that no longer exists or megabytes of images that
     * nothing references sitting in app storage and in every future backup.
     *
     * The asset paths are read *before* the rows are deleted, which is the only
     * order that works: the rows are the only record of which files were theirs.
     *
     * ## Another note's media is never touched
     *
     * Files here are not shared or deduplicated — [NotesMediaStore.import] gives
     * every copy a fresh UUID name, so two notes attaching the same photo hold
     * two independent files. That makes this delete safe by construction: a path
     * reached from this attachment's rows cannot be a path any other row holds.
     * The dedupe this storage layer deliberately does not do is the reason it
     * needs no reference counting.
     */
    suspend fun deleteAttachment(attachmentId: Long) {
        val attachment = dao.attachmentById(attachmentId) ?: return
        val annotationAssets = if (attachment.isPdf) {
            dao.annotationAssetPaths(listOf(attachment.id))
        } else {
            emptyList()
        }

        db.withTransaction {
            if (attachment.isPdf) {
                dao.deleteAnnotationsForAttachments(listOf(attachment.id))
                dao.deleteDocStateForAttachments(listOf(attachment.id))
            }
            dao.deleteAttachment(attachment)
        }
        NotesMediaStore.delete(appContext, attachment)
        NotesMediaStore.deletePaths(appContext, annotationAssets)

        val note = dao.noteById(attachment.noteId) ?: return
        if (note.body.isBlank() && dao.attachmentsFor(note.id).isEmpty()) {
            db.withTransaction { dao.deleteNote(note) }
        }
    }

    suspend fun attachmentsFor(noteId: Long): List<Attachment> = dao.attachmentsFor(noteId)

    internal suspend fun ownerChannel(noteId: Long): Long? = dao.noteById(noteId)?.channelId

    suspend fun attachmentById(attachmentId: Long): Attachment? =
        dao.attachmentById(attachmentId)

    /**
     * How many marks a document carries.
     *
     * Asked before a PDF is deleted, so the confirmation can say what is about
     * to be lost. "Delete this PDF?" and "Delete this PDF and 34 annotations?"
     * are different questions, and only one of them is honest when there is ink
     * on it.
     */
    suspend fun annotationCount(attachmentId: Long): Int = dao.annotationCount(attachmentId)

    // ------------------------------------------------------- pdf annotations

    /**
     * Every mark in one document.
     *
     * The workspace's single source of truth. It collects this and keeps the
     * list in memory, applying edits optimistically so a stroke appears under
     * the pen rather than after a round trip through Room — and the Flow then
     * confirms it. That is why [addAnnotation] returns the stored row: the
     * in-memory copy needs the real id the moment the insert completes, or the
     * next undo has nothing to address.
     */
    fun annotations(attachmentId: Long): Flow<List<PdfAnnotation>> =
        dao.observeAnnotations(attachmentId)

    /** Mark counts for every document in one channel, for the feed's badges. */
    fun documentMarkCounts(channelId: Long): Flow<Map<Long, Int>> =
        dao.observeDocumentMarkCounts(channelId)
            .map { rows -> rows.associate { it.attachmentId to it.marks } }

    suspend fun annotationsFor(attachmentId: Long): List<PdfAnnotation> =
        dao.annotationsFor(attachmentId)

    /** Stores one mark and returns it with its real id. */
    suspend fun addAnnotation(annotation: PdfAnnotation): PdfAnnotation {
        val id = dao.insertAnnotation(annotation)
        return annotation.copy(id = id)
    }

    /**
     * Stores several marks as one transaction, returning them with their ids.
     *
     * What a partial erase produces: one stroke becomes several, and either all
     * the pieces exist or none do. A half-applied split would leave the document
     * showing a stroke with a gap that the undo stack could not close.
     */
    suspend fun addAnnotations(annotations: List<PdfAnnotation>): List<PdfAnnotation> {
        if (annotations.isEmpty()) return emptyList()
        val ids = db.withTransaction { dao.insertAnnotations(annotations) }
        return annotations.mapIndexed { index, annotation ->
            annotation.copy(id = ids.getOrNull(index) ?: annotation.id)
        }
    }

    suspend fun updateAnnotations(annotations: List<PdfAnnotation>) {
        if (annotations.isEmpty()) return
        db.withTransaction { dao.updateAnnotations(annotations) }
    }

    /**
     * Deletes marks, and the images any of them owned.
     *
     * An inserted image removed by the eraser takes its file: nothing else can
     * reference it, so leaving the file behind would be a leak that only a
     * reinstall clears.
     */
    suspend fun deleteAnnotations(annotations: List<PdfAnnotation>) {
        if (annotations.isEmpty()) return
        val assets = annotations.mapNotNull { it.imagePath?.takeIf { path -> path.isNotBlank() } }
        db.withTransaction { dao.deleteAnnotationsByIds(annotations.map { it.id }) }
        NotesMediaStore.deletePaths(appContext, assets)
    }

    /**
     * Applies one edit: the inserts, updates and deletes it names.
     *
     * The repository counterpart of `PdfEdit`. Inserts come back with their real
     * ids, because an undo of an insert has to be able to name the row — which
     * is why this returns them rather than being fire-and-forget.
     *
     * Deliberately *not* one transaction across all three. An edit is already
     * the unit the user perceives, each of the three calls is itself atomic, and
     * wrapping them would mean holding a write transaction across the whole of
     * an undo for no property worth having: the failure this could protect
     * against — an insert succeeding while a delete fails — leaves a document
     * with one mark too many, which the user can see and erase, rather than
     * silently losing one.
     */
    suspend fun applyEdit(edit: PdfEdit): List<PdfAnnotation> {
        val stored = addAnnotations(edit.inserted)
        updateAnnotations(edit.updated)
        deleteAnnotations(edit.deleted)
        return stored
    }

    // ------------------------------------------------------- pdf doc state

    suspend fun docState(attachmentId: Long): PdfDocState? = dao.docState(attachmentId)

    suspend fun saveDocState(state: PdfDocState) {
        dao.upsertDocState(state.copy(updatedAt = System.currentTimeMillis()))
    }

    /**
     * The PDF editor's preferences, or null on a device that has never changed
     * one.
     *
     * Null rather than a filled-in default row, because the defaults belong to
     * `PdfToolState` and having them in a second place is how the two drift
     * apart. No row means "use the domain's defaults", which is also exactly
     * what every install did before this table existed.
     */
    suspend fun pdfToolSettings(): PdfToolSettings? = dao.toolSettings()

    /** Writes the editor's preferences. One row; a later write replaces it. */
    suspend fun savePdfToolSettings(settings: PdfToolSettings) {
        dao.upsertToolSettings(settings.copy(id = PdfToolSettings.RowId))
    }

    // --------------------------------------------------------------- events

    /**
     * Every event, as rows.
     *
     * Unsorted beyond what SQL cheaply provides, and unclassified: which section
     * an event belongs in depends on the current time, and a Flow that decided
     * that at emission would hand the screen an answer that was true when the
     * database last changed rather than now. `domain/EventSchedule.kt` does the
     * grouping, against a clock the screen owns.
     */
    val events: Flow<List<Event>> = dao.observeEvents()

    fun eventsIn(channelId: Long): Flow<List<Event>> = dao.observeEventsIn(channelId)

    suspend fun eventById(eventId: Long): Event? = dao.eventById(eventId)

    /**
     * Creates an event. Returns its id, or null if the title was empty.
     *
     * A title is the only requirement — a date is supplied by the caller and a
     * time, place, note and channel are all optional — because an event with
     * nothing but a name and a day is a perfectly good event, and demanding more
     * would make the quick capture that this feature is for take longer than
     * writing it on a hand.
     */
    suspend fun createEvent(
        title: String,
        eventDate: Long,
        eventTime: Int? = null,
        location: String? = null,
        details: String? = null,
        channelId: Long? = null,
    ): Long? = db.withTransaction {
        val cleanTitle = sanitiseEventTitle(title)
        if (cleanTitle.isEmpty()) return@withTransaction null
        val now = System.currentTimeMillis()
        dao.insertEvent(
            Event(
                title = cleanTitle,
                eventDate = eventDate,
                eventTime = eventTime?.coerceIn(0, MinutesPerDay - 1),
                location = cleanOptional(location, ::sanitiseEventLocation),
                details = cleanOptional(details, ::sanitiseEventDetails),
                channelId = channelId?.takeIf { dao.channelById(it)?.isFolder == false },
                completed = false,
                completedAt = null,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    /**
     * Saves an edit in place.
     *
     * Completion is deliberately not editable here. It has its own call, because
     * "save my changes" and "I attended this" are different intentions and a
     * form that could silently do the second while doing the first is how a
     * record of what you actually did stops being trustworthy.
     */
    suspend fun updateEvent(
        eventId: Long,
        title: String,
        eventDate: Long,
        eventTime: Int? = null,
        location: String? = null,
        details: String? = null,
        channelId: Long? = null,
    ): Boolean = db.withTransaction {
        val stored = dao.eventById(eventId) ?: return@withTransaction false
        val cleanTitle = sanitiseEventTitle(title)
        if (cleanTitle.isEmpty()) return@withTransaction false
        dao.updateEvent(
            stored.copy(
                title = cleanTitle,
                eventDate = eventDate,
                eventTime = eventTime?.coerceIn(0, MinutesPerDay - 1),
                location = cleanOptional(location, ::sanitiseEventLocation),
                details = cleanOptional(details, ::sanitiseEventDetails),
                channelId = channelId?.takeIf { dao.channelById(it)?.isFolder == false },
                updatedAt = System.currentTimeMillis(),
            ),
        )
        true
    }

    /**
     * Ticks or unticks an event, keeping [Event.completedAt] honest.
     *
     * The pair is set together and cleared together, here, so no caller can
     * produce a row that claims to be completed with no record of when — or a
     * reopened event still carrying the timestamp from the last time it was
     * ticked, which would sort it into the middle of the Completed list the
     * moment it was ticked again.
     */
    suspend fun setEventCompleted(eventId: Long, completed: Boolean): Boolean =
        db.withTransaction {
            val stored = dao.eventById(eventId) ?: return@withTransaction false
            if (stored.completed == completed) return@withTransaction true
            val now = System.currentTimeMillis()
            dao.updateEvent(
                stored.copy(
                    completed = completed,
                    completedAt = if (completed) now else null,
                    updatedAt = now,
                ),
            )
            true
        }

    suspend fun deleteEvent(eventId: Long): Boolean = db.withTransaction {
        val stored = dao.eventById(eventId) ?: return@withTransaction false
        dao.deleteEvent(stored)
        true
    }

    /** How many events a branch's channels hold. Shown before deleting one. */
    suspend fun eventCountIn(channelId: Long): Int {
        val branch = branchIdsDeepestFirst(dao.allChannelsOnce(), channelId)
        return if (branch.isEmpty()) 0 else dao.countEventsInChannels(branch)
    }

    suspend fun searchEvents(query: String, limit: Int = 200): List<Event> =
        dao.searchEvents(likePattern(query), limit)

    // ---------------------------------------------------------------- media

    /**
     * Copies a picked file into app storage.
     *
     * Routed through the repository rather than called from the ViewModel so the
     * application context stays in exactly one place, and so nothing above this
     * layer ever needs to know where the files live.
     */
    suspend fun importMedia(
        uri: android.net.Uri,
        type: AttachmentType,
    ): NotesMediaStore.ImportResult = NotesMediaStore.import(appContext, uri, type)

    /**
     * Throws away files that were imported for a note that was never sent.
     *
     * The composer's attachments are real files the moment they are picked — that
     * is what makes the preview possible — so abandoning the composer has to
     * clean them up, or every discarded draft leaks a copy of a video.
     */
    fun discardImported(pending: List<PendingAttachment>) {
        NotesMediaStore.delete(appContext, pending.map { it.toAttachment(0L, 0L) })
    }

    fun fileFor(attachment: Attachment): java.io.File? =
        NotesMediaStore.fileFor(appContext, attachment)

    /** The video's poster frame, or the image itself — whichever a list should draw. */
    fun previewFileFor(attachment: Attachment): java.io.File? = when {
        attachment.isVideo && attachment.thumbnailPath.isNotEmpty() ->
            NotesMediaStore.thumbnailFor(appContext, attachment)

        else -> NotesMediaStore.fileFor(appContext, attachment)
    }

    // --------------------------------------------------------------- search

    suspend fun searchNotes(query: String, limit: Int = 200): List<Note> =
        dao.searchNotes(likePattern(query), limit)

    suspend fun searchNotesIn(channelIds: List<Long>, query: String, limit: Int = 200): List<Note> =
        if (channelIds.isEmpty()) {
            emptyList()
        } else {
            dao.searchNotesIn(channelIds, likePattern(query), limit)
        }

    /**
     * Files in the media directory that nothing references.
     *
     * Never called on a timer and never called automatically — deleting files as
     * a background tidy-up is how a bug becomes data loss. It exists so the
     * question "is anything leaking" has an answer.
     */
    suspend fun findOrphanedMedia(): List<String> {
        // Both tables that own files. Annotation images live under `pdf_assets`
        // and are referenced from `pdf_annotations`, not from `attachments`, so
        // asking only the attachments table would report every image a user ever
        // placed on a PDF page as an orphan.
        val referenced = (dao.allAttachmentPaths() + dao.allAnnotationAssetPaths()).toSet()
        return NotesMediaStore.orphanedFiles(appContext, referenced).map { it.name }
    }

    /**
     * Runs an optional field through its cleaner, and turns "nothing left" back
     * into null rather than into an empty string.
     *
     * The distinction matters downstream: `null` means the user gave no
     * location, `""` would mean they gave one and it was blank, and the card
     * would reserve a line for it.
     */
    private fun cleanOptional(raw: String?, clean: (String) -> String): String? =
        raw?.let(clean)?.takeIf { it.isNotEmpty() }

    private companion object {
        const val MinutesPerDay = 24 * 60
    }
}

/**
 * A file that has already been copied into app storage but does not yet belong
 * to a note.
 *
 * This is what the composer holds between "picked" and "sent". It exists as its
 * own type so the difference is impossible to miss: a [PendingAttachment] has a
 * real file behind it, and dropping it without saving means deleting that file.
 */
@Immutable
data class PendingAttachment(
    val type: AttachmentType,
    val imported: NotesMediaStore.Imported,
) {
    val displayName: String get() = imported.displayName
    val sizeBytes: Long get() = imported.sizeBytes

    fun toAttachment(noteId: Long, createdAt: Long): Attachment = Attachment(
        noteId = noteId,
        type = type,
        relativePath = imported.relativePath,
        thumbnailPath = imported.thumbnailPath,
        displayName = imported.displayName,
        mimeType = imported.mimeType,
        sizeBytes = imported.sizeBytes,
        width = imported.width,
        height = imported.height,
        durationMs = imported.durationMs,
        pageCount = imported.pageCount,
        createdAt = if (createdAt > 0L) createdAt else System.currentTimeMillis(),
    )
}
