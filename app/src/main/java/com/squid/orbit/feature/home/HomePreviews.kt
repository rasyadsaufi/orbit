package com.squid.orbit.feature.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.squid.orbit.core.designsystem.module.OrbitModule
import com.squid.orbit.core.designsystem.module.rememberModuleIdentity
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.core.designsystem.theme.OrbitThemeMode
import com.squid.orbit.core.ui.ModulePlaceholderScreen

/**
 * Review both palettes and the width-constrained tablet layout in Android Studio.
 */

@Preview(name = "Home · dark", widthDp = 411, heightDp = 891)
@Composable
private fun HomeDarkPreview() {
    OrbitTheme(darkTheme = true) {
        HomeScreen(onOpenModule = {}, onOpenBackup = {})
    }
}

@Preview(name = "Home · light", widthDp = 411, heightDp = 891)
@Composable
private fun HomeLightPreview() {
    HomeScreen(onOpenModule = {}, onOpenBackup = {}, mode = OrbitThemeMode.LIGHT)
}

@Preview(name = "Home · wide", widthDp = 840, heightDp = 620)
@Composable
private fun HomeWidePreview() {
    OrbitTheme(darkTheme = true) {
        HomeScreen(onOpenModule = {}, onOpenBackup = {})
    }
}

@Preview(name = "Placeholder · Gym", widthDp = 411, heightDp = 891)
@Composable
private fun PlaceholderPreview() {
    OrbitTheme(darkTheme = true) {
        ModulePlaceholderScreen(
            identity = rememberModuleIdentity(OrbitModule.Gym),
            planned = listOf("Workouts", "Exercises", "Sets & reps", "Progress"),
            onBack = {},
        )
    }
}
