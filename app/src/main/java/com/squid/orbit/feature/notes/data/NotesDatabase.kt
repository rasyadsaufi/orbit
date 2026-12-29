package com.squid.orbit.feature.notes.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * `orbit-notes.db` — the Notes module's own database file.
 *
 * Third of three, and for the same reason as the second: a schema change in one
 * module must never run a migration across another module's data. Money holds
 * financial history, Gym holds a training log, Notes holds everything the user
 * writes down. Separate files make cross-contamination impossible by
 * construction rather than by care — nothing in this module opens, alters or
 * migrates `orbit-money.db` or `orbit-gym.db`.
 *
 * No destructive fallback, deliberately. Every future schema change adds a
 * `Migration` in `NotesMigrations.kt` and bumps the version here.
 *
 * Version 2 added the `events` table. Nothing that existed at version 1 was
 * altered, so the upgrade is additive and a device carrying a year of writing
 * gains an empty table and loses nothing.
 *
 * Version 3 added the PDF workspace: two new tables, and one new column on
 * `attachments` with a default. Also additive — the column is the only change to
 * an existing table, and an `ALTER TABLE ADD COLUMN` with a default rewrites no
 * rows. A device holding a year of notes and a hundred photos upgrades without
 * touching any of them.
 *
 * Version 4 added `rotation` to `pdf_annotations`, so the selection tool can
 * turn a text box, an image or a shape — all of which are stored as two corners
 * and have nowhere else to keep an angle. One column, one default, no rewrite.
 *
 * Version 5 added `pdf_tool_settings`, so the editor's pen, eraser and input
 * preferences survive closing a document. One empty table — no row means the
 * defaults, which is what every install was already using.
 *
 * Version 6 added the optional original note ID for replies.
 */
@Database(
    entities = [
        Channel::class,
        Note::class,
        Attachment::class,
        Event::class,
        PdfAnnotation::class,
        PdfDocState::class,
        PdfToolSettings::class,
    ],
    version = 7,
    exportSchema = false,
)
@TypeConverters(NotesConverters::class)
abstract class NotesDatabase : RoomDatabase() {

    abstract fun notesDao(): NotesDao

    companion object {
        @Volatile
        private var instance: NotesDatabase? = null

        fun get(context: Context): NotesDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NotesDatabase::class.java,
                    "orbit-notes.db",
                )
                    .addMigrations(*NotesMigrations)
                    .build()
                    .also { instance = it }
            }
    }
}
