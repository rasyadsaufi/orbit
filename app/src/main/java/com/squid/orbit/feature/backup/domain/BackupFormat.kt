package com.squid.orbit.feature.backup.domain

/**
 * What an Orbit backup *is*, as a shape on disk.
 *
 * ## The archive
 *
 * A backup is an ordinary ZIP file. Not a custom container, not an encrypted
 * blob — a zip, because the person who made it should be able to open it in
 * Drive, in Files, on a laptop, in five years, without Orbit's help. A backup
 * you can only read with the app that wrote it is a backup that dies with the
 * app.
 *
 * ```
 * OrbitBackup_2026-09-25_203500.zip
 *   databases/orbit-money.db
 *   databases/orbit-gym.db
 *   databases/orbit-notes.db
 *   media/notes/images/…
 *   media/notes/videos/…
 *   media/notes/thumbs/…
 *   orbit-backup.json          ← the manifest: what this archive claims to hold
 * ```
 *
 * The manifest is written **last**, which looks wrong and is not. It records a
 * checksum of every other entry, so it cannot be written until they have been;
 * writing it first would mean reading every database and every photo twice —
 * once to hash, once to store — and on a phone with a few hundred megabytes of
 * notes media that is a real minute of someone's life. Position costs nothing
 * to read back, because a zip's index lives at the end of the file anyway:
 * `ZipFile` opens the manifest by name without touching the rest.
 *
 * ## Versions, and which way they may differ
 *
 * Two numbers travel with every backup, and they answer different questions:
 *
 * - [FormatVersion] — the layout above. A backup whose format version is
 *   *higher* than this build understands is refused outright: it was written by
 *   a newer Orbit, and guessing at a layout you have never seen is how a restore
 *   quietly drops a directory nobody notices for a month.
 * - each module's Room schema version — a backup whose schema is *older* is
 *   fine, because Room's migrations run forward when the restored file is
 *   opened, and every migration in this project is non-destructive. A backup
 *   whose schema is *newer* is refused for the same reason as above.
 *
 * So: older is welcome, newer is refused. That asymmetry is the whole rule.
 */
enum class BackupModule(
    val key: String,
    val label: String,
    val databaseName: String,
    val currentSchemaVersion: Int,
) {
    MONEY("money", "Money", "orbit-money.db", currentSchemaVersion = 7),
    GYM("gym", "Gym", "orbit-gym.db", currentSchemaVersion = 5),
    NOTES("notes", "Notes", "orbit-notes.db", currentSchemaVersion = 7),
    ;

    /** Where this module's database sits inside the archive. */
    val archivePath: String get() = "${BackupFormat.DatabaseDirectory}/$databaseName"

    companion object {
        /**
         * The module with this key, or null.
         *
         * Null rather than an exception because an unknown key in a manifest is
         * not corruption — it is a module a later Orbit added, and the honest
         * response is "this build cannot restore that part", not "this file is
         * broken".
         */
        fun fromKey(key: String): BackupModule? = entries.firstOrNull { it.key == key }
    }
}

object BackupFormat {

    /**
     * The archive layout version. Bump this only when the *shape* changes —
     * a new directory, a renamed manifest, a different media root — never for a
     * Room schema change, which has its own number per module.
     */
    const val FormatVersion = 1

    const val ManifestFileName = "orbit-backup.json"
    const val DatabaseDirectory = "databases"
    const val MediaDirectory = "media"

    /** Notes media keeps the same relative paths it has on the device. */
    const val NotesMediaDirectory = "$MediaDirectory/notes"

    /** On-device root that [NotesMediaDirectory] mirrors: `filesDir/notes_media`. */
    const val NotesMediaLocalDirectory = "notes_media"

    const val FileExtension = ".zip"
    const val FileNamePrefix = "OrbitBackup_"

    /** MIME type used when handing the archive to Drive or a share sheet. */
    const val MimeType = "application/zip"

    /**
     * The folder backups live in, at the top of the person's Drive.
     *
     * A plain, visible, named folder — not Drive's hidden app-data area. A
     * backup you cannot see, open, copy to a laptop or hand to another app is
     * not really yours, and the whole point of a portable ZIP is that it
     * outlives the app that wrote it.
     */
    const val DriveFolderName = "Orbit Backups"

    /**
     * Archive path for one notes attachment.
     *
     * `Attachment.relativePath` is already relative to `notes_media` — which is
     * lucky, because a backup full of `/data/user/0/com.squid.orbit/…` would be
     * a backup that only restores onto the exact phone that made it.
     */
    fun notesMediaPath(relativePath: String): String =
        "$NotesMediaDirectory/${relativePath.trimStart('/')}"

    /** The `relativePath` an archive entry under [NotesMediaDirectory] maps back to. */
    fun notesMediaRelativePath(archivePath: String): String? =
        if (archivePath.startsWith("$NotesMediaDirectory/")) {
            archivePath.removePrefix("$NotesMediaDirectory/").takeIf { it.isNotEmpty() }
        } else {
            null
        }

    /**
     * Whether an entry name from an archive may be written to disk.
     *
     * Zip entries are attacker-controlled the moment a backup can come from
     * anywhere but this app — a file called `../../../shared_prefs/x` unpacks
     * *outside* the directory you gave it, on every naive extractor ever
     * written. This is the one check standing between a restore and that, so it
     * is deliberately paranoid: relative only, no `..` segment anywhere, no
     * backslashes (which Windows-made zips use and Android does not split on),
     * no empty or dotted segments, no drive letters.
     */
    fun isSafeArchivePath(path: String): Boolean {
        if (path.isEmpty() || path.length > 512) return false
        if (path.startsWith('/') || path.startsWith('\\')) return false
        if (path.contains('\\')) return false
        if (path.contains('\u0000')) return false
        if (path.length >= 2 && path[1] == ':') return false
        val segments = path.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return false
        return true
    }

    /**
     * File name for a backup taken at [timestampMillis], in [offsetMinutes] from
     * UTC — the device's own offset, so the name reads as the moment the person
     * remembers, not a UTC time that is an hour off their evening.
     *
     * Lexical order matches chronological order, which is what makes a Drive
     * folder listing sort itself and what retention leans on when a manifest
     * cannot be read.
     */
    fun backupFileName(timestampMillis: Long, offsetMinutes: Int = 0): String {
        val stamp = CalendarStamp.of(timestampMillis, offsetMinutes)
        return buildString {
            append(FileNamePrefix)
            append(pad4(stamp.year))
            append('-')
            append(pad2(stamp.month))
            append('-')
            append(pad2(stamp.day))
            append('_')
            append(pad2(stamp.hour))
            append(pad2(stamp.minute))
            append(pad2(stamp.second))
            append(FileExtension)
        }
    }

    /**
     * The local wall-clock stamp encoded in a backup file name, or null.
     *
     * Used only as a fallback: the manifest's `createdAt` is the authority on
     * when a backup was taken, and a file anyone can rename is not.
     */
    fun parseBackupFileName(name: String): CalendarStamp? {
        if (!name.startsWith(FileNamePrefix) || !name.endsWith(FileExtension)) return null
        val core = name.removePrefix(FileNamePrefix).removeSuffix(FileExtension)
        // yyyy-MM-dd_HHmmss
        if (core.length != 17) return null
        val separators = setOf(4, 7, 10)
        if (core[4] != '-' || core[7] != '-' || core[10] != '_') return null
        if (core.withIndex().any { (i, c) -> i !in separators && !c.isDigit() }) return null
        val stamp = CalendarStamp(
            year = core.substring(0, 4).toInt(),
            month = core.substring(5, 7).toInt(),
            day = core.substring(8, 10).toInt(),
            hour = core.substring(11, 13).toInt(),
            minute = core.substring(13, 15).toInt(),
            second = core.substring(15, 17).toInt(),
        )
        return stamp.takeIf { it.isPlausible }
    }

    private fun pad2(value: Int): String = if (value < 10) "0$value" else value.toString()

    private fun pad4(value: Int): String = value.toString().padStart(4, '0')
}

/**
 * A local wall-clock instant, broken into the fields a file name needs.
 *
 * Deliberately not `java.time`: this is arithmetic on an epoch offset, it is the
 * same on every device, and keeping it plain means the naming and grouping rules
 * are exercised by the same tests that run everything else here.
 */
data class CalendarStamp(
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
) {
    val isPlausible: Boolean
        get() = year in 2000..9999 &&
            month in 1..12 &&
            day in 1..daysInMonth(year, month) &&
            hour in 0..23 &&
            minute in 0..59 &&
            second in 0..59

    /** `2026-09-25`, the grain retention groups a "daily" backup by. */
    val dayKey: String get() = "%04d-%02d-%02d".format(year, month, day)

    /**
     * Back to an epoch timestamp, reading these fields as a clock [offsetMinutes]
     * from UTC.
     *
     * Used when the only thing known about a backup is its file name, which
     * carries no offset — so the default reading is UTC and the result can be an
     * hour or thirteen away from the instant the backup was really taken. That is
     * fine for the one job it has, which is putting a folder listing in order:
     * every name from one device shares one offset, so the ordering is right even
     * when the absolute value is not.
     */
    fun toEpochMillis(offsetMinutes: Int = 0): Long {
        var days = 0L
        for (y in 1970 until year) days += if (isLeapYear(y)) 366 else 365
        for (m in 1 until month) days += daysInMonth(year, m)
        days += day - 1
        val local = ((days * 24 + hour) * 60 + minute) * 60_000L + second * 1000L
        return local - offsetMinutes * 60_000L
    }

    companion object {
        fun of(timestampMillis: Long, offsetMinutes: Int = 0): CalendarStamp {
            val local = timestampMillis + offsetMinutes * 60_000L
            var days = Math.floorDiv(local, 86_400_000L)
            var remainder = Math.floorMod(local, 86_400_000L) / 1000L

            val hour = (remainder / 3600).toInt()
            remainder %= 3600
            val minute = (remainder / 60).toInt()
            val second = (remainder % 60).toInt()

            // Civil-from-days, counting from 1970-01-01.
            var year = 1970
            while (true) {
                val length = if (isLeapYear(year)) 366 else 365
                if (days >= length) {
                    days -= length
                    year++
                } else if (days < 0) {
                    year--
                    days += if (isLeapYear(year)) 366 else 365
                } else {
                    break
                }
            }
            var month = 1
            while (days >= daysInMonth(year, month)) {
                days -= daysInMonth(year, month)
                month++
            }
            return CalendarStamp(year, month, (days + 1).toInt(), hour, minute, second)
        }
    }
}

internal fun isLeapYear(year: Int): Boolean =
    (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

internal fun daysInMonth(year: Int, month: Int): Int = when (month) {
    1, 3, 5, 7, 8, 10, 12 -> 31
    4, 6, 9, 11 -> 30
    2 -> if (isLeapYear(year)) 29 else 28
    else -> 30
}
