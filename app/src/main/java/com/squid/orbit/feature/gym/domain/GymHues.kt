package com.squid.orbit.feature.gym.domain

/**
 * Programme colours.
 *
 * The same family the Money module uses for categories — pulled to one luminance,
 * held below full saturation — re-declared here rather than imported, because a
 * feature module reaching into another feature module for a constant is how two
 * independent modules quietly become one. If a third module needs the same list,
 * that is the moment it moves into the design system.
 *
 * The order starts on the Gym accent so a new program defaults to the module's own
 * colour rather than to Money's jade.
 */
object GymHues {
    val Terracotta = 0xFFE28560.toInt()
    val Amber = 0xFFDCA85F.toInt()
    val Olive = 0xFFA8C06A.toInt()
    val Teal = 0xFF58C4C9.toInt()
    val Sky = 0xFF6BA8E8.toInt()
    val Periwinkle = 0xFF97A6F5.toInt()
    val Violet = 0xFFAE93EE.toInt()
    val Mauve = 0xFFC48BB0.toInt()
    val Rose = 0xFFDF6A72.toInt()
    val Jade = 0xFF5FD3A6.toInt()
    val Sand = 0xFFC9B183.toInt()
    val Slate = 0xFF8E9BB0.toInt()

    val all = listOf(
        Terracotta, Amber, Olive, Teal, Sky, Periwinkle,
        Violet, Mauve, Rose, Jade, Sand, Slate,
    )

    /**
     * A stable colour for an exercise that has none of its own.
     *
     * Derived from the name so the same movement is the same colour on every
     * screen without needing a column to store it in.
     */
    fun forName(name: String): Int {
        if (name.isEmpty()) return Slate
        val hash = name.fold(0) { acc, c -> acc * 31 + c.code }
        return all[((hash % all.size) + all.size) % all.size]
    }
}
