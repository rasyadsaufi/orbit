package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.PortionUnit
import com.squid.orbit.feature.gym.data.TrackingType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Words to rows, and the cases where there deliberately is no row.
 *
 * The property every test here defends is the same one: **an id in a Gym or
 * Nutrition AI draft always came from a row that already existed.** A model that
 * says "squats" when the library calls it Back Squat must either hit the synonym
 * table or leave the field empty; what it must never do is produce an id.
 */
class GymAiResolveTest {

    private val exercises = GymAiTestData.exercises
    private val foods = GymAiTestData.foods

    // ------------------------------------------------------------ exercises

    @Test
    fun `an exact exercise name resolves`() {
        val resolved = GymAiResolve.exercise("Bench Press", exercises)
        assertEquals(1L, resolved.id)
        assertEquals(GymAiMatch.Named, resolved.match)
    }

    @Test
    fun `case, spacing and hyphens do not matter`() {
        assertEquals(1L, GymAiResolve.exercise("  bench   press ", exercises).id)
        assertEquals(3L, GymAiResolve.exercise("pull up", exercises).id)
        assertEquals(3L, GymAiResolve.exercise("Pull-Up", exercises).id)
    }

    @Test
    fun `bench reads as Bench Press through the synonym table`() {
        val resolved = GymAiResolve.exercise("bench", exercises)
        assertEquals(1L, resolved.id)
        // Inferred, not Named: nobody said "Bench Press".
        assertEquals(GymAiMatch.Inferred, resolved.match)
    }

    @Test
    fun `squat reads as Back Squat and deadlift finds nothing when there is none`() {
        assertEquals(2L, GymAiResolve.exercise("squat", exercises).id)

        // The library in this fixture has no Deadlift. The cue maps to the name
        // "Deadlift", the name matches nothing, and the answer is nothing —
        // which is the whole point of the table being names rather than ids.
        val missing = GymAiResolve.exercise("deadlift", exercises)
        assertNull(missing.id)
        assertEquals(GymAiMatch.Unknown, missing.match)
    }

    @Test
    fun `a cue whose exercise was renamed resolves to nothing rather than to the wrong row`() {
        val renamed = exercises.map {
            if (it.id == 1L) it.copy(name = "Flat barbell press") else it
        }
        val resolved = GymAiResolve.exercise("bench", renamed)
        assertNull("a renamed exercise was matched by its old cue", resolved.id)
    }

    @Test
    fun `a unique whole-word containment match resolves`() {
        val resolved = GymAiResolve.exercise("pulldown", exercises)
        assertEquals(7L, resolved.id)
    }

    @Test
    fun `a word that fits two exercises resolves to neither`() {
        // "press" has no cue of its own and fits both, so there is nothing to
        // decide between them and the answer is a question.
        val withTwo = exercises + GymAiTestData.exercise(20, "Overhead Press")
        val resolved = GymAiResolve.exercise("press", withTwo)
        assertNull(resolved.id)
        assertEquals(GymAiMatch.Ambiguous, resolved.match)
        // The candidates come along so the picker can open already narrowed.
        assertTrue(resolved.candidateIds.size >= 2)
    }

    @Test
    fun `a cue beats an otherwise ambiguous fragment`() {
        // "row" fits Barbell Row and Cable Row by containment, and the cue
        // table says bare "row" means the barbell row. That is a decision
        // written down in Kotlin rather than a tie broken by sort order, and it
        // reads as a suggestion on screen — which is the right outcome. Without
        // the cue this would be Ambiguous, as the test above shows.
        val withTwo = exercises + GymAiTestData.exercise(20, "Cable Row")
        val resolved = GymAiResolve.exercise("row", withTwo)
        assertEquals(8L, resolved.id)
        assertEquals(GymAiMatch.Inferred, resolved.match)
    }

    @Test
    fun `two exercises with the same name resolve to neither`() {
        val twins = listOf(
            GymAiTestData.exercise(1, "Bench Press"),
            GymAiTestData.exercise(2, "bench press"),
        )
        val resolved = GymAiResolve.exercise("Bench Press", twins)
        assertNull(resolved.id)
        assertEquals(GymAiMatch.Ambiguous, resolved.match)
    }

    @Test
    fun `an unknown exercise invents nothing and names the word`() {
        val resolved = GymAiResolve.exercise("zercher carry", exercises)
        assertNull(resolved.id)
        assertEquals(GymAiMatch.Unknown, resolved.match)
        assertEquals("zercher carry", resolved.said)
    }

    @Test
    fun `an unknown exercise does not fall back to the first in the library`() {
        // The failure this is named after would be invisible in history: a set
        // logged under Bench Press because Bench Press sorts first.
        assertNull(GymAiResolve.exercise("zercher carry", exercises).id)
    }

    @Test
    fun `an empty library resolves to nothing rather than throwing`() {
        assertNull(GymAiResolve.exercise("bench", emptyList()).id)
    }

    @Test
    fun `longer cues win over shorter ones`() {
        val withIncline = exercises + GymAiTestData.exercise(21, "Incline Bench Press")
        assertEquals(
            "\"incline bench\" was read as \"bench\"",
            21L,
            GymAiResolve.exercise("incline bench", withIncline).id,
        )
        assertEquals("Leg Curl must not be read as Curl", null, GymAiResolve.exercise("leg curl", exercises).id)
    }

    @Test
    fun `every exercise cue points at a name the seeded library actually has`() {
        // The table is names, and a name nothing is called is dead weight that
        // reads like a working rule. Checked against the real seed list, so
        // renaming a default exercise fails here rather than silently.
        val seeded = com.squid.orbit.feature.gym.data.DefaultGymData.exercises.map { it.name }
        for (word in sampleCues()) {
            val name = GymAiExerciseCues.nameFor(word)
            assertTrue("\"$word\" mapped to nothing", name != null)
            assertTrue(
                "\"$word\" mapped to \"$name\", which no seeded exercise is called",
                seeded.any { it.equals(name, ignoreCase = true) },
            )
        }
    }

    private fun sampleCues(): List<String> = listOf(
        "bench", "squat", "deadlift", "ohp", "row", "pulldown", "pullup", "pushup",
        "curl", "pushdown", "lateral raise", "leg press", "leg curl", "hip thrust",
        "lunge", "calf raise", "plank", "burpee", "dip", "treadmill", "bike", "rower",
        "rdl", "front squat", "incline bench", "chinup", "kb swing", "leg raise",
    )

    // ----------------------------------------------------------------- food

    @Test
    fun `an exact food name resolves`() {
        val resolved = GymAiResolve.food("Nasi putih", foods)
        assertEquals(10L, resolved.id)
        assertEquals(GymAiMatch.Named, resolved.match)
    }

    @Test
    fun `telur resolves through the search index`() {
        val resolved = GymAiResolve.food("telur", foods)
        assertEquals(11L, resolved.id)
        assertEquals(GymAiMatch.Inferred, resolved.match)
    }

    @Test
    fun `an English alias finds the Malay entry`() {
        assertEquals(11L, GymAiResolve.food("egg", foods).id)
        assertEquals(10L, GymAiResolve.food("white rice", foods).id)
    }

    @Test
    fun `ayam with three kinds of chicken resolves to none of them`() {
        // The test this whole file exists for. Ayam goreng, panggang and rebus
        // are 260, 180 and 150 kcal per 100 g, and picking one is picking a
        // cooking method on somebody's behalf.
        val resolved = GymAiResolve.food("ayam", foods)
        assertNull("a cooking method was guessed", resolved.id)
        assertEquals(GymAiMatch.Ambiguous, resolved.match)
        assertEquals(3, resolved.candidateIds.size)
        assertEquals("ayam", resolved.said)
    }

    @Test
    fun `naming the cooking method resolves it`() {
        assertEquals(12L, GymAiResolve.food("ayam goreng", foods).id)
        assertEquals(13L, GymAiResolve.food("ayam panggang", foods).id)
        assertEquals(14L, GymAiResolve.food("ayam rebus", foods).id)
    }

    @Test
    fun `an exact name is not ambiguous with a longer one containing it`() {
        val withLonger = foods + GymAiTestData.riceWhite.copy(
            id = 30,
            name = "Nasi putih ayam",
            malayName = "",
            aliases = emptyList(),
        ).withSearchIndex()
        assertEquals(10L, GymAiResolve.food("nasi putih", withLonger).id)
    }

    @Test
    fun `a food nobody has resolves to nothing`() {
        val resolved = GymAiResolve.food("wagyu katsu sando", foods)
        assertNull(resolved.id)
        assertEquals(GymAiMatch.Unknown, resolved.match)
    }

    @Test
    fun `an empty catalogue resolves to nothing rather than throwing`() {
        assertNull(GymAiResolve.food("telur", emptyList()).id)
    }

    // ---------------------------------------------------------------- units

    @Test
    fun `biji means a piece, and only where the food allows pieces`() {
        assertEquals(PortionUnit.PIECE, GymAiResolve.unit("biji", GymAiTestData.egg))
        // Kangkung is per-100 g with no serving size, so there is no honest
        // answer for what one piece of it weighs. `allowedUnitsFor` says so and
        // this refuses rather than converting.
        assertNull(GymAiResolve.unit("biji", GymAiTestData.kangkung))
    }

    @Test
    fun `Malay portion words map to the right units`() {
        assertEquals(PortionUnit.BOWL, GymAiResolve.unit("mangkuk", GymAiTestData.riceWhite))
        assertEquals(PortionUnit.GRAM, GymAiResolve.unit("g", GymAiTestData.riceWhite))
        assertEquals(PortionUnit.GRAM, GymAiResolve.unit("gram", GymAiTestData.kangkung))
    }

    @Test
    fun `an unknown unit word is refused rather than silently read as grams`() {
        // PortionUnit.of falls back to GRAM for anything it does not know, which
        // would turn "2 biji telur" into two grams of egg. This is the guard.
        assertNull(GymAiResolve.unit("handful", GymAiTestData.riceWhite))
        assertNull(GymAiResolve.unit("sikit", GymAiTestData.riceWhite))
        assertEquals(PortionUnit.GRAM, PortionUnit.of("handful"))
    }

    @Test
    fun `no unit said resolves to nothing here`() {
        assertNull(GymAiResolve.unit(null, GymAiTestData.egg))
        assertNull(GymAiResolve.unit("  ", GymAiTestData.egg))
    }

    @Test
    fun `a unit cannot be resolved without a food to check it against`() {
        assertNull(GymAiResolve.unit("biji", null))
    }

    // ---------------------------------------------------------------- meals

    @Test
    fun `meal words in both languages resolve`() {
        assertEquals(MealType.BREAKFAST, GymAiResolve.meal("sarapan"))
        assertEquals(MealType.BREAKFAST, GymAiResolve.meal("Breakfast"))
        assertEquals(MealType.LUNCH, GymAiResolve.meal("tengahari"))
        assertEquals(MealType.DINNER, GymAiResolve.meal("makan malam"))
        assertEquals(MealType.SNACK, GymAiResolve.meal("snek"))
    }

    @Test
    fun `an unknown meal word resolves to nothing`() {
        assertNull(GymAiResolve.meal("brunch"))
        assertNull(GymAiResolve.meal(null))
    }

    // ------------------------------------------------------- multiple foods

    @Test
    fun `a sentence joining several foods is recognised as doing so`() {
        assertTrue(GymAiResolve.mayListMoreFoods("aku makan 2 telur dengan nasi dan ayam"))
        assertTrue(GymAiResolve.mayListMoreFoods("2 telur, nasi, ayam"))
        assertTrue(GymAiResolve.mayListMoreFoods("rice with chicken"))
    }

    @Test
    fun `an ordinary single-food sentence is not`() {
        assertTrue(!GymAiResolve.mayListMoreFoods("aku makan 2 biji telur"))
        assertTrue(!GymAiResolve.mayListMoreFoods("nasi lemak satu bungkus"))
    }

    // ------------------------------------------------- the fixture itself

    @Test
    fun `the fixture covers every tracking type`() {
        // Otherwise a tracking-mode test could pass by never exercising one.
        val covered = GymAiTestData.exercises.map { it.trackingType }.toSet()
        assertEquals(TrackingType.entries.toSet(), covered)
    }
}
