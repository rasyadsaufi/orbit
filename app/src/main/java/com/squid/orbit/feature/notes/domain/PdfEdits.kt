package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.notes.data.PdfAnnotation

/**
 * Undo and redo, as invertible operations over a list of annotations.
 *
 * ## Why operations rather than snapshots
 *
 * The obvious undo is a stack of whole-document copies. It is also the one that
 * makes a 300-stroke lecture note allocate 300 copies of itself, and that cannot
 * tell the database what changed — so a save after an undo has to rewrite
 * everything.
 *
 * An operation knows both. [PdfEdit.inverse] is the undo, [PdfEdit.apply] moves
 * the in-memory list, and the operation itself names exactly which rows the
 * repository must insert, delete or update. One stroke is one insert, and
 * undoing it is one delete.
 *
 * ## Undo cannot touch the PDF
 *
 * There is nothing in this file that could: an edit is a change to annotation
 * rows and nothing else. Undoing twenty strokes restores the page to exactly
 * the file that was imported, because that file was never altered in the first
 * place.
 *
 * ## Every gesture in the brief is one of three shapes
 *
 * Adding a stroke, shape, text box or image is [Added]. Erasing is [Removed].
 * Moving, resizing or re-editing text is [Replaced] — the before and the after,
 * so the inverse is the same operation with them swapped. A single gesture that
 * touched several marks, which is what an eraser drag and a partial-erase split
 * both are, is a [Batch] so that one undo takes back one gesture rather than one
 * row of it.
 */
@Immutable
sealed interface PdfEdit {

    /** The annotations this edit creates, needing an insert. */
    val inserted: List<PdfAnnotation>

    /** The annotations this edit destroys, needing a delete. */
    val deleted: List<PdfAnnotation>

    /** The annotations this edit changes in place, needing an update. */
    val updated: List<PdfAnnotation>

    /** This edit, backwards. */
    fun inverse(): PdfEdit

    /** This edit, applied to a list of annotations. */
    fun apply(annotations: List<PdfAnnotation>): List<PdfAnnotation>

    /** A new mark. */
    @Immutable
    data class Added(val annotation: PdfAnnotation) : PdfEdit {
        override val inserted: List<PdfAnnotation> get() = listOf(annotation)
        override val deleted: List<PdfAnnotation> get() = emptyList()
        override val updated: List<PdfAnnotation> get() = emptyList()
        override fun inverse(): PdfEdit = Removed(annotation)
        override fun apply(annotations: List<PdfAnnotation>): List<PdfAnnotation> =
            annotations.without(annotation) + annotation
    }

    /** A mark erased or deleted. */
    @Immutable
    data class Removed(val annotation: PdfAnnotation) : PdfEdit {
        override val inserted: List<PdfAnnotation> get() = emptyList()
        override val deleted: List<PdfAnnotation> get() = listOf(annotation)
        override val updated: List<PdfAnnotation> get() = emptyList()
        override fun inverse(): PdfEdit = Added(annotation)
        override fun apply(annotations: List<PdfAnnotation>): List<PdfAnnotation> =
            annotations.without(annotation)
    }

    /**
     * A mark changed: moved, resized, recoloured, or its text edited.
     *
     * Both states are carried because the inverse needs the old one and the
     * repository needs the new one, and reconstructing either from the other is
     * not possible.
     */
    @Immutable
    data class Replaced(
        val before: PdfAnnotation,
        val after: PdfAnnotation,
    ) : PdfEdit {
        override val inserted: List<PdfAnnotation> get() = emptyList()
        override val deleted: List<PdfAnnotation> get() = emptyList()
        override val updated: List<PdfAnnotation> get() = listOf(after)
        override fun inverse(): PdfEdit = Replaced(before = after, after = before)
        override fun apply(annotations: List<PdfAnnotation>): List<PdfAnnotation> =
            annotations.map { if (it.id == after.id) after else it }
    }

    /**
     * Several changes that were one gesture.
     *
     * Applied in order; the inverse is each part inverted, in reverse order,
     * which is the only arrangement that is correct when the parts are not
     * independent — a split that removes one stroke and adds three pieces has to
     * be undone by removing the three and restoring the one, in that order.
     */
    @Immutable
    data class Batch(val edits: List<PdfEdit>) : PdfEdit {
        override val inserted: List<PdfAnnotation> get() = edits.flatMap { it.inserted }
        override val deleted: List<PdfAnnotation> get() = edits.flatMap { it.deleted }
        override val updated: List<PdfAnnotation> get() = edits.flatMap { it.updated }
        override fun inverse(): PdfEdit = Batch(edits.asReversed().map { it.inverse() })
        override fun apply(annotations: List<PdfAnnotation>): List<PdfAnnotation> =
            edits.fold(annotations) { acc, edit -> edit.apply(acc) }
    }

    companion object {
        /** A batch, flattened — or the single edit itself, or null for none. */
        fun of(edits: List<PdfEdit>): PdfEdit? = when (edits.size) {
            0 -> null
            1 -> edits.first()
            else -> Batch(edits)
        }
    }
}

/**
 * This list without one particular annotation.
 *
 * ## Why not `filterNot { it.id == target.id }`
 *
 * Because a mark drawn a moment ago may not have an id yet. The workspace puts
 * a stroke on screen on the frame the pen lifts and asks Room for an id
 * afterwards, so for a few milliseconds the stroke's id is 0 — and if two
 * strokes are drawn quickly, *both* are 0. Removing "every annotation whose id
 * is 0" would then take the previous stroke as well, which is a stroke
 * disappearing because the user drew the next one fast. Worse, redoing the
 * second stroke would resurrect only one of them.
 *
 * So an unsaved mark is matched by identity — it is the same object, since the
 * list is rebuilt by mapping rather than by reconstructing — and a saved one by
 * id, which is what makes a redo of an existing row replace it rather than
 * duplicate it.
 */
private fun List<PdfAnnotation>.without(target: PdfAnnotation): List<PdfAnnotation> =
    if (target.id == 0L) {
        filterNot { it === target }
    } else {
        filterNot { it.id == target.id }
    }

/**
 * The undo and redo stacks for one open document.
 *
 * ## Redo is dropped on a new edit
 *
 * The standard rule, and the only coherent one: once the user draws something
 * after undoing, the branch they undid is no longer reachable from where they
 * are. Keeping it would mean a redo that reapplies a stroke into a document it
 * was never drawn on.
 *
 * ## Bounded
 *
 * [Limit] edits. A lecture's worth of annotation is a few hundred marks, so the
 * limit is generous enough never to be met in practice, and it exists so that a
 * session that runs for hours cannot grow without bound. The oldest edits are
 * dropped, which costs the ability to undo back to the beginning of a long
 * session — not the ability to undo anything recent.
 *
 * ## In memory only, and that is the right call
 *
 * The annotations are persisted; the undo history is not. Persisting it would
 * mean a stroke made last week could be undone today, which sounds generous and
 * is actually alarming — the user has no memory of that stack and no way to see
 * what an undo is about to take back. History lasts as long as the workspace is
 * open, which is as long as the user's own sense of what they just did.
 */
@Immutable
data class PdfHistory(
    val past: List<PdfEdit> = emptyList(),
    val future: List<PdfEdit> = emptyList(),
) {
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** One edit recorded. Redo is discarded. */
    fun record(edit: PdfEdit): PdfHistory = PdfHistory(
        past = (past + edit).takeLast(Limit),
        future = emptyList(),
    )

    /** The edit to apply, and the history afterwards. Null when there is nothing. */
    fun undo(): Pair<PdfEdit, PdfHistory>? {
        val last = past.lastOrNull() ?: return null
        return last.inverse() to PdfHistory(
            past = past.dropLast(1),
            future = future + last,
        )
    }

    fun redo(): Pair<PdfEdit, PdfHistory>? {
        val next = future.lastOrNull() ?: return null
        return next to PdfHistory(
            past = past + next,
            future = future.dropLast(1),
        )
    }

    companion object {
        const val Limit = 200
    }
}
