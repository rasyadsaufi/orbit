package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.TxnType

/**
 * The one rule for whether a part-filled transaction may be saved.
 *
 * ## Why this is a function and not a line in the editor
 *
 * It *was* a line in the editor, and that was fine while the editor was the only
 * way to create a transaction. Money AI adds a second surface that proposes a
 * row and asks a person to confirm it, and a second surface means a second copy
 * of this rule — which is how you end up with an AI draft that saves without a
 * category while the manual form insists on one, or the reverse.
 *
 * So there is one copy and two callers: `TransactionEditorScreen.valid` and
 * `MoneyAiDraft.canConfirm`. Neither restates it.
 *
 * ## The rule, unchanged
 *
 * This is lifted verbatim from the editor and nothing about it is new:
 *
 * - A **balance correction** has its money fixed, so the only thing left to
 *   check is that it still points at a real account.
 * - An amount must be present and **positive**. Zero is not a transaction, and
 *   direction lives in [TxnType], never in the sign.
 * - An account is always required — every type posts from somewhere.
 * - A **transfer** needs a destination, and a different one from the source.
 * - An **expense or income** needs a category. This is the rule people are most
 *   surprised by when it reaches the AI sheet: a proposal whose category Orbit
 *   could not resolve is genuinely not saveable yet, and Save stays disabled
 *   until a person picks one. That is the honest outcome — the alternative is
 *   inventing a category id, which is the one thing the whole design forbids.
 */
fun txnIsSaveable(
    type: TxnType,
    amountCents: Long?,
    accountId: Long?,
    toAccountId: Long? = null,
    categoryId: Long? = null,
    locked: Boolean = false,
): Boolean = when {
    locked -> accountId != null
    amountCents == null || amountCents <= 0L -> false
    accountId == null -> false
    type == TxnType.TRANSFER -> toAccountId != null && toAccountId != accountId
    else -> categoryId != null
}
