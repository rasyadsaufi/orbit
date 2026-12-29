package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Undo and redo, §11.
 *
 * ## The property worth stating
 *
 * Applying an edit and then its inverse returns the document to exactly what it
 * was. Everything else here follows from that, and it is checked for each shape
 * of edit and for the combinations a real gesture produces — an eraser swipe
 * that removed several marks, a partial erase that replaced one stroke with
 * three pieces.
 */
class PdfEditsTest {

    private fun mark(id: Long, page: Int = 0, text: String? = null) = PdfAnnotation(
        id = id,
        attachmentId = 1,
        pageIndex = page,
        kind = if (text == null) PdfAnnotationKind.PEN else PdfAnnotationKind.TEXT,
        geometry = "1,1 2,2",
        colorArgb = 0xFF000000.toInt(),
        text = text,
    )

    private val a = mark(1)
    private val b = mark(2)
    private val c = mark(3)

    // ------------------------------------------------------ 1. each edit inverts

    @Test
    fun `adding and undoing leaves the document as it was`() {
        val before = listOf(a, b)
        val edit = PdfEdit.Added(c)
        val after = edit.apply(before)
        assertEquals(listOf(a, b, c), after)
        assertEquals(before, edit.inverse().apply(after))
    }

    @Test
    fun `removing and undoing leaves the document as it was`() {
        val before = listOf(a, b, c)
        val edit = PdfEdit.Removed(b)
        val after = edit.apply(before)
        assertEquals(listOf(a, c), after)
        // The restored mark goes back, though not necessarily in its old slot —
        // draw order is z-order, not list order, so this is not a regression.
        assertEquals(setOf(a, b, c), edit.inverse().apply(after).toSet())
    }

    @Test
    fun `replacing and undoing restores the old version`() {
        val moved = a.copy(geometry = "50,50 60,60")
        val edit = PdfEdit.Replaced(before = a, after = moved)
        val after = edit.apply(listOf(a, b))
        assertEquals("50,50 60,60", after.first { it.id == 1L }.geometry)
        assertEquals(listOf(a, b), edit.inverse().apply(after))
    }

    @Test
    fun `a batch inverts in reverse order`() {
        /*
         * The only arrangement that is correct when the parts are not
         * independent. A partial erase removes one stroke and adds three
         * pieces; undoing it has to remove the three *then* restore the one.
         */
        val piece1 = mark(10)
        val piece2 = mark(11)
        val split = PdfEdit.Batch(
            listOf(PdfEdit.Removed(a), PdfEdit.Added(piece1), PdfEdit.Added(piece2)),
        )
        val before = listOf(a, b)
        val after = split.apply(before)
        assertEquals(setOf(b, piece1, piece2), after.toSet())
        assertEquals(before.toSet(), split.inverse().apply(after).toSet())
    }

    @Test
    fun `an edit names the rows the database has to touch`() {
        val moved = a.copy(geometry = "9,9 8,8")
        val batch = PdfEdit.Batch(
            listOf(
                PdfEdit.Added(c),
                PdfEdit.Removed(b),
                PdfEdit.Replaced(a, moved),
            ),
        )
        assertEquals(listOf(c), batch.inserted)
        assertEquals(listOf(b), batch.deleted)
        assertEquals(listOf(moved), batch.updated)
    }

    @Test
    fun `batching one edit is that edit, and batching none is nothing`() {
        assertNull(PdfEdit.of(emptyList()))
        assertEquals(PdfEdit.Added(a), PdfEdit.of(listOf(PdfEdit.Added(a))))
        assertTrue(PdfEdit.of(listOf(PdfEdit.Added(a), PdfEdit.Removed(b))) is PdfEdit.Batch)
    }

    // ------------------------------------------------- 2. unsaved marks, id = 0

    @Test
    fun `two unsaved marks do not delete each other`() {
        /*
         * The bug this guards.
         *
         * A stroke is put on screen the moment the pen lifts and given its id
         * when Room answers, so for a few milliseconds its id is 0 — and if two
         * strokes are drawn quickly, both are. Removing "every annotation whose
         * id is 0" would then take the previous stroke as well, which looks
         * like a stroke vanishing because the user drew the next one fast.
         */
        val first = mark(0).copy(geometry = "1,1 2,2")
        val second = mark(0).copy(geometry = "3,3 4,4")

        val afterFirst = PdfEdit.Added(first).apply(emptyList())
        val afterSecond = PdfEdit.Added(second).apply(afterFirst)

        assertEquals("the first unsaved stroke was swallowed", 2, afterSecond.size)
        assertTrue(afterSecond.any { it === first })
        assertTrue(afterSecond.any { it === second })
    }

    @Test
    fun `undoing one unsaved mark leaves the other alone`() {
        val first = mark(0).copy(geometry = "1,1 2,2")
        val second = mark(0).copy(geometry = "3,3 4,4")
        val both = listOf(first, second)

        val undone = PdfEdit.Added(second).inverse().apply(both)
        assertEquals(1, undone.size)
        assertTrue("the wrong unsaved stroke was removed", undone.single() === first)
    }

    @Test
    fun `redoing a saved mark replaces it rather than duplicating it`() {
        // The reason `Added.apply` removes by id before appending at all.
        val once = PdfEdit.Added(a).apply(listOf(a, b))
        assertEquals(2, once.size)
        assertEquals(listOf(2L, 1L), once.map { it.id })
    }

    // ------------------------------------------------------------ 3. the history

    @Test
    fun `undo and redo walk back and forth`() {
        var history = PdfHistory()
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)

        history = history.record(PdfEdit.Added(a))
        history = history.record(PdfEdit.Added(b))
        assertTrue(history.canUndo)

        var document = listOf(a, b)
        val (undo, afterUndo) = history.undo()!!
        document = undo.apply(document)
        history = afterUndo
        assertEquals(listOf(a), document)
        assertTrue(history.canRedo)

        val (redo, afterRedo) = history.redo()!!
        document = redo.apply(document)
        history = afterRedo
        assertEquals(listOf(a, b), document)
        assertFalse(history.canRedo)
    }

    @Test
    fun `a new edit drops the redo branch`() {
        /*
         * The standard rule, and the only coherent one: once the user draws
         * after undoing, the branch they undid is no longer reachable. Keeping
         * it would mean a redo that reapplies a stroke into a document it was
         * never drawn on.
         */
        var history = PdfHistory().record(PdfEdit.Added(a)).record(PdfEdit.Added(b))
        history = history.undo()!!.second
        assertTrue(history.canRedo)

        history = history.record(PdfEdit.Added(c))
        assertFalse("the abandoned branch should be gone", history.canRedo)
    }

    @Test
    fun `undoing an empty history is nothing, not an error`() {
        assertNull(PdfHistory().undo())
        assertNull(PdfHistory().redo())
    }

    @Test
    fun `the history is bounded, oldest first`() {
        var history = PdfHistory()
        repeat(PdfHistory.Limit + 50) { index ->
            history = history.record(PdfEdit.Added(mark(index.toLong() + 1)))
        }
        assertEquals(PdfHistory.Limit, history.past.size)
        // The most recent edits are the ones kept — undoing has to work for
        // what the user just did, not for what they did an hour ago.
        val newest = history.past.last() as PdfEdit.Added
        assertEquals((PdfHistory.Limit + 50).toLong(), newest.annotation.id)
    }

    @Test
    fun `a full undo of a session returns the document to its starting point`() {
        /*
         * The whole-feature property: a document opened with nothing on it and
         * annotated for a while can be undone back to blank — and the PDF
         * underneath was never involved at any point, because none of this
         * touches it.
         */
        var document = emptyList<PdfAnnotation>()
        var history = PdfHistory()

        val drawn = (1..20).map { mark(it.toLong()) }
        for (annotation in drawn) {
            val edit = PdfEdit.Added(annotation)
            document = edit.apply(document)
            history = history.record(edit)
        }
        // An eraser swipe that took three of them, as one gesture.
        val swipe = PdfEdit.Batch(drawn.take(3).map { PdfEdit.Removed(it) })
        document = swipe.apply(document)
        history = history.record(swipe)
        assertEquals(17, document.size)

        // One undo per recorded edit, which is 20 draws plus one swipe.
        var undos = 0
        while (history.canUndo) {
            val (edit, next) = history.undo()!!
            document = edit.apply(document)
            history = next
            undos++
        }
        assertEquals(21, undos)
        assertEquals(emptyList<PdfAnnotation>(), document)
    }

    @Test
    fun `editing a text box and undoing restores the old text`() {
        val before = mark(5, text = "draft")
        val after = before.copy(text = "final", textSize = 16f)
        val edit = PdfEdit.Replaced(before, after)

        val document = edit.apply(listOf(before))
        assertEquals("final", document.single().text)
        assertEquals("draft", edit.inverse().apply(document).single().text)
    }
}
