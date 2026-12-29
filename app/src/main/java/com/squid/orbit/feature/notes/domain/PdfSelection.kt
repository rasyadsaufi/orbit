package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max

/**
 * Picking marks up, and moving, resizing and turning them together.
 *
 * ## The selection is a set of ids, not a copy of the marks
 *
 * Everything here works from ids plus the live annotation list. A selection that
 * held copies would go stale the moment anything else changed a mark — an undo,
 * an autosave coming back with real row ids, a stroke finishing on another page
 * — and would then write its stale copy back over the top. Ids cannot go stale;
 * at worst one disappears, and [PdfSelection.resolve] simply does not find it.
 *
 * ## Why only annotations, never the page
 *
 * There is no transform here that touches a page, a viewport or a zoom. A
 * selection moves *marks*, in page space, and the page underneath is a
 * read-only document — so "select all and drag" cannot slide the PDF out from
 * under its own annotations, by construction rather than by care.
 */

/**
 * A freehand loop drawn to catch marks.
 *
 * Closed implicitly: the user closes it by lifting the stylus, not by returning
 * exactly to where they started, and requiring the latter would mean most
 * lassos selected nothing.
 */
@Immutable
data class PdfLasso(val points: List<PdfPoint> = emptyList()) {

    /** A loop needs three corners before it encloses anything. */
    val isUsable: Boolean get() = points.size >= 3

    val bounds: PdfRect? get() = PdfGeometry.bounds(points)

    fun extendedTo(point: PdfPoint): PdfLasso = PdfLasso(points + point)

    /**
     * Whether this lasso catches [annotation].
     *
     * Inside **or** touched, which is what the brief asks for and what a person
     * drawing a ring round their handwriting means. A stroke is caught if any
     * part of its path is enclosed or crosses the loop; a boxed mark — shape,
     * text, image — is caught if any of its corners is enclosed or any of its
     * edges crosses, which for a rotated box means its *rotated* corners.
     *
     * Deliberately not "fully enclosed". Requiring containment means a lasso
     * must be drawn outside every extremity of a long stroke to catch it, and
     * users draw a quick ring through the middle instead.
     */
    fun catches(annotation: PdfAnnotation): Boolean {
        if (!isUsable) return false
        val outline = outlineOf(annotation)
        return PdfGeometry.polygonTouchesPolyline(points, outline)
    }

    /** Every annotation on the page this lasso catches. */
    fun catchesIn(annotations: List<PdfAnnotation>): Set<Long> =
        annotations.asSequence().filter { catches(it) }.map { it.id }.toSet()
}

/**
 * The path used to test a mark against a lasso or a tap.
 *
 * A stroke is its own points. A boxed mark is the closed outline of its box,
 * turned by its rotation — which is the one place the [PdfAnnotation.rotation]
 * field has to be honoured for hit-testing, and the reason strokes were left
 * storing their rotation in their points instead.
 */
fun outlineOf(annotation: PdfAnnotation): List<PdfPoint> {
    val points = PdfAnnotationCodec.decode(annotation.geometry)
    if (annotation.isStroke) return points
    val box = PdfGeometry.bounds(points) ?: return points
    val corners = listOf(
        PdfPoint(box.left, box.top),
        PdfPoint(box.right, box.top),
        PdfPoint(box.right, box.bottom),
        PdfPoint(box.left, box.bottom),
        PdfPoint(box.left, box.top),
    )
    if (annotation.rotation == 0f) return corners
    val pivot = box.center
    return corners.map { PdfGeometry.rotate(it, pivot, annotation.rotation) }
}

/** The rectangle a single mark occupies, rotation included. */
fun boundsOf(annotation: PdfAnnotation): PdfRect? =
    PdfGeometry.bounds(outlineOf(annotation))

/**
 * What is currently picked up.
 *
 * [rotation] is the handle's own angle, carried so the outline can be drawn
 * turned while a rotate gesture is in progress. It is not stored on anything:
 * when the gesture ends, the turn has already been written into the marks
 * themselves.
 */
@Immutable
data class PdfSelection(
    val ids: Set<Long> = emptySet(),
    val rotation: Float = 0f,
) {
    val isEmpty: Boolean get() = ids.isEmpty()
    val count: Int get() = ids.size

    fun resolve(annotations: List<PdfAnnotation>): List<PdfAnnotation> =
        annotations.filter { it.id in ids }

    /** The box drawn round everything selected, or null when nothing is. */
    fun bounds(annotations: List<PdfAnnotation>): PdfRect? =
        PdfGeometry.union(resolve(annotations).mapNotNull { boundsOf(it) })

    fun with(id: Long): PdfSelection = copy(ids = ids + id)
    fun without(id: Long): PdfSelection = copy(ids = ids - id)
    fun cleared(): PdfSelection = PdfSelection()

    companion object {
        fun of(ids: Set<Long>): PdfSelection = PdfSelection(ids)
    }
}

/** Which part of the selection box a touch landed on. */
enum class PdfSelectionHandle {
    /** Inside: drag the whole selection. */
    Move,

    TopLeft,
    TopRight,
    BottomLeft,
    BottomRight,

    /** The knob above the box: turn the selection. */
    Rotate,

    /** Nothing: a tap here clears the selection or starts a new lasso. */
    None,
    ;

    val isCorner: Boolean
        get() = this == TopLeft || this == TopRight ||
            this == BottomLeft || this == BottomRight
}

object PdfSelectionGeometry {

    /**
     * How far above the box the rotate knob sits, in page points.
     *
     * Above rather than on a corner because the corners are resize handles and
     * a knob sharing a corner with one of them is a coin toss at a fingertip's
     * accuracy.
     */
    const val RotateHandleOffset = 28f

    /** Touch slop for grabbing a handle, in page points. */
    const val HandleTouchRadius = 14f

    /** The smallest a selection may be scaled to, so it cannot be lost. */
    const val MinimumSpan = 4f

    fun rotateHandle(bounds: PdfRect): PdfPoint =
        PdfPoint(bounds.centerX, bounds.top - RotateHandleOffset)

    fun corners(bounds: PdfRect): Map<PdfSelectionHandle, PdfPoint> = mapOf(
        PdfSelectionHandle.TopLeft to PdfPoint(bounds.left, bounds.top),
        PdfSelectionHandle.TopRight to PdfPoint(bounds.right, bounds.top),
        PdfSelectionHandle.BottomLeft to PdfPoint(bounds.left, bounds.bottom),
        PdfSelectionHandle.BottomRight to PdfPoint(bounds.right, bounds.bottom),
    )

    /**
     * Which handle a touch grabbed.
     *
     * Handles win over the body, and the rotate knob wins over the corners,
     * because the knob sits outside the box where nothing else competes for the
     * touch and a near-miss should still turn rather than do nothing.
     */
    fun handleAt(bounds: PdfRect, point: PdfPoint, slop: Float = HandleTouchRadius): PdfSelectionHandle {
        if (point.distanceTo(rotateHandle(bounds)) <= slop) return PdfSelectionHandle.Rotate
        val corner = corners(bounds)
            .minByOrNull { point.distanceTo(it.value) }
            ?.takeIf { point.distanceTo(it.value) <= slop }
        if (corner != null) return corner.key
        if (bounds.contains(point)) return PdfSelectionHandle.Move
        return PdfSelectionHandle.None
    }

    /** The corner diagonally opposite [handle], which a resize holds still. */
    fun anchorFor(bounds: PdfRect, handle: PdfSelectionHandle): PdfPoint = when (handle) {
        PdfSelectionHandle.TopLeft -> PdfPoint(bounds.right, bounds.bottom)
        PdfSelectionHandle.TopRight -> PdfPoint(bounds.left, bounds.bottom)
        PdfSelectionHandle.BottomLeft -> PdfPoint(bounds.right, bounds.top)
        PdfSelectionHandle.BottomRight -> PdfPoint(bounds.left, bounds.top)
        else -> bounds.center
    }

    /**
     * The scale factors a drag to [to] implies, with the opposite corner fixed.
     *
     * Clamped so a selection cannot be squashed to nothing, and never mirrored:
     * dragging a corner past its anchor would otherwise flip the marks, which
     * reads as a glitch rather than a feature. Both are returned as positive
     * factors with a floor.
     */
    fun scaleFor(bounds: PdfRect, handle: PdfSelectionHandle, to: PdfPoint): Pair<Float, Float> {
        val anchor = anchorFor(bounds, handle)
        val originalX = abs(
            when (handle) {
                PdfSelectionHandle.TopLeft, PdfSelectionHandle.BottomLeft -> bounds.left
                else -> bounds.right
            } - anchor.x,
        )
        val originalY = abs(
            when (handle) {
                PdfSelectionHandle.TopLeft, PdfSelectionHandle.TopRight -> bounds.top
                else -> bounds.bottom
            } - anchor.y,
        )
        if (originalX <= 0f || originalY <= 0f) return 1f to 1f

        val wantedX = max(MinimumSpan, abs(to.x - anchor.x))
        val wantedY = max(MinimumSpan, abs(to.y - anchor.y))
        return (wantedX / originalX) to (wantedY / originalY)
    }

    /** The angle from [pivot] to [point], for a rotate gesture. */
    fun angleOf(pivot: PdfPoint, point: PdfPoint): Float =
        atan2(point.y - pivot.y, point.x - pivot.x)
}

/**
 * Moving, resizing and turning marks.
 *
 * Every function returns *new* annotations rather than mutating, and the caller
 * turns the pairs into `PdfEdit.Replaced` so the whole gesture is one undoable
 * step. None of them writes anything.
 */
object PdfTransform {

    fun translate(annotation: PdfAnnotation, dx: Float, dy: Float): PdfAnnotation =
        mapPoints(annotation) { PdfPoint(it.x + dx, it.y + dy) }

    fun scale(
        annotation: PdfAnnotation,
        anchor: PdfPoint,
        scaleX: Float,
        scaleY: Float,
    ): PdfAnnotation {
        val scaled = mapPoints(annotation) { PdfGeometry.scale(it, anchor, scaleX, scaleY) }
        // A stroke drawn 2 points wide and then doubled in size should read as 4
        // points wide, not stay hairline while everything round it grows. The
        // average of the two factors keeps a non-uniform resize sane rather than
        // picking one axis arbitrarily.
        val factor = (abs(scaleX) + abs(scaleY)) / 2f
        return scaled.copy(
            strokeWidth = scaled.strokeWidth * factor,
            textSize = scaled.textSize * factor,
        )
    }

    /**
     * Turn a mark [radians] clockwise about [pivot].
     *
     * A stroke's rotation goes into its points, so nothing downstream — hit
     * tests, the eraser, the splitter — has to know it happened. A boxed mark
     * cannot express an angle in two corners, so its *centre* moves round the
     * pivot and the angle accumulates in [PdfAnnotation.rotation] for the canvas
     * to apply.
     */
    fun rotate(annotation: PdfAnnotation, pivot: PdfPoint, radians: Float): PdfAnnotation {
        if (radians == 0f) return annotation
        if (annotation.isStroke) {
            return mapPoints(annotation) { PdfGeometry.rotate(it, pivot, radians) }
        }
        val points = PdfAnnotationCodec.decode(annotation.geometry)
        val box = PdfGeometry.bounds(points) ?: return annotation
        val movedCentre = PdfGeometry.rotate(box.center, pivot, radians)
        val dx = movedCentre.x - box.centerX
        val dy = movedCentre.y - box.centerY
        return mapPoints(annotation) { PdfPoint(it.x + dx, it.y + dy) }
            .copy(rotation = annotation.rotation + radians)
    }

    /** Keeps every mark inside the page after a gesture that could leave it. */
    fun clampInto(
        annotation: PdfAnnotation,
        pageWidth: Float,
        pageHeight: Float,
    ): PdfAnnotation {
        val box = boundsOf(annotation) ?: return annotation
        val dx = when {
            box.left < 0f -> -box.left
            box.right > pageWidth -> pageWidth - box.right
            else -> 0f
        }
        val dy = when {
            box.top < 0f -> -box.top
            box.bottom > pageHeight -> pageHeight - box.bottom
            else -> 0f
        }
        if (dx == 0f && dy == 0f) return annotation
        return translate(annotation, dx, dy)
    }

    private inline fun mapPoints(
        annotation: PdfAnnotation,
        transform: (PdfPoint) -> PdfPoint,
    ): PdfAnnotation {
        val points = PdfAnnotationCodec.decode(annotation.geometry)
        if (points.isEmpty()) return annotation
        val moved = points.map(transform)
        return annotation.copy(
            geometry = PdfAnnotationCodec.encode(moved),
            updatedAt = annotation.updatedAt,
        )
    }
}

/**
 * A tap, rather than a lasso: the topmost mark under the finger.
 *
 * Topmost because marks overlap constantly and the one a person means is the
 * one they can see — which is the last drawn, by z-order then id, exactly as
 * the canvas stacks them.
 */
fun annotationAt(
    annotations: List<PdfAnnotation>,
    point: PdfPoint,
    slop: Float,
): PdfAnnotation? = annotations
    .sortedWith(compareBy({ it.zOrder }, { it.id }))
    .lastOrNull { touches(it, point, slop) }

private fun touches(annotation: PdfAnnotation, point: PdfPoint, slop: Float): Boolean {
    val points = PdfAnnotationCodec.decode(annotation.geometry)
    if (points.isEmpty()) return false
    if (annotation.isStroke) {
        return PdfGeometry.distanceToPolyline(point, points) <= slop + annotation.strokeWidth / 2f
    }
    val box = PdfGeometry.bounds(points) ?: return false
    // A rotated box is tested by turning the *point* back the other way, which
    // is the same answer as turning the box and far less arithmetic.
    val local = if (annotation.rotation == 0f) {
        point
    } else {
        PdfGeometry.rotate(point, box.center, -annotation.rotation)
    }
    return box.inflate(slop).contains(local)
}

/** Whether a kind is one of the four stored as two corners. */
val PdfAnnotationKind.isBoxed: Boolean
    get() = this == PdfAnnotationKind.RECTANGLE || this == PdfAnnotationKind.ELLIPSE ||
        this == PdfAnnotationKind.TEXT || this == PdfAnnotationKind.IMAGE
