package com.squid.orbit.feature.notes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reading a note body as typed lines, and writing it back.
 *
 * The property that matters most is the round trip: parse then render must give
 * back the same body, because the composer, the feed and the checkbox tap all
 * pass a note through that cycle. Anything it loses, it loses from the user's
 * actual writing.
 */
class NoteBlocksTest {

    // ------------------------------------------------------------- parsing

    @Test
    fun `an ordinary paragraph is plain lines`() {
        val blocks = parseNoteBlocks("Project plan\nsecond line")
        assertEquals(2, blocks.size)
        assertTrue(blocks.all { it.type == NoteBlockType.PLAIN })
        assertEquals("Project plan", blocks[0].text)
        assertEquals("second line", blocks[1].text)
    }

    @Test
    fun `a note written before this release still reads correctly`() {
        // No markers anywhere — the case every existing note on the device is.
        val body = "semad"
        val blocks = parseNoteBlocks(body)
        assertEquals(1, blocks.size)
        assertEquals(NoteBlockType.PLAIN, blocks[0].type)
        assertEquals("semad", blocks[0].text)
        assertEquals(body, renderNoteBody(blocks))
    }

    @Test
    fun `an empty body has no blocks at all`() {
        assertTrue(parseNoteBlocks("").isEmpty())
    }

    @Test
    fun `a bullet line is a bullet`() {
        val block = parseNoteBlocks("- extra battery").single()
        assertEquals(NoteBlockType.BULLET, block.type)
        assertEquals("extra battery", block.text)
    }

    @Test
    fun `a numbered line is numbered`() {
        val block = parseNoteBlocks("1. Buy camera").single()
        assertEquals(NoteBlockType.NUMBERED, block.type)
        assertEquals("Buy camera", block.text)
        assertEquals(1, block.number)
    }

    @Test
    fun `a checklist line carries its tick`() {
        val unchecked = parseNoteBlocks("- [ ] buy milk").single()
        assertEquals(NoteBlockType.CHECKLIST, unchecked.type)
        assertEquals("buy milk", unchecked.text)
        assertFalse(unchecked.checked)

        val checked = parseNoteBlocks("- [x] wash car").single()
        assertEquals(NoteBlockType.CHECKLIST, checked.type)
        assertEquals("wash car", checked.text)
        assertTrue(checked.checked)
    }

    @Test
    fun `a checklist is not mistaken for a bullet`() {
        // "- [ ] x" also starts with "- ", so order of testing matters.
        assertEquals(NoteBlockType.CHECKLIST, parseNoteBlocks("- [ ] a").single().type)
        assertEquals(NoteBlockType.CHECKLIST, parseNoteBlocks("- [X] a").single().type)
        assertEquals(NoteBlockType.BULLET, parseNoteBlocks("- [not a box").single().type)
    }

    @Test
    fun `a dash inside a sentence is not a bullet`() {
        val block = parseNoteBlocks("well - maybe not").single()
        assertEquals(NoteBlockType.PLAIN, block.type)
        assertEquals("well - maybe not", block.text)
    }

    @Test
    fun `a number that is not a list stays plain`() {
        assertEquals(NoteBlockType.PLAIN, parseNoteBlocks("2026 was a year").single().type)
        assertEquals(NoteBlockType.PLAIN, parseNoteBlocks("3.14 is pi").single().type)
    }

    // ------------------------------------------------------- mixed content

    @Test
    fun `one note holds plain text, numbers, bullets and boxes at once`() {
        val body = listOf(
            "Project plan",
            "",
            "1. Buy camera",
            "2. Test lighting",
            "3. Record scene",
            "",
            "Things to remember:",
            "- extra battery",
            "- memory card",
            "",
            "Checklist:",
            "- [ ] charge phone",
            "- [x] print notes",
        ).joinToString("\n")

        val blocks = parseNoteBlocks(body)
        assertEquals(13, blocks.size)
        assertEquals(NoteBlockType.PLAIN, blocks[0].type)
        assertEquals(NoteBlockType.NUMBERED, blocks[2].type)
        assertEquals(3, blocks[4].number)
        assertEquals(NoteBlockType.PLAIN, blocks[6].type)
        assertEquals(NoteBlockType.BULLET, blocks[7].type)
        assertEquals(NoteBlockType.CHECKLIST, blocks[11].type)
        assertTrue(blocks[12].checked)

        // And it survives the trip back.
        assertEquals(body, renderNoteBody(blocks))
    }

    @Test
    fun `a round trip changes nothing`() {
        listOf(
            "plain",
            "- bullet",
            "1. one\n2. two",
            "- [ ] todo\n- [x] done",
            "mixed\n- a\n1. b\n- [ ] c",
            "",
            "trailing blank\n",
        ).forEach { body ->
            assertEquals(body, normaliseNoteBody(body))
        }
    }

    // ------------------------------------------------------------ numbering

    @Test
    fun `numbering is the position, not the digit that was typed`() {
        val blocks = parseNoteBlocks("1. a\n7. b\n99. c")
        assertEquals(listOf(1, 2, 3), blocks.map { it.number })
        assertEquals("1. a\n2. b\n3. c", renderNoteBody(blocks))
    }

    @Test
    fun `deleting a middle item reflows the rest`() {
        val body = "1. a\n2. b\n3. c"
        val without = parseNoteBlocks(body).filterIndexed { index, _ -> index != 1 }
        assertEquals("1. a\n2. c", renderNoteBody(without))
    }

    @Test
    fun `a paragraph between two lists restarts the numbering`() {
        val blocks = parseNoteBlocks("1. a\n2. b\n\nnext\n1. x\n2. y")
        assertEquals(1, blocks[0].number)
        assertEquals(2, blocks[1].number)
        assertEquals(1, blocks[4].number)
        assertEquals(2, blocks[5].number)
    }

    @Test
    fun `a bullet between numbers breaks the run`() {
        val blocks = parseNoteBlocks("1. a\n- b\n1. c")
        assertEquals(1, blocks[0].number)
        assertEquals(1, blocks[2].number)
    }

    // --------------------------------------------------- toggling a checkbox

    @Test
    fun `ticking a box rewrites only that line`() {
        val body = "- [ ] buy milk\n- [ ] wash car"
        assertEquals("- [x] buy milk\n- [ ] wash car", toggleChecklistAt(body, 0))
        assertEquals("- [ ] buy milk\n- [x] wash car", toggleChecklistAt(body, 1))
    }

    @Test
    fun `ticking twice returns to where it started`() {
        val body = "- [ ] buy milk"
        assertEquals(body, toggleChecklistAt(toggleChecklistAt(body, 0), 0))
    }

    @Test
    fun `a tap on something that is not a checkbox changes nothing`() {
        val body = "plain\n- bullet\n1. numbered"
        assertEquals(body, toggleChecklistAt(body, 0))
        assertEquals(body, toggleChecklistAt(body, 1))
        assertEquals(body, toggleChecklistAt(body, 2))
    }

    @Test
    fun `a stale tap past the end of the note changes nothing`() {
        // The note was edited shorter between the render and the tap.
        val body = "- [ ] one"
        assertEquals(body, toggleChecklistAt(body, 5))
        assertEquals(body, toggleChecklistAt(body, -1))
    }

    @Test
    fun `ticking a box inside mixed content leaves everything else alone`() {
        val body = "Plan\n1. a\n- b\n- [ ] c\n- [x] d"
        assertEquals("Plan\n1. a\n- b\n- [x] c\n- [x] d", toggleChecklistAt(body, 3))
    }

    // --------------------------------------------------------- derived bits

    @Test
    fun `progress counts the boxes`() {
        assertEquals(1 to 3, checklistProgress("- [x] a\n- [ ] b\n- [ ] c"))
        assertEquals(0 to 1, checklistProgress("- [ ] a"))
        assertNull(checklistProgress("just text\n- a bullet"))
    }

    @Test
    fun `a note knows whether it has anything to tick`() {
        assertTrue(hasChecklist("- [ ] a"))
        assertFalse(hasChecklist("- a\n1. b\nplain"))
    }

    @Test
    fun `flattening a note strips the markers`() {
        assertEquals(
            "Plan\nBuy camera\nextra battery\ncharge phone",
            plainNoteText("Plan\n1. Buy camera\n- extra battery\n- [ ] charge phone"),
        )
    }

    @Test
    fun `a single line parses even when it is empty`() {
        val block = parseLine("")
        assertEquals(NoteBlockType.PLAIN, block.type)
        assertEquals("", block.text)
    }
}
