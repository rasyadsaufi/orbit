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
 * The Ask Orbit state machine.
 *
 * ## The one that matters
 *
 * `Save` is an *effect* — a value the machine returns and the shell performs.
 * So "pressing Confirm twice saves once" is countable: run the transitions,
 * count the `Save` effects. Nothing here can write, which is also why "Cancel
 * writes nothing" is provable rather than merely observed.
 */
class NotesAiMachineTest {

    private val today: LocalDate = LocalDate.of(2026, 10, 2)
    private val channel = 7L

    private val checklist = NotesAiDraft.Checklist("Esok", listOf("ayam", "ikan"))

    /** Walks to a preview the way the sheet does, and collects every effect. */
    private class Run {
        var state: NotesAiState = NotesAiState.Idle
        val effects = mutableListOf<NotesAiEffect>()

        fun step(next: NotesAiStep): NotesAiState {
            state = next.state
            next.effect?.let { effects += it }
            return state
        }

        val saves: List<NotesAiEffect.Save>
            get() = effects.filterIsInstance<NotesAiEffect.Save>()
    }

    private fun previewing(draft: NotesAiDraft = NotesAiDraft.Checklist("Esok", listOf("ayam"))): Run {
        val run = Run()
        run.step(NotesAiMachine.ask(run.state, "buat list esok beli ayam"))
        run.step(NotesAiMachine.proposed(run.state, draft))
        return run
    }

    // ---------------------------------------------------------------- asking

    @Test
    fun `asking goes to thinking and requests one interpretation`() {
        val run = Run()
        val state = run.step(NotesAiMachine.ask(run.state, "  buat list esok  "))
        assertEquals(NotesAiState.Thinking("buat list esok"), state)
        assertEquals(listOf(NotesAiEffect.Interpret("buat list esok")), run.effects)
    }

    @Test
    fun `an empty prompt asks nothing`() {
        val run = Run()
        run.step(NotesAiMachine.ask(run.state, "   "))
        assertEquals(NotesAiState.Idle, run.state)
        assertTrue(run.effects.isEmpty())
    }

    @Test
    fun `asking again while thinking does not start a second run`() {
        val run = Run()
        run.step(NotesAiMachine.ask(run.state, "first"))
        run.step(NotesAiMachine.ask(run.state, "second"))
        assertEquals(1, run.effects.size)
        assertEquals(NotesAiState.Thinking("first"), run.state)
    }

    @Test
    fun `asking does nothing when the runtime is unavailable`() {
        val run = Run()
        run.state = NotesAiState.Unavailable(NotesAiUnavailable.ModelMissing)
        run.step(NotesAiMachine.ask(run.state, "buat list"))
        assertTrue(run.effects.isEmpty())
        assertTrue(run.state is NotesAiState.Unavailable)
    }

    // ------------------------------------------------------------- the reply

    @Test
    fun `a proposal becomes a preview`() {
        val run = previewing()
        assertTrue(run.state is NotesAiState.Previewing)
        assertTrue((run.state as NotesAiState.Previewing).canConfirm)
    }

    @Test
    fun `an unusable proposal fails with something a person can act on`() {
        val run = Run()
        run.step(NotesAiMachine.ask(run.state, "apa khabar"))
        run.step(NotesAiMachine.interpreted(run.state, AiAction.None))
        val failed = run.state as NotesAiState.Failed
        assertEquals("apa khabar", failed.prompt)
        assertTrue(failed.reasons.first().contains("didn't find anything to save"))
    }

    @Test
    fun `a reply arriving after cancel does not reopen the sheet`() {
        // The run was abandoned. Letting its result through would be the sheet
        // opening by itself a minute later.
        val run = Run()
        run.step(NotesAiMachine.ask(run.state, "buat list"))
        run.step(NotesAiMachine.cancel(run.state))
        assertEquals(NotesAiState.Idle, run.state)

        run.step(NotesAiMachine.proposed(run.state, checklist))
        assertEquals("a late reply must be ignored", NotesAiState.Idle, run.state)
        assertTrue(run.saves.isEmpty())
    }

    // ------------------------------------------------------------- confirming

    @Test
    fun `confirm asks for exactly one save`() {
        val run = previewing()
        run.step(NotesAiMachine.confirm(run.state, channel))
        assertEquals(1, run.saves.size)
        assertTrue(run.state is NotesAiState.Saving)
    }

    @Test
    fun `confirming twice still saves once`() {
        // The whole reason Saving is a state. A double tap, or a tap arriving
        // while the first save is in flight, produces no second plan.
        val run = previewing()
        run.step(NotesAiMachine.confirm(run.state, channel))
        run.step(NotesAiMachine.confirm(run.state, channel))
        run.step(NotesAiMachine.confirm(run.state, channel))
        assertEquals(1, run.saves.size)
    }

    @Test
    fun `confirm on an invalid draft saves nothing`() {
        val run = previewing(NotesAiDraft.BringList("", listOf("IC")))
        assertFalse((run.state as NotesAiState.Previewing).canConfirm)
        run.step(NotesAiMachine.confirm(run.state, channel))
        assertTrue(run.saves.isEmpty())
        assertTrue("the preview stays open", run.state is NotesAiState.Previewing)
    }

    @Test
    fun `confirm with no channel saves nothing and keeps the preview`() {
        val run = previewing()
        run.step(NotesAiMachine.confirm(run.state, channelId = null))
        assertTrue(run.saves.isEmpty())
        assertTrue(run.state is NotesAiState.Previewing)
    }

    @Test
    fun `the save carries the edited draft, not the proposed one`() {
        val run = previewing(NotesAiDraft.Checklist("Esok", listOf("ayam", "ikan")))
        val edited = (run.state as NotesAiState.Previewing).draft as NotesAiDraft.Checklist
        run.step(NotesAiMachine.edited(run.state, edited.withItem(0, "ayam kampung")))
        run.step(NotesAiMachine.confirm(run.state, channel))

        val body = (run.saves.single().save as NotesAiSave.AddNote).body
        assertTrue("the edit must be what gets saved", body.contains("ayam kampung"))
    }

    @Test
    fun `an edit that invalidates the draft disables confirm on the same step`() {
        val run = previewing(NotesAiDraft.Checklist("", listOf("ayam")))
        val draft = (run.state as NotesAiState.Previewing).draft as NotesAiDraft.Checklist
        run.step(NotesAiMachine.edited(run.state, draft.withItem(0, "  ")))
        assertFalse((run.state as NotesAiState.Previewing).canConfirm)
        run.step(NotesAiMachine.confirm(run.state, channel))
        assertTrue(run.saves.isEmpty())
    }

    @Test
    fun `editing outside a preview changes nothing`() {
        val run = Run()
        run.step(NotesAiMachine.edited(run.state, checklist))
        assertEquals(NotesAiState.Idle, run.state)
    }

    // ----------------------------------------------------------- cancelling

    @Test
    fun `cancel from thinking stops the generation and saves nothing`() {
        val run = Run()
        run.step(NotesAiMachine.ask(run.state, "buat list"))
        run.step(NotesAiMachine.cancel(run.state))
        assertEquals(NotesAiState.Idle, run.state)
        assertTrue(run.effects.contains(NotesAiEffect.StopGenerating))
        assertTrue(run.saves.isEmpty())
    }

    @Test
    fun `cancel from a preview saves nothing`() {
        val run = previewing()
        run.step(NotesAiMachine.cancel(run.state))
        assertEquals(NotesAiState.Idle, run.state)
        assertTrue("cancel must never produce a save", run.saves.isEmpty())
    }

    @Test
    fun `cancel saves nothing from any state, for any draft`() {
        // The guarantee, over every draft type there is.
        for (draft in listOf(
            NotesAiDraft.Checklist("t", listOf("a")),
            NotesAiDraft.BringList("t", listOf("a")),
            NotesAiDraft.Event("t", today),
            NotesAiDraft.Suggestions("t", listOf(SuggestedItem("a", chosen = true))),
            NotesAiDraft.Transform(AiTransformTask.Tidy, 1L, "a", "b"),
        )) {
            val run = previewing(draft)
            run.step(NotesAiMachine.cancel(run.state))
            assertEquals(NotesAiState.Idle, run.state)
            assertTrue("${draft.headline}: cancel produced a save", run.saves.isEmpty())
        }
    }

    @Test
    fun `cancel during a save is refused rather than pretending`() {
        // The database call is already out. A button that claimed to stop it
        // would be lying.
        val run = previewing()
        run.step(NotesAiMachine.confirm(run.state, channel))
        run.step(NotesAiMachine.cancel(run.state))
        assertTrue(run.state is NotesAiState.Saving)
        assertEquals(1, run.saves.size)
    }

    // --------------------------------------------------- failing and retrying

    @Test
    fun `retry re-asks with the prompt already in hand`() {
        val run = Run()
        run.step(NotesAiMachine.ask(run.state, "buat list esok"))
        run.step(NotesAiMachine.failed(run.state, listOf("it timed out")))
        assertEquals("buat list esok", (run.state as NotesAiState.Failed).prompt)

        run.step(NotesAiMachine.retry(run.state))
        assertEquals(NotesAiState.Thinking("buat list esok"), run.state)
        assertEquals(2, run.effects.count { it is NotesAiEffect.Interpret })
    }

    @Test
    fun `retry with nothing to retry goes back to idle`() {
        val run = Run()
        run.state = NotesAiState.Failed("", listOf("that could not be saved"))
        run.step(NotesAiMachine.retry(run.state))
        assertEquals(NotesAiState.Idle, run.state)
    }

    @Test
    fun `a failure saves nothing`() {
        val run = Run()
        run.step(NotesAiMachine.ask(run.state, "x"))
        run.step(NotesAiMachine.failed(run.state, listOf("the model timed out")))
        assertTrue(run.saves.isEmpty())
    }

    // ------------------------------------------------------------- transform

    @Test
    fun `replace asks for one save of the suggestion`() {
        val draft = NotesAiDraft.Transform(AiTransformTask.Summarise, 42L, "the original", "the summary")
        val run = previewing(draft)
        run.step(NotesAiMachine.applyTransform(run.state, replace = true, noteId = 42L))

        val save = run.saves.single().save as NotesAiSave.ReplaceNoteBody
        assertEquals(42L, save.noteId)
        assertEquals("the summary", save.body)
    }

    @Test
    fun `add below keeps the original above the suggestion`() {
        val draft = NotesAiDraft.Transform(AiTransformTask.Summarise, 42L, "the original", "the summary")
        val run = previewing(draft)
        run.step(NotesAiMachine.applyTransform(run.state, replace = false, noteId = 42L))

        val save = run.saves.single().save as NotesAiSave.ReplaceNoteBody
        assertTrue(save.body.startsWith("the original"))
        assertTrue(save.body.endsWith("the summary"))
    }

    @Test
    fun `a transform saves nothing until replace or add below is chosen`() {
        // Looking at a summary is not accepting it.
        val draft = NotesAiDraft.Transform(AiTransformTask.Tidy, 42L, "original", "tidied")
        val run = previewing(draft)
        assertTrue(run.state is NotesAiState.Previewing)
        assertTrue("the original must be untouched", run.saves.isEmpty())
    }

    @Test
    fun `applying a transform twice still saves once`() {
        val draft = NotesAiDraft.Transform(AiTransformTask.Tidy, 42L, "original", "tidied")
        val run = previewing(draft)
        run.step(NotesAiMachine.applyTransform(run.state, replace = true, noteId = 42L))
        run.step(NotesAiMachine.applyTransform(run.state, replace = true, noteId = 42L))
        assertEquals(1, run.saves.size)
    }

    @Test
    fun `an empty suggestion cannot be applied`() {
        val draft = NotesAiDraft.Transform(AiTransformTask.Tidy, 42L, "original", "   ")
        val run = previewing(draft)
        run.step(NotesAiMachine.applyTransform(run.state, replace = true, noteId = 42L))
        assertTrue(run.saves.isEmpty())
    }

    @Test
    fun `confirm does not apply a transform`() {
        // Replace and Add below carry the note; Confirm does not know which.
        val draft = NotesAiDraft.Transform(AiTransformTask.Tidy, 42L, "original", "tidied")
        val run = previewing(draft)
        run.step(NotesAiMachine.confirm(run.state, channel))
        assertTrue(run.saves.isEmpty())
    }

    // ----------------------------------------------------------- suggestions

    @Test
    fun `suggestions cannot be confirmed until something is chosen`() {
        val draft = draftFrom(AiAction.SuggestItems("interview", listOf("IC", "pen")))!!
        val run = previewing(draft)
        run.step(NotesAiMachine.confirm(run.state, channel))
        assertTrue("nothing chosen must save nothing", run.saves.isEmpty())

        val chosen = (run.state as NotesAiState.Previewing).draft as NotesAiDraft.Suggestions
        run.step(NotesAiMachine.edited(run.state, chosen.toggling(0)))
        run.step(NotesAiMachine.confirm(run.state, channel))

        val body = (run.saves.single().save as NotesAiSave.AddNote).body
        assertTrue(body.contains("IC"))
        assertFalse("an unchosen suggestion must not be saved", body.contains("pen"))
    }

    // ---------------------------------------------------------------- saving

    @Test
    fun `a finished save reports what it was`() {
        val run = previewing()
        run.step(NotesAiMachine.confirm(run.state, channel))
        run.step(NotesAiMachine.saved(run.state, ok = true))
        assertEquals("Checklist added.", (run.state as NotesAiState.Done).message)
    }

    @Test
    fun `a failed save says so rather than claiming success`() {
        val run = previewing()
        run.step(NotesAiMachine.confirm(run.state, channel))
        run.step(NotesAiMachine.saved(run.state, ok = false))
        assertTrue(run.state is NotesAiState.Failed)
    }

    @Test
    fun `every draft type has its own done message`() {
        val messages = listOf(
            NotesAiDraft.Checklist("t", listOf("a")),
            NotesAiDraft.BringList("t", listOf("a")),
            NotesAiDraft.Event("t", today),
            NotesAiDraft.Transform(AiTransformTask.Tidy, 1L, "a", "b"),
        ).map {
            val step = NotesAiMachine.saved(NotesAiState.Saving(it), ok = true)
            (step.state as NotesAiState.Done).message
        }
        assertEquals(messages.size, messages.toSet().size)
    }

    // ------------------------------------------------------ not ready at all

    @Test
    fun `each unavailable reason says something different`() {
        val lines = NotesAiUnavailable.entries.map { it.explain() }
        assertEquals(NotesAiUnavailable.entries.size, lines.toSet().size)
        assertTrue(lines.none { it.isBlank() })
    }

    @Test
    fun `only a missing model offers a way to set it up`() {
        // Nothing to offer when the build has no runtime or the phone cannot
        // run it — a button that leads somewhere useless is worse than none.
        assertTrue(NotesAiUnavailable.ModelMissing.offersSetup)
        assertFalse(NotesAiUnavailable.NoRuntime.offersSetup)
        assertFalse(NotesAiUnavailable.Unsupported.offersSetup)
    }

    @Test
    fun `the machine never performs anything itself`() {
        // Every transition returns a value. The only way to the database is an
        // effect the shell chooses to run, which is what makes the counting in
        // these tests mean something.
        val run = previewing()
        run.step(NotesAiMachine.confirm(run.state, channel))
        val effect = run.saves.single()
        assertNull(
            "a save effect must carry data, not a callback",
            effect.save::class.java.declaredFields.firstOrNull { it.type.name.contains("Function") },
        )
    }

    // --------------------------------------------------- the transform route
    //
    // Before this existed, every Ask became a structured generation. The sheet
    // had no path to AiMode.Transform at all: `transform()` on the view model
    // was correct, complete and called by nobody, and the only thing pointing
    // at it was a sentence of hint text telling the person which words to type.
    // These are the tests that say the route exists.

    @Test
    fun `asking for a summary with a note runs a transform`() {
        val step = NotesAiMachine.ask(NotesAiState.Idle, "ringkaskan note ni", hasNote = true)
        assertEquals(
            NotesAiEffect.Transform(AiTransformTask.Summarise),
            step.effect,
        )
        assertTrue(step.state is NotesAiState.Thinking)
    }

    @Test
    fun `asking for a summary with no note still goes to the structured path`() {
        // There is nothing to rewrite, so the words mean what they always meant
        // and the structured path gives its own honest answer. Routing a
        // rewrite at nothing would be a worse failure than the one it replaces.
        val step = NotesAiMachine.ask(NotesAiState.Idle, "ringkaskan note ni", hasNote = false)
        assertEquals(NotesAiEffect.Interpret("ringkaskan note ni"), step.effect)
    }

    @Test
    fun `creating something still goes to the structured path even with a note open`() {
        // The regression that would matter most: a note being open must not
        // turn "buat list" into a rewrite.
        for (prompt in listOf(
            "buatkan list barang aku esok nak gi beli ayam ikan sayur",
            "esok meeting ali pukul 3 kat office",
            "esok interview bawak ic resume pen",
        )) {
            val step = NotesAiMachine.ask(NotesAiState.Idle, prompt, hasNote = true)
            assertEquals(prompt, NotesAiEffect.Interpret(prompt), step.effect)
        }
    }

    @Test
    fun `tapping a rewrite button runs that rewrite`() {
        for (task in AiTransformTask.entries) {
            val step = NotesAiMachine.transformRequested(NotesAiState.Idle, task)
            assertEquals(NotesAiEffect.Transform(task), step.effect)
            assertEquals(task.label, (step.state as NotesAiState.Thinking).prompt)
        }
    }

    @Test
    fun `a rewrite cannot start while one is running or a save is in flight`() {
        val thinking = NotesAiState.Thinking("Summary")
        val running = NotesAiMachine.transformRequested(thinking, AiTransformTask.Tidy)
        assertEquals(thinking, running.state)
        assertNull(running.effect)

        val saving = NotesAiState.Saving(NotesAiDraft.Checklist("x", listOf("a")))
        val duringSave = NotesAiMachine.transformRequested(saving, AiTransformTask.Tidy)
        assertNull(duringSave.effect)
    }

    @Test
    fun `a rewrite cannot start when the runtime is unavailable`() {
        val unavailable = NotesAiState.Unavailable(NotesAiUnavailable.ModelMissing)
        val step = NotesAiMachine.transformRequested(unavailable, AiTransformTask.Summarise)
        assertEquals(unavailable, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `a failure carries its diagnostic to the screen`() {
        val step = NotesAiMachine.failed(
            NotesAiState.Thinking("Summary"),
            listOf("The model returned nothing."),
            diagnostic = "transform: empty-output · task=Summarise · in 412 · 0 tok",
        )
        val failed = step.state as NotesAiState.Failed
        assertEquals("transform: empty-output · task=Summarise · in 412 · 0 tok", failed.diagnostic)
        assertEquals("Summary", failed.prompt)
        assertNull(step.effect)
    }

    @Test
    fun `a failure with nothing extra to say carries no diagnostic`() {
        val step = NotesAiMachine.failed(NotesAiState.Thinking("x"), listOf("nope"))
        assertEquals("", (step.state as NotesAiState.Failed).diagnostic)
    }

    @Test
    fun `a transform effect carries intent and never the note`() {
        // A state machine is not where a copy of somebody's note belongs. The
        // shell holds it; this carries which rewrite was asked for.
        val step = NotesAiMachine.transformRequested(NotesAiState.Idle, AiTransformTask.Summarise)
        val effect = step.effect as NotesAiEffect.Transform
        assertEquals(AiTransformTask.Summarise, effect.task)
    }

    // ------------------------------------------- the two Ask Orbit entries
    //
    // The device report: "I am repeatedly ending up in the generic Ask Orbit
    // flow." Every test below is one step of that loop.

    @Test
    fun `opening from the channel header has no note and asks the structured way`() {
        // hasNote = false is what the header entry passes, because there is no
        // note behind it. Every prompt goes to the structured path, including
        // one that reads like a rewrite — there is nothing to rewrite.
        val step = NotesAiMachine.ask(NotesAiState.Idle, "buat list esok beli ayam", hasNote = false)
        assertEquals(NotesAiEffect.Interpret("buat list esok beli ayam"), step.effect)
        assertNull((step.state as NotesAiState.Thinking).task)
    }

    @Test
    fun `opening from a saved note can run both rewrites without typing`() {
        // What the buttons do. No prompt, no cue, no guessing.
        val summarise = NotesAiMachine.transformRequested(NotesAiState.Idle, AiTransformTask.Summarise)
        assertEquals(NotesAiEffect.Transform(AiTransformTask.Summarise), summarise.effect)

        val rewrite = NotesAiMachine.transformRequested(NotesAiState.Idle, AiTransformTask.Tidy)
        assertEquals(NotesAiEffect.Transform(AiTransformTask.Tidy), rewrite.effect)
    }

    @Test
    fun `a rewrite run remembers that it is a rewrite`() {
        // The field the retry bug needed and did not have.
        val step = NotesAiMachine.transformRequested(NotesAiState.Idle, AiTransformTask.Summarise)
        assertEquals(AiTransformTask.Summarise, (step.state as NotesAiState.Thinking).task)
    }

    @Test
    fun `retrying a failed rewrite runs the rewrite again and never the parser`() {
        // THE BUG. retry() emitted Interpret unconditionally, so Try again
        // after a failed Summarise sent the word "Summary" to the structured
        // parser, which found no action in it and answered with the generic
        // failure. Tapping it again did the same thing. This is the loop the
        // device report describes, as a test.
        val run = Run()
        run.step(NotesAiMachine.transformRequested(run.state, AiTransformTask.Summarise))
        run.step(NotesAiMachine.failed(run.state, listOf("The model returned nothing.")))

        val failed = run.state as NotesAiState.Failed
        assertTrue(failed.retriesRewrite)

        run.step(NotesAiMachine.retry(run.state))
        assertEquals(
            NotesAiEffect.Transform(AiTransformTask.Summarise),
            run.effects.last(),
        )
        assertEquals(
            "a retried rewrite must never become a structured ask",
            0,
            run.effects.count { it is NotesAiEffect.Interpret },
        )
    }

    @Test
    fun `retrying a failed structured ask still re-asks the structured way`() {
        val run = Run()
        run.step(NotesAiMachine.ask(run.state, "buat list esok", hasNote = false))
        run.step(NotesAiMachine.failed(run.state, listOf("it timed out")))
        run.step(NotesAiMachine.retry(run.state))
        assertEquals(2, run.effects.count { it is NotesAiEffect.Interpret })
        assertEquals(0, run.effects.count { it is NotesAiEffect.Transform })
    }

    @Test
    fun `a typed rewrite also survives a retry as a rewrite`() {
        val run = Run()
        run.step(NotesAiMachine.ask(run.state, "ringkaskan note ni", hasNote = true))
        run.step(NotesAiMachine.failed(run.state, listOf("The model ran out of time.")))
        run.step(NotesAiMachine.retry(run.state))
        assertEquals(0, run.effects.count { it is NotesAiEffect.Interpret })
        assertEquals(2, run.effects.count { it is NotesAiEffect.Transform })
    }

    // ------------------------------------------ a failure says what happened

    @Test
    fun `a proposal Notes cannot save says what it was`() {
        // "Orbit couldn't safely create this yet" was the message for all of
        // these, which is what sent people back to the text field to guess.
        val cases = mapOf(
            AiAction.None to "didn't find anything to save",
            AiAction.AddExpense(5000L, "minyak") to "Money entry",
            AiAction.AddIncome(320000L, "gaji") to "Money entry",
            AiAction.AddWorkoutSet("bench") to "Gym entry",
        )
        for ((action, expected) in cases) {
            val step = NotesAiMachine.interpreted(NotesAiState.Thinking("x"), action)
            val failed = step.state as NotesAiState.Failed
            assertTrue(
                "$action said: ${failed.reasons}",
                failed.reasons.any { it.contains(expected) },
            )
            assertTrue(failed.diagnostic.contains("action="))
        }
    }

    @Test
    fun `a none result points at the note flow rather than at the text field`() {
        val step = NotesAiMachine.interpreted(NotesAiState.Thinking("ringkaskan note ni"), AiAction.None)
        val failed = step.state as NotesAiState.Failed
        assertTrue(failed.reasons.any { it.contains("open the note", ignoreCase = true) })
    }

    @Test
    fun `a saveable proposal still becomes a preview`() {
        val step = NotesAiMachine.interpreted(
            NotesAiState.Thinking("buat list"),
            AiAction.AddChecklist("barang", listOf("ayam", "ikan")),
        )
        assertTrue(step.state is NotesAiState.Previewing)
        assertNull(step.effect)
    }
}
