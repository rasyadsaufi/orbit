package com.squid.orbit.feature.notes.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs

/**
 * How a note says when it happened, and how a file says how big it is.
 *
 * ## No raw epochs, and no invented clock convention
 *
 * Times are rendered with the device's own locale and zone. A phone set to a
 * 24-hour clock gets `18:32`, one set to 12-hour gets `6:32 PM` — the app has no
 * opinion about which is correct, because it is not the app's decision.
 *
 * The *shape* of the label is this module's decision, and it is separated into
 * [timestampStyleOf] so that decision can be tested without dragging a locale
 * into the test.
 */

internal val NotesZone: ZoneId get() = ZoneId.systemDefault()

/** Which form a timestamp takes. Recent things get a clock; old things get a date. */
enum class TimestampStyle { Today, Yesterday, ThisYear, Older }

fun timestampStyleOf(millis: Long, now: LocalDate = LocalDate.now(NotesZone)): TimestampStyle {
    val date = Instant.ofEpochMilli(millis).atZone(NotesZone).toLocalDate()
    return when {
        date == now -> TimestampStyle.Today
        date == now.minusDays(1) -> TimestampStyle.Yesterday
        date.year == now.year -> TimestampStyle.ThisYear
        else -> TimestampStyle.Older
    }
}

private val ShortTime: DateTimeFormatter
    get() = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

private val DayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private val DayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
private val FullDay = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault())

private fun dateTimeOf(millis: Long): LocalDateTime =
    Instant.ofEpochMilli(millis).atZone(NotesZone).toLocalDateTime()

/** `Today at 6:32 PM`, `Yesterday at 09:10`, `24 Sep at 14:02`, `24 Sep 2024`. */
fun formatNoteTimestamp(millis: Long, now: LocalDate = LocalDate.now(NotesZone)): String {
    val moment = dateTimeOf(millis)
    val time = moment.toLocalTime().format(ShortTime)
    return when (timestampStyleOf(millis, now)) {
        TimestampStyle.Today -> "Today at $time"
        TimestampStyle.Yesterday -> "Yesterday at $time"
        TimestampStyle.ThisYear -> "${moment.toLocalDate().format(DayMonth)} at $time"
        TimestampStyle.Older -> moment.toLocalDate().format(DayMonthYear)
    }
}

/** The label on the divider that separates one day of notes from the next. */
fun formatDayDivider(date: LocalDate, now: LocalDate = LocalDate.now(NotesZone)): String = when {
    date == now -> "Today"
    date == now.minusDays(1) -> "Yesterday"
    else -> date.format(FullDay)
}

/** Compact form for a search result or a channel header. */
fun formatShortTimestamp(millis: Long, now: LocalDate = LocalDate.now(NotesZone)): String {
    val moment = dateTimeOf(millis)
    return when (timestampStyleOf(millis, now)) {
        TimestampStyle.Today -> moment.toLocalTime().format(ShortTime)
        TimestampStyle.Yesterday -> "Yesterday"
        TimestampStyle.ThisYear -> moment.toLocalDate().format(DayMonth)
        TimestampStyle.Older -> moment.toLocalDate().format(DayMonthYear)
    }
}

fun localDateOf(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(NotesZone).toLocalDate()

/**
 * A file size a person can read.
 *
 * Binary units with decimal names, which is what every phone shows: 1 MB here is
 * 1,048,576 bytes. Consistency with the rest of the device matters more than
 * standards-body correctness for a number whose whole job is "is this video
 * going to be a problem".
 */
fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "—"
    val units = listOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    val decimals = when {
        unit == 0 -> 0
        value >= 100 -> 0
        value >= 10 -> 1
        else -> 1
    }
    return "${trimNumber(value, decimals)} ${units[unit]}"
}

/** `0:42`, `3:07`, `1:02:33` — the form a video player uses. */
fun formatMediaDuration(millis: Long): String {
    if (millis <= 0L) return ""
    val totalSeconds = millis / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "$hours:${pad(minutes)}:${pad(seconds)}"
    } else {
        "$minutes:${pad(seconds)}"
    }
}

private fun pad(value: Long): String = value.toString().padStart(2, '0')

private fun trimNumber(value: Double, decimals: Int): String {
    val text = String.format(Locale.US, "%.${decimals}f", abs(value))
    if (!text.contains('.')) return text
    return text.trimEnd('0').trimEnd('.')
}

/** `1 note` / `14 notes` — English plurals in one place. */
fun noteCountLabel(count: Int): String = "$count ${if (count == 1) "note" else "notes"}"

/**
 * What deleting a note takes with it, said before it happens.
 *
 * ## Why the marks are named separately
 *
 * "Along with its 2 attachments" is true of an annotated PDF and still not
 * enough warning. The attachment is a copy of a file the user still has; the
 * marks on it are the only copy of work they did inside Orbit, possibly a term's
 * worth of it, and nothing else in the app will say so. So a document's marks
 * get their own clause whenever there are any.
 *
 * ## Why this is here rather than in the sheet
 *
 * It is the one piece of this confirmation with branches, and a branch worth
 * getting right is a branch worth testing. The sheet that shows it is a Compose
 * file, which no test in this project can compile.
 */
fun deleteNoteMessage(attachments: Int, marks: Int): String {
    if (attachments <= 0) return "It is removed from this channel. This cannot be undone."

    val files = if (attachments == 1) "its attachment" else "its $attachments attachments"
    val ink = when {
        marks <= 0 -> ""
        marks == 1 -> " and the one mark you have drawn on it"
        else -> " and the $marks marks you have drawn on it"
    }
    return "It is removed from this channel, along with the app's copies of " +
        "$files$ink. Your originals in the gallery are untouched."
}
