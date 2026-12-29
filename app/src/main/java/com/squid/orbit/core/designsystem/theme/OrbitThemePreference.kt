package com.squid.orbit.core.designsystem.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

enum class OrbitThemeMode(val label: String) {
    LIGHT("Light"),
    DARK("Dark"),
    SYSTEM("Follow system");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        LIGHT -> false
        DARK -> true
        SYSTEM -> systemDark
    }

    companion object {
        fun fromPreference(value: String?) = entries.firstOrNull { it.name == value } ?: DARK
    }
}

@Composable
fun HomeAppearance(content: @Composable (OrbitThemeMode, (OrbitThemeMode) -> Unit) -> Unit) {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { context.getSharedPreferences("orbit_appearance", Context.MODE_PRIVATE) }
    var mode by remember(preferences) { mutableStateOf(OrbitThemeMode.fromPreference(preferences.getString("theme", null))) }
    content(mode) { chosen ->
        preferences.edit().putString("theme", chosen.name).apply()
        mode = chosen
    }
}
