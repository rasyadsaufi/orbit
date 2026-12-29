package com.squid.orbit.feature.notes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Search: the escaping, the snippet window, and how results are ordered. */
class NotesSearchTest {

    private val channels = Tree.sample()

    // ------------------------------------------------------- SQL escaping

    @Test
    fun `an ordinary query becomes a contains pattern`() {
        assertEquals("%backup%", likePattern("backup"))
        assertEquals("%backup%", likePattern("  backup  "))
    }

    @Test
    fun `a literal percent is escaped so it matches itself`() {
        // Without this, searching "50%" matches every note containing "50".
        assertEquals("%50\\%%", likePattern("50%"))
    }

    @Test
    fun `a literal underscore is escaped too`() {
        assertEquals("%my\\_file%", likePattern("my_file"))
    }

    @Test
    fun `the escape character is escaped first, not twice`() {
        assertEquals("%a\\\\b%", likePattern("a\\b"))
    }

    // ----------------------------------------------------------- matching

    @Test
    fun `matching ignores case and is a contains, like the SQL`() {
        assertTrue(matchesQuery("Incident Response plan", "incident"))
        assertTrue(matchesQuery("Incident Response plan", "RESPONSE"))
        assertFalse(matchesQuery("Incident Response plan", "firewall"))
    }

    @Test
    fun `an empty query matches nothing rather than everything`() {
        assertFalse(matchesQuery("anything at all", ""))
        assertFalse(matchesQuery("anything at all", "   "))
    }

    @Test
    fun `one character is not worth searching for`() {
        assertFalse(isSearchable("a"))
        assertTrue(isSearchable("ab"))
        assertFalse(isSearchable(" "))
    }

    // ----------------------------------------------------------- snippets

    @Test
    fun `a short note comes back whole, with the hit located`() {
        val snippet = snippetFor("Remember to back up the NAS", "NAS")
        assertNotNull(snippet)
        assertEquals("Remember to back up the NAS", snippet!!.text)
        assertEquals("NAS", snippet.text.substring(snippet.matchStart, snippet.matchEnd))
    }

    @Test
    fun `a long note is windowed around the hit and marked as cut`() {
        val body = "x".repeat(200) + " needle " + "y".repeat(200)
        val snippet = snippetFor(body, "needle")
        assertNotNull(snippet)
        assertTrue("got ${snippet!!.text.length} chars", snippet.text.length < body.length)
        assertTrue(snippet.text.startsWith("…"))
        assertTrue(snippet.text.endsWith("…"))
    }

    @Test
    fun `the highlighted range still points at the hit after windowing`() {
        val body = "some earlier context here that runs on a while, then the needle, " +
            "and a good deal of text after it as well so both ends are cut"
        val snippet = snippetFor(body, "needle")!!
        assertEquals(
            "needle",
            snippet.text.substring(snippet.matchStart, snippet.matchEnd),
        )
    }

    @Test
    fun `newlines are flattened so a snippet stays one line`() {
        val snippet = snippetFor("first line\nsecond line has the needle", "needle")!!
        assertFalse(snippet.text.contains('\n'))
        assertEquals(
            "needle",
            snippet.text.substring(snippet.matchStart, snippet.matchEnd),
        )
    }

    @Test
    fun `matching is case-insensitive and the original casing is shown`() {
        val snippet = snippetFor("Back up the NAS tonight", "nas")!!
        assertEquals("NAS", snippet.text.substring(snippet.matchStart, snippet.matchEnd))
    }

    @Test
    fun `a body that does not contain the query has no snippet`() {
        assertNull(snippetFor("nothing relevant here", "needle"))
        assertNull(snippetFor("anything", ""))
    }

    // ---------------------------------------------------------- channels

    @Test
    fun `channel search matches anywhere in the name`() {
        val hits = searchChannels(channels, "ject")
        assertEquals(listOf("Projects"), hits.map { it.channel.name })
    }

    @Test
    fun `a prefix match outranks a mere contains`() {
        val library = listOf(
            Tree.channel(1, "improvements"),
            Tree.channel(2, "pro"),
            Tree.channel(3, "projects"),
        )
        // "pro" is in all three; the two that start with it come first, shortest
        // first, and "improvements" last.
        assertEquals(
            listOf("pro", "projects", "improvements"),
            searchChannels(library, "pro").map { it.channel.name },
        )
    }

    @Test
    fun `a channel hit carries where it sits`() {
        val hit = searchChannels(channels, "NAS").single()
        assertEquals("Work / Projects", hit.pathLabel)
    }

    @Test
    fun `too short a query returns nothing`() {
        assertTrue(searchChannels(channels, "N").isEmpty())
    }

    // ------------------------------------------------------------- notes

    @Test
    fun `a note hit carries its channel, its path and its snippet`() {
        val notes = listOf(Tree.note(1, channelId = 3L, body = "Replace the NAS disks"))
        val hit = buildNoteHits(notes, channels, "NAS").single()

        assertEquals("NAS", hit.channel?.name)
        assertEquals("Work / Projects / NAS", hit.pathLabel)
        assertNotNull(hit.snippet)
    }

    @Test
    fun `a note in a channel that has since gone still shows`() {
        val notes = listOf(Tree.note(1, channelId = 999L, body = "orphaned but readable"))
        val hit = buildNoteHits(notes, channels, "orphaned").single()

        assertNull(hit.channel)
        assertEquals("Unfiled", hit.channelName)
    }

    @Test
    fun `results report whether they are empty`() {
        assertTrue(SearchResults().isEmpty)
        val populated = SearchResults(
            query = "nas",
            notes = buildNoteHits(
                listOf(Tree.note(1, 3L, "NAS")),
                channels,
                "nas",
            ),
        )
        assertFalse(populated.isEmpty)
        assertEquals(1, populated.total)
    }
}
