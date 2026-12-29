package com.squid.orbit.feature.backup.domain

/**
 * Turning the feature's facts into the sentences the screens show.
 *
 * Here rather than in the composables because these are the things most worth
 * getting right and least worth checking by eye: "1 transaction" not "1
 * transactions", "just now" not "0 minutes ago", a size that reads as 1.2 MB
 * rather than 1258291 B. Pure functions, so every one of them is pinned by a
 * test.
 */

/**
 * `1.2 MB`. Powers of 1024, one decimal place until it stops being useful.
 *
 * Powers of 1024 because that is what a file manager on the phone will say, and
 * a backup that reads as 1.2 MB here and 1.2 MiB there and 1.3 MB somewhere else
 * invites the question of which one is lying.
 */
fun formatBytes(bytes: Long): String {
    if (bytes < 0L) return "—"
    if (bytes < 1024L) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble() / 1024.0
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    // Two significant-ish figures: 9.8 MB, but 128 MB rather than 128.4 MB.
    return if (value >= 100.0) {
        "${value.toLong()} ${units[unit]}"
    } else {
        val rounded = kotlin.math.round(value * 10.0) / 10.0
        val text = if (rounded == rounded.toLong().toDouble()) {
            rounded.toLong().toString()
        } else {
            rounded.toString()
        }
        "$text ${units[unit]}"
    }
}

/**
 * `just now`, `14 minutes ago`, `yesterday`, `on 3 Mar`.
 *
 * Stops being relative after a week, because "37 days ago" is a number a person
 * has to do arithmetic on and a date is not.
 */
fun formatWhen(timestamp: Long?, now: Long, offsetMinutes: Int = 0): String {
    if (timestamp == null || timestamp <= 0L) return "never"
    val elapsed = now - timestamp
    if (elapsed < 0L) return "just now"

    val minutes = elapsed / 60_000L
    val hours = minutes / 60L
    val days = hours / 24L

    return when {
        minutes < 1L -> "just now"
        minutes < 60L -> "$minutes ${plural(minutes, "minute")} ago"
        hours < 24L -> "$hours ${plural(hours, "hour")} ago"
        days == 1L -> "yesterday"
        days < 7L -> "$days days ago"
        else -> "on ${shortDate(CalendarStamp.of(timestamp, offsetMinutes))}"
    }
}

/** `3 Mar`, or `3 Mar 2024` once the year stops being obvious. */
fun shortDate(stamp: CalendarStamp, thisYear: Int? = null): String {
    val month = MonthNames.getOrElse(stamp.month - 1) { "?" }
    return if (thisYear != null && stamp.year == thisYear) {
        "${stamp.day} $month"
    } else {
        "${stamp.day} $month ${stamp.year}"
    }
}

/** `3 Mar 2026 at 19:33` — for the one place that shows a backup's full stamp. */
fun longDateTime(stamp: CalendarStamp): String =
    "${shortDate(stamp)} at ${pad2(stamp.hour)}:${pad2(stamp.minute)}"

/**
 * `812 transactions`, `1 note`, `41 workouts`.
 *
 * The map keys are table names, which are a storage detail; showing somebody
 * `workout_sessions: 41` would be showing them plumbing. An unknown table is
 * skipped rather than shown raw, for the same reason.
 */
fun describeCounts(counts: Map<String, Long>): List<String> =
    counts.entries
        .sortedBy { CountOrder.indexOf(it.key).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
        .mapNotNull { (table, count) ->
            val noun = CountNouns[table] ?: return@mapNotNull null
            if (count <= 0L) return@mapNotNull null
            "$count ${plural(count, noun.first, noun.second)}"
        }

/** One line summing up a restore, in the terms a person agreed to. */
fun describeRestore(plan: RestorePlan): String {
    val modules = plan.restoring
    if (modules.isEmpty()) return "Nothing selected"
    val names = modules.joinToString(" and ") { it.label }
    val media = plan.media
    return when {
        media.total == 0 -> "Restores $names"
        media.isComplete -> "Restores $names, with ${media.total} ${plural(media.total.toLong(), "attachment")}"
        else -> "Restores $names — ${media.lostCount} of ${media.total} attachments are missing from this backup"
    }
}

/** Why a module cannot come back, said plainly. */
fun describeProblem(problem: ModuleProblem): String = when (problem) {
    ModuleProblem.NotInBackup -> "Not in this backup"
    is ModuleProblem.NewerSchema ->
        "Made by a newer version of Orbit — update the app to restore this"
    is ModuleProblem.FileMissing -> "Missing from the archive"
    is ModuleProblem.SizeMismatch -> "Damaged — the file is not the size it should be"
    is ModuleProblem.Corrupt -> "Damaged — the file did not survive the trip"
    ModuleProblem.UnreadableFormat -> "This backup is in a format this version cannot read"
}

/** Why the whole restore is refused. */
fun describeBlocker(blocker: RestoreBlocker): String = when (blocker) {
    is RestoreBlocker.NewerFormat ->
        "This backup was made by a newer version of Orbit. Update the app and try again."
    RestoreBlocker.NothingSelected -> "Choose at least one thing to restore."
    RestoreBlocker.NothingRestorable ->
        "Nothing selected can be restored from this backup."
}

/**
 * The second line under the headline — the detail the label leaves out.
 *
 * Every branch says what to do next, because a status line that only reports a
 * condition leaves the person to work out the action themselves, and most
 * people will just close the screen.
 */
fun describeBackupState(state: BackupState, now: Long): String = when (state.health) {
    BackupHealth.NOT_CONNECTED ->
        "Sign in with Google to back up to your Drive"
    BackupHealth.NEVER_BACKED_UP ->
        "Take your first backup and it will appear in your Drive"
    BackupHealth.BACKED_UP ->
        "Last backed up ${formatWhen(state.lastBackupAt, now)}"
    BackupHealth.NEEDS_REAUTH ->
        "Google needs you to allow access to your Drive again"
    BackupHealth.LAST_ATTEMPT_FAILED -> {
        val when_ = formatWhen(state.lastFailureAt, now)
        val why = state.lastFailureMessage?.takeIf { it.isNotBlank() }
        if (why != null) "Failed $when_ — $why" else "The last attempt failed $when_"
    }
}

/** `Keeping the last 5 · 2 will be deleted` — shown before anything is removed. */
fun describeRetention(policy: BackupRetention, plan: RetentionPlan): String = when {
    !plan.deletesAnything -> policy.label
    plan.delete.size == 1 -> "${policy.label} · 1 older backup will be deleted"
    else -> "${policy.label} · ${plan.delete.size} older backups will be deleted"
}

// ----------------------------------------------------------------- internals

private fun plural(count: Long, singular: String, plural: String = singular + "s"): String =
    if (count == 1L) singular else plural

private fun pad2(value: Int): String = if (value < 10) "0$value" else value.toString()

private val MonthNames = listOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)

/** Table name to the word a person would use, singular and plural. */
private val CountNouns: Map<String, Pair<String, String>> = mapOf(
    "accounts" to ("account" to "accounts"),
    "transactions" to ("transaction" to "transactions"),
    "budgets" to ("budget" to "budgets"),
    "categories" to ("category" to "categories"),
    "workout_sessions" to ("workout" to "workouts"),
    "exercises" to ("exercise" to "exercises"),
    "programs" to ("program" to "programs"),
    "food_logs" to ("food entry" to "food entries"),
    "notes" to ("note" to "notes"),
    "channels" to ("channel" to "channels"),
    "attachments" to ("attachment" to "attachments"),
    "events" to ("event" to "events"),
)

/** The order these read best in, which is not alphabetical. */
private val CountOrder = listOf(
    "transactions", "accounts", "budgets", "categories",
    "workout_sessions", "exercises", "programs", "food_logs",
    "notes", "channels", "events", "attachments",
)
