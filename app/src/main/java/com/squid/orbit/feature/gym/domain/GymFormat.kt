package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.Equipment
import com.squid.orbit.feature.gym.data.MuscleGroup
import com.squid.orbit.feature.gym.data.WeightUnit
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Every weight, volume, duration and date in the Gym module passes through here.
 *
 * ## The storage rule
 *
 * Weights are **always stored in grams**. [WeightUnit] is a *display* setting, in
 * exactly the way `Account.decimalPrecision` is in the Money module: switching kg
 * → lb re-renders every screen and reinterprets nothing. A stored 60_000 is 60 kg
 * today and 132.3 lb after the toggle — the same bar, described differently.
 *
 * Nothing outside this file is allowed to multiply or divide by a conversion
 * factor. One place to be wrong is much better than nine.
 */

const val GramsPerKg: Long = 1_000L

/** The international avoirdupois pound, exactly. */
const val GramsPerLb: Double = 453.59237

/** Time zone note: every date here is resolved in the device's own zone. */
internal val GymZone: ZoneId get() = ZoneId.systemDefault()

fun WeightUnit.suffix(): String = when (this) {
    WeightUnit.KG -> "kg"
    WeightUnit.LB -> "lb"
}

/** Grams → the number the user reads, in their chosen unit. */
fun gramsToUnit(grams: Long, unit: WeightUnit): Double = when (unit) {
    WeightUnit.KG -> grams.toDouble() / GramsPerKg
    WeightUnit.LB -> grams.toDouble() / GramsPerLb
}

/** The number the user typed → grams. The inverse of [gramsToUnit]. */
fun unitToGrams(value: Double, unit: WeightUnit): Long = when (unit) {
    WeightUnit.KG -> (value * GramsPerKg).roundToLong()
    WeightUnit.LB -> (value * GramsPerLb).roundToLong()
}

/**
 * Parses what someone typed into a weight field.
 *
 * Accepts a comma as the decimal mark, tolerates surrounding spaces, and returns
 * null for anything that is not a non-negative number — an empty field is not
 * zero, it is "nothing entered yet", and the caller decides what that means.
 */
fun parseWeightInput(text: String, unit: WeightUnit): Long? {
    val cleaned = text.trim().replace(',', '.')
    if (cleaned.isEmpty()) return null
    val value = cleaned.toDoubleOrNull() ?: return null
    if (value < 0.0 || value.isNaN() || value.isInfinite()) return null
    return unitToGrams(value, unit)
}

/**
 * A weight, in the user's unit, with trailing zeros trimmed.
 *
 * Two decimals rather than one because 1.25 kg plates exist; trimmed because
 * "60 kg" is what a person says and "60.00 kg" is what a spreadsheet says.
 */
fun formatWeight(grams: Long, unit: WeightUnit, withUnit: Boolean = true): String {
    val number = trimNumber(gramsToUnit(grams, unit), decimals = 2)
    return if (withUnit) "$number ${unit.suffix()}" else number
}

/** The value a weight field should be pre-filled with: bare, no unit, trimmed. */
fun weightFieldText(grams: Long, unit: WeightUnit): String =
    if (grams == 0L) "" else trimNumber(gramsToUnit(grams, unit), decimals = 2)

/**
 * Volume — a weight multiplied by a rep count, so it is *gram-reps*, not grams.
 *
 * It converts with the same factor (reps are dimensionless) but is rendered whole
 * and grouped, because nobody needs a tenth of a kilogram across a whole week.
 */
fun formatVolume(gramReps: Long, unit: WeightUnit, withUnit: Boolean = true): String {
    val value = gramsToUnit(gramReps, unit)
    val number = String.format(Locale.US, "%,d", value.roundToLong())
    return if (withUnit) "$number ${unit.suffix()} × reps" else number
}

/** Compact volume for an axis label: 12.4k rather than 12,400. */
fun formatVolumeCompact(gramReps: Long, unit: WeightUnit): String {
    val value = abs(gramsToUnit(gramReps, unit))
    return when {
        value >= 1_000_000 -> trimNumber(value / 1_000_000, 1) + "M"
        value >= 1_000 -> trimNumber(value / 1_000, 1) + "k"
        else -> value.roundToLong().toString()
    }
}

/** A stopwatch reading for the rest timer: `1:30`, `0:05`, `12:00`. */
fun formatClock(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val minutes = safe / 60
    val seconds = safe % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

/** How long a workout took, read aloud: `1h 12m`, `48m`, `< 1m`. */
fun formatDuration(millis: Long): String {
    if (millis <= 0L) return "—"
    val totalMinutes = millis / 60_000L
    if (totalMinutes < 1L) return "< 1m"
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
        hours > 0L -> "${hours}h"
        else -> "${minutes}m"
    }
}

/** A rest interval as words, for a program line: `1m 30s`, `90s` → `1m 30s`. */
fun formatRest(seconds: Int): String {
    if (seconds <= 0) return "—"
    val minutes = seconds / 60
    val rest = seconds % 60
    return when {
        minutes > 0 && rest > 0 -> "${minutes}m ${rest}s"
        minutes > 0 -> "${minutes}m"
        else -> "${rest}s"
    }
}

// ------------------------------------------------- durations and distances

/**
 * A set's time as `mm:ss` — `0:45`, `1:30`, `12:05`.
 *
 * The same shape the field is typed in, so what someone enters and what they read
 * back are identical. Minutes are not zero-padded because `0:45` is how a person
 * writes forty-five seconds and `00:45` is how a stopwatch does.
 */
fun formatSetDuration(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    return "${safe / 60}:${(safe % 60).toString().padStart(2, '0')}"
}

/** What a duration field is pre-filled with. Blank when nothing was entered. */
fun durationFieldText(seconds: Int): String =
    if (seconds <= 0) "" else formatSetDuration(seconds)

/**
 * Parses `mm:ss`, and a bare number as seconds.
 *
 * Typing `45` means forty-five seconds; typing `1:30` means ninety. Both are
 * things people do, and refusing the first would make the field hostile. Returns
 * null for an empty field — nothing entered is not zero seconds — and for
 * anything that is not a time.
 */
fun parseDurationInput(text: String): Int? {
    val cleaned = text.trim()
    if (cleaned.isEmpty()) return null
    if (!cleaned.contains(':')) {
        val seconds = cleaned.toIntOrNull() ?: return null
        return if (seconds < 0) null else seconds
    }
    val parts = cleaned.split(':')
    if (parts.size != 2) return null
    val minutes = parts[0].ifEmpty { "0" }.toIntOrNull() ?: return null
    val seconds = parts[1].ifEmpty { "0" }.toIntOrNull() ?: return null
    if (minutes < 0 || seconds < 0 || seconds > 59) return null
    return minutes * 60 + seconds
}

/**
 * Keeps a duration field readable while it is being typed.
 *
 * Digits only, at most four, formatted right-to-left as `m:ss` — so `1`, `13`,
 * `130`, `1305` read as `0:01`, `0:13`, `1:30`, `13:05`. This is the pattern a
 * stopwatch app uses and it means nobody has to find the colon key.
 */
fun typedDurationDigits(raw: String): String = raw.filter { it.isDigit() }.takeLast(4)

fun durationFromDigits(digits: String): Int {
    if (digits.isEmpty()) return 0
    val padded = digits.padStart(3, '0')
    val seconds = padded.takeLast(2).toIntOrNull() ?: return 0
    val minutes = padded.dropLast(2).toIntOrNull() ?: return 0
    return minutes * 60 + seconds
}

fun digitsFromDuration(seconds: Int): String {
    if (seconds <= 0) return ""
    val safe = seconds.coerceAtMost(99 * 60 + 59)
    return "${safe / 60}${(safe % 60).toString().padStart(2, '0')}"
}

/** `850 m`, `5.2 km` — metres below a kilometre, kilometres above it. */
fun formatDistance(metres: Int): String {
    if (metres <= 0) return "—"
    if (metres < 1_000) return "$metres m"
    return "${trimNumber(metres / 1_000.0, decimals = 2)} km"
}

/** What a distance field is pre-filled with, always in kilometres. */
fun distanceFieldText(metres: Int): String =
    if (metres <= 0) "" else trimNumber(metres / 1_000.0, decimals = 2)

/** Parses a typed distance in kilometres into metres. Null for blank or invalid. */
fun parseDistanceInput(text: String): Int? {
    val cleaned = text.trim().replace(',', '.')
    if (cleaned.isEmpty()) return null
    val km = cleaned.toDoubleOrNull() ?: return null
    if (km < 0.0 || km.isNaN() || km.isInfinite()) return null
    return (km * 1_000.0).roundToLong().toInt()
}

// ------------------------------------------------------------------ labels

/**
 * Human labels for the two enum axes of the library.
 *
 * Written out rather than derived from `name.lowercase().capitalize()` because
 * "Full body" and "Bodyweight" are not what that produces, and a label the user
 * reads should not depend on how a constant happens to be spelled.
 */
fun MuscleGroup.label(): String = when (this) {
    MuscleGroup.CHEST -> "Chest"
    MuscleGroup.BACK -> "Back"
    MuscleGroup.SHOULDERS -> "Shoulders"
    MuscleGroup.ARMS -> "Arms"
    MuscleGroup.LEGS -> "Legs"
    MuscleGroup.CORE -> "Core"
    MuscleGroup.FULL_BODY -> "Full body"
    MuscleGroup.CARDIO -> "Cardio"
    MuscleGroup.OTHER -> "Other"
}

fun Equipment.label(): String = when (this) {
    Equipment.BARBELL -> "Barbell"
    Equipment.DUMBBELL -> "Dumbbell"
    Equipment.MACHINE -> "Machine"
    Equipment.CABLE -> "Cable"
    Equipment.BODYWEIGHT -> "Bodyweight"
    Equipment.KETTLEBELL -> "Kettlebell"
    Equipment.BAND -> "Band"
    Equipment.OTHER -> "Other"
}

/** `Mon`, `Tue`… in the device's locale, for the weekly volume axis. */
fun dayInitial(day: DayOfWeek): String =
    day.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault())

// ------------------------------------------------------------------- dates

fun Long.toLocalDate(): LocalDate =
    Instant.ofEpochMilli(this).atZone(GymZone).toLocalDate()

fun Long.toLocalDateTime(): LocalDateTime =
    Instant.ofEpochMilli(this).atZone(GymZone).toLocalDateTime()

fun LocalDate.atStartOfDayMillis(): Long =
    atStartOfDay(GymZone).toInstant().toEpochMilli()

private val DayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private val DayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
private val WeekdayDayMonth = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())
private val ClockTime = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

fun formatDay(date: LocalDate, today: LocalDate = LocalDate.now(GymZone)): String = when {
    date == today -> "Today"
    date == today.minusDays(1) -> "Yesterday"
    date.year == today.year -> date.format(WeekdayDayMonth)
    else -> date.format(DayMonthYear)
}

fun formatShortDay(date: LocalDate): String = date.format(DayMonth)

fun formatTimeOfDay(millis: Long): String = millis.toLocalDateTime().format(ClockTime)

/** `Today · 18:42` — the header line of a workout row. */
fun formatWhen(millis: Long, today: LocalDate = LocalDate.now(GymZone)): String =
    "${formatDay(millis.toLocalDate(), today)} · ${formatTimeOfDay(millis)}"

/**
 * `This week`, `Last week`, or `12 – 18 May` — and `12 May – 1 Jun` when the week
 * straddles two months, because "12 – 1 May" is a lie.
 */
fun weekLabel(window: DayWindow, today: LocalDate = LocalDate.now(GymZone)): String {
    val thisWeekStart = weekStartOf(today, window.start.dayOfWeek.value)
    return when (window.start) {
        thisWeekStart -> "This week"
        thisWeekStart.minusWeeks(1) -> "Last week"
        thisWeekStart.plusWeeks(1) -> "Next week"
        else -> {
            val end = window.endInclusive
            if (window.start.month == end.month && window.start.year == end.year) {
                "${window.start.dayOfMonth} – ${end.format(DayMonth)}"
            } else {
                "${window.start.format(DayMonth)} – ${end.format(DayMonth)}"
            }
        }
    }
}

/**
 * Rounds to at most [decimals] places and drops any trailing zeros, so 60.00 reads
 * as "60" and 62.50 reads as "62.5".
 */
private fun trimNumber(value: Double, decimals: Int): String {
    val text = String.format(Locale.US, "%.${decimals}f", value)
    if (!text.contains('.')) return text
    return text.trimEnd('0').trimEnd('.')
}
