package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import kotlin.math.max
import kotlin.math.min

/**
 * Turning a roughly drawn line, box or circle into a clean one.
 *
 * ## Deterministic geometry, and nothing else
 *
 * Four measurements over the drawn points decide everything here:
 * straightness, closure, how much of the bounding box the path fills, and how
 * much its radius varies. No model, no training, no inference — the offline
 * assistant is not consulted and could not help if it were, because what is
 * being asked is a question about numbers and has an exact answer.
 *
 * That also means the behaviour is reproducible. The same stroke produces the
 * same verdict on every device and in every test run, and when a stroke is
 * recognised wrongly the reason is a threshold that can be read, argued with and
 * changed — not a weight.
 *
 * ## Conservative on purpose
 *
 * The failure that ruins a handwriting app is a note turning into a rectangle.
 * So every threshold here is set to refuse rather than guess, and three separate
 * gates stand in front of recognition:
 *
 * 1. **It is asked for.** Nothing is ever snapped from drawing alone. Either
 *    Shape Assist is switched on, or the user holds still at the end of the
 *    stroke — see `PdfHoldToSnap`. Ordinary writing with the toggle off is never
 *    examined at all.
 * 2. **The stroke has to be big and deliberate.** Below [MinSpanPoints] — about
 *    a third of an inch — or below [MinPoints] samples, nothing is offered. That
 *    excludes the small marks handwriting is made of.
 * 3. **The measurements have to be decisive.** A stroke that is sort of straight
 *    and sort of closed is not a shape; [recognise] returns null for anything
 *    ambiguous rather than picking the closest match.
 *
 * And even then, the result is a *proposal*: the workspace shows the snapped
 * shape and the user keeps it or dismisses it. A recognition that gets through
 * all of that and is still wrong costs one tap.
 *
 * ## What it does not do
 *
 * Triangles, arrows, polygons, arcs and brace shapes are not recognised. Their
 * measurements overlap with handwriting far more than these three do, and a
 * recogniser that catches triangles at the cost of occasionally eating a letter
 * is worse than no recogniser. Three shapes, each with a clean numerical
 * signature, is the whole of it — and the thresholds that decide them are pinned
 * by tests that include ordinary handwriting as a case that must be refused.
 */

/** A clean shape offered in place of what was drawn. */
@Immutable
data class PdfShapeProposal(
    val kind: PdfAnnotationKind,
    /** Two points: endpoints for a line, opposite corners for a box or ellipse. */
    val geometry: List<PdfPoint>,
) {
    val isLine: Boolean get() = kind == PdfAnnotationKind.LINE
}

object PdfShapeAssist {

    /**
     * Shortest end-to-end span worth examining, in page points.
     *
     * 24 points is a third of an inch. Letters are smaller than this; a shape
     * somebody drew on purpose is not.
     */
    const val MinSpanPoints = 24f

    /** Fewer samples than this is a flick, not a considered shape. */
    const val MinPoints = 6

    /**
     * Straightness: the furthest deviation from the straight line between the
     * ends, as a fraction of that line's length.
     *
     * 0.045 means a 100-point line may bow by 4.5 points and still be called
     * straight. Hand-drawn lines come in around 0.01–0.03; a deliberate curve
     * is 0.1 and up. The gap between those is where this sits.
     */
    const val MaxLineError = 0.045f

    /** Closed enough to be a loop: the ends within 18 % of the path's length. */
    const val MaxClosureRatio = 0.18f

    /** An ellipse fills π/4 ≈ 0.785 of its box; a rectangle fills 1.0. */
    const val MinEllipseFill = 0.60f
    const val MaxEllipseFill = 0.92f
    const val MinRectangleFill = 0.80f

    /** A rectangle keeps nearly all of its points on the edges of its box. */
    const val MinRectangleEdgeAdherence = 0.78f

    /**
     * How much the radius may vary, measured after the path is stretched into a
     * square — see `PdfGeometry.normalisedRadialVariation`.
     *
     * Normalised, so this is one threshold for circles and ovals alike rather
     * than a figure that quietly refuses anything much flatter than round.
     */
    const val MaxEllipseRadialVariation = 0.26f

    /** A box flatter than 1:12 is a line somebody drew back over itself. */
    const val MinBoxAspect = 1f / 12f

    /** Sides within 12 % become a true circle rather than a slight ellipse. */
    const val CircleAspectTolerance = 0.12f

    /**
     * The clean shape this stroke should become, or null to leave it alone.
     *
     * Null is the common answer and the safe one. Order matters: straightness is
     * tested first because a straight stroke is unambiguous and cheap to
     * confirm, and because a line drawn back over itself can otherwise look
     * closed.
     */
    fun recognise(points: List<PdfPoint>): PdfShapeProposal? {
        if (points.size < MinPoints) return null
        val box = PdfGeometry.bounds(points) ?: return null
        val span = max(box.width, box.height)
        if (span < MinSpanPoints) return null

        // ------------------------------------------------------------- a line
        if (PdfGeometry.straightnessError(points) <= MaxLineError) {
            return PdfShapeProposal(
                kind = PdfAnnotationKind.LINE,
                geometry = listOf(points.first(), points.last()),
            )
        }

        // Everything below is a closed shape, so the stroke has to close.
        if (PdfGeometry.closureRatio(points) > MaxClosureRatio) return null

        // A degenerate box cannot be either of the remaining shapes.
        if (box.width <= 0f || box.height <= 0f) return null
        val aspect = min(box.width, box.height) / max(box.width, box.height)
        if (aspect < MinBoxAspect) return null

        // How much of the box the path encloses. The one measurement that
        // separates a rectangle from an ellipse of the same size.
        val fill = PdfGeometry.enclosedArea(points) / box.area

        /*
         * Edge adherence, with the tolerance scaled by the box's *shorter* side.
         *
         * Scaling it by the longer side was wrong, and wrong in a way that only
         * showed on flat shapes. A 360x140 oval with a tolerance of 8 % of 360
         * is being asked "are you within 29 points of an edge" about a shape
         * only 140 points tall — nearly a fifth of its own height — so most of
         * its long top and bottom arcs counted as hugging the box, adherence
         * came out above the rectangle threshold, and the oval was refused for
         * looking like a rectangle it did not have the fill ratio to be either.
         * It came back unrecognised.
         *
         * The shorter side is the right scale because it is the dimension the
         * tolerance has to be small relative to. 6 % rather than 8 % for margin:
         * a circle's four tangent arcs add up to about 63 % adherence at this
         * tolerance, comfortably under the rectangle threshold, where at 8 % it
         * was 73 % and uncomfortably near it.
         */
        val tolerance = min(box.width, box.height) * 0.06f
        val edges = PdfGeometry.edgeAdherence(points, tolerance)

        // -------------------------------------------------------- a rectangle
        if (fill >= MinRectangleFill && edges >= MinRectangleEdgeAdherence) {
            return PdfShapeProposal(
                kind = PdfAnnotationKind.RECTANGLE,
                geometry = listOf(
                    PdfPoint(box.left, box.top),
                    PdfPoint(box.right, box.bottom),
                ),
            )
        }

        // ---------------------------------------------------------- an ellipse
        if (fill in MinEllipseFill..MaxEllipseFill &&
            PdfGeometry.normalisedRadialVariation(points) <= MaxEllipseRadialVariation &&
            edges < MinRectangleEdgeAdherence
        ) {
            return PdfShapeProposal(
                kind = PdfAnnotationKind.ELLIPSE,
                geometry = circled(box),
            )
        }

        return null
    }

    /**
     * A box squared up when it is nearly square already.
     *
     * Somebody drawing a circle freehand produces something a few per cent off
     * round, and snapping it to an ellipse that is *visibly* 6 % wide looks like
     * the assist failed. Within [CircleAspectTolerance] the shorter axis is
     * grown to match the longer, about the same centre; past it the ellipse is
     * kept as drawn, because at that point the user meant an ellipse.
     */
    private fun circled(box: PdfRect): List<PdfPoint> {
        val shorter = min(box.width, box.height)
        val longer = max(box.width, box.height)
        if (longer <= 0f) return listOf(PdfPoint(box.left, box.top), PdfPoint(box.right, box.bottom))

        val squareEnough = (longer - shorter) / longer <= CircleAspectTolerance
        if (!squareEnough) {
            return listOf(PdfPoint(box.left, box.top), PdfPoint(box.right, box.bottom))
        }
        val half = longer / 2f
        return listOf(
            PdfPoint(box.centerX - half, box.centerY - half),
            PdfPoint(box.centerX + half, box.centerY + half),
        )
    }
}

/**
 * "Hold still at the end of a stroke to straighten it."
 *
 * The alternative interaction to the Shape Assist toggle, and the one worth
 * having on a tablet: draw the shape, keep the pen down without moving, and the
 * proposal appears.
 *
 * Pure state, fed by the drawing code: where the pointer is and what time it is.
 * Kept out of the gesture layer so that the one thing that could make this
 * annoying — triggering while the user is still drawing — is a condition that
 * can be tested rather than felt.
 *
 * The condition is deliberately strict: the pointer must stay within
 * [MoveTolerancePoints] of where it was for [HoldMillis], *and* at least that
 * long must have passed since it last moved further than that. A slow deliberate
 * curve moves more than a point every third of a second, so it never qualifies.
 */
@Immutable
data class PdfHoldToSnap(
    /** Where the pointer was when it last moved meaningfully. */
    val anchor: PdfPoint? = null,
    /** When that was. */
    val anchorAtMillis: Long = 0L,
    /** Set once the hold has been reported, so it fires once per stroke. */
    val fired: Boolean = false,
) {
    /** Reset for a new stroke. */
    fun started(point: PdfPoint, nowMillis: Long): PdfHoldToSnap =
        PdfHoldToSnap(anchor = point, anchorAtMillis = nowMillis, fired = false)

    /**
     * Fed one sample. Returns the new state; [shouldSnap] says whether the hold
     * has just completed.
     */
    fun moved(point: PdfPoint, nowMillis: Long): PdfHoldToSnap {
        val anchorPoint = anchor ?: return started(point, nowMillis)
        if (anchorPoint.distanceTo(point) > MoveTolerancePoints) {
            // Moved: the clock restarts and the stroke becomes eligible again.
            return PdfHoldToSnap(anchor = point, anchorAtMillis = nowMillis, fired = false)
        }
        return this
    }

    fun shouldSnap(nowMillis: Long): Boolean =
        !fired && anchor != null && nowMillis - anchorAtMillis >= HoldMillis

    fun consumed(): PdfHoldToSnap = copy(fired = true)

    companion object {
        /** Long enough to be a decision, short enough not to feel like a wait. */
        const val HoldMillis = 450L

        /**
         * How still "still" is, in page points.
         *
         * In page points rather than screen pixels so that the hold does not
         * become impossible when zoomed in, where a pixel of hand tremor is a
         * fraction of a page point and the same tremor in points is unchanged.
         */
        const val MoveTolerancePoints = 2.5f
    }
}
