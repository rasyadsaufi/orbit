package com.squid.orbit.feature.notes.data

import android.content.Context

/**
 * Manual dependency wiring for the Notes module, mirroring `MoneyGraph` and
 * `GymGraph`.
 *
 * Three modules, three graphs, three databases. None of them can reach another's
 * data even by accident, which is the point.
 *
 * The application context is held rather than an activity's, because the
 * repository outlives any screen and uses it only to reach the app's own files
 * directory.
 */
object NotesGraph {

    @Volatile
    private var repo: NotesRepository? = null

    fun repository(context: Context): NotesRepository {
        val app = context.applicationContext
        return repo ?: synchronized(this) {
            repo ?: NotesRepository(NotesDatabase.get(app), app).also { repo = it }
        }
    }
}
