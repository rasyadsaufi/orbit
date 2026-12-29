package com.squid.orbit.feature.notes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a list looks like everywhere a note is quoted as one flat line.
 *
 * The storage format is deliberately readable, but it is still a storage format:
 * a search result that says `- [ ] buy milk` is showing the user plumbing. These
 * pin down that the markers are gone by the time anything is quoted back.
 */
class NoteSearchMarkersTest {

    @Test
    fun `a search snippet does not show the markers`() {
        val body = "Shopping\n- [ ] buy milk\n- [x] wash car"
        val snippet = snippetFor(plainNoteText(body), "milk")
        assertNotNull(snippet)
        assertFalse(snippet!!.text.contains("["))
        assertFalse(snippet.text.contains("- "))
        assertTrue(snippet.text.contains("buy milk"))
    }

    @Test
    fun `a bullet hit reads as the words that were written`() {
        val snippet = snippetFor(plainNoteText("- extra battery\n- memory card"), "memory")
        assertNotNull(snippet)
        assertEquals("extra battery memory card", snippet!!.text)
    }

    @Test
    fun `numbering does not leak into a preview`() {
        assertEquals(
            "Buy camera\nTest lighting",
            plainNoteText("1. Buy camera\n2. Test lighting"),
        )
    }

    @Test
    fun `flattening leaves ordinary prose exactly as it was`() {
        val body = "Project plan\n\nnothing formatted here"
        assertEquals(body, plainNoteText(body))
    }

    @Test
    fun `the words are still findable in the stored body`() {
        // Search runs in SQL over the raw body, so the markers must not sit
        // between the letters of a word anyone would type.
        val body = "- [ ] charge phone"
        assertTrue(matchesQuery(body, "charge"))
        assertTrue(matchesQuery(body, "phone"))
        assertTrue(matchesQuery(plainNoteText(body), "charge phone"))
    }
}
