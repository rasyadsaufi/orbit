package com.squid.orbit.feature.gym.domain

/**
 * The geometry behind the progress line chart, as pure arithmetic.
 *
 * Kept out of the drawing code so the "which point did I just tap" rule can be
 * tested without a device. The Money module has its own copy of this idea in
 * `ChartMath.kt`; the two are not shared because a feature module reaching into
 * another feature module is how two independent modules quietly fuse. These are
 * four one-line functions — the duplication is cheaper than the coupling.
 */

/** Horizontal distance between two points. A single point sits in the middle. */
fun chartStepX(width: Float, pointCount: Int): Float =
    if (pointCount <= 1) 0f else width / (pointCount - 1).toFloat()

fun chartX(index: Int, width: Float, pointCount: Int): Float =
    if (pointCount <= 1) width / 2f else index * chartStepX(width, pointCount)

/**
 * Maps a value onto the plot, inverted because canvas y grows downward.
 *
 * A flat series — every value identical, including all-zero — is drawn along the
 * middle rather than pinned to the top or the bottom, which is what a naive
 * `(value - min) / (max - min)` produces when `max == min`.
 */
fun chartY(value: Float, min: Float, max: Float, height: Float): Float {
    if (max <= min) return height / 2f
    val fraction = ((value - min) / (max - min)).coerceIn(0f, 1f)
    return height - fraction * height
}

/**
 * The point nearest a tap.
 *
 * Rounding rather than flooring, so each point owns half a step either side of
 * itself and the edges are reachable — with flooring the last point could only be
 * selected by hitting its exact pixel.
 */
fun nearestChartIndex(x: Float, width: Float, pointCount: Int): Int {
    if (pointCount <= 0) return -1
    if (pointCount == 1) return 0
    val step = chartStepX(width, pointCount)
    if (step <= 0f) return 0
    return Math.round(x / step).coerceIn(0, pointCount - 1)
}
