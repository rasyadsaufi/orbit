package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.TrackingType
import com.squid.orbit.feature.gym.data.WeightUnit
import com.squid.orbit.feature.gym.data.WorkoutExercise
import com.squid.orbit.feature.gym.data.WorkoutSession
import com.squid.orbit.feature.gym.data.WorkoutSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the module's own calculations say once AI-confirmed rows are in them.
 *
 * ## Why this test exists
 *
 * Because the risk in connecting a language model to a training log and a food
 * diary is not that it writes a wrong number — a person reads the number before
 * pressing Save. The risk is that it quietly acquires its own way of *counting*:
 * a second volume formula, a second definition of a personal record, a calorie
 * total computed somewhere other than `NutritionCalc`.
 *
 * So every figure here is computed by the shipping functions, over rows the AI
 * path produced sitting beside rows entered by hand. Nothing in the Gym AI files
 * calculates anything, and this is the test that says so.
 */
class GymAiCalcRegressionTest {

    private val today = GymAiTestData.today

    /** The rows an AI-confirmed bench session would produce. */
    private fun aiWorkoutSets(): List<WorkoutSet> {
        val (action, _) = GymAiTestData.interpret(
            """{"action":"add_workout_set","exercise":"bench","weight_kg":60,"reps":8,"sets":3}""",
            "hari ni aku bench 60kg 8 reps 3 set",
        )
        val draft = GymAiBridge.draftFrom(
            action = action,
            exercises = GymAiTestData.exercises,
            foods = GymAiTestData.foods,
            today = today,
            weightUnit = WeightUnit.KG,
            defaultMeal = MealType.LUNCH,
        ) as GymAiDraft.Workout
        val plan = GymAiBridge.plan(draft) as GymAiPlan.Ready
        return (plan.save as GymAiSave.LogWorkout).sets
    }

    private fun sessionOf(sets: List<WorkoutSet>, sessionId: Long = 1L): SessionDetail {
        val session = WorkoutSession(
            id = sessionId,
            programId = null,
            name = GymAiBridge.SessionName,
            startedAt = today.atStartOfDayMillis(),
            finishedAt = today.atStartOfDayMillis(),
            loggedManually = true,
        )
        val entry = WorkoutExercise(
            id = sessionId,
            sessionId = sessionId,
            exerciseId = 1L,
            exerciseName = "Bench Press",
            trackingType = TrackingType.WEIGHT_REPS,
            position = 0,
        )
        return buildSessions(
            sessions = listOf(session),
            entries = listOf(entry),
            sets = sets.map { it.copy(workoutExerciseId = entry.id) },
        ).first()
    }

    // ------------------------------------------------------------- workouts

    @Test
    fun `volume is computed by WorkoutCalc from the rows, not supplied with them`() {
        val detail = sessionOf(aiWorkoutSets())
        // 3 × 60 kg × 8 reps, in gram-reps. Whatever this number is, it is
        // `volumeGramReps`'s answer and nothing in the AI path knows it.
        assertEquals(3L * 60_000L * 8L, detail.volumeGramReps)
        assertEquals(3, detail.completedSetCount)
        assertEquals(24, detail.totalReps)
    }

    @Test
    fun `an AI-logged set and a hand-entered one of the same shape are identical`() {
        // The real guarantee. If these rows are equal, then there is nothing
        // about an AI set for any calculation to treat differently — because no
        // calculation can tell them apart.
        val byHand = WorkoutSet(
            id = 0,
            workoutExerciseId = 0L,
            position = 0,
            weightGrams = 60_000L,
            reps = 8,
            durationSeconds = 0,
            distanceMetres = 0,
            completed = true,
            warmup = false,
        )
        assertEquals(byHand, aiWorkoutSets().first())
    }

    @Test
    fun `an AI-logged set can set a personal record through the existing function`() {
        val previous = sessionOf(
            listOf(
                WorkoutSet(
                    workoutExerciseId = 0,
                    position = 0,
                    weightGrams = 50_000L,
                    reps = 8,
                    completed = true,
                ),
            ),
            sessionId = 2L,
        )
        val withAi = sessionOf(aiWorkoutSets(), sessionId = 1L)

        val records = personalRecords(listOf(withAi, previous))
        val bench = records.firstOrNull { it.name == "Bench Press" }
        assertTrue("the AI session produced no record at all", bench != null)
        // 60 kg beats 50 kg, and `personalRecords` is what decided that.
        assertEquals(60_000L, bench!!.heaviestGrams)
    }

    @Test
    fun `a warmup rule the AI path cannot bypass still applies`() {
        // AI sets arrive as working sets. Flipping one to a warmup must remove
        // it from volume through the module's own rule, not through anything
        // the AI path knows about.
        val sets = aiWorkoutSets()
        val withWarmup = sets.mapIndexed { i, s -> if (i == 0) s.copy(warmup = true) else s }
        assertEquals(2L * 60_000L * 8L, sessionOf(withWarmup).volumeGramReps)
    }

    @Test
    fun `weekly volume counts an AI session exactly as it counts any other`() {
        val detail = sessionOf(aiWorkoutSets())
        val window = weekWindow(offset = 0, firstDayOfWeek = 1, today = today)
        val days = dailyVolume(listOf(detail), window)
        val onTheDay = days.firstOrNull { it.date == today }
        assertTrue("the AI session is missing from the week", onTheDay != null)
        assertEquals(3L * 60_000L * 8L, onTheDay!!.volumeGramReps)
    }

    @Test
    fun `nothing in the Gym AI path produces a one-rep max`() {
        // Epley's formula lives in WorkoutCalc and is applied to a stored set.
        // The AI path hands over a weight and a rep count and knows nothing
        // about what they imply.
        val set = aiWorkoutSets().first()
        assertEquals(
            estimatedOneRepMaxGrams(60_000L, 8),
            set.estimatedOneRepMaxGrams(TrackingType.WEIGHT_REPS),
        )
    }

    // ------------------------------------------------------------ nutrition

    private fun aiFoodLog(): com.squid.orbit.feature.gym.data.FoodLog {
        val draft = GymAiBridge.draftFrom(
            action = AiAction.AddFoodLog("telur", 2.0, "biji"),
            exercises = GymAiTestData.exercises,
            foods = GymAiTestData.foods,
            today = today,
            weightUnit = WeightUnit.KG,
            defaultMeal = MealType.BREAKFAST,
        ) as GymAiDraft.FoodEntry
        val plan = GymAiBridge.plan(draft, GymAiTestData.egg, loggedAtMillis = 1_000L)
        return ((plan as GymAiPlan.Ready).save as GymAiSave.LogFood).log
    }

    @Test
    fun `the day's totals are NutritionCalc's answer over real snapshots`() {
        val byHand = snapshotOf(
            food = GymAiTestData.riceWhite,
            quantity = 1.0,
            unit = com.squid.orbit.feature.gym.data.PortionUnit.BOWL,
            meal = MealType.LUNCH,
            epochDay = today.toEpochDay(),
            loggedAt = 2_000L,
        )
        val totals = totalsOf(listOf(aiFoodLog(), byHand))

        // 2 eggs at 72 kcal each, plus a 180 g bowl of 130 kcal/100 g rice.
        assertEquals(144.0 + 234.0, totals.caloriesKcal, 0.01)
        assertEquals(0, totals.entriesMissingMacros)
    }

    @Test
    fun `an AI food entry and a hand-logged one of the same shape are identical`() {
        val byHand = snapshotOf(
            food = GymAiTestData.egg,
            quantity = 2.0,
            unit = com.squid.orbit.feature.gym.data.PortionUnit.PIECE,
            meal = MealType.BREAKFAST,
            epochDay = today.toEpochDay(),
            loggedAt = 1_000L,
        )
        assertEquals(byHand, aiFoodLog())
    }

    @Test
    fun `the AI path supplies no calorie figure of its own`() {
        // Said as a field comparison rather than as a claim: every nutrition
        // value on the entry equals the catalogue row's, because `snapshotOf`
        // copied them from it and there was nowhere else for them to come from.
        val log = aiFoodLog()
        val food = GymAiTestData.egg
        assertEquals(food.caloriesKcal, log.caloriesKcal, 0.0)
        assertEquals(food.proteinG, log.proteinG)
        assertEquals(food.carbsG, log.carbsG)
        assertEquals(food.fatG, log.fatG)
        assertEquals(food.fibreG, log.fibreG)
        assertEquals(food.basis, log.basis)
        assertEquals(food.basisUnit, log.basisUnit)
        assertEquals(food.servingSize, log.servingSize)
    }

    @Test
    fun `a meal section built from an AI entry reads like any other`() {
        val sections = mealSections(listOf(aiFoodLog()))
        val breakfast = sections.first { it.meal == MealType.BREAKFAST }
        assertEquals(1, breakfast.entries.size)
        assertEquals(144.0, breakfast.totals.caloriesKcal, 0.01)
    }

    @Test
    fun `a day built from AI entries goes through nutritionDay like any other`() {
        val day = nutritionDay(today, listOf(aiFoodLog()))
        assertEquals(today, day.date)
        assertEquals(144.0, day.totals.caloriesKcal, 0.01)
    }
}
