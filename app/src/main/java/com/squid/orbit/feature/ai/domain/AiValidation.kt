package com.squid.orbit.feature.ai.domain

import com.squid.orbit.core.json.JsonValue
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * The gate. Everything the model produced is untrusted until it gets through
 * here, and most of it should not.
 *
 * ## What "deterministic" means and why it is the whole point
 *
 * Not one line of this file asks the model anything. It is a fixed set of rules
 * over a parsed JSON object, it gives the same answer for the same input
 * forever, and it runs in microseconds off the device in ordinary tests. That
 * property is the only reason a language model is allowed anywhere near this
 * app: the model may propose, but what a proposal is *permitted to mean* is
 * decided by code that a person wrote and a test suite pins down.
 *
 * ## Reject, do not repair
 *
 * The tempting failure is generosity. A date of "next tuesday", an amount of
 * "about fifty ringgit", an action called `add_transaction` — each one is a
 * small step from what the model said, and each one would make the demo
 * smoother. All of them are refused.
 *
 * The reason is that a repair is a guess about intent, and the thing being
 * guessed about is somebody's money. Rejecting is free: the person sees what
 * the model said, sees why it was not accepted, and types it themselves in
 * fifteen seconds. Guessing wrong is a wrong number in a ledger that nobody
 * notices for a month.
 *
 * The one exception is stated where it happens, and it is not a guess: an
 * expense whose amount arrives negative is read as positive, because Orbit
 * already carries direction in the action type rather than in the sign, and
 * `-45` for an expense is unambiguous.
 *
 * ## This is not the last gate
 *
 * Whatever comes out of here is still only a proposal. It is shown to the
 * person, it is confirmed by the person, and then it is executed by Orbit's own
 * existing Money or Notes code — which applies its own sanitisers, its own
 * limits and its own invariants, exactly as it does when the same action is
 * typed by hand. This validator narrows the input; it does not replace anything
 * downstream.
 */

/** Accepted, or rejected with every reason at once. */
sealed interface AiValidationResult {
    data class Accepted(val action: AiAction) : AiValidationResult

    /** Never empty. Ordered as the checks run, which reads most-important-first. */
    data class Rejected(val reasons: List<String>) : AiValidationResult
}

object AiValidator {

    // ---------------------------------------------------------------- limits

    /** A transaction description. Long enough for a real one, short enough to be a line. */
    const val MaxDescriptionChars: Int = 120

    /** Category, account and channel names, which are labels rather than prose. */
    const val MaxNameChars: Int = 40

    /** An event title. Matches the scale Notes already uses for one. */
    const val MaxTitleChars: Int = 60

    const val MaxLocationChars: Int = 80

    /**
     * A note body — the one field that is legitimately prose.
     *
     * Bounded by what structured mode can physically emit: `RambleGuard` stops
     * a structured generation at [AiLimits.StructuredMaxChars], so a larger
     * limit here would be a number no proposal could ever reach, which is worse
     * than no limit at all because it reads as if it had been considered.
     */
    const val MaxNoteChars: Int = 600

    /**
     * RM 10,000,000.00 in cents.
     *
     * Not a claim about what anyone earns. It is the line past which a number is
     * far more likely to be the model having dropped a decimal point than a real
     * transaction, and the cost of being wrong in that direction is a ledger
     * with a fictional ten-million-ringgit entry in it.
     */
    const val MaxAmountCents: Long = 1_000_000_000L

    /** Five years either side of today. Beyond that, the model misread a year. */
    const val MaxDateDriftDays: Long = 366L * 5

    /**
     * Items in a bring list.
     *
     * Twenty is more than any real shopping list said out loud in one sentence,
     * and far fewer than a model that has started listing every food it knows.
     * The cap is the difference between a rejection and a note with four
     * hundred lines in it.
     */
    const val MaxListItems: Int = 20

    /** One item on a list. A thing to buy, not a paragraph about it. */
    const val MaxItemChars: Int = 60

    /**
     * One thousand kilograms, in grams.
     *
     * Nobody lifts this. It is the line past which a number is a misread unit
     * rather than a training log — "60" meaning pounds, or a decimal point that
     * went missing.
     */
    const val MaxWeightGrams: Long = 1_000_000L

    /** Reps and sets. Both are small integers or the sentence was misread. */
    const val MaxReps: Int = 1_000
    const val MaxSets: Int = 100

    /**
     * Entries in an explicit set list.
     *
     * Nobody describes more than this many individual sets in one sentence, and
     * a model producing thirty of them has started generating rather than
     * reading. The same reasoning as [MaxListItems], and the same consequence: a
     * rejection rather than a workout with a page of invented sets in it.
     */
    const val MaxSetListEntries: Int = 20

    /**
     * The most of one food a proposal may carry.
     *
     * Ten thousand of whatever the unit is. Past that the number is a misread
     * decimal point — "1000g" for "100g", a quantity that landed in the
     * calories slot — and the honest answer is to refuse rather than to log ten
     * kilograms of rice.
     */
    const val MaxFoodQuantity: Double = 10_000.0

    // ------------------------------------------------------------ field names

    private const val FieldAction = "action"
    private const val FieldAmount = "amount"
    private const val FieldDescription = "description"
    private const val FieldCategory = "category"
    private const val FieldDate = "date"
    private const val FieldAccount = "account"
    private const val FieldBody = "body"
    private const val FieldChannel = "channel"
    private const val FieldTitle = "title"
    private const val FieldTopic = "topic"
    private const val FieldTime = "time"
    private const val FieldLocation = "location"
    private const val FieldItems = "items"
    private const val FieldExercise = "exercise"
    private const val FieldWeightKg = "weight_kg"
    private const val FieldReps = "reps"
    private const val FieldSets = "sets"
    private const val FieldSetList = "set_list"
    private const val FieldFood = "food"
    private const val FieldQuantity = "quantity"
    private const val FieldUnit = "unit"
    private const val FieldMeal = "meal"
    private const val FieldMetric = "metric"
    private const val FieldPeriod = "period"
    private const val FieldText = "text"

    /**
     * Which fields each action may carry.
     *
     * An allow-list rather than a deny-list, and unknown fields are a rejection
     * rather than something to ignore. A model that has added `"confidence"` or
     * `"reasoning"` or `"sql"` has stopped following the schema, and the part
     * that *did* follow it is no more trustworthy than the part that did not.
     */
    private val allowedFields: Map<AiActionType, Set<String>> = mapOf(
        AiActionType.AddExpense to
            setOf(FieldAction, FieldAmount, FieldDescription, FieldCategory, FieldDate, FieldAccount),
        AiActionType.AddIncome to
            setOf(FieldAction, FieldAmount, FieldDescription, FieldCategory, FieldDate, FieldAccount),
        AiActionType.AddNote to
            setOf(FieldAction, FieldBody, FieldChannel),
        AiActionType.AddEvent to
            setOf(FieldAction, FieldTitle, FieldDate, FieldTime, FieldLocation),
        AiActionType.AddBringList to
            setOf(FieldAction, FieldTitle, FieldItems),
        AiActionType.AddChecklist to
            setOf(FieldAction, FieldTitle, FieldItems),
        AiActionType.SuggestItems to
            setOf(FieldAction, FieldTopic, FieldItems),
        AiActionType.AddWorkoutSet to
            setOf(
                FieldAction, FieldExercise, FieldWeightKg,
                FieldReps, FieldSets, FieldDate, FieldSetList,
            ),
        AiActionType.AddFoodLog to
            setOf(FieldAction, FieldFood, FieldQuantity, FieldUnit, FieldMeal, FieldDate),
        AiActionType.QueryMoney to
            setOf(FieldAction, FieldMetric, FieldCategory, FieldAccount, FieldPeriod),
        AiActionType.QueryNotes to
            setOf(FieldAction, FieldMetric, FieldText, FieldPeriod, FieldChannel),
        AiActionType.QueryGym to
            setOf(FieldAction, FieldMetric, FieldExercise, FieldPeriod),
        AiActionType.QueryNutrition to
            setOf(FieldAction, FieldMetric, FieldMeal, FieldPeriod),
        AiActionType.None to
            setOf(FieldAction),
    )

    // ------------------------------------------------------------------ entry

    /**
     * Validates one parsed object against [today].
     *
     * [today] is passed in rather than read from the clock so that date rules
     * are testable and so that a generation started before midnight is judged
     * against the day its prompt was built for.
     */
    fun validate(json: JsonValue.Obj, today: LocalDate): AiValidationResult {
        val fields = json.fields

        val actionValue = fields[FieldAction]
            ?: return reject("no \"action\" field — every proposal must say what it is")
        val actionName = (actionValue as? JsonValue.Str)?.value
            ?: return reject("\"action\" must be a string")

        val type = AiActionType.fromWire(actionName)
            ?: return reject(
                "\"$actionName\" is not an action Orbit knows; " +
                    "allowed: ${AiActionType.allWireNames.joinToString(", ")}",
            )

        val permitted = allowedFields.getValue(type)
        val unknown = fields.keys.filterNot { it in permitted }.sorted()
        if (unknown.isNotEmpty()) {
            return reject("unexpected field(s) for $actionName: ${unknown.joinToString(", ")}")
        }

        return when (type) {
            AiActionType.AddExpense -> money(fields, today, income = false)
            AiActionType.AddIncome -> money(fields, today, income = true)
            AiActionType.AddNote -> note(fields)
            AiActionType.AddEvent -> event(fields, today)
            AiActionType.AddBringList -> bringList(fields)
            AiActionType.AddChecklist -> checklist(fields)
            AiActionType.SuggestItems -> suggestions(fields)
            AiActionType.AddWorkoutSet -> workoutSet(fields, today)
            AiActionType.AddFoodLog -> foodLog(fields, today)
            AiActionType.QueryMoney -> queryMoney(fields)
            AiActionType.QueryNotes -> queryNotes(fields)
            AiActionType.QueryGym -> queryGym(fields)
            AiActionType.QueryNutrition -> queryNutrition(fields)
            AiActionType.None -> AiValidationResult.Accepted(AiAction.None)
        }
    }

    // ------------------------------------------------------------- per action

    private fun money(
        fields: Map<String, JsonValue>,
        today: LocalDate,
        income: Boolean,
    ): AiValidationResult {
        val reasons = mutableListOf<String>()

        val rawAmount = fields[FieldAmount]
        val cents = when {
            rawAmount == null -> { reasons += "no \"amount\""; null }
            else -> readAmountCents(rawAmount).also { if (it == null) reasons += amountComplaint(rawAmount) }
        }

        val signedCents = cents?.let {
            when {
                it == 0L -> { reasons += "an amount of zero is not a transaction"; null }
                it < 0L && income -> {
                    reasons += "income cannot be negative — if money went out, the action is add_expense"
                    null
                }
                // An expense stated as negative is unambiguous: Orbit carries
                // direction in the type, not the sign. See the file header.
                it < 0L -> -it
                else -> it
            }
        }

        if (signedCents != null && signedCents > MaxAmountCents) {
            reasons += "the amount is larger than Orbit will accept from a suggestion"
        }

        val description = requiredLine(fields, FieldDescription, MaxDescriptionChars, reasons)
        val category = optionalLine(fields, FieldCategory, MaxNameChars, reasons)
        val account = optionalLine(fields, FieldAccount, MaxNameChars, reasons)
        val date = optionalDate(fields, FieldDate, today, reasons)

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)

        val amount = requireNotNull(signedCents)
        val what = requireNotNull(description)
        return AiValidationResult.Accepted(
            if (income) {
                AiAction.AddIncome(amount, what, category, date, account)
            } else {
                AiAction.AddExpense(amount, what, category, date, account)
            },
        )
    }

    private fun note(fields: Map<String, JsonValue>): AiValidationResult {
        val reasons = mutableListOf<String>()
        val body = requiredText(fields, FieldBody, MaxNoteChars, reasons)
        val channel = optionalLine(fields, FieldChannel, MaxNameChars, reasons)
        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(AiAction.AddNote(requireNotNull(body), channel))
    }

    private fun event(fields: Map<String, JsonValue>, today: LocalDate): AiValidationResult {
        val reasons = mutableListOf<String>()
        val title = requiredLine(fields, FieldTitle, MaxTitleChars, reasons)

        // The one required date in the vocabulary. An event with no day is not
        // an event, it is a note, and the model should have said so. An explicit
        // `"date": null` counts as missing rather than as an empty optional,
        // which is why this cannot just delegate to the optional reader.
        val before = reasons.size
        val date = optionalDate(fields, FieldDate, today, reasons)
        if (date == null && reasons.size == before) {
            reasons += "no \"date\" — an event needs a day"
        }

        val minute = optionalTime(fields, FieldTime, reasons)
        val location = optionalLine(fields, FieldLocation, MaxLocationChars, reasons)

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(
            AiAction.AddEvent(requireNotNull(title), requireNotNull(date), minute, location),
        )
    }

    private fun bringList(fields: Map<String, JsonValue>): AiValidationResult {
        val reasons = mutableListOf<String>()
        val title = requiredLine(fields, FieldTitle, MaxTitleChars, reasons)

        val items = readItemsField(fields, reasons)

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(
            AiAction.AddBringList(requireNotNull(title), requireNotNull(items)),
        )
    }

    /**
     * A checklist. Same items rule as a bring list; the title is optional.
     *
     * The item validation is shared deliberately — "at least one entry, each a
     * single non-empty line under the cap" is the same claim for both, and two
     * copies of it would eventually disagree about an edge case.
     */
    private fun checklist(fields: Map<String, JsonValue>): AiValidationResult {
        val reasons = mutableListOf<String>()
        val title = optionalLine(fields, FieldTitle, MaxTitleChars, reasons)
        val items = readItemsField(fields, reasons)

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(
            AiAction.AddChecklist(title, requireNotNull(items)),
        )
    }

    /**
     * Suggestions: things Orbit thought of.
     *
     * Validated exactly as strictly as content the person dictated — a bad
     * suggestion is still bad data — and then kept apart from it everywhere
     * downstream, which is the job of the action name rather than of this
     * function.
     */
    private fun suggestions(fields: Map<String, JsonValue>): AiValidationResult {
        val reasons = mutableListOf<String>()
        val topic = optionalLine(fields, FieldTopic, MaxNameChars, reasons)
        val items = readItemsField(fields, reasons)

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(
            AiAction.SuggestItems(topic, requireNotNull(items)),
        )
    }

    /** The `items` array, shared by both list actions. */
    private fun readItemsField(
        fields: Map<String, JsonValue>,
        reasons: MutableList<String>,
    ): List<String>? {
        val raw = fields[FieldItems]
        return when {
            raw == null -> { reasons += "no \"items\" — a list with nothing on it is not a list"; null }
            raw !is JsonValue.Arr -> { reasons += "\"items\" must be an array of strings"; null }
            raw.items.isEmpty() -> { reasons += "\"items\" is empty"; null }
            raw.items.size > MaxListItems -> {
                reasons += "\"items\" has ${raw.items.size} entries; the limit is $MaxListItems"
                null
            }
            else -> readItems(raw.items, reasons)
        }
    }

    /**
     * Every entry, checked individually and reported by position.
     *
     * "item 3 is empty" is something a person can look at the output and
     * confirm; "the list is invalid" is not.
     */
    private fun readItems(raw: List<JsonValue>, reasons: MutableList<String>): List<String>? {
        val out = mutableListOf<String>()
        for ((index, value) in raw.withIndex()) {
            val position = index + 1
            val text = (value as? JsonValue.Str)?.value
            if (text == null) {
                reasons += "item $position is not a string"
                continue
            }
            val trimmed = text.trim()
            when {
                trimmed.isEmpty() -> reasons += "item $position is empty"
                trimmed.length > MaxItemChars ->
                    reasons += "item $position is ${trimmed.length} characters; the limit is $MaxItemChars"
                trimmed.any { it == '\n' || it == '\r' || it.isControlCharacter() } ->
                    reasons += "item $position must be a single line"
                else -> out += trimmed
            }
        }
        return if (reasons.isEmpty()) out else null
    }

    private fun workoutSet(
        fields: Map<String, JsonValue>,
        today: LocalDate,
    ): AiValidationResult {
        val reasons = mutableListOf<String>()
        val exercise = requiredLine(fields, FieldExercise, MaxNameChars, reasons)
        val date = optionalDate(fields, FieldDate, today, reasons)

        /*
         * Two shapes, and exactly one of them per proposal.
         *
         * The uniform shape — sets × reps at a weight — covers almost every
         * sentence anybody says. The list shape exists for the sentences that
         * name different sets, and the two are mutually exclusive on purpose: a
         * proposal carrying both is a model that followed neither, and guessing
         * which half to believe is how a workout gets logged wrong.
         */
        val rawList = fields[FieldSetList]
        if (rawList != null && rawList !is JsonValue.Null) {
            for (field in listOf(FieldWeightKg, FieldReps, FieldSets)) {
                if (fields[field] != null && fields[field] !is JsonValue.Null) {
                    reasons += "\"$FieldSetList\" and \"$field\" cannot both be given — " +
                        "one describes the sets individually, the other describes them as a block"
                }
            }
            val setList = readSetList(rawList, reasons)
            if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
            return AiValidationResult.Accepted(
                AiAction.AddWorkoutSet(
                    exercise = requireNotNull(exercise),
                    date = date,
                    setList = requireNotNull(setList),
                ),
            )
        }

        val weightGrams = optionalWeightGrams(fields, reasons)
        val reps = optionalCount(fields, FieldReps, MaxReps, reasons)
        val sets = optionalCount(fields, FieldSets, MaxSets, reasons)

        // An exercise with no numbers at all is a sentence the model did not
        // actually read — "I went to the gym" is not a set.
        if (weightGrams == null && reps == null && sets == null && reasons.isEmpty()) {
            reasons += "no weight, reps or sets — there is nothing here to log"
        }

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(
            AiAction.AddWorkoutSet(requireNotNull(exercise), weightGrams, reps, sets, date),
        )
    }

    /**
     * Reads `"set_list"`.
     *
     * Each entry must be an object and must record something; an empty one is
     * not a set, it is a model filling an array it was shown. Nothing here is
     * repaired — a list with one unreadable entry is rejected whole, because
     * silently dropping the third set of three is the failure that looks like
     * success.
     */
    private fun readSetList(
        value: JsonValue,
        reasons: MutableList<String>,
    ): List<AiWorkoutSet>? {
        val array = value as? JsonValue.Arr ?: run {
            reasons += "\"$FieldSetList\" must be a list of sets"
            return null
        }
        if (array.items.isEmpty()) {
            reasons += "\"$FieldSetList\" is empty — there is nothing here to log"
            return null
        }
        if (array.items.size > MaxSetListEntries) {
            reasons += "\"$FieldSetList\" has ${array.items.size} sets, " +
                "which is more than Orbit will accept from a suggestion"
            return null
        }

        val out = mutableListOf<AiWorkoutSet>()
        array.items.forEachIndexed { index, item ->
            val obj = item as? JsonValue.Obj ?: run {
                reasons += "set ${index + 1} in \"$FieldSetList\" is not an object"
                return@forEachIndexed
            }
            val unknown = obj.fields.keys.filterNot { it == FieldWeightKg || it == FieldReps }
            if (unknown.isNotEmpty()) {
                reasons += "set ${index + 1} has unexpected field(s): ${unknown.sorted().joinToString(", ")}"
                return@forEachIndexed
            }
            val perSetReasons = mutableListOf<String>()
            val weightGrams = optionalWeightGrams(obj.fields, perSetReasons)
            val reps = optionalCount(obj.fields, FieldReps, MaxReps, perSetReasons)
            if (perSetReasons.isNotEmpty()) {
                perSetReasons.forEach { reasons += "set ${index + 1}: $it" }
                return@forEachIndexed
            }
            val set = AiWorkoutSet(weightGrams, reps)
            if (!set.hasAnything) {
                reasons += "set ${index + 1} records no weight and no reps"
                return@forEachIndexed
            }
            out += set
        }
        return if (reasons.isEmpty()) out else null
    }

    /**
     * Something eaten.
     *
     * The validator's job here is narrower than anywhere else in this file,
     * because the dangerous fields do not exist: there is no calorie or macro
     * field on [AiAction.AddFoodLog], so there is nothing to range-check and
     * nothing to refuse. What is checked is that a food was named, that any
     * quantity is a usable positive number, and that the words for the unit and
     * the meal are short enough to be words.
     *
     * The unit and the meal are **not** resolved here. "biji" is not a
     * `PortionUnit` and "sarapan" is not a `MealType`, and turning them into one
     * needs the food in hand — a per-serving food has different legal units from
     * a per-100g one. That resolution belongs to Nutrition, which owns both
     * tables; this layer only establishes that the model said something.
     */
    private fun foodLog(
        fields: Map<String, JsonValue>,
        today: LocalDate,
    ): AiValidationResult {
        val reasons = mutableListOf<String>()

        val food = requiredLine(fields, FieldFood, MaxNameChars, reasons)
        val quantity = optionalQuantity(fields, reasons)
        val unit = optionalLine(fields, FieldUnit, MaxNameChars, reasons)
        val meal = optionalLine(fields, FieldMeal, MaxNameChars, reasons)
        val date = optionalDate(fields, FieldDate, today, reasons)

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(
            AiAction.AddFoodLog(requireNotNull(food), quantity, unit, meal, date),
        )
    }

    /**
     * `"quantity"` as a positive, finite `Double`.
     *
     * A fraction is legitimate — half a bowl is a real portion — so this does
     * not round to an integer. Zero is not: nobody ate none of something, and a
     * zero that reached the diary would be an entry contributing nothing while
     * looking like a meal.
     */
    private fun optionalQuantity(
        fields: Map<String, JsonValue>,
        reasons: MutableList<String>,
    ): Double? {
        val raw = fields[FieldQuantity] ?: return null
        if (raw is JsonValue.Null) return null

        val value = when (raw) {
            is JsonValue.Num -> raw.value
            is JsonValue.Str -> raw.value.trim().replace(",", ".").toDoubleOrNull()
            else -> null
        }
        if (value == null || value.isNaN() || value.isInfinite()) {
            reasons += "\"$FieldQuantity\" is not a number Orbit can read"
            return null
        }
        if (value <= 0.0) {
            reasons += "\"$FieldQuantity\" must be greater than zero"
            return null
        }
        if (value > MaxFoodQuantity) {
            reasons += "\"$FieldQuantity\" is larger than Orbit will accept from a suggestion"
            return null
        }
        return value
    }

    /**
     * `"weight_kg"` in kilograms, kept in grams.
     *
     * Rounded to the gram rather than rejected for precision, because 62.5 and
     * 62.50 are the same weight and a model will write either.
     */
    private fun optionalWeightGrams(
        fields: Map<String, JsonValue>,
        reasons: MutableList<String>,
    ): Long? {
        val raw = fields[FieldWeightKg] ?: return null
        if (raw is JsonValue.Null) return null

        val kilos = when (raw) {
            is JsonValue.Num -> raw.value
            is JsonValue.Str -> raw.value.trim().removeSuffix("kg").trim().toDoubleOrNull()
            else -> null
        }
        if (kilos == null || kilos.isNaN() || kilos.isInfinite()) {
            reasons += "\"$FieldWeightKg\" is not a number Orbit can read"
            return null
        }
        if (kilos <= 0.0) {
            reasons += "\"$FieldWeightKg\" must be greater than zero"
            return null
        }

        val grams = Math.round(kilos * 1000.0)
        if (grams > MaxWeightGrams) {
            reasons += "\"$FieldWeightKg\" of $kilos is more than Orbit will accept from a suggestion"
            return null
        }
        return grams
    }

    /** A small positive whole number, or absent. */
    private fun optionalCount(
        fields: Map<String, JsonValue>,
        name: String,
        max: Int,
        reasons: MutableList<String>,
    ): Int? {
        val raw = fields[name] ?: return null
        if (raw is JsonValue.Null) return null

        val value = when (raw) {
            is JsonValue.Num -> raw.value
            is JsonValue.Str -> raw.value.trim().toDoubleOrNull()
            else -> null
        }
        if (value == null || value.isNaN() || value.isInfinite()) {
            reasons += "\"$name\" must be a whole number"
            return null
        }
        // A fractional count is the model having misread the sentence, not a
        // rounding question: there is no such thing as 8.5 reps.
        if (value != Math.floor(value)) {
            reasons += "\"$name\" of $value is not a whole number"
            return null
        }
        val whole = value.toLong()
        if (whole < 1L || whole > max) {
            reasons += "\"$name\" of $whole is outside 1 to $max"
            return null
        }
        return whole.toInt()
    }

    // -------------------------------------------------------------- readers

    /**
     * Reads an amount from either a number or a string.
     *
     * Both, because models are inconsistent about it in a way no prompt fully
     * fixes — the same model will answer `45` and `"RM 45.00"` to the same
     * question on different days. Neither is malformed; both mean 4500 cents.
     *
     * A *number* is rounded through `Math.round(value * 100)` rather than
     * truncated, because IEEE doubles cannot hold 45.10 exactly and truncation
     * turns it into 4509 cents. A *string* is read with a deliberately narrow
     * grammar: an optional sign, digits, commas as thousands separators, and at
     * most one decimal point. A currency symbol or a stray space is stripped;
     * anything else makes it unreadable, which is the honest answer for
     * "about fifty".
     */
    fun readAmountCents(value: JsonValue): Long? = when (value) {
        is JsonValue.Num -> {
            val d = value.value
            if (d.isNaN() || d.isInfinite() || kotlin.math.abs(d) > 1e13) null
            else Math.round(d * 100)
        }
        is JsonValue.Str -> readAmountCentsFromText(value.value)
        else -> null
    }

    private fun readAmountCentsFromText(text: String): Long? {
        val cleaned = text.trim()
            .removePrefix("RM").removePrefix("rm").removePrefix("MYR").removePrefix("$")
            .trim()
            .replace(",", "")
        if (cleaned.isEmpty()) return null

        // An explicit grammar. `toDoubleOrNull` would happily accept "1e9",
        // "Infinity" and hexadecimal floats, none of which anyone typed.
        if (!Regex("^[+-]?\\d+(\\.\\d{1,4})?$").matches(cleaned)) return null

        val negative = cleaned.startsWith("-")
        val digits = cleaned.removePrefix("+").removePrefix("-")
        val whole = digits.substringBefore('.')
        val fraction = digits.substringAfter('.', "")

        // 14 digits is already a hundred times Orbit's ceiling; anything longer
        // would overflow the multiply below before the limit check could see it.
        if (whole.length > 14) return null
        val wholeValue = whole.toLongOrNull() ?: return null

        // Two decimals is the normal case. Three or four is a model being
        // over-precise about cents, and rounding is right rather than a guess:
        // 45.499 and 45.50 are the same transaction.
        var cents = when {
            fraction.isEmpty() -> 0L
            fraction.length <= 2 -> fraction.padEnd(2, '0').toLong()
            else -> Math.round(("0.$fraction").toDouble() * 100)
        }
        var units = wholeValue
        if (cents >= 100L) { units += cents / 100L; cents %= 100L }

        val total = units * 100L + cents
        return if (negative) -total else total
    }

    private fun amountComplaint(value: JsonValue): String = when (value) {
        is JsonValue.Str -> "\"amount\" of \"${value.value.take(30)}\" is not a number Orbit can read"
        is JsonValue.Num -> "\"amount\" is not a usable number"
        else -> "\"amount\" must be a number"
    }

    /**
     * A single-line string that must be present.
     *
     * Over-length is a rejection rather than a truncation. Truncating changes
     * what the person said and then stores the changed version, which is the
     * kind of silent edit that is discovered months later.
     */
    // ------------------------------------------------------------- queries
    //
    // Every one of these is the same shape: a metric from a closed list, plus
    // optional words Orbit resolves later against real rows. Nothing numeric
    // comes in through a query, which is why none of them calls `readAmountCents`
    // or any other number reader — there is no figure for a model to supply.

    /**
     * The metric, which is the one field a query cannot do without.
     *
     * An unknown word is rejected rather than defaulted. "berapa aku spend"
     * with a metric Orbit does not have is a question it cannot answer, and
     * answering a different question is worse than saying so.
     */
    private fun <T> metric(
        fields: Map<String, JsonValue>,
        reasons: MutableList<String>,
        allowed: List<String>,
        read: (String) -> T?,
    ): T? {
        val raw = fields[FieldMetric]
        if (raw == null) {
            reasons += "no \"$FieldMetric\" — a query must say what it is asking for"
            return null
        }
        val text = (raw as? JsonValue.Str)?.value
        if (text == null) {
            reasons += "\"$FieldMetric\" must be a string"
            return null
        }
        val read = read(text.trim().lowercase())
        if (read == null) {
            reasons += "\"$text\" is not a metric Orbit can compute; " +
                "allowed: ${allowed.joinToString(", ")}"
        }
        return read
    }

    /** The period label, if the sentence carried one. Never a date the model computed. */
    private fun period(
        fields: Map<String, JsonValue>,
        reasons: MutableList<String>,
    ): AiQueryPeriod? {
        val raw = fields[FieldPeriod] ?: return null
        if (raw is JsonValue.Null) return null
        val text = (raw as? JsonValue.Str)?.value
        if (text == null) {
            reasons += "\"$FieldPeriod\" must be a string or absent"
            return null
        }
        if (text.isBlank()) return null
        val read = AiQueryPeriod.fromWire(text.trim().lowercase())
        if (read == null) {
            reasons += "\"$text\" is not a period Orbit knows; " +
                "allowed: ${AiQueryPeriod.allWireNames.joinToString(", ")}"
        }
        return read
    }

    private fun queryMoney(fields: Map<String, JsonValue>): AiValidationResult {
        val reasons = mutableListOf<String>()
        val metric = metric(fields, reasons, AiMoneyMetric.allWireNames, AiMoneyMetric::fromWire)
        val category = optionalLine(fields, FieldCategory, MaxNameChars, reasons)
        val account = optionalLine(fields, FieldAccount, MaxNameChars, reasons)
        val period = period(fields, reasons)

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(
            AiAction.QueryMoney(requireNotNull(metric), category, account, period),
        )
    }

    private fun queryNotes(fields: Map<String, JsonValue>): AiValidationResult {
        val reasons = mutableListOf<String>()
        val metric = metric(fields, reasons, AiNotesMetric.allWireNames, AiNotesMetric::fromWire)
        val text = optionalLine(fields, FieldText, MaxItemChars, reasons)
        val period = period(fields, reasons)
        val channel = optionalLine(fields, FieldChannel, MaxNameChars, reasons)

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(
            AiAction.QueryNotes(requireNotNull(metric), text, period, channel),
        )
    }

    private fun queryGym(fields: Map<String, JsonValue>): AiValidationResult {
        val reasons = mutableListOf<String>()
        val metric = metric(fields, reasons, AiGymMetric.allWireNames, AiGymMetric::fromWire)
        val exercise = optionalLine(fields, FieldExercise, MaxNameChars, reasons)
        val period = period(fields, reasons)

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(
            AiAction.QueryGym(requireNotNull(metric), exercise, period),
        )
    }

    private fun queryNutrition(fields: Map<String, JsonValue>): AiValidationResult {
        val reasons = mutableListOf<String>()
        val metric =
            metric(fields, reasons, AiNutritionMetric.allWireNames, AiNutritionMetric::fromWire)
        val meal = optionalLine(fields, FieldMeal, MaxNameChars, reasons)
        val period = period(fields, reasons)

        if (reasons.isNotEmpty()) return AiValidationResult.Rejected(reasons)
        return AiValidationResult.Accepted(
            AiAction.QueryNutrition(requireNotNull(metric), meal, period),
        )
    }

    private fun requiredLine(
        fields: Map<String, JsonValue>,
        name: String,
        max: Int,
        reasons: MutableList<String>,
    ): String? {
        val raw = fields[name]
        if (raw == null) { reasons += "no \"$name\""; return null }
        val text = (raw as? JsonValue.Str)?.value
        if (text == null) { reasons += "\"$name\" must be a string"; return null }
        return checkLine(text, name, max, reasons)
    }

    private fun optionalLine(
        fields: Map<String, JsonValue>,
        name: String,
        max: Int,
        reasons: MutableList<String>,
    ): String? {
        val raw = fields[name] ?: return null
        if (raw is JsonValue.Null) return null
        val text = (raw as? JsonValue.Str)?.value
        if (text == null) { reasons += "\"$name\" must be a string or absent"; return null }
        if (text.isBlank()) return null
        return checkLine(text, name, max, reasons)
    }

    private fun checkLine(
        text: String,
        name: String,
        max: Int,
        reasons: MutableList<String>,
    ): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) { reasons += "\"$name\" is empty"; return null }
        if (trimmed.length > max) {
            reasons += "\"$name\" is ${trimmed.length} characters; the limit is $max"
            return null
        }
        // A single-line field with a newline in it means the model put prose
        // where a label goes.
        if (trimmed.any { it == '\n' || it == '\r' }) {
            reasons += "\"$name\" must be a single line"
            return null
        }
        if (trimmed.any { it.isControlCharacter() }) {
            reasons += "\"$name\" contains control characters"
            return null
        }
        return trimmed
    }

    /** Multi-line text, where newlines and tabs are the only control characters allowed. */
    private fun requiredText(
        fields: Map<String, JsonValue>,
        name: String,
        max: Int,
        reasons: MutableList<String>,
    ): String? {
        val raw = fields[name]
        if (raw == null) { reasons += "no \"$name\""; return null }
        val text = (raw as? JsonValue.Str)?.value
        if (text == null) { reasons += "\"$name\" must be a string"; return null }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) { reasons += "\"$name\" is empty"; return null }
        if (trimmed.length > max) {
            reasons += "\"$name\" is ${trimmed.length} characters; the limit is $max"
            return null
        }
        if (trimmed.any { it.isControlCharacter() && it != '\n' && it != '\t' }) {
            reasons += "\"$name\" contains control characters"
            return null
        }
        return trimmed
    }

    /**
     * An ISO date, and only an ISO date.
     *
     * `2026-09-28`. Not "tomorrow", not "next tuesday", not `28/09/2026`. The
     * system prompt is given today's date and told to do the arithmetic itself,
     * so a relative date arriving here means the model ignored that instruction
     * — and a validator that resolved it would be doing date arithmetic on
     * behalf of a model that has already demonstrated it is not following the
     * schema.
     */
    private fun optionalDate(
        fields: Map<String, JsonValue>,
        name: String,
        today: LocalDate,
        reasons: MutableList<String>,
    ): LocalDate? {
        val raw = fields[name] ?: return null
        if (raw is JsonValue.Null) return null
        val text = (raw as? JsonValue.Str)?.value?.trim()
        if (text.isNullOrEmpty()) { reasons += "\"$name\" must be a date like 2026-09-28"; return null }

        val parsed = try {
            LocalDate.parse(text)
        } catch (e: DateTimeParseException) {
            reasons += "\"$name\" of \"${text.take(24)}\" is not a date like 2026-09-28"
            return null
        }

        val drift = kotlin.math.abs(parsed.toEpochDay() - today.toEpochDay())
        if (drift > MaxDateDriftDays) {
            reasons += "\"$name\" of $parsed is more than five years from today"
            return null
        }
        return parsed
    }

    /** `HH:MM`, 24-hour, as minutes past local midnight. */
    private fun optionalTime(
        fields: Map<String, JsonValue>,
        name: String,
        reasons: MutableList<String>,
    ): Int? {
        val raw = fields[name] ?: return null
        if (raw is JsonValue.Null) return null
        val text = (raw as? JsonValue.Str)?.value?.trim()
        if (text.isNullOrEmpty()) return null

        val match = Regex("^(\\d{1,2}):(\\d{2})$").find(text)
        if (match == null) {
            reasons += "\"$name\" of \"${text.take(16)}\" is not a time like 14:30"
            return null
        }
        val hour = match.groupValues[1].toInt()
        val minute = match.groupValues[2].toInt()
        if (hour > 23 || minute > 59) {
            reasons += "\"$name\" of \"$text\" is not a real time"
            return null
        }
        return hour * 60 + minute
    }

    private fun reject(reason: String) = AiValidationResult.Rejected(listOf(reason))
}

/**
 * Control characters, excluding nothing.
 *
 * Callers decide which ones they tolerate. Defined here rather than using
 * `Char.isISOControl()` so the rule is visible: anything below space, plus the
 * delete character.
 */
private fun Char.isControlCharacter(): Boolean = this < ' ' || this == '\u007F'
