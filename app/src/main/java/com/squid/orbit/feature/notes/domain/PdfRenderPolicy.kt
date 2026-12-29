package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How much of a PDF is allowed to be bitmaps at once.
 *
 * ## The failure this exists to prevent
 *
 * A page rendered to fill a 1,080-pixel-wide phone is about 1,080 × 1,400 pixels,
 * which at four bytes a pixel is **6 MB**. A hundred-page document rendered on
 * open is 600 MB, and the app is dead before the first page appears. Rendering
 * is also not free in time: a page is tens of milliseconds, so a hundred of them
 * is several seconds of a frozen screen in exchange for ninety-seven pages
 * nobody is looking at.
 *
 * So pages are rendered when they come into view, a bounded number are kept, and
 * the rest are dropped. The policy is here, as arithmetic over numbers, because
 * "does opening a 300-page file allocate 2 GB" is a question that should be
 * answerable in a test rather than on a device with a profiler.
 *
 * ## Resolution is capped twice
 *
 * Once by [MaxRenderScale], so zooming to 6× does not ask for a bitmap six times
 * the width of the screen — past that cap the already-rendered page is magnified,
 * which is slightly soft but instant, and the sharp version arrives when the
 * zoom settles. Once by [MaxPagePixels], so a single enormous page cannot
 * allocate more than its share however much it is zoomed.
 *
 * Together those mean the worst case is bounded by the *screen*, not by the
 * document: a 300-page file and a 3-page file have the same ceiling.
 *
 * ## Nothing here is written to disk
 *
 * Rendered pages live in memory and nowhere else. There is no bitmap cache
 * directory, which is what makes two of the brief's requirements true by
 * construction rather than by discipline: the PDF is never turned into stored
 * screenshots, and no render cache can end up inside a backup — the archive is
 * built by walking `notes_media`, and there is nothing of this in it.
 */
object PdfRenderPolicy {

    /**
     * How many rendered pages to keep.
     *
     * The visible page, its neighbours in both directions, and a little slack.
     * Four, rather than more, because the two limits here trade against each
     * other: [MaxPagePixels] is what makes a zoomed page sharp and this is how
     * many of them are held, and their product is the ceiling. Four pages at
     * the pixel cap is under 100 MB in the worst case, and at the zoom where a
     * page is that large only one or two are on screen anyway.
     */
    const val MaxCachedPages = 4

    /** Pages either side of the visible range to render before they are needed. */
    const val Overscan = 1

    /**
     * Highest multiple of the fitted width a page is rendered at.
     *
     * 2× covers the zoom most annotation happens at. Beyond it the bitmap is
     * scaled up for as long as the gesture lasts and re-rendered once the user
     * stops, which keeps a pinch at full frame rate — a pinch that stutters
     * because it is rendering is much worse than one that is briefly soft.
     */
    const val MaxRenderScale = 2.5f

    /**
     * Pixel ceiling for one rendered page: 6 megapixels, or 24 MB.
     *
     * Two jobs, and the second one was a surprise. The obvious one is a
     * backstop for the pathological case — a page several metres across, which
     * CAD exports really are — where the width cap alone would still ask for
     * something enormous.
     *
     * The other is that it binds in ordinary use, which is worth being explicit
     * about. An A4 page filling a 1080-pixel phone is 1.6 megapixels at 1x, so
     * at 2x it wants 6.6 — just past this. The page is then rendered at about
     * 95 % of the width it is drawn at and upscaled by that much, which is
     * imperceptible, and the alternative was a 26 MB bitmap per page. Memory
     * wins over the last five per cent of sharpness, deliberately; at 4
     * megapixels, which is where this started, the cap bit at 1.5x and the
     * softness was visible.
     */
    const val MaxPagePixels = 6_000_000

    /** Smallest sensible render, so a page is never a few pixels of mush. */
    const val MinPageWidthPx = 160

    /**
     * How long to wait after a zoom settles before re-rendering sharply.
     *
     * Long enough that a continuous pinch does not queue a render per frame,
     * short enough that letting go feels like it sharpened immediately.
     */
    const val SharpenDelayMillis = 180L

    /** What size to rasterise a page at, and therefore what it will cost. */
    @Immutable
    data class RenderSize(val widthPx: Int, val heightPx: Int) {
        val pixels: Int get() = widthPx * heightPx

        /** ARGB_8888: four bytes a pixel. */
        val bytes: Long get() = pixels.toLong() * 4L
    }

    /**
     * The size to render one page at, for a given viewport and zoom.
     *
     * Both caps applied, aspect ratio preserved. The returned width is what the
     * page is *rasterised* at, not what it is drawn at — the canvas scales
     * whatever it has to the size the viewport wants, so a capped render is
     * simply a softer one and never a misplaced one.
     */
    fun renderSize(page: PdfPageSize, viewportWidthPx: Float, zoom: Float): RenderSize {
        val usable = if (page.isUsable) page else PdfPageSize.Fallback
        val scale = min(zoom.coerceAtLeast(1f), MaxRenderScale)
        val wanted = (viewportWidthPx * scale).coerceAtLeast(MinPageWidthPx.toFloat())

        val aspect = usable.heightPoints / usable.widthPoints
        var width = wanted
        var height = wanted * aspect

        // Megapixel backstop, applied by shrinking both sides together.
        val pixels = width * height
        if (pixels > MaxPagePixels) {
            val shrink = kotlin.math.sqrt(MaxPagePixels / pixels)
            width *= shrink
            height *= shrink
        }
        return RenderSize(
            widthPx = width.roundToInt().coerceAtLeast(1),
            heightPx = height.roundToInt().coerceAtLeast(1),
        )
    }

    /**
     * Which pages should be in the cache, nearest the view first.
     *
     * Order is the eviction policy: a cache holding [MaxCachedPages] keeps this
     * list's head and drops the rest. Nearest-first rather than
     * least-recently-used because scrolling is predictable — the page about to
     * be needed is the one next to the page being looked at, and distance from
     * the view says that directly while recency only implies it.
     */
    fun pagesToKeep(visible: IntRange, pageCount: Int): List<Int> {
        if (pageCount <= 0 || visible.isEmpty()) return emptyList()
        val centre = (visible.first + visible.last) / 2
        val wanted = (visible.first - Overscan)..(visible.last + Overscan)
        return wanted
            .filter { it in 0 until pageCount }
            .sortedBy { kotlin.math.abs(it - centre) }
            .take(MaxCachedPages)
    }

    /** What the cache would cost at its fullest, for a given page and viewport. */
    fun worstCaseBytes(page: PdfPageSize, viewportWidthPx: Float): Long =
        renderSize(page, viewportWidthPx, MaxRenderScale).bytes * MaxCachedPages
}

/**
 * Saving annotations without writing on every sample.
 *
 * ## What is batched and what is not
 *
 * A finished stroke is persisted immediately, as one insert. That is the right
 * granularity: a stroke is the unit of work the user perceives, it is complete
 * the moment the pen leaves the glass, and writing it at once means the only
 * thing a crash can lose is a stroke still being drawn.
 *
 * What is batched is the other kind of change — dragging a text box, resizing an
 * image — which produces a change per frame for as long as the finger moves.
 * Those are coalesced: the annotation is marked dirty, and the write happens
 * [DebounceMillis] after the last change or when the document is left, whichever
 * comes first. Sixty writes a second become one.
 *
 * ## Leaving always flushes
 *
 * Back, backgrounding, process death on a configuration change: all of them
 * flush. A debounce that could be outrun by the user pressing Back is not a
 * debounce, it is a way to lose work, so the flush is unconditional and
 * synchronous with leaving rather than scheduled.
 */
@Immutable
data class PdfSaveQueue(
    /** Annotations changed in place and not yet written. */
    val dirty: Set<Long> = emptySet(),
    /** When the most recent change arrived. */
    val lastChangeAtMillis: Long = 0L,
) {
    val isEmpty: Boolean get() = dirty.isEmpty()

    fun touched(id: Long, nowMillis: Long): PdfSaveQueue =
        copy(dirty = dirty + id, lastChangeAtMillis = nowMillis)

    fun touched(ids: Collection<Long>, nowMillis: Long): PdfSaveQueue =
        if (ids.isEmpty()) this else copy(dirty = dirty + ids, lastChangeAtMillis = nowMillis)

    /** Whether enough quiet has passed to write. */
    fun shouldFlush(nowMillis: Long): Boolean =
        dirty.isNotEmpty() && nowMillis - lastChangeAtMillis >= DebounceMillis

    /** Emptied, after the write. */
    fun flushed(): PdfSaveQueue = PdfSaveQueue()

    companion object {
        /**
         * 400 ms.
         *
         * Past the end of a drag gesture but well inside the time it takes to
         * reach for the Back button, so an ordinary move is written before the
         * user could leave — and if they manage it anyway, leaving flushes.
         */
        const val DebounceMillis = 400L
    }
}
