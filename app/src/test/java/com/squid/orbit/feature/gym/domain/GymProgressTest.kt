package com.squid.orbit.feature.gym.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Weeks, frequency and per-exercise history.
 *
 * The week tests exist because the reference app this module was specified
 * against bins its volume by **UTC** week. For anyone east of Greenwich that puts
 * an evening session into the following day and, on a Sunday, into the following
 * week — so the chart would disagree with the user's own memory. Everything here
 * is built from local dates, and these tests are what keeps it that way.
 */
class GymProgressTest {

    // Wednesday.
    private val wed = LocalDate.of(2026, 5, 13)

    // ----------------------------------------------------------- week bounds

    @Test
    fun `a Monday week starts on the Monday before`() {
        assertEquals(LocalDate.of(2026, 5, 11), weekStartOf(wed, DayOfWeek.MONDAY.value))
    }

    @Test
    fun `Monday is already the start of its own week`() {
        val monday = LocalDate.of(2026, 5, 11)
        assertEquals(monday, weekStartOf(monday, DayOfWeek.MONDAY.value))
    }

    @Test
    fun `a Sunday-start week puts the Sunday before at the front`() {
        assertEquals(LocalDate.of(2026, 5, 10), weekStartOf(wed, DayOfWeek.SUNDAY.value))
    }

    @Test
    fun `Sunday belongs to the week that started six days earlier`() {
        val sunday = LocalDate.of(2026, 5, 17)
        assertEquals(
            "a Sunday-night session is still part of that training week",
            LocalDate.of(2026, 5, 11),
            weekStartOf(sunday, DayOfWeek.MONDAY.value),
        )
    }

    @Test
    fun `a nonsense first day falls back to Monday rather than throwing`() {
        assertEquals(weekStartOf(wed, DayOfWeek.MONDAY.value), weekStartOf(wed, 0))
        assertEquals(weekStartOf(wed, DayOfWeek.MONDAY.value), weekStartOf(wed, 99))
    }

    @Test
    fun `a week window is seven inclusive days`() {
        val window = weekWindow(0, DayOfWeek.MONDAY.value, wed)
        assertEquals(7, window.days)
        assertEquals(LocalDate.of(2026, 5, 11), window.start)
        assertEquals(LocalDate.of(2026, 5, 17), window.endInclusive)
        assertTrue(window.contains(wed))
        assertFalse(window.contains(LocalDate.of(2026, 5, 18)))
    }

    @Test
    fun `stepping back a week moves exactly seven days`() {
        val previous = weekWindow(-1, DayOfWeek.MONDAY.value, wed)
        assertEquals(LocalDate.of(2026, 5, 4), previous.start)
    }

    // ---------------------------------------------------------- daily volume

    @Test
    fun `every day of the week gets a bar, including the empty ones`() {
        val sessions = buildSessions(
            sessions = listOf(Log.session(1, wed)),
            entries = listOf(Log.entry(10, 1, "Squat", exerciseId = 1)),
            sets = listOf(Log.set(1, 10, 100.0, 5)),
        )
        val week = weekVolume(sessions, 0, DayOfWeek.MONDAY.value, wed)

        assertEquals("a rest day is still a day", 7, week.days.size)
        assertEquals(1, week.sessionCount)
        assertEquals(kg(100.0) * 5, week.totalGramReps)
        assertEquals(kg(100.0) * 5, week.peakGramReps)
        assertEquals(0L, week.days.first().volumeGramReps)
    }

    @Test
    fun `an unfinished session is not counted in the weekly bars`() {
        val sessions = buildSessions(
            sessions = listOf(Log.session(1, wed, durationMinutes = null)),
            entries = listOf(Log.entry(10, 1, "Squat", exerciseId = 1)),
            sets = listOf(Log.set(1, 10, 100.0, 5)),
        )
        val week = weekVolume(sessions, 0, DayOfWeek.MONDAY.value, wed)

        assertEquals("a bar must not grow while you are still lifting", 0L, week.totalGramReps)
        assertFalse(week.hasWork)
    }

    @Test
    fun `a session late on Sunday stays in that week`() {
        val sunday = LocalDate.of(2026, 5, 17)
        val sessions = buildSessions(
            sessions = listOf(Log.session(1, sunday, hour = 22)),
            entries = listOf(Log.entry(10, 1, "Squat", exerciseId = 1)),
            sets = listOf(Log.set(1, 10, 100.0, 5)),
        )
        val thisWeek = weekVolume(sessions, 0, DayOfWeek.MONDAY.value, wed)
        val nextWeek = weekVolume(sessions, 1, DayOfWeek.MONDAY.value, wed)

        assertEquals(1, thisWeek.sessionCount)
        assertEquals("it must not leak into next week", 0, nextWeek.sessionCount)
    }

    @Test
    fun `recent weeks come back oldest first and cover the span`() {
        val weeks = recentWeeks(emptyList(), weeks = 4, firstDayOfWeek = 1, today = wed)
        assertEquals(4, weeks.size)
        assertEquals(LocalDate.of(2026, 4, 20), weeks.first().window.start)
        assertEquals(LocalDate.of(2026, 5, 11), weeks.last().window.start)
    }

    // ------------------------------------------------------ program frequency

    @Test
    fun `frequency groups by the session's own name snapshot`() {
        val sessions = buildSessions(
            sessions = listOf(
                Log.session(1, wed, programName = "Push", programId = 1),
                Log.session(2, wed.minusDays(2), programName = "Push", programId = null),
                Log.session(3, wed.minusDays(4), programName = "Pull", programId = 2),
            ),
            entries = emptyList(),
            sets = emptyList(),
        )
        val frequency = programFrequency(sessions, days = 28, today = wed)

        assertEquals(2, frequency.size)
        assertEquals("Push", frequency.first().name)
        assertEquals(
            "a deleted program still contributes its sessions",
            2,
            frequency.first().sessionCount,
        )
    }

    @Test
    fun `a session with no program groups under its own label`() {
        val sessions = buildSessions(
            sessions = listOf(Log.session(1, wed)),
            entries = emptyList(),
            sets = emptyList(),
        )
        assertEquals(
            FreeWorkoutLabel,
            programFrequency(sessions, days = 28, today = wed).single().name,
        )
    }

    @Test
    fun `sessions outside the window are excluded`() {
        val sessions = buildSessions(
            sessions = listOf(Log.session(1, wed.minusDays(40), programName = "Old")),
            entries = emptyList(),
            sets = emptyList(),
        )
        assertTrue(programFrequency(sessions, days = 28, today = wed).isEmpty())
    }

    @Test
    fun `shares add up to the whole window`() {
        val sessions = buildSessions(
            sessions = listOf(
                Log.session(1, wed, programName = "A"),
                Log.session(2, wed.minusDays(1), programName = "A"),
                Log.session(3, wed.minusDays(2), programName = "B"),
                Log.session(4, wed.minusDays(3), programName = "B"),
            ),
            entries = emptyList(),
            sets = emptyList(),
        )
        val total = programFrequency(sessions, days = 28, today = wed).sumOf { it.share.toDouble() }
        assertTrue("shares summed to $total", kotlin.math.abs(total - 1.0) < 0.0001)
    }

    // ----------------------------------------------------- exercise progress

    @Test
    fun `progress points are oldest first and skip sessions with nothing ticked`() {
        val sessions = buildSessions(
            sessions = listOf(
                Log.session(3, wed),
                Log.session(2, wed.minusDays(3)),
                Log.session(1, wed.minusDays(7)),
            ),
            entries = listOf(
                Log.entry(30, 3, "Bench", exerciseId = 100),
                Log.entry(20, 2, "Bench", exerciseId = 100),
                Log.entry(10, 1, "Bench", exerciseId = 100),
            ),
            sets = listOf(
                Log.set(3, 30, 70.0, 5),
                Log.set(2, 20, 65.0, 5, completed = false),
                Log.set(1, 10, 60.0, 5),
            ),
        )
        val progress = exerciseProgress(sessions, exerciseKey(100L, "Bench"))

        assertEquals(2, progress.points.size)
        assertEquals(kg(60.0), progress.points.first().heaviestGrams)
        assertEquals(kg(70.0), progress.points.last().heaviestGrams)
        assertEquals(kg(70.0), progress.peakHeaviestGrams)
    }

    @Test
    fun `one session is not a trend`() {
        val sessions = buildSessions(
            sessions = listOf(Log.session(1, wed)),
            entries = listOf(Log.entry(10, 1, "Bench", exerciseId = 100)),
            sets = listOf(Log.set(1, 10, 60.0, 5)),
        )
        val progress = exerciseProgress(sessions, exerciseKey(100L, "Bench"))
        assertNull(progress.oneRepMaxDeltaGrams)
    }

    @Test
    fun `a progress point remembers which session it came from`() {
        val sessions = buildSessions(
            sessions = listOf(Log.session(7, wed)),
            entries = listOf(Log.entry(10, 7, "Bench", exerciseId = 100)),
            sets = listOf(Log.set(1, 10, 60.0, 5)),
        )
        val progress = exerciseProgress(sessions, exerciseKey(100L, "Bench"))
        assertEquals(7L, progress.points.single().sessionId)
    }

    // -------------------------------------------------------------- streaks

    @Test
    fun `an empty current week does not break the streak`() {
        val sessions = buildSessions(
            sessions = listOf(
                Log.session(1, wed.minusWeeks(1)),
                Log.session(2, wed.minusWeeks(2)),
            ),
            entries = emptyList(),
            sets = emptyList(),
        )
        assertEquals(
            "it is Monday morning for somebody",
            2,
            streakWeeks(sessions, DayOfWeek.MONDAY.value, wed),
        )
    }

    @Test
    fun `a gap ends the streak`() {
        val sessions = buildSessions(
            sessions = listOf(
                Log.session(1, wed),
                Log.session(2, wed.minusWeeks(3)),
            ),
            entries = emptyList(),
            sets = emptyList(),
        )
        assertEquals(1, streakWeeks(sessions, DayOfWeek.MONDAY.value, wed))
    }

    @Test
    fun `no training at all is no streak`() {
        assertEquals(0, streakWeeks(emptyList(), DayOfWeek.MONDAY.value, wed))
    }

    @Test
    fun `the headline reads this week and all time separately`() {
        val sessions = buildSessions(
            sessions = listOf(
                Log.session(1, wed),
                Log.session(2, wed.minusWeeks(2)),
            ),
            entries = listOf(
                Log.entry(10, 1, "Squat", exerciseId = 1),
                Log.entry(20, 2, "Squat", exerciseId = 1),
            ),
            sets = listOf(
                Log.set(1, 10, 100.0, 5),
                Log.set(2, 20, 90.0, 5),
            ),
        )
        val headline = gymHeadline(sessions, DayOfWeek.MONDAY.value, wed)

        assertEquals(1, headline.sessionsThisWeek)
        assertEquals(2, headline.sessionsAllTime)
        assertEquals(kg(100.0) * 5, headline.volumeThisWeekGramReps)
        assertEquals(kg(100.0) * 5 + kg(90.0) * 5, headline.volumeAllTimeGramReps)
        assertEquals(2, headline.setsAllTime)
    }
}
