package com.squid.orbit.feature.money.data

import com.squid.orbit.feature.money.domain.OrbitHues

/**
 * What a fresh install starts with: enough structure to record a transaction in
 * the first ten seconds, nothing pretending to be real history.
 *
 * All of it is editable — these are ordinary rows, not built-ins.
 */
internal object DefaultMoneyData {

    val categories: List<Category> = listOf(
        cat("Dining", "dining", OrbitHues.Coral, 0),
        cat("Groceries", "groceries", OrbitHues.Olive, 1),
        cat("Shopping", "shopping", OrbitHues.Mauve, 2),
        cat("Transport", "transit", OrbitHues.Sky, 3),
        cat("Fuel", "fuel", OrbitHues.Amber, 4),
        cat("Bills", "bills", OrbitHues.Slate, 5),
        cat("Home", "home", OrbitHues.Sand, 6),
        cat("Health", "health", OrbitHues.Rose, 7),
        cat("Entertainment", "entertainment", OrbitHues.Violet, 8),
        cat("Education", "education", OrbitHues.Periwinkle, 9),
        cat("Gifts", "gifts", OrbitHues.Mauve, 10),
        cat("Travel", "travel", OrbitHues.Teal, 11),
        cat("Family", "family", OrbitHues.Coral, 12),
        cat("Other", "other", OrbitHues.Slate, 13),

        cat("Salary", "salary", OrbitHues.Jade, 20, income = true),
        cat("Bonus", "bonus", OrbitHues.Teal, 21, income = true),
        cat("Savings", "savings", OrbitHues.Olive, 22, income = true),
        cat("Refund", "refund", OrbitHues.Sky, 23, income = true),
        cat("Other income", "other", OrbitHues.Slate, 24, income = true),
    )

    /**
     * The single seeded wallet. Primary from the start, so the app is never in
     * the "no primary account" state on a fresh install.
     */
    val starterAccount = Account(
        name = "Cash",
        colorArgb = OrbitHues.Jade,
        openingBalanceCents = 0L,
        currencyCode = "MYR",
        decimalPrecision = 2,
        isPrimary = true,
        includeInOverview = true,
        sortOrder = 0,
    )

    private fun cat(
        name: String,
        iconKey: String,
        colorArgb: Int,
        sortOrder: Int,
        income: Boolean = false,
    ) = Category(
        name = name,
        iconKey = iconKey,
        colorArgb = colorArgb,
        forIncome = income,
        sortOrder = sortOrder,
    )
}
