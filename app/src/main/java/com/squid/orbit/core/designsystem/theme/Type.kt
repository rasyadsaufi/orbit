package com.squid.orbit.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.squid.orbit.R

/**
 * Manrope is bundled as a single variable font file. Compose derives the `wght`
 * variation axis from the [FontWeight] passed to each [Font], so one asset covers
 * the whole ramp (requires API 26+, which is the module's minSdk).
 */
private val Manrope = FontFamily(
    Font(R.font.manrope, FontWeight.Light),
    Font(R.font.manrope, FontWeight.Normal),
    Font(R.font.manrope, FontWeight.Medium),
    Font(R.font.manrope, FontWeight.SemiBold),
    Font(R.font.manrope, FontWeight.Bold),
    Font(R.font.manrope, FontWeight.ExtraBold),
)

/** Text sits optically centred in its line box rather than sagging to the baseline. */
private val TrimmedLineHeight = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

private fun orbitStyle(
    size: Int,
    weight: FontWeight,
    lineHeight: Int,
    tracking: Double = 0.0,
) = TextStyle(
    fontFamily = Manrope,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.em,
    lineHeightStyle = TrimmedLineHeight,
)

/**
 * A deliberately short type ramp. Display sizes are tightly tracked so large text
 * reads as one shape; small labels are loosely tracked so they read as structure.
 */
val OrbitTypography = Typography(
    // "Hi, Owner"
    displaySmall = orbitStyle(size = 36, weight = FontWeight.Bold, lineHeight = 42, tracking = -0.028),
    // Placeholder screen headline
    headlineMedium = orbitStyle(size = 28, weight = FontWeight.Bold, lineHeight = 34, tracking = -0.022),
    // Module card title
    titleLarge = orbitStyle(size = 21, weight = FontWeight.SemiBold, lineHeight = 26, tracking = -0.015),
    titleMedium = orbitStyle(size = 17, weight = FontWeight.SemiBold, lineHeight = 22, tracking = -0.01),
    bodyLarge = orbitStyle(size = 15, weight = FontWeight.Medium, lineHeight = 22),
    // Card supporting line
    bodyMedium = orbitStyle(size = 13, weight = FontWeight.Medium, lineHeight = 18),
    bodySmall = orbitStyle(size = 12, weight = FontWeight.Medium, lineHeight = 16),
    labelLarge = orbitStyle(size = 14, weight = FontWeight.SemiBold, lineHeight = 18, tracking = -0.005),
    labelMedium = orbitStyle(size = 12, weight = FontWeight.SemiBold, lineHeight = 14, tracking = 0.02),
    // Eyebrow / uppercase micro-label
    labelSmall = orbitStyle(size = 11, weight = FontWeight.Bold, lineHeight = 13, tracking = 0.14),
)
