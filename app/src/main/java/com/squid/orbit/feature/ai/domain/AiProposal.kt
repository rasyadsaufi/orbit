package com.squid.orbit.feature.ai.domain

import androidx.compose.runtime.Immutable
import java.time.LocalDate

/**
 * What the model is allowed to *suggest*. Not what it is allowed to do.
 *
 * ## The rule this whole file serves
 *
 * ```
 * user text → model → proposal → Orbit validates → person confirms → Orbit acts
 * ```
 *
 * A value of this type is the third arrow. It is inert: a description of
 * something a person might choose to do, carrying no reference to a DAO, a
 * repository, a database or a Context, and with no method on it that does
 * anything. **There is no path from here to a write.** In Phase 1 there is not
 * even a Phase 2 to hand it to — these values are built, shown and thrown away.
 *
 * That is not a limitation waiting to be lifted. When execution arrives, it
 * arrives as a separate object that reads one of these and calls the *existing*
 * Money or Notes code — the same code the editor screens call, with the same
 * sanitisers and the same repository. The model's output never gets a private
 * route into the data.
 *
 * ## Why the vocabulary is this small
 *
 * Six actions. Every one of them is something a person already does in Orbit
 * with three taps, which means there is a correct answer to compare against and
 * a cheap fallback when the model is wrong.
 *
 * Nothing here is a *composite*: no "log a workout", no "plan my week", no
 * "sort out my budget". Each action is one sentence's worth of fact, because
 * that is the size of thing a 1.7B model can read out of a sentence without
 * starting to invent the rest.
 *
 * ## Three things this schema deliberately does not ask the model for
 *
 * Reviewed and confirmed rather than inherited, because earlier sketches of
 * this feature included all three and the reasoning is not obvious from the
 * outside.
 *
 * 1. **No ids of any kind.** Not `accountId`, not `channelId`, not an exercise
 *    id. A model asked for an id will produce one, and a *wrong* id is far
 *    worse than a missing one: it silently files a transaction against
 *    somebody else's account instead of failing. Actions carry the **name** the
 *    person said, and Orbit resolves names to rows at confirmation time —
 *    where "I couldn't find an account called that" is a sentence they can act
 *    on.
 *
 * 2. **No currency.** Orbit already knows the account's currency; it is on the
 *    row. Asking the model to restate a constant is asking it to get a constant
 *    wrong, and it buys nothing.
 *
 * 3. **No display formatting, units or precision.** Amounts are cents, weights
 *    are grams, times are minutes past midnight. The model supplies facts; the
 *    domain decides how they read.
 *
 * The wire names are `lower_snake_case` — `add_expense`, `weight_kg` — because
 * that is what dominates the JSON a small model has seen, and matching its
 * priors measurably costs fewer retries. They are internal: no action name is
 * ever shown on screen.
 */

/** The allow-list. An action name not in here is rejected, never guessed at. */
enum class AiActionType(val wire: String) {
    AddExpense("add_expense"),
    AddIncome("add_income"),
    AddNote("add_note"),
    AddEvent("add_event"),
    AddBringList("add_bring_list"),
    AddChecklist("add_checklist"),
    SuggestItems("suggest_items"),
    AddWorkoutSet("add_workout_set"),
    AddFoodLog("add_food_log"),

    /*
     * The four questions. Phase 6.
     *
     * Separate from the write actions on purpose: a query and a record are
     * different things to do with a sentence, and collapsing them into one
     * action with a flag is how "berapa aku spend minyak bulan ni" ends up
     * creating an expense for RM0.
     */
    QueryMoney("query_money"),
    QueryNotes("query_notes"),
    QueryGym("query_gym"),
    QueryNutrition("query_nutrition"),

    /**
     * The model understood the text and there is nothing to propose.
     *
     * A real answer, and an important one. Without it, a model asked "how are
     * you" has no legal way to decline and will manufacture an expense instead.
     */
    None("none"),
    ;

    companion object {
        /** Null for anything not on the list — the caller must reject, not default. */
        fun fromWire(wire: String): AiActionType? = entries.firstOrNull { it.wire == wire }

        /** For the prompt and for error messages. */
        val allWireNames: List<String> = entries.map { it.wire }
    }
}

/**
 * One set inside a workout proposal.
 *
 * Both fields are optional because a tracking type decides which of them mean
 * anything, and that decision belongs to Gym rather than to the model: a plank
 * has neither, a burpee has only reps. What this type guarantees is that each
 * entry is a *set the person named*, in the order they named it.
 */
@Immutable
data class AiWorkoutSet(
    val weightGrams: Long? = null,
    val reps: Int? = null,
) {
    /** Whether this entry records anything at all. */
    val hasAnything: Boolean get() = weightGrams != null || reps != null
}

/**
 * A single proposed action, already validated.
 *
 * Constructing one of these is only possible through `AiValidator`, which is
 * why every field here is already the right type: amounts are `Long` cents, not
 * a string the model wrote; dates are `LocalDate`, not "next tuesday". If a
 * value could not be turned into one of these types, the proposal was rejected
 * and this object was never built.
 */
@Immutable
sealed interface AiAction {
    val type: AiActionType

    /**
     * Money going out.
     *
     * [amountCents] is always positive. The direction lives in the action type,
     * exactly as it does in Orbit's own ledger, where an expense is
     * `TxnType.EXPENSE` with a positive amount rather than a negative number.
     * A model that returns `-45.00` for an expense is corrected to 45.00 by the
     * validator; a model that returns a negative number for an *income* is
     * rejected, because that is not a typo, that is a misunderstanding.
     */
    @Immutable
    data class AddExpense(
        val amountCents: Long,
        val description: String,
        val category: String? = null,
        val date: LocalDate? = null,
        val account: String? = null,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.AddExpense
    }

    /** Money coming in. Same shape, opposite direction. */
    @Immutable
    data class AddIncome(
        val amountCents: Long,
        val description: String,
        val category: String? = null,
        val date: LocalDate? = null,
        val account: String? = null,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.AddIncome
    }

    /**
     * Something written down.
     *
     * [channel] is the *name* a person used, not an id. Resolving a name to a
     * channel is Orbit's job and it happens at confirmation time, where "I
     * couldn't find a channel called Groceries" is a sentence the person can act
     * on. Letting the model emit an id would let it emit a wrong one.
     */
    @Immutable
    data class AddNote(
        val body: String,
        val channel: String? = null,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.AddNote
    }

    /**
     * A dated plan.
     *
     * [minuteOfDay] is null for a day with no particular time, matching how
     * Notes already stores events — so a proposal never has to invent 09:00 for
     * "sometime on Thursday".
     */
    @Immutable
    data class AddEvent(
        val title: String,
        val date: LocalDate,
        val minuteOfDay: Int? = null,
        val location: String? = null,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.AddEvent
    }

    /**
     * A shopping or packing list, as one structured block.
     *
     * Orbit already has these — a fenced block inside a note, with unchecked
     * items sorted above checked ones. A proposal carries the title and the
     * items in the order they were said, and nothing about how they will be
     * rendered.
     *
     * [items] is the only list in the whole vocabulary, which is why the
     * validator has list rules at all: a model that has lost the thread will
     * happily produce four hundred of them.
     */
    @Immutable
    data class AddBringList(
        val title: String,
        val items: List<String>,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.AddBringList
    }

    /**
     * A list of things to tick off, as a plain checklist note.
     *
     * ## Why this is not [AddBringList]
     *
     * Because Orbit has both, and they are genuinely different features rather
     * than two renderings of one idea. A bring list is a fenced block with its
     * own title, a reset-all, per-item reordering and editing — built for a
     * list you take somewhere and use again. A checklist is `- [ ] ` lines in
     * an ordinary note: lighter, mixable with prose, and what you want when the
     * list *is* the note.
     *
     * Collapsing them in the schema would have meant the model could not
     * express the difference and Orbit would have had to guess from the
     * sentence — which is the kind of guess that turns "jangan lupa beli susu"
     * into a packing list with a title nobody asked for.
     *
     * [title] is optional, which is the other half of the distinction: a bring
     * list needs a name, a checklist does not.
     */
    @Immutable
    data class AddChecklist(
        val title: String? = null,
        val items: List<String>,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.AddChecklist
    }

    /**
     * One exercise from a training session.
     *
     * Deliberately a *set*, not a workout. A session is a program, exercises
     * and sets with an order and a rest timer, and a 1.7B model proposing one
     * would be inventing structure rather than reading it out of a sentence.
     * "bench 60kg 8 reps 3 set" is a sentence that contains four facts, and
     * those four facts are the whole shape.
     *
     * [weightGrams] rather than kilograms as a `Double`, for the same reason
     * money is cents: 62.5 kg survives a JSON round trip as 62500 and does not
     * survive it as 62.499999999999996.
     */
    @Immutable
    data class AddWorkoutSet(
        val exercise: String,
        val weightGrams: Long? = null,
        val reps: Int? = null,
        val sets: Int? = null,
        val date: LocalDate? = null,
        /**
         * Sets that differ from one another, in the order they were performed.
         *
         * Empty for the ordinary case, where [sets] × [reps] at [weightGrams]
         * says everything. Non-empty only when the sentence actually described
         * different sets — "bench 60kg 8 reps, 65kg 6 reps" — and then the three
         * scalar fields are absent, because a proposal carrying both shapes at
         * once is a model that followed neither.
         *
         * ## Why this field exists rather than three uniform sets
         *
         * Because flattening is corruption. A sentence naming two weights,
         * logged as two sets of the first one, is a training record that says
         * something the person did not do — and nothing on the screen or in the
         * history would reveal it afterwards. The schema either represents what
         * was said or refuses; it does not average.
         */
        val setList: List<AiWorkoutSet> = emptyList(),
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.AddWorkoutSet

        /** Whether this proposal describes sets individually. */
        val hasSetList: Boolean get() = setList.isNotEmpty()
    }

    /**
     * Something eaten.
     *
     * ## The field that is deliberately absent
     *
     * There is no calories field, and no protein, carbohydrate or fat field.
     * Not "optional" — absent, so that there is no parameter through which a
     * model could supply one. Every figure in Orbit's food diary comes from a
     * row in its own catalogue, copied by `snapshotOf`, which takes a `Food`
     * and not a number. A model that knows an egg is 70 kcal is a model with no
     * way to say so here, which is the only version of this rule that cannot be
     * forgotten later.
     *
     * [food] is what the person called it — "telur", "nasi lemak" — and Orbit
     * resolves it against real catalogue entries at confirmation time, where
     * "I don't have a food called that" is a sentence they can act on.
     *
     * [quantity] is a `Double` here, breaking the integer rule the rest of this
     * file follows, because a portion genuinely is fractional — half a bowl,
     * 1.5 servings — and the Nutrition domain itself stores it that way. Money
     * and weights are ledgers where a lost cent is a bug; a food quantity is a
     * measurement whose uncertainty dwarfs float precision.
     *
     * [unit] and [meal] are the *words* said, not Orbit's enums. Resolving
     * "biji" to a `PortionUnit` and "sarapan" to a `MealType` is a lookup
     * against tables Orbit owns, and a model asked for an enum constant will
     * invent one.
     */
    @Immutable
    data class AddFoodLog(
        val food: String,
        val quantity: Double? = null,
        val unit: String? = null,
        val meal: String? = null,
        val date: LocalDate? = null,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.AddFoodLog
    }

    /**
     * A question about money the person has already recorded.
     *
     * ## It carries no figures, and cannot
     *
     * There is no amount field, no total field and no result field. The widest
     * thing on it is a [category] *name* the person said, which Orbit resolves
     * against real `Category` rows exactly as the write path does. Everything
     * the answer contains is computed afterwards by `MoneyCalc` from real
     * `Txn` rows.
     *
     * [period] is null when the sentence did not say, and the engine applies a
     * documented default rather than silently reading all history.
     */
    @Immutable
    data class QueryMoney(
        val metric: AiMoneyMetric,
        val category: String? = null,
        val account: String? = null,
        val period: AiQueryPeriod? = null,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.QueryMoney
    }

    /**
     * A question about notes or events.
     *
     * [text] is what to search for, and it is the person's own words — never a
     * body the model recalled. Orbit searches the real `notes` table with it.
     */
    @Immutable
    data class QueryNotes(
        val metric: AiNotesMetric,
        val text: String? = null,
        val period: AiQueryPeriod? = null,
        val channel: String? = null,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.QueryNotes
    }

    /**
     * A question about training.
     *
     * [exercise] is a word the person used, resolved against real `Exercise`
     * rows by the same `GymAiResolve.exercise` the logging path uses. No PR,
     * no one-rep max and no volume figure can travel on this type, because
     * none of them is a field on it.
     */
    @Immutable
    data class QueryGym(
        val metric: AiGymMetric,
        val exercise: String? = null,
        val period: AiQueryPeriod? = null,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.QueryGym
    }

    /**
     * A question about food.
     *
     * The same deliberate absence as `AddFoodLog`: no calorie field, no macro
     * field, nothing a model could fill in from what it knows about nasi lemak.
     * Every figure in the answer is `totalsOf` over rows the person logged.
     */
    @Immutable
    data class QueryNutrition(
        val metric: AiNutritionMetric,
        val meal: String? = null,
        val period: AiQueryPeriod? = null,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.QueryNutrition
    }

    /**
     * Things Orbit thought of, which the person did not say.
     *
     * ## Why this is an action and not a flag on a list
     *
     * Because "write down what I said" and "think of what I missed" are
     * different requests, and the difference has to survive all the way to the
     * screen. An invented item sitting in an `add_bring_list` would be
     * indistinguishable from one the person dictated — the model would have
     * silently added "charger" to a packing list and nothing downstream could
     * tell.
     *
     * A separate action makes that impossible rather than discouraged: nothing
     * here can be saved without somebody ticking it first, because the only
     * draft it can become starts with every box clear.
     *
     * [topic] is what the suggestions are *for* — "interview", "camping" — and
     * becomes the list's name if the person keeps any.
     */
    @Immutable
    data class SuggestItems(
        val topic: String? = null,
        val items: List<String>,
    ) : AiAction {
        override val type: AiActionType get() = AiActionType.SuggestItems
    }

    /** Nothing to do. */
    @Immutable
    data object None : AiAction {
        override val type: AiActionType get() = AiActionType.None
    }
}

/**
 * Everything the playground needs to show about one round trip.
 *
 * The raw model output is kept alongside the action rather than discarded,
 * because when the model gets something subtly wrong the only way to find out
 * why is to read exactly what it said — and the person testing this is the
 * person who has to decide whether to trust it.
 */
@Immutable
data class AiProposal(
    val action: AiAction,
    val rawOutput: String,
    val stopReason: AiStopReason,
    val elapsedMs: Long,
    val tokenCount: Int,
    /**
     * Start of the request to the first token: reading the prompt, almost
     * entirely.
     *
     * Added after the required fields rather than beside `elapsedMs`, where it
     * reads better, because a defaulted parameter inserted into the middle of
     * this list silently re-points every positional construction of it.
     */
    val firstTokenMs: Long = 0L,
    /**
     * What Orbit overruled in the model's answer, if anything. See `AiIntent`.
     *
     * Kept beside the action rather than applied silently: a corrected date and
     * a correct one look identical on screen, and the difference is the whole
     * question of how much this model can be trusted with.
     */
    val corrections: List<String> = emptyList(),
) {
    /** Whether there is anything here a person could confirm. */
    val hasAction: Boolean get() = action != AiAction.None
}
