package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sheet's transitions, and the two guarantees that are about data rather
 * than about state.
 *
 * - **Cancel writes nothing.** There is no path from any cancellable state to a
 *   save effect, from anywhere, at any point.
 * - **Save writes once.** However many times it is tapped.
 *
 * Both are properties of the reducer, so both are tests here rather than
 * something to try on a phone against a real training log.
 */
class GymAiMachineTest {

    private val today = GymAiTestData.today
    private val exercises = GymAiTestData.exercises
    private val foods = GymAiTestData.foods

    private val benchSet = AiAction.AddWorkoutSet(
        exercise = "bench",
        weightGrams = 60_000L,
        reps = 8,
        sets = 3,
    )

    private val eggLog = AiAction.AddFoodLog(
        food = "telur",
        quantity = 2.0,
        unit = "biji",
    )

    private fun previewing(action: AiAction = benchSet): GymAiState.Previewing {
        val asked = GymAiMachine.ask(GymAiState.Idle, "hari ni aku bench 60kg 8 reps 3 set")
        val shown = GymAiMachine.interpreted(
            state = asked.state,
            action = action,
            exercises = exercises,
            foods = foods,
            today = today,
            weightUnit = WeightUnit.KG,
            defaultMeal = MealType.LUNCH,
        )
        return shown.state as GymAiState.Previewing
    }

    // ----------------------------------------------------------------- asking

    @Test
    fun `asking starts a generation and keeps the prompt`() {
        val step = GymAiMachine.ask(GymAiState.Idle, "  bench 60kg 8 reps  ")
        assertEquals(GymAiState.Thinking("bench 60kg 8 reps"), step.state)
        assertEquals(GymAiEffect.Interpret("bench 60kg 8 reps"), step.effect)
    }

    @Test
    fun `a blank prompt spends no CPU`() {
        val step = GymAiMachine.ask(GymAiState.Idle, "   ")
        assertEquals(GymAiState.Idle, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `a second Ask while thinking is a stray tap`() {
        val thinking = GymAiState.Thinking("first")
        val step = GymAiMachine.ask(thinking, "second")
        assertEquals(thinking, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `asking does nothing when the runtime is unavailable`() {
        val state = GymAiState.Unavailable(GymAiUnavailable.ModelMissing)
        assertEquals(state, GymAiMachine.ask(state, "bench 60kg").state)
    }

    // ------------------------------------------------------------ previewing

    @Test
    fun `a workout proposal opens a preview that can be saved`() {
        val preview = previewing()
        val draft = preview.draft as GymAiDraft.Workout
        assertEquals(1L, draft.exerciseId)
        assertEquals(3, draft.sets.size)
        assertTrue(preview.canConfirm)
        assertTrue(preview.problems.isEmpty())
    }

    @Test
    fun `a food proposal opens a preview in the same machine`() {
        val preview = previewing(eggLog)
        val draft = preview.draft as GymAiDraft.FoodEntry
        assertEquals(11L, draft.foodId)
        assertTrue(preview.canConfirm)
    }

    @Test
    fun `a result arriving after Cancel does not reopen the sheet`() {
        val cancelled = GymAiMachine.cancel(GymAiState.Thinking("x")).state
        assertEquals(GymAiState.Idle, cancelled)

        val late = GymAiMachine.interpreted(
            cancelled, benchSet, exercises, foods, today, WeightUnit.KG, MealType.LUNCH,
        )
        assertEquals(GymAiState.Idle, late.state)
        assertNull(late.effect)
    }

    @Test
    fun `a proposal for another feature says which feature`() {
        val step = GymAiMachine.interpreted(
            GymAiState.Thinking("aku spend rm50 minyak"),
            AiAction.AddExpense(5_000L, "minyak"),
            exercises, foods, today, WeightUnit.KG, MealType.LUNCH,
        )
        val failed = step.state as GymAiState.Failed
        assertTrue(failed.reasons.any { it.contains("Money") })
        assertTrue(failed.diagnostic.contains("add_expense"))
        assertEquals("aku spend rm50 minyak", failed.prompt)
    }

    @Test
    fun `a notes proposal says Notes`() {
        val step = GymAiMachine.interpreted(
            GymAiState.Thinking("ingat nak beli bateri"),
            AiAction.AddNote("ingat nak beli bateri"),
            exercises, foods, today, WeightUnit.KG, MealType.LUNCH,
        )
        assertTrue((step.state as GymAiState.Failed).reasons.any { it.contains("Notes") })
    }

    @Test
    fun `nothing to record suggests what a set and a meal look like`() {
        val step = GymAiMachine.interpreted(
            GymAiState.Thinking("apa khabar"),
            AiAction.None,
            exercises, foods, today, WeightUnit.KG, MealType.LUNCH,
        )
        val reasons = (step.state as GymAiState.Failed).reasons
        assertTrue(reasons.any { it.contains("bench") })
        assertTrue(reasons.any { it.contains("telur") })
    }

    // --------------------------------------------------------------- editing

    @Test
    fun `an edit is authoritative and starts no new generation`() {
        val preview = previewing()
        val draft = preview.draft as GymAiDraft.Workout
        val step = GymAiMachine.edited(
            preview,
            draft.withSet(0, draft.sets[0].copy(weightText = "62.5")),
        )
        val edited = (step.state as GymAiState.Previewing).draft as GymAiDraft.Workout
        assertEquals("62.5", edited.sets[0].weightText)
        assertNull("an edit re-ran the model", step.effect)
    }

    @Test
    fun `an edit that breaks the draft disables Save on the same frame`() {
        val preview = previewing()
        val draft = preview.draft as GymAiDraft.Workout
        val broken = GymAiMachine.edited(
            preview,
            draft.copy(sets = draft.sets.map { GymAiSetDraft() }),
        )
        assertTrue(!(broken.state as GymAiState.Previewing).canConfirm)

        val fixed = GymAiMachine.edited(broken.state, draft)
        assertTrue((fixed.state as GymAiState.Previewing).canConfirm)
        assertNull(fixed.effect)
    }

    @Test
    fun `an edit outside a preview changes nothing`() {
        val preview = previewing()
        for (state in listOf(
            GymAiState.Idle,
            GymAiState.Thinking("x"),
            GymAiState.Saving(preview.draft),
            GymAiState.Done("Set logged."),
        )) {
            assertEquals(state, GymAiMachine.edited(state, preview.draft).state)
        }
    }

    // ---------------------------------------------------------------- saving

    @Test
    fun `Save produces one save effect and moves out of the preview`() {
        val step = GymAiMachine.confirm(previewing())
        assertTrue(step.state is GymAiState.Saving)
        val save = (step.effect as GymAiEffect.Save).save as GymAiSave.LogWorkout
        assertEquals(3, save.sets.size)
        assertEquals(1L, save.exerciseId)
    }

    @Test
    fun `tapping Save twice saves once`() {
        val first = GymAiMachine.confirm(previewing())
        assertTrue(first.effect is GymAiEffect.Save)

        val second = GymAiMachine.confirm(first.state)
        assertEquals(first.state, second.state)
        assertNull("a double tap produced a second workout", second.effect)

        assertNull(GymAiMachine.confirm(second.state).effect)
    }

    @Test
    fun `saving a food needs the catalogue row and refuses without it`() {
        val preview = previewing(eggLog)
        assertNull(
            "a food was saved with no row to take its figures from",
            GymAiMachine.confirm(preview, food = null).effect,
        )

        val step = GymAiMachine.confirm(preview, food = GymAiTestData.egg)
        val save = (step.effect as GymAiEffect.Save).save as GymAiSave.LogFood
        assertEquals(GymAiTestData.egg.caloriesKcal, save.log.caloriesKcal, 0.0001)
    }

    @Test
    fun `Save on an invalid draft asks for nothing`() {
        val preview = previewing(AiAction.AddWorkoutSet(exercise = "zercher carry", reps = 8))
        assertTrue(!preview.canConfirm)
        val step = GymAiMachine.confirm(preview)
        assertEquals(preview, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `Save from any non-preview state asks for nothing`() {
        val preview = previewing()
        for (state in listOf(
            GymAiState.Idle,
            GymAiState.Thinking("x"),
            GymAiState.Saving(preview.draft),
            GymAiState.Done("Set logged."),
            GymAiState.Failed("x", listOf("no")),
            GymAiState.Unavailable(GymAiUnavailable.NoRuntime),
        )) {
            assertNull("$state produced a save", GymAiMachine.confirm(state).effect)
        }
    }

    @Test
    fun `a finished save reports what it was`() {
        val three = GymAiMachine.saved(GymAiState.Saving(previewing().draft), ok = true)
        assertEquals("3 sets logged.", (three.state as GymAiState.Done).message)

        val one = previewing(AiAction.AddWorkoutSet("bench", 60_000L, 8, 1))
        assertEquals(
            "Set logged.",
            (GymAiMachine.saved(GymAiState.Saving(one.draft), ok = true).state as GymAiState.Done)
                .message,
        )

        val food = GymAiMachine.saved(GymAiState.Saving(previewing(eggLog).draft), ok = true)
        assertEquals("Food logged.", (food.state as GymAiState.Done).message)
    }

    @Test
    fun `a failed save says so instead of claiming success`() {
        val step = GymAiMachine.saved(GymAiState.Saving(previewing().draft), ok = false)
        assertTrue(step.state is GymAiState.Failed)
    }

    @Test
    fun `a save result arriving outside Saving changes nothing`() {
        val preview = previewing()
        assertEquals(preview, GymAiMachine.saved(preview, ok = true).state)
    }

    // --------------------------------------------------------------- cancel

    @Test
    fun `Cancel from anywhere writes nothing`() {
        val preview = previewing()
        for (state in listOf(
            GymAiState.Idle,
            GymAiState.Thinking("x"),
            preview,
            previewing(eggLog),
            GymAiState.Done("Set logged."),
            GymAiState.Failed("x", listOf("no")),
        )) {
            val step = GymAiMachine.cancel(state)
            assertTrue(
                "cancelling from $state produced a save",
                step.effect == null || step.effect is GymAiEffect.StopGenerating,
            )
        }
    }

    @Test
    fun `Cancel while thinking stops the generation`() {
        val step = GymAiMachine.cancel(GymAiState.Thinking("x"))
        assertEquals(GymAiState.Idle, step.state)
        assertEquals(GymAiEffect.StopGenerating, step.effect)
    }

    @Test
    fun `Cancel while saving is refused rather than pretended`() {
        val saving = GymAiState.Saving(previewing().draft)
        assertEquals(saving, GymAiMachine.cancel(saving).state)
        assertNull(GymAiMachine.cancel(saving).effect)
    }

    // ---------------------------------------------------------------- retry

    @Test
    fun `Retry repeats the prompt without re-typing it`() {
        val failed = GymAiState.Failed("bench 60kg 8 reps", listOf("nope"))
        val step = GymAiMachine.retry(failed)
        assertEquals(GymAiState.Thinking("bench 60kg 8 reps"), step.state)
        assertEquals(GymAiEffect.Interpret("bench 60kg 8 reps"), step.effect)
    }

    @Test
    fun `Retry with nothing to repeat lands on an empty sheet`() {
        val step = GymAiMachine.retry(GymAiState.Failed("", listOf("could not save")))
        assertEquals(GymAiState.Idle, step.state)
        assertNull(step.effect)
    }

    @Test
    fun `a failure keeps the prompt through two failures`() {
        val first = GymAiMachine.failed(GymAiState.Thinking("plank 1 minit"), listOf("a"))
        val second = GymAiMachine.failed(first.state, listOf("b"))
        assertEquals("plank 1 minit", (second.state as GymAiState.Failed).prompt)
    }

    // ------------------------------------------------------------ unavailable

    @Test
    fun `every unavailable reason has a line a person can read`() {
        for (reason in GymAiUnavailable.entries) {
            assertTrue(reason.name, reason.explain().isNotBlank())
        }
        assertTrue(GymAiUnavailable.ModelMissing.offersSetup)
        assertTrue(!GymAiUnavailable.NoRuntime.offersSetup)
        assertTrue(!GymAiUnavailable.NoExercises.offersSetup)
        assertTrue(!GymAiUnavailable.NoFoods.offersSetup)
    }

    @Test
    fun `both surfaces exist and are distinct`() {
        assertEquals(2, GymAiSurface.entries.size)
    }
}
