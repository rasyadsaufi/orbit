package com.squid.orbit.ask

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiActionType
import com.squid.orbit.feature.ai.domain.AiGymMetric
import com.squid.orbit.feature.ai.domain.AiMoneyMetric
import com.squid.orbit.feature.ai.domain.AiNotesMetric
import com.squid.orbit.feature.ai.domain.AiNutritionMetric
import com.squid.orbit.feature.ai.domain.AiQueryPeriod
import com.squid.orbit.feature.ai.domain.AiWorkoutSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The routing table.
 *
 * ## What is actually being protected here
 *
 * Not "does `add_expense` go to Money" — that line is one `when` branch and
 * reading it is faster than testing it. What matters is the three properties
 * that stop being true when somebody adds an action later:
 *
 * 1. **Every action type has an owner.** The `when` in `ownerOf` is exhaustive
 *    over the sealed interface, so the compiler already guarantees every
 *    *subclass* is handled — but [AiActionType] is an enum, and an enum value
 *    with no matching subclass would pass the compiler and fail here.
 * 2. **No action falls through to a default.** There is no `else`, and this
 *    proves there is no de-facto one either: nothing routable is Notes unless it
 *    really is a note.
 * 3. **`None` is the only non-routable owner**, so "there was nothing to record"
 *    cannot quietly become a note.
 */
class AskOrbitRouterTest {

    private val today = LocalDate.of(2026, 10, 9)

    /**
     * One real action per action type.
     *
     * Built by hand rather than reflectively, because the point is to enumerate
     * them: when a tenth action is added, this map does not compile until it is
     * listed, and the test below then checks it has an owner. The compiler and
     * the test fail for the same reason from two directions.
     */
    private val samples: Map<AiActionType, AiAction> = mapOf(
        AiActionType.AddExpense to AiAction.AddExpense(
            amountCents = 5_000L,
            description = "minyak",
        ),
        AiActionType.AddIncome to AiAction.AddIncome(
            amountCents = 300_000L,
            description = "gaji",
        ),
        AiActionType.AddNote to AiAction.AddNote(body = "ingat panggil Ali"),
        AiActionType.AddEvent to AiAction.AddEvent(
            title = "jumpa doktor",
            date = today,
        ),
        AiActionType.AddBringList to AiAction.AddBringList(
            title = "camping",
            items = listOf("khemah", "lampu"),
        ),
        AiActionType.AddChecklist to AiAction.AddChecklist(
            title = "pasar",
            items = listOf("ayam", "ikan"),
        ),
        AiActionType.SuggestItems to AiAction.SuggestItems(
            topic = "camping",
            items = listOf("khemah"),
        ),
        AiActionType.AddWorkoutSet to AiAction.AddWorkoutSet(
            exercise = "bench press",
            weightGrams = 60_000L,
            reps = 8,
            sets = 3,
            date = today,
            setList = listOf(AiWorkoutSet(weightGrams = 60_000L, reps = 8)),
        ),
        AiActionType.AddFoodLog to AiAction.AddFoodLog(
            food = "nasi lemak",
            quantity = 1.0,
            unit = "bungkus",
            meal = "sarapan",
            date = today,
        ),
        AiActionType.QueryMoney to AiAction.QueryMoney(
            metric = AiMoneyMetric.ExpenseTotal,
            category = "minyak",
            period = AiQueryPeriod.ThisMonth,
        ),
        AiActionType.QueryNotes to AiAction.QueryNotes(
            metric = AiNotesMetric.EventsList,
            period = AiQueryPeriod.ThisWeek,
        ),
        AiActionType.QueryGym to AiAction.QueryGym(
            metric = AiGymMetric.PersonalRecord,
            exercise = "bench",
        ),
        AiActionType.QueryNutrition to AiAction.QueryNutrition(
            metric = AiNutritionMetric.ProteinTotal,
            period = AiQueryPeriod.Today,
        ),
        AiActionType.None to AiAction.None,
    )

    @Test
    fun `every action type has a sample`() {
        // Guards the two tests below: they are only exhaustive if this is.
        assertEquals(
            AiActionType.entries.toSet(),
            samples.keys,
        )
    }

    @Test
    fun `every action type the schema has carries the type it maps to`() {
        for ((type, action) in samples) {
            assertEquals("sample for $type", type, action.type)
        }
    }

    @Test
    fun `every action has exactly one owner`() {
        for ((type, action) in samples) {
            val owner = AskOrbitRouter.ownerOf(action)
            assertNotNull("no owner for $type", owner)
            // Routing twice gives the same answer: the table is a pure lookup,
            // with no state and no ordering.
            assertEquals(owner, AskOrbitRouter.ownerOf(action))
        }
    }

    @Test
    fun `None is the only owner with nothing to hand off to`() {
        for ((type, action) in samples) {
            val owner = AskOrbitRouter.ownerOf(action)
            if (type == AiActionType.None) {
                assertEquals(AskOwner.None, owner)
                assertFalse(owner.isRoutable)
            } else {
                assertTrue("$type is not routable", owner.isRoutable)
            }
        }
    }

    @Test
    fun `the owners are the ones the hosts can mount`() {
        // There is a proposal host for Money, Notes and Gym, and Nutrition
        // mounts Gym's. If a fifth owner appears, `AskOrbitHost`'s `when` stops
        // compiling — and this says out loud what that list is today.
        assertEquals(
            setOf(AskOwner.Money, AskOwner.Notes, AskOwner.Gym, AskOwner.Nutrition, AskOwner.None),
            AskOwner.entries.toSet(),
        )
    }

    // ------------------------------------------------------------- the table

    // ------------------------------------------------------- record or answer

    @Test
    fun `every query action answers and every other action records`() {
        // The second routing axis, and the one that keeps a question away from
        // a Confirm button. Asserted over the whole table rather than per
        // action, so a tenth action cannot be added on the wrong side quietly.
        for ((type, action) in samples) {
            val expected = if (type.wire.startsWith("query_")) {
                AskIntent.Answer
            } else {
                AskIntent.Record
            }
            assertEquals("wrong intent for $type", expected, AskOrbitRouter.intentOf(action))
            assertEquals(expected, AskOrbitRouter.routeFor(action).intent)
        }
    }

    @Test
    fun `a query routes to the feature that owns the data`() {
        // Same owner as the matching write, which is the point: Money answers
        // questions about money. Only the intent differs.
        assertEquals(AskOwner.Money, ownerOf(AiActionType.QueryMoney))
        assertEquals(AskOwner.Notes, ownerOf(AiActionType.QueryNotes))
        assertEquals(AskOwner.Gym, ownerOf(AiActionType.QueryGym))
        assertEquals(AskOwner.Nutrition, ownerOf(AiActionType.QueryNutrition))
    }

    @Test
    fun `recording and asking about the same domain differ only in intent`() {
        val record = AskOrbitRouter.routeFor(samples.getValue(AiActionType.AddExpense))
        val answer = AskOrbitRouter.routeFor(samples.getValue(AiActionType.QueryMoney))

        assertEquals(record.owner, answer.owner)
        assertFalse(record.isQuery)
        assertTrue(answer.isQuery)
    }

    @Test
    fun `the kind names the metric so the lookup is visible`() {
        // The person asked a question in their own words; the card says which
        // question Orbit decided to answer.
        assertEquals("Spending", AskOrbitRouter.routeFor(samples.getValue(AiActionType.QueryMoney)).kind)
        assertEquals("Events", AskOrbitRouter.routeFor(samples.getValue(AiActionType.QueryNotes)).kind)
        assertEquals("Record", AskOrbitRouter.routeFor(samples.getValue(AiActionType.QueryGym)).kind)
        assertEquals("Protein", AskOrbitRouter.routeFor(samples.getValue(AiActionType.QueryNutrition)).kind)
    }

    @Test
    fun `money actions belong to Money`() {
        assertEquals(AskOwner.Money, ownerOf(AiActionType.AddExpense))
        assertEquals(AskOwner.Money, ownerOf(AiActionType.AddIncome))
    }

    @Test
    fun `everything that becomes a note belongs to Notes`() {
        assertEquals(AskOwner.Notes, ownerOf(AiActionType.AddNote))
        assertEquals(AskOwner.Notes, ownerOf(AiActionType.AddEvent))
        assertEquals(AskOwner.Notes, ownerOf(AiActionType.AddBringList))
        assertEquals(AskOwner.Notes, ownerOf(AiActionType.AddChecklist))
        assertEquals(AskOwner.Notes, ownerOf(AiActionType.SuggestItems))
    }

    @Test
    fun `training is Gym and food is Nutrition`() {
        // Separate owners on purpose: they read differently above the preview,
        // even though they mount the same host.
        assertEquals(AskOwner.Gym, ownerOf(AiActionType.AddWorkoutSet))
        assertEquals(AskOwner.Nutrition, ownerOf(AiActionType.AddFoodLog))
    }

    @Test
    fun `a food log never lands in Money because it mentions a price`() {
        // The owner comes from the action, not from the sentence. Nothing in
        // this path can see the words at all.
        val food = AiAction.AddFoodLog(
            food = "nasi lemak",
            quantity = 1.0,
            unit = "bungkus",
            meal = null,
            date = null,
        )
        assertEquals(AskOwner.Nutrition, AskOrbitRouter.ownerOf(food))
    }

    // -------------------------------------------------------------- the kind

    @Test
    fun `every routable action has a word for what it is`() {
        for ((type, action) in samples) {
            val route = AskOrbitRouter.routeFor(action)
            if (route.owner.isRoutable) {
                assertTrue("no kind for $type", route.kind.isNotBlank())
            } else {
                assertEquals("", route.kind)
            }
        }
    }

    @Test
    fun `the kind distinguishes the two Notes list shapes`() {
        // A bring list and a checklist are both lists of items and both become
        // a note. The label is the only thing that tells the person which one
        // Orbit read before they look at the items.
        assertEquals("Bring list", AskOrbitRouter.routeFor(samples.getValue(AiActionType.AddBringList)).kind)
        assertEquals("Checklist", AskOrbitRouter.routeFor(samples.getValue(AiActionType.AddChecklist)).kind)
    }

    @Test
    fun `routeFor agrees with ownerOf`() {
        for (action in samples.values) {
            assertEquals(AskOrbitRouter.ownerOf(action), AskOrbitRouter.routeFor(action).owner)
        }
    }

    private fun ownerOf(type: AiActionType): AskOwner =
        AskOrbitRouter.ownerOf(samples.getValue(type))
}
