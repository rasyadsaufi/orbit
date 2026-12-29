package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.AttachmentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Timestamps, sizes and durations.
 *
 * The *shape* of a timestamp is tested; the clock format is not, because that
 * belongs to the device's locale and asserting it here would only prove which
 * machine ran the test.
 */
class NoteFormatTest {

    private val today = LocalDate.of(2026, 9, 24)

    private fun millisOn(date: LocalDate, hour: Int = 18, minute: Int = 32): Long =
        date.atTime(LocalTime.of(hour, minute))
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    // ------------------------------------------------------- timestamps

    @Test
    fun `today, yesterday, this year and older are told apart`() {
        assertEquals(TimestampStyle.Today, timestampStyleOf(millisOn(today), today))
        assertEquals(
            TimestampStyle.Yesterday,
            timestampStyleOf(millisOn(today.minusDays(1)), today),
        )
        assertEquals(
            TimestampStyle.ThisYear,
            timestampStyleOf(millisOn(today.minusMonths(3)), today),
        )
        assertEquals(
            TimestampStyle.Older,
            timestampStyleOf(millisOn(today.minusYears(2)), today),
        )
    }

    @Test
    fun `a late-evening note still belongs to its own day`() {
        // Local dates, so 23:55 is today and not tomorrow in UTC.
        assertEquals(
            TimestampStyle.Today,
            timestampStyleOf(millisOn(today, hour = 23, minute = 55), today),
        )
    }

    @Test
    fun `a timestamp names the day rather than showing a raw number`() {
        val label = formatNoteTimestamp(millisOn(today), today)
        assertTrue("got '$label'", label.startsWith("Today at "))
        assertFalse("no epoch leaks out", label.contains("17"))
    }

    @Test
    fun `an old note shows a date and no clock`() {
        val label = formatNoteTimestamp(millisOn(LocalDate.of(2024, 9, 24)), today)
        assertTrue("got '$label'", label.contains("2024"))
        assertFalse(label.contains(" at "))
    }

    @Test
    fun `day dividers name today and yesterday`() {
        assertEquals("Today", formatDayDivider(today, today))
        assertEquals("Yesterday", formatDayDivider(today.minusDays(1), today))
        assertTrue(formatDayDivider(today.minusDays(9), today).contains("2026"))
    }

    @Test
    fun `a short timestamp drops the day for today`() {
        val label = formatShortTimestamp(millisOn(today), today)
        assertFalse("got '$label'", label.contains("Today"))
        assertEquals("Yesterday", formatShortTimestamp(millisOn(today.minusDays(1)), today))
    }

    // -------------------------------------------------------- file sizes

    @Test
    fun `sizes read the way a phone shows them`() {
        assertEquals("512 B", formatFileSize(512))
        assertEquals("1 KB", formatFileSize(1024))
        assertEquals("1.5 MB", formatFileSize((1.5 * 1024 * 1024).toLong()))
        assertEquals("2.3 GB", formatFileSize((2.3 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun `an unknown size is a dash, not a zero`() {
        assertEquals("—", formatFileSize(0))
        assertEquals("—", formatFileSize(-5))
    }

    // --------------------------------------------------------- durations

    @Test
    fun `durations read like a player's clock`() {
        assertEquals("0:42", formatMediaDuration(42_000))
        assertEquals("3:07", formatMediaDuration(187_000))
        assertEquals("1:02:33", formatMediaDuration(3_753_000))
    }

    @Test
    fun `no duration renders as nothing at all`() {
        assertEquals("", formatMediaDuration(0))
    }

    // ------------------------------------------------------------ plurals

    @Test
    fun `note counts are pluralised`() {
        assertEquals("0 notes", noteCountLabel(0))
        assertEquals("1 note", noteCountLabel(1))
        assertEquals("14 notes", noteCountLabel(14))
    }

    // ---------------------------------------------------------- entities

    @Test
    fun `a note is edited only once its update time has really moved`() {
        val created = millisOn(today)
        assertFalse(Tree.note(1, 1, "hi", createdAt = created).isEdited)
        assertFalse(
            "a save that took half a second is not an edit",
            Tree.note(1, 1, "hi", createdAt = created, updatedAt = created + 400).isEdited,
        )
        assertTrue(
            Tree.note(1, 1, "hi", createdAt = created, updatedAt = created + 60_000).isEdited,
        )
    }

    @Test
    fun `an attachment's aspect ratio falls back to a square when unknown`() {
        assertEquals(2f, Tree.attachment(1, 1, width = 1000, height = 500).aspectRatio)
        assertEquals(1f, Tree.attachment(2, 1, width = 0, height = 0).aspectRatio)
    }

    @Test
    fun `an attachment knows which kind it is`() {
        assertTrue(Tree.attachment(1, 1, type = AttachmentType.IMAGE).isImage)
        assertTrue(
            Tree.attachment(2, 1, type = AttachmentType.VIDEO, path = "videos/2.mp4").isVideo,
        )
    }

    // ------------------------------------------------- what a delete takes with it

    @Test
    fun `a note with nothing attached warns only that it cannot be undone`() {
        assertEquals(
            "It is removed from this channel. This cannot be undone.",
            deleteNoteMessage(attachments = 0, marks = 0),
        )
        // A mark count without an attachment is impossible, and saying nothing
        // about it is better than inventing a sentence for it.
        assertEquals(
            deleteNoteMessage(attachments = 0, marks = 0),
            deleteNoteMessage(attachments = 0, marks = 9),
        )
    }

    @Test
    fun `attachments are counted and the originals are promised back`() {
        assertTrue(
            deleteNoteMessage(attachments = 1, marks = 0).contains("its attachment."),
        )
        assertTrue(
            deleteNoteMessage(attachments = 3, marks = 0).contains("its 3 attachments."),
        )
        assertTrue(
            deleteNoteMessage(attachments = 3, marks = 0)
                .contains("Your originals in the gallery are untouched."),
        )
    }

    @Test
    fun `marks on a document get their own warning`() {
        // The attachment is a copy of a file the user still has. The marks are
        // the only copy of work done inside Orbit, so they are named.
        val message = deleteNoteMessage(attachments = 2, marks = 47)
        assertTrue(message, message.contains("its 2 attachments"))
        assertTrue(message, message.contains("the 47 marks you have drawn on it"))
    }

    @Test
    fun `one mark reads as one mark`() {
        assertTrue(
            deleteNoteMessage(attachments = 1, marks = 1)
                .contains("the one mark you have drawn on it"),
        )
    }

    @Test
    fun `an unannotated document says nothing about marks`() {
        val message = deleteNoteMessage(attachments = 1, marks = 0)
        assertFalse(message, message.contains("mark"))
    }
}
