package com.squid.orbit.feature.money.domain

import com.squid.orbit.core.json.JsonValue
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
import java.time.LocalTime

/**
 * Sentence to draft to row, with the real parser and the real validator in the
 * chain.
 *
 * ## Why the model's output is written out by hand here
 *
 * Because the model is not here, and a test that mocked it would be asserting
 * what this file believes the model does. What *is* real is the JSON shape taught
 * by `AiPrompts.structuredSystem` — `{"action":"add_expense","amount":50,
 * "description":"minyak"}` is literally the worked example in the prompt — so the
 * test starts from that string and runs it through `AiParser`, `AiValidator` and
 * `AiIntent.reconcile` exactly as `AiRepository.interpret` does. Everything
 * downstream of the model is the shipping code.
 */
class MoneyAiBridgeTest {

    private val today = LocalDate.of(2026, 10, 7)
    private val noon = LocalTime.of(12, 0)

    private val oneWallet = listOf(
        Account(id = 1, name = "Cash", colorArgb = 0, isPrimary = true),
    )

    private val twoWallets = oneWallet + Account(id = 2, name = "Maybank", colorArgb = 0)

    private val categories = listOf(
        Category(id = 10, name = "Dining", iconKey = "dining", colorArgb = 0),
        Category(id = 11, name = "Fuel", iconKey = "fuel", colorArgb = 0),
        Category(id = 12, name = "Transport", iconKey = "transit", colorArgb = 0),
        Category(id = 20, name = "Salary", iconKey = "salary", colorArgb = 0, forIncome = true),
    )

    /** The whole chain from a model's reply to a draft, as the ViewModel runs it. */
    private fun draftFor(
        modelOutput: String,
        prompt: String,
        accounts: List<Account> = oneWallet,
    ): MoneyAiDraft? {
        val parsed = AiParser.parse(modelOutput)
        assertTrue("the prompt's own example did not parse: $parsed", parsed is AiParseResult.Parsed)
        val json = (parsed as AiParseResult.Parsed).json

        val validated = AiValidator.validate(json, today)
        assertTrue("the validator rejected it: $validated", validated is AiValidationResult.Accepted)
        val action = (validated as AiValidationResult.Accepted).action

        val read = AiIntent.reconcile(action, prompt, today)
        return MoneyAiBridge.draftFrom(read.action, accounts, categories, today, read.corrections)
    }

    // --------------------------------------------------------------- expense

    @Test
    fun `aku spend rm50 minyak tadi becomes an expense of fifty for minyak`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak tadi",
        )!!

        assertEquals(TxnType.EXPENSE, draft.type)
        assertEquals(5_000L, draft.amountCents)
        assertEquals("minyak", draft.description)
        // "tadi" is today, and the sentence gave no date for the model to get
        // wrong. Orbit uses today rather than inventing a past day.
        assertEquals(today, draft.date)
        assertTrue(!draft.reading.dateWasSaid)
    }

    @Test
    fun `lunch rm12-50 keeps the cents`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":12.5,"description":"lunch"}""",
            "lunch rm12.50",
        )!!
        assertEquals(1_250L, draft.amountCents)
        assertEquals(10L, draft.categoryId)
    }

    @Test
    fun `parking tadi 4 ringgit becomes four`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":4,"description":"parking"}""",
            "parking tadi 4 ringgit",
        )!!
        assertEquals(400L, draft.amountCents)
        assertEquals(12L, draft.categoryId)
        assertEquals(today, draft.date)
    }

    @Test
    fun `an amount the model wrote as a string still reads as money`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":"RM 12.50","description":"lunch"}""",
            "lunch rm12.50",
        )!!
        assertEquals(1_250L, draft.amountCents)
    }

    @Test
    fun `a negative expense is read as positive`() {
        // Direction lives in the type, here and in the ledger. A model that
        // wrote -50 for money going out made a formatting choice, not a mistake
        // about what happened.
        val draft = draftFor(
            """{"action":"add_expense","amount":-50,"description":"minyak"}""",
            "aku spend rm50 minyak",
        )!!
        assertEquals(5_000L, draft.amountCents)
    }

    // ---------------------------------------------------------------- income

    @Test
    fun `gaji masuk rm2500 becomes income of two and a half thousand`() {
        val draft = draftFor(
            """{"action":"add_income","amount":2500,"description":"gaji"}""",
            "gaji masuk rm2500",
        )!!
        assertEquals(TxnType.INCOME, draft.type)
        assertEquals(250_000L, draft.amountCents)
        assertEquals("gaji", draft.description)
        assertEquals("gaji did not read as Salary", 20L, draft.categoryId)
    }

    @Test
    fun `income is never a balance correction`() {
        val draft = draftFor(
            """{"action":"add_income","amount":2500,"description":"gaji"}""",
            "gaji masuk rm2500",
        )!!
        assertEquals(TxnType.INCOME, draft.type)

        val plan = MoneyAiBridge.plan(draft, noon) as MoneyAiPlan.Ready
        val txn = (plan.save as MoneyAiSave.AddTransaction).txn
        // The distinction that matters: an ADJUSTMENT moves a balance and is
        // excluded from every income total. Income is the opposite of that.
        assertEquals(TxnType.INCOME, txn.type)
        assertTrue("income was written with a signed amount", txn.amountCents > 0)
    }

    @Test
    fun `negative income is rejected before it reaches a draft`() {
        // Not corrected like a negative expense: money arriving as a negative
        // number is a misunderstanding about what happened, not a sign
        // convention. The validator refuses it, so there is no draft at all.
        val json = (AiParser.parse(
            """{"action":"add_income","amount":-2500,"description":"gaji"}""",
        ) as AiParseResult.Parsed).json
        assertTrue(AiValidator.validate(json, today) is AiValidationResult.Rejected)
    }

    // ----------------------------------------------------------- resolution

    @Test
    fun `one wallet is preselected and two are not`() {
        val single = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak tadi",
            accounts = oneWallet,
        )!!
        assertEquals(1L, single.accountId)

        val several = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak tadi",
            accounts = twoWallets,
        )!!
        assertNull("a wallet was chosen without being named", several.accountId)
        assertTrue(!several.canConfirm)
    }

    @Test
    fun `rm50 minyak guna Maybank resolves the named wallet only`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak","account":"Maybank"}""",
            "rm50 minyak guna Maybank",
            accounts = twoWallets,
        )!!
        assertEquals(2L, draft.accountId)
        assertEquals(MoneyAiMatch.Named, draft.reading.account.match)
        assertTrue("a named wallet should be saveable straight away", draft.canConfirm)
    }

    @Test
    fun `a wallet the person does not have is left for them to choose`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak","account":"CIMB"}""",
            "rm50 minyak guna CIMB",
            accounts = twoWallets,
        )!!
        assertNull(draft.accountId)
        assertEquals(MoneyAiMatch.Unknown, draft.reading.account.match)
        assertEquals("CIMB", draft.reading.account.said)
    }

    @Test
    fun `a category Orbit cannot place leaves Save disabled rather than inventing one`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":80,"description":"benda pelik"}""",
            "aku spend rm80 benda pelik",
        )!!
        assertNull(draft.categoryId)
        assertTrue(!draft.canConfirm)
        assertTrue(draft.problems().any { it.contains("category") })

        // And one tap fixes it, through a real id.
        val chosen = draft.withCategory(11L)
        assertTrue(chosen.canConfirm)
    }

    // --------------------------------------------------------------- dates

    @Test
    fun `semalam is resolved by Orbit and overrides the model`() {
        // The model wrote a date three days out. "semalam" is yesterday, and the
        // deterministic reading wins — the model is never trusted with calendar
        // arithmetic.
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak","date":"2026-10-10"}""",
            "semalam aku spend rm50 minyak",
        )!!
        assertEquals(today.minusDays(1), draft.date)
        assertTrue("the override was not reported", draft.reading.corrections.isNotEmpty())
        assertTrue(draft.reading.dateWasSaid)
    }

    @Test
    fun `a date the model gave and the sentence agrees with is kept`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak","date":"${today.minusDays(1)}"}""",
            "semalam aku spend rm50 minyak",
        )!!
        assertEquals(today.minusDays(1), draft.date)
        assertTrue(draft.reading.corrections.isEmpty())
    }

    // ------------------------------------------------------------ the row

    @Test
    fun `the planned row is an ordinary ledger entry`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak tadi",
        )!!
        val txn = ((MoneyAiBridge.plan(draft, noon) as MoneyAiPlan.Ready).save
            as MoneyAiSave.AddTransaction).txn

        assertEquals(0L, txn.id)
        assertEquals(TxnType.EXPENSE, txn.type)
        assertEquals(5_000L, txn.amountCents)
        assertEquals(1L, txn.accountId)
        assertEquals(11L, txn.categoryId)
        assertEquals("minyak", txn.title)
        assertNull("a sentence cannot name a transfer destination", txn.toAccountId)
        assertNull("a sentence does not assign a budget", txn.budgetId)
        assertEquals("", txn.notes)
        // Stamped on the draft's day, at the time it was saved.
        assertEquals(today, txn.timestamp.toLocalDate())
    }

    @Test
    fun `an edited amount is what gets planned`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":12.5,"description":"lunch"}""",
            "lunch rm12.50",
        )!!
        val edited = draft.withAmount("15")
        val txn = ((MoneyAiBridge.plan(edited, noon) as MoneyAiPlan.Ready).save
            as MoneyAiSave.AddTransaction).txn
        assertEquals("the model's figure was saved instead of the person's", 1_500L, txn.amountCents)
    }

    @Test
    fun `an invalid draft is refused by the bridge and not only by the button`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak tadi",
            accounts = twoWallets,
        )!!
        val plan = MoneyAiBridge.plan(draft, noon)
        assertTrue(plan is MoneyAiPlan.Refused)
        assertEquals(MoneyAiRefusal.NotSaveableYet, (plan as MoneyAiPlan.Refused).reason)
    }

    @Test
    fun `a transfer or a correction cannot be planned even if one is constructed`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak tadi",
        )!!
        for (type in listOf(TxnType.TRANSFER, TxnType.ADJUSTMENT)) {
            val forced = draft.copy(type = type)
            val plan = MoneyAiBridge.plan(forced, noon)
            assertTrue("$type was planned", plan is MoneyAiPlan.Refused)
        }
    }

    @Test
    fun `balance aku patut rm500 never becomes a correction`() {
        // The sentence the rule exists for. Whatever the model makes of it — an
        // expense, an income, or nothing — none of those is an ADJUSTMENT, and
        // the schema has no way to ask for one.
        for (output in listOf(
            """{"action":"none"}""",
            """{"action":"add_income","amount":500,"description":"balance"}""",
            """{"action":"add_expense","amount":500,"description":"balance"}""",
        )) {
            val json = (AiParser.parse(output) as AiParseResult.Parsed).json
            val action = (AiValidator.validate(json, today) as AiValidationResult.Accepted).action
            val draft = MoneyAiBridge.draftFrom(action, oneWallet, categories, today)
            assertTrue(
                "a correction was produced from \"$output\"",
                draft == null || draft.type == TxnType.EXPENSE || draft.type == TxnType.INCOME,
            )
        }
    }

    // ------------------------------------------------------- other features

    @Test
    fun `notes and gym proposals produce no money draft`() {
        val notMoney = listOf(
            AiAction.AddNote("ingat nak beli bateri"),
            AiAction.AddEvent("dentist", today),
            AiAction.AddChecklist(null, listOf("ayam")),
            AiAction.AddBringList("interview", listOf("ic")),
            AiAction.SuggestItems("interview", listOf("pen")),
            AiAction.AddWorkoutSet("bench", 60_000L, 8, 3, today),
            AiAction.None,
        )
        for (action in notMoney) {
            assertNull(
                "${action.type.wire} produced a Money draft",
                MoneyAiBridge.draftFrom(action, oneWallet, categories, today),
            )
        }
    }

    @Test
    fun `the amount text opens in the wallet's own precision`() {
        val zeroDecimals = listOf(
            Account(id = 1, name = "Cash", colorArgb = 0, isPrimary = true, decimalPrecision = 0),
        )
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak",
            accounts = zeroDecimals,
        )!!
        assertEquals("50", draft.amountText)
        assertEquals(5_000L, draft.amountCents)
    }

    /** Guards the assumption the rest of this file rests on. */
    @Test
    fun `the amount field is a plain number with no symbol`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":1234.5,"description":"x"}""",
            "x",
        )!!
        assertTrue("a symbol leaked into the editable field", !draft.amountText.contains("RM"))
        assertEquals(123_450L, draft.amountCents)
    }

    @Test
    fun `an unreadable amount is never planned even after an edit`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak",
        )!!
        for (text in listOf("", "   ", "abc", "-5", "0", "0.00", "99999999999999")) {
            val edited = draft.withAmount(text)
            assertTrue("\"$text\" was accepted", !edited.canConfirm)
            assertTrue("\"$text\" was planned", MoneyAiBridge.plan(edited, noon) is MoneyAiPlan.Refused)
        }
    }

    @Test
    fun `switching to income clears the expense category`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak",
        )!!
        assertEquals(11L, draft.categoryId)

        val asIncome = draft.withType(TxnType.INCOME)
        assertEquals(TxnType.INCOME, asIncome.type)
        assertNull("an expense category survived into income", asIncome.categoryId)
        assertEquals("the amount was lost switching direction", 5_000L, asIncome.amountCents)
    }

    @Test
    fun `withType refuses the two kinds this surface cannot create`() {
        val draft = draftFor(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak",
        )!!
        assertEquals(TxnType.EXPENSE, draft.withType(TxnType.TRANSFER).type)
        assertEquals(TxnType.EXPENSE, draft.withType(TxnType.ADJUSTMENT).type)
    }

    @Test
    fun `an amount of zero from the model never reaches a draft`() {
        val json = (AiParser.parse(
            """{"action":"add_expense","amount":0,"description":"minyak"}""",
        ) as AiParseResult.Parsed).json
        assertTrue(AiValidator.validate(json, today) is AiValidationResult.Rejected)
    }

    @Test
    fun `a sentence with no amount is rejected by the validator`() {
        // "aku spend minyak tadi" — the manual test plan's invalid case. There
        // is no amount, so there is nothing for a draft to be built from.
        val json = (AiParser.parse(
            """{"action":"add_expense","description":"minyak"}""",
        ) as AiParseResult.Parsed).json
        val result = AiValidator.validate(json, today)
        assertTrue(result is AiValidationResult.Rejected)
        assertTrue((result as AiValidationResult.Rejected).reasons.any { it.contains("amount") })
    }

    @Test
    fun `an amount that arrives without a category still shows the amount`() {
        // The other half of that case: when the model *does* find an amount but
        // not a category, the draft exists, shows what it read, and refuses to
        // save until a category is chosen. That is the shape the preview needs.
        val draft = draftFor(
            """{"action":"add_expense","amount":80,"description":"benda pelik"}""",
            "aku spend rm80 benda pelik",
        )!!
        assertEquals(8_000L, draft.amountCents)
        assertEquals("benda pelik", draft.description)
        assertTrue(!draft.canConfirm)
    }

    /** `AiValidator` is the only thing allowed to read an amount off the wire. */
    @Test
    fun `the validator is what read the amount, not this bridge`() {
        assertEquals(5_000L, AiValidator.readAmountCents(JsonValue.Num(50.0)))
        assertEquals(1_250L, AiValidator.readAmountCents(JsonValue.Str("RM 12.50")))
        assertNull(AiValidator.readAmountCents(JsonValue.Str("about fifty")))
    }
}
