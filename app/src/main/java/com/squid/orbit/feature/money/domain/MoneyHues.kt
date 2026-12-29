package com.squid.orbit.feature.money.domain

/**
 * Category and account colours.
 *
 * Twelve hues, all pulled to a similar luminance and held well below full
 * saturation, so a grid of them reads as one family on graphite instead of a bag
 * of sweets. They are only ever used as a tint behind an icon or as a small dot —
 * never as a surface fill.
 */
object OrbitHues {
    val Jade = 0xFF5FD3A6.toInt()
    val Teal = 0xFF58C4C9.toInt()
    val Sky = 0xFF6BA8E8.toInt()
    val Periwinkle = 0xFF97A6F5.toInt()
    val Violet = 0xFFAE93EE.toInt()
    val Mauve = 0xFFC48BB0.toInt()
    val Rose = 0xFFDF6A72.toInt()
    val Coral = 0xFFE28560.toInt()
    val Amber = 0xFFDCA85F.toInt()
    val Olive = 0xFFA8C06A.toInt()
    val Sand = 0xFFC9B183.toInt()
    val Slate = 0xFF8E9BB0.toInt()

    val all = listOf(
        Jade, Teal, Sky, Periwinkle, Violet, Mauve,
        Rose, Coral, Amber, Olive, Sand, Slate,
    )
}
