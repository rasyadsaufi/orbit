package com.squid.orbit.feature.money.domain

import androidx.compose.runtime.Immutable

/**
 * Static currency table.
 *
 * Deliberately local data with no exchange-rate service behind it. Accounts may
 * hold different currencies, but Orbit never converts between them — see
 * [totalsByCurrency] in `MoneyCalc.kt`, which keeps each currency in its own
 * bucket rather than pretending RM 100 + $100 = 200 of anything.
 *
 * An account stores only [CurrencyInfo.code]; the symbol and display name are
 * looked up here. Storing the symbol on the row as well would be a second source
 * of truth that could drift from the code.
 */
@Immutable
data class CurrencyInfo(
    val code: String,
    val name: String,
    val symbol: String,
)

object Currencies {

    val MYR = CurrencyInfo("MYR", "Malaysian Ringgit", "RM")

    val all: List<CurrencyInfo> = listOf(
        MYR,
        CurrencyInfo("USD", "US Dollar", "$"),
        CurrencyInfo("EUR", "Euro", "€"),
        CurrencyInfo("GBP", "Pound Sterling", "£"),
        CurrencyInfo("JPY", "Japanese Yen", "¥"),
        CurrencyInfo("SGD", "Singapore Dollar", "S$"),
        CurrencyInfo("AUD", "Australian Dollar", "A$"),
        CurrencyInfo("CNY", "Chinese Yuan", "CN¥"),
        CurrencyInfo("IDR", "Indonesian Rupiah", "Rp"),
        CurrencyInfo("THB", "Thai Baht", "฿"),
        CurrencyInfo("INR", "Indian Rupee", "₹"),
        CurrencyInfo("KRW", "South Korean Won", "₩"),
        CurrencyInfo("HKD", "Hong Kong Dollar", "HK$"),
        CurrencyInfo("CAD", "Canadian Dollar", "C$"),
        CurrencyInfo("CHF", "Swiss Franc", "CHF"),
        CurrencyInfo("NZD", "New Zealand Dollar", "NZ$"),
        CurrencyInfo("PHP", "Philippine Peso", "₱"),
        CurrencyInfo("VND", "Vietnamese Dong", "₫"),
        CurrencyInfo("AED", "UAE Dirham", "AED"),
        CurrencyInfo("SAR", "Saudi Riyal", "SAR"),
        CurrencyInfo("BND", "Brunei Dollar", "B$"),
        CurrencyInfo("XAU", "Gold (troy ounce)", "XAU"),
    )

    /** Unknown codes fall back to the default rather than throwing. */
    fun of(code: String): CurrencyInfo =
        all.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: MYR

    fun symbolOf(code: String): String = of(code).symbol

    /** Matches on code or name, case-insensitively. */
    fun search(query: String): List<CurrencyInfo> {
        val q = query.trim()
        if (q.isEmpty()) return all
        return all.filter {
            it.code.contains(q, ignoreCase = true) || it.name.contains(q, ignoreCase = true)
        }
    }
}

/** The decimal places an account may display. Two is the default. */
val SupportedPrecisions = listOf(0, 2)
