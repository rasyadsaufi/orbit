package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import kotlin.math.max
import kotlin.math.min

/**
 * The one piece of arithmetic in this feature that has to be exactly right: the
 * map between what is on the screen and what is on the page.
 *
 * ## Why it lives here and not in the canvas
 *
 * Because a transform that is wrong is invisible. A stroke drawn at 2× zoom
 * that lands 4 % too far right looks, on the device, like a stroke — it is only
 * wrong when the document is reopened at a different zoom, by which time the
 * ink is already stored in the wrong place and no correction can recover where
 * the pen really was. There is no screenshot that catches that and no amount of
 * careful drawing code that proves it absent.
 *
 * So the transform is a pure function of numbers, with no Compose and no Android
 * in reach, and the tests assert the thing that actually matters: the same
 * finger position at 1×, at 2×, scrolled, on a phone and on a tablet, in
 * portrait and in landscape, produces the *same page coordinate*. That is a
 * statement about arithmetic, and arithmetic can be checked.
 *
 * ## The three spaces
 *
 * ```
 * page space     PDF points from a page's top-left.      What is stored.
 * content space  pixels, all pages stacked vertically.   Internal.
 * screen space   pixels in the viewport.                 What the finger touches.
 * ```
 *
 * Page → content is a scale per page. Content → screen is a translation. Both
 * are invertible in closed form, which is why [toPage] and [fromPage] are each
 * other's exact inverse rather than approximately so.
 *
 * ## Pages fill the width
 *
 * At [zoom] = 1 every page is scaled so its *width* is the viewport's width,
 * which is what a continuous-scroll reader does and what makes a phone usable
 * at all. Each page gets its own scale from its own width, so a document mixing
 * portrait and landscape pages still presents a single clean column.
 *
 * ## The gap between pages scales with zoom
 *
 * It would be defensible to keep it a constant number of screen pixels. It is
 * not worth it: scaling it makes content height exactly proportional to zoom,
 * which is what lets [zoomedAround] hold the point under the user's fingers
 * perfectly still through a pinch. A gap that stayed constant would put a small
 * error into every pinch that crossed a page boundary, and a pinch that drifts
 * is much more noticeable than a gap that grows.
 */

/** One page's size, in PDF points, as the renderer reports it. */
@Immutable
data class PdfPageSize(val widthPoints: Float, val heightPoints: Float) {
    val isUsable: Boolean get() = widthPoints > 0f && heightPoints > 0f

    companion object {
        /**
         * US Letter, the fallback for a page whose size could not be read.
         *
         * A page is still drawn and still annotatable when its dimensions are
         * unavailable — the alternative is a hole in the document — and Letter
         * is the least surprising guess. It is only ever a guess for a page the
         * renderer refused to describe.
         */
        val Fallback = PdfPageSize(612f, 792f)
    }
}

/** Where a screen position landed. */
@Immutable
data class PdfHit(
    val pageIndex: Int,
    /** The position in that page's space. Outside `0..size` when [inside] is false. */
    val point: PdfPoint,
    /** False when the touch was in the gap between pages, or past the last page. */
    val inside: Boolean,
)

/**
 * A document, a viewport, a zoom and a scroll position.
 *
 * Immutable: every gesture produces a new one. That is deliberate — a viewport
 * mutated in place during a pinch is a viewport that can be read half-updated
 * by the draw pass, and the resulting one-frame coordinate errors are exactly
 * the kind that get "fixed" with an offset somewhere else.
 */
@Immutable
data class PdfViewport(
    val pages: List<PdfPageSize>,
    /** Width available to the pages, in pixels. Padding is the caller's business. */
    val viewportWidthPx: Float,
    val viewportHeightPx: Float,
    /** 1 means a page's width exactly fills [viewportWidthPx]. */
    val zoom: Float = 1f,
    /** Scrolled distance in content pixels. Always within [maxOffsetX]/[maxOffsetY]. */
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    /** Space between pages at zoom 1, in pixels. */
    val pageGapPx: Float = DefaultPageGapPx,
) {
    val pageCount: Int get() = pages.size
    val isEmpty: Boolean get() = pages.isEmpty() || viewportWidthPx <= 0f

    /**
     * Points-to-pixels for one page, at the current zoom.
     *
     * Everything else here is built from this. A page-space length multiplied
     * by it is a screen length: a 2-point pen draws 2 × this pixels wide, which
     * is what makes a stroke look the same thickness relative to the text at
     * every zoom level.
     */
    fun pageScale(pageIndex: Int): Float {
        val page = pages.getOrNull(pageIndex) ?: return 0f
        if (!page.isUsable || viewportWidthPx <= 0f) return 0f
        return (viewportWidthPx / page.widthPoints) * zoom
    }

    fun pageWidthPx(pageIndex: Int): Float =
        (pages.getOrNull(pageIndex)?.widthPoints ?: 0f) * pageScale(pageIndex)

    fun pageHeightPx(pageIndex: Int): Float =
        (pages.getOrNull(pageIndex)?.heightPoints ?: 0f) * pageScale(pageIndex)

    /** Top of a page in content space. */
    fun pageTopPx(pageIndex: Int): Float {
        var top = 0f
        val gap = pageGapPx * zoom
        for (i in 0 until pageIndex.coerceIn(0, pageCount)) {
            top += pageHeightPx(i) + gap
        }
        return top
    }

    val contentWidthPx: Float get() = viewportWidthPx * zoom

    val contentHeightPx: Float
        get() {
            if (pages.isEmpty()) return 0f
            return pageTopPx(pageCount - 1) + pageHeightPx(pageCount - 1)
        }

    val maxOffsetX: Float get() = max(0f, contentWidthPx - viewportWidthPx)
    val maxOffsetY: Float get() = max(0f, contentHeightPx - viewportHeightPx)

    /**
     * Where content space sits on the screen.
     *
     * Centred when the content is smaller than the viewport — a page at 1× on a
     * wide tablet belongs in the middle, not jammed against the left edge — and
     * scrolled otherwise. Folding both cases into one origin keeps [toPage] and
     * [fromPage] single-expression inverses instead of each carrying its own
     * centring branch, which is where this kind of code usually goes wrong.
     */
    val originX: Float
        get() = if (contentWidthPx < viewportWidthPx) {
            (viewportWidthPx - contentWidthPx) / 2f
        } else {
            -offsetX
        }

    val originY: Float
        get() = if (contentHeightPx < viewportHeightPx) {
            (viewportHeightPx - contentHeightPx) / 2f
        } else {
            -offsetY
        }

    // ------------------------------------------------------------ page ↔ screen

    /**
     * A page position, on the screen. The exact inverse of [toPage].
     *
     * Returns pixels that may be off-screen; a caller drawing a page only draws
     * the visible ones, and a caller placing a handle wants to know where it
     * went even when that is above the top edge.
     */
    fun fromPage(pageIndex: Int, point: PdfPoint): PdfPoint {
        val scale = pageScale(pageIndex)
        return PdfPoint(
            x = originX + point.x * scale,
            y = originY + pageTopPx(pageIndex) + point.y * scale,
        )
    }

    /**
     * A screen position, in a **named** page's space.
     *
     * The page is a parameter rather than something this works out, because
     * during a stroke it must not change. A finger that slides off the bottom of
     * page 3 is still drawing on page 3 — if the conversion silently switched to
     * page 4 the stroke would tear in half and the second piece would appear at
     * the top of the next page. [hitTest] is for deciding which page a gesture
     * *starts* on; this is for every sample after that.
     */
    fun toPage(pageIndex: Int, screenX: Float, screenY: Float): PdfPoint {
        val scale = pageScale(pageIndex)
        if (scale <= 0f) return PdfPoint(0f, 0f)
        return PdfPoint(
            x = (screenX - originX) / scale,
            y = (screenY - originY - pageTopPx(pageIndex)) / scale,
        )
    }

    fun toPage(pageIndex: Int, screen: PdfPoint): PdfPoint =
        toPage(pageIndex, screen.x, screen.y)

    /**
     * Which page a screen position is on.
     *
     * A touch in a gap is reported against the page *below* it — and above the
     * first page, or below the last, against that page — always with
     * [PdfHit.inside] false, so a caller that must not start a mark off-page can
     * refuse it. Which of the two neighbours a gap touch names does not matter
     * to anything: every caller either requires [PdfHit.inside] or is continuing
     * a gesture whose page was already fixed.
     *
     * Returns null only for an empty document.
     */
    fun hitTest(screenX: Float, screenY: Float): PdfHit? {
        if (pages.isEmpty()) return null
        val contentY = screenY - originY
        val gap = pageGapPx * zoom

        var top = 0f
        for (i in pages.indices) {
            val height = pageHeightPx(i)
            if (contentY < top) {
                // Above this page: in the gap before it, or above the document.
                return PdfHit(i, toPage(i, screenX, screenY), inside = false)
            }
            if (contentY <= top + height) {
                val point = toPage(i, screenX, screenY)
                val page = pages[i]
                val inside = point.x >= 0f && point.x <= page.widthPoints &&
                    point.y >= 0f && point.y <= page.heightPoints
                return PdfHit(i, point, inside = inside)
            }
            top += height + gap
        }
        val last = pages.lastIndex
        return PdfHit(last, toPage(last, screenX, screenY), inside = false)
    }

    fun hitTest(screen: PdfPoint): PdfHit? = hitTest(screen.x, screen.y)

    /** A page position pulled back onto its page. */
    fun clampToPage(pageIndex: Int, point: PdfPoint): PdfPoint {
        val page = pages.getOrNull(pageIndex) ?: return point
        return PdfPoint(
            x = point.x.coerceIn(0f, page.widthPoints),
            y = point.y.coerceIn(0f, page.heightPoints),
        )
    }

    /**
     * A screen distance, in page points on a given page.
     *
     * For anything specified in finger-sized units rather than document units:
     * an eraser's radius, how near a tap has to be to select a line, the slack
     * a drag handle gets. Those are properties of a fingertip, so they are
     * fixed on the screen and shrink on the page as the user zooms in — which is
     * what makes erasing one stroke out of a dense cluster possible at all.
     */
    fun screenToPageDistance(pageIndex: Int, screenDistance: Float): Float {
        val scale = pageScale(pageIndex)
        return if (scale <= 0f) 0f else screenDistance / scale
    }

    fun pageToScreenDistance(pageIndex: Int, pageDistance: Float): Float =
        pageDistance * pageScale(pageIndex)

    // ------------------------------------------------------------- navigation

    /** The pages touching the viewport, plus [overscan] either side. */
    fun visiblePages(overscan: Int = 0): IntRange {
        if (pages.isEmpty()) return IntRange.EMPTY
        val topContent = -originY
        val bottomContent = topContent + viewportHeightPx
        var first = -1
        var last = -1
        var top = 0f
        val gap = pageGapPx * zoom
        for (i in pages.indices) {
            val height = pageHeightPx(i)
            if (top + height >= topContent && top <= bottomContent) {
                if (first < 0) first = i
                last = i
            }
            top += height + gap
        }
        if (first < 0) {
            // Scrolled into a gap past everything: show the nearest end.
            val fallback = if (topContent <= 0f) 0 else pages.lastIndex
            first = fallback
            last = fallback
        }
        return (first - overscan).coerceAtLeast(0)..(last + overscan).coerceAtMost(pages.lastIndex)
    }

    /**
     * The page the indicator should name: the one filling most of the viewport.
     *
     * Not "the first visible page", which flickers to the next one the instant a
     * sliver of it appears at the bottom and reads as a counter that cannot make
     * its mind up.
     */
    fun dominantPage(): Int {
        if (pages.isEmpty()) return 0
        val topContent = -originY
        val bottomContent = topContent + viewportHeightPx
        var best = 0
        var bestOverlap = -1f
        var top = 0f
        val gap = pageGapPx * zoom
        for (i in pages.indices) {
            val height = pageHeightPx(i)
            val overlap = min(top + height, bottomContent) - max(top, topContent)
            if (overlap > bestOverlap) {
                bestOverlap = overlap
                best = i
            }
            top += height + gap
        }
        return best
    }

    /** Scrolled, then clamped. */
    fun scrolledBy(dx: Float, dy: Float): PdfViewport = copy(
        offsetX = (offsetX + dx).coerceIn(0f, maxOffsetX),
        offsetY = (offsetY + dy).coerceIn(0f, maxOffsetY),
    )

    /** Scrolled so a page's top is at the top of the viewport. */
    fun scrolledToPage(pageIndex: Int): PdfViewport {
        if (pages.isEmpty()) return this
        val target = pageTopPx(pageIndex.coerceIn(0, pages.lastIndex))
        return copy(offsetY = target.coerceIn(0f, maxOffsetY), offsetX = offsetX.coerceIn(0f, maxOffsetX))
    }

    /**
     * Zoomed about a point on the screen, which stays under that point.
     *
     * The property this must have: the page coordinate under the fingers before
     * the pinch is the page coordinate under them after it. Because content
     * dimensions are exactly proportional to zoom — the reason the page gap
     * scales — that falls out of scaling the content-space position of the focus
     * by the zoom ratio, with no iteration and no correction.
     *
     * Clamped to [MinZoom]..[MaxZoom], and the offsets re-clamped afterwards,
     * because zooming out shrinks the content and can leave a scroll position
     * past its end.
     */
    fun zoomedAround(focusX: Float, focusY: Float, targetZoom: Float): PdfViewport {
        val next = targetZoom.coerceIn(MinZoom, MaxZoom)
        if (next == zoom || zoom <= 0f) return this
        val ratio = next / zoom

        // Content-space position of the focus, before and after.
        val contentX = focusX - originX
        val contentY = focusY - originY
        val zoomed = copy(zoom = next)

        // Where that content point has moved to, then put it back under the finger.
        val wantedOriginX = focusX - contentX * ratio
        val wantedOriginY = focusY - contentY * ratio

        val offX = if (zoomed.contentWidthPx < zoomed.viewportWidthPx) 0f else -wantedOriginX
        val offY = if (zoomed.contentHeightPx < zoomed.viewportHeightPx) 0f else -wantedOriginY

        return zoomed.copy(
            offsetX = offX.coerceIn(0f, zoomed.maxOffsetX),
            offsetY = offY.coerceIn(0f, zoomed.maxOffsetY),
        )
    }

    /** Offsets pulled back inside their range — after a resize or a rotation. */
    fun clamped(): PdfViewport = copy(
        zoom = zoom.coerceIn(MinZoom, MaxZoom),
        offsetX = offsetX.coerceIn(0f, maxOffsetX),
        offsetY = offsetY.coerceIn(0f, maxOffsetY),
    )

    /**
     * Resized, keeping the page that was in view.
     *
     * What a rotation is. Pixel offsets mean nothing across a resize — half the
     * way down a tall viewport is a different place in a short one — so the page
     * is what is preserved, not the scroll position.
     */
    fun resized(widthPx: Float, heightPx: Float): PdfViewport {
        val page = dominantPage()
        return copy(viewportWidthPx = widthPx, viewportHeightPx = heightPx)
            .scrolledToPage(page)
            .clamped()
    }

    companion object {
        const val MinZoom = 1f

        /**
         * 6×. Enough to annotate a footnote on a phone; past it the rendered
         * page is being magnified rather than re-rendered, since the render
         * resolution is capped — see `PdfRenderPolicy`.
         */
        const val MaxZoom = 6f

        /** The zoom a double-tap goes to, and comes back from. */
        const val DoubleTapZoom = 2.5f

        const val DefaultPageGapPx = 12f
    }
}
