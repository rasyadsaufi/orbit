package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sentence to workout draft to rows, with the real parser and validator in the
 * chain.
 *
 * The two properties that matter here are the ones a training log cannot
 * recover from: **a set is never written under an exercise nobody named**, and
 * **a set never carries a number for a field its tracking type does not use**.
 * A plank logged as 0 kg × 0 reps drags a zero through a personal best, and a
 * bench press logged under Deadlift is a record of something that did not
 * happen.
 */
class GymAiWorkoutTest {

    private val today = GymAiTestData.today
    private val exercises = GymAiTestData.exercises
    private val foods = GymAiTestData.foods

    private fun draft(
        modelOutput: String,
        prompt: String,
        unit: WeightUnit = WeightUnit.KG,
    ): GymAiDraft.Workout {
        val (action, corrections) = GymAiTestData.interpret(modelOutput, prompt)
        val built = GymAiBridge.draftFrom(
            action = action,
            exercises = exercises,
            foods = foods,
            today = today,
            weightUnit = unit,
            defaultMeal = MealType.LUNCH,
            prompt = prompt,
            corrections = corrections,
        )
        assertTrue("expected a workout draft, got $built", built is GymAiDraft.Workout)
        return built as GymAiDraft.Workout
    }

    private fun rows(draft: GymAiDraft.Workout): GymAiSave.LogWorkout {
        val plan = GymAiBridge.plan(draft)
        assertTrue("expected a plan, got $plan", plan is GymAiPlan.Ready)
        return (plan as GymAiPlan.Ready).save as GymAiSave.LogWorkout
    }

    // ------------------------------------------------------- the basic case

    @Test
    fun `hari ni aku bench 60kg 8 reps 3 set becomes three identical sets`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8,"sets":3}""",
            "hari ni aku bench 60kg 8 reps 3 set",
        )

        assertEquals(1L, d.exerciseId)
        assertEquals("Bench Press", d.exerciseName)
        assertEquals(TrackingType.WEIGHT_REPS, d.trackingType)
        assertEquals(today, d.date)
        // Expanded before anything is shown, so the preview displays exactly
        // what will be written rather than a summary of it.
        assertEquals(3, d.sets.size)
        assertTrue(d.sets.all { it.weightText == "60" && it.repsText == "8" })
        assertTrue(d.canConfirm)
        assertTrue(d.problems().isEmpty())
    }

    @Test
    fun `the three sets reach the ledger as three completed rows`() {
        val save = rows(
            draft(
                """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8,"sets":3}""",
                "hari ni aku bench 60kg 8 reps 3 set",
            ),
        )

        assertEquals(1L, save.exerciseId)
        assertEquals(TrackingType.WEIGHT_REPS, save.trackingType)
        assertEquals(3, save.sets.size)
        assertEquals(listOf(0, 1, 2), save.sets.map { it.position })
        assertTrue(save.sets.all { it.weightGrams == 60_000L && it.reps == 8 })
        // A set confirmed after the fact is a set that was performed.
        assertTrue("an AI-logged set arrived unticked", save.sets.all { it.completed })
        assertTrue("an AI-logged set was marked as a warmup", save.sets.none { it.warmup })
        assertEquals(today, save.startedAtMillis.toLocalDate())
    }

    @Test
    fun `no sets count means one set`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8}""",
            "bench 60kg 8 reps",
        )
        assertEquals(1, d.sets.size)
        assertTrue(d.canConfirm)
    }

    @Test
    fun `an edited weight is what gets written`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8,"sets":3}""",
            "hari ni aku bench 60kg 8 reps 3 set",
        )
        val edited = d
            .withSet(0, d.sets[0].copy(weightText = "62.5"))
            .withSet(1, d.sets[1].copy(weightText = "62.5"))
            .withSet(2, d.sets[2].copy(weightText = "62.5"))

        val save = rows(edited)
        assertTrue(
            "the model's figure was written instead of the person's",
            save.sets.all { it.weightGrams == 62_500L },
        )
    }

    @Test
    fun `a set can be added and removed before saving`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8}""",
            "bench 60kg 8 reps",
        )
        val four = d.withAddedSet().withAddedSet().withAddedSet()
        assertEquals(4, four.sets.size)
        // Pre-filled from the last one, as the manual logger's Add set does.
        assertEquals("60", four.sets.last().weightText)

        assertEquals(3, four.withoutSet(0).sets.size)
        // Never down to nothing — an empty draft is a sheet with no purpose.
        assertEquals(1, d.withoutSet(0).sets.size)
    }

    // --------------------------------------------------------- uneven sets

    @Test
    fun `uneven sets are kept uneven`() {
        // The corruption this shape exists to prevent: three sets at three
        // different loads, logged as three of the first.
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","set_list":""" +
                """[{"weight_kg":60,"reps":8},{"weight_kg":65,"reps":6},{"weight_kg":65,"reps":5}]}""",
            "bench 60kg 8 reps, 65kg 6 reps, 65kg 5 reps",
        )

        assertEquals(3, d.sets.size)
        assertEquals(listOf("60", "65", "65"), d.sets.map { it.weightText })
        assertEquals(listOf("8", "6", "5"), d.sets.map { it.repsText })
        assertTrue(d.reading.setsWereListed)

        val save = rows(d)
        assertEquals(listOf(60_000L, 65_000L, 65_000L), save.sets.map { it.weightGrams })
        assertEquals(listOf(8, 6, 5), save.sets.map { it.reps })
    }

    // ------------------------------------------------------- tracking modes

    @Test
    fun `a plank is logged as a hold and carries no weight or reps`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"plank","sets":2}""",
            "plank 2 set",
        )
        assertEquals(5L, d.exerciseId)
        assertEquals(TrackingType.DURATION, d.trackingType)
        // Nothing to log yet — a plank needs a time, and the model gave none.
        assertTrue(!d.canConfirm)
        assertTrue(d.problems().any { it.contains("how long") })

        val timed = d
            .withSet(0, d.sets[0].copy(durationText = "1:00"))
            .withSet(1, d.sets[1].copy(durationText = "45"))
        assertTrue(timed.canConfirm)

        val save = rows(timed)
        assertEquals(listOf(60, 45), save.sets.map { it.durationSeconds })
        assertTrue("a plank was given a weight", save.sets.all { it.weightGrams == 0L })
        assertTrue("a plank was given reps", save.sets.all { it.reps == 0 })
    }

    @Test
    fun `a weight on a duration exercise is discarded rather than stored`() {
        // "plank 60kg 8 reps" is a misread sentence. The draft keeps what was
        // typed so correcting the exercise loses nothing, and the plan writes
        // only the fields the type uses.
        val d = draft(
            """{"action":"add_workout_set","exercise":"plank","weight_kg":60,"reps":8}""",
            "plank 60kg 8 reps",
        )
        assertEquals(TrackingType.DURATION, d.trackingType)
        assertTrue("a plank was saveable with a weight and reps", !d.canConfirm)

        val timed = d.withSet(0, d.sets[0].copy(durationText = "60"))
        val save = rows(timed)
        assertEquals(1, save.sets.size)
        assertEquals(60, save.sets[0].durationSeconds)
        assertEquals(0L, save.sets[0].weightGrams)
        assertEquals(0, save.sets[0].reps)
    }

    @Test
    fun `a reps-only exercise needs reps and nothing else`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"burpee","reps":15,"sets":3}""",
            "burpee 15 reps 3 set",
        )
        assertEquals(TrackingType.REPS_ONLY, d.trackingType)
        assertTrue(d.canConfirm)

        val save = rows(d)
        assertEquals(3, save.sets.size)
        assertTrue(save.sets.all { it.reps == 15 && it.weightGrams == 0L })
    }

    @Test
    fun `a bodyweight exercise accepts reps alone and an added belt`() {
        val bare = draft(
            """{"action":"add_workout_set","exercise":"pull up","reps":10,"sets":3}""",
            "pull up 10 reps 3 set",
        )
        assertEquals(TrackingType.BODYWEIGHT_REPS, bare.trackingType)
        assertTrue("a pull-up needed a weight", bare.canConfirm)
        assertTrue(rows(bare).sets.all { it.weightGrams == 0L })

        val belted = draft(
            """{"action":"add_workout_set","exercise":"pull up","weight_kg":10,"reps":8}""",
            "pull up +10kg 8 reps",
        )
        assertEquals(10_000L, rows(belted).sets[0].weightGrams)
    }

    @Test
    fun `a cardio exercise requires distance and time`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"treadmill","sets":1}""",
            "treadmill 1 set",
        )
        assertEquals(TrackingType.DISTANCE_DURATION, d.trackingType)
        assertTrue(!d.canConfirm)

        assertTrue(!d.withSet(0, d.sets[0].copy(distanceText = "5")).canConfirm)
        assertTrue(!d.withSet(0, d.sets[0].copy(durationText = "30:00")).canConfirm)
        // The distance field is in kilometres, as the manual logger's is.
        val run = d.withSet(0, d.sets[0].copy(distanceText = "5", durationText = "30:00"))
        val save = rows(run)
        assertEquals(5_000, save.sets[0].distanceMetres)
        assertEquals(1_800, save.sets[0].durationSeconds)
        assertEquals(0L, save.sets[0].weightGrams)
        assertEquals(0, save.sets[0].reps)
    }

    @Test
    fun `changing the exercise re-asks the new type without losing what was typed`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8}""",
            "bench 60kg 8 reps",
        )
        assertTrue(d.canConfirm)

        // Correct it to a plank: the weight and reps are still in the draft, and
        // the draft is now incomplete because a plank is measured in seconds.
        val asPlank = d.withExercise(5L, "Plank", TrackingType.DURATION)
        assertTrue(!asPlank.canConfirm)
        assertEquals("60", asPlank.sets[0].weightText)

        // And correcting it back restores validity with nothing re-typed.
        assertTrue(asPlank.withExercise(1L, "Bench Press", TrackingType.WEIGHT_REPS).canConfirm)
    }

    // ------------------------------------------------- missing and unknown

    @Test
    fun `aku bench tadi resolves the exercise and leaves Save disabled`() {
        // The validator refuses a proposal with no numbers at all, which is the
        // honest outcome: there is nothing to log. Nothing is fabricated.
        val parsed = com.squid.orbit.feature.ai.domain.AiParser.parse(
            """{"action":"add_workout_set","exercise":"bench"}""",
        )
        val json = (parsed as com.squid.orbit.feature.ai.domain.AiParseResult.Parsed).json
        val result = com.squid.orbit.feature.ai.domain.AiValidator.validate(json, today)
        assertTrue(result is com.squid.orbit.feature.ai.domain.AiValidationResult.Rejected)
    }

    @Test
    fun `a partial proposal opens with Save disabled and nothing invented`() {
        // A sets count with no weight and no reps is what "bench 3 set" gives.
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","sets":3}""",
            "bench 3 set tadi",
        )
        assertEquals(3, d.sets.size)
        assertTrue("a weight was invented", d.sets.all { it.weightText.isEmpty() })
        assertTrue("reps were invented", d.sets.all { it.repsText.isEmpty() })
        assertTrue(!d.canConfirm)
        assertTrue(GymAiBridge.plan(d) is GymAiPlan.Refused)
    }

    @Test
    fun `an unknown exercise leaves Save disabled until one is chosen`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"zercher carry","weight_kg":60,"reps":8}""",
            "zercher carry 60kg 8 reps",
        )
        assertNull(d.exerciseId)
        assertNull("a tracking type was assumed with no exercise", d.trackingType)
        assertTrue(!d.canConfirm)
        assertTrue(d.problems().any { it.contains("zercher carry") })
        assertTrue(GymAiBridge.plan(d) is GymAiPlan.Refused)

        // One tap fixes it, through a real id.
        assertTrue(d.withExercise(1L, "Bench Press", TrackingType.WEIGHT_REPS).canConfirm)
    }

    @Test
    fun `an ambiguous exercise says so and offers the candidates`() {
        val withTwo = exercises + GymAiTestData.exercise(20, "Overhead Press")
        val (action, corrections) = GymAiTestData.interpret(
            """{"action":"add_workout_set","exercise":"press","weight_kg":40,"reps":10}""",
            "press 40kg 10 reps",
        )
        val d = GymAiBridge.draftFrom(
            action = action,
            exercises = withTwo,
            foods = foods,
            today = today,
            weightUnit = WeightUnit.KG,
            defaultMeal = MealType.LUNCH,
            prompt = "press 40kg 10 reps",
            corrections = corrections,
        ) as GymAiDraft.Workout

        assertNull(d.exerciseId)
        assertTrue(d.problems().any { it.contains("More than one") })
        assertTrue(d.reading.exercise.candidateIds.size >= 2)
    }

    @Test
    fun `an unreadable number is never written`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8}""",
            "bench 60kg 8 reps",
        )
        for (text in listOf("", "   ", "abc", "-5", "0")) {
            val broken = d.withSet(0, d.sets[0].copy(weightText = text))
            assertTrue("\"$text\" was accepted as a weight", !broken.canConfirm)
            assertTrue("\"$text\" was planned", GymAiBridge.plan(broken) is GymAiPlan.Refused)
        }
    }

    @Test
    fun `an incomplete set among complete ones is left out rather than written as zero`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8,"sets":3}""",
            "bench 60kg 8 reps 3 set",
        )
        val partial = d.withSet(2, GymAiSetDraft())
        assertTrue(partial.canConfirm)
        assertEquals("the empty slot was written as a zero set", 2, rows(partial).sets.size)
    }

    // ---------------------------------------------------------------- dates

    @Test
    fun `semalam is resolved by Orbit and overrides the model`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8,"date":"2026-10-20"}""",
            "semalam aku bench 60kg 8 reps",
        )
        assertEquals(today.minusDays(1), d.date)
        assertTrue("the override was not reported", d.reading.corrections.isNotEmpty())
        assertTrue(d.reading.dateWasSaid)
    }

    @Test
    fun `no date in the sentence means today`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8}""",
            "bench 60kg 8 reps",
        )
        assertEquals(today, d.date)
        assertTrue(!d.reading.dateWasSaid)
    }

    @Test
    fun `the date can be corrected before saving`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8}""",
            "bench 60kg 8 reps",
        ).withDate(today.minusDays(3))
        assertEquals(today.minusDays(3), rows(d).startedAtMillis.toLocalDate())
    }

    // ----------------------------------------------------------------- units

    @Test
    fun `a pounds user types pounds and grams are stored`() {
        val d = draft(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8}""",
            "bench 60kg 8 reps",
            unit = WeightUnit.LB,
        )
        // The model's kilograms are shown in the person's own unit, through the
        // same formatter the manual logger uses.
        assertEquals(weightFieldText(60_000L, WeightUnit.LB), d.sets[0].weightText)
        // And what is stored is grams, whatever the field said. Not exactly
        // 60,000: the field shows two decimals of pounds, so the round trip
        // loses a fraction of a gram. What this catches is a unit mix-up, which
        // would be out by a factor of 2.2 rather than by one gram.
        val stored = rows(d).sets[0].weightGrams
        assertTrue("stored $stored g for 60 kg in pounds", kotlin.math.abs(stored - 60_000L) <= 50L)
    }

    // -------------------------------------------------------- other actions

    @Test
    fun `money and notes proposals produce no gym draft`() {
        val notGym = listOf(
            AiAction.AddExpense(5_000L, "minyak"),
            AiAction.AddIncome(250_000L, "gaji"),
            AiAction.AddNote("ingat"),
            AiAction.AddEvent("dentist", today),
            AiAction.AddChecklist(null, listOf("ayam")),
            AiAction.AddBringList("interview", listOf("ic")),
            AiAction.SuggestItems("interview", listOf("pen")),
            AiAction.None,
        )
        for (action in notGym) {
            assertNull(
                "${action.type.wire} produced a Gym draft",
                GymAiBridge.draftFrom(
                    action = action,
                    exercises = exercises,
                    foods = foods,
                    today = today,
                    weightUnit = WeightUnit.KG,
                    defaultMeal = MealType.LUNCH,
                ),
            )
        }
    }
}
