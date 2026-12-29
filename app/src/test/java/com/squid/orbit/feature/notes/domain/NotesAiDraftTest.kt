package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiTransformTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The draft: what the person is about to confirm.
 *
 * ## What these prove, and why it needs proving
 *
 * Two guarantees that nothing visual can demonstrate.
 *
 * **Cancel writes nothing.** Expressed here as a structural fact rather than a
 * behaviour: a draft is a value, and no value in this file can reach a database.
 * Abandoning one is not an operation — there is nothing to undo, because
 * nothing happened. Every test that "cancels" simply stops using the draft.
 *
 * **Edits are authoritative.** The save is planned from the draft, never from
 * the proposal. Change the location to HQ and the plan says HQ. Several tests
 * below edit a field and then assert the *plan*, because asserting the draft
 * would only prove the copy worked.
 */
class NotesAiDraftTest {

    private val today: LocalDate = LocalDate.of(2026, 10, 2)
    private val channel = 7L

    private fun save(draft: NotesAiDraft): NotesAiSave {
        val plan = NotesAiBridge.plan(draft, channel)
        assertTrue("refused: $plan", plan is NotesAiPlan.Ready)
        return (plan as NotesAiPlan.Ready).save
    }

    private fun refused(draft: NotesAiDraft, channelId: Long? = channel) {
        assertTrue(NotesAiBridge.plan(draft, channelId) is NotesAiPlan.Refused)
    }

    // ------------------------------------------------- proposal becomes draft

    @Test
    fun `a checklist proposal becomes an editable checklist draft`() {
        val draft = draftFrom(AiAction.AddChecklist("Esok", listOf("ayam", "ikan", "sayur")))
        assertEquals(NotesAiDraft.Checklist("Esok", listOf("ayam", "ikan", "sayur")), draft)
        assertTrue(draft!!.canConfirm)
    }

    @Test
    fun `a bring list proposal becomes an editable bring list draft`() {
        val draft = draftFrom(AiAction.AddBringList("Interview", listOf("IC", "Resume")))
        assertTrue(draft is NotesAiDraft.BringList)
        assertTrue(draft!!.canConfirm)
    }

    @Test
    fun `an event proposal keeps the resolved date`() {
        // The model never hands over a relative phrase — the validator already
        // turned it into a real date against a fixed today, or rejected it.
        val draft = draftFrom(
            AiAction.AddEvent("Meeting Ali", today.plusDays(1), 15 * 60, "office"),
        ) as NotesAiDraft.Event
        assertEquals(today.plusDays(1), draft.date)
        assertEquals(900, draft.minuteOfDay)
    }

    @Test
    fun `money and gym proposals make no draft at all`() {
        for (action in listOf(
            AiAction.AddExpense(5000, "minyak"),
            AiAction.AddIncome(320000, "gaji"),
            AiAction.AddWorkoutSet("bench"),
            AiAction.None,
        )) {
            assertNull("${action.type} must not open a Notes preview", draftFrom(action))
        }
    }

    // --------------------------------------------- edits are what gets saved

    @Test
    fun `editing an item is what reaches the plan`() {
        val draft = NotesAiDraft.Checklist("", listOf("ayam", "ikan", "sayur"))
            .withItem(1, "ikan kembung")
        val body = (save(draft) as NotesAiSave.AddNote).body
        val items = parseNoteBlocks(body).filter { it.type == NoteBlockType.CHECKLIST }.map { it.text }
        assertEquals(listOf("ayam", "ikan kembung", "sayur"), items)
    }

    @Test
    fun `deleting an item is what reaches the plan`() {
        val draft = NotesAiDraft.BringList("Interview", listOf("IC", "Resume", "Pen")).withoutItem(1)
        val body = (save(draft) as NotesAiSave.AddNote).body
        assertFalse(body.contains("Resume"))
        assertTrue(body.contains("IC"))
        assertTrue(body.contains("Pen"))
    }

    @Test
    fun `adding an item is what reaches the plan`() {
        val draft = NotesAiDraft.Checklist("", listOf("ayam")).withExtraItem("telur")
        val body = (save(draft) as NotesAiSave.AddNote).body
        assertTrue(body.contains("telur"))
    }

    @Test
    fun `reordering is what reaches the plan`() {
        val draft = NotesAiDraft.Checklist("", listOf("a", "b", "c")).withItemMoved(2, up = true)
        val body = (save(draft) as NotesAiSave.AddNote).body
        val items = parseNoteBlocks(body).filter { it.type == NoteBlockType.CHECKLIST }.map { it.text }
        assertEquals(listOf("a", "c", "b"), items)
    }

    @Test
    fun `the edited event location is what gets saved`() {
        // The example from the brief. The model said office; the person said HQ;
        // HQ is what the plan carries. Planning from the proposal instead would
        // have saved office and nothing on screen would have said so.
        val proposed = draftFrom(
            AiAction.AddEvent("Meeting Ali", today.plusDays(1), 15 * 60, "office"),
        ) as NotesAiDraft.Event
        val edited = proposed.copy(location = "HQ")

        val save = save(edited) as NotesAiSave.CreateEvent
        assertEquals("HQ", save.location)
        assertEquals("Meeting Ali", save.title)
    }

    @Test
    fun `an edited event date and time are what get saved`() {
        val edited = NotesAiDraft.Event("Meeting", today.plusDays(1), 15 * 60)
            .copy(date = today.plusDays(3), minuteOfDay = 9 * 60 + 30)
        val save = save(edited) as NotesAiSave.CreateEvent
        assertEquals(today.plusDays(3).toEpochDay(), save.eventDate)
        assertEquals(570, save.eventTime)
    }

    @Test
    fun `an edit cannot push a list past the item ceiling`() {
        // The same ceiling the validator enforces, so a list the model was
        // refused for proposing cannot be assembled by hand instead.
        var draft = NotesAiDraft.Checklist("", listOf("x"))
        repeat(MaxDraftItems) { draft = draft.withExtraItem("item $it") }
        assertFalse(draft.canConfirm)
        refused(draft)
    }

    @Test
    fun `an out-of-range edit leaves the draft alone`() {
        val draft = NotesAiDraft.Checklist("", listOf("a", "b"))
        assertEquals(draft, draft.withItem(9, "x"))
        assertEquals(draft, draft.withoutItem(-1))
        assertEquals(draft, draft.withItemMoved(0, up = true))
    }

    // -------------------------------------------------- confirm is gated

    @Test
    fun `a checklist with no items cannot be confirmed`() {
        val draft = NotesAiDraft.Checklist("Esok", emptyList())
        assertFalse(draft.canConfirm)
        assertTrue(draft.problems().any { it.contains("at least one item") })
        refused(draft)
    }

    @Test
    fun `emptying the last item disables confirm`() {
        // Editing can make a valid draft invalid, which is why validation runs
        // after every change rather than once when the sheet opens.
        val draft = NotesAiDraft.Checklist("", listOf("ayam")).withItem(0, "   ")
        assertFalse(draft.canConfirm)
    }

    @Test
    fun `a checklist does not need a title but a bring list does`() {
        assertTrue(NotesAiDraft.Checklist("", listOf("a")).canConfirm)
        assertFalse(NotesAiDraft.BringList("", listOf("a")).canConfirm)
        assertTrue(NotesAiDraft.BringList("Interview", listOf("a")).canConfirm)
    }

    @Test
    fun `an event with no title cannot be confirmed`() {
        val draft = NotesAiDraft.Event("  ", today)
        assertFalse(draft.canConfirm)
        assertTrue(draft.problems().any { it.contains("title") })
        refused(draft)
    }

    @Test
    fun `an impossible edited time cannot be confirmed`() {
        assertFalse(NotesAiDraft.Event("x", today, minuteOfDay = 24 * 60).canConfirm)
        assertFalse(NotesAiDraft.Event("x", today, minuteOfDay = -1).canConfirm)
        assertTrue(NotesAiDraft.Event("x", today, minuteOfDay = 24 * 60 - 1).canConfirm)
    }

    @Test
    fun `an invalid draft is refused by the bridge too, not only by the button`() {
        // A disabled Confirm is a courtesy; this is the rule. If the two ever
        // disagreed, the rule is the one that holds.
        refused(NotesAiDraft.BringList("", listOf("a")))
        refused(NotesAiDraft.Event("", today))
    }

    // ------------------------------------------------------------ suggestions

    @Test
    fun `suggestions arrive with nothing chosen`() {
        val draft = draftFrom(
            AiAction.SuggestItems("interview", listOf("salinan IC", "fail", "pen")),
        ) as NotesAiDraft.Suggestions
        assertTrue("nothing Orbit invented may start selected", draft.items.none { it.chosen })
        assertTrue(draft.chosen.isEmpty())
    }

    @Test
    fun `suggestions nobody chose save nothing`() {
        val draft = draftFrom(
            AiAction.SuggestItems("interview", listOf("salinan IC", "pen")),
        ) as NotesAiDraft.Suggestions
        assertFalse(draft.canConfirm)
        assertTrue(draft.problems().any { it.contains("Pick at least one") })
        refused(draft)
    }

    @Test
    fun `only the chosen suggestions are saved`() {
        val draft = (
            draftFrom(AiAction.SuggestItems("interview", listOf("salinan IC", "fail", "pen")))
                as NotesAiDraft.Suggestions
            )
            .toggling(0)
            .toggling(2)

        assertEquals(listOf("salinan IC", "pen"), draft.chosen)
        val body = (save(draft) as NotesAiSave.AddNote).body
        assertTrue(body.contains("salinan IC"))
        assertTrue(body.contains("pen"))
        assertFalse("an unchosen suggestion must not be saved", body.contains("fail"))
    }

    @Test
    fun `choosing and unchoosing a suggestion leaves it out`() {
        val draft = (
            draftFrom(AiAction.SuggestItems("x", listOf("a", "b"))) as NotesAiDraft.Suggestions
            )
            .toggling(0).toggling(1).toggling(0)
        assertEquals(listOf("b"), draft.chosen)
    }

    @Test
    fun `a bare suggestion proposal is refused by the straight-through path too`() {
        // Belt and braces: even the path that skips the preview cannot save a
        // suggestion, because nothing has been chosen.
        assertTrue(
            NotesAiBridge.plan(
                AiAction.SuggestItems("interview", listOf("a", "b")),
                channel,
            ) is NotesAiPlan.Refused,
        )
    }

    // ------------------------------------------------------------- transform

    @Test
    fun `a transform draft keeps the original beside the suggestion`() {
        val draft = NotesAiDraft.Transform(
            task = AiTransformTask.Summarise,
            noteId = 42L,
            original = "a long note about the vendor meeting and the pricing",
            suggested = "Vendor meeting: pricing up, finance to approve.",
        )
        assertEquals("a long note about the vendor meeting and the pricing", draft.original)
        assertTrue(draft.canConfirm)
    }

    @Test
    fun `a transform is not something the create path can save`() {
        // Replace and Add below carry the note they apply to; routing a
        // transform through the create path would have to guess which, so it
        // refuses rather than guessing.
        val draft = NotesAiDraft.Transform(AiTransformTask.Tidy, 42L, "original", "tidied")
        refused(draft)
    }

    @Test
    fun `an empty suggestion cannot be used`() {
        val draft = NotesAiDraft.Transform(AiTransformTask.Tidy, 42L, "original", "   ")
        assertFalse(draft.canConfirm)
    }

    @Test
    fun `replace and add below both leave the original intact until chosen`() {
        // The draft holds the original and the suggestion side by side. Neither
        // planReplace nor planAppend is called until the person picks one, and
        // *this* is the test that the draft alone changes nothing: it is a
        // value, and there is no operation on it that writes.
        val draft = NotesAiDraft.Transform(AiTransformTask.Summarise, 42L, "the original", "the summary")

        val replace = (NotesAiBridge.planReplace(draft.noteId, draft.suggested) as NotesAiPlan.Ready)
            .save as NotesAiSave.ReplaceNoteBody
        assertEquals("the summary", replace.body)

        val append = (NotesAiBridge.planAppend(draft.noteId, draft.original, draft.suggested) as NotesAiPlan.Ready)
            .save as NotesAiSave.ReplaceNoteBody
        assertTrue(append.body.startsWith("the original"))
        assertTrue(append.body.endsWith("the summary"))
    }

    // ------------------------------------------------- cancel, structurally

    @Test
    fun `no draft can reach a repository`() {
        // "Cancel writes nothing" is true because nothing in this file can
        // write at all. Asserted over the fields of every draft type, so adding
        // one that holds a repository or a callback fails here.
        val drafts = listOf(
            NotesAiDraft.Checklist("t", listOf("a")),
            NotesAiDraft.BringList("t", listOf("a")),
            NotesAiDraft.Event("t", today),
            NotesAiDraft.Transform(AiTransformTask.Tidy, 1L, "a", "b"),
            NotesAiDraft.Suggestions("t", listOf(SuggestedItem("a"))),
        )
        for (draft in drafts) {
            for (field in draft::class.java.declaredFields) {
                val name = field.type.name
                assertFalse(
                    "${draft::class.simpleName} holds $name, which is not plain data",
                    name.contains("Repository") || name.contains("Dao") ||
                        name.contains("Database") || name.contains("Function") ||
                        name.contains("Context") || name.contains("Scope"),
                )
            }
        }
    }

    @Test
    fun `every draft type says what it is`() {
        val headlines = listOf(
            NotesAiDraft.Checklist(), NotesAiDraft.BringList(),
            NotesAiDraft.Event("t", today),
            NotesAiDraft.Transform(AiTransformTask.Summarise, 1L, "a", "b"),
            NotesAiDraft.Suggestions(),
        ).map { it.headline }
        assertEquals("two drafts share a headline", headlines.size, headlines.toSet().size)
        assertTrue(headlines.none { it.isBlank() })
    }
}
