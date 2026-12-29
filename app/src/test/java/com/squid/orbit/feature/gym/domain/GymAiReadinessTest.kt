package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Gym and Nutrition's Ask button, and the late readiness answer that used to
 * kill it.
 *
 * See `AskReadinessTest` for the full description of the defect. Gym had the
 * same window as Money — `checkReadiness` is keyed on `gym.ready` and
 * `nutrition.ready`, so it fires after the sheet is already typeable — and it
 * had two extra early returns (no exercises, no foods) that were also assigned
 * unconditionally.
 *
 * Both surfaces run through this one machine, so one guard covers Training and
 * Nutrition alike.
 */
class GymAiReadinessTest {

    private val data = GymAiTestData
    private val today = GymAiTestData.today

    private fun previewing(action: AiAction, prompt: String): GymAiState {
        val asked = GymAiMachine.ask(GymAiState.Idle, prompt)
        return GymAiMachine.interpreted(
            state = asked.state,
            action = action,
            exercises = data.exercises,
            foods = data.foods,
            today = today,
            weightUnit = WeightUnit.KG,
            defaultMeal = MealType.LUNCH,
        ).state
    }

    private fun workoutPreview(): GymAiState = previewing(
        AiAction.AddWorkoutSet(
            exercise = "bench press",
            weightGrams = 60_000L,
            reps = 8,
            sets = 3,
            date = today,
        ),
        "bench press 60kg 8 reps 3 set",
    )

    private fun foodPreview(): GymAiState = previewing(
        AiAction.AddFoodLog(food = "telur", quantity = 2.0, unit = "biji", date = today),
        "makan 2 biji telur",
    )

    // ------------------------------------------------- when Ask may be pressed

    @Test
    fun `a non-blank prompt from idle starts a generation`() {
        val step = GymAiMachine.ask(GymAiState.Idle, "bench press 60kg 8 reps 3 set")
        assertEquals(GymAiState.Thinking("bench press 60kg 8 reps 3 set"), step.state)
        assertEquals(GymAiEffect.Interpret("bench press 60kg 8 reps 3 set"), step.effect)
    }

    @Test
    fun `a blank prompt from idle does nothing`() {
        assertNull(GymAiMachine.ask(GymAiState.Idle, "   ").effect)
    }

    @Test
    fun `asking does not depend on the model being loaded`() {
        // No residency flag, no prepared-session handle, no prefix-cache token:
        // `ask` takes a state and a prompt. An idle unload cannot leave Ask
        // stuck, because acquiring the model is what pressing Ask starts.
        val params = GymAiMachine::class.java.methods
            .first { it.name == "ask" }
            .parameterTypes
            .map { it.simpleName }
        assertEquals(listOf("GymAiState", "String"), params)
    }

    @Test
    fun `asking while thinking is refused`() {
        assertNull(GymAiMachine.ask(GymAiState.Thinking("first"), "second").effect)
    }

    @Test
    fun `cancelling a generation makes Ask available again`() {
        val idle = GymAiMachine.cancel(GymAiState.Thinking("bench 60kg")).state
        assertEquals(GymAiState.Idle, idle)
        assertNotNull(GymAiMachine.ask(idle, "cuba lagi").effect)
    }

    @Test
    fun `a failure leaves Ask available again`() {
        val failed = GymAiMachine
            .failed(GymAiState.Thinking("bench 60kg"), listOf("timed out"))
            .state
        assertNotNull(GymAiMachine.retry(failed).effect)
    }

    // ------------------------------------------------ the late readiness answer

    @Test
    fun `readiness may settle an idle sheet`() {
        assertTrue(GymAiMachine.readinessApplies(GymAiState.Idle))
    }

    @Test
    fun `readiness may replace an unavailable sheet`() {
        assertTrue(
            GymAiMachine.readinessApplies(GymAiState.Unavailable(GymAiUnavailable.ModelMissing)),
        )
    }

    @Test
    fun `a late readiness answer does not kill a generation in flight`() {
        assertFalse(GymAiMachine.readinessApplies(GymAiState.Thinking("bench 60kg 8 reps")))
    }

    @Test
    fun `a late readiness answer does not discard a workout being checked`() {
        assertFalse(GymAiMachine.readinessApplies(workoutPreview()))
    }

    @Test
    fun `a late readiness answer does not discard a food entry being checked`() {
        // Nutrition is the same machine, so it is the same guard — checked
        // explicitly so the Nutrition surface is not assumed.
        assertFalse(GymAiMachine.readinessApplies(foodPreview()))
    }

    @Test
    fun `only idle and unavailable accept a readiness answer`() {
        val names = GymAiState::class.java.declaredClasses.map { it.simpleName }.toSet()
        assertEquals(
            setOf("Idle", "Unavailable", "Thinking", "Previewing", "Saving", "Done", "Failed"),
            names,
        )
        for (state in listOf<GymAiState>(
            GymAiState.Idle,
            GymAiState.Unavailable(GymAiUnavailable.NoExercises),
        )) {
            assertTrue("$state should accept readiness", GymAiMachine.readinessApplies(state))
        }
        for (state in listOf(
            GymAiState.Thinking("x"),
            workoutPreview(),
            foodPreview(),
            GymAiState.Done("Logged"),
            GymAiState.Failed("x", listOf("nope")),
        )) {
            assertFalse("$state should refuse readiness", GymAiMachine.readinessApplies(state))
        }
    }
}
