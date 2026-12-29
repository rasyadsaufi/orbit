package com.squid.orbit.core.ui

import androidx.compose.runtime.Immutable

/**
 * One answer, as data.
 *
 * ## Why there is no colour on it
 *
 * There was, briefly, and it was a mistake worth recording: a `Color` field
 * made every function that builds a card require Compose, which in this
 * project means it cannot be compiled or tested off-device at all. The
 * mapping from a result to a card is ordinary logic — which figure is the
 * headline, what to say when nothing matched, when a macro total is a floor —
 * and it is exactly the logic worth testing.
 *
 * So the card names its [domain] and the composable looks up the accent. The
 * model stays pure, the four mappers compile in the harness, and the one thing
 * that genuinely needs a composition stays in the one file that has one.
 *
 * ## It holds strings, and that is deliberate
 *
 * Every number here was formatted by the feature that owns it — `formatCents`
 * for a ringgit, `formatWeight` for a lift, `formatGrams` for a macro — so a
 * figure on this card and the same figure on that feature's own screen are the
 * same string.
 *
 * What this must never become is a renderer for free text a model produced.
 * Every string traces back to a stored row or to a label Orbit chose.
 */
@Immutable
data class QueryCard(
    /** Which module answered. The card draws it in that module's accent. */
    val domain: QueryDomain,
    /** What was looked up: "Fuel · Spending". */
    val title: String,
    /** The window, when there is one: "This month". */
    val period: String? = null,

    /** The figure, large: "RM 184.50". Null when the answer is a list. */
    val headline: String? = null,
    /** One quiet line under it: "12 transactions". */
    val support: String? = null,
    /**
     * A caveat that qualifies [headline].
     *
     * Shown in a way that cannot be missed, because the cases that need it —
     * a protein figure that is a floor, a total spanning two currencies — are
     * exactly the cases where the number alone would mislead.
     */
    val caveat: String? = null,

    /** Labelled figures, for an answer with several parts. */
    val lines: List<QueryLine> = emptyList(),
    /** Real rows: transactions, events, notes, food entries. */
    val rows: List<QueryRow> = emptyList(),

    /**
     * What to say when nothing matched.
     *
     * Set instead of [headline], never as well — "RM 0.00" and "nothing
     * recorded" are different answers, and only one of them is true.
     */
    val empty: String? = null,
) {
    /** Whether this card reports an absence rather than a figure. */
    val isEmpty: Boolean get() = empty != null
}

/** Which module answered, and therefore which accent the card wears. */
enum class QueryDomain(val label: String) {
    Money("Money"),
    Gym("Gym"),
    Nutrition("Nutrition"),
    Notes("Notes"),
}

@Immutable
data class QueryLine(val label: String, val value: String)

@Immutable
data class QueryRow(
    val title: String,
    val supporting: String? = null,
    val trailing: String? = null,
)
