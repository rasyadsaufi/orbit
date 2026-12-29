package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The regression: "berapa aku spend bulan ni?" came back as `action=none`.
 *
 * ## What can be tested here, and what cannot
 *
 * Not the model. No off-device test can make a 1.7B model answer, so nothing
 * in this file proves Qwen will produce the right JSON. What it does prove is
 * the two halves on either side of it, which is where the failure actually
 * lived:
 *
 * 1. **The prompt teaches the case.** The compiled string — not the source
 *    fragments — contains the query vocabulary, and contains a worked example
 *    of the exact sentence shape that failed: a money question with *no*
 *    category. Before the fix the only money-query example had one, and the
 *    last example in the whole prompt was a question word answered with
 *    `none`.
 *
 * 2. **The chain downstream handles the answer.** Given the JSON the prompt
 *    teaches, `AiParser` → `AiValidator` → `AiIntent.reconcile` produce the
 *    right action, for every sentence in the brief.
 *
 * Between those two is the model, and the honest statement is that the prompt
 * now asks for the right thing and everything after it is ready for the
 * answer.
 */
class AiQueryRecognitionTest {

    private val today = LocalDate.of(2026, 10, 10)
    private val prompt = AiPrompts.structuredSystem(today)

    /** Parser → validator → reconcile, exactly as `AiRepository.interpret` runs it. */
    private fun interpret(modelOutput: String, sentence: String): AiAction {
        val parsed = AiParser.parse(modelOutput)
        assertTrue("did not parse: $parsed", parsed is AiParseResult.Parsed)
        val validated = AiValidator.validate((parsed as AiParseResult.Parsed).json, today)
        assertTrue("validator rejected: $validated", validated is AiValidationResult.Accepted)
        return AiIntent.reconcile((validated as AiValidationResult.Accepted).action, sentence, today)
            .action
    }

    // ------------------------------------------------- 1. the prompt teaches it

    @Test
    fun `the compiled prompt offers all four query actions`() {
        for (wire in listOf("query_money", "query_notes", "query_gym", "query_nutrition")) {
            assertTrue("the prompt never mentions $wire", prompt.contains(wire))
        }
    }

    @Test
    fun `the compiled prompt offers every metric and period Orbit can compute`() {
        // A metric the prompt does not name is a metric the model cannot ask
        // for, however well the validator would have handled it.
        for (wire in AiMoneyMetric.allWireNames + AiNotesMetric.allWireNames) {
            assertTrue("the prompt never names the metric $wire", prompt.contains(wire))
        }
        for (wire in AiQueryPeriod.allWireNames) {
            assertTrue("the prompt never names the period $wire", prompt.contains(wire))
        }
    }

    @Test
    fun `the prompt works a money question that names no category`() {
        // The regression, as a test. The only money-query example used to carry
        // a category, which left the no-category shape — the commonest question
        // anybody asks — with nothing to pattern-match against.
        assertTrue(
            "no worked example of a money question without a category",
            prompt.contains("""Output: {"action":"query_money","metric":"expense","period":"this_month"}"""),
        )
    }

    @Test
    fun `the prompt names the Malay question markers`() {
        for (marker in listOf("berapa", "jumlah", "total", "apa", "tunjuk", "cari", "PR")) {
            assertTrue("the prompt never names the marker $marker", prompt.contains(marker))
        }
    }

    @Test
    fun `a question is the last thing the prompt demonstrates`() {
        /*
         * Ordering, and it is not cosmetic.
         *
         * `apa khabar → none` used to be the final example, sitting directly
         * after the four query examples. For a small model the last example
         * carries disproportionate weight, and that one taught exactly the
         * wrong lesson: a sentence opening with a question word, answered with
         * "nothing to record".
         *
         * The greeting still needs its example — without a legal way to say
         * nothing, a model asked "apa khabar" invents a transaction — so it
         * moved up among the statements rather than away.
         */
        val lastExample = prompt.trimEnd().lines().last { it.startsWith("Output:") }
        assertTrue(
            "the prompt now ends by demonstrating `none` for a question: $lastExample",
            lastExample.contains("query_"),
        )

        val noneAt = prompt.indexOf("""{"action":"none"}""")
        val firstQueryAt = prompt.indexOf("""{"action":"query_money"""")
        assertTrue("the none example is gone", noneAt > 0)
        assertTrue("`none` still sits after the query examples", noneAt < firstQueryAt)
    }

    @Test
    fun `the prompt still teaches every write action`() {
        // Phase 5 must not regress on the way past. Each write action keeps a
        // worked example of its own.
        for (wire in listOf(
            "add_expense", "add_income", "add_event", "add_checklist",
            "add_bring_list", "add_workout_set", "add_food_log", "add_note",
            "suggest_items", "none",
        )) {
            assertTrue("the prompt no longer teaches $wire", prompt.contains(""""action":"$wire"""))
        }
    }

    // -------------------------------------------- 2. the chain handles the answer

    @Test
    fun `berapa aku spend bulan ni is an expense total for this month`() {
        val action = interpret(
            """{"action":"query_money","metric":"expense","period":"this_month"}""",
            "berapa aku spend bulan ni?",
        )
        assertEquals(
            AiAction.QueryMoney(AiMoneyMetric.ExpenseTotal, period = AiQueryPeriod.ThisMonth),
            action,
        )
    }

    @Test
    fun `berapa aku spend minyak bulan ni carries the category`() {
        val action = interpret(
            """{"action":"query_money","metric":"expense","category":"minyak","period":"this_month"}""",
            "berapa aku spend minyak bulan ni?",
        )
        assertEquals(
            AiAction.QueryMoney(
                AiMoneyMetric.ExpenseTotal,
                category = "minyak",
                period = AiQueryPeriod.ThisMonth,
            ),
            action,
        )
    }

    @Test
    fun `berapa income aku bulan ni is an income total`() {
        val action = interpret(
            """{"action":"query_money","metric":"income","period":"this_month"}""",
            "berapa income aku bulan ni?",
        )
        assertEquals(
            AiAction.QueryMoney(AiMoneyMetric.IncomeTotal, period = AiQueryPeriod.ThisMonth),
            action,
        )
    }

    @Test
    fun `net cash flow bulan lepas is the net for last month`() {
        val action = interpret(
            """{"action":"query_money","metric":"net","period":"last_month"}""",
            "net cash flow bulan lepas",
        )
        assertEquals(
            AiAction.QueryMoney(AiMoneyMetric.NetCashFlow, period = AiQueryPeriod.LastMonth),
            action,
        )
    }

    @Test
    fun `PR bench aku berapa is a Gym record question`() {
        val action = interpret(
            """{"action":"query_gym","metric":"pr","exercise":"bench"}""",
            "PR bench aku berapa?",
        )
        assertEquals(AiAction.QueryGym(AiGymMetric.PersonalRecord, exercise = "bench"), action)
    }

    @Test
    fun `berapa protein aku hari ni is a Nutrition question`() {
        val action = interpret(
            """{"action":"query_nutrition","metric":"protein","period":"today"}""",
            "berapa protein aku hari ni?",
        )
        assertEquals(
            AiAction.QueryNutrition(AiNutritionMetric.ProteinTotal, period = AiQueryPeriod.Today),
            action,
        )
    }

    @Test
    fun `apa event aku minggu ni is an event list`() {
        val action = interpret(
            """{"action":"query_notes","metric":"events","period":"this_week"}""",
            "apa event aku minggu ni?",
        )
        assertEquals(
            AiAction.QueryNotes(AiNotesMetric.EventsList, period = AiQueryPeriod.ThisWeek),
            action,
        )
    }

    @Test
    fun `a question carries no date for reconcile to correct`() {
        // `AiIntent.reconcile` rewrites a date the model got wrong. A query has
        // no date field — it carries a period *label*, resolved later against
        // the same `today` — so reconcile must leave it exactly as it was.
        val raw = """{"action":"query_money","metric":"expense","period":"this_month"}"""
        // "semalam" would move the date of any write action in this sentence.
        assertEquals(
            interpret(raw, "berapa aku spend bulan ni"),
            interpret(raw, "berapa aku spend semalam dan bulan ni"),
        )
    }

    // ------------------------------------------- the write cases must not regress

    @Test
    fun `aku spend rm50 minyak tadi is still an expense`() {
        val action = interpret(
            """{"action":"add_expense","amount":50,"description":"minyak"}""",
            "aku spend rm50 minyak tadi",
        )
        assertTrue(action is AiAction.AddExpense)
        assertEquals(5_000L, (action as AiAction.AddExpense).amountCents)
    }

    @Test
    fun `bench 60kg 8 reps is still a workout set`() {
        val action = interpret(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8}""",
            "bench 60kg 8 reps",
        )
        assertTrue(action is AiAction.AddWorkoutSet)
        assertEquals(60_000L, (action as AiAction.AddWorkoutSet).weightGrams)
    }

    @Test
    fun `aku makan 2 telur is still a food log`() {
        val action = interpret(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
            "aku makan 2 telur",
        )
        assertTrue(action is AiAction.AddFoodLog)
        assertEquals("telur", (action as AiAction.AddFoodLog).food)
    }

    @Test
    fun `esok meeting ali is still an event, on tomorrow`() {
        val action = interpret(
            """{"action":"add_event","title":"meeting ali","date":"${today.plusDays(1)}"}""",
            "esok meeting ali",
        )
        assertTrue(action is AiAction.AddEvent)
        assertEquals(today.plusDays(1), (action as AiAction.AddEvent).date)
    }

    @Test
    fun `apa khabar is still nothing to record`() {
        assertEquals(AiAction.None, interpret("""{"action":"none"}""", "apa khabar"))
    }
}
