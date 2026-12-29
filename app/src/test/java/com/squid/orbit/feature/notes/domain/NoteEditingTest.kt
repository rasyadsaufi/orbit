package com.squid.orbit.feature.notes.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Enter, and the four toolbar buttons.
 *
 * Every case from the brief's Enter table is here as a named test, because this
 * is the behaviour that decides whether writing a list feels right or feels like
 * fighting the keyboard — and it is the part I cannot check by eye from here.
 */
class NoteEditingTest {

    /** Types a newline at the caret, the way the text field reports it. */
    private fun pressEnter(text: String, caret: Int = text.length): EditorText {
        val before = EditorText(text, caret)
        val after = EditorText(
            text = text.substring(0, caret) + "\n" + text.substring(caret),
            caret = caret + 1,
        )
        return applyComposerChange(before, after)
    }

    // ---------------------------------------------------------- bullets

    @Test
    fun `enter on a bullet starts the next bullet`() {
        val result = pressEnter("- item one")
        assertEquals("- item one\n- ", result.text)
        assertEquals(result.text.length, result.caret)
    }

    @Test
    fun `enter on an empty bullet leaves the list`() {
        val result = pressEnter("- item one\n- ")
        assertEquals("- item one\n", result.text)
        assertEquals(result.text.length, result.caret)
    }

    @Test
    fun `leaving a bullet list does not disturb the lines above`() {
        val result = pressEnter("plain\n- a\n- b\n- ")
        assertEquals("plain\n- a\n- b\n", result.text)
    }

    // ---------------------------------------------------------- numbers

    @Test
    fun `enter on a numbered line continues the numbering`() {
        val result = pressEnter("1. first")
        assertEquals("1. first\n2. ", result.text)
        assertEquals(result.text.length, result.caret)
    }

    @Test
    fun `numbering keeps incrementing down the list`() {
        assertEquals("1. a\n2. b\n3. ", pressEnter("1. a\n2. b").text)
        assertEquals("1. a\n2. b\n3. c\n4. ", pressEnter("1. a\n2. b\n3. c").text)
    }

    @Test
    fun `the next number follows the position, not the typed digit`() {
        // The body says 7 but it is the second item, so the next one is 3.
        assertEquals("1. a\n7. b\n3. ", pressEnter("1. a\n7. b").text)
    }

    @Test
    fun `enter on an empty numbered line leaves the list`() {
        val result = pressEnter("1. first\n2. ")
        assertEquals("1. first\n", result.text)
    }

    // -------------------------------------------------------- checklists

    @Test
    fun `enter on a checklist item adds another unticked one`() {
        val result = pressEnter("- [ ] buy eggs")
        assertEquals("- [ ] buy eggs\n- [ ] ", result.text)
    }

    @Test
    fun `a new checklist item never inherits a tick`() {
        val result = pressEnter("- [x] print notes")
        assertEquals("- [x] print notes\n- [ ] ", result.text)
    }

    @Test
    fun `enter on an empty checklist item leaves the list`() {
        assertEquals("- [ ] a\n", pressEnter("- [ ] a\n- [ ] ").text)
        assertEquals("- [ ] a\n", pressEnter("- [ ] a\n- [x] ").text)
    }

    // ------------------------------------------------------------- plain

    @Test
    fun `enter on ordinary text is an ordinary newline`() {
        val result = pressEnter("Project plan")
        assertEquals("Project plan\n", result.text)
    }

    @Test
    fun `enter on a blank line is an ordinary newline`() {
        assertEquals("a\n\n", pressEnter("a\n").text)
    }

    // ----------------------------------------------- enter mid-line splits

    @Test
    fun `enter in the middle of a bullet splits it into two bullets`() {
        // Caret after "buy " — this is a continuation, not an exit, because
        // there is written text before the caret.
        val result = pressEnter("- buy milk", caret = 6)
        assertEquals("- buy \n- milk", result.text)
    }

    @Test
    fun `enter right after the marker leaves the list`() {
        // Nothing written before the caret, so this is the empty-item case even
        // though the line has text after it.
        val result = pressEnter("- milk", caret = 2)
        assertEquals("milk", result.text)
    }

    // -------------------------------------------- everything else passes through

    @Test
    fun `ordinary typing is not routed through list logic`() {
        val before = EditorText("- a", 3)
        val after = EditorText("- ab", 4)
        assertEquals(after, applyComposerChange(before, after))
    }

    @Test
    fun `deleting is left alone`() {
        val before = EditorText("- ab", 4)
        val after = EditorText("- a", 3)
        assertEquals(after, applyComposerChange(before, after))
    }

    @Test
    fun `pasting a paragraph is left alone`() {
        val before = EditorText("- a", 3)
        val after = EditorText("- a\nline two\nline three", 23)
        assertEquals(after, applyComposerChange(before, after))
    }

    // ---------------------------------------------------------- the toolbar

    @Test
    fun `the toolbar makes the caret's line a bullet`() {
        val result = applyBlockType(EditorText("item one", 8), NoteBlockType.BULLET)
        assertEquals("- item one", result.text)
        // The caret keeps its place in the words, shifted by the marker.
        assertEquals(10, result.caret)
    }

    @Test
    fun `tapping the same button again clears the formatting`() {
        val bulleted = applyBlockType(EditorText("item one", 8), NoteBlockType.BULLET)
        val plain = applyBlockType(bulleted, NoteBlockType.BULLET)
        assertEquals("item one", plain.text)
        assertEquals(8, plain.caret)
    }

    @Test
    fun `the toolbar converts between list types without clearing`() {
        val bullet = EditorText("- milk", 6)
        val checklist = applyBlockType(bullet, NoteBlockType.CHECKLIST)
        assertEquals("- [ ] milk", checklist.text)

        val numbered = applyBlockType(checklist, NoteBlockType.NUMBERED)
        assertEquals("1. milk", numbered.text)
    }

    @Test
    fun `converting to a checklist starts it unticked`() {
        val result = applyBlockType(EditorText("- milk", 6), NoteBlockType.CHECKLIST)
        assertEquals("- [ ] milk", result.text)
    }

    @Test
    fun `a tick survives being reformatted as a checklist again`() {
        val result = applyBlockType(EditorText("- [x] milk", 10), NoteBlockType.NUMBERED)
        assertEquals("1. milk", result.text)
        // …and converting back does not resurrect the tick.
        assertEquals("- [ ] milk", applyBlockType(result, NoteBlockType.CHECKLIST).text)
    }

    @Test
    fun `only the caret's line changes`() {
        val value = EditorText("first\nsecond\nthird", caret = 8)
        val result = applyBlockType(value, NoteBlockType.BULLET)
        assertEquals("first\n- second\nthird", result.text)
    }

    @Test
    fun `a new numbered line continues the list above it`() {
        val value = EditorText("1. a\n2. b\nc", caret = 11)
        val result = applyBlockType(value, NoteBlockType.NUMBERED)
        assertEquals("1. a\n2. b\n3. c", result.text)
    }

    @Test
    fun `a selection across several lines converts all of them`() {
        val value = EditorText("a\nb\nc", caret = 0)
        val result = applyBlockType(value, NoteBlockType.BULLET, selectionEnd = 5)
        assertEquals("- a\n- b\n- c", result.text)
    }

    @Test
    fun `a mixed selection converts rather than clearing`() {
        val value = EditorText("- a\nb", caret = 0)
        val result = applyBlockType(value, NoteBlockType.BULLET, selectionEnd = 5)
        assertEquals("- a\n- b", result.text)
    }

    @Test
    fun `a selection where every line already matches clears them`() {
        val value = EditorText("- a\n- b", caret = 0)
        val result = applyBlockType(value, NoteBlockType.BULLET, selectionEnd = 7)
        assertEquals("a\nb", result.text)
    }

    @Test
    fun `numbering a selection numbers it in order`() {
        val value = EditorText("a\nb\nc", caret = 0)
        val result = applyBlockType(value, NoteBlockType.NUMBERED, selectionEnd = 5)
        assertEquals("1. a\n2. b\n3. c", result.text)
    }

    @Test
    fun `plain clears whatever was there`() {
        val value = EditorText("- [x] a", 7)
        assertEquals("a", applyBlockType(value, NoteBlockType.PLAIN).text)
    }

    @Test
    fun `formatting an empty line gives an empty marker to type into`() {
        val result = applyBlockType(EditorText("", 0), NoteBlockType.CHECKLIST)
        assertEquals("- [ ] ", result.text)
        assertEquals(6, result.caret)
    }

    // ------------------------------------------------------- what is active

    @Test
    fun `the toolbar knows what the caret is sitting on`() {
        assertEquals(NoteBlockType.PLAIN, blockTypeAtCaret(EditorText("hello", 5)))
        assertEquals(NoteBlockType.BULLET, blockTypeAtCaret(EditorText("- hello", 7)))
        assertEquals(NoteBlockType.NUMBERED, blockTypeAtCaret(EditorText("1. hello", 8)))
        assertEquals(NoteBlockType.CHECKLIST, blockTypeAtCaret(EditorText("- [ ] hello", 11)))
    }

    @Test
    fun `it reads the caret's own line, not the first one`() {
        val value = EditorText("plain\n- bullet", caret = 10)
        assertEquals(NoteBlockType.BULLET, blockTypeAtCaret(value))
    }

    @Test
    fun `a caret past the end of the text does not crash`() {
        assertEquals(NoteBlockType.PLAIN, blockTypeAtCaret(EditorText("abc", 999)))
        assertEquals("- abc", applyBlockType(EditorText("abc", 999), NoteBlockType.BULLET).text)
    }
}
