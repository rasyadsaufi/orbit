package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A straight edge you put on the page and draw along.
 *
 * ## It is furniture, not a mark
 *
 * The ruler is never stored as an annotation and never appears in an export.
 * It is a tool lying on top of the document — put down, moved, turned, and
 * eventually taken away — and the only trace it leaves is that the strokes
 * drawn along it are straight. That is why it lives here as a value rather than
 * in the annotation model: nothing about a finished line records that a ruler
 * was involved, and a line drawn along one is indistinguishable from a line
 * drawn with the line tool, which is correct.
 *
 * ## Position is in page space, like everything else
 *
 * So that the ruler stays where it was put when the user zooms or rotates the
 * device, instead of sliding about relative to the text it was lined up with.
 *
 * ## How the three gestures stay apart
 *
 * The hard part of a ruler is not the geometry, it is that one finger has to
 * mean three things. The split is positional and deterministic:
 *
 * ```
 * on an end cap        → rotate about the centre
 * inside the body      → slide the whole ruler
 * outside the body     → draw, snapped to the edge if within the snap band
 * ```
 *
 * No timing, no pressure, no guessing. [zoneAt] answers it from coordinates
 * alone, which is what makes it testable and what makes it feel the same every
 * time. The drawing edge is one side of the body rather than its centre line —
 * the side a real ruler's edge would be on — so the band that snaps a stroke
 * sits outside the body that would otherwise have moved it, and the two can
 * never both be true.
 */

/** What a pointer landing on the ruler means. */
enum class PdfRulerZone {
    /** Turn it. */
    Rotate,

    /** Slide it. */
    Move,

    /** Draw along it: within the snap band off its drawing edge. */
    Draw,

    /** Nothing to do with the ruler. */
    Outside,
}

/**
 * A straight edge on a page.
 *
 * [angleRadians] is measured from the page's +x axis, clockwise, because page
 * space has `y` growing downwards.
 */
@Immutable
data class PdfRuler(
    val centerX: Float,
    val centerY: Float,
    val angleRadians: Float = 0f,
    /** End-to-end length in page points. */
    val lengthPoints: Float = DefaultLengthPoints,
    /** How wide the body is — the part that slides when dragged. */
    val widthPoints: Float = DefaultWidthPoints,
) {
    val center: PdfPoint get() = PdfPoint(centerX, centerY)

    /** Unit vector along the ruler. */
    val along: PdfPoint get() = PdfPoint(cos(angleRadians), sin(angleRadians))

    /** Unit vector across it, towards the drawing edge. */
    val across: PdfPoint get() = PdfPoint(-sin(angleRadians), cos(angleRadians))

    /** Midpoint of the edge strokes snap to. */
    val edgeCenter: PdfPoint
        get() = PdfPoint(
            centerX + across.x * widthPoints / 2f,
            centerY + across.y * widthPoints / 2f,
        )

    val edgeStart: PdfPoint
        get() = PdfPoint(
            edgeCenter.x - along.x * lengthPoints / 2f,
            edgeCenter.y - along.y * lengthPoints / 2f,
        )

    val edgeEnd: PdfPoint
        get() = PdfPoint(
            edgeCenter.x + along.x * lengthPoints / 2f,
            edgeCenter.y + along.y * lengthPoints / 2f,
        )

    /**
     * A point in the ruler's own frame: `x` along it, `y` across it, both from
     * the centre.
     *
     * Every question below is easy in this frame and awkward in page space,
     * which is the whole reason it exists.
     */
    fun toLocal(point: PdfPoint): PdfPoint {
        val dx = point.x - centerX
        val dy = point.y - centerY
        return PdfPoint(
            x = dx * along.x + dy * along.y,
            y = dx * across.x + dy * across.y,
        )
    }

    fun fromLocal(local: PdfPoint): PdfPoint = PdfPoint(
        x = centerX + local.x * along.x + local.y * across.x,
        y = centerY + local.x * along.y + local.y * across.y,
    )

    /**
     * What a pointer at this page position means.
     *
     * [snapBandPoints] is how far off the drawing edge a stroke still snaps;
     * [handlePoints] is how much of each end is a rotate handle. Both come from
     * the caller because both are fingertip-sized, so both are a fixed number of
     * *screen* pixels converted into page points at the current zoom — see
     * `PdfViewport.screenToPageDistance`.
     */
    fun zoneAt(
        point: PdfPoint,
        snapBandPoints: Float,
        handlePoints: Float,
    ): PdfRulerZone {
        val local = toLocal(point)
        val halfLength = lengthPoints / 2f
        val halfWidth = widthPoints / 2f

        // Past the ends by more than the snap band: nothing.
        if (abs(local.x) > halfLength + snapBandPoints) return PdfRulerZone.Outside

        val withinBody = abs(local.y) <= halfWidth
        if (withinBody && abs(local.x) <= halfLength) {
            // An end cap turns it; the middle slides it.
            val fromEnd = halfLength - abs(local.x)
            return if (fromEnd <= handlePoints) PdfRulerZone.Rotate else PdfRulerZone.Move
        }

        // Off the drawing edge — positive `y` in the local frame — and inside
        // the band: draw. The far side is not a drawing edge, so a stroke there
        // is ordinary freehand.
        val offEdge = local.y - halfWidth
        if (offEdge in 0f..snapBandPoints && abs(local.x) <= halfLength + snapBandPoints) {
            return PdfRulerZone.Draw
        }
        return PdfRulerZone.Outside
    }

    /**
     * A point pulled onto the drawing edge.
     *
     * Projected along the edge and clamped to its ends, so a stroke drawn past
     * the end of the ruler stops at the end rather than carrying on along an
     * imaginary extension — which is what a pencil against a real ruler does.
     */
    fun project(point: PdfPoint): PdfPoint {
        val local = toLocal(point)
        val halfLength = lengthPoints / 2f
        return fromLocal(
            PdfPoint(
                x = local.x.coerceIn(-halfLength, halfLength),
                y = widthPoints / 2f,
            ),
        )
    }

    fun movedBy(dx: Float, dy: Float): PdfRuler = copy(centerX = centerX + dx, centerY = centerY + dy)

    /** Turned so its axis points at [point] from the centre. */
    fun rotatedTowards(point: PdfPoint): PdfRuler {
        val dx = point.x - centerX
        val dy = point.y - centerY
        if (abs(dx) < 1e-4f && abs(dy) < 1e-4f) return this
        return copy(angleRadians = atan2(dy, dx))
    }

    /** Snapped to the nearest 15°, for lining up with text. */
    fun snappedAngle(): PdfRuler {
        val step = (PI / 12f).toFloat()
        val steps = kotlin.math.round(angleRadians / step)
        return copy(angleRadians = steps * step)
    }

    /** Kept within a page, so it cannot be pushed somewhere unreachable. */
    fun clampInto(pageWidth: Float, pageHeight: Float): PdfRuler = copy(
        centerX = centerX.coerceIn(0f, pageWidth),
        centerY = centerY.coerceIn(0f, pageHeight),
    )

    companion object {
        /** Six inches, which is a ruler. */
        const val DefaultLengthPoints = 432f

        /** Three quarters of an inch of body to grab. */
        const val DefaultWidthPoints = 54f

        /** Laid across the middle of a page, horizontal. */
        fun centredOn(page: PdfPageSize): PdfRuler = PdfRuler(
            centerX = page.widthPoints / 2f,
            centerY = page.heightPoints / 2f,
            angleRadians = 0f,
            lengthPoints = minOf(DefaultLengthPoints, page.widthPoints * 0.85f),
        )
    }
}
