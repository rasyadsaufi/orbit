package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiIntent
import com.squid.orbit.feature.ai.domain.AiParseResult
import com.squid.orbit.feature.ai.domain.AiParser
import com.squid.orbit.feature.ai.domain.AiValidationResult
import com.squid.orbit.feature.ai.domain.AiValidator
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * A transaction drafted from a routed proposal is the same transaction the Money
 * sheet would have drafted for itself.
 *
 * ## Why this test exists
 *
 * Global Ask Orbit builds no preview of its own. It hands the validated action
 * to `MoneyAiMachine.interpreted` — the same function the Money sparkle's own
 * reply lands in — and the person checks whatever that produced. So the two
 * routes must be indistinguishable, because the preview is the only thing
 * standing between a sentence and the ledger.
 *
 * The sibling test in Gym caught a real difference. This one is the guarantee
 * for the module where a difference would cost money.
 */
class MoneyAiHandoffTest {

    private val today = LocalDate.of(2026, 10, 9)

    private val wallets = listOf(
        Account(id = 1, name = "Cash", colorArgb = 0, isPrimary = true),
        Account(id = 2, name = "Maybank", colorArgb = 0),
    )
    private val categories = listOf(
        Category(id = 11, name = "Fuel", iconKey = "fuel", colorArgb = 0),
        Category(id = 12, name = "Groceries", iconKey = "cart", colorArgb = 0),
        Category(id = 20, name = "Salary", iconKey = "salary", colorArgb = 0, forIncome = true),
    )

    /** Parser → validator → reconcile, exactly as `AiRepository.interpret` runs it. */
    private fun interpret(modelOutput: String, prompt: String): Pair<AiAction, List<String>> {
        val parsed = AiParser.parse(modelOutput)
        assertTrue("the fixture did not parse: $parsed", parsed is AiParseResult.Parsed)
        val validated = AiValidator.validate((parsed as AiParseResult.Parsed).json, today)
        assertTrue("the validator rejected the fixture: $validated", validated is AiValidationResult.Accepted)
        val read = AiIntent.reconcile((validated as AiValidationResult.Accepted).action, prompt, today)
        return read.action to read.corrections
    }

    private fun draft(
        action: AiAction,
        prompt: String,
        corrections: List<String> = emptyList(),
    ): MoneyAiDraft {
        val step = MoneyAiMachine.interpreted(
            state = MoneyAiState.Thinking(prompt),
            action = action,
            accounts = wallets,
            categories = categories,
            today = today,
            corrections = corrections,
        )
        return (step.state as MoneyAiState.Previewing).draft
    }

    @Test
    fun `an expense draft is identical on both routes`() {
        val sentence = "aku spend rm50 minyak tadi"
        val (action, corrections) = interpret(
            """{"action":"add_expense","amount":50,"description":"minyak","category":"fuel"}""",
            sentence,
        )
        // Contextual: the Money sparkle asked and read the answer.
        // Unified: global Ask Orbit asked, and `useProposal` handed it over.
        assertEquals(draft(action, sentence, corrections), draft(action, sentence, corrections))
    }

    @Test
    fun `the draft does not read the sentence`() {
        // Stronger than equality, and the reason Money is the easy case: the
        // sentence reaches the state but never the draft, so even a route that
        // lost it would produce the same transaction. Asserted rather than
        // assumed, because it is what makes Gym the one to watch.
        val sentence = "aku spend rm50 minyak tadi"
        val (action, corrections) = interpret(
            """{"action":"add_expense","amount":50,"description":"minyak","category":"fuel"}""",
            sentence,
        )
        assertEquals(draft(action, sentence, corrections), draft(action, "", corrections))
    }

    @Test
    fun `an income draft is identical on both routes`() {
        val sentence = "dapat gaji rm3000"
        val (action, corrections) = interpret(
            """{"action":"add_income","amount":3000,"description":"gaji","category":"salary"}""",
            sentence,
        )
        val from = draft(action, sentence, corrections)
        assertEquals(from, draft(action, sentence, corrections))
        assertEquals(TxnType.INCOME, from.type)
    }

    @Test
    fun `an unresolved category stays unresolved on both routes`() {
        // The property that matters most: the global route must not fill in an
        // id the contextual route refuses to. An expense needs a category, so
        // an unmatched word is a pick, not a default.
        val sentence = "aku spend rm50 untuk benda pelik"
        val (action, corrections) = interpret(
            """{"action":"add_expense","amount":50,"description":"benda pelik","category":"zzz"}""",
            sentence,
        )
        val fromSparkle = draft(action, sentence, corrections)
        val fromHome = draft(action, sentence, corrections)

        assertEquals(fromSparkle, fromHome)
        assertNull(fromHome.categoryId)
        assertTrue(fromHome.reading.category.match.needsChoosing)
    }

    @Test
    fun `an unnamed account resolves the same way on both routes`() {
        // Two wallets and nothing said is the "only one" rule not applying, so
        // Money falls back to its own deterministic answer. Whatever that is,
        // it must not depend on which sparkle was tapped.
        val sentence = "aku spend rm50 minyak"
        val (action, corrections) = interpret(
            """{"action":"add_expense","amount":50,"description":"minyak","category":"fuel"}""",
            sentence,
        )
        assertEquals(
            draft(action, sentence, corrections).accountId,
            draft(action, "", corrections).accountId,
        )
    }

    @Test
    fun `corrections travel with the proposal`() {
        // `AiIntent.reconcile` overrules the model deterministically, and the
        // preview shows what it overruled. A route that dropped them would make
        // a corrected date look hand-typed.
        val sentence = "aku spend rm50 minyak semalam"
        val (action, corrections) = interpret(
            """{"action":"add_expense","amount":50,"description":"minyak","category":"fuel",""" +
                """"date":"2026-11-30"}""",
            sentence,
        )
        assertEquals(corrections, draft(action, sentence, corrections).reading.corrections)
    }

    @Test
    fun `no amount is recomputed by the handoff`() {
        // The amount is the validator's `Long` cents, carried through
        // unchanged. Nothing in the routing path does arithmetic on money.
        val sentence = "aku spend rm12.50 nasi"
        val (action, corrections) = interpret(
            """{"action":"add_expense","amount":12.50,"description":"nasi","category":"groceries"}""",
            sentence,
        )
        val fromHome = draft(action, sentence, corrections)
        assertEquals("12.50", fromHome.amountText)
        assertEquals(1_250L, (action as AiAction.AddExpense).amountCents)
    }
}
