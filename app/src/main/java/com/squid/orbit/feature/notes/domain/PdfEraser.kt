package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import kotlin.math.abs

/**
 * Removing marks, and only marks.
 *
 * ## The PDF is never touched
 *
 * There is nothing in this file that can reach the imported document. An eraser
 * removes [PdfAnnotation] rows, or replaces one with the pieces of it that
 * survived, and the page underneath is redrawn from the same immutable file it
 * was drawn from before. Erasing over printed text leaves the text exactly where
 * it was — which is the correct behaviour and also the only possible one, given
 * that the base file is opened read-only.
 *
 * ## Two modes, and why both exist
 *
 * [PdfEraserMode.Stroke] removes whole marks. It is the default because it is
 * predictable: touch a stroke, the stroke goes. On a dense page it is also the
 * only mode that can be aimed, since the alternative nibbles at whatever is
 * nearest.
 *
 * [PdfEraserMode.Partial] cuts strokes where the eraser passed and keeps the
 * rest. Worth having because Orbit's ink is vector data: a stroke is a list of
 * points, so cutting one is splitting a list, and the result is still clean
 * vector ink at any zoom. A raster annotation layer could not do this without
 * resampling, which is the usual reason apps offer only whole-stroke erasing.
 *
 * Partial erasing applies to freehand ink only. A rectangle with a bite out of
 * it is not a rectangle, so shapes, text boxes and images are removed whole in
 * both modes — stated here rather than discovered, because an eraser that
 * silently did nothing to a shape would read as a bug.
 */

enum class PdfEraserMode {
    /** Touch any part of a mark and all of it goes. */
    Stroke,

    /** Cut freehand ink where the eraser passed; shapes still go whole. */
    Partial,
    ;

    val label: String get() = if (this == Stroke) "Whole stroke" else "Partial"
}

/** What one pass of the eraser did to one annotation. */
@Immutable
sealed interface PdfErasure {
    /** Untouched. */
    data object Unaffected : PdfErasure

    /** Gone: every row of it. */
    data object Removed : PdfErasure

    /**
     * Cut into surviving pieces, each a geometry string for a new stroke.
     *
     * Never empty — an erasure that left nothing is [Removed] — and never a
     * single piece identical to the original, which would be a pointless write.
     */
    data class Split(val pieces: List<List<PdfPoint>>) : PdfErasure
}

object PdfEraser {

    /**
     * A piece left by a partial erase has to be worth keeping.
     *
     * Two points a fraction of a point apart is a speck the user cannot see and
     * cannot erase again without hunting for it. Pieces shorter than this in
     * page points are dropped.
     */
    const val MinPieceLengthPoints = 1.5f

    /**
     * Whether an eraser at [at] with this radius touches an annotation.
     *
     * The test is against what is *drawn*, not against the stored path: half the
     * stroke width counts, so a wide highlighter is hit anywhere in the band it
     * covers rather than only along its centre line. For a shape it is the
     * outline that is hit, not the interior — erasing inside an empty rectangle
     * leaves it alone, which is what the drawn thing suggests should happen — and
     * for text and images the filled box is hit, because those are solid.
     */
    fun touches(annotation: PdfAnnotation, at: PdfPoint, radiusPoints: Float): Boolean {
        val reach = radiusPoints + annotation.strokeWidth / 2f
        return when (annotation.kind) {
            PdfAnnotationKind.PEN, PdfAnnotationKind.HIGHLIGHTER ->
                PdfGeometry.distanceToPolyline(at, annotation.points) <= reach

            PdfAnnotationKind.LINE -> {
                val p = annotation.points
                p.size >= 2 && PdfGeometry.distanceToSegment(at, p[0], p[1]) <= reach
            }

            PdfAnnotationKind.RECTANGLE -> {
                val r = annotation.rect ?: return false
                distanceToRectOutline(at, r) <= reach
            }

            PdfAnnotationKind.ELLIPSE -> {
                val r = annotation.rect ?: return false
                distanceToEllipseOutline(at, r) <= reach
            }

            // Solid objects: anywhere inside counts.
            PdfAnnotationKind.TEXT, PdfAnnotationKind.IMAGE ->
                annotation.rect?.inflate(radiusPoints)?.contains(at) == true
        }
    }

    /**
     * What this eraser pass does to one annotation.
     *
     * One point per call. A drag is many calls, which is right: an eraser
     * dragged across a stroke should cut it where it passed, and the caller
     * accumulating those cuts is what produces that.
     */
    fun erase(
        annotation: PdfAnnotation,
        at: PdfPoint,
        radiusPoints: Float,
        mode: PdfEraserMode,
    ): PdfErasure {
        if (!touches(annotation, at, radiusPoints)) return PdfErasure.Unaffected
        if (mode == PdfEraserMode.Stroke || !annotation.kind.isStroke) return PdfErasure.Removed

        val pieces = split(annotation.points, at, radiusPoints + annotation.strokeWidth / 2f)
        return if (pieces.isEmpty()) PdfErasure.Removed else PdfErasure.Split(pieces)
    }

    /**
     * A path with everything within [reach] of [at] cut out.
     *
     * Walks the points, dropping those inside the eraser and starting a new
     * piece each time it comes back out. The boundary is not interpolated — a
     * cut lands on the nearest sample rather than exactly on the eraser's edge —
     * because stroke samples are a fraction of a point apart and a sub-sample
     * cut is both invisible and more code.
     *
     * Pieces with fewer than two points, or shorter than
     * [MinPieceLengthPoints], are discarded: a one-point remnant cannot be drawn
     * and a half-point one cannot be seen.
     */
    fun split(points: List<PdfPoint>, at: PdfPoint, reach: Float): List<List<PdfPoint>> {
        if (points.isEmpty()) return emptyList()
        val pieces = mutableListOf<List<PdfPoint>>()
        var current = mutableListOf<PdfPoint>()

        for (point in points) {
            if (point.distanceTo(at) <= reach) {
                if (current.size >= 2) pieces += current.toList()
                current = mutableListOf()
            } else {
                current += point
            }
        }
        if (current.size >= 2) pieces += current.toList()

        return pieces.filter { PdfGeometry.polylineLength(it) >= MinPieceLengthPoints }
    }

    /**
     * Every annotation on a page an eraser pass changes, with what it did.
     *
     * Topmost first, so a caller erasing one mark at a time takes the one on
     * top — the same thing a finger expects to grab.
     */
    fun pass(
        annotations: List<PdfAnnotation>,
        pageIndex: Int,
        at: PdfPoint,
        radiusPoints: Float,
        mode: PdfEraserMode,
    ): List<Pair<PdfAnnotation, PdfErasure>> = annotations
        .onPage(pageIndex)
        .asReversed()
        .mapNotNull { annotation ->
            when (val result = erase(annotation, at, radiusPoints, mode)) {
                PdfErasure.Unaffected -> null
                else -> annotation to result
            }
        }

    // ------------------------------------------------------------- outlines

    /** Distance to a rectangle's edges — zero on them, positive inside and out. */
    private fun distanceToRectOutline(point: PdfPoint, rect: PdfRect): Float {
        val corners = listOf(
            PdfPoint(rect.left, rect.top),
            PdfPoint(rect.right, rect.top),
            PdfPoint(rect.right, rect.bottom),
            PdfPoint(rect.left, rect.bottom),
        )
        var best = Float.MAX_VALUE
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val d = PdfGeometry.distanceToSegment(point, a, b)
            if (d < best) best = d
        }
        return best
    }

    /**
     * Roughly how far a point is from an ellipse's outline.
     *
     * The exact distance from a point to an ellipse has no closed form worth
     * writing for a hit test. This uses the implicit form — how far the point is
     * from satisfying `(x/a)² + (y/b)² = 1` — scaled back into page points by
     * the smaller semi-axis. It is accurate on a circle and slightly
     * conservative on a flattened ellipse, which errs towards "the eraser
     * touched it": for deciding whether a fingertip grazed an outline that is
     * the right direction to be wrong in.
     */
    private fun distanceToEllipseOutline(point: PdfPoint, rect: PdfRect): Float {
        val a = rect.width / 2f
        val b = rect.height / 2f
        if (a <= 0f || b <= 0f) return Float.MAX_VALUE
        val dx = (point.x - rect.centerX) / a
        val dy = (point.y - rect.centerY) / b
        val radial = kotlin.math.sqrt(dx * dx + dy * dy)
        return abs(radial - 1f) * kotlin.math.min(a, b)
    }
}
