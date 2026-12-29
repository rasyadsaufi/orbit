package com.squid.orbit.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Orbit does not use Material's colour roles directly in feature code.
 *
 * Instead the app works against a small, opinionated set of semantic colours that
 * describe the layered-surface language. The dark palette is the tuned one: Orbit
 * is a night-mode app first.
 *
 * ## The tonal ladder (dark)
 *
 * Hierarchy has to survive with the outlines switched off, so every step is a real
 * luminance step rather than a border:
 *
 * ```
 * backgroundBottom  #090B0F   the page, deepest point
 * backgroundTop     #12151B   the page, lit point
 * surface           #14181F   card, bottom of its gradient
 * surfaceRaised     #1E2430   card, top of its gradient
 * surfaceElevated   #2E3545   icon tiles, chips, the back button
 * ```
 *
 * Each rung is roughly a 1.25:1 luminance step on its neighbour — small in
 * absolute terms, but on a dark panel that is a clearly visible change of plane.
 *
 * Nothing is `#000000`: pure black kills the sense of a lit room and makes the
 * accents look like they are floating in a void. The foundation is a cool graphite
 * — blue-black rather than neutral grey — so accent light reads as warm or cool
 * against it.
 */
@Immutable
data class OrbitColors(
    val isDark: Boolean,
    /** Page background, lit end of the vertical wash. */
    val backgroundTop: Color,
    /** Page background, middle stop — keeps the wash from banding. */
    val backgroundMid: Color,
    /** Page background, deepest point. */
    val backgroundBottom: Color,
    /** Card colour at the bottom of its gradient. */
    val surface: Color,
    /** Card colour at the top of its gradient — one tonal step up. */
    val surfaceRaised: Color,
    /** Inner surfaces that sit *on* a card: icon tiles, chips, the back button. */
    val surfaceElevated: Color,
    /** Pressed-state tint layered over a surface. */
    val surfacePressed: Color,
    /** Quiet 1dp outlines and motif guides. */
    val hairline: Color,
    /** Outlines that have to carry hierarchy on their own. */
    val hairlineStrong: Color,
    /** Bottom-of-card shade that seats a surface without a drop shadow. */
    val seatShade: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val money: Color,
    val gym: Color,
    val notes: Color,
    /** Money in. Same jade as the Money module so the two read as one idea. */
    val income: Color,
    /** Money out. A muted rose — clearly not the Gym terracotta, never alarm-red. */
    val expense: Color,
    /** Strength multiplier for ambient background glows. */
    val ambientStrength: Float,
)

/*
 * Module accents.
 *
 * Each is luminous enough to read as light on a dark surface (all three clear 5:1
 * against `surfaceRaised`) but deliberately held below full saturation — the line
 * between "premium" and "gaming dashboard" is chroma, not brightness.
 */
private val MoneyDark = Color(0xFF5FD3A6) // jade
private val GymDark = Color(0xFFE28560) // terracotta
private val NotesDark = Color(0xFF97A6F5) // periwinkle

private val MoneyLight = Color(0xFF0E9C73)
private val GymLight = Color(0xFFC55F36)
private val NotesLight = Color(0xFF4B5FD6)

val OrbitDarkColors = OrbitColors(
    isDark = true,
    backgroundTop = Color(0xFF12151B),
    backgroundMid = Color(0xFF0D1015),
    backgroundBottom = Color(0xFF090B0F),
    surface = Color(0xFF14181F),
    surfaceRaised = Color(0xFF1E2430),
    surfaceElevated = Color(0xFF2E3545),
    surfacePressed = Color(0x12FFFFFF),
    hairline = Color(0x14FFFFFF),
    hairlineStrong = Color(0x21FFFFFF),
    seatShade = Color(0x33000000),
    // 12.9:1 on a card — near-white, softened off pure #FFFFFF
    textPrimary = Color(0xFFE8EBF2),
    // 6.8:1 — muted cool grey, still comfortably readable
    textSecondary = Color(0xFFA6AEBE),
    // 4.8:1 — quiet, but never below the 4.5 AA floor
    textTertiary = Color(0xFF8892A4),
    money = MoneyDark,
    gym = GymDark,
    notes = NotesDark,
    income = MoneyDark,
    expense = Color(0xFFDF6A72),
    ambientStrength = 1f,
)

val OrbitLightColors = OrbitColors(
    isDark = false,
    backgroundTop = Color(0xFFF8F8FB),
    backgroundMid = Color(0xFFF3F3F7),
    backgroundBottom = Color(0xFFEDEDF2),
    surface = Color(0xFFFFFFFF),
    surfaceRaised = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF3F4F8),
    surfacePressed = Color(0x0D000000),
    hairline = Color(0x14101218),
    hairlineStrong = Color(0x22101218),
    seatShade = Color(0x0A000000),
    textPrimary = Color(0xFF12141A),
    textSecondary = Color(0xFF545B6B),
    textTertiary = Color(0xFF838A99),
    money = MoneyLight,
    gym = GymLight,
    notes = NotesLight,
    income = MoneyLight,
    expense = Color(0xFFC2444D),
    ambientStrength = 0.4f,
)
