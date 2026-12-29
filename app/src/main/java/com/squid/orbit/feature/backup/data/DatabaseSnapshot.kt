package com.squid.orbit.feature.backup.data

import androidx.room.RoomDatabase
import java.io.File
import java.io.IOException

/**
 * Taking a copy of a live database without closing it.
 *
 * ## Why not just copy the file
 *
 * Because in WAL mode the file is not the database. SQLite appends every commit
 * to `orbit-money.db-wal` and only folds it into the main file at a checkpoint,
 * so a plain `copyTo` of `orbit-money.db` produces a database that is missing
 * everything written since the last checkpoint — possibly weeks of it. It looks
 * fine. It opens fine. It is simply an older database than the one on screen,
 * and nobody finds out until the day it is restored.
 *
 * ## Why not close the database first
 *
 * Because the app is running. The screens are subscribed to Room Flows, the
 * repositories hold the instance, and closing it out from under them to take a
 * backup means a backup that crashes the app. A backup has to be something you
 * can do on a Tuesday afternoon without noticing.
 *
 * ## What this does instead
 *
 * 1. `PRAGMA wal_checkpoint(TRUNCATE)` — folds the write-ahead log into the main
 *    file and empties it. After this, the main file *is* the database.
 * 2. Copy it from inside a Room transaction. A transaction holds the write lock,
 *    so no other writer can commit while the bytes are being read — and because
 *    SQLite's automatic checkpoints only happen after a commit, none can fire
 *    mid-copy either.
 *
 * The honest caveat: a write that lands in the gap between step 1 and step 2
 * goes into a fresh write-ahead log and is *not* in the snapshot. That is a
 * backup a few milliseconds older than the moment it was asked for, which is
 * what a backup is. It is never a *corrupt* backup, because WAL writers do not
 * touch the main file at all.
 */
object DatabaseSnapshot {

    /**
     * Copies [database]'s file to [target] and returns it.
     *
     * The database stays open and usable throughout. [target]'s parent directory
     * is created if it is not there.
     */
    fun capture(database: RoomDatabase, target: File): File {
        val helper = database.openHelper.writableDatabase
        val path = helper.path
            ?: throw IOException("that database has no file to copy (is it in memory?)")
        val source = File(path)
        if (!source.isFile) throw IOException("the database file is not where Room said it was")

        // Fold the write-ahead log in. TRUNCATE rather than PASSIVE because
        // PASSIVE gives up silently when a reader is active, which on a running
        // app is most of the time — and a checkpoint that quietly did nothing is
        // exactly the failure this whole function exists to avoid.
        helper.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor ->
            cursor.moveToFirst()
        }

        target.parentFile?.mkdirs()
        target.delete()

        // The explicit `Runnable` is not noise: `runInTransaction` is also
        // overloaded for `Callable<V>`, and a Kotlin lambda whose last
        // expression is a `File` resolves to the wrong one.
        database.runInTransaction(Runnable { source.copyTo(target, overwrite = true) })

        if (!target.isFile || target.length() == 0L) {
            throw IOException("the snapshot of ${source.name} came out empty")
        }
        return target
    }

    /**
     * Row counts for the tables worth naming on a restore screen.
     *
     * These go into the manifest so that "restore this backup" can be answered
     * in terms a person recognises — *812 transactions, 41 workouts, 96 notes* —
     * rather than a file size. They verify nothing; the checksum does that.
     *
     * A table that is not there yields no entry rather than an error, so an
     * older database missing a table added later still produces a manifest.
     */
    fun countRows(database: RoomDatabase, tables: List<String>): Map<String, Long> {
        val helper = database.openHelper.writableDatabase
        val counts = LinkedHashMap<String, Long>()
        for (table in tables) {
            // Table names are compile-time constants from this file's callers,
            // never anything a user typed, but the check costs nothing.
            if (!table.all { it.isLetterOrDigit() || it == '_' }) continue
            runCatching {
                helper.query("SELECT COUNT(*) FROM $table").use { cursor ->
                    if (cursor.moveToFirst()) counts[table] = cursor.getLong(0)
                }
            }
        }
        return counts
    }
}
