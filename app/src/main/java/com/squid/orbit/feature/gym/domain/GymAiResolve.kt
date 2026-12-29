package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.Exercise
import com.squid.orbit.feature.gym.data.Food
import com.squid.orbit.feature.gym.data.MealType
import com.squid.orbit.feature.gym.data.PortionUnit

/**
 * Turning the **words** a model heard into the **rows** Orbit owns.
 *
 * ## The rule this file exists to make true
 *
 * The AI schema carries no ids — not an exercise id, not a food id. A model
 * asked for one produces one, and a *wrong* id logs somebody's bench press
 * under Deadlift or files chicken satay's calories against plain rice. A
 * missing id shows up as a picker a person has to tap, which is the failure
 * everyone can see.
 *
 * So every id in a Gym or Nutrition AI draft comes from a row that already
 * existed. This file is the only place that mapping happens, and it is pure
 * functions over the real lists.
 *
 * ## Deterministic means a table, not a model
 *
 * Nothing here asks anything. Exercise matching is string comparison plus a
 * fixed synonym table; food matching delegates to [rankFoods], the same
 * function the Add Food screen ranks its search with. The model's contribution
 * is the word — "bench", "telur" — and what that word might mean is written
 * down in Kotlin, where it can be read, tested and argued with.
 *
 * ## Ambiguity is an answer
 *
 * Three foods called Ayam Goreng, Ayam Panggang and Ayam Rebus, and a sentence
 * that says "ayam", is not a one-in-three guess. It is a question, and the
 * difference between the three is several hundred calories.
 */

/** How a row was arrived at — or why there is none. Shown in the preview. */
enum class GymAiMatch {
    /** The sentence said nothing about it and Orbit did not guess. */
    NotSaid,

    /** Exactly one real row is called that. */
    Named,

    /** Orbit read it from the words, through a synonym table. */
    Inferred,

    /** More than one real row matches. No id. */
    Ambiguous,

    /** Nothing matches. No id. */
    Unknown,
}

/** Whether this outcome means the person still has to choose. */
val GymAiMatch.needsChoosing: Boolean
    get() = this == GymAiMatch.NotSaid ||
        this == GymAiMatch.Ambiguous ||
        this == GymAiMatch.Unknown

/** A row Orbit resolved, and how. [id] is null whenever it could not be. */
data class GymAiResolution(
    val id: Long?,
    val match: GymAiMatch,
    /** What the sentence called it, so a preview can name the word that failed. */
    val said: String? = null,
    /**
     * The other rows that matched, when more than one did.
     *
     * Carried so an ambiguous match can open the picker already narrowed to the
     * three kinds of chicken rather than the whole catalogue.
     */
    val candidateIds: List<Long> = emptyList(),
)

/** Normalised for comparison: case, surrounding space, inner runs of space, hyphens. */
private fun String.normalisedName(): String =
    trim().lowercase().replace('-', ' ').replace(Regex("\\s+"), " ")

private fun wordsOf(text: String): List<String> =
    text.normalisedName().split(' ').filter { it.isNotEmpty() }

object GymAiResolve {

    // ------------------------------------------------------------ exercises

    /**
     * The movement a set was performed on.
     *
     * Four passes, each narrower than a guess:
     *
     * 1. Exact normalised name — "bench press" against **Bench Press**.
     * 2. [GymAiExerciseCues], a fixed synonym table whose answer is a *name*,
     *    then looked up among the real rows like any other name.
     * 3. A unique whole-word containment match — "pulldown" against **Lat
     *    Pulldown**, but only when exactly one row contains it.
     * 4. Nothing.
     *
     * An unmatched name never falls back to anything. "Bench" with no Bench
     * Press in the library leaves the field empty, because the library is the
     * person's own and Orbit does not add to it on their behalf.
     */
    fun exercise(said: String?, exercises: List<Exercise>): GymAiResolution {
        val name = said?.trim()?.takeIf { it.isNotEmpty() }
            ?: return GymAiResolution(null, GymAiMatch.NotSaid)

        val wanted = name.normalisedName()

        val exact = exercises.filter { it.name.normalisedName() == wanted }
        if (exact.size == 1) return GymAiResolution(exact[0].id, GymAiMatch.Named, name)
        if (exact.size > 1) {
            return GymAiResolution(null, GymAiMatch.Ambiguous, name, exact.map { it.id })
        }

        GymAiExerciseCues.nameFor(wanted)?.let { cueName ->
            val byCue = exercises.filter { it.name.normalisedName() == cueName.normalisedName() }
            if (byCue.size == 1) return GymAiResolution(byCue[0].id, GymAiMatch.Inferred, name)
            if (byCue.size > 1) {
                return GymAiResolution(null, GymAiMatch.Ambiguous, name, byCue.map { it.id })
            }
        }

        // Whole-word containment, and only when it is unique. Without the word
        // boundary "row" would match **Rowing Machine** and **Barbell Row**
        // equally, and an exercise chosen by accident is worse than none.
        val partial = exercises.filter { candidate ->
            val words = wordsOf(candidate.name)
            wordsOf(wanted).all { it in words }
        }
        return when (partial.size) {
            1 -> GymAiResolution(partial[0].id, GymAiMatch.Named, name)
            0 -> GymAiResolution(null, GymAiMatch.Unknown, name)
            else -> GymAiResolution(null, GymAiMatch.Ambiguous, name, partial.map { it.id })
        }
    }

    // ----------------------------------------------------------------- food

    /**
     * The catalogue entry a sentence named.
     *
     * Delegates the search to [rankFoods] — the same ranking the Add Food screen
     * uses — rather than writing a second one. A single top match wins; several
     * equally good ones are ambiguous and resolve to nothing.
     *
     * "Equally good" is the distinction that matters for Malaysian food.
     * "ayam" against Ayam Goreng, Ayam Panggang and Ayam Rebus produces three
     * name-prefix matches, and choosing the first would be choosing a cooking
     * method — and several hundred calories — on the person's behalf. So the
     * tie is reported rather than broken.
     */
    fun food(said: String?, foods: List<Food>): GymAiResolution {
        val name = said?.trim()?.takeIf { it.isNotEmpty() }
            ?: return GymAiResolution(null, GymAiMatch.NotSaid)

        // An exact name is never ambiguous with a longer one that contains it:
        // somebody who said "nasi putih" means Nasi putih, not Nasi putih ayam.
        val exact = foods.filter { it.name.normalisedName() == name.normalisedName() }
        if (exact.size == 1) return GymAiResolution(exact[0].id, GymAiMatch.Named, name)
        if (exact.size > 1) {
            return GymAiResolution(null, GymAiMatch.Ambiguous, name, exact.map { it.id })
        }

        val ranked = rankFoods(foods, name)
        if (ranked.isEmpty()) return GymAiResolution(null, GymAiMatch.Unknown, name)

        val best = matchStrengthOf(ranked.first(), name)
        val tied = ranked.filter { matchStrengthOf(it, name) == best }
        return if (tied.size == 1) {
            GymAiResolution(tied[0].id, GymAiMatch.Inferred, name)
        } else {
            GymAiResolution(null, GymAiMatch.Ambiguous, name, tied.map { it.id })
        }
    }

    /**
     * The portion unit a word means, checked against what this food allows.
     *
     * Two gates, both necessary. [GymAiUnitCues] turns "biji" into
     * [PortionUnit.PIECE] — a vocabulary question Orbit answers from a table.
     * Then [allowedUnitsFor] decides whether that unit means anything for *this*
     * food, which is a scaling question only the food can answer: a per-100 g
     * rice with no serving size has no idea what a bowl weighs, and
     * [scaleFactor] returns null rather than inventing one.
     *
     * A unit the food does not allow resolves to nothing, so the person picks
     * from the real list instead of being handed a silently converted number.
     */
    fun unit(said: String?, food: Food?): PortionUnit? {
        if (food == null) return null
        val allowed = allowedUnitsFor(food)
        val word = said?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val candidate = GymAiUnitCues.unitFor(word) ?: return null
        return candidate.takeIf { it in allowed }
    }

    /**
     * Which meal a word names.
     *
     * Null when the sentence did not say, which is not a failure: the sheet then
     * uses the meal the person is looking at, exactly as tapping *Add* inside a
     * meal section does.
     */
    fun meal(said: String?): MealType? {
        val word = said?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return GymAiMealCues.mealFor(word)
    }

    /**
     * Whether a sentence looks like it listed more than one food.
     *
     * `add_food_log` carries one food. A sentence that joined several — "2
     * telur dengan nasi dan ayam" — produces a proposal about one of them, and
     * the other two would vanish with nothing on screen admitting it.
     *
     * This is not an attempt to parse the rest of the meal, which would mean
     * guessing which fragments are foods. It is a conjunction check, and all it
     * earns is a line in the preview saying there may be more. The food that
     * *was* read is still correct and still saveable; the person logs the rest
     * the same way.
     */
    fun mayListMoreFoods(sentence: String): Boolean {
        val text = " " + sentence.trim().lowercase() + " "
        if (text.contains(",")) return true
        return listOf(" dengan ", " dan ", " and ", " with ", " plus ", " serta ")
            .any { text.contains(it) }
    }
}

/**
 * Words that mean an exercise, and which exercise they mean.
 *
 * ## Why a table at all
 *
 * Because the model is asked for what the sentence says, and nobody says "Back
 * Squat" out loud — they say "squat". `Exercise` has no alias column, so the
 * synonym has to live somewhere, and a prompt taught Orbit's exercise names
 * would need rewriting every time somebody renamed one and would still be wrong,
 * because the library is per-install and fully editable.
 *
 * So the model supplies the word and this supplies the reading. The right-hand
 * side is an **exercise name**, never an id: [GymAiResolve.exercise] looks it up
 * among the real rows and resolves to nothing if that name is not one of them.
 * Somebody who renamed Back Squat to "Squat (low bar)" gets no cue hit and one
 * tap, which is correct — and far better than a hit on the wrong row.
 *
 * ## Why it is this short
 *
 * Every entry is a word somebody would actually say, mapped to one of the names
 * the seeded library ships. It is not a movement encyclopedia. An unmatched word
 * costs one tap; a wrong match costs a corrupted personal record.
 */
object GymAiExerciseCues {

    private val cues: List<Pair<List<String>, String>> = listOf(
        listOf("bench", "bench press", "barbell bench", "flat bench", "bp") to "Bench Press",
        listOf("incline bench", "incline press") to "Incline Bench Press",
        listOf("db bench", "dumbbell bench") to "Dumbbell Bench Press",
        listOf("squat", "back squat", "barbell squat") to "Back Squat",
        listOf("front squat") to "Front Squat",
        listOf("deadlift", "dl", "conventional deadlift") to "Deadlift",
        listOf("rdl", "romanian deadlift", "stiff leg deadlift") to "Romanian Deadlift",
        listOf("ohp", "overhead press", "shoulder press", "military press") to "Overhead Press",
        listOf("row", "barbell row", "bent over row", "bb row") to "Barbell Row",
        listOf("pulldown", "lat pulldown", "lat pull down") to "Lat Pulldown",
        listOf("cable row", "seated row") to "Seated Cable Row",
        listOf("pullup", "pull up", "pull ups") to "Pull-Up",
        listOf("chinup", "chin up") to "Chin-Up",
        listOf("pushup", "push up", "push ups") to "Push-Up",
        listOf("curl", "bicep curl", "barbell curl") to "Barbell Curl",
        listOf("db curl", "dumbbell curl") to "Dumbbell Curl",
        listOf("pushdown", "triceps pushdown", "tricep pushdown") to "Triceps Pushdown",
        listOf("lateral raise", "side raise", "lat raise") to "Lateral Raise",
        listOf("leg press") to "Leg Press",
        listOf("leg extension", "quad extension") to "Leg Extension",
        listOf("leg curl", "hamstring curl") to "Leg Curl",
        listOf("hip thrust") to "Hip Thrust",
        listOf("lunge", "walking lunge") to "Walking Lunge",
        listOf("calf raise") to "Calf Raise",
        listOf("plank", "planking") to "Plank",
        listOf("leg raise", "hanging leg raise") to "Hanging Leg Raise",
        listOf("burpee", "burpees") to "Burpee",
        listOf("kb swing", "kettlebell swing") to "Kettlebell Swing",
        listOf("dip", "dips") to "Dip",
        listOf("treadmill", "run", "running", "jog", "jogging") to "Treadmill Run",
        listOf("bike", "cycling", "stationary bike") to "Stationary Bike",
        listOf("rower", "rowing machine", "erg") to "Rowing Machine",
    )

    /**
     * The exercise name [text] points at, or null.
     *
     * Longest cue first and whole-phrase matching, so "incline bench" is not
     * read as "bench" and "leg curl" is not read as "curl". The first hit wins
     * and there is no scoring: a tie-break nobody can predict is worse than a
     * miss a person can see.
     */
    fun nameFor(text: String): String? {
        val haystack = " " + text.normalisedName() + " "
        return cues
            .flatMap { (words, name) -> words.map { it to name } }
            .sortedByDescending { it.first.length }
            .firstOrNull { (cue, _) -> haystack.contains(" ${cue.normalisedName()} ") }
            ?.second
    }
}

/**
 * Words that mean a portion unit.
 *
 * Malay first, because that is what gets typed: *biji* is a piece, *keping* is a
 * slice, *bungkus* is a packet, *mangkuk* is a bowl, *cawan* is a cup. The
 * English names and the short labels come free from [PortionUnit.of].
 *
 * What a word means is this table's answer; whether the *food* can be measured
 * that way is [allowedUnitsFor]'s, and both have to agree before a unit reaches
 * a draft.
 */
object GymAiUnitCues {

    private val cues: Map<String, PortionUnit> = buildMap {
        put("biji", PortionUnit.PIECE)
        put("ketul", PortionUnit.PIECE)
        put("buah", PortionUnit.PIECE)
        put("keping", PortionUnit.SLICE)
        put("hirisan", PortionUnit.SLICE)
        put("bungkus", PortionUnit.PACKET)
        put("peket", PortionUnit.PACKET)
        put("mangkuk", PortionUnit.BOWL)
        put("pinggan", PortionUnit.PLATE)
        put("cawan", PortionUnit.CUP)
        put("gelas", PortionUnit.CUP)
        put("sudu", PortionUnit.TABLESPOON)
        put("sudu besar", PortionUnit.TABLESPOON)
        put("sudu kecil", PortionUnit.TEASPOON)
        put("hidangan", PortionUnit.SERVING)
        put("gram", PortionUnit.GRAM)
        put("grams", PortionUnit.GRAM)
        put("millilitre", PortionUnit.MILLILITRE)
        put("millilitres", PortionUnit.MILLILITRE)
        put("milliliter", PortionUnit.MILLILITRE)
    }

    /**
     * The unit [word] names, or null.
     *
     * [PortionUnit.of] is tried first and is deliberately *not* trusted for a
     * miss: it falls back to grams for anything it does not know, which would
     * turn "2 biji" into two grams of egg. So an unknown word is checked against
     * this table and otherwise refused.
     */
    fun unitFor(word: String): PortionUnit? {
        val needle = word.trim().lowercase()
        if (needle.isEmpty()) return null

        // Only accept PortionUnit.of when it actually recognised the word, which
        // is what this name/label check establishes.
        val direct = PortionUnit.entries.firstOrNull {
            it.name.equals(needle, ignoreCase = true) ||
                it.label.equals(needle, ignoreCase = true) ||
                it.plural.equals(needle, ignoreCase = true)
        }
        if (direct != null) return direct

        return cues[needle]
    }
}

/** Words that name one of the day's four sections. */
object GymAiMealCues {

    private val cues: Map<String, MealType> = buildMap {
        put("breakfast", MealType.BREAKFAST)
        put("sarapan", MealType.BREAKFAST)
        put("pagi", MealType.BREAKFAST)
        put("lunch", MealType.LUNCH)
        put("tengahari", MealType.LUNCH)
        put("tengah hari", MealType.LUNCH)
        put("makan tengahari", MealType.LUNCH)
        put("dinner", MealType.DINNER)
        put("malam", MealType.DINNER)
        put("makan malam", MealType.DINNER)
        put("supper", MealType.DINNER)
        put("snack", MealType.SNACK)
        put("snek", MealType.SNACK)
        put("minum", MealType.SNACK)
    }

    fun mealFor(word: String): MealType? = cues[word.trim().lowercase()]
}
