package com.squid.orbit.feature.ai.domain

import com.squid.orbit.core.json.JsonValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The validator is the only thing standing between a small language model and
 * somebody's ledger, so these tests are mostly about what it *refuses*.
 */
class AiValidationTest {

    private val today: LocalDate = LocalDate.of(2026, 9, 28)

    private fun validate(json: String): AiValidationResult {
        val parsed = AiParser.parse(json)
        assertTrue("could not parse fixture: $parsed", parsed is AiParseResult.Parsed)
        return AiValidator.validate((parsed as AiParseResult.Parsed).json, today)
    }

    private fun accept(json: String): AiAction {
        val result = validate(json)
        assertTrue("expected Accepted, got $result", result is AiValidationResult.Accepted)
        return (result as AiValidationResult.Accepted).action
    }

    private fun reject(json: String): List<String> {
        val result = validate(json)
        assertTrue("expected Rejected, got $result", result is AiValidationResult.Rejected)
        val reasons = (result as AiValidationResult.Rejected).reasons
        assertTrue("a rejection must say why", reasons.isNotEmpty())
        return reasons
    }

    // ------------------------------------------------------- the allow-list

    @Test
    fun `an action not on the list is refused and named`() {
        val reasons = reject("""{"action":"delete_all_transactions"}""")
        assertTrue(reasons.first().contains("delete_all_transactions"))
    }

    @Test
    fun `a near miss is still refused`() {
        // "add_transaction" is the obvious thing for a model to say and it is
        // not an action Orbit has. Guessing which one it meant is exactly the
        // repair this validator does not do.
        reject("""{"action":"add_transaction","amount":10,"description":"x"}""")
    }

    @Test
    fun `a missing action is refused`() {
        reject("""{"amount":10,"description":"kopi"}""")
    }

    @Test
    fun `an action that is not a string is refused`() {
        reject("""{"action":1}""")
    }

    @Test
    fun `none is a real answer`() {
        assertEquals(AiAction.None, accept("""{"action":"none"}"""))
    }

    @Test
    fun `an unexpected field is refused and named`() {
        val reasons = reject(
            """{"action":"add_expense","amount":10,"description":"kopi","confidence":0.9}""",
        )
        assertTrue(reasons.first().contains("confidence"))
    }

    @Test
    fun `a field belonging to another action is refused`() {
        reject("""{"action":"add_note","body":"hi","amount":10}""")
    }

    @Test
    fun `none carries no other fields`() {
        reject("""{"action":"none","description":"just in case"}""")
    }

    // ------------------------------------------------------------- amounts

    @Test
    fun `a plain number becomes cents`() {
        val action = accept("""{"action":"add_expense","amount":12.50,"description":"makan"}""")
        assertEquals(1250L, (action as AiAction.AddExpense).amountCents)
    }

    @Test
    fun `a whole number becomes cents`() {
        val action = accept("""{"action":"add_income","amount":3200,"description":"gaji"}""")
        assertEquals(320_000L, (action as AiAction.AddIncome).amountCents)
    }

    @Test
    fun `a number that a double cannot hold exactly still rounds correctly`() {
        // 45.10 is not representable; truncation would give 4509.
        val action = accept("""{"action":"add_expense","amount":45.10,"description":"x"}""")
        assertEquals(4510L, (action as AiAction.AddExpense).amountCents)
    }

    @Test
    fun `a string amount with a currency symbol is read`() {
        val action = accept("""{"action":"add_expense","amount":"RM 12.50","description":"x"}""")
        assertEquals(1250L, (action as AiAction.AddExpense).amountCents)
    }

    @Test
    fun `a string amount with thousands separators is read`() {
        val action = accept("""{"action":"add_income","amount":"3,200.00","description":"gaji"}""")
        assertEquals(320_000L, (action as AiAction.AddIncome).amountCents)
    }

    @Test
    fun `extra decimal places are rounded rather than refused`() {
        val action = accept("""{"action":"add_expense","amount":"45.499","description":"x"}""")
        assertEquals(4550L, (action as AiAction.AddExpense).amountCents)
    }

    @Test
    fun `a vague amount is refused`() {
        reject("""{"action":"add_expense","amount":"about fifty","description":"x"}""")
    }

    @Test
    fun `scientific notation in a string is refused`() {
        reject("""{"action":"add_expense","amount":"1e9","description":"x"}""")
    }

    @Test
    fun `zero is not a transaction`() {
        reject("""{"action":"add_expense","amount":0,"description":"x"}""")
    }

    @Test
    fun `a negative expense is read as an expense`() {
        // Orbit carries direction in the type, not the sign, so -45 for an
        // expense is unambiguous. This is the one correction the validator makes.
        val action = accept("""{"action":"add_expense","amount":-45,"description":"x"}""")
        assertEquals(4500L, (action as AiAction.AddExpense).amountCents)
    }

    @Test
    fun `a negative income is refused rather than corrected`() {
        val reasons = reject("""{"action":"add_income","amount":-45,"description":"x"}""")
        assertTrue(reasons.any { it.contains("add_expense") })
    }

    @Test
    fun `an amount past the ceiling is refused`() {
        reject("""{"action":"add_expense","amount":99999999,"description":"x"}""")
    }

    @Test
    fun `a missing amount is refused`() {
        reject("""{"action":"add_expense","description":"x"}""")
    }

    // --------------------------------------------------------------- text

    @Test
    fun `a missing description is refused`() {
        reject("""{"action":"add_expense","amount":10}""")
    }

    @Test
    fun `an empty description is refused`() {
        reject("""{"action":"add_expense","amount":10,"description":"   "}""")
    }

    @Test
    fun `an over-long description is refused rather than truncated`() {
        val long = "x".repeat(AiValidator.MaxDescriptionChars + 1)
        val reasons = reject("""{"action":"add_expense","amount":10,"description":"$long"}""")
        assertTrue(reasons.first().contains("limit"))
    }

    @Test
    fun `a description at the limit is accepted`() {
        val exact = "x".repeat(AiValidator.MaxDescriptionChars)
        accept("""{"action":"add_expense","amount":10,"description":"$exact"}""")
    }

    @Test
    fun `a description is trimmed`() {
        val action = accept("""{"action":"add_expense","amount":10,"description":"  kopi  "}""")
        assertEquals("kopi", (action as AiAction.AddExpense).description)
    }

    @Test
    fun `a newline in a single-line field is refused`() {
        reject("""{"action":"add_expense","amount":10,"description":"line one\nline two"}""")
    }

    @Test
    fun `a note body may contain newlines`() {
        val action = accept("""{"action":"add_note","body":"first line\nsecond line"}""")
        assertEquals("first line\nsecond line", (action as AiAction.AddNote).body)
    }

    @Test
    fun `an empty optional field is treated as absent`() {
        val action = accept(
            """{"action":"add_expense","amount":10,"description":"kopi","category":""}""",
        )
        assertNull((action as AiAction.AddExpense).category)
    }

    @Test
    fun `an explicit null optional field is treated as absent`() {
        val action = accept(
            """{"action":"add_expense","amount":10,"description":"kopi","category":null}""",
        )
        assertNull((action as AiAction.AddExpense).category)
    }

    @Test
    fun `an optional field of the wrong type is refused`() {
        reject("""{"action":"add_expense","amount":10,"description":"kopi","category":7}""")
    }

    // --------------------------------------------------------------- dates

    @Test
    fun `an iso date is accepted`() {
        val action = accept(
            """{"action":"add_expense","amount":10,"description":"kopi","date":"2026-09-27"}""",
        )
        assertEquals(LocalDate.of(2026, 9, 27), (action as AiAction.AddExpense).date)
    }

    @Test
    fun `a relative date is refused rather than worked out here`() {
        reject("""{"action":"add_expense","amount":10,"description":"kopi","date":"tomorrow"}""")
    }

    @Test
    fun `a day-first date is refused`() {
        reject("""{"action":"add_expense","amount":10,"description":"kopi","date":"28/09/2026"}""")
    }

    @Test
    fun `a date that does not exist is refused`() {
        reject("""{"action":"add_expense","amount":10,"description":"kopi","date":"2026-02-30"}""")
    }

    @Test
    fun `a date far in the past is refused`() {
        reject("""{"action":"add_expense","amount":10,"description":"kopi","date":"1999-01-01"}""")
    }

    @Test
    fun `a date five years out is still accepted`() {
        accept("""{"action":"add_expense","amount":10,"description":"kopi","date":"2031-01-01"}""")
    }

    // -------------------------------------------------------------- events

    @Test
    fun `an event needs a day`() {
        val reasons = reject("""{"action":"add_event","title":"dentist"}""")
        assertTrue(reasons.any { it.contains("date") })
    }

    @Test
    fun `an event with a time keeps the minute of the day`() {
        val action = accept(
            """{"action":"add_event","title":"dentist","date":"2026-10-01","time":"15:30"}""",
        )
        assertEquals(15 * 60 + 30, (action as AiAction.AddEvent).minuteOfDay)
    }

    @Test
    fun `an event with no time has none`() {
        val action = accept("""{"action":"add_event","title":"cuti","date":"2026-10-01"}""")
        assertNull((action as AiAction.AddEvent).minuteOfDay)
    }

    @Test
    fun `a twelve hour time is refused`() {
        reject("""{"action":"add_event","title":"x","date":"2026-10-01","time":"3pm"}""")
    }

    @Test
    fun `an impossible time is refused`() {
        reject("""{"action":"add_event","title":"x","date":"2026-10-01","time":"25:00"}""")
    }

    @Test
    fun `midnight is a real time`() {
        val action = accept(
            """{"action":"add_event","title":"x","date":"2026-10-01","time":"00:00"}""",
        )
        assertEquals(0, (action as AiAction.AddEvent).minuteOfDay)
    }

    @Test
    fun `an event keeps its location`() {
        val action = accept(
            """{"action":"add_event","title":"jumpa doktor","date":"2026-10-01","location":"klinik"}""",
        )
        assertEquals("klinik", (action as AiAction.AddEvent).location)
    }

    // --------------------------------------------------------------- notes

    @Test
    fun `a note keeps its channel name and not an id`() {
        val action = accept("""{"action":"add_note","body":"beli bateri","channel":"Rumah"}""")
        assertEquals("Rumah", (action as AiAction.AddNote).channel)
    }

    @Test
    fun `an empty note is refused`() {
        reject("""{"action":"add_note","body":""}""")
    }

    @Test
    fun `an over-long note is refused`() {
        val long = "x".repeat(AiValidator.MaxNoteChars + 1)
        reject("""{"action":"add_note","body":"$long"}""")
    }

    // ----------------------------------------------------------- bring list

    @Test
    fun `a bring list keeps its items in the order they were said`() {
        val action = accept(
            """{"action":"add_bring_list","title":"barang","items":["ayam","ikan","sayur"]}""",
        )
        action as AiAction.AddBringList
        assertEquals("barang", action.title)
        assertEquals(listOf("ayam", "ikan", "sayur"), action.items)
    }

    @Test
    fun `a bring list with no items is refused`() {
        reject("""{"action":"add_bring_list","title":"barang","items":[]}""")
    }

    @Test
    fun `a bring list with no items field is refused`() {
        reject("""{"action":"add_bring_list","title":"barang"}""")
    }

    @Test
    fun `items must be an array and not a sentence`() {
        reject("""{"action":"add_bring_list","title":"barang","items":"ayam, ikan"}""")
    }

    @Test
    fun `an item that is not a string is refused by position`() {
        val reasons = reject(
            """{"action":"add_bring_list","title":"barang","items":["ayam",7,"sayur"]}""",
        )
        assertTrue(reasons.any { it.contains("item 2") })
    }

    @Test
    fun `an empty item is refused by position`() {
        val reasons = reject(
            """{"action":"add_bring_list","title":"barang","items":["ayam","  "]}""",
        )
        assertTrue(reasons.any { it.contains("item 2") })
    }

    @Test
    fun `items are trimmed`() {
        val action = accept(
            """{"action":"add_bring_list","title":"barang","items":["  ayam  ","ikan"]}""",
        )
        assertEquals(listOf("ayam", "ikan"), (action as AiAction.AddBringList).items)
    }

    @Test
    fun `a runaway list is refused rather than written down`() {
        // The failure this limit exists for: a model that has started listing
        // every food it knows.
        val many = (1..AiValidator.MaxListItems + 1).joinToString(",") { "\"item$it\"" }
        val reasons = reject("""{"action":"add_bring_list","title":"barang","items":[$many]}""")
        assertTrue(reasons.first().contains("limit"))
    }

    @Test
    fun `a list at the limit is accepted`() {
        val many = (1..AiValidator.MaxListItems).joinToString(",") { "\"item$it\"" }
        accept("""{"action":"add_bring_list","title":"barang","items":[$many]}""")
    }

    @Test
    fun `an over-long item is refused`() {
        val long = "x".repeat(AiValidator.MaxItemChars + 1)
        reject("""{"action":"add_bring_list","title":"barang","items":["$long"]}""")
    }

    // ---------------------------------------------------------- workout set

    @Test
    fun `a workout set reads weight reps and sets`() {
        val action = accept(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8,"sets":3}""",
        )
        action as AiAction.AddWorkoutSet
        assertEquals("bench", action.exercise)
        assertEquals(60_000L, action.weightGrams)
        assertEquals(8, action.reps)
        assertEquals(3, action.sets)
    }

    @Test
    fun `a half kilo survives as grams`() {
        val action = accept(
            """{"action":"add_workout_set","exercise":"curl","weight_kg":12.5,"reps":10}""",
        )
        assertEquals(12_500L, (action as AiAction.AddWorkoutSet).weightGrams)
    }

    @Test
    fun `a weight written with its unit is read`() {
        val action = accept(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":"60kg","reps":8}""",
        )
        assertEquals(60_000L, (action as AiAction.AddWorkoutSet).weightGrams)
    }

    @Test
    fun `bodyweight reps with no weight are fine`() {
        val action = accept("""{"action":"add_workout_set","exercise":"pull up","reps":12}""")
        assertNull((action as AiAction.AddWorkoutSet).weightGrams)
        assertEquals(12, action.reps)
    }

    @Test
    fun `an exercise with no numbers at all is refused`() {
        // "I went to the gym" is not a set.
        val reasons = reject("""{"action":"add_workout_set","exercise":"gym"}""")
        assertTrue(reasons.first().contains("nothing here to log"))
    }

    @Test
    fun `a missing exercise is refused`() {
        reject("""{"action":"add_workout_set","reps":8,"sets":3}""")
    }

    @Test
    fun `a fractional rep count is refused rather than rounded`() {
        reject("""{"action":"add_workout_set","exercise":"bench","reps":8.5}""")
    }

    @Test
    fun `zero reps is refused`() {
        reject("""{"action":"add_workout_set","exercise":"bench","reps":0}""")
    }

    @Test
    fun `an absurd weight is refused`() {
        reject("""{"action":"add_workout_set","exercise":"bench","weight_kg":5000}""")
    }

    @Test
    fun `a negative weight is refused`() {
        reject("""{"action":"add_workout_set","exercise":"bench","weight_kg":-60,"reps":8}""")
    }

    @Test
    fun `an unreadable weight is refused`() {
        reject("""{"action":"add_workout_set","exercise":"bench","weight_kg":"heavy","reps":8}""")
    }

    @Test
    fun `a workout set may carry a date`() {
        val action = accept(
            """{"action":"add_workout_set","exercise":"bench","reps":8,"date":"2026-09-27"}""",
        )
        assertEquals(LocalDate.of(2026, 9, 27), (action as AiAction.AddWorkoutSet).date)
    }

    @Test
    fun `a workout set rejects a field belonging to another action`() {
        reject("""{"action":"add_workout_set","exercise":"bench","reps":8,"amount":10}""")
    }

    // --------------------------------------------------- several at a time

    @Test
    fun `every problem with a proposal is reported at once`() {
        val reasons = reject("""{"action":"add_expense","amount":"lots","description":""}""")
        assertTrue("expected more than one reason, got $reasons", reasons.size >= 2)
    }

    // ------------------------------------------------- amount reader alone

    @Test
    fun `the amount reader refuses things that are not numbers`() {
        assertNull(AiValidator.readAmountCents(JsonValue.Bool(true)))
        assertNull(AiValidator.readAmountCents(JsonValue.Null))
        assertNull(AiValidator.readAmountCents(JsonValue.Str("")))
        assertNull(AiValidator.readAmountCents(JsonValue.Str("12.34.56")))
        assertNull(AiValidator.readAmountCents(JsonValue.Str("--5")))
    }

    @Test
    fun `the amount reader handles the ordinary cases`() {
        assertEquals(1250L, AiValidator.readAmountCents(JsonValue.Num(12.5)))
        assertEquals(1250L, AiValidator.readAmountCents(JsonValue.Str("12.5")))
        assertEquals(1205L, AiValidator.readAmountCents(JsonValue.Str("12.05")))
        assertEquals(1200L, AiValidator.readAmountCents(JsonValue.Str("12")))
        assertEquals(-1250L, AiValidator.readAmountCents(JsonValue.Str("-12.50")))
    }

    // ================================================================
    //  add_checklist
    // ================================================================
    //
    // Orbit has two list features and they are genuinely different: a bring
    // list is a fenced block with a name, a reset-all and per-item reordering,
    // for a list you take somewhere and reuse; a checklist is `- [ ] ` lines in
    // an ordinary note. The schema gained an eighth action so the model can say
    // which one it meant, rather than Orbit guessing from the sentence.
    //
    // The item rules are deliberately the same as a bring list's — shared code,
    // so the two cannot drift apart on an edge case. The title is the whole
    // difference: a bring list needs one, a checklist does not.

    @Test
    fun `a checklist without a title is accepted`() {
        val action = accept("""{"action":"add_checklist","items":["hantar borang","bayar bil"]}""")
        val checklist = action as AiAction.AddChecklist
        assertNull("a checklist does not need a name", checklist.title)
        assertEquals(listOf("hantar borang", "bayar bil"), checklist.items)
    }

    @Test
    fun `a checklist with a title keeps it`() {
        val action = accept("""{"action":"add_checklist","title":"esok","items":["call mak"]}""")
        assertEquals("esok", (action as AiAction.AddChecklist).title)
    }

    @Test
    fun `a bring list still requires a title`() {
        // The other half of the distinction, asserted next to it so the two
        // rules are read together.
        val reasons = reject("""{"action":"add_bring_list","items":["ic","resume"]}""")
        assertTrue("got $reasons", reasons.any { it.contains("title") })
    }

    @Test
    fun `a checklist with no items is refused`() {
        assertTrue(reject("""{"action":"add_checklist"}""").isNotEmpty())
        assertTrue(reject("""{"action":"add_checklist","items":[]}""").isNotEmpty())
    }

    @Test
    fun `a checklist with a blank item is refused`() {
        val reasons = reject("""{"action":"add_checklist","items":["ayam","  ","ikan"]}""")
        assertTrue("got $reasons", reasons.any { it.contains("item 2") })
    }

    @Test
    fun `a checklist past the item limit is refused`() {
        val many = (1..AiValidator.MaxListItems + 1).joinToString(",") { "\"item $it\"" }
        val reasons = reject("""{"action":"add_checklist","items":[$many]}""")
        assertTrue("got $reasons", reasons.any { it.contains("limit") })
    }

    @Test
    fun `a checklist item spanning lines is refused`() {
        val reasons = reject("""{"action":"add_checklist","items":["ayam\nikan"]}""")
        assertTrue("got $reasons", reasons.any { it.contains("single line") })
    }

    @Test
    fun `a checklist rejects a field that belongs to another action`() {
        val reasons = reject("""{"action":"add_checklist","items":["x"],"amount":50}""")
        assertTrue("got $reasons", reasons.any { it.contains("amount") })
    }

    @Test
    fun `both list actions apply the same item rules`() {
        // One reader, two callers. If these ever disagreed it would be about an
        // edge case nobody tested, which is exactly the kind of drift sharing
        // the code prevents.
        val tooLong = "x".repeat(AiValidator.MaxItemChars + 1)
        val bring = reject("""{"action":"add_bring_list","title":"t","items":["$tooLong"]}""")
        val check = reject("""{"action":"add_checklist","items":["$tooLong"]}""")
        assertEquals(bring, check)
    }

    // -------------------------------------------------- set_list (Phase 4)

    @Test
    fun `a set list of differing sets is read in order`() {
        val action = accept(
            """{"action":"add_workout_set","exercise":"bench",""" +
                """"set_list":[{"weight_kg":60,"reps":8},{"weight_kg":65,"reps":6},{"weight_kg":65,"reps":5}]}""",
        ) as AiAction.AddWorkoutSet

        assertTrue(action.hasSetList)
        assertEquals(3, action.setList.size)
        assertEquals(listOf(60_000L, 65_000L, 65_000L), action.setList.map { it.weightGrams })
        assertEquals(listOf(8, 6, 5), action.setList.map { it.reps })
        // The uniform fields stay absent — the two shapes do not mix.
        assertNull(action.weightGrams)
        assertNull(action.reps)
        assertNull(action.sets)
    }

    @Test
    fun `a proposal cannot describe the sets twice`() {
        // The rule that keeps a flattened workout impossible: a model that sent
        // both shapes followed neither, and choosing one would be a guess about
        // what somebody lifted.
        for (extra in listOf("\"weight_kg\":60", "\"reps\":8", "\"sets\":3")) {
            val reasons = reject(
                """{"action":"add_workout_set","exercise":"bench",$extra,""" +
                    """"set_list":[{"weight_kg":60,"reps":8}]}""",
            )
            assertTrue("got $reasons", reasons.any { it.contains("set_list") })
        }
    }

    @Test
    fun `an empty set list is refused rather than read as nothing`() {
        val reasons = reject("""{"action":"add_workout_set","exercise":"bench","set_list":[]}""")
        assertTrue("got $reasons", reasons.any { it.contains("empty") })
    }

    @Test
    fun `a set list past the entry limit is refused`() {
        val many = (1..AiValidator.MaxSetListEntries + 1)
            .joinToString(",") { """{"reps":$it}""" }
        val reasons = reject("""{"action":"add_workout_set","exercise":"bench","set_list":[$many]}""")
        assertTrue("got $reasons", reasons.any { it.contains("more than Orbit will accept") })
    }

    @Test
    fun `one bad set rejects the whole list`() {
        // Dropping the third set of three and saving the first two is the
        // failure that looks like success: the workout would be short by a set
        // and nothing on screen would say so.
        val reasons = reject(
            """{"action":"add_workout_set","exercise":"bench",""" +
                """"set_list":[{"weight_kg":60,"reps":8},{"weight_kg":-5,"reps":6}]}""",
        )
        assertTrue("got $reasons", reasons.any { it.contains("set 2") })
    }

    @Test
    fun `a set that records nothing is refused`() {
        val reasons = reject(
            """{"action":"add_workout_set","exercise":"bench","set_list":[{"weight_kg":60},{}]}""",
        )
        assertTrue("got $reasons", reasons.any { it.contains("set 2") })
    }

    @Test
    fun `a set list entry cannot carry a field of its own invention`() {
        val reasons = reject(
            """{"action":"add_workout_set","exercise":"bench",""" +
                """"set_list":[{"reps":8,"rpe":9}]}""",
        )
        assertTrue("got $reasons", reasons.any { it.contains("rpe") })
    }

    @Test
    fun `a set list that is not a list is refused`() {
        val reasons = reject("""{"action":"add_workout_set","exercise":"bench","set_list":8}""")
        assertTrue("got $reasons", reasons.any { it.contains("list of sets") })
    }

    @Test
    fun `a set list still accepts a date and resolves it`() {
        val action = accept(
            """{"action":"add_workout_set","exercise":"bench","date":"2026-09-27",""" +
                """"set_list":[{"reps":8}]}""",
        ) as AiAction.AddWorkoutSet
        assertEquals(today.minusDays(1), action.date)
    }

    // ------------------------------------------------- add_food_log (Phase 4)

    @Test
    fun `a food log carries the words the person said`() {
        val action = accept(
            """{"action":"add_food_log","food":"telur","quantity":2,"unit":"biji"}""",
        ) as AiAction.AddFoodLog

        assertEquals("telur", action.food)
        assertEquals(2.0, action.quantity!!, 0.0001)
        // Verbatim. "biji" is not a PortionUnit and this layer does not pretend
        // it is — resolving it needs the food, which Nutrition has and this does not.
        assertEquals("biji", action.unit)
        assertNull(action.meal)
        assertNull(action.date)
    }

    @Test
    fun `a food log has nowhere to put a calorie figure`() {
        // The safety property, asserted as a rejection rather than trusted to
        // the absence of a field. A model that knows an egg is 70 kcal has no
        // way to say so, and saying it anyway is a rejected proposal.
        for (field in listOf("calories", "kcal", "protein_g", "carbs_g", "fat_g")) {
            val reasons = reject(
                """{"action":"add_food_log","food":"telur","quantity":2,"$field":70}""",
            )
            assertTrue("got $reasons", reasons.any { it.contains(field) })
        }
    }

    @Test
    fun `a food log needs a food`() {
        val reasons = reject("""{"action":"add_food_log","quantity":2,"unit":"biji"}""")
        assertTrue("got $reasons", reasons.any { it.contains("food") })
    }

    @Test
    fun `a food log without a quantity is accepted and says so`() {
        // "aku makan nasi" is a real sentence. The quantity is genuinely
        // missing, and inventing one here is exactly what must not happen —
        // Nutrition decides what to do about it, with the food in hand.
        val action = accept("""{"action":"add_food_log","food":"nasi"}""") as AiAction.AddFoodLog
        assertNull(action.quantity)
        assertNull(action.unit)
    }

    @Test
    fun `a fractional quantity survives`() {
        val action = accept(
            """{"action":"add_food_log","food":"nasi","quantity":1.5,"unit":"bowl"}""",
        ) as AiAction.AddFoodLog
        assertEquals(1.5, action.quantity!!, 0.0001)
    }

    @Test
    fun `a quantity written as a string is read`() {
        val action = accept(
            """{"action":"add_food_log","food":"susu","quantity":"250","unit":"ml"}""",
        ) as AiAction.AddFoodLog
        assertEquals(250.0, action.quantity!!, 0.0001)
    }

    @Test
    fun `a quantity of zero or less is refused`() {
        for (value in listOf("0", "-2", "-0.5")) {
            val reasons = reject("""{"action":"add_food_log","food":"nasi","quantity":$value}""")
            assertTrue("got $reasons for $value", reasons.any { it.contains("greater than zero") })
        }
    }

    @Test
    fun `an unusable quantity is refused rather than rounded`() {
        for (value in listOf("\"about two\"", "\"\"")) {
            val reasons = reject("""{"action":"add_food_log","food":"nasi","quantity":$value}""")
            assertTrue("got $reasons for $value", reasons.any { it.contains("quantity") })
        }
    }

    @Test
    fun `a quantity past the ceiling is refused`() {
        val reasons = reject(
            """{"action":"add_food_log","food":"nasi","quantity":${AiValidator.MaxFoodQuantity + 1}}""",
        )
        assertTrue("got $reasons", reasons.any { it.contains("larger than") })
    }

    @Test
    fun `a food log resolves its date against today`() {
        val action = accept(
            """{"action":"add_food_log","food":"nasi","quantity":1,"date":"2026-09-27"}""",
        ) as AiAction.AddFoodLog
        assertEquals(today.minusDays(1), action.date)
    }

    @Test
    fun `a food log keeps the meal word unresolved`() {
        val action = accept(
            """{"action":"add_food_log","food":"nasi lemak","quantity":1,"meal":"breakfast"}""",
        ) as AiAction.AddFoodLog
        assertEquals("breakfast", action.meal)
    }
}
