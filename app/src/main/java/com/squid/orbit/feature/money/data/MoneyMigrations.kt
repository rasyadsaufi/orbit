package com.squid.orbit.feature.money.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema history for `orbit-money.db`.
 *
 * Destructive migration was removed when v2 landed — there is real data in this
 * database now. Every future schema change adds a `Migration` here and bumps the
 * version in [MoneyDatabase]; nothing ever drops a table the user has filled.
 *
 * ### 1 → 2 — account capabilities
 *
 * Adds currency, display precision, primary flag, overview inclusion and an
 * updated timestamp to `accounts`. All five are `NOT NULL` with defaults, so
 * existing rows (the seeded `Cash` account, and anything else already created)
 * survive untouched and simply gain sensible values:
 *
 * - `currencyCode` → `MYR`, which is what those balances already were.
 * - `decimalPrecision` → 2, which is how they were already displayed.
 * - `includeInOverview` → 1, so nothing disappears from the home total.
 * - `updatedAt` → back-filled from `createdAt` rather than left at 0.
 * - `isPrimary` → granted to the oldest account, so the app is never in the
 *   "no primary account" state right after an upgrade.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE accounts ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE accounts ADD COLUMN currencyCode TEXT NOT NULL DEFAULT 'MYR'")
        db.execSQL("ALTER TABLE accounts ADD COLUMN decimalPrecision INTEGER NOT NULL DEFAULT 2")
        db.execSQL("ALTER TABLE accounts ADD COLUMN isPrimary INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE accounts ADD COLUMN includeInOverview INTEGER NOT NULL DEFAULT 1")

        db.execSQL("UPDATE accounts SET updatedAt = createdAt")
        db.execSQL(
            """
            UPDATE accounts SET isPrimary = 1
            WHERE id = (SELECT id FROM accounts ORDER BY createdAt ASC, id ASC LIMIT 1)
            """.trimIndent(),
        )
    }
}

/**
 * ### 2 → 3 — manual account ordering
 *
 * Adds `sortOrder` so Accounts Management can reorder the list by hand. Existing
 * rows are numbered 0, 1, 2… in the order they were created, which is exactly
 * the order they were already being displayed in — so the upgrade is invisible
 * until the user drags something.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE accounts ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            """
            UPDATE accounts SET sortOrder = (
                SELECT COUNT(*) FROM accounts AS earlier
                WHERE earlier.createdAt < accounts.createdAt
                   OR (earlier.createdAt = accounts.createdAt AND earlier.id < accounts.id)
            )
            """.trimIndent(),
        )
    }
}

/**
 * ### 3 → 4 — budget types and category rules
 *
 * Adds the expense/savings distinction, the "/ 1 month" period rule, the list of
 * categories that feed a budget automatically, and timestamps.
 *
 * Existing budgets keep their stored window untouched and are all typed
 * `EXPENSE`, which is what they behaved as. The period *rule* is inferred from
 * the window they already have — a span of nine days or fewer must have been the
 * weekly option — so re-opening one in the editor shows something truthful
 * rather than a default that would silently move its end date.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE budgets ADD COLUMN type TEXT NOT NULL DEFAULT 'EXPENSE'")
        db.execSQL("ALTER TABLE budgets ADD COLUMN periodCount INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE budgets ADD COLUMN periodUnit TEXT NOT NULL DEFAULT 'MONTH'")
        db.execSQL("ALTER TABLE budgets ADD COLUMN categoryIds TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE budgets ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE budgets ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")

        db.execSQL(
            """
            UPDATE budgets SET
                periodUnit = CASE WHEN (endEpochDay - startEpochDay) <= 9 THEN 'WEEK' ELSE 'MONTH' END,
                createdAt = CAST(strftime('%s', 'now') AS INTEGER) * 1000,
                updatedAt = CAST(strftime('%s', 'now') AS INTEGER) * 1000
            """.trimIndent(),
        )
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE commitments (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL,
            category TEXT NOT NULL, monthly INTEGER NOT NULL, principal INTEGER,
            archived INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE commitment_payments (
            owner INTEGER NOT NULL, period TEXT NOT NULL, paidDay INTEGER NOT NULL,
            cents INTEGER NOT NULL, PRIMARY KEY(owner, period),
            FOREIGN KEY(owner) REFERENCES commitments(id) ON UPDATE NO ACTION ON DELETE RESTRICT)""")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""ALTER TABLE commitment_payments ADD COLUMN txnId INTEGER
            REFERENCES transactions(id) ON UPDATE NO ACTION ON DELETE RESTRICT""")
        db.execSQL("CREATE UNIQUE INDEX index_commitment_payments_txnId ON commitment_payments(txnId)")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE commitments ADD COLUMN startPeriod TEXT")
        db.execSQL("ALTER TABLE commitments ADD COLUMN stoppedDay INTEGER")
    }
}

internal val MoneyMigrations = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
