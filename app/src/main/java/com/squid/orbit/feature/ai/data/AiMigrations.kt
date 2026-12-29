package com.squid.orbit.feature.ai.data

import androidx.room.migration.Migration

/**
 * Migrations for `orbit-ai.db`.
 *
 * Empty, because this database has only ever had one version. The array exists
 * anyway, wired into [AiDatabase] from the first release, so that the *shape*
 * of adding a migration is already in place — the version after this one is a
 * new `Migration` object and a bumped number, not a decision about how this
 * module handles schema change.
 *
 * There is no `fallbackToDestructiveMigration` here any more than in the other
 * four. This database holds less than the others, but "we deleted your settings
 * because upgrading was inconvenient" is not a thing this project does to
 * anyone.
 */
internal val AiMigrations: Array<Migration> = emptyArray()
