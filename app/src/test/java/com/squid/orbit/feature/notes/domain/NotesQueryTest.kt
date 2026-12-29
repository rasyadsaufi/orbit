package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiNotesMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.data.Event
import com.squid.orbit.feature.notes.data.Note
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Finding notes and listing events, from what is actually in the database.
 *
 * ## What is really being protected
 *
 * That nothing is invented. A note result is a row the SQL `LIKE` matched, with
 * an excerpt cut from its real body by `snippetFor`; an event result is a row
 * whose `eventDate` fell inside a window Orbit computed. There is no step in
 * either path where a plausible-looking note could appear, because there is no
 * step where text is generated at all — the model's entire contribution is the
 * word to search for.
 */
class NotesQueryTest {

    private val today = LocalDate.of(2026, 10, 15)

    private val work = Channel(id = 1, name = "Work")
    private val personal = Channel(id = 2, name = "Personal")
    private val channels = listOf(work, personal)

    private val notes = listOf(
        Note(id = 1, channelId = 1, body = "Interview preparation: read the JD again"),
        Note(id = 2, channelId = 1, body = "Documents to bring to the interview"),
        Note(id = 3, channelId = 2, body = "Beli susu dan roti"),
    )

    private fun event(id: Long, title: String, date: LocalDate, minute: Int? = null, channelId: Long? = null) =
        Event(
            id = id,
            title = title,
            eventDate = date.toEpochDay(),
            eventTime = minute,
            channelId = channelId,
        )

    private val events = listOf(
        // 15 Oct 2026 is a Thursday; the Monday week is 12–18 Oct.
        event(1, "Project meeting", LocalDate.of(2026, 10, 12), 10 * 60),
        event(2, "Dentist", LocalDate.of(2026, 10, 15), 15 * 60),
        event(3, "All-day offsite", LocalDate.of(2026, 10, 15)),
        event(4, "Next month thing", LocalDate.of(2026, 11, 3), 9 * 60),
        event(5, "Last week thing", LocalDate.of(2026, 10, 5), 9 * 60),
    )

    private fun ask(
        metric: AiNotesMetric,
        text: String? = null,
        period: AiQueryPeriod? = null,
        channel: String? = null,
        noteRows: List<Note> = notes,
    ) = NotesQueryEngine.answer(
        AiAction.QueryNotes(metric, text, period, channel),
        noteRows,
        events,
        channels,
        today,
    )

    private fun answered(outcome: NotesQueryOutcome): NotesQueryResult =
        (outcome as NotesQueryOutcome.Answered).result

    // ---------------------------------------------------------- note search

    @Test
    fun `cari note pasal interview returns the real matches`() {
        // The two rows whose bodies contain the word. The third does not, and
        // nothing invents a third match.
        val matched = notes.filter { it.body.contains("interview", ignoreCase = true) }
        val result = answered(ask(AiNotesMetric.NotesSearch, text = "interview", noteRows = matched))

        assertEquals(2, result.totalMatches)
        assertEquals(listOf(1L, 2L), result.notes.map { it.note.id })
    }

    @Test
    fun `every result carries a real excerpt from the real body`() {
        val matched = notes.filter { it.body.contains("interview", ignoreCase = true) }
        val result = answered(ask(AiNotesMetric.NotesSearch, text = "interview", noteRows = matched))

        for (hit in result.notes) {
            val snippet = hit.snippet
            assertTrue("no excerpt for note ${hit.note.id}", snippet != null)
            // The excerpt is a substring of the stored note, not a summary of it.
            assertTrue(
                "excerpt is not from the note body",
                plainNoteText(hit.note.body).contains(snippet!!.text.trim().trim('…')),
            )
        }
    }

    @Test
    fun `a search that matches nothing is empty, not approximated`() {
        val result = answered(ask(AiNotesMetric.NotesSearch, text = "kangaroo", noteRows = emptyList()))
        assertTrue(result.isEmpty)
        assertEquals(0, result.totalMatches)
        assertTrue(result.notes.isEmpty())
    }

    @Test
    fun `a search with no text is refused`() {
        val outcome = ask(AiNotesMetric.NotesSearch)
        assertEquals(
            NotesQueryUnanswerable.NoSearchText,
            (outcome as NotesQueryOutcome.Unanswerable).why,
        )
    }

    @Test
    fun `a one-letter search is refused by Notes' own rule`() {
        // `isSearchable` is the Notes module's minimum, reused rather than
        // restated, so the AI path and the search screen agree.
        val outcome = ask(AiNotesMetric.NotesSearch, text = "a")
        assertEquals(
            NotesQueryUnanswerable.SearchTooShort,
            (outcome as NotesQueryOutcome.Unanswerable).why,
        )
        assertFalse(NotesQueryEngine.isUsableSearch("a"))
        assertTrue(NotesQueryEngine.isUsableSearch("ic"))
    }

    @Test
    fun `a search is never windowed, whatever period was said`() {
        // Scoping a search to this month would hide the note somebody is
        // looking for and show them an empty result instead.
        val matched = notes.filter { it.body.contains("interview", ignoreCase = true) }
        val result = answered(
            ask(AiNotesMetric.NotesSearch, text = "interview", period = AiQueryPeriod.Today, noteRows = matched),
        )
        assertNull(result.range)
        assertEquals(2, result.totalMatches)
    }

    @Test
    fun `the default for a search is all time`() {
        assertEquals(AiQueryPeriod.AllTime, NotesQueryEngine.defaultFor(AiNotesMetric.NotesSearch))
    }

    // --------------------------------------------------------------- events

    @Test
    fun `apa event aku minggu ni is the exact week, nothing outside it`() {
        val result = answered(ask(AiNotesMetric.EventsList))
        assertEquals(AiQueryPeriod.ThisWeek, result.period)
        assertEquals(LocalDate.of(2026, 10, 12), result.range?.start)
        assertEquals(LocalDate.of(2026, 10, 18), result.range?.endInclusive)
        // The 5 Oct and 3 Nov rows are outside and do not appear.
        assertEquals(listOf(1L, 3L, 2L), result.events.map { it.id })
    }

    @Test
    fun `events are ordered by day, all-day first, then by time`() {
        // The order the Events screen uses, restated from `groupEvents`.
        val result = answered(ask(AiNotesMetric.EventsList))
        val sameDay = result.events.filter { it.eventDate == LocalDate.of(2026, 10, 15).toEpochDay() }
        assertEquals(listOf(3L, 2L), sameDay.map { it.id })
    }

    @Test
    fun `event esok is tomorrow only`() {
        val tomorrow = answered(ask(AiNotesMetric.EventsList, period = AiQueryPeriod.Tomorrow))
        assertEquals(LocalDate.of(2026, 10, 16), tomorrow.range?.start)
        assertTrue(tomorrow.range!!.isSingleDay)
        assertTrue(tomorrow.events.isEmpty())
    }

    @Test
    fun `nothing scheduled is empty rather than invented`() {
        val result = answered(ask(AiNotesMetric.EventsList, period = AiQueryPeriod.Yesterday))
        assertTrue(result.isEmpty)
        assertTrue(result.events.isEmpty())
    }

    @Test
    fun `an all-time event list is not windowed`() {
        val result = answered(ask(AiNotesMetric.EventsList, period = AiQueryPeriod.AllTime))
        assertNull(result.range)
        assertEquals(events.size, result.totalMatches)
    }

    // ------------------------------------------------------------ channels

    @Test
    fun `a channel that does not exist is refused`() {
        val outcome = ask(AiNotesMetric.EventsList, channel = "Dapur")
        val no = outcome as NotesQueryOutcome.Unanswerable
        assertEquals(NotesQueryUnanswerable.UnknownChannel, no.why)
        assertEquals("Dapur", no.said)
    }

    @Test
    fun `a named channel narrows the event list`() {
        val scoped = NotesQueryEngine.answer(
            AiAction.QueryNotes(AiNotesMetric.EventsList, period = AiQueryPeriod.AllTime, channel = "Work"),
            notes,
            listOf(event(9, "Work thing", LocalDate.of(2026, 10, 14), 9 * 60, channelId = 1)) + events,
            channels,
            today,
        )
        val result = answered(scoped)
        assertEquals(work.id, result.channel?.id)
        assertEquals(listOf(9L), result.events.map { it.id })
    }

    // -------------------------------------------------------------- preview

    @Test
    fun `a preview is the note's own words, flattened and trimmed`() {
        val preview = notePreview("- [ ] ayam\n- [ ] ikan", max = 40)
        assertFalse(preview.contains("- [ ]"))
        assertTrue(preview.contains("ayam"))
        assertTrue(preview.length <= 40)
    }

    // ------------------------------------------------------------ read only

    @Test
    fun `running a query changes nothing`() {
        val beforeNotes = notes.map { it.copy() }
        val beforeEvents = events.map { it.copy() }
        for (metric in AiNotesMetric.entries) {
            ask(metric, text = "interview")
            ask(metric, period = AiQueryPeriod.AllTime)
        }
        assertEquals(beforeNotes, notes)
        assertEquals(beforeEvents, events)
    }
}
