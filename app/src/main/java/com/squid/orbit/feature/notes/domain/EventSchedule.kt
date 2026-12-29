package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.Event
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Where a dated thing belongs, and how it says when it is.
 *
 * Every decision about time in the Events feature is here, in plain Kotlin with
 * no Android and no database, for the same reason the archiver is: this is the
 * part that is easy to get subtly wrong and impossible to notice, and it should
 * be provable at a desk rather than discovered on a phone at 11pm on the wrong
 * side of a month boundary.
 *
 * ## The three rules worth stating out loud
 *
 * 1. **Nothing completes itself.** A date going past moves an event from
 *    Upcoming to Past. It never ticks it. The thing you missed is precisely the
 *    thing you most need to still see, and an app that quietly files it as done
 *    is lying to you about your own week.
 * 2. **A day with no time is a whole day.** An event on the 28th with no clock
 *    time stays Upcoming for all of the 28th, in the phone's current zone, and
 *    becomes Past when the 29th begins — not at one minute past midnight on the
 *    28th, which is what treating a missing time as `00:00` would do.
 * 3. **Now is passed in.** No function here reads the clock on its own. The
 *    screen reads it once and hands it down, so a list cannot classify its first
 *    card against one instant and its last against another, and so a test can
 *    stand at any moment in history it likes.
 */

/** Which section of the Events screen an event belongs to. */
enum class EventBucket { Upcoming, Past, Completed }

/** How an event's day should be named, before a locale is involved. */
enum class EventDayStyle { Today, Tomorrow, Yesterday, Other }

/** The current zone, read once per question rather than cached at class-load. */
internal val EventsZone get() = NotesZone

// ------------------------------------------------------------- classification

/**
 * The moment an event begins, or the start of its day when it has no time.
 *
 * Only meaningful next to [endOfWindow]; on its own it would make an all-day
 * event look like a midnight appointment.
 */
fun eventStart(event: Event): LocalDateTime {
    val date = LocalDate.ofEpochDay(event.eventDate)
    val minute = event.eventTime
    return if (minute == null) date.atStartOfDay() else date.atTime(minuteOfDay(minute))
}

/**
 * The instant after which an event counts as missed.
 *
 * A timed event is past the moment it starts; an all-day event is past only when
 * its day is over. That asymmetry is rule 2, and it lives in this one function
 * so nothing else has to remember it.
 */
fun endOfWindow(event: Event): LocalDateTime {
    val date = LocalDate.ofEpochDay(event.eventDate)
    val minute = event.eventTime
    return if (minute == null) date.plusDays(1).atStartOfDay() else date.atTime(minuteOfDay(minute))
}

/**
 * Which section this event belongs in, given the current local time.
 *
 * Completion wins over the date: a completed event is Completed whether it
 * happened last week or is booked for next month, because "done" is a statement
 * about the event and "past" is only a statement about the calendar.
 */
fun bucketOf(event: Event, now: LocalDateTime): EventBucket = when {
    event.completed -> EventBucket.Completed
    now.isBefore(endOfWindow(event)) -> EventBucket.Upcoming
    else -> EventBucket.Past
}

/** The three sections, each already in the order it should be drawn. */
data class EventSections(
    val upcoming: List<Event> = emptyList(),
    val past: List<Event> = emptyList(),
    val completed: List<Event> = emptyList(),
) {
    val isEmpty: Boolean get() = upcoming.isEmpty() && past.isEmpty() && completed.isEmpty()
    val total: Int get() = upcoming.size + past.size + completed.size
}

/**
 * Splits and sorts one list of events into the three sections.
 *
 * Sorting per section, and why each is what it is:
 *
 * - **Upcoming** — soonest first, because the next thing is the thing you opened
 *   the screen to see. Within a day, an all-day event sorts above a timed one:
 *   it covers the whole of that day, including the hours before the appointment.
 * - **Past** — most recently missed first, which is the reverse of the same key.
 *   The thing that slipped yesterday is more actionable than the thing that
 *   slipped in March.
 * - **Completed** — by when it was ticked, newest first, so the list reads as a
 *   record of what you have been doing. An event whose `completedAt` is somehow
 *   missing falls to the bottom rather than to the top.
 */
fun groupEvents(events: List<Event>, now: LocalDateTime): EventSections {
    val byBucket = events.groupBy { bucketOf(it, now) }
    return EventSections(
        upcoming = byBucket[EventBucket.Upcoming].orEmpty()
            .sortedWith(compareBy({ it.eventDate }, { it.eventTime ?: -1 }, { it.id })),
        past = byBucket[EventBucket.Past].orEmpty()
            .sortedWith(
                compareByDescending<Event> { it.eventDate }
                    .thenByDescending { it.eventTime ?: -1 }
                    .thenByDescending { it.id },
            ),
        completed = byBucket[EventBucket.Completed].orEmpty()
            .sortedWith(
                compareByDescending<Event> { it.completedAt ?: Long.MIN_VALUE }
                    .thenByDescending { it.id },
            ),
    )
}

/**
 * The next thing coming up, or null.
 *
 * Exists now, unused by any screen, so that the Home tile this is heading
 * towards is one call rather than a schema change. It is the first of
 * [groupEvents]' upcoming list, by exactly the same rules, so Home and Events
 * can never disagree about what is next.
 */
fun nextEvent(events: List<Event>, now: LocalDateTime): Event? =
    groupEvents(events, now).upcoming.firstOrNull()

// ---------------------------------------------------------------- formatting

/**
 * Today, tomorrow, yesterday, or none of those.
 *
 * Separated from the string so the decision can be tested without a locale in
 * the room — the same split `NoteFormat` makes, for the same reason.
 */
fun eventDayStyleOf(epochDay: Long, today: LocalDate): EventDayStyle {
    val date = LocalDate.ofEpochDay(epochDay)
    return when (date) {
        today -> EventDayStyle.Today
        today.plusDays(1) -> EventDayStyle.Tomorrow
        today.minusDays(1) -> EventDayStyle.Yesterday
        else -> EventDayStyle.Other
    }
}

private val DayMonthYear get() = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
private val FullDate get() = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault())
private val ShortTime get() = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

/** `28 Sep 2026`, or `Today` / `Tomorrow` / `Yesterday` when it is one of those. */
fun formatEventDay(epochDay: Long, today: LocalDate): String =
    when (eventDayStyleOf(epochDay, today)) {
        EventDayStyle.Today -> "Today"
        EventDayStyle.Tomorrow -> "Tomorrow"
        EventDayStyle.Yesterday -> "Yesterday"
        EventDayStyle.Other -> LocalDate.ofEpochDay(epochDay).format(DayMonthYear)
    }

/**
 * `9:30 AM` or `09:30`, whichever the phone is set to.
 *
 * The app has no opinion about 12- versus 24-hour clocks; that is a setting its
 * owner already made somewhere else.
 */
fun formatEventTime(minutesPastMidnight: Int): String =
    minuteOfDay(minutesPastMidnight).format(ShortTime)

/**
 * The line under an event's title: `Today · 9:30 AM`, `Tomorrow`, `28 Sep 2026`.
 *
 * The separator is a middle dot rather than a comma or a dash, matching the rest
 * of Orbit's secondary lines. A missing time simply leaves the line shorter —
 * there is no "all day" badge, because a date with no clock beside it already
 * says exactly that.
 */
fun formatEventWhen(event: Event, today: LocalDate): String {
    val day = formatEventDay(event.eventDate, today)
    val minute = event.eventTime ?: return day
    return "$day · ${formatEventTime(minute)}"
}

/** The long form, for the detail screen: `Monday, 28 September 2026 · 9:30 AM`. */
fun formatEventWhenLong(event: Event): String {
    val date = LocalDate.ofEpochDay(event.eventDate).format(FullDate)
    val minute = event.eventTime ?: return date
    return "$date · ${formatEventTime(minute)}"
}

/** `Completed today`, `Completed yesterday`, `Completed 15 Sep 2026`. */
fun formatCompletedWhen(completedAt: Long?, today: LocalDate): String {
    if (completedAt == null) return "Completed"
    val day = java.time.Instant.ofEpochMilli(completedAt).atZone(EventsZone).toLocalDate()
    return when (eventDayStyleOf(day.toEpochDay(), today)) {
        EventDayStyle.Today -> "Completed today"
        EventDayStyle.Tomorrow -> "Completed"
        EventDayStyle.Yesterday -> "Completed yesterday"
        EventDayStyle.Other -> "Completed ${day.format(DayMonthYear)}"
    }
}

// ------------------------------------------------------------------ cleaning

/** Longest title worth storing. Past this it stops being a title. */
const val EventTitleMaxLength = 120

/** Longest location worth storing on one card line. */
const val EventLocationMaxLength = 160

/**
 * Collapses whitespace and trims, the same treatment a channel name gets.
 *
 * Pasted text arrives with newlines in it more often than anyone expects, and a
 * title with a line break in it breaks the card rather than the paste.
 */
fun sanitiseEventText(raw: String, maxLength: Int): String = raw
    .map { if (it.isWhitespace() || it.isISOControl()) ' ' else it }
    .joinToString("")
    .trim()
    .replace(Regex(" {2,}"), " ")
    .take(maxLength)

fun sanitiseEventTitle(raw: String): String = sanitiseEventText(raw, EventTitleMaxLength)

fun sanitiseEventLocation(raw: String): String = sanitiseEventText(raw, EventLocationMaxLength)

/**
 * Details keep their line breaks — they are notes, not a label — but lose
 * trailing blank lines and any run of more than two.
 */
fun sanitiseEventDetails(raw: String): String = raw
    .replace("\r\n", "\n")
    .replace("\r", "\n")
    .trim()
    .replace(Regex("\n{3,}"), "\n\n")

/** An event needs a title. Everything else about it is optional. */
fun isStorableEventTitle(raw: String): Boolean = sanitiseEventTitle(raw).isNotEmpty()

/**
 * Minutes past midnight as a time, clamped into the day rather than throwing.
 *
 * The clamp is on the total, not on the hour and minute separately — clamping
 * the parts would turn a corrupt 99999 into 23:39, which is a plausible-looking
 * wrong answer. A row that should not exist gets the end of its day and a list
 * that still renders.
 */
internal fun minuteOfDay(minutes: Int): LocalTime {
    val clamped = minutes.coerceIn(0, MinutesInDay - 1)
    return LocalTime.of(clamped / 60, clamped % 60)
}

/**
 * Minutes in a day.
 *
 * Was private; shared now because the AI draft needs to say "that is not a time
 * of day" about an edited time, and two copies of a constant are two chances to
 * disagree. `NotesRepository` clamps to the same bound as a backstop.
 */
const val MinutesInDay = 24 * 60

/** The inverse, for storing what a time picker returned. */
fun minutesOf(time: LocalTime): Int = time.hour * 60 + time.minute
