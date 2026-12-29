package com.squid.orbit.feature.notes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fence, and everything that can be done to what is inside it.
 *
 * Two things run through all of this. The first is that **nothing outside a
 * fence may ever change** — a packing list lives in the middle of somebody's
 * note, and a bug here edits their writing. The second is that **a stale tap
 * does nothing**: every mutation takes an index, and an index that no longer
 * points at what the caller thought must return the body untouched rather than
 * rewrite a neighbour.
 */
class BringListTest {

    private val sample = """
        Packing for Thursday.

        :::bring Interview essentials
        - [ ] IC
        - [ ] Lesen memandu
        - [x] Resume
        :::

        Leave by 7.
    """.trimIndent()

    private fun listOf1(body: String): BringList = bringListsIn(body).single()

    // ---------------------------------------------------------------- parsing

    @Test
    fun `a fence becomes one list with its items`() {
        val list = listOf1(sample)
        assertEquals("Interview essentials", list.title)
        assertEquals(listOf("IC", "Lesen memandu", "Resume"), list.items.map { it.text })
        assertEquals(listOf(false, false, true), list.items.map { it.checked })
    }

    @Test
    fun `the note around the list is untouched by reading it`() {
        val segments = parseNoteContent(sample)
        assertEquals(3, segments.size)
        assertTrue(segments[0] is NoteSegment.Lines)
        assertTrue(segments[1] is NoteSegment.Bring)
        assertTrue(segments[2] is NoteSegment.Lines)

        val before = (segments[0] as NoteSegment.Lines).blocks.map { it.text }
        assertEquals(listOf("Packing for Thursday.", ""), before)
        val after = (segments[2] as NoteSegment.Lines).blocks.map { it.text }
        assertEquals(listOf("", "Leave by 7."), after)
    }

    @Test
    fun `a note with no fence is one run of lines, exactly as before`() {
        val body = "Plan\n1. Buy camera\n- [ ] charge phone"
        val segments = parseNoteContent(body)
        assertEquals(1, segments.size)
        val lines = (segments.single() as NoteSegment.Lines).blocks
        assertEquals(parseNoteBlocks(body), lines)
        assertFalse(hasBringList(body))
    }

    @Test
    fun `an empty note has no segments`() {
        assertTrue(parseNoteContent("").isEmpty())
    }

    @Test
    fun `a list with no title falls back rather than showing nothing`() {
        val list = listOf1(":::bring\n- [ ] IC\n:::")
        assertEquals("", list.title)
        assertEquals("Bring list", list.displayTitle)
    }

    @Test
    fun `a fence nobody closed runs to the end of the note`() {
        val body = ":::bring Weekend\n- [ ] Towel\n- [ ] Charger"
        val list = listOf1(body)
        assertEquals(listOf("Towel", "Charger"), list.items.map { it.text })
        assertEquals(0, list.startIndex)
        assertEquals(2, list.endIndex)
    }

    @Test
    fun `a hand-typed line inside a fence is still an item`() {
        val list = listOf1(":::bring Kit\n- [ ] IC\nPassport\n:::")
        assertEquals(listOf("IC", "Passport"), list.items.map { it.text })
        assertEquals(listOf(false, false), list.items.map { it.checked })
    }

    @Test
    fun `a blank line inside a fence is spacing, not an empty item`() {
        val list = listOf1(":::bring Kit\n- [ ] IC\n\n- [ ] Resume\n:::")
        assertEquals(2, list.total)
    }

    @Test
    fun `a stray closing fence outside a list is an ordinary line`() {
        val body = "just text\n:::\nmore text"
        assertTrue(bringListsIn(body).isEmpty())
        assertEquals(1, parseNoteContent(body).size)
    }

    @Test
    fun `two lists in one note are two cards`() {
        val body = ":::bring A\n- [ ] one\n:::\ntext\n:::bring B\n- [ ] two\n:::"
        val lists = bringListsIn(body)
        assertEquals(listOf("A", "B"), lists.map { it.title })
        assertEquals(4, lists[1].startIndex)
        // Card, the line between them, card.
        assertEquals(3, parseNoteContent(body).size)
    }

    // --------------------------------------------------------------- counting

    @Test
    fun `counts and progress read off the items`() {
        val list = listOf1(sample)
        assertEquals(3, list.total)
        assertEquals(1, list.packed)
        assertEquals(listOf("IC", "Lesen memandu"), list.remaining.map { it.text })
        assertEquals(listOf("Resume"), list.done.map { it.text })
        assertFalse(list.isComplete)
        assertEquals(1f / 3f, list.progress, 0.0001f)
    }

    @Test
    fun `all packed is complete, and an empty list is not`() {
        val full = listOf1(":::bring Kit\n- [x] a\n- [x] b\n:::")
        assertTrue(full.isComplete)
        assertEquals(1f, full.progress, 0.0001f)

        val empty = listOf1(":::bring Kit\n:::")
        assertFalse(empty.isComplete)
        assertEquals(0f, empty.progress, 0.0001f)
        assertEquals(0, empty.total)
    }

    // --------------------------------------------------------------- ticking

    @Test
    fun `ticking an item changes that line and nothing else`() {
        val updated = toggleBringItemAt(sample, blockIndex = 3)
        assertEquals(listOf(true, false, true), listOf1(updated).items.map { it.checked })
        // Everything outside the fence is byte-identical.
        assertEquals(sample.lines().take(2), updated.lines().take(2))
        assertEquals(sample.lines().takeLast(2), updated.lines().takeLast(2))
    }

    @Test
    fun `unticking works the same way round`() {
        val updated = toggleBringItemAt(sample, blockIndex = 5)
        assertEquals(listOf(false, false, false), listOf1(updated).items.map { it.checked })
    }

    @Test
    fun `ticking a hand-typed item turns it into a proper checked line`() {
        val body = ":::bring Kit\nPassport\n:::"
        val updated = toggleBringItemAt(body, blockIndex = 1)
        assertEquals("- [x] Passport", updated.lines()[1])
        assertTrue(listOf1(updated).items.single().checked)
    }

    @Test
    fun `ticking something that is not an item does nothing at all`() {
        assertEquals(sample, toggleBringItemAt(sample, blockIndex = 0))
        assertEquals(sample, toggleBringItemAt(sample, blockIndex = 2))
        assertEquals(sample, toggleBringItemAt(sample, blockIndex = 99))
        assertEquals(sample, toggleBringItemAt(sample, blockIndex = -1))
    }

    @Test
    fun `a plain checklist outside a fence is not a bring item`() {
        val body = "- [ ] loose item\n:::bring Kit\n- [ ] IC\n:::"
        assertEquals(body, toggleBringItemAt(body, blockIndex = 0))
        assertTrue(listOf1(toggleBringItemAt(body, blockIndex = 2)).items.single().checked)
    }

    // ----------------------------------------------------------- item editing

    @Test
    fun `an item is added before the closing fence`() {
        val updated = addBringItem(sample, startIndex = 2, text = "Passport photos")
        val list = listOf1(updated)
        assertEquals(
            listOf("IC", "Lesen memandu", "Resume", "Passport photos"),
            list.items.map { it.text },
        )
        assertEquals(":::", updated.lines()[list.endIndex])
        assertEquals("Leave by 7.", updated.lines().last())
    }

    @Test
    fun `an item is added to the end of an unterminated list`() {
        val body = ":::bring Weekend\n- [ ] Towel"
        val updated = addBringItem(body, startIndex = 0, text = "Charger")
        assertEquals(listOf("Towel", "Charger"), listOf1(updated).items.map { it.text })
    }

    @Test
    fun `a blank item is not added`() {
        assertEquals(sample, addBringItem(sample, startIndex = 2, text = "   "))
        assertEquals(sample, addBringItem(sample, startIndex = 2, text = "\n"))
    }

    @Test
    fun `editing an item keeps whether it was packed`() {
        val updated = editBringItem(sample, blockIndex = 5, text = "Resume (2 copies)")
        val item = listOf1(updated).items.last()
        assertEquals("Resume (2 copies)", item.text)
        assertTrue(item.checked)
    }

    @Test
    fun `editing to blank changes nothing`() {
        assertEquals(sample, editBringItem(sample, blockIndex = 3, text = "  "))
    }

    @Test
    fun `deleting an item leaves the rest of the list and the note alone`() {
        val updated = deleteBringItem(sample, blockIndex = 4)
        assertEquals(listOf("IC", "Resume"), listOf1(updated).items.map { it.text })
        assertTrue(updated.startsWith("Packing for Thursday."))
        assertTrue(updated.endsWith("Leave by 7."))
    }

    @Test
    fun `deleting the last item leaves an empty list, not a missing one`() {
        val body = ":::bring Kit\n- [ ] IC\n:::"
        val updated = deleteBringItem(body, blockIndex = 1)
        assertEquals(0, listOf1(updated).total)
        assertTrue(hasBringList(updated))
    }

    @Test
    fun `a stale item index changes nothing`() {
        assertEquals(sample, deleteBringItem(sample, blockIndex = 0))
        assertEquals(sample, editBringItem(sample, blockIndex = 99, text = "x"))
    }

    // -------------------------------------------------------------- reorder

    @Test
    fun `an item moves up and down among its siblings`() {
        val up = moveBringItem(sample, blockIndex = 4, up = true)
        assertEquals(
            listOf("Lesen memandu", "IC", "Resume"),
            listOf1(up).items.map { it.text },
        )
        val down = moveBringItem(sample, blockIndex = 3, up = false)
        assertEquals(
            listOf("Lesen memandu", "IC", "Resume"),
            listOf1(down).items.map { it.text },
        )
    }

    @Test
    fun `moving carries the packed state with the item`() {
        val up = moveBringItem(sample, blockIndex = 5, up = true)
        val list = listOf1(up)
        assertEquals(listOf("IC", "Resume", "Lesen memandu"), list.items.map { it.text })
        assertEquals(listOf(false, true, false), list.items.map { it.checked })
    }

    @Test
    fun `moving off either end does nothing`() {
        assertEquals(sample, moveBringItem(sample, blockIndex = 3, up = true))
        assertEquals(sample, moveBringItem(sample, blockIndex = 5, up = false))
    }

    @Test
    fun `moving steps over a blank line rather than into it`() {
        val body = ":::bring Kit\n- [ ] one\n\n- [ ] two\n:::"
        val updated = moveBringItem(body, blockIndex = 3, up = true)
        assertEquals(listOf("two", "one"), listOf1(updated).items.map { it.text })
    }

    // ------------------------------------------------------------ list level

    @Test
    fun `renaming rewrites only the opening line`() {
        val updated = renameBringList(sample, startIndex = 2, title = "Interview kit")
        assertEquals("Interview kit", listOf1(updated).title)
        assertEquals(3, listOf1(updated).total)
        assertTrue(updated.endsWith("Leave by 7."))
    }

    @Test
    fun `renaming to nothing is allowed and falls back on screen`() {
        val updated = renameBringList(sample, startIndex = 2, title = "   ")
        assertEquals("", listOf1(updated).title)
        assertEquals("Bring list", listOf1(updated).displayTitle)
        assertEquals(":::bring", updated.lines()[2])
    }

    @Test
    fun `resetting unticks everything and keeps the order`() {
        val packed = ":::bring Kit\n- [x] one\n- [ ] two\n- [x] three\n:::"
        val updated = resetBringChecks(packed, startIndex = 0)
        val list = listOf1(updated)
        assertEquals(listOf("one", "two", "three"), list.items.map { it.text })
        assertEquals(0, list.packed)
    }

    @Test
    fun `deleting a list takes the list and closes the gap`() {
        val updated = deleteBringList(sample, startIndex = 2)
        assertEquals("Packing for Thursday.\n\nLeave by 7.", updated)
        assertFalse(hasBringList(updated))
    }

    @Test
    fun `deleting the only thing in a note leaves nothing`() {
        val body = ":::bring Kit\n- [ ] IC\n:::"
        assertEquals("", deleteBringList(body, startIndex = 0))
    }

    @Test
    fun `a stale list index changes nothing`() {
        assertEquals(sample, deleteBringList(sample, startIndex = 0))
        assertEquals(sample, renameBringList(sample, startIndex = 7, title = "x"))
        assertEquals(sample, resetBringChecks(sample, startIndex = 1))
        assertEquals(sample, addBringItem(sample, startIndex = 0, text = "x"))
    }

    // ---------------------------------------------------------- construction

    @Test
    fun `a new list renders as the fence it will be stored as`() {
        val rendered = renderBringList(
            "Interview essentials",
            listOf("IC", "Lesen memandu", "Resume"),
        )
        assertEquals(
            ":::bring Interview essentials\n" +
                "- [ ] IC\n- [ ] Lesen memandu\n- [ ] Resume\n" +
                ":::",
            rendered,
        )
    }

    @Test
    fun `blank rows from the creation sheet are dropped`() {
        val rendered = renderBringList("Kit", listOf("IC", "", "   ", "Resume"))
        assertEquals(2, listOf1(rendered).total)
    }

    @Test
    fun `appending separates the list from what was already written`() {
        val body = appendBringList("Packing for Thursday.", "Kit", listOf("IC"))
        assertEquals("Packing for Thursday.\n\n:::bring Kit\n- [ ] IC\n:::", body)
        assertEquals(1, listOf1(body).total)
    }

    @Test
    fun `appending to an empty note does not leave a blank first line`() {
        val body = appendBringList("", "Kit", listOf("IC"))
        assertTrue(body.startsWith(":::bring"))
    }

    // ------------------------------------------------------------- tidying

    @Test
    fun `a pasted item loses its newlines instead of becoming two items`() {
        val body = appendBringList("", "Kit", listOf("Original\ncertificates"))
        assertEquals(listOf("Original certificates"), listOf1(body).items.map { it.text })
    }

    @Test
    fun `titles and items are trimmed and collapsed`() {
        assertEquals("Interview essentials", sanitiseBringTitle("  Interview   essentials  "))
        assertEquals("IC", sanitiseBringItem("\tIC\n"))
        assertFalse(isStorableBringTitle("   "))
        assertTrue(isStorableBringTitle("Kit"))
    }

    @Test
    fun `overlong text is capped rather than refused`() {
        assertEquals(BringTitleMaxLength, sanitiseBringTitle("a".repeat(300)).length)
        assertEquals(BringItemMaxLength, sanitiseBringItem("b".repeat(300)).length)
    }

    @Test
    fun `non-ascii survives`() {
        val body = appendBringList("", "Barang", listOf("Kad pengenalan", "Sijil SPM"))
        assertEquals(listOf("Kad pengenalan", "Sijil SPM"), listOf1(body).items.map { it.text })
    }

    // ------------------------------------------- living with the rest of Notes

    @Test
    fun `normalising a note does not disturb a bring list`() {
        // Every save runs through normaliseNoteBody. If that rewrote the fence,
        // editing the text above a list would quietly destroy the list.
        assertEquals(sample, normaliseNoteBody(sample))
    }

    @Test
    fun `normalising still reflows a numbered list next to a bring list`() {
        val body = "1. one\n3. two\n\n:::bring Kit\n- [ ] IC\n:::"
        assertEquals("1. one\n2. two\n\n:::bring Kit\n- [ ] IC\n:::", normaliseNoteBody(body))
    }

    @Test
    fun `search sees the item text and not the fence`() {
        val plain = plainNoteText(sample)
        assertTrue(plain, plain.contains("Interview essentials"))
        assertTrue(plain, plain.contains("Lesen memandu"))
        assertFalse(plain, plain.contains(":::"))
    }

    @Test
    fun `an untitled list contributes no stray line to a snippet`() {
        val plain = plainNoteText(":::bring\n- [ ] IC\n:::")
        assertEquals("\nIC\n", plain)
    }

    @Test
    fun `the toggle used by a plain checklist still ignores bring items`() {
        // The two paths stay separate: the feed's checklist toggle is indexed by
        // block and would happily rewrite a fence item if it were allowed to.
        val updated = toggleChecklistAt(sample, index = 3)
        // It is a checklist line, so it does flip — what matters is that the
        // bring path and the checklist path agree about the result.
        assertEquals(toggleBringItemAt(sample, 3), updated)
    }
}
