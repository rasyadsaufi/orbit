package com.squid.orbit.feature.notes.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.TypeConverter
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Stored as the enum name, never the ordinal — see `GymDao` for the reasoning. */
class NotesConverters {

    @TypeConverter
    fun attachmentTypeToString(value: AttachmentType): String = value.name

    @TypeConverter
    fun stringToAttachmentType(value: String): AttachmentType =
        runCatching { AttachmentType.valueOf(value) }.getOrDefault(AttachmentType.IMAGE)

    @TypeConverter
    fun annotationKindToString(value: PdfAnnotationKind): String = value.name

    /**
     * An unreadable kind becomes a pen stroke rather than throwing.
     *
     * Same reasoning as the attachment type above, with one extra consideration:
     * a row whose kind cannot be read still holds the user's geometry, and a pen
     * stroke is the kind that can draw any geometry — so the mark survives,
     * visibly, and can be erased. Throwing would take down the page it is on.
     */
    @TypeConverter
    fun stringToAnnotationKind(value: String): PdfAnnotationKind =
        runCatching { PdfAnnotationKind.valueOf(value) }.getOrDefault(PdfAnnotationKind.PEN)
}

/**
 * One DAO for the whole module.
 *
 * ## This one queries rather than observing everything
 *
 * Money and Gym observe their entire tables and derive in Kotlin, which is right
 * at their scale — a few thousand rows of numbers. Notes is different: a channel
 * can hold years of writing and hundreds of megabytes of attachments, and opening
 * one channel has no business loading another channel's media rows.
 *
 * So the split here is deliberate:
 *
 * - **Channels** are observed whole. There are tens of them, and the tree needs
 *   all of them at once to be built at all.
 * - **Note counts** come from one `GROUP BY`, not from counting rows per channel.
 * - **Notes and attachments** are observed **per selected channel**.
 * - **Search** is a `LIKE` in SQL, not a scan of everything in memory.
 */
@Dao
interface NotesDao {

    // ------------------------------------------------------------- channels

    @Query("SELECT * FROM channels ORDER BY sortOrder ASC, name COLLATE NOCASE ASC")
    fun observeChannels(): Flow<List<Channel>>

    @Query("SELECT * FROM channels ORDER BY sortOrder ASC, name COLLATE NOCASE ASC")
    suspend fun allChannelsOnce(): List<Channel>

    @Query("SELECT * FROM channels WHERE id = :channelId LIMIT 1")
    suspend fun channelById(channelId: Long): Channel?

    @Query("SELECT COUNT(*) FROM channels WHERE kind != 1")
    suspend fun countChannels(): Int

    @Query(
        """
        SELECT COALESCE(MAX(sortOrder), -1) FROM channels
        WHERE (:parentId IS NULL AND parentChannelId IS NULL)
           OR parentChannelId = :parentId
        """,
    )
    suspend fun maxSortOrderIn(parentId: Long?): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChannel(channel: Channel): Long

    @Update
    suspend fun updateChannel(channel: Channel)

    @Update
    suspend fun updateChannels(channels: List<Channel>)

    @Delete
    suspend fun deleteChannels(channels: List<Channel>)

    @Query("UPDATE channels SET expanded = :expanded, updatedAt = :now WHERE id = :channelId")
    suspend fun setChannelExpanded(channelId: Long, expanded: Boolean, now: Long)

    // ---------------------------------------------------------------- notes

    /**
     * Oldest first: the feed reads top to bottom like a transcript, with the
     * composer underneath and the newest note directly above it.
     */
    @Query("SELECT * FROM notes WHERE channelId = :channelId ORDER BY createdAt ASC, id ASC")
    fun observeNotesIn(channelId: Long): Flow<List<Note>>

    /**
     * Every attachment belonging to one channel's notes, in one join.
     *
     * The alternative — a query per note — turns a channel of two hundred notes
     * into two hundred round trips on every recomposition of the list.
     */
    @Query(
        """
        SELECT a.* FROM attachments a
        INNER JOIN notes n ON a.noteId = n.id
        WHERE n.channelId = :channelId
        ORDER BY a.noteId ASC, a.id ASC
        """,
    )
    fun observeAttachmentsIn(channelId: Long): Flow<List<Attachment>>

    @Query("SELECT channelId, COUNT(*) AS noteCount FROM notes GROUP BY channelId")
    fun observeNoteCounts(): Flow<List<ChannelNoteCount>>

    @Query("SELECT * FROM notes WHERE id = :noteId LIMIT 1")
    suspend fun noteById(noteId: Long): Note?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: Note): Long

    @Update
    suspend fun updateNote(note: Note)

    @Delete
    suspend fun deleteNote(note: Note)

    @Query("SELECT * FROM notes WHERE channelId IN (:channelIds)")
    suspend fun notesInChannels(channelIds: List<Long>): List<Note>

    @Query("DELETE FROM notes WHERE channelId IN (:channelIds)")
    suspend fun deleteNotesInChannels(channelIds: List<Long>)

    // ---------------------------------------------------------- attachments

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttachment(attachment: Attachment): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttachments(attachments: List<Attachment>)

    @Delete
    suspend fun deleteAttachment(attachment: Attachment)

    @Query("SELECT * FROM attachments WHERE id = :attachmentId LIMIT 1")
    suspend fun attachmentById(attachmentId: Long): Attachment?

    @Query("SELECT * FROM attachments WHERE noteId = :noteId ORDER BY id ASC")
    suspend fun attachmentsFor(noteId: Long): List<Attachment>

    @Query("SELECT * FROM attachments WHERE noteId IN (:noteIds)")
    suspend fun attachmentsForNotes(noteIds: List<Long>): List<Attachment>

    @Query("DELETE FROM attachments WHERE noteId IN (:noteIds)")
    suspend fun deleteAttachmentsForNotes(noteIds: List<Long>)

    @Query("SELECT relativePath FROM attachments")
    suspend fun allAttachmentPaths(): List<String>

    // ------------------------------------------------------ pdf annotations

    /**
     * Every mark in one document, observed.
     *
     * Per document, not per page. A document's annotations are small — a few
     * hundred rows of a few hundred bytes for a heavily marked lecture — and
     * holding them all means scrolling never waits on a query and an undo never
     * has to re-read anything. Per-page loading would buy nothing and cost a
     * query on every scroll, plus an undo stack that could refer to rows no
     * longer in memory.
     *
     * Ordered so the list arrives in draw order; `drawable()` sorts again,
     * because a list that has been edited in memory is no longer in query order.
     */
    @Query(
        """
        SELECT * FROM pdf_annotations
        WHERE attachmentId = :attachmentId
        ORDER BY pageIndex ASC, zOrder ASC, id ASC
        """,
    )
    fun observeAnnotations(attachmentId: Long): Flow<List<PdfAnnotation>>

    @Query("SELECT * FROM pdf_annotations WHERE attachmentId = :attachmentId")
    suspend fun annotationsFor(attachmentId: Long): List<PdfAnnotation>

    /**
     * How many marks each document in one channel carries.
     *
     * One grouped query for the whole channel rather than a count per card. A
     * feed of forty notes with a PDF on each would otherwise issue forty
     * queries on every recomposition, which is the kind of thing that makes
     * scrolling stutter for a badge.
     *
     * `LEFT JOIN`, so a document with no ink on it comes back with a zero
     * rather than being absent — the card then knows the answer is "none"
     * instead of "not loaded yet", and does not flicker a badge in later.
     */
    @Query(
        """
        SELECT a.id AS attachmentId, COUNT(p.id) AS marks
        FROM attachments a
        LEFT JOIN pdf_annotations p ON p.attachmentId = a.id
        WHERE a.type = 'PDF'
          AND a.noteId IN (SELECT n.id FROM notes n WHERE n.channelId = :channelId)
        GROUP BY a.id
        """,
    )
    fun observeDocumentMarkCounts(channelId: Long): Flow<List<DocumentMarkCount>>

    @Query("SELECT COUNT(*) FROM pdf_annotations WHERE attachmentId = :attachmentId")
    suspend fun annotationCount(attachmentId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAnnotation(annotation: PdfAnnotation): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAnnotations(annotations: List<PdfAnnotation>): List<Long>

    @Update
    suspend fun updateAnnotations(annotations: List<PdfAnnotation>)

    @Query("DELETE FROM pdf_annotations WHERE id IN (:ids)")
    suspend fun deleteAnnotationsByIds(ids: List<Long>)

    @Query("DELETE FROM pdf_annotations WHERE attachmentId IN (:attachmentIds)")
    suspend fun deleteAnnotationsForAttachments(attachmentIds: List<Long>)

    /**
     * The image files annotations own, for the attachments about to be deleted.
     *
     * Read before the rows go, because afterwards there is no way to know which
     * files were theirs — and a file nothing references is a file that sits in
     * app storage and in every future backup for ever.
     */
    @Query(
        """
        SELECT imagePath FROM pdf_annotations
        WHERE attachmentId IN (:attachmentIds) AND imagePath IS NOT NULL AND imagePath != ''
        """,
    )
    suspend fun annotationAssetPaths(attachmentIds: List<Long>): List<String>

    @Query("SELECT imagePath FROM pdf_annotations WHERE imagePath IS NOT NULL AND imagePath != ''")
    suspend fun allAnnotationAssetPaths(): List<String>

    // ------------------------------------------------------- pdf doc state

    @Query("SELECT * FROM pdf_doc_state WHERE attachmentId = :attachmentId LIMIT 1")
    suspend fun docState(attachmentId: Long): PdfDocState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDocState(state: PdfDocState)

    @Query("DELETE FROM pdf_doc_state WHERE attachmentId IN (:attachmentIds)")
    suspend fun deleteDocStateForAttachments(attachmentIds: List<Long>)

    // --------------------------------------------------- pdf editor settings

    @Query("SELECT * FROM pdf_tool_settings WHERE id = :id LIMIT 1")
    suspend fun toolSettings(id: Long = PdfToolSettings.RowId): PdfToolSettings?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertToolSettings(settings: PdfToolSettings)

    // --------------------------------------------------------------- events

    /**
     * Every event, observed whole.
     *
     * The exception to this DAO's own rule, and it earns it: events are a
     * calendar's worth of short rows, not years of writing, and all three
     * sections of the Events screen — upcoming, past, completed — are views of
     * the same small set. Three separate queries that each re-run on every tick
     * would be more work for less coherence, and the classification depends on
     * the current time, which SQL should not be deciding.
     *
     * Ordered by date so the list arrives already roughly in shape; the buckets
     * and their sorting are `domain/EventSchedule.kt`'s job.
     */
    @Query("SELECT * FROM events ORDER BY eventDate ASC, eventTime IS NULL DESC, eventTime ASC, id ASC")
    fun observeEvents(): Flow<List<Event>>

    @Query("SELECT * FROM events WHERE channelId = :channelId ORDER BY eventDate ASC, id ASC")
    fun observeEventsIn(channelId: Long): Flow<List<Event>>

    @Query("SELECT * FROM events WHERE id = :eventId LIMIT 1")
    suspend fun eventById(eventId: Long): Event?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(event: Event): Long

    @Update
    suspend fun updateEvent(event: Event)

    @Delete
    suspend fun deleteEvent(event: Event)

    /**
     * Detaches events from channels that are about to be deleted.
     *
     * Deliberately *not* a cascade delete. A branch being deleted means the
     * filing has changed, not that the interview is cancelled — so the event
     * survives with no channel rather than disappearing with the folder it
     * happened to be filed under.
     */
    @Query("UPDATE events SET channelId = NULL, updatedAt = :now WHERE channelId IN (:channelIds)")
    suspend fun detachEventsFromChannels(channelIds: List<Long>, now: Long)

    @Query("SELECT COUNT(*) FROM events WHERE channelId IN (:channelIds)")
    suspend fun countEventsInChannels(channelIds: List<Long>): Int

    /**
     * Title, location and details in one `LIKE`, escaped the same way notes are.
     *
     * `COALESCE` rather than `OR location LIKE …`, so a null column is an empty
     * string that matches nothing instead of a NULL that poisons the comparison.
     */
    @Query(
        """
        SELECT * FROM events
        WHERE title LIKE :pattern ESCAPE '\'
           OR COALESCE(location, '') LIKE :pattern ESCAPE '\'
           OR COALESCE(details, '') LIKE :pattern ESCAPE '\'
        ORDER BY eventDate DESC, id DESC
        LIMIT :limit
        """,
    )
    suspend fun searchEvents(pattern: String, limit: Int): List<Event>

    // --------------------------------------------------------------- search

    /**
     * Body search, in SQL.
     *
     * `LIKE` is case-insensitive for ASCII in SQLite by default, which is what a
     * notes search wants. The escape character is declared so a literal `%` or
     * `_` typed into the search box matches itself instead of turning into a
     * wildcard — the repository does the escaping.
     */
    @Query(
        """
        SELECT * FROM notes
        WHERE body LIKE :pattern ESCAPE '\'
        ORDER BY createdAt DESC
        LIMIT :limit
        """,
    )
    suspend fun searchNotes(pattern: String, limit: Int): List<Note>

    @Query(
        """
        SELECT * FROM notes
        WHERE channelId IN (:channelIds) AND body LIKE :pattern ESCAPE '\'
        ORDER BY createdAt DESC
        LIMIT :limit
        """,
    )
    suspend fun searchNotesIn(channelIds: List<Long>, pattern: String, limit: Int): List<Note>
}
