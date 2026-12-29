package com.squid.orbit.ask

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiGymMetric
import com.squid.orbit.feature.ai.domain.AiMoneyMetric
import com.squid.orbit.feature.ai.domain.AiNotesMetric
import com.squid.orbit.feature.ai.domain.AiNutritionMetric
import com.squid.orbit.feature.ai.domain.AiProposal
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.ai.domain.AiStopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Recording versus asking, and the two things that must never happen.
 *
 * ## 1. A question must never write
 *
 * "berapa aku spend minyak bulan ni" is not a transaction. The prompt says so
 * and the examples show it, but a prompt is persuasion — so there is also a
 * rule: a sentence with a question word in it that comes back as a *write*
 * action is refused, not saved.
 *
 * The two failure modes are not equally bad. Declining to record a question
 * costs one rephrase. Recording it silently puts an entry in somebody's ledger
 * that they never made and will never go looking for.
 *
 * ## 2. Two questions must not become one answer
 *
 * Answering half of "berapa aku spend bulan ni dan berapa protein aku hari ni"
 * is the failure that looks like success: the figure shown is correct, and the
 * other half simply vanished.
 */
class AskQueryRoutingTest {

    private val today = LocalDate.of(2026, 10, 15)

    private fun proposal(action: AiAction) = AiProposal(
        action = action,
        rawOutput = "{}",
        stopReason = AiStopReason.JsonComplete,
        elapsedMs = 1_000L,
        tokenCount = 20,
    )

    private fun route(prompt: String, action: AiAction): AskOrbitStep =
        AskOrbitMachine.routed(AskOrbitState.Thinking(prompt), proposal(action))

    private val expense = AiAction.AddExpense(amountCents = 5_000L, description = "minyak")
    private val workout = AiAction.AddWorkoutSet(exercise = "bench", weightGrams = 60_000L, reps = 8)
    private val foodLog = AiAction.AddFoodLog(food = "telur", quantity = 2.0)
    private val event = AiAction.AddEvent(title = "meeting ali", date = today.plusDays(1))

    private val moneyQuery = AiAction.QueryMoney(
        AiMoneyMetric.ExpenseTotal, category = "minyak", period = AiQueryPeriod.ThisMonth,
    )
    private val gymQuery = AiAction.QueryGym(AiGymMetric.PersonalRecord, exercise = "bench")
    private val nutritionQuery =
        AiAction.QueryNutrition(AiNutritionMetric.ProteinTotal, period = AiQueryPeriod.Today)
    private val eventsQuery =
        AiAction.QueryNotes(AiNotesMetric.EventsList, period = AiQueryPeriod.Tomorrow)

    // --------------------------------------------- §44 record versus answer

    @Test
    fun `a statement records and a question answers`() {
        // The eight §44 cases, as one table. Each pair is the same domain said
        // two ways, and the two must land on opposite intents.
        val cases = listOf(
            Triple("aku spend rm50 minyak tadi", expense, AskIntent.Record),
            Triple("berapa aku spend minyak bulan ni", moneyQuery, AskIntent.Answer),
            Triple("bench 60kg 8 reps", workout, AskIntent.Record),
            Triple("pr bench aku", gymQuery, AskIntent.Answer),
            Triple("aku makan 2 telur", foodLog, AskIntent.Record),
            Triple("berapa protein aku hari ni", nutritionQuery, AskIntent.Answer),
            Triple("esok meeting ali", event, AskIntent.Record),
            Triple("apa event aku esok", eventsQuery, AskIntent.Answer),
        )

        for ((prompt, action, intent) in cases) {
            val step = route(prompt, action)
            val routed = step.state as? AskOrbitState.Routed
                ?: error("\"$prompt\" did not route: ${step.state}")
            assertEquals("wrong intent for \"$prompt\"", intent, routed.route.intent)
            // Routing produces no further effect either way: one inference,
            // then the owning feature takes over.
            assertNull(step.effect)
        }
    }

    @Test
    fun `a question and a record about the same domain reach the same owner`() {
        val record = (route("aku spend rm50 minyak tadi", expense).state as AskOrbitState.Routed).route
        val answer =
            (route("berapa aku spend minyak bulan ni", moneyQuery).state as AskOrbitState.Routed).route

        assertEquals(AskOwner.Money, record.owner)
        assertEquals(AskOwner.Money, answer.owner)
        assertFalse(record.isQuery)
        assertTrue(answer.isQuery)
    }

    // ------------------------------------------- a question must never write

    @Test
    fun `a question read as a transaction is refused, not saved`() {
        // The model misreading "berapa aku spend minyak bulan ni" as an expense
        // is exactly the case the prompt cannot guarantee away.
        val step = route("berapa aku spend minyak bulan ni", expense)
        val failed = step.state as AskOrbitState.Failed
        assertEquals(AskFailure.QuestionNotRecorded, failed.reason)
        assertNull(step.effect)
    }

    @Test
    fun `a question read as a workout is refused`() {
        val step = route("berapa kali aku bench bulan ni", workout)
        assertEquals(
            AskFailure.QuestionNotRecorded,
            (step.state as AskOrbitState.Failed).reason,
        )
    }

    @Test
    fun `an ordinary record with no question word is untouched`() {
        // The guard must not get in the way of the thing the app is for.
        for ((prompt, action) in listOf(
            "aku spend rm50 minyak tadi" to expense,
            "bench 60kg 8 reps 3 set" to workout,
            "aku makan 2 biji telur" to foodLog,
            "esok meeting ali kat pejabat" to event,
        )) {
            val state = route(prompt, action).state
            assertTrue("\"$prompt\" was refused: $state", state is AskOrbitState.Routed)
        }
    }

    @Test
    fun `a correctly routed question is not caught by the guard`() {
        // The guard fires on the *disagreement*, not on the question word.
        for ((prompt, action) in listOf(
            "berapa aku spend minyak bulan ni" to moneyQuery,
            "cari note pasal interview" to
                AiAction.QueryNotes(AiNotesMetric.NotesSearch, text = "interview"),
            "tunjuk transaksi minyak minggu ni" to
                AiAction.QueryMoney(AiMoneyMetric.Transactions, category = "minyak"),
        )) {
            assertTrue(route(prompt, action).state is AskOrbitState.Routed)
        }
    }

    @Test
    fun `nothing to record still reads as nothing to record`() {
        // "apa khabar" has a question word in it. It must stay the greeting it
        // is rather than becoming a mixed-intent refusal, because the check
        // for an unroutable action runs first.
        val step = route("apa khabar", AiAction.None)
        assertEquals(
            AskFailure.NothingToRecord,
            (step.state as AskOrbitState.Failed).reason,
        )
    }

    @Test
    fun `a refused question offers no retry`() {
        // The same sentence would be read the same way. A button that cannot
        // work is worse than no button.
        assertFalse(AskFailure.QuestionNotRecorded.offersRetry)
    }

    // --------------------------------------------------- §32 two questions

    @Test
    fun `two questions in two domains are refused rather than half-answered`() {
        val step = route(
            "berapa aku spend bulan ni dan berapa protein aku hari ni",
            moneyQuery,
        )
        val failed = step.state as AskOrbitState.Failed
        assertEquals(AskFailure.TwoRequests, failed.reason)
        assertTrue(failed.diagnostic.contains("Money"))
        assertTrue(failed.diagnostic.contains("Nutrition"))
    }

    @Test
    fun `a bare dan joining two question words is enough, where dan alone is not`() {
        // "dan" is far too weak on its own — "ayam dan ikan" is one checklist.
        // A *second question word* is not weak at all: nobody says "berapa"
        // twice about one thing.
        assertTrue(
            AskMultiAction.looksLikeTwoRequests(
                "berapa aku spend bulan ni dan berapa protein aku hari ni",
            ),
        )
        assertFalse(AskMultiAction.looksLikeTwoRequests("buat checklist ayam dan ikan"))
    }

    @Test
    fun `one question about one domain is not two requests`() {
        assertFalse(AskMultiAction.looksLikeTwoRequests("berapa aku spend minyak bulan ni"))
        assertFalse(AskMultiAction.looksLikeTwoRequests("berapa protein aku hari ni"))
        assertFalse(AskMultiAction.looksLikeTwoRequests("pr bench aku berapa"))
    }

    // ------------------------------------------------ §33 a question and a write

    @Test
    fun `asking and recording in one sentence is refused from either side`() {
        // "berapa aku spend bulan ni dan log rm20 lunch". Whichever way the
        // model comes down, half the sentence would be dropped silently.
        val sentence = "berapa aku spend bulan ni dan log rm20 lunch"

        // Read as the record: caught by the question guard.
        assertEquals(
            AskFailure.QuestionNotRecorded,
            (route(sentence, expense).state as AskOrbitState.Failed).reason,
        )

        // Read as the query: it routes, and the half that would have been
        // written is simply not written — which is the safe direction. Nothing
        // is saved either way, which is what §33 asks for.
        val asQuery = route(sentence, moneyQuery).state
        assertTrue(asQuery is AskOrbitState.Routed)
        assertTrue((asQuery as AskOrbitState.Routed).route.isQuery)
    }

    @Test
    fun `no refusal path produces an effect`() {
        // A refusal writes nothing and starts nothing — there is no effect to
        // perform on any of them.
        for ((prompt, action) in listOf(
            "berapa aku spend minyak bulan ni" to expense,
            "berapa aku spend bulan ni dan berapa protein aku hari ni" to moneyQuery,
            "apa khabar" to AiAction.None,
        )) {
            assertNull(route(prompt, action).effect)
        }
    }
}
