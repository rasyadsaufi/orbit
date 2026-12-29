package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.ai.domain.AiAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Notes' Ask button, and the late readiness answer that used to kill it.
 *
 * See `AskReadinessTest` for the full description of the defect. Notes'
 * `checkReadiness` is keyed on `Unit` rather than on a `ready` flag, so it fires
 * the moment the sheet opens — but `AiRepository.readiness` still hops to
 * `Dispatchers.IO` to stat a 1.2 GB model file, and the channel sheet focuses
 * its field immediately. Typing and pressing Ask inside that window was enough.
 */
class NotesAiReadinessTest {

    private fun previewing(): NotesAiState {
        val asked = NotesAiMachine.ask(NotesAiState.Idle, "buat checklist beli ayam ikan sayur")
        return NotesAiMachine.interpreted(
            asked.state,
            AiAction.AddChecklist(title = "pasar", items = listOf("ayam", "ikan", "sayur")),
        ).state
    }

    // ------------------------------------------------- when Ask may be pressed

    @Test
    fun `a non-blank prompt from idle starts a generation`() {
        val step = NotesAiMachine.ask(NotesAiState.Idle, "buat checklist beli ayam ikan sayur")
        assertEquals(
            NotesAiState.Thinking("buat checklist beli ayam ikan sayur"),
            step.state,
        )
        assertEquals(
            NotesAiEffect.Interpret("buat checklist beli ayam ikan sayur"),
            step.effect,
        )
    }

    @Test
    fun `a blank prompt from idle does nothing`() {
        assertNull(NotesAiMachine.ask(NotesAiState.Idle, "   ").effect)
    }

    @Test
    fun `asking does not depend on the model being loaded`() {
        // `ask` takes a state, a prompt and whether a note is open — no
        // residency flag, no prepared-session handle, no prefix-cache token. An
        // idle unload cannot leave Ask stuck.
        val params = NotesAiMachine::class.java.methods
            .first { it.name == "ask" }
            .parameterTypes
            .map { it.simpleName }
        assertEquals(listOf("NotesAiState", "String", "boolean"), params)
    }

    @Test
    fun `asking while thinking is refused`() {
        assertNull(NotesAiMachine.ask(NotesAiState.Thinking("first"), "second").effect)
    }

    @Test
    fun `cancelling a generation makes Ask available again`() {
        val idle = NotesAiMachine.cancel(NotesAiState.Thinking("buat checklist")).state
        assertEquals(NotesAiState.Idle, idle)
        assertNotNull(NotesAiMachine.ask(idle, "cuba lagi").effect)
    }

    @Test
    fun `a failure leaves Ask available again`() {
        val failed = NotesAiMachine
            .failed(NotesAiState.Thinking("buat checklist"), listOf("timed out"))
            .state
        assertNotNull(NotesAiMachine.retry(failed).effect)
    }

    // ------------------------------------------------ the late readiness answer

    @Test
    fun `readiness may settle an idle sheet`() {
        assertTrue(NotesAiMachine.readinessApplies(NotesAiState.Idle))
    }

    @Test
    fun `readiness may replace an unavailable sheet`() {
        assertTrue(
            NotesAiMachine.readinessApplies(
                NotesAiState.Unavailable(NotesAiUnavailable.ModelMissing),
            ),
        )
    }

    @Test
    fun `a late readiness answer does not kill a generation in flight`() {
        assertFalse(NotesAiMachine.readinessApplies(NotesAiState.Thinking("buat checklist")))
    }

    @Test
    fun `a late readiness answer does not discard a draft being checked`() {
        assertFalse(NotesAiMachine.readinessApplies(previewing()))
    }

    @Test
    fun `only idle and unavailable accept a readiness answer`() {
        val names = NotesAiState::class.java.declaredClasses.map { it.simpleName }.toSet()
        assertEquals(
            setOf("Idle", "Unavailable", "Thinking", "Previewing", "Saving", "Done", "Failed"),
            names,
        )
        for (state in listOf<NotesAiState>(
            NotesAiState.Idle,
            NotesAiState.Unavailable(NotesAiUnavailable.NoRuntime),
        )) {
            assertTrue("$state should accept readiness", NotesAiMachine.readinessApplies(state))
        }
        for (state in listOf(
            NotesAiState.Thinking("x"),
            previewing(),
            NotesAiState.Done("Saved"),
            NotesAiState.Failed("x", listOf("nope")),
        )) {
            assertFalse("$state should refuse readiness", NotesAiMachine.readinessApplies(state))
        }
    }
}
