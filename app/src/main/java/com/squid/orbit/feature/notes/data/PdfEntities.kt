package com.squid.orbit.feature.notes.data

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * What Orbit stores for an annotated PDF: marks on pages, and where you were
 * last looking.
 *
 * ## The imported PDF is immutable
 *
 * Nothing in this file describes a change to the document. The PDF that was
 * copied in at import is the base, byte for byte, for the whole life of the
 * attachment — it is opened read-only and never written to. What the user draws
 * lives in [PdfAnnotation] rows, and the workspace is the two composited at
 * draw time:
 *
 * ```
 * imported PDF  +  annotation rows  =  what you see
 * ```
 *
 * That is not a storage detail, it is the feature's safety property. A drawing
 * app that rewrites its source file has no undo once the file is closed, no way
 * to remove a highlight made six months ago, and one bad write between the user
 * and a document they cannot get back. Keeping the base untouched means every
 * mark stays removable for ever, a failed save loses a stroke rather than a
 * document, and an export can be a *new* file without that being a special case.
 *
 * ## Why annotations are rows rather than a blob
 *
 * A single serialised blob per document would be less code. It would also mean
 * rewriting every stroke in a document to save one, loading a whole 200-page
 * document's ink to draw page three, and losing the lot to one corrupt field.
 * Rows let a stroke be inserted on its own, a page's ink be fetched on its own,
 * and the database's own integrity work apply to each mark separately.
 */

/**
 * What kind of mark an annotation is.
 *
 * ## There is no separate kind for a ruler-assisted stroke
 *
 * Drawing along the ruler produces a straight segment, which is what [LINE]
 * already is — the ruler is an input aid, not a different sort of object. Giving
 * it its own kind would mean two code paths drawing identical geometry, and a
 * line the user could not later tell apart from one drawn with the line tool.
 *
 * ## There is no eraser kind
 *
 * Erasing is not a mark. It removes rows, or replaces one row with the pieces
 * of a stroke that survived — see `PdfEraser`. An eraser stored *as* an
 * annotation would mean the ink is still there underneath, which turns every
 * redraw into a stack of masks and makes "is this stroke still here" an
 * unanswerable question.
 */
enum class PdfAnnotationKind {
    /** Freehand ink. Geometry is the whole sampled path. */
    PEN,

    /** Freehand ink, drawn translucent and wide. Geometry is the path. */
    HIGHLIGHTER,

    /** A straight segment. Geometry is its two endpoints. */
    LINE,

    /** Geometry is two opposite corners. */
    RECTANGLE,

    /** An ellipse inscribed in the rectangle its two corners describe. */
    ELLIPSE,

    /** Typed text. Geometry is the box it flows in. */
    TEXT,

    /** An image the user placed. Geometry is the box it fills. */
    IMAGE,
    ;

    /** Whether this kind's geometry is a path rather than a pair of corners. */
    val isStroke: Boolean get() = this == PEN || this == HIGHLIGHTER

    /** Whether this kind is selected and dragged rather than drawn. */
    val isPlaced: Boolean get() = this == TEXT || this == IMAGE
}

/**
 * One mark on one page of one PDF.
 *
 * ## Coordinates are page space, and that is load-bearing
 *
 * [geometry] holds PDF points measured from the page's top-left corner, encoded
 * by `PdfAnnotationCodec`. Not screen pixels — see the note on `PdfPoint` for
 * why a pixel is a fact about one phone rather than about the document. The same
 * applies to [strokeWidth] and [textSize]: a 2-point pen is 2 points on a tablet
 * and on a phone, at any zoom, in either orientation.
 *
 * ## No foreign key on attachmentId
 *
 * Consistent with the rest of this module, which uses no cascades (see
 * `NotesMigrations`). Deleting a PDF deletes its annotations through the
 * repository, in the same transaction, because the same operation must also
 * delete files — and a cascade cannot delete a file. One place that knows the
 * whole job is better than a database half-doing it.
 */
@Immutable
@Entity(
    tableName = "pdf_annotations",
    indices = [Index("attachmentId"), Index(value = ["attachmentId", "pageIndex"])],
)
data class PdfAnnotation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** The PDF [Attachment] this belongs to. */
    val attachmentId: Long,
    /** Zero-based page. A mark on page 3 is `pageIndex = 2` and appears nowhere else. */
    val pageIndex: Int,
    val kind: PdfAnnotationKind,
    /** Page-space geometry, encoded. See `PdfAnnotationCodec`. */
    val geometry: String,
    /** Fully opaque ARGB. Translucency is [opacity], so the two never disagree. */
    val colorArgb: Int,
    /** 0–1. Below 1 for a highlighter; 1 for everything else by default. */
    val opacity: Float = 1f,
    /** Stroke or outline width in page points. 0 for text and images. */
    val strokeWidth: Float = 0f,
    /** [PdfAnnotationKind.TEXT] only. */
    val text: String? = null,
    /** Cap height in page points. [PdfAnnotationKind.TEXT] only. */
    val textSize: Float = 0f,
    /**
     * [PdfAnnotationKind.IMAGE] only: a path relative to the notes media root,
     * exactly like [Attachment.relativePath].
     *
     * The image is a copy Orbit made at insertion, under `pdf_assets/`, owned by
     * this annotation. The picker's URI is not kept, for the same reason a note's
     * photos are copied: the original can be deleted the day after.
     */
    val imagePath: String? = null,
    /**
     * How far this mark is turned, clockwise, in radians, about its own centre.
     *
     * ## Only boxed kinds use it
     *
     * A stroke — pen, highlighter, line — is a list of points, so rotating it
     * rotates the points and this stays zero. A rectangle, ellipse, text box or
     * image is stored as *two opposite corners*, which can only describe an
     * upright box; there is nowhere in that pair to put an angle, so the angle
     * goes here and the canvas turns the box as it draws.
     *
     * Doing it this way round keeps rotation out of the paths that matter most
     * for correctness. Stroke hit-testing and the eraser work on real points
     * and never need to know this field exists, so adding rotation could not
     * break them; only the four boxed kinds, whose hit test is a rectangle,
     * rotate the query point before testing it.
     */
    @ColumnInfo(defaultValue = "0")
    val rotation: Float = 0f,

    /** Draw order within a page. Higher is on top; ties break by [id]. */
    val zOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val isStroke: Boolean get() = kind.isStroke
    val isPlaced: Boolean get() = kind.isPlaced
    val hasText: Boolean get() = kind == PdfAnnotationKind.TEXT && !text.isNullOrBlank()

    /** Whether this annotation owns a file that must go when it does. */
    val ownsAsset: Boolean get() = !imagePath.isNullOrBlank()
}

/**
 * Where the user was in a document when they left it.
 *
 * Presentation state, kept for the same reason `Channel.expanded` is: it cannot
 * lose data, and losing it means a 200-page document reopens at page one every
 * time, which is the sort of small insult that makes a feature feel unfinished.
 *
 * One row per attachment, keyed by it — there is nothing to accumulate here, and
 * a history of scroll positions is not worth storing.
 */
@Immutable
@Entity(tableName = "pdf_doc_state")
data class PdfDocState(
    @PrimaryKey val attachmentId: Long,
    /** Zero-based page that was most visible. */
    val lastPageIndex: Int = 0,
    /**
     * Zoom when the document was left, where 1 is the page fitted to the width.
     *
     * Restored only when it is close enough to a sensible value to be worth it;
     * reopening at 8× on a different-sized screen is disorienting rather than
     * helpful, so `PdfWorkspaceViewModel` clamps it.
     */
    val lastZoom: Float = 1f,
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * The PDF editor's own settings: one row, shared by every document.
 *
 * ## Why these are not per-document
 *
 * A pen width is a fact about the hand holding the stylus, not about the paper.
 * Someone who writes at 3.5pt with the finger-drawing guard on wants that in
 * every document they open, and storing it per attachment would mean setting it
 * again for each one — which is the behaviour this table exists to end.
 *
 * Document-specific state stays where it was: [PdfDocState] keeps the last page
 * and zoom per attachment, because *those* are facts about the paper.
 *
 * ## No defaults here, deliberately
 *
 * Every column is required, and nothing in this file says what a pen's width
 * should start at. The defaults live in exactly one place — `PdfToolState()`'s
 * own parameter defaults — and are reached by simply not having a row: the
 * repository returns null, and the workspace opens with the domain's defaults.
 *
 * That is what keeps a new preference from needing four edits. Add a field to
 * `PdfToolState` with a default, add a column here, and the default is already
 * correct everywhere — because there is only one of it.
 *
 * ## Writes are debounced
 *
 * Dragging a thickness slider changes this row on every frame if nothing stops
 * it. `PdfSettingsQueue` holds the newest value and writes once the hand stops
 * moving, so a slider costs one write rather than sixty.
 */
@Immutable
@Entity(tableName = "pdf_tool_settings")
data class PdfToolSettings(
    @PrimaryKey val id: Long,

    /** Which shape the Shape tool draws, by name. */
    val shape: String,
    /** Lasso or Rectangle, by name. */
    val selectMode: String,

    val penColor: Int,
    val penWidth: Float,
    val penOpacity: Float,

    val highlighterColor: Int,
    val highlighterWidth: Float,
    val highlighterOpacity: Float,

    val eraserRadius: Float,
    /** Whole-stroke or partial, by name. */
    val eraserMode: String,

    val textSize: Float,
    val textColor: Int,

    val shapeAssist: Boolean,
    val drawWithFinger: Boolean,
    val twoFingerUndo: Boolean,

    /** What each barrel button does, by action name. */
    val stylusPrimary: String,
    val stylusSecondary: String,
) {
    companion object {
        /** The only row this table ever has. */
        const val RowId = 1L
    }
}

/**
 * How many marks one document carries. Not a table — a grouped query's result.
 *
 * Exists so a feed can badge its document cards from one query instead of one
 * per card. The same reasoning as `ChannelNoteCount`, which is the other
 * aggregate in this module.
 */
@Immutable
data class DocumentMarkCount(
    val attachmentId: Long,
    val marks: Int,
)
