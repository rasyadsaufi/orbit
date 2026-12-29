package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.ai.domain.AiAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The one place a model's output can become a row in the Notes database.
 *
 * Everything here is a pure function returning a *plan*. Nothing in the bridge
 * saves anything — which is the architecture, not a testing convenience: the
 * step from "the model suggested this" to "this is in the database" is a
 * separate call the caller makes after a person has pressed a button.
 *
 * So these tests prove two different things. That the mapping is right — the
 * units, the encodings, the fields. And that the mapping is *all* it is.
 */
class NotesAiBridgeTest {

    private val today: LocalDate = LocalDate.of(2026, 10, 2) // a Friday
    private val channel = 7L

    private fun ready(action: AiAction, channelId: Long? = channel): NotesAiSave {
        val plan = NotesAiBridge.plan(action, channelId)
        assertTrue("refused: $plan", plan is NotesAiPlan.Ready)
        return (plan as NotesAiPlan.Ready).save
    }

    private fun refusal(action: AiAction, channelId: Long? = channel): NotesAiRefusal {
        val plan = NotesAiBridge.plan(action, channelId)
        assertTrue("was not refused: $plan", plan is NotesAiPlan.Refused)
        return (plan as NotesAiPlan.Refused).reason
    }

    // ------------------------------------------------------------ bring list

    @Test
    fun `a bring list becomes the same fence the create sheet produces`() {
        // Byte-identical to a hand-made list, because it goes through
        // renderBringList - the function the manual sheet calls. An AI list and
        // a typed one must be indistinguishable once saved, or every later
        // feature has two cases to handle.
        val action = AiAction.AddBringList("Interview essentials", listOf("IC", "Resume", "Pen"))
        val save = ready(action) as NotesAiSave.AddNote

        assertEquals(channel, save.channelId)
        assertEquals(renderBringList("Interview essentials", listOf("IC", "Resume", "Pen")), save.body)
        assertTrue(save.body.startsWith(":::bring"))
    }

    @Test
    fun `a bring list keeps exactly the items it was given`() {
        val items = listOf("IC", "Resume", "Sijil Degree", "Pen")
        val save = ready(AiAction.AddBringList("Interview", items)) as NotesAiSave.AddNote
        val parsed = parseNoteBlocks(save.body)
            .filter { it.type == NoteBlockType.CHECKLIST }
            .map { it.text }
        assertEquals("the bridge must not add, drop or reorder anything", items, parsed)
    }

    @Test
    fun `a bring list drops only blank items`() {
        val save = ready(AiAction.AddBringList("x", listOf("IC", "   ", "Pen"))) as NotesAiSave.AddNote
        val parsed = parseNoteBlocks(save.body).filter { it.type == NoteBlockType.CHECKLIST }
        assertEquals(2, parsed.size)
    }

    @Test
    fun `a bring list with nothing left is refused`() {
        assertEquals(
            NotesAiRefusal.NothingToSave,
            refusal(AiAction.AddBringList("x", listOf("  ", ""))),
        )
    }

    // ------------------------------------------------------------- checklist

    @Test
    fun `a checklist becomes checkbox lines, not a bring fence`() {
        // The whole reason add_checklist exists. These are two different Notes
        // features and the encoding is how they stay different.
        val save = ready(AiAction.AddChecklist(null, listOf("hantar borang", "bayar bil"))) as NotesAiSave.AddNote

        assertFalse("a checklist is not a bring list", save.body.contains(":::bring"))
        assertEquals(
            listOf("hantar borang", "bayar bil"),
            parseNoteBlocks(save.body).filter { it.type == NoteBlockType.CHECKLIST }.map { it.text },
        )
    }

    @Test
    fun `a checklist with a title puts it on a plain first line`() {
        // Notes has no note title, so the title cannot become one. A plain
        // first line is what the rest of the app already reads as a heading,
        // and inventing a markup here would invent a format nothing else parses.
        val save = ready(AiAction.AddChecklist("Esok", listOf("call mak"))) as NotesAiSave.AddNote
        val blocks = parseNoteBlocks(save.body)
        assertEquals(NoteBlockType.PLAIN, blocks.first().type)
        assertEquals("Esok", blocks.first().text)
        assertEquals(NoteBlockType.CHECKLIST, blocks[1].type)
    }

    @Test
    fun `a checklist without a title starts straight at the first item`() {
        val save = ready(AiAction.AddChecklist(null, listOf("one", "two"))) as NotesAiSave.AddNote
        assertEquals(NoteBlockType.CHECKLIST, parseNoteBlocks(save.body).first().type)
    }

    @Test
    fun `every checklist item starts unchecked`() {
        val save = ready(AiAction.AddChecklist(null, listOf("a", "b", "c"))) as NotesAiSave.AddNote
        assertTrue(parseNoteBlocks(save.body).none { it.checked })
    }

    // ----------------------------------------------------------------- event

    @Test
    fun `an event converts to the units the entity stores`() {
        val action = AiAction.AddEvent(
            title = "Meeting dengan Ali",
            date = LocalDate.of(2026, 10, 3),
            minuteOfDay = 15 * 60,
            location = "office",
        )
        val save = ready(action) as NotesAiSave.CreateEvent

        assertEquals("Meeting dengan Ali", save.title)
        // An epoch *day*, not an instant: an event on the 3rd is on the 3rd
        // wherever the phone is.
        assertEquals(LocalDate.of(2026, 10, 3).toEpochDay(), save.eventDate)
        assertEquals(900, save.eventTime)
        assertEquals("office", save.location)
        assertEquals(channel, save.channelId)
    }

    @Test
    fun `an event with no time stays all-day rather than becoming midnight`() {
        // null means all-day; 0 means 00:00. Collapsing them would put every
        // undated-time event at midnight and nothing on screen would say why.
        val action = AiAction.AddEvent("Deepavali", LocalDate.of(2026, 11, 8), null, null)
        val save = ready(action) as NotesAiSave.CreateEvent
        assertNull(save.eventTime)
        assertNull(save.location)
    }

    @Test
    fun `an event with a blank title is refused`() {
        val action = AiAction.AddEvent("   ", LocalDate.of(2026, 10, 3), null, null)
        assertEquals(NotesAiRefusal.NothingToSave, refusal(action))
    }

    @Test
    fun `an event may be saved without a channel`() {
        // Unlike a note. Event.channelId is nullable by design.
        val action = AiAction.AddEvent("Deepavali", LocalDate.of(2026, 11, 8), null, null)
        val save = ready(action, channelId = null) as NotesAiSave.CreateEvent
        assertNull(save.channelId)
    }

    // ------------------------------------------------------------ the channel

    @Test
    fun `a note without a channel is refused rather than placed somewhere plausible`() {
        for (action in listOf(
            AiAction.AddNote("something"),
            AiAction.AddBringList("x", listOf("a")),
            AiAction.AddChecklist(null, listOf("a")),
        )) {
            assertEquals(
                "${action.type} should need a channel",
                NotesAiRefusal.NoChannel,
                refusal(action, channelId = null),
            )
        }
    }

    @Test
    fun `the channel name the model heard is ignored`() {
        // Resolving a name to an id is a lookup against real channels, which
        // belongs to whoever has them. The bridge takes the id it is given.
        val save = ready(AiAction.AddNote("hi there", channel = "Kerja")) as NotesAiSave.AddNote
        assertEquals(channel, save.channelId)
    }

    // -------------------------------------------- what Notes will not take

    @Test
    fun `money and gym proposals are refused by name`() {
        for (action in listOf(
            AiAction.AddExpense(5000, "minyak"),
            AiAction.AddIncome(320000, "gaji"),
            AiAction.AddWorkoutSet("bench", 60_000, 8, 3),
        )) {
            assertEquals(
                "${action.type} must not be saveable into Notes in this phase",
                NotesAiRefusal.NotANotesAction,
                refusal(action),
            )
        }
    }

    @Test
    fun `nothing to propose plans nothing`() {
        assertEquals(NotesAiRefusal.Nothing, refusal(AiAction.None))
    }

    // ------------------------------------------------------ rewrite, replace

    @Test
    fun `a replace carries the whole new body`() {
        val plan = NotesAiBridge.planReplace(42L, "  the tidied note  ")
        val save = (plan as NotesAiPlan.Ready).save as NotesAiSave.ReplaceNoteBody
        assertEquals(42L, save.noteId)
        assertEquals("the tidied note", save.body)
    }

    @Test
    fun `an append keeps the original above the addition`() {
        val plan = NotesAiBridge.planAppend(42L, "the original note", "the summary")
        val save = (plan as NotesAiPlan.Ready).save as NotesAiSave.ReplaceNoteBody
        assertTrue("the original must survive", save.body.startsWith("the original note"))
        assertTrue(save.body.endsWith("the summary"))
        assertTrue("separated by a blank line", save.body.contains("\n\n"))
    }

    @Test
    fun `an empty rewrite is refused in both directions`() {
        assertTrue(NotesAiBridge.planReplace(1L, "   ") is NotesAiPlan.Refused)
        assertTrue(NotesAiBridge.planAppend(1L, "x", "  ") is NotesAiPlan.Refused)
    }

    @Test
    fun `appending to an empty note does not leave a leading gap`() {
        val plan = NotesAiBridge.planAppend(1L, "", "the summary")
        val save = (plan as NotesAiPlan.Ready).save as NotesAiSave.ReplaceNoteBody
        assertEquals("the summary", save.body)
    }

    // --------------------------------------------------- the plan saves nothing

    @Test
    fun `planning is the whole of what the bridge does`() {
        // Every variant of NotesAiSave is data: an id, a string, a number. None
        // of them carries a repository, a DAO or a callback, so holding one
        // cannot write anything. This is the isolation rule expressed as a type
        // rather than as a convention.
        val saves = listOf(
            ready(AiAction.AddNote("x")),
            ready(AiAction.AddBringList("t", listOf("a"))),
            ready(AiAction.AddChecklist(null, listOf("a"))),
            ready(AiAction.AddEvent("t", today, null, null)),
        )
        for (save in saves) {
            val fields = save::class.java.declaredFields.map { it.type.name }
            for (f in fields) {
                assertFalse(
                    "a save plan carries $f, which is not plain data",
                    f.contains("Repository") || f.contains("Dao") || f.contains("Database") ||
                        f.contains("Function") || f.contains("Context"),
                )
            }
        }
    }

    // ------------------------------------------------------- the date label

    @Test
    fun `relative days are named, others are not`() {
        assertEquals("Today", relativeDayLabel(today, today))
        assertEquals("Tomorrow", relativeDayLabel(today.plusDays(1), today))
        assertEquals("Yesterday", relativeDayLabel(today.minusDays(1), today))
        assertEquals("", relativeDayLabel(today.plusDays(9), today))
    }
}
