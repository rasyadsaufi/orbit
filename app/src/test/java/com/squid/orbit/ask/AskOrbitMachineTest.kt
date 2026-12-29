package com.squid.orbit.ask

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.ai.domain.AiStopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The global machine's transitions, and the three guarantees that are about
 * Phase 5 rather than about state.
 *
 * - **One inference per request.** Exactly one `Interpret` effect comes out of
 *   one Ask, and reaching `Routed` produces no further effect — nothing asks the
 *   model a second time.
 * - **Nothing is ever written here.** There is no save effect to emit, and the
 *   set of effect types is asserted so one cannot quietly be added.
 * - **The whole proposal survives the handoff.** The action *and* the
 *   corrections arrive at the feature unchanged and by identity, so there is no
 *   copy that could differ from what the routing decision was made on.
 */
class AskOrbitMachineTest {

    private val expense = AiAction.AddExpense(amountCents = 5_000L, description = "minyak")

    private fun proposal(
        action: AiAction = expense,
        corrections: List<String> = emptyList(),
    ) = AiProposal(
        action = action,
        rawOutput = """{"action":"add_expense"}""",
        stopReason = AiStopReason.JsonComplete,
        elapsedMs = 1_200L,
        tokenCount = 24,
        corrections = corrections,
    )

    // ----------------------------------------------------------------- asking

    @Test
    fun `asking starts one generation and keeps the prompt`() {
        val step = AskOrbitMachine.ask(AskOrbitState.Idle, "  aku spend rm50 minyak tadi  ")
        assertEquals(AskOrbitState.Thinking("aku spend rm50 minyak tadi"), step.state)
        assertEquals(AskOrbitEffect.Interpret("aku spend rm50 minyak tadi"), step.effect)
    }

    @Test
    fun `a blank prompt spends no CPU`() {
        val step = AskOrbitMachine.ask(AskOrbitState.Idle, "   ")
        assertEquals(AskOrbitState.Idle, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `a second Ask while thinking is a stray tap`() {
        val thinking = AskOrbitState.Thinking("first")
        val step = AskOrbitMachine.ask(thinking, "second")
        assertEquals(thinking, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `a second Ask while a feature sheet is open is ignored`() {
        // The feature's preview is in front of the person and owns what happens
        // next. Starting a global generation behind it would replace what they
        // are looking at.
        val routed = AskOrbitMachine
            .routed(AskOrbitState.Thinking("aku spend rm50"), proposal())
            .state
        val step = AskOrbitMachine.ask(routed, "something else")
        assertEquals(routed, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `asking does nothing when the runtime is unavailable`() {
        val state = AskOrbitState.Unavailable(AskOrbitUnavailable.ModelMissing)
        val step = AskOrbitMachine.ask(state, "aku spend rm50 minyak")
        assertEquals(state, step.state)
        assertNull(step.effect)
    }

    // --------------------------------------------------------------- routing

    @Test
    fun `a validated proposal routes to its owner and asks nothing more`() {
        val step = AskOrbitMachine.routed(AskOrbitState.Thinking("aku spend rm50 minyak"), proposal())
        val routed = step.state as AskOrbitState.Routed

        assertEquals(AskOwner.Money, routed.route.owner)
        assertEquals("Expense", routed.route.kind)
        // The single-inference guarantee, as a property of the reducer: there
        // is nothing for the shell to run on arriving at Routed.
        assertNull(step.effect)
    }

    @Test
    fun `the whole proposal is handed over by identity`() {
        val sent = proposal(corrections = listOf("date moved to today"))
        val routed = AskOrbitMachine
            .routed(AskOrbitState.Thinking("aku spend rm50 minyak esok"), sent)
            .state as AskOrbitState.Routed

        // Not a copy and not a rebuild: the feature receives exactly the object
        // the routing decision was made on, corrections included.
        assertSame(sent, routed.proposal)
        assertEquals(listOf("date moved to today"), routed.proposal.corrections)
    }

    @Test
    fun `the prompt is kept so the label and a retry both have it`() {
        val routed = AskOrbitMachine
            .routed(AskOrbitState.Thinking("aku spend rm50 minyak"), proposal())
            .state as AskOrbitState.Routed
        assertEquals("aku spend rm50 minyak", routed.prompt)
    }

    @Test
    fun `a none action is nothing to record rather than a note`() {
        // The case the `else → Notes` fallback would have turned into a note
        // nobody asked for.
        val step = AskOrbitMachine.routed(
            AskOrbitState.Thinking("apa khabar"),
            proposal(action = AiAction.None),
        )
        val failed = step.state as AskOrbitState.Failed
        assertEquals(AskFailure.NothingToRecord, failed.reason)
        assertEquals("apa khabar", failed.prompt)
        assertTrue(failed.diagnostic.contains("none"))
    }

    @Test
    fun `a two-part sentence is refused rather than half-previewed`() {
        val step = AskOrbitMachine.routed(
            AskOrbitState.Thinking("aku spend rm20 lepas tu log bench 60kg 8 reps"),
            proposal(),
        )
        val failed = step.state as AskOrbitState.Failed
        assertEquals(AskFailure.TwoRequests, failed.reason)
        // Says which two it found, so the refusal is actionable.
        assertTrue(failed.diagnostic.contains("Money"))
        assertTrue(failed.diagnostic.contains("Gym"))
    }

    @Test
    fun `nothing to record is checked before two requests`() {
        // A greeting with a sequencing phrase in it is still a greeting. The
        // order matters: reporting "that looks like two things" for a sentence
        // with no action in it would be a wrong diagnosis.
        val step = AskOrbitMachine.routed(
            AskOrbitState.Thinking("hello rm lepas tu reps"),
            proposal(action = AiAction.None),
        )
        assertEquals(
            AskFailure.NothingToRecord,
            (step.state as AskOrbitState.Failed).reason,
        )
    }

    @Test
    fun `a reply arriving after Cancel does not open a preview`() {
        // The whole reason `routed` is guarded on Thinking. A generation that
        // finishes after the person closed the sheet must not put one back.
        val step = AskOrbitMachine.routed(AskOrbitState.Idle, proposal())
        assertEquals(AskOrbitState.Idle, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `a reply arriving after a failure does not open a preview`() {
        val failed = AskOrbitState.Failed("aku spend rm50", AskFailure.EngineFailed)
        val step = AskOrbitMachine.routed(failed, proposal())
        assertEquals(failed, step.state)
    }

    // -------------------------------------------------------------- failures

    @Test
    fun `a parser failure keeps the prompt and the reasons`() {
        val step = AskOrbitMachine.notUnderstood(
            AskOrbitState.Thinking("aku spend rm50 minyak"),
            listOf("amount: not a number"),
            diagnostic = "structured: 1 rejection",
        )
        val failed = step.state as AskOrbitState.Failed
        assertEquals(AskFailure.NotUnderstood, failed.reason)
        assertEquals("aku spend rm50 minyak", failed.prompt)
        assertEquals(listOf("amount: not a number"), failed.reasons)
        assertEquals("structured: 1 rejection", failed.diagnostic)
    }

    @Test
    fun `an engine failure keeps the prompt`() {
        val step = AskOrbitMachine.engineFailed(
            AskOrbitState.Thinking("aku spend rm50 minyak"),
            listOf("timed out"),
        )
        val failed = step.state as AskOrbitState.Failed
        assertEquals(AskFailure.EngineFailed, failed.reason)
        assertEquals("aku spend rm50 minyak", failed.prompt)
    }

    @Test
    fun `a second failure keeps the prompt from the first`() {
        // So Retry still works after a retry that also failed.
        val first = AskOrbitMachine
            .engineFailed(AskOrbitState.Thinking("aku spend rm50"), listOf("timed out"))
            .state
        val second = AskOrbitMachine.engineFailed(first, listOf("timed out again")).state
        assertEquals("aku spend rm50", (second as AskOrbitState.Failed).prompt)
    }

    @Test
    fun `retry reuses the prompt and runs one generation`() {
        val failed = AskOrbitState.Failed("aku spend rm50 minyak", AskFailure.EngineFailed)
        val step = AskOrbitMachine.retry(failed)
        assertEquals(AskOrbitState.Thinking("aku spend rm50 minyak"), step.state)
        assertEquals(AskOrbitEffect.Interpret("aku spend rm50 minyak"), step.effect)
    }

    @Test
    fun `retry from anywhere else does nothing`() {
        assertEquals(AskOrbitState.Idle, AskOrbitMachine.retry(AskOrbitState.Idle).state)
        val thinking = AskOrbitState.Thinking("x")
        assertEquals(thinking, AskOrbitMachine.retry(thinking).state)
    }

    @Test
    fun `retry with no prompt goes back to the field`() {
        val failed = AskOrbitState.Failed("", AskFailure.EngineFailed)
        val step = AskOrbitMachine.retry(failed)
        assertEquals(AskOrbitState.Idle, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `a two-requests failure does not offer a retry`() {
        // The same sentence would be refused again. Offering the button would
        // be offering a loop.
        assertTrue(!AskFailure.TwoRequests.offersRetry)
        assertTrue(AskFailure.NotUnderstood.offersRetry)
        assertTrue(AskFailure.EngineFailed.offersRetry)
        assertTrue(AskFailure.NothingToRecord.offersRetry)
    }

    // ---------------------------------------------------------- cancellation

    @Test
    fun `cancel from thinking stops the generation`() {
        val step = AskOrbitMachine.cancel(AskOrbitState.Thinking("aku spend rm50"))
        assertEquals(AskOrbitState.Idle, step.state)
        assertEquals(AskOrbitEffect.StopGenerating, step.effect)
    }

    @Test
    fun `cancel from a routed state writes nothing`() {
        // It cannot: this machine has no save. What the person is looking at
        // belongs to a feature, and that feature's own cancel is what runs.
        val routed = AskOrbitMachine
            .routed(AskOrbitState.Thinking("aku spend rm50"), proposal())
            .state
        val step = AskOrbitMachine.cancel(routed)
        assertEquals(AskOrbitState.Idle, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `cancel from unavailable stays unavailable`() {
        // Nothing about closing a sheet makes the model appear.
        val state = AskOrbitState.Unavailable(AskOrbitUnavailable.ModelMissing)
        assertEquals(state, AskOrbitMachine.cancel(state).state)
    }

    @Test
    fun `cancel never produces a save`() {
        val states = listOf(
            AskOrbitState.Idle,
            AskOrbitState.Thinking("x"),
            AskOrbitState.Failed("x", AskFailure.NotUnderstood),
            AskOrbitMachine.routed(AskOrbitState.Thinking("x"), proposal()).state,
            AskOrbitState.Unavailable(AskOrbitUnavailable.NoRuntime),
        )
        for (state in states) {
            val effect = AskOrbitMachine.cancel(state).effect
            assertTrue(
                "cancel from $state produced $effect",
                effect == null || effect is AskOrbitEffect.StopGenerating,
            )
        }
    }

    // ------------------------------------------------- there is no save path

    @Test
    fun `the machine has exactly two effects and neither writes`() {
        // The structural half of "global Ask Orbit performs no save": a third
        // effect, or a renamed one, fails here. `AskOrbitViewModel`'s `when`
        // over this type is exhaustive, so adding one also fails to compile
        // until somebody writes what it does.
        // Java reflection on the nested types rather than `sealedSubclasses`,
        // which needs kotlin-reflect on the classpath.
        val names = AskOrbitEffect::class.java.declaredClasses.map { it.simpleName }.toSet()
        assertEquals(setOf("Interpret", "StopGenerating"), names)
    }

    @Test
    fun `the machine has no previewing or saving state`() {
        // Those belong to the four feature machines, which have the tests for
        // them. A `Previewing` here would be the second preview this phase
        // exists to avoid.
        val names = AskOrbitState::class.java.declaredClasses.map { it.simpleName }.toSet()
        assertEquals(
            setOf("Idle", "Unavailable", "Thinking", "Routed", "Failed"),
            names,
        )
    }

    @Test
    fun `one Ask produces exactly one Interpret across the whole flow`() {
        // Walks the only path a successful request takes and counts.
        var interprets = 0
        fun count(step: AskOrbitStep): AskOrbitState {
            if (step.effect is AskOrbitEffect.Interpret) interprets++
            return step.state
        }

        var state = count(AskOrbitMachine.ask(AskOrbitState.Idle, "aku spend rm50 minyak"))
        state = count(AskOrbitMachine.routed(state, proposal()))

        assertTrue(state is AskOrbitState.Routed)
        assertEquals(1, interprets)
    }
}
