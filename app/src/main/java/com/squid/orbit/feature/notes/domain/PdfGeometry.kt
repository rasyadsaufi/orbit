package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The coordinate system every annotation in Orbit is stored in, and the
 * arithmetic that goes with it.
 *
 * ## Page space, defined once
 *
 * An annotation is stored in **PDF points** — 1/72 inch — relative to the page
 * it was drawn on, with the origin at the page's **top-left** and `y` growing
 * **downwards**.
 *
 * Points, not pixels, because a pixel is a property of the phone that happened
 * to be in the user's hand. A stroke recorded at 1,080 px across is a stroke
 * recorded on *that* screen; open the same note on a tablet and it lands
 * somewhere else, and there is no correction after the fact that can recover
 * where the pen actually was. Points are the document's own unit: `page.width`
 * from the renderer is already in them, so a stroke at `(72, 144)` is one inch
 * right and two inches down on the page itself, on every device, at every zoom
 * level, for ever.
 *
 * Top-left and y-down, rather than PDF's own bottom-left and y-up, because that
 * is the orientation both the renderer and the canvas already use: a page
 * rendered to a bitmap has its first row at the top, and so does every Compose
 * drawing surface. Matching them makes the viewport transform a pure scale with
 * no flip in it, which is one fewer sign to get wrong in the one piece of
 * arithmetic that must be exactly right. The flip is a single subtraction, and
 * the only place that will ever need it is a future export — noted in
 * [pdfNativeY] so it is not rediscovered.
 *
 * ## Nothing here knows about Android
 *
 * No `Offset`, no `PointF`, no `Rect`. That is what lets every file in this
 * group be compiled and tested off-device, which for the geometry underneath an
 * annotation editor is not a nicety: a transform that is wrong by a factor of
 * the device's density is invisible in a screenshot and obvious in a test.
 */

/** One position on a page, in PDF points from the page's top-left corner. */
@Immutable
data class PdfPoint(val x: Float, val y: Float) {
    operator fun plus(other: PdfPoint) = PdfPoint(x + other.x, y + other.y)
    operator fun minus(other: PdfPoint) = PdfPoint(x - other.x, y - other.y)
    operator fun times(factor: Float) = PdfPoint(x * factor, y * factor)

    fun distanceTo(other: PdfPoint): Float = hypot(x - other.x, y - other.y)

    /**
     * This point's `y` in the PDF specification's own coordinate space.
     *
     * Only an exporter needs this. Stated here so that whoever writes one does
     * not have to work out which way up Orbit stored things.
     */
    fun pdfNativeY(pageHeightPoints: Float): Float = pageHeightPoints - y
}

/**
 * An axis-aligned area of a page, in points.
 *
 * Always normalised: [left] ≤ [right] and [top] ≤ [bottom], whichever corner the
 * user happened to drag from. A rectangle dragged up-and-left is the same
 * rectangle as one dragged down-and-right, and a model that disagreed would
 * produce shapes with negative width that draw as nothing.
 */
@Immutable
data class PdfRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val center: PdfPoint get() = PdfPoint(centerX, centerY)
    val area: Float get() = width * height

    fun contains(point: PdfPoint): Boolean =
        point.x in left..right && point.y in top..bottom

    /** Grown by [amount] on every side. Used to give a hit test some slack. */
    fun inflate(amount: Float): PdfRect =
        PdfRect(left - amount, top - amount, right + amount, bottom + amount)

    fun translate(dx: Float, dy: Float): PdfRect =
        PdfRect(left + dx, top + dy, right + dx, bottom + dy)

    /**
     * Clamped so the rectangle stays on a page of this size.
     *
     * Its size is preserved where it can be — an image dragged off the edge
     * slides back on rather than being squashed against it — and only shrunk
     * when it is larger than the page itself.
     */
    fun clampInto(pageWidth: Float, pageHeight: Float): PdfRect {
        val w = min(width, pageWidth)
        val h = min(height, pageHeight)
        val l = left.coerceIn(0f, max(0f, pageWidth - w))
        val t = top.coerceIn(0f, max(0f, pageHeight - h))
        return PdfRect(l, t, l + w, t + h)
    }

    companion object {
        /** The rectangle two dragged corners describe, in either order. */
        fun between(a: PdfPoint, b: PdfPoint): PdfRect = PdfRect(
            left = min(a.x, b.x),
            top = min(a.y, b.y),
            right = max(a.x, b.x),
            bottom = max(a.y, b.y),
        )
    }
}

/** Geometry shared by strokes, shapes, text boxes and images. */
object PdfGeometry {

    /**
     * How far [point] is from the segment `a`–`b`.
     *
     * The workhorse of every hit test here: an eraser asking whether it touched
     * a stroke, a selection asking whether a tap landed on a line, shape assist
     * asking how far a drawn path strays from the straight line between its
     * ends. Distance to the *segment* rather than to the infinite line, because
     * a point beyond `b` is as far away as `b` is, not as close as the line's
     * projection would claim.
     */
    fun distanceToSegment(point: PdfPoint, a: PdfPoint, b: PdfPoint): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared <= 1e-6f) return point.distanceTo(a)
        // Where the perpendicular lands along a→b, clamped to the segment.
        val t = (((point.x - a.x) * dx + (point.y - a.y) * dy) / lengthSquared)
            .coerceIn(0f, 1f)
        val projected = PdfPoint(a.x + t * dx, a.y + t * dy)
        return point.distanceTo(projected)
    }

    /** How far [point] is from a polyline. Infinite for an empty one. */
    fun distanceToPolyline(point: PdfPoint, points: List<PdfPoint>): Float {
        if (points.isEmpty()) return Float.MAX_VALUE
        if (points.size == 1) return point.distanceTo(points[0])
        var best = Float.MAX_VALUE
        for (i in 0 until points.lastIndex) {
            val d = distanceToSegment(point, points[i], points[i + 1])
            if (d < best) best = d
        }
        return best
    }

    /** End-to-end length along a polyline. */
    fun polylineLength(points: List<PdfPoint>): Float {
        if (points.size < 2) return 0f
        var total = 0f
        for (i in 0 until points.lastIndex) total += points[i].distanceTo(points[i + 1])
        return total
    }

    /** The smallest rectangle containing every point. Null for no points. */
    fun bounds(points: List<PdfPoint>): PdfRect? {
        if (points.isEmpty()) return null
        var left = points[0].x
        var top = points[0].y
        var right = left
        var bottom = top
        for (p in points) {
            if (p.x < left) left = p.x
            if (p.x > right) right = p.x
            if (p.y < top) top = p.y
            if (p.y > bottom) bottom = p.y
        }
        return PdfRect(left, top, right, bottom)
    }

    fun centroid(points: List<PdfPoint>): PdfPoint? {
        if (points.isEmpty()) return null
        var sx = 0f
        var sy = 0f
        for (p in points) {
            sx += p.x
            sy += p.y
        }
        return PdfPoint(sx / points.size, sy / points.size)
    }

    /**
     * Drops points that add nothing to the shape of a path.
     *
     * Ramer–Douglas–Peucker: keep the two ends, find the point furthest from
     * the line between them, and recurse on both halves if it is further than
     * [tolerance]. Everything inside the tolerance is dropped.
     *
     * Handwriting arrives at whatever rate the digitiser samples at, which on a
     * fast stroke is a few hundred points for a line that three would describe.
     * Those points cost storage, cost a redraw on every frame, and change
     * nothing anybody can see. A tolerance of a fraction of a point removes
     * most of them and is well below the width of the thinnest pen.
     *
     * Iterative rather than recursive: a 4,000-point scribble is a legitimate
     * stroke, and recursion deep enough to describe it would be deep enough to
     * overflow.
     */
    fun simplify(points: List<PdfPoint>, tolerance: Float): List<PdfPoint> {
        if (points.size < 3 || tolerance <= 0f) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true

        val pending = ArrayDeque<Pair<Int, Int>>()
        pending.addLast(0 to points.lastIndex)
        while (pending.isNotEmpty()) {
            val (from, to) = pending.removeLast()
            if (to - from < 2) continue
            var furthest = -1
            var furthestDistance = 0f
            for (i in (from + 1) until to) {
                val d = distanceToSegment(points[i], points[from], points[to])
                if (d > furthestDistance) {
                    furthestDistance = d
                    furthest = i
                }
            }
            if (furthest > 0 && furthestDistance > tolerance) {
                keep[furthest] = true
                pending.addLast(from to furthest)
                pending.addLast(furthest to to)
            }
        }
        return points.filterIndexed { index, _ -> keep[index] }
    }

    /**
     * The signed area a closed path encloses, by the shoelace formula.
     *
     * Used by shape assist to tell a rectangle from an ellipse: both have the
     * same bounding box, and what separates them is how much of it they fill.
     * Absolute value, because the sign only says which way round the user drew.
     */
    fun enclosedArea(points: List<PdfPoint>): Float {
        if (points.size < 3) return 0f
        var sum = 0f
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) / 2f
    }

    /**
     * The furthest any point strays from the straight line between the ends,
     * as a fraction of that line's length.
     *
     * Scale-free on purpose: a 2-point wobble across a 500-point line is
     * straight, and the same wobble across a 10-point line is not. A fraction
     * says that; an absolute tolerance in points cannot.
     *
     * Returns [Float.MAX_VALUE] when the ends coincide, so a closed loop can
     * never be mistaken for a straight line by this measure.
     */
    fun straightnessError(points: List<PdfPoint>): Float {
        if (points.size < 2) return Float.MAX_VALUE
        val first = points.first()
        val last = points.last()
        val span = first.distanceTo(last)
        if (span <= 1e-3f) return Float.MAX_VALUE
        var worst = 0f
        for (p in points) {
            val d = distanceToSegment(p, first, last)
            if (d > worst) worst = d
        }
        return worst / span
    }

    /**
     * How close a path comes to its own starting point, relative to its length.
     *
     * Small means closed. Relative to path length rather than to the bounding
     * box so that a long spiral ending near its start is not called closed.
     */
    fun closureRatio(points: List<PdfPoint>): Float {
        val length = polylineLength(points)
        if (length <= 1e-3f) return Float.MAX_VALUE
        return points.first().distanceTo(points.last()) / length
    }

    /**
     * The fraction of points lying within [tolerance] of their bounding box's
     * outline.
     *
     * What a rectangle looks like numerically: nearly every point is on an
     * edge. An ellipse inscribed in the same box leaves its edges everywhere
     * except four tangent points, so this comes back low for one.
     */
    fun edgeAdherence(points: List<PdfPoint>, tolerance: Float): Float {
        if (points.isEmpty()) return 0f
        val box = bounds(points) ?: return 0f
        var on = 0
        for (p in points) {
            val toLeft = abs(p.x - box.left)
            val toRight = abs(p.x - box.right)
            val toTop = abs(p.y - box.top)
            val toBottom = abs(p.y - box.bottom)
            if (min(min(toLeft, toRight), min(toTop, toBottom)) <= tolerance) on++
        }
        return on.toFloat() / points.size
    }

    /**
     * How much the distance from the centroid varies, relative to its mean.
     *
     * Near zero for a circle. Climbs for an ellipse as it stretches and for
     * anything with corners. Shape assist uses it to decide whether a rough
     * loop deserves to become a circle at all.
     */
    fun radialVariation(points: List<PdfPoint>): Float {
        val centre = centroid(points) ?: return Float.MAX_VALUE
        if (points.size < 3) return Float.MAX_VALUE
        var sum = 0f
        for (p in points) sum += p.distanceTo(centre)
        val mean = sum / points.size
        if (mean <= 1e-3f) return Float.MAX_VALUE
        var variance = 0f
        for (p in points) {
            val d = p.distanceTo(centre) - mean
            variance += d * d
        }
        return sqrt(variance / points.size) / mean
    }

    /**
     * [radialVariation] measured after stretching the path into a square.
     *
     * ## Why the unstretched version is the wrong question
     *
     * [radialVariation] asks "is this round", and an ellipse is not round — so
     * a deliberately flat oval scores badly on it and gets refused for being
     * exactly what the user drew. That was a real failure: a 180×70 oval came
     * back unrecognised while a circle of the same size was fine.
     *
     * Normalising the bounding box to a square first turns the question into
     * "is this an ellipse inscribed in its own bounding box", which is the
     * question shape assist actually needs, and which a circle and an oval both
     * answer the same way. A rectangle does not — it is caught earlier by its
     * fill ratio and edge adherence — and handwriting does not, because it is
     * refused for not being closed long before this is reached.
     */
    fun normalisedRadialVariation(points: List<PdfPoint>): Float {
        val box = bounds(points) ?: return Float.MAX_VALUE
        if (box.width <= 1e-3f || box.height <= 1e-3f) return Float.MAX_VALUE
        val stretched = points.map {
            PdfPoint(
                x = (it.x - box.left) / box.width,
                y = (it.y - box.top) / box.height,
            )
        }
        return radialVariation(stretched)
    }

    // ------------------------------------------------------------- selection

    /**
     * Whether [point] is inside the closed polygon [polygon].
     *
     * Even-odd ray casting: count the edges a ray from the point crosses, and an
     * odd count means inside. Chosen over a winding rule because a lasso drawn
     * by hand crosses itself constantly — a loop doubled back over, a tail that
     * overshoots — and the even-odd answer for those is the one a person
     * expects, where winding would call a doubly-enclosed patch "more inside"
     * and, for a figure-of-eight, call one lobe outside altogether.
     *
     * The polygon is treated as closed whether or not the last point repeats the
     * first, because a lasso is closed by lifting the finger rather than by
     * returning to the start.
     */
    fun polygonContains(polygon: List<PdfPoint>, point: PdfPoint): Boolean {
        if (polygon.size < 3) return false
        var inside = false
        var j = polygon.lastIndex
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[j]
            // Does the edge straddle the ray's row, and if so is the crossing
            // to the right of the point?
            if ((a.y > point.y) != (b.y > point.y)) {
                val t = (point.y - a.y) / (b.y - a.y)
                if (point.x < a.x + t * (b.x - a.x)) inside = !inside
            }
            j = i
        }
        return inside
    }

    /** Whether two segments cross. */
    fun segmentsCross(a1: PdfPoint, a2: PdfPoint, b1: PdfPoint, b2: PdfPoint): Boolean {
        fun side(p: PdfPoint, q: PdfPoint, r: PdfPoint): Float =
            (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)

        val d1 = side(a1, a2, b1)
        val d2 = side(a1, a2, b2)
        val d3 = side(b1, b2, a1)
        val d4 = side(b1, b2, a2)
        return ((d1 > 0f) != (d2 > 0f)) && ((d3 > 0f) != (d4 > 0f))
    }

    /**
     * Whether a polyline is caught by a lasso: any point inside it, or any
     * segment crossing its boundary.
     *
     * The crossing test is what makes "touched" work. Without it a long stroke
     * drawn straight through a small lasso would escape, because every one of
     * its sampled points can fall outside while the line itself passes right
     * through — and a user who draws a circle on a line expects to have caught
     * the line.
     */
    fun polygonTouchesPolyline(polygon: List<PdfPoint>, points: List<PdfPoint>): Boolean {
        if (polygon.size < 3 || points.isEmpty()) return false
        if (points.any { polygonContains(polygon, it) }) return true
        if (points.size < 2) return false
        for (i in 0 until points.lastIndex) {
            var j = polygon.lastIndex
            for (k in polygon.indices) {
                if (segmentsCross(points[i], points[i + 1], polygon[k], polygon[j])) return true
                j = k
            }
        }
        return false
    }

    /** [point] turned [radians] clockwise about [pivot]. */
    fun rotate(point: PdfPoint, pivot: PdfPoint, radians: Float): PdfPoint {
        if (radians == 0f) return point
        val cos = kotlin.math.cos(radians)
        val sin = kotlin.math.sin(radians)
        val dx = point.x - pivot.x
        val dy = point.y - pivot.y
        return PdfPoint(
            x = pivot.x + dx * cos - dy * sin,
            y = pivot.y + dx * sin + dy * cos,
        )
    }

    /** [point] scaled about [anchor]. */
    fun scale(point: PdfPoint, anchor: PdfPoint, scaleX: Float, scaleY: Float): PdfPoint =
        PdfPoint(
            x = anchor.x + (point.x - anchor.x) * scaleX,
            y = anchor.y + (point.y - anchor.y) * scaleY,
        )

    /** The smallest rectangle covering every rectangle given, or null for none. */
    fun union(rects: List<PdfRect>): PdfRect? {
        if (rects.isEmpty()) return null
        return PdfRect(
            left = rects.minOf { it.left },
            top = rects.minOf { it.top },
            right = rects.maxOf { it.right },
            bottom = rects.maxOf { it.bottom },
        )
    }
}
