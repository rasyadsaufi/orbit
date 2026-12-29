package com.squid.orbit.feature.money.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.money.data.TxnType
import java.time.LocalDate

/**
 * A transaction Orbit read out of a sentence, as something a person can edit.
 *
 * ## Why the amount is a string
 *
 * Because this is what is on screen, and what is on screen is a text field. A
 * draft holding `amountCents: Long` would have to decide what "12." means while
 * somebody is still typing, and it would have to re-render their keystrokes
 * through a formatter — which is how an editor starts fighting the person using
 * it. The editor screen has held the amount as text since Phase 2 of Money for
 * exactly this reason, and this matches it.
 *
 * [amountCents] parses it with `parseAmountToCents`, the same function the manual
 * form uses, so "RM 12.50", "12.5" and "12,50" mean the same here as there.
 *
 * ## Why the reading is kept beside the values
 *
 * [reading] holds what the *model* said and how Orbit resolved it. The values
 * above it hold what will actually be saved. Keeping both is what lets the
 * preview say "suggested category: Fuel" rather than presenting a guess as a
 * fact — and it is what lets it say "no account called Maybank" instead of
 * silently posting to Cash.
 *
 * A person's edit updates the value and leaves the reading alone: the reading is
 * a record of what was interpreted, not a live description of the form.
 *
 * ## It is inert
 *
 * No repository, no DAO, no `Context`, no clock. Turning one of these into a row
 * is [MoneyAiBridge]'s job, and saving that row is the caller's.
 */
@Immutable
data class MoneyAiDraft(
    /** Only ever EXPENSE or INCOME. See [MoneyAiBridge] for why. */
    val type: TxnType,
    val amountText: String,
    val description: String,
    val accountId: Long?,
    val categoryId: Long?,
    val date: LocalDate,
    val reading: MoneyAiReading,
) {
    /** The amount, in cents, or null while the text is not a number. */
    val amountCents: Long? get() = parseAmountToCents(amountText)

    /** Whether the amount is within what Orbit accepts from a suggestion. */
    val amountInRange: Boolean
        get() = amountCents?.let { it in 1L..MoneyAiLimits.MaxAmountCents } == true

    /**
     * Whether Save may be pressed.
     *
     * [txnIsSaveable] is the manual form's own rule, called rather than copied,
     * plus the ceiling that only applies to this surface: a person typing nine
     * digits into the manual form is doing something deliberate, while a draft
     * that arrived with them is a model that lost the thread.
     */
    val canConfirm: Boolean
        get() = amountInRange && txnIsSaveable(
            type = type,
            amountCents = amountCents,
            accountId = accountId,
            categoryId = categoryId,
        )

    /**
     * What is stopping Save, in the order a person would fix it.
     *
     * Sentences rather than field names, because the preview shows them as they
     * are. Empty exactly when [canConfirm] is true.
     */
    fun problems(): List<String> = buildList {
        val cents = amountCents
        when {
            amountText.isBlank() -> add("Add the amount.")
            cents == null -> add("\"$amountText\" is not an amount Orbit can read.")
            cents == 0L -> add("An amount of zero is not a transaction.")
            cents < 0L -> add("Use a positive amount — Orbit takes the direction from the type.")
            cents > MoneyAiLimits.MaxAmountCents -> add("That amount is larger than Orbit will accept.")
        }
        if (accountId == null) add("Choose the account this came from.")
        if (categoryId == null) add("Choose a category.")
    }

    // --------------------------------------------------------------- editing

    fun withAmount(text: String): MoneyAiDraft = copy(amountText = text)

    fun withDescription(text: String): MoneyAiDraft = copy(description = text)

    fun withAccount(id: Long): MoneyAiDraft = copy(accountId = id)

    fun withCategory(id: Long): MoneyAiDraft = copy(categoryId = id)

    fun withDate(value: LocalDate): MoneyAiDraft = copy(date = value)

    /**
     * Switching between expense and income.
     *
     * The category is cleared, not kept: the two kinds draw from different
     * category pools, and a Salary row filed as an expense would be a category
     * the manual form cannot even offer. Nothing else is touched — switching
     * direction should not lose a typed amount.
     */
    fun withType(value: TxnType): MoneyAiDraft {
        if (value == type) return this
        if (value != TxnType.EXPENSE && value != TxnType.INCOME) return this
        return copy(type = value, categoryId = null)
    }
}

/**
 * What the model said, and what Orbit made of it.
 *
 * Separate from the values being saved so the preview can distinguish the two
 * (§ "suggestion versus fact"): a category Orbit *inferred* from the word
 * "minyak" reads as a suggestion, a category the person tapped reads as a
 * choice, and an account name that matched nothing reads as a problem.
 */
@Immutable
data class MoneyAiReading(
    /** The description the model produced, before any edit. */
    val description: String,
    val account: MoneyAiResolution,
    val category: MoneyAiResolution,
    /** Whether the sentence carried a date, or Orbit used today. */
    val dateWasSaid: Boolean,
    /**
     * Deterministic corrections `AiIntent.reconcile` made, verbatim.
     *
     * Shown because a model that wrote the wrong date and was overruled is
     * something a person should be able to see, not something to hide because
     * the outcome happened to be right.
     */
    val corrections: List<String> = emptyList(),
)

/** Bounds that apply to a suggested amount, not to a typed one. */
object MoneyAiLimits {
    /**
     * The most a proposal may carry: ten million, in cents.
     *
     * The same ceiling `AiValidator` applies, restated here because a person can
     * edit the field after validation and the rule has to hold on the way out
     * as well as on the way in.
     */
    const val MaxAmountCents: Long = 1_000_000_000L
}
