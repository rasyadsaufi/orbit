package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.ai.domain.AiAction
import com.squid.orbit.feature.money.data.Account
import com.squid.orbit.feature.money.data.Category
import com.squid.orbit.feature.money.data.Txn
import com.squid.orbit.feature.money.data.TxnType
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Turning a validated AI proposal into something Money already knows how to
 * save.
 *
 * ## Why this lives in Money and not in the AI feature
 *
 * Same reason `NotesAiBridge` lives in Notes: the direction of the dependency is
 * what makes the isolation rule real. `feature/ai` knows nothing about Money —
 * no repository, no entity, no DAO, not even that Money exists — and that stays
 * true. Money knows what an `AiAction` is, which is a pure data type with no
 * database in it, and Money decides what to do about one.
 *
 * ```
 * AiAction ──MoneyAiBridge──▶ MoneyAiDraft ──person edits──▶ MoneyAiSave
 *                                                                 │
 *                       MoneyRepository.addTransaction(txn) ◀──────┘
 *                       (the call the manual Save button makes)
 * ```
 *
 * The arrow is `money → ai/domain`, never `ai → money`. `aicheck.py` enforces
 * the first half; this file is the second.
 *
 * ## Nothing here calculates money
 *
 * No balance, no budget, no total, no cash flow. This file produces one [Txn]
 * with a positive `amountCents` and a `type`, and every figure anybody reads
 * afterwards is derived from the ledger by `MoneyCalc.kt` and `BudgetCalc.kt`
 * exactly as it is for a row entered by hand. There is no second accounting
 * path, so there is nothing for the two to disagree about.
 *
 * ## Three kinds the AI cannot produce, on purpose
 *
 * - **[TxnType.ADJUSTMENT]** — a balance correction is an accounting act, and
 *   "balance aku patut rm500" is a sentence, not a reconciliation. Corrections
 *   stay manual. [plan] cannot express one and [draftFrom] cannot build one.
 * - **[TxnType.TRANSFER]** — needs two accounts and has its own semantics
 *   (counted per account, zero across the app). A proposal has one account name
 *   at most, so a transfer would be half-resolved by construction. Deferred.
 * - **An account** — the model never creates one. An unmatched account name
 *   leaves the field empty for a person to fill.
 */

/**
 * A save Money is prepared to perform, once somebody confirms it.
 *
 * One variant, deliberately: `MoneyRepository.addTransaction(txn)`, which is the
 * same call `TransactionEditorScreen`'s Save button makes. Adding a second
 * variant would be adding a second way into the ledger.
 */
sealed interface MoneyAiSave {
    /** `MoneyRepository.addTransaction(txn)`. */
    data class AddTransaction(val txn: Txn) : MoneyAiSave
}

/** Why a validated proposal still cannot become a Money row. */
enum class MoneyAiRefusal {
    /** The action belongs to Notes or Gym — not this surface. */
    NotAMoneyAction,

    /** The model had nothing to propose. */
    Nothing,

    /** Something in the draft is still missing or out of range. */
    NotSaveableYet,
}

/** What the bridge made of a proposal. */
sealed interface MoneyAiPlan {
    data class Ready(val save: MoneyAiSave) : MoneyAiPlan
    data class Refused(val reason: MoneyAiRefusal) : MoneyAiPlan
}

object MoneyAiBridge {

    /**
     * Builds the editable draft for a validated proposal.
     *
     * Returns null for anything that is not a Money entry, so the caller can say
     * *what* came back instead of "that didn't work".
     *
     * [today] is passed in rather than read from a clock: the proposal was
     * validated against a particular day and the draft has to agree with it, and
     * a date rule nobody can pin down in a test is a date rule that will be
     * wrong once a year at midnight.
     *
     * @param corrections what `AiIntent.reconcile` overruled, carried through so
     *   the preview can show it.
     */
    fun draftFrom(
        action: AiAction,
        accounts: List<Account>,
        categories: List<Category>,
        today: LocalDate,
        corrections: List<String> = emptyList(),
    ): MoneyAiDraft? = when (action) {
        is AiAction.AddExpense -> draft(
            type = TxnType.EXPENSE,
            amountCents = action.amountCents,
            description = action.description,
            categoryName = action.category,
            accountName = action.account,
            date = action.date,
            accounts = accounts,
            categories = categories,
            today = today,
            corrections = corrections,
        )

        is AiAction.AddIncome -> draft(
            type = TxnType.INCOME,
            amountCents = action.amountCents,
            description = action.description,
            categoryName = action.category,
            accountName = action.account,
            date = action.date,
            accounts = accounts,
            categories = categories,
            today = today,
            corrections = corrections,
        )

        // Real, validated, and not Money's. Named rather than left to an `else`
        // so a ninth action is a compile error here instead of a silent null.
        is AiAction.AddNote,
        is AiAction.AddEvent,
        is AiAction.AddBringList,
        is AiAction.AddChecklist,
        is AiAction.SuggestItems,
        is AiAction.AddWorkoutSet,
        is AiAction.AddFoodLog,
        // A question has no draft by construction. It never reaches this
        // function — `AskIntent.Answer` routes it to the read-only engine —
        // and if it ever did, null is the right answer: there is nothing here
        // to confirm and nothing to save.
        is AiAction.QueryMoney,
        is AiAction.QueryNotes,
        is AiAction.QueryGym,
        is AiAction.QueryNutrition,
        AiAction.None,
        -> null
    }

    private fun draft(
        type: TxnType,
        amountCents: Long,
        description: String,
        categoryName: String?,
        accountName: String?,
        date: LocalDate?,
        accounts: List<Account>,
        categories: List<Category>,
        today: LocalDate,
        corrections: List<String>,
    ): MoneyAiDraft {
        val income = type == TxnType.INCOME
        val account = MoneyAiResolve.account(accountName, accounts)
        val category = MoneyAiResolve.category(categoryName, description, categories, income)

        return MoneyAiDraft(
            type = type,
            // Rendered with the account's own display precision where there is
            // one, so an entry into a 0-decimal wallet does not open showing
            // ".00" that the wallet will never print.
            amountText = formatCents(
                cents = amountCents,
                currencyCode = currencyOf(account.id, accounts),
                decimals = decimalsOf(account.id, accounts),
                withSymbol = false,
            ),
            description = description.trim(),
            accountId = account.id,
            categoryId = category.id,
            // No date in the sentence means today, which is what the manual form
            // opens with. Orbit never invents a *past* date it was not told.
            date = date ?: today,
            reading = MoneyAiReading(
                description = description.trim(),
                account = account,
                category = category,
                dateWasSaid = date != null,
                corrections = corrections,
            ),
        )
    }

    private fun currencyOf(accountId: Long?, accounts: List<Account>): String =
        accounts.firstOrNull { it.id == accountId }?.currencyCode
            ?: accounts.firstOrNull { it.isPrimary }?.currencyCode
            ?: DefaultCurrencyCode

    private fun decimalsOf(accountId: Long?, accounts: List<Account>): Int =
        accounts.firstOrNull { it.id == accountId }?.decimalPrecision
            ?: accounts.firstOrNull { it.isPrimary }?.decimalPrecision
            ?: 2

    /**
     * Plans the save for a draft a person has looked at.
     *
     * Takes the **draft**, not the proposal, for the reason Notes does: the draft
     * is what is on screen, edits included. Planning from the `AiAction` would
     * save what the model said and silently discard the correction — change the
     * amount to RM15, press Save, get RM12.50.
     *
     * [at] is the time of day the row is stamped with. A sentence that says
     * "tadi" gives a day, not a clock reading, and Orbit does not invent one:
     * the row is stamped at the moment of saving, on the day in the draft, which
     * is exactly what the manual form does when somebody changes only the date.
     *
     * Re-validated here rather than trusting the button that called it. A
     * disabled button is a courtesy; this is the rule.
     */
    fun plan(draft: MoneyAiDraft, at: LocalTime): MoneyAiPlan {
        if (!draft.canConfirm) return MoneyAiPlan.Refused(MoneyAiRefusal.NotSaveableYet)

        val cents = draft.amountCents ?: return MoneyAiPlan.Refused(MoneyAiRefusal.NotSaveableYet)
        val accountId = draft.accountId ?: return MoneyAiPlan.Refused(MoneyAiRefusal.NotSaveableYet)
        val categoryId = draft.categoryId ?: return MoneyAiPlan.Refused(MoneyAiRefusal.NotSaveableYet)

        // ADJUSTMENT and TRANSFER can never arrive here — draftFrom builds
        // neither — but a draft is a data class somebody could construct, and a
        // correction written by this path would move a balance nobody
        // reconciled. Refused by type rather than by trust.
        if (draft.type != TxnType.EXPENSE && draft.type != TxnType.INCOME) {
            return MoneyAiPlan.Refused(MoneyAiRefusal.NotAMoneyAction)
        }

        return MoneyAiPlan.Ready(
            MoneyAiSave.AddTransaction(
                Txn(
                    // Always a new row. An AI draft cannot edit an existing one:
                    // there is no sentence that identifies a transaction, so
                    // there is nothing for an id to come from.
                    id = 0L,
                    type = draft.type,
                    // Positive, always. Direction is the type — the same
                    // invariant the ledger itself holds.
                    amountCents = cents,
                    accountId = accountId,
                    toAccountId = null,
                    categoryId = categoryId,
                    // Budgets are never assigned from a sentence. A budget is a
                    // plan a person made, and `BudgetCalc` already counts this
                    // row through its category rule without being told.
                    budgetId = null,
                    title = draft.description.trim(),
                    notes = "",
                    timestamp = LocalDateTime.of(draft.date, at).toEpochMillis(),
                ),
            ),
        )
    }
}
