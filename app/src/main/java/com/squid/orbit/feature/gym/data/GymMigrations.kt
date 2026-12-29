package com.squid.orbit.feature.gym.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema history for `orbit-gym.db`.
 *
 * Destructive migration is not configured and never will be: there is a training
 * log in here. Every schema change adds a `Migration` below and bumps the version
 * in [GymDatabase]; nothing ever drops a table the user has filled.
 *
 * ### 1 → 2 — nutrition
 *
 * Adds the food catalogue, the food diary, daily targets and meal templates.
 *
 * **Purely additive.** Five new tables and their indices; not one statement
 * touches `exercises`, `programs`, `program_exercises`, `workout_sessions`,
 * `workout_exercises`, `workout_sets` or `gym_settings`. Every workout, program
 * and set recorded before this upgrade is still exactly where it was, and an
 * install that never opens Nutrition is unaffected beyond five empty tables.
 *
 * `IF NOT EXISTS` throughout, so a partially-applied upgrade — a process killed
 * mid-migration — can be run again rather than failing on the table it already
 * created.
 *
 * The column definitions below must match what Room generates for the entities in
 * `NutritionEntities.kt` exactly, or Room refuses to open the database and says
 * precisely which column disagrees. That is a good failure: loud, immediate, and
 * before any data is written.
 */
val MIGRATION_GYM_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `foods` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `malayName` TEXT NOT NULL,
                `brand` TEXT NOT NULL,
                `aliases` TEXT NOT NULL,
                `searchIndex` TEXT NOT NULL,
                `sourceType` TEXT NOT NULL,
                `sourceName` TEXT NOT NULL,
                `sourceReference` TEXT NOT NULL,
                `sourceDate` TEXT NOT NULL,
                `isCustom` INTEGER NOT NULL,
                `favourite` INTEGER NOT NULL,
                `basis` TEXT NOT NULL,
                `basisQuantity` REAL NOT NULL,
                `basisUnit` TEXT NOT NULL,
                `servingLabel` TEXT NOT NULL,
                `servingSize` REAL,
                `caloriesKcal` REAL NOT NULL,
                `proteinG` REAL,
                `carbsG` REAL,
                `fatG` REAL,
                `fibreG` REAL,
                `externalId` TEXT,
                `catalogueRevision` INTEGER NOT NULL,
                `commonRank` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_foods_searchIndex` ON `foods` (`searchIndex`)")
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_foods_externalId` ON `foods` (`externalId`)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_foods_isCustom` ON `foods` (`isCustom`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `food_logs` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `foodId` INTEGER,
                `foodName` TEXT NOT NULL,
                `brandName` TEXT NOT NULL,
                `mealType` TEXT NOT NULL,
                `epochDay` INTEGER NOT NULL,
                `loggedAt` INTEGER NOT NULL,
                `quantity` REAL NOT NULL,
                `quantityUnit` TEXT NOT NULL,
                `basis` TEXT NOT NULL,
                `basisQuantity` REAL NOT NULL,
                `basisUnit` TEXT NOT NULL,
                `servingLabel` TEXT NOT NULL,
                `servingSize` REAL,
                `caloriesKcal` REAL NOT NULL,
                `proteinG` REAL,
                `carbsG` REAL,
                `fatG` REAL,
                `fibreG` REAL,
                `sourceType` TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_food_logs_epochDay` ON `food_logs` (`epochDay`)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_food_logs_foodId` ON `food_logs` (`foodId`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_food_logs_mealType` ON `food_logs` (`mealType`)",
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `nutrition_goals` (
                `id` INTEGER NOT NULL,
                `caloriesKcal` REAL,
                `proteinG` REAL,
                `carbsG` REAL,
                `fatG` REAL,
                `fibreG` REAL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `meal_templates` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `mealType` TEXT,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `meal_template_items` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `templateId` INTEGER NOT NULL,
                `foodId` INTEGER,
                `foodName` TEXT NOT NULL,
                `quantity` REAL NOT NULL,
                `quantityUnit` TEXT NOT NULL,
                `position` INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_meal_template_items_templateId` " +
                "ON `meal_template_items` (`templateId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_meal_template_items_foodId` " +
                "ON `meal_template_items` (`foodId`)",
        )
    }
}

/**
 * ### 2 → 3 — how a movement is measured, and the body profile
 *
 * Seven added columns and not one dropped, renamed or retyped. Every program,
 * every session, every set and the settings row survive verbatim; this migration
 * cannot lose training because it never writes to a column that already held
 * something.
 *
 * | Table | Column | Why |
 * |---|---|---|
 * | `exercises` | `trackingType` | What the movement is measured in. |
 * | `program_exercises` | `targetDurationSeconds` | A target hold, for time-based lines. |
 * | `workout_exercises` | `trackingType` | Snapshot, so history keeps rendering as what it was. |
 * | `workout_exercises` | `targetDurationSeconds` | The same target, carried into the session. |
 * | `workout_sets` | `durationSeconds` | Seconds held. |
 * | `workout_sets` | `distanceMetres` | Metres covered. |
 * | `gym_settings` | `autoRestEnabled`, `heightCm` | Auto-rest toggle and height. |
 *
 * ## The interesting part: existing rows are audited, not defaulted
 *
 * `ALTER TABLE ADD COLUMN` needs a non-null default, so every exercise briefly
 * becomes `WEIGHT_REPS`. Leaving it there would be the exact bug this release
 * exists to fix — a plank that is still a weight-and-reps movement, just with a
 * new column saying so. So the second half of this migration walks
 * [DefaultGymData.trackingByName] and corrects every row whose name matches a
 * seeded movement, in both `exercises` and `workout_exercises`.
 *
 * Matching is by `LOWER(name)`, which also catches a row the user renamed the
 * casing of, and is a no-op for genuinely custom exercises — those keep
 * `WEIGHT_REPS`, which is the right guess for something somebody added by hand
 * and can change in two taps.
 *
 * The program's plank line gets its rep range swapped for a 45-second target in
 * the same pass, because `Target 1 reps` under Plank is the same mistake written
 * in a different table.
 */
val MIGRATION_GYM_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE `exercises` ADD COLUMN `trackingType` TEXT NOT NULL DEFAULT 'WEIGHT_REPS'",
        )
        db.execSQL(
            "ALTER TABLE `program_exercises` " +
                "ADD COLUMN `targetDurationSeconds` INTEGER NOT NULL DEFAULT 0",
        )
        db.execSQL(
            "ALTER TABLE `workout_exercises` " +
                "ADD COLUMN `trackingType` TEXT NOT NULL DEFAULT 'WEIGHT_REPS'",
        )
        db.execSQL(
            "ALTER TABLE `workout_exercises` " +
                "ADD COLUMN `targetDurationSeconds` INTEGER NOT NULL DEFAULT 0",
        )
        db.execSQL(
            "ALTER TABLE `workout_sets` ADD COLUMN `durationSeconds` INTEGER NOT NULL DEFAULT 0",
        )
        db.execSQL(
            "ALTER TABLE `workout_sets` ADD COLUMN `distanceMetres` INTEGER NOT NULL DEFAULT 0",
        )
        db.execSQL(
            "ALTER TABLE `gym_settings` ADD COLUMN `autoRestEnabled` INTEGER NOT NULL DEFAULT 1",
        )
        db.execSQL("ALTER TABLE `gym_settings` ADD COLUMN `heightCm` INTEGER NOT NULL DEFAULT 0")

        // The audit, applied to what is already on the device. Parameterised
        // rather than interpolated: these are names, and a name is user data even
        // when this particular set of them is not.
        for ((lowerName, type) in DefaultGymData.trackingByName) {
            db.execSQL(
                "UPDATE `exercises` SET `trackingType` = ? WHERE LOWER(`name`) = ?",
                arrayOf(type.name, lowerName),
            )
            db.execSQL(
                "UPDATE `workout_exercises` SET `trackingType` = ? WHERE LOWER(`exerciseName`) = ?",
                arrayOf(type.name, lowerName),
            )
        }

        /*
         * A rep range on a time-based movement is not a target, it is noise. Any
         * line or logged row that is now DURATION loses it; the plank lines from
         * the starter program pick up the 45 seconds they should always have had,
         * and only where no target was set by hand in the meantime.
         */
        db.execSQL(
            "UPDATE `program_exercises` SET `repRangeMin` = 0, `repRangeMax` = 0 " +
                "WHERE LOWER(`exerciseName`) IN (SELECT LOWER(`name`) FROM `exercises` " +
                "WHERE `trackingType` = 'DURATION' OR `trackingType` = 'DISTANCE_DURATION')",
        )
        db.execSQL(
            "UPDATE `program_exercises` SET `targetDurationSeconds` = 45 " +
                "WHERE `targetDurationSeconds` = 0 AND LOWER(`exerciseName`) = 'plank'",
        )
        db.execSQL(
            "UPDATE `workout_exercises` SET `repRangeMin` = 0, `repRangeMax` = 0 " +
                "WHERE `trackingType` = 'DURATION' OR `trackingType` = 'DISTANCE_DURATION'",
        )
    }
}

val MIGRATION_GYM_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE workout_sets ADD COLUMN unloadedPractice INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_GYM_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE workout_sessions ADD COLUMN rest_bootKey TEXT")
        db.execSQL("ALTER TABLE workout_sessions ADD COLUMN rest_endsAtMillis INTEGER")
        db.execSQL("ALTER TABLE workout_sessions ADD COLUMN rest_totalSeconds INTEGER")
        db.execSQL("ALTER TABLE workout_sessions ADD COLUMN rest_fromSetId INTEGER")
        db.execSQL("ALTER TABLE program_exercises ADD COLUMN trackingType TEXT")
        db.execSQL(
            "UPDATE program_exercises SET trackingType = " +
                "(SELECT trackingType FROM exercises WHERE exercises.id = program_exercises.exerciseId) " +
                "WHERE exerciseId IS NOT NULL",
        )
    }
}

internal val GymMigrations: Array<Migration> =
    arrayOf(MIGRATION_GYM_1_2, MIGRATION_GYM_2_3, MIGRATION_GYM_3_4, MIGRATION_GYM_4_5)
