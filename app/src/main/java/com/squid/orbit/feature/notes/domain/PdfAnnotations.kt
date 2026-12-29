package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Turning page-space geometry into a column and back.
 *
 * ## The format
 *
 * A space-separated list of `x,y` pairs, in PDF points:
 *
 * ```
 * 72,144 73.5,145.25 76,148
 * ```
 *
 * Two decimal places, trailing zeros trimmed. Two decimals of a point is
 * 1/7200 inch — two orders of magnitude finer than the thinnest pen Orbit
 * offers and far finer than any digitiser reports, so nothing visible is lost,
 * and the rows stay a third the size that full float precision would make them.
 *
 * ## Why text and not JSON
 *
 * Because every row is this one shape. A stroke is a list of points; so is a
 * line, with two of them; so is the box a text annotation or an image fills.
 * JSON would spend a byte on punctuation for every byte of data and need a
 * parser invoked thousands of times to draw one page, in exchange for
 * structure this has no use for. The one thing a format here must do is parse
 * fast and never throw, which is [decode]'s whole contract.
 *
 * ## Decoding never throws
 *
 * A geometry string is not always something Orbit wrote. It can come back from
 * a restored backup, from a database file copied off a different build, or from
 * a row half-written by a process that died. [decode] treats anything it cannot
 * read as an absent point and returns what it could read: a damaged stroke
 * loses a point rather than taking the page down with it, and an unreadable row
 * draws as nothing. There is no input to this function that produces an
 * exception, which is a property the tests state directly.
 */
object PdfAnnotationCodec {

    /** Page points. Two decimals ≈ 1/7200 inch. */
    private const val Scale = 100f

    fun encode(points: List<PdfPoint>): String =
        points.joinToString(" ") { "${trim(it.x)},${trim(it.y)}" }

    /**
     * The points in a geometry string, skipping anything unreadable.
     *
     * Empty for an empty or wholly unparseable string, which every caller
     * already has to handle: a stroke with no points is a stroke that was
     * erased down to nothing.
     */
    fun decode(geometry: String): List<PdfPoint> {
        if (geometry.isBlank()) return emptyList()
        val out = ArrayList<PdfPoint>(geometry.count { it == ' ' } + 1)
        var index = 0
        val length = geometry.length
        while (index < length) {
            // Skip separators, including the double spaces a trimmed field can
            // leave behind.
            while (index < length && geometry[index] == ' ') index++
            if (index >= length) break
            val end = geometry.indexOf(' ', index).let { if (it < 0) length else it }
            val pair = geometry.substring(index, end)
            index = end

            val comma = pair.indexOf(',')
            if (comma <= 0 || comma == pair.lastIndex) continue
            val x = pair.substring(0, comma).toFloatOrNull() ?: continue
            val y = pair.substring(comma + 1).toFloatOrNull() ?: continue
            if (!x.isFinite() || !y.isFinite()) continue
            out += PdfPoint(x, y)
        }
        return out
    }

    /**
     * One number, at the stored precision, without a pointless `.0`.
     *
     * `72` rather than `72.0` saves two bytes on most points, and most points
     * in a hand-drawn stroke land on a whole fraction of a point.
     */
    private fun trim(value: Float): String {
        val rounded = (value * Scale).roundToInt()
        if (rounded % Scale.toInt() == 0) return (rounded / Scale.toInt()).toString()
        val text = (rounded / Scale).toString()
        return if (text.endsWith("0")) text.dropLast(1) else text
    }
}

/** The points this annotation's geometry holds, decoded. */
val PdfAnnotation.points: List<PdfPoint> get() = PdfAnnotationCodec.decode(geometry)

/**
 * The rectangle a corner-pair annotation describes, or null for a stroke or a
 * row whose geometry is too damaged to name two corners.
 *
 * Normalised by [PdfRect.between], so a box dragged up-and-left is the same box
 * as one dragged down-and-right.
 */
val PdfAnnotation.rect: PdfRect?
    get() {
        if (kind.isStroke) return null
        val p = points
        if (p.size < 2) return null
        return PdfRect.between(p[0], p[1])
    }

/**
 * Everything an annotation occupies on its page, whatever kind it is.
 *
 * Includes half the stroke width on each side, because a 12-point highlighter
 * drawn along a straight line covers a 12-point band and a hit test against the
 * bare path would miss most of what the user can see.
 */
val PdfAnnotation.boundingBox: PdfRect?
    get() {
        val base = if (kind.isStroke) PdfGeometry.bounds(points) else rect
        return base?.inflate(strokeWidth / 2f)
    }

/**
 * Which annotations draw, and in what order.
 *
 * Rows whose geometry is unusable are dropped rather than drawn as a dot at the
 * origin — a stroke with one point is a tap that produced nothing, and a
 * rectangle with one corner cannot be drawn at all. Order is [zOrder] then
 * [PdfAnnotation.id], so two marks made in the same millisecond still stack in
 * the order they were made rather than in whatever order the query returned.
 */
fun List<PdfAnnotation>.drawable(): List<PdfAnnotation> = asSequence()
    .filter { it.isUsable }
    .sortedWith(compareBy({ it.zOrder }, { it.id }))
    .toList()

/**
 * Whether this annotation describes something that can be drawn.
 *
 * A stroke needs at least two points to have length; a dot made by tapping the
 * pen is stored as two coincident points by the drawing code precisely so that
 * it does have. A corner-pair kind needs two corners, and a degenerate box —
 * zero width *and* zero height — is a mis-tap rather than a shape. Text needs
 * something written in it.
 */
val PdfAnnotation.isUsable: Boolean
    get() = when {
        kind.isStroke -> points.size >= 2
        kind == PdfAnnotationKind.TEXT -> rect != null && !text.isNullOrBlank()
        else -> {
            val r = rect
            r != null && (abs(r.width) > 0.01f || abs(r.height) > 0.01f)
        }
    }

/** The annotations on one page, ready to draw. */
fun List<PdfAnnotation>.onPage(pageIndex: Int): List<PdfAnnotation> =
    filter { it.pageIndex == pageIndex }.drawable()

/**
 * The next free [PdfAnnotation.zOrder] for a page.
 *
 * Per page rather than per document, so inserting on page 40 does not push a
 * page-1 mark's z-order into the thousands for no reason.
 */
fun List<PdfAnnotation>.nextZOrder(pageIndex: Int): Int =
    (filter { it.pageIndex == pageIndex }.maxOfOrNull { it.zOrder } ?: -1) + 1
