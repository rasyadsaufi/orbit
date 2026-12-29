package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Money's Ask button, and the late readiness answer that used to kill it.
 *
 * See `AskReadinessTest` for the full description of the defect. In Money the
 * window was the widest of the three, because `checkReadiness` is keyed on
 * `money.ready` — it fires when Room delivers the accounts, a moment *after*
 * the sheet is already on screen and typeable.
 *
 * The button's own predicate is `text.isNotBlank()` in Compose and cannot run
 * off-device. What is tested here is the state half: which states accept an
 * Ask, and which states a readiness answer may replace.
 */
class MoneyAiReadinessTest {

    private val today = LocalDate.of(2026, 10, 9)
    private val noon = LocalTime.of(12, 0)

    private val wallets = listOf(Account(id = 1, name = "Cash", colorArgb = 0, isPrimary = true))
    private val categories = listOf(
        Category(id = 11, name = "Fuel", iconKey = "fuel", colorArgb = 0),
    )

    private val expense = AiAction.AddExpense(amountCents = 5_000L, description = "minyak")

    private fun previewing(): MoneyAiState {
        val asked = MoneyAiMachine.ask(MoneyAiState.Idle, "aku spend rm50 minyak tadi")
        return MoneyAiMachine.interpreted(asked.state, expense, wallets, categories, today).state
    }

    private fun saving(): MoneyAiState =
        MoneyAiMachine.confirm(previewing(), noon).state

    // ------------------------------------------------- when Ask may be pressed

    @Test
    fun `a non-blank prompt from idle starts a generation`() {
        val step = MoneyAiMachine.ask(MoneyAiState.Idle, "aku spend rm50 minyak tadi")
        assertEquals(MoneyAiState.Thinking("aku spend rm50 minyak tadi"), step.state)
        assertEquals(MoneyAiEffect.Interpret("aku spend rm50 minyak tadi"), step.effect)
    }

    @Test
    fun `a blank prompt from idle does nothing`() {
        assertNull(MoneyAiMachine.ask(MoneyAiState.Idle, "   ").effect)
    }

    @Test
    fun `asking does not depend on the model being loaded`() {
        // There is no residency flag, prepared-session handle or prefix-cache
        // token for `ask` to consult: it takes a state and a prompt. An idle
        // unload therefore cannot leave Ask stuck — acquiring the model is what
        // pressing Ask starts.
        val params = MoneyAiMachine::class.java.methods
            .first { it.name == "ask" }
            .parameterTypes
            .map { it.simpleName }
        assertEquals(listOf("MoneyAiState", "String"), params)
    }

    @Test
    fun `asking while thinking is refused`() {
        val thinking = MoneyAiState.Thinking("first")
        assertNull(MoneyAiMachine.ask(thinking, "second").effect)
    }

    @Test
    fun `cancelling a generation makes Ask available again`() {
        val idle = MoneyAiMachine.cancel(MoneyAiState.Thinking("aku spend rm50")).state
        assertEquals(MoneyAiState.Idle, idle)
        assertNotNull(MoneyAiMachine.ask(idle, "cuba lagi").effect)
    }

    @Test
    fun `a failure leaves Ask available again`() {
        val failed = MoneyAiMachine.failed(MoneyAiState.Thinking("aku spend rm50"), listOf("timed out")).state
        assertNotNull(MoneyAiMachine.retry(failed).effect)
    }

    // ------------------------------------------------ the late readiness answer

    @Test
    fun `readiness may settle an idle sheet`() {
        assertTrue(MoneyAiMachine.readinessApplies(MoneyAiState.Idle))
    }

    @Test
    fun `readiness may replace an unavailable sheet`() {
        assertTrue(
            MoneyAiMachine.readinessApplies(
                MoneyAiState.Unavailable(MoneyAiUnavailable.NoAccounts),
            ),
        )
    }

    @Test
    fun `a late readiness answer does not kill a generation in flight`() {
        assertFalse(MoneyAiMachine.readinessApplies(MoneyAiState.Thinking("aku spend rm50")))
    }

    @Test
    fun `a late readiness answer does not discard a transaction being checked`() {
        // The one that would cost money: a draft the person is reading, thrown
        // away and replaced with an empty field.
        assertFalse(MoneyAiMachine.readinessApplies(previewing()))
    }

    @Test
    fun `a late readiness answer does not interrupt a save`() {
        assertFalse(MoneyAiMachine.readinessApplies(saving()))
    }

    @Test
    fun `only idle and unavailable accept a readiness answer`() {
        val names = MoneyAiState::class.java.declaredClasses.map { it.simpleName }.toSet()
        assertEquals(
            setOf("Idle", "Unavailable", "Thinking", "Previewing", "Saving", "Done", "Failed"),
            names,
        )
        for (state in listOf<MoneyAiState>(
            MoneyAiState.Idle,
            MoneyAiState.Unavailable(MoneyAiUnavailable.ModelMissing),
        )) {
            assertTrue("$state should accept readiness", MoneyAiMachine.readinessApplies(state))
        }
        for (state in listOf(
            MoneyAiState.Thinking("x"),
            previewing(),
            saving(),
            MoneyAiState.Done("Saved"),
            MoneyAiState.Failed("x", listOf("nope")),
        )) {
            assertFalse("$state should refuse readiness", MoneyAiMachine.readinessApplies(state))
        }
    }
}
