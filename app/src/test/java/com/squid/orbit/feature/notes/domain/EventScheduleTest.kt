package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * The rules about time, checked at every boundary that matters.
 *
 * Every test here stands at a fixed moment rather than reading the clock, which
 * is why "does an all-day event survive until midnight" is a question that can
 * be asked at all. A test that called `now()` would pass all day and then fail
 * for four hours a year, on somebody else's machine.
 */
class EventScheduleTest {

    private val today: LocalDate = LocalDate.of(2026, 9, 28)
    private val nowMorning: LocalDateTime = today.atTime(8, 0)

    private fun event(
        id: Long = 1,
        title: String = "SPNB Interview",
        date: LocalDate = today,
        time: LocalTime? = null,
        location: String? = null,
        channelId: Long? = null,
        completed: Boolean = false,
        completedAt: Long? = null,
    ) = Event(
        id = id,
        title = title,
        eventDate = date.toEpochDay(),
        eventTime = time?.let { it.hour * 60 + it.minute },
        location = location,
        details = null,
        channelId = channelId,
        completed = completed,
        completedAt = completedAt,
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_000_000L,
    )

    // ------------------------------------------------------- classification

    @Test
    fun `a timed event later today is upcoming`() {
        val interview = event(time = LocalTime.of(9, 30))
        assertEquals(EventBucket.Upcoming, bucketOf(interview, nowMorning))
    }

    @Test
    fun `a timed event is upcoming right up to its minute, and past after it`() {
        val interview = event(time = LocalTime.of(9, 30))
        assertEquals(EventBucket.Upcoming, bucketOf(interview, today.atTime(9, 29)))
        // "Now or in the future" — at exactly 9:30 the interview is happening,
        // not missed.
        assertEquals(EventBucket.Past, bucketOf(interview, today.atTime(9, 30)))
        assertEquals(EventBucket.Past, bucketOf(interview, today.atTime(9, 31)))
    }

    @Test
    fun `an event on a future date is upcoming whatever the time of day`() {
        val exhibition = event(date = LocalDate.of(2026, 10, 12))
        assertEquals(EventBucket.Upcoming, bucketOf(exhibition, today.atTime(23, 59)))
    }

    @Test
    fun `an event on a past date is past, not quietly completed`() {
        val missed = event(date = today.minusDays(8))
        assertEquals(EventBucket.Past, bucketOf(missed, nowMorning))
        assertFalse(missed.completed)
    }

    // ----------------------------------------------------- the all-day rule

    @Test
    fun `an all-day event stays upcoming for the whole of its day`() {
        val allDay = event()
        // Every hour of the 28th, including the last minute of it.
        for (hour in 0..23) {
            assertEquals(
                "at $hour:00",
                EventBucket.Upcoming,
                bucketOf(allDay, today.atTime(hour, 0)),
            )
        }
        assertEquals(EventBucket.Upcoming, bucketOf(allDay, today.atTime(23, 59)))
    }

    @Test
    fun `an all-day event becomes past when the next day begins`() {
        val allDay = event()
        assertEquals(
            EventBucket.Past,
            bucketOf(allDay, today.plusDays(1).atStartOfDay()),
        )
    }

    @Test
    fun `a missing time is not midnight`() {
        // The bug this exists to prevent: treating null as 00:00 would make an
        // event dated today already past by one minute after midnight.
        val allDay = event()
        val midnightPlusOne = today.atTime(0, 1)
        assertEquals(EventBucket.Upcoming, bucketOf(allDay, midnightPlusOne))

        val atMidnight = event(time = LocalTime.MIDNIGHT)
        assertEquals(EventBucket.Past, bucketOf(atMidnight, midnightPlusOne))
    }

    // ------------------------------------------------------- completion

    @Test
    fun `a completed event is completed whether its date has passed or not`() {
        val doneOld = event(date = today.minusDays(3), completed = true, completedAt = 1L)
        val doneFuture = event(date = today.plusDays(3), completed = true, completedAt = 1L)
        assertEquals(EventBucket.Completed, bucketOf(doneOld, nowMorning))
        assertEquals(EventBucket.Completed, bucketOf(doneFuture, nowMorning))
    }

    @Test
    fun `reopening puts an event back where the calendar says it belongs`() {
        val stored = event(date = today.plusDays(2), completed = true, completedAt = 1L)
        assertEquals(EventBucket.Completed, bucketOf(stored, nowMorning))

        // What the repository does on reopen: the flag and the timestamp both go.
        val reopened = stored.copy(completed = false, completedAt = null)
        assertEquals(EventBucket.Upcoming, bucketOf(reopened, nowMorning))

        val reopenedMissed = stored.copy(
            eventDate = today.minusDays(2).toEpochDay(),
            completed = false,
            completedAt = null,
        )
        assertEquals(EventBucket.Past, bucketOf(reopenedMissed, nowMorning))
    }

    @Test
    fun `nothing in here ever completes an event on its own`() {
        val everything = listOf(
            event(id = 1, date = today.minusDays(40)),
            event(id = 2, date = today, time = LocalTime.of(1, 0)),
            event(id = 3, date = today.plusDays(1)),
        )
        val sections = groupEvents(everything, nowMorning)
        assertTrue(sections.completed.isEmpty())
        assertEquals(3, sections.upcoming.size + sections.past.size)
    }

    // ------------------------------------------------------------ sorting

    @Test
    fun `upcoming is nearest first`() {
        val events = listOf(
            event(id = 1, date = today.plusDays(30), title = "far"),
            event(id = 2, date = today.plusDays(1), title = "near"),
            event(id = 3, date = today.plusDays(7), title = "middle"),
        )
        assertEquals(
            listOf("near", "middle", "far"),
            groupEvents(events, nowMorning).upcoming.map { it.title },
        )
    }

    @Test
    fun `two things on the same day sort by time, and an all-day one leads`() {
        val day = today.plusDays(2)
        val events = listOf(
            event(id = 1, date = day, time = LocalTime.of(14, 0), title = "afternoon"),
            event(id = 2, date = day, title = "all day"),
            event(id = 3, date = day, time = LocalTime.of(9, 30), title = "morning"),
        )
        assertEquals(
            listOf("all day", "morning", "afternoon"),
            groupEvents(events, nowMorning).upcoming.map { it.title },
        )
    }

    @Test
    fun `past is most recently missed first`() {
        val events = listOf(
            event(id = 1, date = today.minusDays(30), title = "long gone"),
            event(id = 2, date = today.minusDays(1), title = "yesterday"),
            event(id = 3, date = today.minusDays(6), title = "last week"),
        )
        assertEquals(
            listOf("yesterday", "last week", "long gone"),
            groupEvents(events, nowMorning).past.map { it.title },
        )
    }

    @Test
    fun `completed sorts by when it was ticked, newest first`() {
        val events = listOf(
            event(id = 1, title = "first", completed = true, completedAt = 1_000L),
            event(id = 2, title = "third", completed = true, completedAt = 3_000L),
            event(id = 3, title = "second", completed = true, completedAt = 2_000L),
        )
        assertEquals(
            listOf("third", "second", "first"),
            groupEvents(events, nowMorning).completed.map { it.title },
        )
    }

    @Test
    fun `a completed event with no timestamp falls to the bottom, not the top`() {
        val events = listOf(
            event(id = 1, title = "broken", completed = true, completedAt = null),
            event(id = 2, title = "real", completed = true, completedAt = 5_000L),
        )
        assertEquals(
            listOf("real", "broken"),
            groupEvents(events, nowMorning).completed.map { it.title },
        )
    }

    @Test
    fun `every event lands in exactly one section`() {
        val events = (1..12).map { index ->
            event(
                id = index.toLong(),
                date = today.plusDays((index - 6).toLong()),
                time = if (index % 2 == 0) LocalTime.of(10, 0) else null,
                completed = index % 5 == 0,
                completedAt = if (index % 5 == 0) index * 100L else null,
            )
        }
        val sections = groupEvents(events, nowMorning)
        assertEquals(12, sections.total)
        val ids = (sections.upcoming + sections.past + sections.completed).map { it.id }
        assertEquals(12, ids.toSet().size)
    }

    // -------------------------------------------------------- what is next

    @Test
    fun `the next event is the first upcoming one, and null when there is none`() {
        val events = listOf(
            event(id = 1, date = today.plusDays(9), title = "later"),
            event(id = 2, date = today.plusDays(2), title = "sooner"),
            event(id = 3, date = today.minusDays(2), title = "missed"),
        )
        assertEquals("sooner", nextEvent(events, nowMorning)?.title)
        assertNull(nextEvent(emptyList(), nowMorning))
        assertNull(nextEvent(listOf(event(date = today.minusDays(1))), nowMorning))
    }

    @Test
    fun `a completed event is never what is next, even if it is soonest`() {
        val events = listOf(
            event(id = 1, date = today.plusDays(1), title = "done", completed = true, completedAt = 1L),
            event(id = 2, date = today.plusDays(4), title = "still to do"),
        )
        assertEquals("still to do", nextEvent(events, nowMorning)?.title)
    }

    // ------------------------------------------------------ nullable fields

    @Test
    fun `an event needs nothing but a title and a day`() {
        val bare = event(time = null, location = null, channelId = null)
        assertFalse(bare.hasTime)
        assertFalse(bare.hasLocation)
        assertNull(bare.channelId)
        assertFalse(bare.hasDetails)
        // And it still classifies, sorts and formats.
        assertEquals(EventBucket.Upcoming, bucketOf(bare, nowMorning))
        assertEquals("Today", formatEventWhen(bare, today))
    }

    @Test
    fun `a location and a channel are carried, not required`() {
        val full = event(
            time = LocalTime.of(9, 30),
            location = "Saujana Resort, Shah Alam",
            channelId = 7L,
        )
        assertTrue(full.hasLocation)
        assertEquals("Saujana Resort, Shah Alam", full.location)
        assertEquals(7L, full.channelId)
    }

    // --------------------------------------------------------- date labels

    @Test
    fun `today, tomorrow and yesterday are named rather than dated`() {
        assertEquals(EventDayStyle.Today, eventDayStyleOf(today.toEpochDay(), today))
        assertEquals(EventDayStyle.Tomorrow, eventDayStyleOf(today.plusDays(1).toEpochDay(), today))
        assertEquals(EventDayStyle.Yesterday, eventDayStyleOf(today.minusDays(1).toEpochDay(), today))
        assertEquals(EventDayStyle.Other, eventDayStyleOf(today.plusDays(2).toEpochDay(), today))
        assertEquals(EventDayStyle.Other, eventDayStyleOf(today.minusDays(2).toEpochDay(), today))

        assertEquals("Today", formatEventDay(today.toEpochDay(), today))
        assertEquals("Tomorrow", formatEventDay(today.plusDays(1).toEpochDay(), today))
        assertEquals("Yesterday", formatEventDay(today.minusDays(1).toEpochDay(), today))
    }

    @Test
    fun `a date far off carries its year`() {
        val label = formatEventDay(LocalDate.of(2026, 10, 12).toEpochDay(), today)
        assertTrue(label, label.contains("2026"))
        assertTrue(label, label.contains("12"))
    }

    @Test
    fun `a time joins the day with a middle dot, and is absent when there is none`() {
        val timed = event(time = LocalTime.of(9, 30))
        val line = formatEventWhen(timed, today)
        assertTrue(line, line.startsWith("Today · "))
        assertTrue(line, line.contains("9"))
        assertTrue(line, line.contains("30"))

        assertEquals("Today", formatEventWhen(event(), today))
    }

    @Test
    fun `the completion line says when, in the same words`() {
        val nowMillis = today.atTime(12, 0).atZone(EventsZone).toInstant().toEpochMilli()
        assertEquals("Completed today", formatCompletedWhen(nowMillis, today))

        val yesterday = today.minusDays(1).atTime(12, 0)
            .atZone(EventsZone).toInstant().toEpochMilli()
        assertEquals("Completed yesterday", formatCompletedWhen(yesterday, today))

        assertEquals("Completed", formatCompletedWhen(null, today))
    }

    // -------------------------------------------------------- input tidying

    @Test
    fun `a title loses its stray whitespace and keeps its words`() {
        assertEquals("SPNB Interview", sanitiseEventTitle("  SPNB   Interview  "))
        assertEquals("SPNB Interview", sanitiseEventTitle("SPNB\nInterview"))
        assertEquals("MITEC Exhibition", sanitiseEventTitle("MITEC\tExhibition"))
    }

    @Test
    fun `a title that is only whitespace is not storable`() {
        assertFalse(isStorableEventTitle(""))
        assertFalse(isStorableEventTitle("   "))
        assertFalse(isStorableEventTitle("\n\t "))
        assertTrue(isStorableEventTitle("x"))
    }

    @Test
    fun `a very long title is capped rather than refused`() {
        val long = "a".repeat(400)
        assertEquals(EventTitleMaxLength, sanitiseEventTitle(long).length)
        assertTrue(isStorableEventTitle(long))
    }

    @Test
    fun `details keep their paragraphs but lose the runs of blank lines`() {
        val written = "Bring certificates.\n\n\n\nArrive 15 minutes early.\n\n"
        assertEquals(
            "Bring certificates.\n\nArrive 15 minutes early.",
            sanitiseEventDetails(written),
        )
    }

    @Test
    fun `details survive windows line endings`() {
        assertEquals("one\n\ntwo", sanitiseEventDetails("one\r\n\r\ntwo\r\n"))
    }

    @Test
    fun `non-ascii titles are left alone`() {
        assertEquals("Temu duga SPNB", sanitiseEventTitle("Temu duga SPNB"))
        assertEquals("Majlis Ilmu 2026", sanitiseEventTitle("  Majlis  Ilmu 2026 "))
    }

    // ------------------------------------------------------- minute maths

    @Test
    fun `minutes and times convert both ways`() {
        assertEquals(570, minutesOf(LocalTime.of(9, 30)))
        assertEquals(0, minutesOf(LocalTime.MIDNIGHT))
        assertEquals(23 * 60 + 59, minutesOf(LocalTime.of(23, 59)))
        assertEquals(LocalTime.of(9, 30), minuteOfDay(570))
        assertEquals(LocalTime.of(14, 0), minuteOfDay(840))
    }

    @Test
    fun `a nonsense minute is clamped rather than thrown`() {
        // Nothing should ever write one, but a corrupted row must not crash a list.
        assertEquals(LocalTime.of(23, 59), minuteOfDay(99_999))
        assertEquals(LocalTime.of(0, 0), minuteOfDay(-5))
    }

    @Test
    fun `the window of a timed event is its start, and of an all-day one the next midnight`() {
        val timed = event(time = LocalTime.of(9, 30))
        assertEquals(today.atTime(9, 30), eventStart(timed))
        assertEquals(today.atTime(9, 30), endOfWindow(timed))

        val allDay = event()
        assertEquals(today.atStartOfDay(), eventStart(allDay))
        assertEquals(today.plusDays(1).atStartOfDay(), endOfWindow(allDay))
    }
}
