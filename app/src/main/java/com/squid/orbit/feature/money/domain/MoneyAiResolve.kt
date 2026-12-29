package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category

/**
 * Turning the **names** a model heard into the **ids** Orbit owns.
 *
 * ## The rule this file exists to make true
 *
 * The AI schema carries no ids — not `accountId`, not `categoryId`. That is not
 * a convenience, it is the safety property: a model asked for an id produces
 * one, and a *wrong* id files somebody's petrol against their savings account
 * without anything looking broken. A missing id shows up as a picker a person
 * has to tap.
 *
 * So every id in a Money AI draft comes from a row in [Account] or [Category]
 * that was already there. This file is the only place that mapping happens, and
 * it is a pure function over the real lists.
 *
 * ## Deterministic means a table, not a model
 *
 * Nothing here asks anything. Account matching is string comparison on real
 * names; category matching is string comparison plus a fixed cue table. The
 * model's contribution is the *word* — "minyak" — and the decision that "minyak"
 * might mean the Fuel category is a lookup written down in Kotlin, which can be
 * read, tested and argued with.
 *
 * ## Ambiguity is an answer
 *
 * Two accounts called "Maybank" and a sentence that says "guna Maybank" is not a
 * 50/50 guess, it is a question for the person. Every resolver here has an
 * [MoneyAiMatch.Ambiguous] outcome and it resolves to no id at all.
 */

/** How an id was arrived at — or why there is none. Shown in the preview. */
enum class MoneyAiMatch {
    /** The sentence said nothing about it and Orbit did not guess. */
    NotSaid,

    /** The sentence named it and exactly one real row matched. */
    Named,

    /** Orbit read it from the words, through the cue table. */
    Inferred,

    /** The sentence named it and more than one real row matched. No id. */
    Ambiguous,

    /** The sentence named it and nothing matched. No id. */
    Unknown,

    /**
     * Nothing was said and there is exactly one account, so that is the one.
     *
     * The only defaulting this file does, and deliberately narrower than the
     * manual editor, which preselects the primary account whatever else exists.
     * A person opening the form *looked* at the account field; a person who said
     * "aku spend rm50 minyak tadi" did not, so with two wallets in the app Orbit
     * asks rather than choosing.
     */
    OnlyOne,
}

/** Whether this outcome means the person still has to choose. */
val MoneyAiMatch.needsChoosing: Boolean
    get() = this == MoneyAiMatch.NotSaid ||
        this == MoneyAiMatch.Ambiguous ||
        this == MoneyAiMatch.Unknown

/** An id Orbit resolved, and how. [id] is null whenever it could not be. */
data class MoneyAiResolution(
    val id: Long?,
    val match: MoneyAiMatch,
    /** What the sentence called it, for a preview that can say "no account called that". */
    val said: String? = null,
)

/** Normalised for comparison: case, surrounding space and inner runs of space. */
private fun String.normalised(): String =
    trim().lowercase().replace(Regex("\\s+"), " ")

object MoneyAiResolve {

    /**
     * The account a transaction posts from.
     *
     * [said] is the account *name* from the proposal, which may be null. The
     * order of preference is exact normalised name, then a unique
     * "contains" match for "guna maybank islamic" against "Maybank Islamic",
     * then nothing.
     *
     * An unmatched name never falls back to the primary account. "I couldn't
     * find an account called Maybank" is a sentence a person can act on;
     * silently posting to Cash instead is not.
     */
    fun account(said: String?, accounts: List<Account>): MoneyAiResolution {
        val name = said?.trim()?.takeIf { it.isNotEmpty() }

        if (name == null) {
            // The one defaulting rule. See MoneyAiMatch.OnlyOne.
            val only = accounts.singleOrNull()
            return if (only != null) {
                MoneyAiResolution(only.id, MoneyAiMatch.OnlyOne)
            } else {
                MoneyAiResolution(null, MoneyAiMatch.NotSaid)
            }
        }

        val wanted = name.normalised()
        val exact = accounts.filter { it.name.normalised() == wanted }
        if (exact.size == 1) return MoneyAiResolution(exact[0].id, MoneyAiMatch.Named, name)
        if (exact.size > 1) return MoneyAiResolution(null, MoneyAiMatch.Ambiguous, name)

        // A looser pass, still deterministic: the proposal said "maybank" and
        // the wallet is called "Maybank Savings". Only a unique hit counts.
        val partial = accounts.filter {
            val candidate = it.name.normalised()
            candidate.contains(wanted) || wanted.contains(candidate)
        }
        return when (partial.size) {
            1 -> MoneyAiResolution(partial[0].id, MoneyAiMatch.Named, name)
            0 -> MoneyAiResolution(null, MoneyAiMatch.Unknown, name)
            else -> MoneyAiResolution(null, MoneyAiMatch.Ambiguous, name)
        }
    }

    /**
     * The category a transaction is filed under.
     *
     * Three passes, each narrower than a guess:
     *
     * 1. The proposal's own `category`, matched against real rows of the right
     *    kind — income categories for income, expense categories for an expense.
     * 2. The proposal's `description`, matched against real row names directly,
     *    so a person whose categories are named "Minyak" gets a hit with no
     *    table involved.
     * 3. [MoneyAiCategoryCues], a fixed word → category-name table, whose
     *    answer is then looked up among the real rows like any other name.
     *
     * Pass 3 can only ever produce an id that already existed. A cue that maps
     * to "Fuel" in an app with no Fuel category resolves to nothing, which is
     * the correct answer and not a reason to create one.
     */
    fun category(
        said: String?,
        description: String,
        categories: List<Category>,
        forIncome: Boolean,
    ): MoneyAiResolution {
        val pool = categories.filter { it.forIncome == forIncome }
        val name = said?.trim()?.takeIf { it.isNotEmpty() }

        name?.let {
            when (val direct = matchName(it, pool)) {
                // A named category Orbit cannot place is reported as such rather
                // than quietly retried against the description, so the preview
                // can say which word failed.
                null -> return MoneyAiResolution(null, MoneyAiMatch.Unknown, it)
                else -> return direct.copy(said = it)
            }
        }

        matchName(description, pool)?.let {
            return it.copy(match = MoneyAiMatch.Inferred)
        }

        MoneyAiCategoryCues.nameFor(description, forIncome)?.let { cueName ->
            matchName(cueName, pool)?.let { return it.copy(match = MoneyAiMatch.Inferred) }
        }

        return MoneyAiResolution(null, MoneyAiMatch.NotSaid)
    }

    /**
     * One category name against the real rows, or null for no usable answer.
     *
     * Returns [MoneyAiMatch.Ambiguous] with no id when two rows share a name,
     * which a person can genuinely have: Money does not enforce unique category
     * names and silently taking the first would file against whichever happened
     * to sort earlier.
     */
    private fun matchName(name: String, pool: List<Category>): MoneyAiResolution? {
        val wanted = name.normalised()
        if (wanted.isEmpty()) return null

        val exact = pool.filter { it.name.normalised() == wanted }
        if (exact.size == 1) return MoneyAiResolution(exact[0].id, MoneyAiMatch.Named, name)
        if (exact.size > 1) return MoneyAiResolution(null, MoneyAiMatch.Ambiguous, name)

        // Whole-word containment only. Without the word boundary "ice" inside
        // "Service" would match, and a category chosen by accident is worse
        // than no category.
        val partial = pool.filter { containsWord(wanted, it.name.normalised()) }
        return when (partial.size) {
            1 -> MoneyAiResolution(partial[0].id, MoneyAiMatch.Named, name)
            0 -> null
            else -> MoneyAiResolution(null, MoneyAiMatch.Ambiguous, name)
        }
    }

    /** Whether [candidate] appears in [text] as a whole word, or the reverse. */
    private fun containsWord(text: String, candidate: String): Boolean {
        if (candidate.isEmpty()) return false
        return wordsOf(text).contains(candidate) || wordsOf(candidate).contains(text)
    }

    private fun wordsOf(text: String): Set<String> =
        text.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()
}

/**
 * Words that mean a category, and which category they mean.
 *
 * ## Why a table at all
 *
 * Because the model is asked for what the sentence *says*, and "aku spend rm50
 * minyak tadi" says "minyak". It does not say "Fuel", and a prompt that taught
 * the model Orbit's category names would be a prompt that has to be rewritten
 * every time somebody renames one — and that would still get it wrong, because
 * the categories are per-install.
 *
 * So the model supplies the word and this supplies the reading. The right-hand
 * side is a **category name**, never an id: [MoneyAiResolve.category] looks it
 * up among the real rows and resolves to nothing if that name is not one of
 * them.
 *
 * ## Why it is this short
 *
 * Every entry is a word somebody would actually write in a Malaysian ledger,
 * mapped to one of the names a fresh Orbit install seeds. It is not a thesaurus
 * and it is not trying to cover everything: an unmatched word leaves the
 * category unselected, which costs one tap, while a wrong match costs a wrong
 * report. The bar for adding a row is "this word has exactly one sensible
 * reading".
 */
object MoneyAiCategoryCues {

    /** Expense cues, in the order they are tried. */
    private val expense: List<Pair<List<String>, String>> = listOf(
        listOf("minyak", "petrol", "fuel", "diesel", "ron95", "ron97", "pump") to "Fuel",
        listOf(
            "makan", "lunch", "dinner", "breakfast", "sarapan", "brunch", "supper",
            "kopi", "coffee", "teh", "mamak", "restoran", "restaurant", "cafe",
            "food", "nasi", "mee", "roti", "burger", "pizza",
        ) to "Dining",
        listOf(
            "grocery", "groceries", "pasar", "barang dapur", "barang rumah",
            "supermarket", "jusco", "tesco", "lotus", "mydin", "aeon",
        ) to "Groceries",
        listOf(
            "parking", "parkir", "toll", "tol", "grab", "teksi", "taxi", "bas", "bus",
            "lrt", "mrt", "ktm", "tren", "train", "tiket bas", "touch n go", "tng",
        ) to "Transport",
        listOf(
            "bil", "bill", "bills", "internet", "wifi", "unifi", "streamyx",
            "elektrik", "electricity", "tnb", "air", "water", "sewa wifi",
            "phone bill", "topup", "top up", "prepaid",
        ) to "Bills",
        listOf(
            "ubat", "medicine", "clinic", "klinik", "hospital", "doctor", "doktor",
            "dentist", "pharmacy", "farmasi",
        ) to "Health",
        listOf(
            "wayang", "cinema", "movie", "netflix", "spotify", "game", "games",
            "concert", "konsert",
        ) to "Entertainment",
        listOf(
            "buku", "book", "books", "kursus", "course", "tuition", "tuisyen",
            "yuran", "fees",
        ) to "Education",
        listOf("hadiah", "gift", "gifts", "present") to "Gifts",
        listOf(
            "baju", "kasut", "shirt", "shoes", "shopping", "beli baju", "clothes",
            "shopee", "lazada",
        ) to "Shopping",
        listOf("hotel", "flight", "tiket flight", "travel", "percutian", "holiday") to "Travel",
        listOf("sewa", "rent", "rumah", "perabot", "furniture") to "Home",
    )

    /** Income cues. Far fewer, because far fewer words mean money arriving. */
    private val income: List<Pair<List<String>, String>> = listOf(
        listOf("gaji", "salary", "payroll", "upah", "wage", "wages") to "Salary",
        listOf("bonus", "ang pow", "angpow", "insentif", "incentive") to "Bonus",
        listOf("refund", "rebate", "cashback", "pulangan") to "Refund",
        listOf("simpanan", "savings", "saving") to "Savings",
    )

    /**
     * The category name [text] points at, or null.
     *
     * Whole-word matching, longest cue first, so "top up" beats "up" and "ang
     * pow" is not read as two unrelated words. The first table hit wins and
     * there is no scoring: a tie-break nobody can predict is worse than a miss
     * a person can see.
     */
    fun nameFor(text: String, forIncome: Boolean): String? {
        val haystack = " " + text.trim().lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ") + " "
        val table = if (forIncome) income else expense

        return table
            .flatMap { (cues, name) -> cues.map { it to name } }
            .sortedByDescending { it.first.length }
            .firstOrNull { (cue, _) -> haystack.contains(" ${cue.lowercase()} ") }
            ?.second
    }
}
