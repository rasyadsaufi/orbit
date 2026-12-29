package com.squid.orbit.feature.notes.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema history for `orbit-notes.db`.
 *
 * One extra rule for this module: a migration that drops an `attachments` row
 * must also delete the file it pointed at, or the media directory grows files
 * nothing references. See `NotesMediaStore.orphanedFiles` for the way to find
 * them if that ever happens.
 *
 * `fallbackToDestructiveMigration` is not used here and never will be. This
 * database holds everything the user has written down.
 */

/**
 * Adds the `events` table.
 *
 * Purely additive: nothing existing is touched, so a device with a year of
 * notes in it gains an empty table and loses nothing. A failure mid-migration
 * leaves version 1 intact and Room simply tries again on the next open.
 *
 * ## The DDL is copied, not composed
 *
 * Every statement below is written exactly the way Room's generator writes it —
 * backticked identifiers, `IF NOT EXISTS`, `INTEGER PRIMARY KEY AUTOINCREMENT
 * NOT NULL` for the key, columns in the order the entity declares them, indices
 * named `index_<table>_<column>` in the order the `@Entity` lists them.
 *
 * That exactness is the whole job. Room stores a hash of the schema it expects
 * and compares it on every open: a table that is *functionally* right but
 * differs in a nullability or an index name passes the migration and then throws
 * "Room cannot verify the data integrity" on the next launch, which is a much
 * harder crash to place than a failed migration. This module already has a
 * sibling that learned that lesson — see `BackupMigrations.kt`.
 *
 * ## No foreign key on channelId
 *
 * Deliberately. An event's channel is filing, not ownership: deleting a channel
 * must not delete the interview that was filed under it. The repository nulls
 * the column instead (`detachEventsFromChannels`), which a cascade could not
 * express and a `RESTRICT` would turn into a refusal to delete the channel.
 */
val MIGRATION_NOTES_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `events` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`title` TEXT NOT NULL, " +
                "`eventDate` INTEGER NOT NULL, " +
                "`eventTime` INTEGER, " +
                "`location` TEXT, " +
                "`details` TEXT, " +
                "`channelId` INTEGER, " +
                "`completed` INTEGER NOT NULL, " +
                "`completedAt` INTEGER, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_events_eventDate` ON `events` (`eventDate`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_events_channelId` ON `events` (`channelId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_events_completed` ON `events` (`completed`)")
    }
}

/**
 * Adds the PDF workspace: `pdf_annotations`, `pdf_doc_state`, and one column on
 * `attachments`.
 *
 * ## The one existing table that is touched, and why it is safe
 *
 * `attachments` gains `pageCount`. `ALTER TABLE … ADD COLUMN` with a default
 * does not rewrite rows in SQLite — the default is recorded in the schema and
 * applied on read — so this costs the same whether the table holds four
 * attachments or four thousand, and every existing photo and video keeps its
 * row byte for byte with a 0 in the new column.
 *
 * `DEFAULT 0` is not optional: SQLite refuses to add a `NOT NULL` column to a
 * populated table without one. The entity declares the same default via
 * `@ColumnInfo(defaultValue = "0")`, because Room compares the two and a
 * mismatch here is the failure mode this file's header warns about — a
 * migration that succeeds, followed by "Room cannot verify the data integrity"
 * on the next launch.
 *
 * ## What the new tables do not have
 *
 * No foreign key to `attachments`, consistent with every other relation in this
 * module. A cascade would be tidier right up to the point where it mattered:
 * deleting a PDF must also delete the file Orbit copied in *and* the images
 * annotations placed on its pages, and a database cascade cannot delete a file.
 * One repository transaction that knows the whole job is better than a cascade
 * doing half of it and leaving orphaned megabytes behind — see
 * `NotesRepository.deleteAttachment`.
 *
 * ## No data is created
 *
 * Both new tables start empty, and nothing is derived or back-filled. A device
 * upgrading has no PDFs yet by definition, so there is nothing to convert; the
 * migration is pure DDL and a failure part-way leaves version 2 intact for Room
 * to retry.
 */
val MIGRATION_NOTES_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE `attachments` ADD COLUMN `pageCount` INTEGER NOT NULL DEFAULT 0",
        )

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pdf_annotations` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`attachmentId` INTEGER NOT NULL, " +
                "`pageIndex` INTEGER NOT NULL, " +
                "`kind` TEXT NOT NULL, " +
                "`geometry` TEXT NOT NULL, " +
                "`colorArgb` INTEGER NOT NULL, " +
                "`opacity` REAL NOT NULL, " +
                "`strokeWidth` REAL NOT NULL, " +
                "`text` TEXT, " +
                "`textSize` REAL NOT NULL, " +
                "`imagePath` TEXT, " +
                "`zOrder` INTEGER NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_pdf_annotations_attachmentId` " +
                "ON `pdf_annotations` (`attachmentId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_pdf_annotations_attachmentId_pageIndex` " +
                "ON `pdf_annotations` (`attachmentId`, `pageIndex`)",
        )

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pdf_doc_state` (" +
                "`attachmentId` INTEGER NOT NULL, " +
                "`lastPageIndex` INTEGER NOT NULL, " +
                "`lastZoom` REAL NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`attachmentId`))",
        )
    }
}

/**
 * 3 → 4: a mark can be turned.
 *
 * One column, with a default, so no row is rewritten and every existing
 * annotation reads back as unrotated — which is what it was. Needed because the
 * selection tool can rotate a lasso's contents, and a rectangle, ellipse, text
 * box or image is stored as two opposite corners with nowhere to put an angle.
 *
 * `REAL NOT NULL DEFAULT 0` matches `PdfAnnotation.rotation`'s `Float` with its
 * `@ColumnInfo(defaultValue = "0")`; Room compares the two at startup and will
 * refuse to open the database if they ever drift apart.
 */
val MIGRATION_NOTES_3_4: Migration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE `pdf_annotations` ADD COLUMN `rotation` REAL NOT NULL DEFAULT 0",
        )
    }
}

/**
 * 4 → 5: the PDF editor remembers how it was set up.
 *
 * One new table and **no insert**. A device upgrading has no row, and no row is
 * exactly how the defaults are expressed — `PdfToolSettings` carries none, so
 * the workspace falls back to `PdfToolState()`, which is what every install was
 * already using. An existing user therefore sees no change at all until they
 * move a slider.
 *
 * That is also why there is no `DEFAULT` in this SQL. Putting defaults here
 * would mean two sets of them — these and the ones in `PdfToolState` — drifting
 * apart the first time one is tuned.
 *
 * Nothing existing is touched: no note, annotation, attachment or media file is
 * read or rewritten.
 */
val MIGRATION_NOTES_4_5: Migration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pdf_tool_settings` (" +
                "`id` INTEGER PRIMARY KEY NOT NULL, " +
                "`shape` TEXT NOT NULL, " +
                "`selectMode` TEXT NOT NULL, " +
                "`penColor` INTEGER NOT NULL, " +
                "`penWidth` REAL NOT NULL, " +
                "`penOpacity` REAL NOT NULL, " +
                "`highlighterColor` INTEGER NOT NULL, " +
                "`highlighterWidth` REAL NOT NULL, " +
                "`highlighterOpacity` REAL NOT NULL, " +
                "`eraserRadius` REAL NOT NULL, " +
                "`eraserMode` TEXT NOT NULL, " +
                "`textSize` REAL NOT NULL, " +
                "`textColor` INTEGER NOT NULL, " +
                "`shapeAssist` INTEGER NOT NULL, " +
                "`drawWithFinger` INTEGER NOT NULL, " +
                "`twoFingerUndo` INTEGER NOT NULL, " +
                "`stylusPrimary` TEXT NOT NULL, " +
                "`stylusSecondary` TEXT NOT NULL)",
        )
    }
}

val MIGRATION_NOTES_5_6: Migration = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `notes` ADD COLUMN `replyToNoteId` INTEGER")
    }
}

val MIGRATION_NOTES_6_7: Migration = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE channels ADD COLUMN kind INTEGER NOT NULL DEFAULT 0")
    }
}

internal val NotesMigrations: Array<Migration> = arrayOf(
    MIGRATION_NOTES_1_2,
    MIGRATION_NOTES_2_3,
    MIGRATION_NOTES_3_4,
    MIGRATION_NOTES_4_5,
    MIGRATION_NOTES_5_6,
    MIGRATION_NOTES_6_7,
)
