package com.squid.orbit.ask

import android.content.Context

internal class CloudAskPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("orbit_ask_preferences", Context.MODE_PRIVATE)

    var cloudMode: Boolean
        get() = prefs.getBoolean("cloud_mode", false)
        set(value) { prefs.edit().putBoolean("cloud_mode", value).apply() }

    var consent: Boolean
        get() = prefs.getBoolean("question_consent_v1", false)
        set(value) { prefs.edit().putBoolean("question_consent_v1", value).apply() }
}
