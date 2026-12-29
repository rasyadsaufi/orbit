package com.squid.orbit.ask

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.ai.domain.AiStopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Ask button, and the late readiness answer that used to kill it.
 *
 * ## The defect
 *
 * `checkReadiness` assigned `_state.value` unconditionally *after*
 * `AiRepository.readiness` had suspended on `Dispatchers.IO` to stat the model
 * file. While it was suspended the sheet carried on living — the person typed
 * and pressed Ask, or a routed proposal was seeded straight into a preview —
 * and the late answer then overwrote whatever had been reached, almost always
 * back to `Idle`.
 *
 * On screen that is the empty Ask body with its *placeholder* showing and a
 * correctly-disabled Ask button, which reads exactly like "I typed a prompt and
 * Ask is dead". The field really was empty; the state under it had been thrown
 * away.
 *
 * ## What is tested here, and what cannot be
 *
 * The button's own predicate is `text.isNotBlank()` in Compose, so the blank /
 * non-blank half of it cannot run off-device. What can — and what actually
 * broke — is the **state** half: which states accept an Ask, and which states a
 * readiness answer is allowed to replace. Both are pure functions on the
 * machine.
 *
 * The matrix below is the one the symptom calls for, with the state standing in
 * for the sheet the person is looking at.
 */
class AskReadinessTest {

    private val expense = AiAction.AddExpense(amountCents = 5_000L, description = "minyak")

    private fun proposal() = AiProposal(
        action = expense,
        rawOutput = """{"action":"add_expense"}""",
        stopReason = AiStopReason.JsonComplete,
        elapsedMs = 1_200L,
        tokenCount = 24,
    )

    private fun routed(): AskOrbitState =
        AskOrbitMachine.routed(AskOrbitState.Thinking("aku spend rm50 minyak"), proposal()).state

    // ------------------------------------------------- when Ask may be pressed

    @Test
    fun `a non-blank prompt from idle starts a generation`() {
        // nonblank + idle + model available -> enabled, and pressing it works.
        val step = AskOrbitMachine.ask(AskOrbitState.Idle, "aku spend rm50 minyak tadi")
        assertEquals(AskOrbitState.Thinking("aku spend rm50 minyak tadi"), step.state)
        assertEquals(AskOrbitEffect.Interpret("aku spend rm50 minyak tadi"), step.effect)
    }

    @Test
    fun `a blank prompt from idle does nothing`() {
        // blank + idle -> disabled. The machine refuses it too, so a stray tap
        // on a disabled button could not start a minute of CPU either.
        assertNull(AskOrbitMachine.ask(AskOrbitState.Idle, "   ").effect)
    }

    @Test
    fun `asking does not depend on the model being loaded`() {
        /*
         * nonblank + model unloaded-but-available -> enabled.
         *
         * Stated as a structural fact rather than a scenario: `ask` takes a
         * state and a prompt and nothing else. There is no residency flag, no
         * prepared-session handle and no prefix-cache token it could consult,
         * so an idle unload cannot leave Ask stuck. Acquiring the model is what
         * pressing Ask *starts*.
         */
        val params = AskOrbitMachine::class.java.methods
            .first { it.name == "ask" }
            .parameterTypes
            .map { it.simpleName }
        assertEquals(listOf("AskOrbitState", "String"), params)
    }

    @Test
    fun `asking while thinking is refused`() {
        // nonblank + thinking -> disabled.
        val thinking = AskOrbitState.Thinking("first")
        val step = AskOrbitMachine.ask(thinking, "second")
        assertEquals(thinking, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `cancelling a generation makes Ask available again`() {
        // after cancel returns idle -> enabled again.
        val idle = AskOrbitMachine.cancel(AskOrbitState.Thinking("aku spend rm50")).state
        assertEquals(AskOrbitState.Idle, idle)
        assertNotNull(AskOrbitMachine.ask(idle, "cuba lagi").effect)
    }

    @Test
    fun `a failure leaves Ask available again`() {
        // after failure -> enabled again, by Retry or by typing something new.
        val failed = AskOrbitMachine
            .engineFailed(AskOrbitState.Thinking("aku spend rm50"), listOf("timed out"))
            .state
        assertNotNull(AskOrbitMachine.retry(failed).effect)
        assertNotNull(AskOrbitMachine.ask(failed, "sesuatu yang lain").effect)
    }

    // ------------------------------------------------ the late readiness answer

    @Test
    fun `readiness may settle an idle sheet`() {
        assertTrue(AskOrbitMachine.readinessApplies(AskOrbitState.Idle))
    }

    @Test
    fun `readiness may replace an unavailable sheet`() {
        // The model finishing its download is the case this exists for.
        assertTrue(
            AskOrbitMachine.readinessApplies(
                AskOrbitState.Unavailable(AskOrbitUnavailable.ModelMissing),
            ),
        )
    }

    @Test
    fun `a late readiness answer does not kill a generation in flight`() {
        // The contextual symptom: type, press Ask, and the sheet drops back to
        // an empty field with Ask disabled while the generation runs orphaned.
        assertFalse(AskOrbitMachine.readinessApplies(AskOrbitState.Thinking("aku spend rm50")))
    }

    @Test
    fun `a late readiness answer does not discard a routed proposal`() {
        // The symptom in the screenshot: the owner label is still above the
        // sheet, because it is a host parameter, but the preview underneath it
        // has been replaced by the empty Ask body.
        assertFalse(AskOrbitMachine.readinessApplies(routed()))
    }

    @Test
    fun `a late readiness answer does not wipe a failure message`() {
        assertFalse(
            AskOrbitMachine.readinessApplies(
                AskOrbitState.Failed("aku spend rm50", AskFailure.EngineFailed),
            ),
        )
    }

    @Test
    fun `only idle and unavailable accept a readiness answer`() {
        // The whole rule in one assertion, over every state the machine has, so
        // a sixth state has to decide where it belongs.
        val names = AskOrbitState::class.java.declaredClasses.map { it.simpleName }.toSet()
        assertEquals(
            setOf("Idle", "Unavailable", "Thinking", "Routed", "Failed"),
            names,
        )
        val accepting = listOf<AskOrbitState>(
            AskOrbitState.Idle,
            AskOrbitState.Unavailable(AskOrbitUnavailable.NoRuntime),
        )
        val refusing = listOf(
            AskOrbitState.Thinking("x"),
            routed(),
            AskOrbitState.Failed("x", AskFailure.NotUnderstood),
        )
        for (state in accepting) {
            assertTrue("$state should accept readiness", AskOrbitMachine.readinessApplies(state))
        }
        for (state in refusing) {
            assertFalse("$state should refuse readiness", AskOrbitMachine.readinessApplies(state))
        }
    }
}
