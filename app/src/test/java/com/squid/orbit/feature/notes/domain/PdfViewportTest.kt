package com.squid.orbit.feature.notes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The coordinate transform, which is the one thing in this feature that has to
 * be exactly right.
 *
 * ## What is being proved
 *
 * That a position on a page is the *same position on that page* whatever the
 * zoom, the scroll offset, the screen size or the orientation. That is the
 * property the whole annotation model rests on: a stroke drawn at 2× on a phone
 * and reopened at 1× on a tablet in landscape has to be in the same place on
 * the paper, and no amount of careful drawing code can rescue a transform that
 * is wrong, because the wrong number is what gets stored.
 *
 * It is also the property that cannot be seen. A transform with a 4 % error
 * looks perfectly fine on the device — the ink appears under the pen — and is
 * only wrong later, by which time the stroke is in the database at the wrong
 * coordinates. So it is checked here, as arithmetic, rather than by looking.
 */
class PdfViewportTest {

    /**
     * A4 and US Letter, in points, plus a landscape page.
     *
     * Mixed sizes on purpose: a document whose pages differ is where a layout
     * that assumes page one's height silently goes wrong.
     */
    private val a4 = PdfPageSize(595f, 842f)
    private val letter = PdfPageSize(612f, 792f)
    private val landscape = PdfPageSize(842f, 595f)

    private val pages = listOf(a4, letter, landscape, a4, a4)

    private fun phone(zoom: Float = 1f, offsetY: Float = 0f, offsetX: Float = 0f) = PdfViewport(
        pages = pages,
        viewportWidthPx = 1080f,
        viewportHeightPx = 2160f,
        zoom = zoom,
        offsetX = offsetX,
        offsetY = offsetY,
    ).clamped()

    private fun tablet(zoom: Float = 1f, offsetY: Float = 0f) = PdfViewport(
        pages = pages,
        viewportWidthPx = 1600f,
        viewportHeightPx = 2560f,
        zoom = zoom,
        offsetY = offsetY,
    ).clamped()

    private fun tabletLandscape(zoom: Float = 1f, offsetY: Float = 0f) = PdfViewport(
        pages = pages,
        viewportWidthPx = 2560f,
        viewportHeightPx = 1600f,
        zoom = zoom,
        offsetY = offsetY,
    ).clamped()

    /** A page point is equal to another within a hundredth of a point. */
    private fun assertSamePoint(expected: PdfPoint, actual: PdfPoint, label: String) {
        assertEquals("$label: x", expected.x.toDouble(), actual.x.toDouble(), 0.01)
        assertEquals("$label: y", expected.y.toDouble(), actual.y.toDouble(), 0.01)
    }

    // ------------------------------------------------- 1. the round trip, §35

    @Test
    fun `a page point survives the trip to the screen and back, at every zoom`() {
        // Four places on the page, including both corners, because an error in
        // the origin shows at one corner and an error in the scale at the other.
        val probes = listOf(
            PdfPoint(0f, 0f),
            PdfPoint(297.5f, 421f),
            PdfPoint(595f, 842f),
            PdfPoint(72f, 144f),
        )

        for (zoom in listOf(1f, 1.37f, 2f, 3.5f, 6f)) {
            val viewport = phone(zoom = zoom)
            for (probe in probes) {
                val screen = viewport.fromPage(0, probe)
                val back = viewport.toPage(0, screen.x, screen.y)
                assertSamePoint(probe, back, "zoom $zoom, point $probe")
            }
        }
    }

    @Test
    fun `the same page point comes back from a panned viewport`() {
        val probe = PdfPoint(123.5f, 456.75f)
        // Every offset the viewport can legally hold, including its extremes.
        val panned = listOf(
            phone(zoom = 2f, offsetY = 0f),
            phone(zoom = 2f, offsetY = 500f),
            phone(zoom = 2f, offsetY = 5_000f),
            phone(zoom = 2f, offsetX = 300f, offsetY = 1_200f),
            phone(zoom = 4f, offsetX = 2_000f, offsetY = 9_999f),
        )
        for (viewport in panned) {
            val screen = viewport.fromPage(1, probe)
            val back = viewport.toPage(1, screen.x, screen.y)
            assertSamePoint(probe, back, "offset ${viewport.offsetX}/${viewport.offsetY}")
        }
    }

    @Test
    fun `the same page point comes back on a different screen, and in landscape`() {
        /*
         * The case that matters for the stored data: a document annotated on a
         * phone, reopened on a tablet, turned sideways.
         *
         * Each viewport puts the point at a *different* screen position — that
         * is the whole point of a responsive layout — and every one of them maps
         * back to the same place on the paper.
         */
        val probe = PdfPoint(300f, 600f)
        val viewports = listOf(
            phone() to "phone portrait",
            phone(zoom = 2.5f) to "phone zoomed",
            tablet() to "tablet portrait",
            tablet(zoom = 1.8f, offsetY = 900f) to "tablet zoomed and scrolled",
            tabletLandscape() to "tablet landscape",
            tabletLandscape(zoom = 3f, offsetY = 400f) to "tablet landscape zoomed",
        )

        val screens = mutableSetOf<Pair<Float, Float>>()
        for ((viewport, label) in viewports) {
            val screen = viewport.fromPage(2, probe)
            screens += screen.x to screen.y
            assertSamePoint(probe, viewport.toPage(2, screen.x, screen.y), label)
        }
        assertTrue(
            "every viewport put the point in the same screen place, so this proves nothing",
            screens.size > 1,
        )
    }

    @Test
    fun `a screen position maps to one page coordinate, whatever route it took`() {
        // The inverse direction of the same claim: start from the finger, not
        // from the page. Two viewports showing the same page point under the
        // same finger must agree about what was touched.
        val a = phone(zoom = 1f)
        val target = PdfPoint(200f, 300f)
        val screenInA = a.fromPage(0, target)

        val b = a.zoomedAround(screenInA.x, screenInA.y, 3f)
        val screenInB = b.fromPage(0, target)

        assertSamePoint(target, a.toPage(0, screenInA.x, screenInA.y), "before the zoom")
        assertSamePoint(target, b.toPage(0, screenInB.x, screenInB.y), "after the zoom")
    }

    // -------------------------------------------------------- 2. pinch anchoring

    @Test
    fun `zooming about a point leaves that point under the finger`() {
        /*
         * What makes a pinch feel attached to the paper.
         *
         * The page coordinate under the focus before the zoom has to be the page
         * coordinate under it afterwards — not approximately, since the error
         * accumulates over a gesture made of dozens of these.
         */
        var viewport = phone(zoom = 1f, offsetY = 600f)
        val focusX = 540f
        val focusY = 1_000f

        val before = viewport.hitTest(focusX, focusY)
        assertNotNull(before)

        for (step in listOf(1.2f, 1.6f, 2.4f, 4f, 2f, 1f)) {
            viewport = viewport.zoomedAround(focusX, focusY, step)
            val after = viewport.hitTest(focusX, focusY)!!
            assertEquals("the focus moved to another page", before!!.pageIndex, after.pageIndex)
            assertSamePoint(before.point, after.point, "after zooming to $step")
        }
    }

    @Test
    fun `zoom is clamped and the offsets are brought back with it`() {
        val wide = phone(zoom = 6f, offsetY = 100_000f)
        assertEquals(PdfViewport.MaxZoom, wide.zoom)
        assertTrue(wide.offsetY <= wide.maxOffsetY + 0.01f)

        val tiny = phone(zoom = 1f).zoomedAround(0f, 0f, 0.1f)
        assertEquals(PdfViewport.MinZoom, tiny.zoom)

        // Zooming back out from a deep scroll must not leave the view past the
        // end of a document that has just become shorter.
        val out = phone(zoom = 6f, offsetY = 50_000f).zoomedAround(540f, 1_000f, 1f)
        assertTrue("offset ${out.offsetY} exceeds ${out.maxOffsetY}", out.offsetY <= out.maxOffsetY + 0.01f)
    }

    // ------------------------------------------------------- 3. page separation

    @Test
    fun `a touch on one page never reports another page, §22`() {
        val viewport = phone()
        for (index in pages.indices) {
            val middle = PdfPoint(
                pages[index].widthPoints / 2f,
                pages[index].heightPoints / 2f,
            )
            val screen = viewport.fromPage(index, middle)
            val hit = viewport.hitTest(screen.x, screen.y)!!
            assertEquals("the middle of page $index", index, hit.pageIndex)
            assertTrue("the middle of page $index should be inside it", hit.inside)
        }
    }

    @Test
    fun `a touch in the gap between pages is reported as outside`() {
        val viewport = phone()
        // Just past the bottom of page 0, inside the gap before page 1.
        val bottom = viewport.fromPage(0, PdfPoint(0f, a4.heightPoints))
        val inGap = viewport.hitTest(540f, bottom.y + viewport.pageGapPx / 2f)!!
        assertFalse("a gap touch must not count as on a page", inGap.inside)
    }

    @Test
    fun `a stroke that runs off a page stays on the page it started on`() {
        /*
         * The reason `toPage` takes the page as an argument instead of working
         * it out. A finger that slides past the bottom edge is still drawing on
         * the page it started on; if the conversion switched pages the stroke
         * would tear in half and reappear at the top of the next one.
         */
        val viewport = phone()
        val belowThePage = viewport.fromPage(0, PdfPoint(300f, a4.heightPoints + 200f))

        // Asked generally, that position is not on page 0 any more.
        assertTrue(viewport.hitTest(belowThePage.x, belowThePage.y)!!.pageIndex > 0)

        // Asked about page 0 specifically, it is page 0's coordinate — past the
        // bottom edge, which is what `clampToPage` then pulls back.
        val inPageZero = viewport.toPage(0, belowThePage.x, belowThePage.y)
        assertTrue("y should be past the page", inPageZero.y > a4.heightPoints)
        assertEquals(
            a4.heightPoints.toDouble(),
            viewport.clampToPage(0, inPageZero).y.toDouble(),
            0.01,
        )
    }

    // -------------------------------------------------- 4. scale and distances

    @Test
    fun `a page fills the width at zoom 1, whatever shape it is`() {
        val viewport = phone()
        for (index in pages.indices) {
            assertEquals(
                "page $index should fill the viewport width",
                viewport.viewportWidthPx.toDouble(),
                viewport.pageWidthPx(index).toDouble(),
                0.01,
            )
        }
        // A landscape page is therefore shorter, not wider.
        assertTrue(viewport.pageHeightPx(2) < viewport.pageHeightPx(0))
    }

    @Test
    fun `a fingertip is a fixed number of pixels and a shrinking number of points`() {
        /*
         * What makes erasing one stroke out of a dense cluster possible: the
         * eraser is a fingertip on the screen, so zooming in makes it cover
         * less of the page.
         */
        val at1x = phone(zoom = 1f).screenToPageDistance(0, 48f)
        val at4x = phone(zoom = 4f).screenToPageDistance(0, 48f)
        assertEquals(at1x.toDouble() / 4.0, at4x.toDouble(), 0.001)

        // And the conversion is invertible.
        val viewport = phone(zoom = 2.5f)
        val points = viewport.screenToPageDistance(0, 33f)
        assertEquals(33.0, viewport.pageToScreenDistance(0, points).toDouble(), 0.001)
    }

    // ------------------------------------------------------- 5. what is on screen

    @Test
    fun `only the pages in view are reported, plus the overscan asked for`() {
        val viewport = phone()
        val visible = viewport.visiblePages()
        assertEquals("the document starts at the top", 0, visible.first)
        assertTrue("a phone screen cannot hold five A4 pages", visible.last < pages.lastIndex)

        val overscanned = viewport.visiblePages(overscan = 1)
        assertEquals(0, overscanned.first)
        assertEquals(visible.last + 1, overscanned.last)
    }

    @Test
    fun `the page indicator names the page filling most of the screen`() {
        val viewport = phone()
        assertEquals(0, viewport.dominantPage())

        // Scrolled so page 1 fills the view.
        val onPageOne = viewport.scrolledToPage(1)
        assertEquals(1, onPageOne.dominantPage())

        /*
         * A sliver of the next page appearing must not move the counter.
         *
         * Scrolled so that page 0 fills all but the last 40 pixels of the
         * viewport — note that this is *not* `pageHeight(0) - 40`, which was the
         * first attempt and leaves a 40-pixel sliver of page *0* with page 1
         * filling everything below it. Page 1 dominates there, correctly.
         */
        val almost = viewport.copy(
            offsetY = viewport.pageHeightPx(0) - viewport.viewportHeightPx + 40f,
        )
        assertEquals(
            "a 40px sliver of page 1 should not claim the counter",
            0,
            almost.dominantPage(),
        )
    }

    @Test
    fun `a rotation keeps the page rather than the pixel offset`() {
        val portrait = phone().scrolledToPage(3)
        assertEquals(3, portrait.dominantPage())

        val rotated = portrait.resized(2160f, 1080f)
        assertEquals(
            "the page in view must survive a rotation",
            3,
            rotated.dominantPage(),
        )
    }

    @Test
    fun `scrolling is clamped to the document`() {
        val viewport = phone()
        assertEquals(0f, viewport.scrolledBy(0f, -5_000f).offsetY)
        val far = viewport.scrolledBy(0f, 1_000_000f)
        assertEquals(far.maxOffsetY, far.offsetY)
        // Nothing to pan sideways at zoom 1: the page already fits.
        assertEquals(0f, viewport.scrolledBy(900f, 0f).offsetX)
    }

    @Test
    fun `content shorter than the viewport is centred rather than jammed upwards`() {
        val single = PdfViewport(
            pages = listOf(a4),
            viewportWidthPx = 1080f,
            viewportHeightPx = 4_000f,
        )
        assertTrue("a short document should be centred", single.originY > 0f)
        // And the round trip still holds with a centring origin in play.
        val probe = PdfPoint(100f, 200f)
        val screen = single.fromPage(0, probe)
        assertSamePoint(probe, single.toPage(0, screen.x, screen.y), "centred")
    }

    // ------------------------------------------------------------ 6. edge cases

    @Test
    fun `an empty document answers without exploding`() {
        val empty = PdfViewport(pages = emptyList(), viewportWidthPx = 1080f, viewportHeightPx = 2160f)
        assertTrue(empty.isEmpty)
        assertEquals(0, empty.pageCount)
        assertEquals(0f, empty.contentHeightPx)
        assertEquals(IntRange.EMPTY, empty.visiblePages())
        assertEquals(0, empty.dominantPage())
        assertEquals(null, empty.hitTest(10f, 10f))
    }

    @Test
    fun `a page with no size falls back rather than dividing by zero`() {
        val broken = PdfViewport(
            pages = listOf(PdfPageSize(0f, 0f)),
            viewportWidthPx = 1080f,
            viewportHeightPx = 2160f,
        )
        // Scale is zero, and nothing throws; the page draws as nothing and the
        // document is still navigable.
        assertEquals(0f, broken.pageScale(0))
        assertEquals(PdfPoint(0f, 0f), broken.toPage(0, 500f, 500f))
    }

    @Test
    fun `a viewport with no width is harmless`() {
        // What the first composition sees, before the canvas has been measured.
        val unmeasured = PdfViewport(pages = pages, viewportWidthPx = 0f, viewportHeightPx = 0f)
        assertTrue(unmeasured.isEmpty)
        assertEquals(0f, unmeasured.pageScale(0))
    }
}
