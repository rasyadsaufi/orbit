package com.squid.orbit.feature.money.domain

import kotlin.math.roundToInt

/**
 * The pixel geometry behind the line charts.
 *
 * Deliberately plain Kotlin with no Compose types: this is the arithmetic that
 * decides *which point you tapped* and *where the tooltip sits*, and getting it
 * wrong is invisible in a screenshot but obvious in the hand. Keeping it here
 * means it can be executed and asserted rather than eyeballed on a device.
 *
 * Every chart surface goes through these functions, so the line, the selection
 * marker and the tooltip cannot end up using three slightly different mappings.
 */

/** Horizontal gap between two adjacent points across a plot [width] px wide. */
fun chartStepX(count: Int, width: Float): Float =
    if (count > 1) width / (count - 1) else width

/** x of point [index]. The first point sits on the left edge, the last on the right. */
fun chartX(index: Int, count: Int, width: Float): Float =
    index * chartStepX(count, width)

/**
 * y for [value]. Larger values sit higher, so the mapping is inverted against the
 * canvas' top-left origin.
 */
fun chartY(value: Long, minValue: Long, span: Long, height: Float): Float {
    val safeSpan = span.coerceAtLeast(1L).toFloat()
    val ratio = (value - minValue).toFloat() / safeSpan
    return height - ratio * height
}

/**
 * The point nearest [x].
 *
 * Rounding rather than truncating is what makes the touch target forgiving: each
 * point owns half a step either side of itself, so the selectable region is the
 * whole plot divided between the points, not a ring around a 4dp dot. A tap at
 * any x always yields a valid index — there is no "missed" state to handle.
 */
fun nearestChartIndex(x: Float, count: Int, width: Float): Int {
    if (count <= 1 || width <= 0f) return 0
    val step = chartStepX(count, width)
    if (step <= 0f) return 0
    return (x / step).roundToInt().coerceIn(0, count - 1)
}

/**
 * Tooltip x: centred on the point, then pulled back inside the plot.
 *
 * A point at either edge slides the label inward instead of letting it hang over
 * the card. Because the label is a child of the plot, staying inside the plot is
 * the same as staying inside the card.
 */
fun tooltipX(anchorX: Float, tipWidth: Int, plotWidth: Int): Float {
    val maxX = (plotWidth - tipWidth).coerceAtLeast(0).toFloat()
    return (anchorX - tipWidth / 2f).coerceIn(0f, maxX)
}

/**
 * Tooltip y: above the point, flipped below when there is no room above.
 *
 * The flipped position is itself clamped, so a plot shorter than the label still
 * produces something on screen rather than something half off it.
 */
fun tooltipY(anchorY: Float, tipHeight: Int, plotHeight: Int, gapPx: Float): Float {
    val above = anchorY - gapPx - tipHeight
    if (above >= 0f) return above
    val maxY = (plotHeight - tipHeight).coerceAtLeast(0).toFloat()
    return (anchorY + gapPx).coerceIn(0f, maxY)
}
