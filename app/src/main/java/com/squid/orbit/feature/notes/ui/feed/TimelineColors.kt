package com.squid.orbit.feature.notes.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.squid.orbit.core.designsystem.theme.OrbitTheme

@Composable
internal fun timelineSecondary() =
    if (OrbitTheme.colors.isDark) Color(0xFFAAAAAA) else Color(0xFF666666)

@Composable
internal fun timelineDivider() =
    if (OrbitTheme.colors.isDark) Color(0xFF484848) else Color(0xFFD8D5CB)
