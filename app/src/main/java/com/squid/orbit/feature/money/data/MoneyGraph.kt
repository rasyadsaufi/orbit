package com.squid.orbit.feature.money.data

import android.content.Context

/**
 * Manual dependency wiring for the Money module.
 *
 * One object graph, two lazily-created singletons. A DI framework would be three
 * more dependencies and a build-time processor to hand back the same instance.
 * If a second module ever needs the same repository, this is where it moves to.
 */
object MoneyGraph {

    @Volatile
    private var repo: MoneyRepository? = null

    fun repository(context: Context): MoneyRepository =
        repo ?: synchronized(this) {
            repo ?: MoneyRepository(MoneyDatabase.get(context)).also { repo = it }
        }
}
