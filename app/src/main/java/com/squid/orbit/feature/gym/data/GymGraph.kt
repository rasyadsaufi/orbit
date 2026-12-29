package com.squid.orbit.feature.gym.data

import android.content.Context
import android.provider.Settings
import java.util.UUID

/**
 * Manual dependency wiring for the Gym module, mirroring `MoneyGraph`.
 *
 * One object graph, one lazily-created singleton, no framework. Gym and Money keep
 * separate graphs because they keep separate databases — neither module can reach
 * the other's data even by accident.
 */
object GymGraph {

    @Volatile
    private var repo: GymRepository? = null

    @Volatile
    private var nutrition: NutritionRepository? = null

    fun repository(context: Context): GymRepository =
        repo ?: synchronized(this) {
            repo ?: GymRepository(GymDatabase.get(context), bootKey(context)).also { repo = it }
        }

    private fun bootKey(context: Context): String {
        val resolver = context.contentResolver
        val boot = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, -1)
        val device = Settings.Secure.getString(resolver, Settings.Secure.ANDROID_ID)
        if (boot < 0 || device.isNullOrBlank()) return UUID.randomUUID().toString()
        // Scope the persisted marker to this app/device without storing the ID itself.
        val bytes = java.security.MessageDigest.getInstance("SHA-256")
            .digest((device + ":" + boot).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * The nutrition half.
     *
     * One database, two repositories: training and food share a file because they
     * are one subject, but they share no code, so keeping them apart means a
     * change to one cannot break the other. The application context is held
     * because the food catalogue lives in the app's assets.
     */
    fun nutritionRepository(context: Context): NutritionRepository {
        val app = context.applicationContext
        return nutrition ?: synchronized(this) {
            nutrition ?: NutritionRepository(GymDatabase.get(app), app).also { nutrition = it }
        }
    }
}
