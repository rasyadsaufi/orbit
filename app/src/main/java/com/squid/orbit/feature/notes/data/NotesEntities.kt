package com.squid.orbit.feature.notes.data

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * What a hierarchical notebook needs: somewhere to put things, the things, the
 * files hanging off them — and the dated things that have not happened yet.
 *
 * As in Money and Gym, the Room entities double as the UI models — a parallel
 * domain layer at this size would be mapping boilerplate. What is separated is
 * anything **derived**: the channel tree, note counts, search snippets and
 * timestamps are all computed on read in `domain/`.
 *
 * ## Nothing here is social
 *
 * There is no author, no avatar, no presence, no membership and no server. The
 * layout is borrowed from a chat app; the model is a private outliner. A note has
 * a body and a time, and that is the whole of it.
 */

/**
 * What an attachment is. There is still no audio.
 *
 * [PDF] joined the other two rather than arriving as a second attachment system,
 * and that was the whole design decision for the PDF workspace: a document is a
 * file a note owns, which is what this table already describes. It needed one
 * new column — [Attachment.pageCount] — and everything else came free: the copy
 * into app storage, the deletion of that copy with the note, the backup of it by
 * the `notes_media` walk, the per-channel query. A parallel `documents` table
 * would have duplicated all of it and then needed its own backup integration
 * and its own delete semantics to keep in step with this one.
 */
enum class AttachmentType { IMAGE, VIDEO, PDF }

/**
 * A place to put notes, and optionally other channels.
 *
 * ## The hierarchy is real, and it is recursive
 *
 * [parentChannelId] is the whole model: null means top level, anything else means
 * "inside that channel". There is no depth column and no "is a folder" flag,
 * because a channel is allowed to hold notes *and* children at the same time —
 * `Projects` can carry loose project notes alongside `NAS` and `AGAMOB`.
 *
 * Depth is therefore a property of the *tree*, computed in `domain/ChannelTree.kt`,
 * not a property of a row. That is what stops the model and the UI disagreeing
 * when a branch is moved.
 *
 * ## Why `expanded` is stored
 *
 * Collapse state is a preference, not structure — but it is a preference the user
 * re-sets on every launch if it is not kept, and a one-bit column is cheaper than
 * a second storage mechanism. Losing it would be annoying; it can never lose data.
 */
@Immutable
@Entity(
    tableName = "channels",
    indices = [Index("parentChannelId"), Index("name")],
)
data class Channel(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Null for a top-level channel. Never this channel's own id — see `canMove`. */
    val parentChannelId: Long? = null,
    /** Manual position among siblings. Lower sorts first. */
    val sortOrder: Int = 0,
    /** Whether children are shown in the tree. Presentation only. */
    val expanded: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "0") val kind: Int = ChannelKind.Legacy,
) {
    val isFolder: Boolean get() = kind == ChannelKind.Folder
    val canContainChildren: Boolean get() = kind != ChannelKind.Note
}

object ChannelKind {
    const val Legacy = 0
    const val Folder = 1
    const val Note = 2
}

/**
 * One note. What a message is in the layout this borrows from.
 *
 * ## "edited" is derived, not stored
 *
 * There is no `edited` column: a note is edited when [updatedAt] has moved past
 * [createdAt]. A stored flag would be a second source of truth that could say
 * "edited" about a note nobody touched.
 */
@Immutable
@Entity(
    tableName = "notes",
    indices = [Index("channelId"), Index("createdAt")],
)
data class Note(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channelId: Long,
    val body: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** Kept after the original is deleted so the feed can show an unavailable quote. */
    val replyToNoteId: Long? = null,
) {
    /** A second of slack, so a save that takes a moment is not "edited". */
    val isEdited: Boolean get() = updatedAt - createdAt > 1_000L
}

/**
 * A file the app copied into its own storage, and what it knows about it.
 *
 * ## The path is relative, and the name is generated
 *
 * [relativePath] is resolved against the app's own media root
 * ([NotesMediaStore]) rather than stored absolute: an absolute path bakes in the
 * app's data directory, which is not something to rely on across a restore.
 *
 * The file name inside it is **generated**, never the name the file arrived with.
 * Two photos called `IMG_0001.jpg` from two different days must not collide, and
 * a name from outside the app has no business being a storage key. The original
 * is kept in [displayName], for showing only.
 *
 * ## Why the dimensions are stored
 *
 * So a feed of forty images can be laid out without decoding forty images to ask
 * how tall they are. They are recorded once, at import, with rotation already
 * applied — a portrait photo that a camera stored sideways is recorded portrait.
 */
@Immutable
@Entity(
    tableName = "attachments",
    indices = [Index("noteId")],
)
data class Attachment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val noteId: Long,
    val type: AttachmentType,
    /** e.g. `images/6f1c…-1716.jpg`, relative to the app's notes media root. */
    val relativePath: String,
    /** Generated JPEG poster frame for a video; empty for an image. */
    val thumbnailPath: String = "",
    /** The name the file arrived with. Shown to the user; never a storage key. */
    val displayName: String = "",
    val mimeType: String = "",
    val sizeBytes: Long = 0,
    /** Pixel size with rotation already applied. 0 when it could not be read. */
    val width: Int = 0,
    val height: Int = 0,
    /** Video only. 0 when unknown. */
    val durationMs: Long = 0,
    /**
     * PDF only: how many pages it has. 0 when it is not a PDF or was not read.
     *
     * Stored rather than asked, for the same reason the image dimensions above
     * are: a feed of document cards would otherwise have to open a renderer per
     * card to print "12 pages", and opening a renderer means a file descriptor
     * and a parse of the document's cross-reference table. Read once, at import.
     *
     * Zero is "unknown", not "empty" — a PDF with no pages is refused at import
     * (see `PdfOpenFailure.NoPages`), so a stored zero means an older row or a
     * file the probe could not read, and the card simply omits the count.
     *
     * ## Why the default is declared here as well as in the migration
     *
     * Because `ALTER TABLE … ADD COLUMN … NOT NULL` is illegal in SQLite without
     * one, so the migration must supply `DEFAULT 0` — and Room compares the
     * default it finds against the default the entity declares. A column added
     * with a default that the entity does not mention migrates cleanly and then
     * fails the integrity check on the *next* launch, which is the trap
     * `NotesMigrations` already warns about. Declaring it in both places is what
     * makes the two agree.
     */
    @ColumnInfo(defaultValue = "0")
    val pageCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val isImage: Boolean get() = type == AttachmentType.IMAGE
    val isVideo: Boolean get() = type == AttachmentType.VIDEO
    val isPdf: Boolean get() = type == AttachmentType.PDF

    /** Whether this attachment is shown in the media grid rather than as a card. */
    val isVisualMedia: Boolean get() = type != AttachmentType.PDF

    /**
     * Width ÷ height, or 1 when the dimensions were never read. Used to reserve
     * the right space in the feed before the bitmap is decoded.
     */
    val aspectRatio: Float
        get() = if (width > 0 && height > 0) width.toFloat() / height.toFloat() else 1f
}

/** A note together with its files — what the feed actually renders. */
@Immutable
data class NoteWithAttachments(
    val note: Note,
    val attachments: List<Attachment> = emptyList(),
) {
    val id: Long get() = note.id
    val images: List<Attachment> get() = attachments.filter { it.isImage }
    val videos: List<Attachment> get() = attachments.filter { it.isVideo }
    val hasBody: Boolean get() = note.body.isNotBlank()

    /**
     * Pictures and videos, which the grid lays out.
     *
     * Split from [documents] because the two are drawn differently and the
     * difference is not cosmetic: a photo is shown, so it belongs in a grid of
     * thumbnails, and a document is *named*, so it belongs in a card carrying
     * its filename, its length and its size. A PDF rendered as a square
     * thumbnail would show the top-left corner of page one, which is almost
     * always white.
     */
    val media: List<Attachment> get() = attachments.filter { it.isVisualMedia }

    /** PDFs, each shown as its own card under the note. */
    val documents: List<Attachment> get() = attachments.filter { it.isPdf }
}

/**
 * Something with a date attached: an interview, an exhibition, a deadline.
 *
 * ## Why this is its own table and not a note with special syntax
 *
 * Because a date is a *question the database should be able to answer* — what is
 * next, what did I miss, what did I do — and text in a note body cannot be asked
 * anything. Every app that has tried `TODO: 28/9 interview` has ended up with a
 * parser, a set of formats it silently fails on, and no way to sort. A column
 * costs one migration and answers all of it in SQL.
 *
 * ## The date is a day, not an instant
 *
 * [eventDate] is [java.time.LocalDate.toEpochDay] — days since 1970-01-01, with
 * no zone in it at all — and [eventTime] is minutes past local midnight, or null.
 * The same convention the nutrition log uses, and for the same reason: a day the
 * user picked off a calendar is a *calendar* fact. Stored as an instant it would
 * drift across a timezone change or a DST boundary, and "28 September" would
 * quietly become the 27th on a flight. Combining the two into a real moment is
 * `domain/EventSchedule.kt`'s job, done against whatever zone the phone is in
 * when the question is asked.
 *
 * A null [eventTime] is not midnight. It means the user gave a day and no time,
 * and such an event stays Upcoming for the whole of that day rather than falling
 * into the past at 00:01.
 *
 * ## Nothing completes itself
 *
 * [completed] moves only when the user says so. A date passing is not evidence
 * that anything happened — the interview you missed is exactly the row you most
 * need to still see — so a past date changes which section an event appears in
 * and never its completion state.
 *
 * [completedAt] is the one real timestamp here, because "when did I tick this"
 * is a moment rather than a calendar day, and it is what the Completed list
 * sorts by. It is null whenever [completed] is false, and the repository is what
 * keeps that pair honest.
 *
 * ## Room for a reminder later
 *
 * There is deliberately no reminder column yet. When one arrives it is a
 * nullable `remindMinutesBefore INTEGER` and nothing here changes shape — which
 * is the point of storing the date and the time as separate, zone-free numbers.
 */
@Immutable
@Entity(
    tableName = "events",
    indices = [Index("eventDate"), Index("channelId"), Index("completed")],
)
data class Event(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    /** Local calendar day, as `LocalDate.toEpochDay()`. Never an instant. */
    val eventDate: Long,
    /** Minutes past local midnight, or null for a day with no particular time. */
    val eventTime: Int? = null,
    val location: String? = null,
    val details: String? = null,
    /** Null for an event that belongs to no channel in particular. */
    val channelId: Long? = null,
    val completed: Boolean = false,
    /** When it was ticked. Null exactly when [completed] is false. */
    val completedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val hasTime: Boolean get() = eventTime != null
    val hasLocation: Boolean get() = !location.isNullOrBlank()
    val hasDetails: Boolean get() = !details.isNullOrBlank()
}

/** How many notes a channel holds. One aggregate query, not a scan per row. */
@Immutable
data class ChannelNoteCount(
    val channelId: Long,
    val noteCount: Int,
)
