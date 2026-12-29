package com.squid.orbit.feature.money.domain

import com.squid.orbit.feature.money.data.Account
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Every amount in the Money module passes through here.
 *
 * ## The storage rule
 *
 * Amounts are **always stored as hundredths of a currency unit**, whatever the
 * account's display precision. `decimalPrecision` is a *display* setting only.
 *
 * That separation matters: if precision changed the stored unit, switching an
 * account from 2 decimals to 0 would silently reinterpret every historical
 * amount — RM 12.50 becoming RM 1,250. Keeping storage fixed means precision can
 * be changed at any time and nothing but the rendering moves.
 */
/**
 * The fallback used only when there is no account in hand at all — a brand-new
 * install with an empty table. Every screen that has an account, or a primary
 * account, reads its currency from the row instead; no symbol is ever hard-coded
 * into a layout.
 */
const val DefaultCurrencyCode = "MYR"

/**
 * The one formatter.
 *
 * @param cents hundredths of a currency unit, sign included.
 * @param decimals digits after the point — the owning account's display precision.
 * @param signed prefix an explicit + / − (used for deltas, not for balances).
 */
fun formatCents(
    cents: Long,
    currencyCode: String = DefaultCurrencyCode,
    decimals: Int = 2,
    withSymbol: Boolean = true,
    signed: Boolean = false,
): String {
    val magnitude = abs(cents) / 100.0
    val safeDecimals = decimals.coerceIn(0, 2)
    val number = String.format(Locale.US, "%,.${safeDecimals}f", magnitude)
    val sign = when {
        !signed -> ""
        cents > 0L -> "+"
        cents < 0L -> "−" // U+2212, matches the digit width of "+"
        else -> ""
    }
    val body = if (withSymbol) "${Currencies.symbolOf(currencyCode)} $number" else number
    return sign + body
}

/** Formats an amount the way *this account* displays money. */
fun Account.format(cents: Long, withSymbol: Boolean = true, signed: Boolean = false): String =
    formatCents(cents, currencyCode, decimalPrecision, withSymbol, signed)

/** Default-currency convenience for places with no account in hand. */
fun Long.asMoney(withSymbol: Boolean = true, signed: Boolean = false): String =
    formatCents(this, DefaultCurrencyCode, 2, withSymbol, signed)

/**
 * The figure a day header shows, or null when it should show none.
 *
 * A formatting decision that lives in the domain rather than in the composable,
 * because it is two rules that are easy to get wrong and impossible to test from
 * inside a `@Composable`:
 *
 * 1. **Signed.** The value is `income − expenses`, so a day that earned RM50 and
 *    a day that spent RM50 differ only by their sign. Unsigned — which is what
 *    `asMoney()` does by default, and what this header used to do — the two most
 *    different days a ledger can have print the same string.
 * 2. **Nothing at zero.** A day with no cash flow shows no figure, rather than
 *    `RM 0.00`. That covers the quiet case and the interesting one: a day that
 *    holds only a balance correction has earned and spent nothing, and the
 *    correction is already on its own row saying what it is.
 */
fun dayHeaderAmount(netCents: Long): String? =
    if (netCents == 0L) null else netCents.asMoney(signed = true)

/** Compact form for chart axes: `"RM 7.5K"`. */
fun Long.asCompactMoney(currencyCode: String = DefaultCurrencyCode): String {
    val magnitude = abs(this) / 100.0
    val text = when {
        magnitude >= 1_000_000 -> String.format(Locale.US, "%.1fM", magnitude / 1_000_000)
        magnitude >= 1_000 -> String.format(Locale.US, "%.1fK", magnitude / 1_000)
        else -> String.format(Locale.US, "%.0f", magnitude)
    }
    val sign = if (this < 0) "−" else ""
    return "$sign${Currencies.symbolOf(currencyCode)} $text"
}

/**
 * Parses what someone actually types: `"12"`, `"12.5"`, `"1,250.00"`, `"RM 12"`.
 * Always returns hundredths, regardless of the account's display precision.
 */
fun parseAmountToCents(input: String): Long? {
    val cleaned = input
        .replace(",", "")
        .filter { it.isDigit() || it == '.' || it == '-' }
        .trim()
    if (cleaned.isEmpty() || cleaned == "." || cleaned == "-") return null
    val value = cleaned.toDoubleOrNull() ?: return null
    if (value.isNaN() || value.isInfinite()) return null
    return Math.round(value * 100)
}

// ---------------------------------------------------------------- dates

private val zone: ZoneId get() = ZoneId.systemDefault()

fun Long.toLocalDateTime(): LocalDateTime =
    Instant.ofEpochMilli(this).atZone(zone).toLocalDateTime()

fun Long.toLocalDate(): LocalDate = toLocalDateTime().toLocalDate()

fun LocalDateTime.toEpochMillis(): Long = atZone(zone).toInstant().toEpochMilli()

private val dayHeaderFormat = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault())
private val shortDayFormat = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private val shortDayYearFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
private val monthFormat = DateTimeFormatter.ofPattern("MMMM", Locale.getDefault())
private val monthYearFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
private val shortMonthYearFormat = DateTimeFormatter.ofPattern("MMM yyyy", Locale.getDefault())
private val timeFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
private val dateFieldFormat = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault())

fun LocalDate.asDayHeader(): String = when (this) {
    LocalDate.now() -> "Today"
    LocalDate.now().minusDays(1) -> "Yesterday"
    else -> format(dayHeaderFormat)
}

fun LocalDate.asShortDay(): String = format(shortDayFormat)

/** Same short form with the year, for series that cross a new year. */
fun LocalDate.asShortDayYear(): String = format(shortDayYearFormat)

/**
 * The label a chart tooltip should use for [this] date.
 *
 * The year is only added when the series it belongs to spans more than one, so
 * the usual case stays as short as the axis labels beneath it.
 */
fun LocalDate.asChartDay(seriesSpansYears: Boolean): String =
    if (seriesSpansYears) asShortDayYear() else asShortDay()
fun LocalDate.asMonth(): String = format(monthFormat)
fun LocalDate.asMonthYear(): String = format(monthYearFormat)

/** Compact month, for chart axes and tooltips: "Sep 2026". */
fun LocalDate.asShortMonthYear(): String = format(shortMonthYearFormat)
fun LocalDate.asDateField(): String = format(dateFieldFormat)

/** "1 Aug 2026" — for a range the user chose themselves. */
fun LocalDate.asDateShort(): String = asShortDayYear()
fun LocalDateTime.asTimeField(): String = format(timeFormat)
