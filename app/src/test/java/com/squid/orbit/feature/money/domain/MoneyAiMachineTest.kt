package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * The sheet's transitions, and the two guarantees that are about money rather
 * than about state.
 *
 * - **Cancel writes nothing.** There is no path from any cancellable state to a
 *   save effect, from anywhere, at any point.
 * - **Save writes once.** However many times it is tapped.
 *
 * Both are properties of the reducer, so both are tests here rather than
 * something to try on a phone against a real ledger.
 */
class MoneyAiMachineTest {

    private val today = LocalDate.of(2026, 10, 7)
    private val noon = LocalTime.of(12, 0)

    private val wallets = listOf(
        Account(id = 1, name = "Cash", colorArgb = 0, isPrimary = true),
    )
    private val categories = listOf(
        Category(id = 11, name = "Fuel", iconKey = "fuel", colorArgb = 0),
        Category(id = 20, name = "Salary", iconKey = "salary", colorArgb = 0, forIncome = true),
    )

    private val expense = AiAction.AddExpense(
        amountCents = 5_000L,
        description = "minyak",
    )

    /** Idle → Thinking → Previewing, the ordinary way in. */
    private fun previewing(action: AiAction = expense): MoneyAiState.Previewing {
        val asked = MoneyAiMachine.ask(MoneyAiState.Idle, "aku spend rm50 minyak tadi")
        val shown = MoneyAiMachine.interpreted(asked.state, action, wallets, categories, today)
        return shown.state as MoneyAiState.Previewing
    }

    // ----------------------------------------------------------------- asking

    @Test
    fun `asking starts a generation and keeps the prompt`() {
        val step = MoneyAiMachine.ask(MoneyAiState.Idle, "  aku spend rm50 minyak tadi  ")
        assertEquals(MoneyAiState.Thinking("aku spend rm50 minyak tadi"), step.state)
        assertEquals(
            MoneyAiEffect.Interpret("aku spend rm50 minyak tadi"),
            step.effect,
        )
    }

    @Test
    fun `a blank prompt spends no CPU`() {
        val step = MoneyAiMachine.ask(MoneyAiState.Idle, "   ")
        assertEquals(MoneyAiState.Idle, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `a second Ask while thinking is a stray tap`() {
        val thinking = MoneyAiState.Thinking("first")
        val step = MoneyAiMachine.ask(thinking, "second")
        assertEquals(thinking, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `asking does nothing when the runtime is unavailable`() {
        val state = MoneyAiState.Unavailable(MoneyAiUnavailable.ModelMissing)
        val step = MoneyAiMachine.ask(state, "aku spend rm50 minyak")
        assertEquals(state, step.state)
        assertNull(step.effect)
    }

    // ------------------------------------------------------------ previewing

    @Test
    fun `an expense proposal opens a preview that can be saved`() {
        val preview = previewing()
        assertEquals(TxnType.EXPENSE, preview.draft.type)
        assertEquals(5_000L, preview.draft.amountCents)
        assertTrue(preview.canConfirm)
        assertTrue(preview.problems.isEmpty())
    }

    @Test
    fun `a result arriving after Cancel does not reopen the sheet`() {
        // The sheet reopening by itself is the symptom. The guard is that
        // interpreted() only acts on Thinking.
        val cancelled = MoneyAiMachine.cancel(MoneyAiState.Thinking("x")).state
        assertEquals(MoneyAiState.Idle, cancelled)

        val late = MoneyAiMachine.interpreted(cancelled, expense, wallets, categories, today)
        assertEquals(MoneyAiState.Idle, late.state)
        assertNull(late.effect)
    }

    @Test
    fun `a proposal for another feature says which feature`() {
        val step = MoneyAiMachine.interpreted(
            MoneyAiState.Thinking("ingat nak beli bateri"),
            AiAction.AddNote("ingat nak beli bateri"),
            wallets,
            categories,
            today,
        )
        val failed = step.state as MoneyAiState.Failed
        assertTrue(failed.reasons.any { it.contains("Notes") })
        assertTrue(failed.diagnostic.contains("add_note"))
        assertEquals("ingat nak beli bateri", failed.prompt)
    }

    @Test
    fun `a gym proposal says Gym`() {
        val step = MoneyAiMachine.interpreted(
            MoneyAiState.Thinking("bench 60kg"),
            AiAction.AddWorkoutSet("bench", 60_000L, 8, 3, today),
            wallets,
            categories,
            today,
        )
        assertTrue((step.state as MoneyAiState.Failed).reasons.any { it.contains("Gym") })
    }

    @Test
    fun `nothing to record suggests what a transaction looks like`() {
        val step = MoneyAiMachine.interpreted(
            MoneyAiState.Thinking("apa khabar"),
            AiAction.None,
            wallets,
            categories,
            today,
        )
        assertTrue((step.state as MoneyAiState.Failed).reasons.any { it.contains("minyak") })
    }

    // --------------------------------------------------------------- editing

    @Test
    fun `an edit is authoritative and starts no new generation`() {
        val preview = previewing()
        val step = MoneyAiMachine.edited(preview, preview.draft.withAmount("15"))
        assertEquals(1_500L, (step.state as MoneyAiState.Previewing).draft.amountCents)
        assertNull("an edit re-ran the model", step.effect)
    }

    @Test
    fun `an edit that breaks the draft disables Save on the same frame`() {
        val preview = previewing()
        val broken = MoneyAiMachine.edited(preview, preview.draft.withAmount("abc"))
        val state = broken.state as MoneyAiState.Previewing
        assertTrue(!state.canConfirm)
        assertTrue(state.problems.isNotEmpty())

        // And fixing it re-enables Save, with no generation in between.
        val fixed = MoneyAiMachine.edited(state, state.draft.withAmount("15"))
        assertTrue((fixed.state as MoneyAiState.Previewing).canConfirm)
        assertNull(fixed.effect)
    }

    @Test
    fun `an edit outside a preview changes nothing`() {
        val preview = previewing()
        for (state in listOf(
            MoneyAiState.Idle,
            MoneyAiState.Thinking("x"),
            MoneyAiState.Saving(preview.draft),
            MoneyAiState.Done("Expense recorded."),
        )) {
            val step = MoneyAiMachine.edited(state, preview.draft.withAmount("999"))
            assertEquals(state, step.state)
        }
    }

    // ---------------------------------------------------------------- saving

    @Test
    fun `Save produces one save effect and moves out of the preview`() {
        val preview = previewing()
        val step = MoneyAiMachine.confirm(preview, noon)

        assertTrue(step.state is MoneyAiState.Saving)
        val save = step.effect as MoneyAiEffect.Save
        val txn = (save.save as MoneyAiSave.AddTransaction).txn
        assertEquals(5_000L, txn.amountCents)
        assertEquals(TxnType.EXPENSE, txn.type)
    }

    @Test
    fun `tapping Save twice saves once`() {
        val preview = previewing()
        val first = MoneyAiMachine.confirm(preview, noon)
        assertTrue(first.effect is MoneyAiEffect.Save)

        // The second tap sees Saving, which is not a confirmable preview.
        val second = MoneyAiMachine.confirm(first.state, noon)
        assertEquals(first.state, second.state)
        assertNull("a double tap produced a second row", second.effect)

        // And a third, for good measure — a fast double-tap is really three
        // events on a slow frame.
        assertNull(MoneyAiMachine.confirm(second.state, noon).effect)
    }

    @Test
    fun `Save on an invalid draft asks for nothing`() {
        val twoWallets = wallets + Account(id = 2, name = "Maybank", colorArgb = 0)
        val asked = MoneyAiMachine.ask(MoneyAiState.Idle, "aku spend rm50 minyak tadi")
        val preview = MoneyAiMachine.interpreted(
            asked.state, expense, twoWallets, categories, today,
        ).state as MoneyAiState.Previewing

        assertTrue(!preview.canConfirm)
        val step = MoneyAiMachine.confirm(preview, noon)
        assertEquals(preview, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `Save from any non-preview state asks for nothing`() {
        val preview = previewing()
        for (state in listOf(
            MoneyAiState.Idle,
            MoneyAiState.Thinking("x"),
            MoneyAiState.Saving(preview.draft),
            MoneyAiState.Done("Expense recorded."),
            MoneyAiState.Failed("x", listOf("no")),
            MoneyAiState.Unavailable(MoneyAiUnavailable.NoRuntime),
        )) {
            assertNull("$state produced a save", MoneyAiMachine.confirm(state, noon).effect)
        }
    }

    @Test
    fun `a finished save reports what it was`() {
        val expenseDone = MoneyAiMachine.saved(
            MoneyAiState.Saving(previewing().draft), ok = true,
        ).state as MoneyAiState.Done
        assertEquals("Expense recorded.", expenseDone.message)

        val income = previewing(AiAction.AddIncome(250_000L, "gaji")).draft
        val incomeDone = MoneyAiMachine.saved(MoneyAiState.Saving(income), ok = true)
            .state as MoneyAiState.Done
        assertEquals("Income recorded.", incomeDone.message)
    }

    @Test
    fun `a failed save says so instead of claiming success`() {
        val step = MoneyAiMachine.saved(MoneyAiState.Saving(previewing().draft), ok = false)
        assertTrue(step.state is MoneyAiState.Failed)
    }

    @Test
    fun `a save result arriving outside Saving changes nothing`() {
        val preview = previewing()
        assertEquals(preview, MoneyAiMachine.saved(preview, ok = true).state)
    }

    // --------------------------------------------------------------- cancel

    @Test
    fun `Cancel from anywhere writes nothing`() {
        val preview = previewing()
        val states = listOf(
            MoneyAiState.Idle,
            MoneyAiState.Thinking("x"),
            preview,
            MoneyAiState.Done("Expense recorded."),
            MoneyAiState.Failed("x", listOf("no")),
        )
        for (state in states) {
            val step = MoneyAiMachine.cancel(state)
            assertTrue(
                "cancelling from $state produced a save",
                step.effect == null || step.effect is MoneyAiEffect.StopGenerating,
            )
        }
    }

    @Test
    fun `Cancel while thinking stops the generation`() {
        val step = MoneyAiMachine.cancel(MoneyAiState.Thinking("x"))
        assertEquals(MoneyAiState.Idle, step.state)
        assertEquals(MoneyAiEffect.StopGenerating, step.effect)
    }

    @Test
    fun `Cancel while saving is refused rather than pretended`() {
        val saving = MoneyAiState.Saving(previewing().draft)
        val step = MoneyAiMachine.cancel(saving)
        assertEquals(saving, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `Cancel from a preview leaves no draft behind`() {
        val step = MoneyAiMachine.cancel(previewing())
        assertEquals(MoneyAiState.Idle, step.state)
        assertNull(step.effect)
    }

    // ---------------------------------------------------------------- retry

    @Test
    fun `Retry repeats the prompt without re-typing it`() {
        val failed = MoneyAiState.Failed("aku spend rm50 minyak tadi", listOf("nope"))
        val step = MoneyAiMachine.retry(failed)
        assertEquals(MoneyAiState.Thinking("aku spend rm50 minyak tadi"), step.state)
        assertEquals(MoneyAiEffect.Interpret("aku spend rm50 minyak tadi"), step.effect)
    }

    @Test
    fun `Retry with nothing to repeat lands on an empty sheet`() {
        val step = MoneyAiMachine.retry(MoneyAiState.Failed("", listOf("could not save")))
        assertEquals(MoneyAiState.Idle, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `a failure keeps the prompt through two failures`() {
        val first = MoneyAiMachine.failed(MoneyAiState.Thinking("lunch rm12.50"), listOf("a"))
        val second = MoneyAiMachine.failed(first.state, listOf("b"))
        assertEquals("lunch rm12.50", (second.state as MoneyAiState.Failed).prompt)
    }

    // ------------------------------------------------------------ unavailable

    @Test
    fun `every unavailable reason has a line a person can read`() {
        for (reason in MoneyAiUnavailable.entries) {
            assertTrue(reason.name, reason.explain().isNotBlank())
        }
        assertTrue(MoneyAiUnavailable.ModelMissing.offersSetup)
        assertTrue(!MoneyAiUnavailable.NoRuntime.offersSetup)
        assertTrue(!MoneyAiUnavailable.NoAccounts.offersSetup)
    }
}
