package com.squid.orbit.ask

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.ai.domain.AiGymMetric
import com.squid.orbit.feature.ai.domain.AiMoneyMetric
import com.squid.orbit.feature.ai.domain.AiNotesMetric
import com.squid.orbit.feature.ai.domain.AiNutritionMetric

/**
 * Which part of Orbit owns a validated proposal.
 *
 * ## The one decision this file makes, and the one it refuses to
 *
 * The model is never asked where something should go. It is asked what the
 * sentence says, and it answers with a structured action that has already
 * survived `AiParser` and `AiValidator`. **The action determines the owner**, by
 * the table in [AskOrbitRouter.ownerOf], which is a `when` over a sealed
 * interface and therefore a compile error the day somebody adds a tenth action
 * without deciding where it belongs.
 *
 * Asking the model to pick a screen would have been the obvious design and the
 * wrong one. It would add a field for it to get wrong, a vocabulary of screen
 * names to keep in step with the app, and a failure mode — "it filed my
 * expense in Notes" — that nothing downstream could catch. `add_expense` is
 * Money's whether or not a model has an opinion about it.
 *
 * ## There is no `else`
 *
 * Deliberately. A fallback to Notes would turn "I added an action and forgot to
 * route it" from a build failure into a note nobody asked for.
 *
 * ## This file knows nothing about any feature
 *
 * It imports exactly one thing: `AiAction`, a pure data type. No repository, no
 * DAO, no draft, no bridge, no view model — and not even a colour or an icon,
 * because an accent is presentation and belongs in the sheet that draws it.
 * Routing is a table lookup; everything that happens afterwards belongs to
 * whichever feature the table named.
 *
 * That is also why this file is in the off-device test harness while the sheets
 * are not: there is nothing in it that needs Android to run.
 */
enum class AskOwner(
    /** Shown above the preview, so what Orbit understood is visible. */
    val label: String,
) {
    Money("Money"),
    Notes("Notes"),
    Gym("Gym"),

    /**
     * Food, which lives inside the Gym module.
     *
     * Its own owner rather than folded into [Gym], because the two read
     * differently on screen — "NUTRITION · Food" is what the person said — and
     * because keeping them apart is what lets the multi-domain check below tell
     * "makan nasi" from "angkat 60kg". They reach the same feature, which the
     * host decides, not this table.
     */
    Nutrition("Nutrition"),

    /** The model understood the sentence and there was nothing to record. */
    None(""),
    ;

    /** Whether this owner has a preview to hand off to. */
    val isRoutable: Boolean get() = this != None
}

/**
 * Whether a sentence asked Orbit to write something down or to look something up.
 *
 * Two values, and the gap between them is the whole safety story of Phase 6:
 * [Answer] routes to a read-only engine with no save path in reach, so a
 * question cannot become a transaction however the sentence was phrased.
 */
enum class AskIntent {
    /** Draft something and offer a Confirm. */
    Record,

    /** Look something up and show what is already there. Never writes. */
    Answer,
}

/** What a proposal means for the sheet: who owns it, and what kind of thing it is. */
data class AskRoute(
    val owner: AskOwner,
    /**
     * The one word for what was read — "Expense", "Event", "Workout", "Food".
     *
     * A label, not a type: the owning feature's preview is what actually
     * decides what the draft is. This exists so the person can see that Orbit
     * read a bring list rather than a checklist before they look at the items.
     */
    val kind: String,
    /**
     * Write or read.
     *
     * Defaulted so every existing construction of this type keeps meaning what
     * it meant: before Phase 6 every action recorded something.
     */
    val intent: AskIntent = AskIntent.Record,
) {
    /** Whether this route answers a question rather than drafting a record. */
    val isQuery: Boolean get() = intent == AskIntent.Answer
}

object AskOrbitRouter {

    /**
     * The owner of a validated action.
     *
     * Exhaustive over [AiAction] with no `else`, which is the whole point: this
     * `when` is the list of every action Orbit can take and where each one
     * goes, and the compiler keeps it complete.
     */
    fun ownerOf(action: AiAction): AskOwner = when (action) {
        is AiAction.AddExpense -> AskOwner.Money
        is AiAction.AddIncome -> AskOwner.Money

        is AiAction.AddNote -> AskOwner.Notes
        is AiAction.AddEvent -> AskOwner.Notes
        is AiAction.AddBringList -> AskOwner.Notes
        is AiAction.AddChecklist -> AskOwner.Notes
        is AiAction.SuggestItems -> AskOwner.Notes

        is AiAction.AddWorkoutSet -> AskOwner.Gym
        is AiAction.AddFoodLog -> AskOwner.Nutrition

        // A question goes to the feature that owns the data, exactly as a
        // record does. The difference is [intentOf], not the owner.
        is AiAction.QueryMoney -> AskOwner.Money
        is AiAction.QueryNotes -> AskOwner.Notes
        is AiAction.QueryGym -> AskOwner.Gym
        is AiAction.QueryNutrition -> AskOwner.Nutrition

        AiAction.None -> AskOwner.None
    }

    /**
     * Whether this action records something or answers something.
     *
     * The second axis of routing, added in Phase 6, and kept separate from the
     * owner because the two questions are genuinely independent: Money owns
     * both "spend rm50" and "berapa aku spend", and they must land on
     * completely different things — a draft with a Confirm button, or a result
     * card with no write path at all.
     *
     * Exhaustive and `else`-free for the same reason [ownerOf] is: a tenth
     * action has to say which of the two it is before this compiles.
     */
    fun intentOf(action: AiAction): AskIntent = when (action) {
        is AiAction.QueryMoney,
        is AiAction.QueryNotes,
        is AiAction.QueryGym,
        is AiAction.QueryNutrition,
        -> AskIntent.Answer

        is AiAction.AddExpense,
        is AiAction.AddIncome,
        is AiAction.AddNote,
        is AiAction.AddEvent,
        is AiAction.AddBringList,
        is AiAction.AddChecklist,
        is AiAction.SuggestItems,
        is AiAction.AddWorkoutSet,
        is AiAction.AddFoodLog,
        -> AskIntent.Record

        AiAction.None -> AskIntent.Record
    }

    /** The owner, what kind of thing it is, and whether it writes or answers. */
    fun routeFor(action: AiAction): AskRoute =
        AskRoute(ownerOf(action), kindOf(action), intentOf(action))

    private fun kindOf(action: AiAction): String = when (action) {
        is AiAction.AddExpense -> "Expense"
        is AiAction.AddIncome -> "Income"
        is AiAction.AddNote -> "Note"
        is AiAction.AddEvent -> "Event"
        is AiAction.AddBringList -> "Bring list"
        is AiAction.AddChecklist -> "Checklist"
        is AiAction.SuggestItems -> "Suggestions"
        is AiAction.AddWorkoutSet -> "Workout"
        is AiAction.AddFoodLog -> "Food"

        // The metric, in the person's terms. Shown above the result so what
        // Orbit decided to look up is visible before the figure is.
        is AiAction.QueryMoney -> when (action.metric) {
            AiMoneyMetric.ExpenseTotal -> "Spending"
            AiMoneyMetric.IncomeTotal -> "Income"
            AiMoneyMetric.NetCashFlow -> "Net cash flow"
            AiMoneyMetric.TransactionCount -> "Transaction count"
            AiMoneyMetric.Transactions -> "Transactions"
        }

        is AiAction.QueryNotes -> when (action.metric) {
            AiNotesMetric.NotesSearch -> "Note search"
            AiNotesMetric.EventsList -> "Events"
        }

        is AiAction.QueryGym -> when (action.metric) {
            AiGymMetric.WorkoutCount -> "Workout count"
            AiGymMetric.ExerciseSetCount -> "Set count"
            AiGymMetric.MaxWeight -> "Heaviest weight"
            AiGymMetric.PersonalRecord -> "Record"
            AiGymMetric.Volume -> "Volume"
            AiGymMetric.History -> "History"
        }

        is AiAction.QueryNutrition -> when (action.metric) {
            AiNutritionMetric.CaloriesTotal -> "Calories"
            AiNutritionMetric.ProteinTotal -> "Protein"
            AiNutritionMetric.CarbsTotal -> "Carbs"
            AiNutritionMetric.FatTotal -> "Fat"
            AiNutritionMetric.FoodLogs -> "Food log"
            AiNutritionMetric.MealSummary -> "Day summary"
        }

        AiAction.None -> ""
    }
}

/**
 * Whether a sentence looks like it asked for two different things.
 *
 * ## Why this exists
 *
 * The structured schema carries **one action per request**. A sentence like
 * "aku spend rm20 lunch dan lepas tu log bench 60kg" therefore comes back as
 * one of them, and previewing that one would silently drop the other — the
 * failure that looks like success, because the preview would be correct about
 * the half it kept.
 *
 * So Orbit says so instead. It does not try to split the sentence, which would
 * mean guessing where one request ends, and it does not widen the schema.
 *
 * ## Why it is this conservative
 *
 * Because a false positive refuses a sentence that would have worked, and the
 * very first example anybody will type — "aku spend rm20 lunch tadi" — contains
 * both a money word and a food word. A bare "dan" or "and" is far too weak:
 * "ayam dan ikan" is one checklist.
 *
 * Both conditions are required:
 *
 * 1. an explicit **sequencing** phrase — "lepas tu", "and then", "dan juga" —
 *    which is somebody listing a second request rather than joining two words;
 * 2. evidence of **two different domains** in the sentence.
 *
 * It does not claim to catch everything. Two exercises in one sentence, or two
 * foods, are not detected here — Nutrition already says so in its own preview,
 * and in every case the preview shows exactly what will be saved, which is the
 * real backstop.
 */
object AskMultiAction {

    /** Somebody moving on to a second request, rather than joining two words. */
    private val sequencing = listOf(
        " lepas tu ", " lepastu ", " then ", " and then ", " after that ",
        " dan juga ", " and also ", " plus also ", " selain tu ", " selain itu ",
        " second ", " kedua ", " lepas ni ",
    )

    /**
     * Words that are evidence of one domain.
     *
     * Deliberately narrow and deliberately not overlapping: a word that belongs
     * to two domains ("lunch" is both a meal and a thing people pay for) is in
     * neither table, because its only effect would be false positives.
     */
    private val domains: Map<AskOwner, List<String>> = mapOf(
        AskOwner.Money to listOf(
            "rm", "ringgit", "spend", "bayar", "gaji", "salary", "duit",
            "income", "invoice", "bil",
        ),
        AskOwner.Notes to listOf(
            "note", "nota", "checklist", "senarai", "meeting", "event",
            "reminder", "bawak", "bawa", "pack", "jumpa",
        ),
        AskOwner.Gym to listOf(
            // "kg" is deliberately absent, and was removed once the letter/digit
            // split above started revealing it: a kilogram is a training weight
            // *and* a quantity of food, so "makan 2kg ayam lepas tu tidur" would
            // have been refused as two requests. Every real training sentence
            // carries reps, a set count or an exercise name anyway.
            "reps", "rep", "set", "bench", "squat", "deadlift", "plank",
            "workout", "gym", "angkat",
        ),
        AskOwner.Nutrition to listOf(
            "makan", "ate", "eat", "sarapan", "kalori", "protein", "biji",
        ),
    )

    /**
     * The sentence as a space-delimited bag of words, padded at both ends.
     *
     * Two things happen here, and the second one is not obvious.
     *
     * Punctuation becomes space, so "rm50," and "(rm50)" read the same as
     * "rm50". And a **letter/digit boundary becomes a space too**, so "rm50"
     * becomes "rm 50" and "60kg" becomes "60 kg".
     *
     * That second rule is load-bearing. Without it the two most common tokens
     * in Orbit's own examples — `rm50` and `60kg` — matched nothing at all,
     * because whole-word matching cannot see "rm" inside "rm50", and the
     * detector quietly missed "paid rm50 for fuel and then bench press 8 reps".
     * Nobody writes a space after "rm".
     *
     * It is safe in the direction that matters: splitting can only ever reveal
     * a word that was written glued to a number, and every entry in [domains]
     * is a word people write beside numbers. It cannot invent a word that is
     * not in the text.
     */
    private fun bagOf(sentence: String): String =
        " " + sentence.trim().lowercase()
            .replace(Regex("(?<=\\p{L})(?=\\p{N})|(?<=\\p{N})(?=\\p{L})"), " ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ") + " "

    /**
     * Words that mark a question rather than a statement.
     *
     * Deliberately short, and every one of them is a word people start a
     * question with rather than one that wanders into the middle of a sentence.
     * "macam mana" and "kenapa" are absent because Phase 6 answers neither.
     */
    private val questionCues = setOf(
        "berapa", "apa", "mana", "bila", "cari", "tunjuk", "senarai", "senaraikan",
        "how", "what", "which", "when", "show", "list", "find", "search",
    )

    /** Whether the sentence reads as a question at all. */
    fun looksLikeQuestion(sentence: String): Boolean = questionCueCount(sentence) > 0

    /**
     * How many question words the sentence uses, counting repeats.
     *
     * Repeats are the whole point, so this counts **occurrences** and not
     * distinct cues: "berapa … dan berapa …" is two questions, and a set-style
     * count would score it one and miss it.
     *
     * Whole words, from the same normalised bag the domain table uses, so
     * "apa" does not match inside "berapa".
     */
    fun questionCueCount(sentence: String): Int =
        bagOf(sentence).trim().split(" ").count { it in questionCues }

    /**
     * Whether [sentence] asked for two different things in two different areas.
     *
     * Two ways in, because a question and a record are joined differently.
     *
     * 1. **A sequencing phrase plus two domains** — "lepas tu", "and then".
     *    Somebody listing a second instruction.
     * 2. **Two question words plus two domains** — "berapa aku spend bulan ni
     *    dan berapa protein aku hari ni". People join two questions with a bare
     *    "dan", which is far too weak a word to count on its own ("ayam dan
     *    ikan" is one checklist), but a *second question word* is not weak at
     *    all: nobody says "berapa" twice about one thing.
     */
    fun looksLikeTwoRequests(sentence: String): Boolean {
        if (domainsIn(sentence).size < 2) return false

        val text = bagOf(sentence)
        val sequenced = sequencing.any { text.contains(it.replace(Regex("\\s+"), " ")) }
        return sequenced || questionCueCount(sentence) >= 2
    }

    /** Which domains a sentence shows evidence for. Whole-word matching only. */
    fun domainsIn(sentence: String): Set<AskOwner> {
        val text = bagOf(sentence)
        return domains.filterValues { words -> words.any { text.contains(" $it ") } }.keys
    }
}
