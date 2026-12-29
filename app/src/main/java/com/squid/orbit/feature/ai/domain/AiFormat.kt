package com.squid.orbit.feature.ai.domain

import androidx.compose.runtime.Immutable
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Turning the AI module's values into the words a screen shows.
 *
 * Here rather than inside composables for the reason the rest of Orbit does it:
 * a `@Composable` cannot be asserted in a unit test, and "1.19 GB", "61%" and
 * the singular/plural of a stop reason are exactly the details that are wrong
 * for six months before anybody notices.
 *
 * ## The small duplication in here is deliberate
 *
 * [formatCents] does something Money's own formatter already does. Importing
 * Money's would be the first time any feature in this project reached into
 * another, and the rule that they never do is worth more than fifteen lines.
 * They are also not the same function: Money formats an account's currency at
 * that account's precision, and this one formats a *proposal* that has no
 * account yet — the whole point of the preview is that nothing has been chosen.
 */

/** A proposal rendered for the confirmation card: a headline and some labelled rows. */
@Immutable
data class AiActionPreview(
    val headline: String,
    val rows: List<Pair<String, String>>,
)

private val previewDate: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault())

/**
 * What the person is being asked to confirm.
 *
 * Every field the model supplied appears, and no field it did not. An absent
 * category shows as nothing at all rather than "Category: —", because a blank
 * row invites the eye to skip it while an absent row makes the shape of what
 * was understood visible at a glance.
 */
fun AiAction.preview(): AiActionPreview = when (this) {
    is AiAction.AddExpense -> AiActionPreview(
        headline = "Record an expense",
        rows = buildList {
            add("Amount" to formatCents(amountCents))
            add("For" to description)
            category?.let { add("Category" to it) }
            date?.let { add("Date" to it.format(previewDate)) }
            account?.let { add("Account" to it) }
        },
    )

    is AiAction.AddIncome -> AiActionPreview(
        headline = "Record income",
        rows = buildList {
            add("Amount" to formatCents(amountCents))
            add("For" to description)
            category?.let { add("Category" to it) }
            date?.let { add("Date" to it.format(previewDate)) }
            account?.let { add("Account" to it) }
        },
    )

    is AiAction.AddNote -> AiActionPreview(
        headline = "Write a note",
        rows = buildList {
            add("Note" to body)
            channel?.let { add("Channel" to it) }
        },
    )

    is AiAction.AddEvent -> AiActionPreview(
        headline = "Add a plan",
        rows = buildList {
            add("What" to title)
            add("When" to date.format(previewDate))
            minuteOfDay?.let { add("Time" to formatMinuteOfDay(it)) }
            location?.let { add("Where" to it) }
        },
    )

    is AiAction.AddWorkoutSet -> AiActionPreview(
        headline = "Log a set",
        rows = buildList {
            add("Exercise" to exercise)
            if (hasSetList) {
                // One row per set, because here the rows are the point: the
                // whole reason this shape exists is that the sets differ, and a
                // summary that hid the difference would be the flattening it
                // was added to prevent.
                setList.forEachIndexed { index, set ->
                    add("Set ${index + 1}" to describeSet(set))
                }
            } else {
                weightGrams?.let { add("Weight" to formatWeightGrams(it)) }
                reps?.let { add("Reps" to it.toString()) }
                sets?.let { add("Sets" to it.toString()) }
            }
            date?.let { add("Date" to it.format(previewDate)) }
        },
    )

    is AiAction.AddFoodLog -> AiActionPreview(
        headline = "Log a food",
        rows = buildList {
            add("Food" to food)
            // The quantity and the unit read as one thing, because that is what
            // they are: "2" and "biji" apart say less than "2 biji".
            describeQuantity(quantity, unit)?.let { add("Amount" to it) }
            meal?.let { add("Meal" to it) }
            date?.let { add("Date" to it.format(previewDate)) }
        },
    )

    is AiAction.AddBringList -> AiActionPreview(
        headline = "Make a bring list",
        rows = buildList {
            add("Title" to title)
            // One row, not one row per item: a preview is for recognising what
            // was understood at a glance, and fifteen near-identical rows is
            // the opposite of that.
            add("Items" to items.joinToString(", "))
        },
    )

    is AiAction.AddChecklist -> AiActionPreview(
        headline = "Make a checklist",
        rows = buildList {
            title?.let { add("Title" to it) }
            add("Items" to items.joinToString(", "))
        },
    )

    is AiAction.SuggestItems -> AiActionPreview(
        headline = "Suggested by Orbit AI",
        rows = buildList {
            topic?.let { add("For" to it) }
            add("Suggestions" to items.joinToString(", "))
        },
    )

    /*
     * The four questions.
     *
     * What is previewed is the *plan* — the metric, the words to resolve, the
     * period label — and never an answer, because at this point there is no
     * answer: nothing has touched a database yet. The playground showing
     * "Expense total · minyak · This month" is showing exactly what the model
     * produced, which is the whole point of the playground.
     */
    is AiAction.QueryMoney -> AiActionPreview(
        headline = "Ask about money",
        rows = buildList {
            add("Metric" to metric.wire)
            category?.let { add("Category" to it) }
            account?.let { add("Account" to it) }
            period?.let { add("Period" to it.label) }
        },
    )

    is AiAction.QueryNotes -> AiActionPreview(
        headline = "Ask about notes",
        rows = buildList {
            add("Metric" to metric.wire)
            text?.let { add("Text" to it) }
            channel?.let { add("Channel" to it) }
            period?.let { add("Period" to it.label) }
        },
    )

    is AiAction.QueryGym -> AiActionPreview(
        headline = "Ask about training",
        rows = buildList {
            add("Metric" to metric.wire)
            exercise?.let { add("Exercise" to it) }
            period?.let { add("Period" to it.label) }
        },
    )

    is AiAction.QueryNutrition -> AiActionPreview(
        headline = "Ask about food",
        rows = buildList {
            add("Metric" to metric.wire)
            meal?.let { add("Meal" to it) }
            period?.let { add("Period" to it.label) }
        },
    )

    AiAction.None -> AiActionPreview(
        headline = "Nothing to record",
        rows = emptyList(),
    )
}

/** `4500` becomes `"RM 45.00"`. Always two decimals; the sign is never shown. */
fun formatCents(cents: Long): String {
    val magnitude = kotlin.math.abs(cents)
    return "RM " + String.format(Locale.US, "%,d.%02d", magnitude / 100, magnitude % 100)
}

/** `930` becomes `"15:30"`. Minutes past local midnight, 24-hour. */
fun formatMinuteOfDay(minute: Int): String {
    val safe = minute.coerceIn(0, 24 * 60 - 1)
    return String.format(Locale.US, "%02d:%02d", safe / 60, safe % 60)
}

/**
 * File sizes, in decimal units, because that is what the label says.
 *
 * ## The trap this avoids
 *
 * There are two conventions and they disagree by 7%. Powers of 1000 are GB;
 * powers of 1024 are GiB. Dividing by 1024 and then writing "GB" — which is
 * what almost every app does, and what this function used to do — produces
 * 1,282,439,584 bytes rendered as "1.19 GB", a number that is simply wrong for
 * the unit beside it.
 *
 * Orbit divides by 1000 and writes GB. The pinned model reads as **1.28 GB**,
 * which is the figure the publisher states and the figure a person comparing it
 * against their phone's free space will recognise. If the unit ever changes to
 * GiB, the divisor changes with it in this one function.
 */
fun Long.asFileSize(): String {
    val units = listOf("bytes", "KB", "MB", "GB")
    var value = this.toDouble()
    var unit = 0
    while (value >= 1000.0 && unit < units.lastIndex) {
        value /= 1000.0
        unit++
    }
    return when (unit) {
        0 -> "$this bytes"
        1 -> String.format(Locale.US, "%.0f KB", value)
        2 -> String.format(Locale.US, "%.0f MB", value)
        else -> String.format(Locale.US, "%.2f GB", value)
    }
}

/**
 * `60000` becomes `"60 kg"`, `62500` becomes `"62.5 kg"`.
 *
 * Grams for the same reason money is cents: a weight a person typed is exact,
 * and a `Double` carrying 62.5 through a JSON round trip is a number that can
 * come back as 62.499999999999996.
 */
/** One set of a set list: "60 kg × 8", or whichever half was given. */
private fun describeSet(set: AiWorkoutSet): String {
    val weight = set.weightGrams?.let { formatWeightGrams(it) }
    val reps = set.reps?.let { "$it reps" }
    return listOfNotNull(weight, reps).joinToString(" × ").ifEmpty { "—" }
}

/**
 * The quantity as the person said it, or null when they said neither half.
 *
 * Trailing ".0" is dropped because nobody writes "2.0 biji", and the unit is
 * passed through verbatim: it is the word the model heard, not one of Orbit's
 * own enum constants, and this preview is about what was understood.
 */
private fun describeQuantity(quantity: Double?, unit: String?): String? {
    val amount = quantity?.let {
        if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
    }
    return listOfNotNull(amount, unit?.takeIf { it.isNotBlank() })
        .joinToString(" ")
        .takeIf { it.isNotEmpty() }
}

fun formatWeightGrams(grams: Long): String {
    val kilos = grams / 1000.0
    return if (grams % 1000L == 0L) {
        String.format(Locale.US, "%d kg", grams / 1000)
    } else {
        String.format(Locale.US, "%.1f kg", kilos)
    }
}

/**
 * Download progress as one line: `"742 MB of 1.19 GB · 58%"`.
 *
 * The percentage is floored rather than rounded, so nothing reads "100%" while
 * bytes are still arriving. A download that says it is finished and then keeps
 * going is the single most irritating lie a progress bar can tell.
 */
fun formatDownloadProgress(downloadedBytes: Long, totalBytes: Long): String {
    if (totalBytes <= 0L) return downloadedBytes.asFileSize()
    val percent = (downloadedBytes.coerceAtLeast(0L) * 100L / totalBytes).coerceIn(0L, 100L)
    return "${downloadedBytes.asFileSize()} of ${totalBytes.asFileSize()} · $percent%"
}

/** 0f..1f for a progress indicator, or null when the total is unknown. */
fun downloadFraction(downloadedBytes: Long, totalBytes: Long): Float? {
    if (totalBytes <= 0L) return null
    return (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}

/**
 * Why the model stopped, said plainly.
 *
 * Shown in the playground's diagnostics rather than hidden, because during
 * Phase 1 the whole purpose of the playground is to find out how this model
 * behaves — and "it stopped because it was repeating itself" is the most
 * important thing that can be learned from a run.
 */
fun AiStopReason.explain(): String = when (this) {
    AiStopReason.EndOfTurn -> "Finished on its own"
    AiStopReason.JsonComplete -> "Finished when the JSON closed"
    AiStopReason.TokenLimit -> "Stopped at the token limit — the answer may be cut off"
    AiStopReason.LengthLimit -> "Stopped at the length limit — the answer may be cut off"
    AiStopReason.Loop -> "Stopped because it started repeating itself"
    AiStopReason.Timeout -> "Stopped because it was taking too long"
    AiStopReason.Cancelled -> "Stopped by you"
    AiStopReason.Failed -> "The model runtime failed"
}

/** `"12 tokens/s"`, or null when there is nothing worth reporting. */
fun AiGenerationResult.speedLabel(): String? =
    tokensPerSecond?.let { String.format(Locale.US, "%.1f tokens/s", it) }

/** Why a prompt was refused, said plainly. */
fun AiPromptRejection.explain(): String = when (this) {
    AiPromptRejection.Empty -> "Type something first."
    AiPromptRejection.TooLong ->
        "That's longer than ${AiLimits.MaxPromptChars} characters, which is more than this model can use well."
}
