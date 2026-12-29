package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

/**
 * Lasso selection, and moving, resizing and turning what it caught.
 *
 * ## What is being pinned
 *
 * Two things, mostly. That the lasso catches what a person drawing a ring round
 * their handwriting would expect — which is *touched*, not *enclosed* — and that
 * the three transforms are geometry rather than approximations: a rotation by
 * `+θ` then `−θ` must return the original points, and a resize must move the
 * stroke width with the stroke.
 *
 * None of these tests touch a page, a viewport or a zoom, which is the point:
 * a selection moves marks in page space and cannot move the document.
 */
class PdfSelectionTest {

    private fun mark(
        id: Long,
        kind: PdfAnnotationKind,
        points: List<PdfPoint>,
        width: Float = 2f,
        rotation: Float = 0f,
        z: Int = 0,
    ) = PdfAnnotation(
        id = id,
        attachmentId = 1,
        pageIndex = 0,
        kind = kind,
        geometry = PdfAnnotationCodec.encode(points),
        colorArgb = 0xFF000000.toInt(),
        strokeWidth = width,
        rotation = rotation,
        zOrder = z,
    )

    /** A horizontal pen stroke from x=100 to x=300 at y=200. */
    private fun stroke(id: Long = 1L, width: Float = 2f) = mark(
        id,
        PdfAnnotationKind.PEN,
        (0..10).map { PdfPoint(100f + it * 20f, 200f) },
        width = width,
    )

    /** A box from (100,100) to (200,160). */
    private fun box(
        id: Long = 2L,
        kind: PdfAnnotationKind = PdfAnnotationKind.RECTANGLE,
        rotation: Float = 0f,
    ) = mark(
        id,
        kind,
        listOf(PdfPoint(100f, 100f), PdfPoint(200f, 160f)),
        rotation = rotation,
    )

    private fun ring(cx: Float, cy: Float, r: Float, n: Int = 24): List<PdfPoint> =
        (0 until n).map {
            val a = it.toFloat() / n * 2f * PI.toFloat()
            PdfPoint(cx + r * kotlin.math.cos(a), cy + r * kotlin.math.sin(a))
        }

    // ------------------------------------------------------- what a lasso catches

    @Test
    fun `a loop round a stroke catches it`() {
        val lasso = PdfLasso(ring(200f, 200f, 150f))
        assertTrue(lasso.catches(stroke()))
    }

    @Test
    fun `a loop nowhere near a stroke catches nothing`() {
        val lasso = PdfLasso(ring(600f, 600f, 50f))
        assertFalse(lasso.catches(stroke()))
    }

    @Test
    fun `a loop crossing a stroke between two of its samples still catches it`() {
        /*
         * The reason the rule is "touched" rather than "enclosed", and the exact
         * case a containment-only test gets wrong.
         *
         * The stroke is sampled every 20 points, at x = 100, 120, 140 … This
         * ring is centred at x = 210 with radius 6, so it sits strictly *between*
         * the samples at 200 and 220 and contains none of them — yet the segment
         * joining those two samples runs straight through it. A person who draws
         * a small ring on a line means to have caught the line, and only the
         * segment-crossing half of the test can tell them so.
         *
         * Checked both ways round: if containment alone would have answered this,
         * the test would prove nothing about crossing.
         */
        val lasso = PdfLasso(ring(210f, 200f, 6f))
        val points = PdfAnnotationCodec.decode(stroke().geometry)
        assertFalse(
            "the ring encloses a sample, so this test is not about crossing",
            points.any { PdfGeometry.polygonContains(lasso.points, it) },
        )
        assertTrue("a ring drawn across the stroke did not catch it", lasso.catches(stroke()))
    }

    @Test
    fun `a lasso with fewer than three points catches nothing`() {
        // Two points are a line, and a line encloses nothing. A tap must not
        // silently select the whole page.
        assertFalse(PdfLasso(listOf(PdfPoint(0f, 0f), PdfPoint(10f, 10f))).catches(stroke()))
        assertFalse(PdfLasso().isUsable)
    }

    @Test
    fun `catchesIn returns the ids of everything caught and nothing else`() {
        val near = stroke(id = 1L)
        val far = mark(2L, PdfAnnotationKind.PEN, listOf(PdfPoint(900f, 900f), PdfPoint(950f, 900f)))
        val lasso = PdfLasso(ring(200f, 200f, 150f))
        assertEquals(setOf(1L), lasso.catchesIn(listOf(near, far)))
    }

    @Test
    fun `a boxed mark is caught by its outline, turned when it is turned`() {
        // A tall thin box turned 90° lies where an unturned one does not, and a
        // lasso placed over the turned position must catch it.
        val tall = mark(
            3L,
            PdfAnnotationKind.TEXT,
            listOf(PdfPoint(190f, 100f), PdfPoint(210f, 300f)),
            rotation = (PI / 2).toFloat(),
        )
        // Turned about its centre (200, 200), the box now runs horizontally.
        val besideIt = PdfLasso(ring(290f, 200f, 20f))
        assertTrue("a turned box was tested at its unturned position", besideIt.catches(tall))
    }

    // ------------------------------------------------------------------ bounds

    @Test
    fun `selection bounds cover every mark in it`() {
        val a = stroke(id = 1L)                       // x 100..300, y 200
        val b = box(id = 2L)                          // 100,100 .. 200,160
        val selection = PdfSelection.of(setOf(1L, 2L))
        val bounds = selection.bounds(listOf(a, b))
        assertNotNull(bounds)
        assertEquals(100f, bounds!!.left, 0.01f)
        assertEquals(100f, bounds.top, 0.01f)
        assertEquals(300f, bounds.right, 0.01f)
        assertEquals(200f, bounds.bottom, 0.01f)
    }

    @Test
    fun `an empty selection has no bounds rather than a zero-sized one`() {
        // A zero box would draw a dot of handles in the corner of the page.
        assertNull(PdfSelection().bounds(listOf(stroke())))
    }

    @Test
    fun `a selection naming an id that is gone simply does not find it`() {
        // Ids are kept rather than copies precisely so this is harmless: an undo
        // removed the stroke, and the selection shrinks instead of writing a
        // stale copy back.
        val selection = PdfSelection.of(setOf(1L, 99L))
        assertEquals(1, selection.resolve(listOf(stroke(id = 1L))).size)
    }

    // -------------------------------------------------------------- transforms

    @Test
    fun `moving a selection moves its marks and nothing else`() {
        val before = stroke()
        val after = PdfTransform.translate(before, dx = 50f, dy = -30f)
        val points = PdfAnnotationCodec.decode(after.geometry)
        assertEquals(150f, points.first().x, 0.01f)
        assertEquals(170f, points.first().y, 0.01f)
        // The things that are not position stay exactly as they were.
        assertEquals(before.strokeWidth, after.strokeWidth, 0f)
        assertEquals(before.colorArgb, after.colorArgb)
        assertEquals(before.kind, after.kind)
        assertEquals(before.id, after.id)
    }

    @Test
    fun `resizing scales the stroke width with the stroke`() {
        // A stroke that keeps a hairline width while everything round it doubles
        // looks like a bug, because it is one.
        val before = stroke(width = 2f)
        val after = PdfTransform.scale(
            before,
            anchor = PdfPoint(100f, 200f),
            scaleX = 2f,
            scaleY = 2f,
        )
        assertEquals(4f, after.strokeWidth, 0.01f)
        val points = PdfAnnotationCodec.decode(after.geometry)
        assertEquals(100f, points.first().x, 0.01f)   // the anchor stays put
        assertEquals(500f, points.last().x, 0.01f)    // 100 + (300-100) * 2
    }

    @Test
    fun `a non-uniform resize takes the average for the width`() {
        val after = PdfTransform.scale(
            stroke(width = 2f),
            anchor = PdfPoint(100f, 200f),
            scaleX = 3f,
            scaleY = 1f,
        )
        assertEquals(4f, after.strokeWidth, 0.01f)    // 2 * (3 + 1) / 2
    }

    @Test
    fun `turning a stroke and turning it back returns the original points`() {
        /*
         * The property that says rotation is geometry rather than an
         * approximation. Anything that accumulated drift would fail here, and
         * drift is exactly what a user would see as their handwriting slowly
         * melting after a few rotations.
         */
        val before = stroke()
        val pivot = PdfPoint(200f, 200f)
        val there = PdfTransform.rotate(before, pivot, 0.7f)
        val back = PdfTransform.rotate(there, pivot, -0.7f)

        val original = PdfAnnotationCodec.decode(before.geometry)
        val returned = PdfAnnotationCodec.decode(back.geometry)
        assertEquals(original.size, returned.size)
        for (i in original.indices) {
            assertTrue(
                "point $i drifted: ${original[i]} vs ${returned[i]}",
                abs(original[i].x - returned[i].x) < 0.05f &&
                    abs(original[i].y - returned[i].y) < 0.05f,
            )
        }
    }

    @Test
    fun `turning a stroke writes the angle into its points, not into the field`() {
        // Which is what keeps the eraser, the splitter and every hit test free
        // of any knowledge that rotation exists.
        val after = PdfTransform.rotate(stroke(), PdfPoint(200f, 200f), 0.5f)
        assertEquals(0f, after.rotation, 0f)
        assertFalse(after.geometry == stroke().geometry)
    }

    @Test
    fun `turning a boxed mark moves its centre and accumulates the angle`() {
        // A box has only two corners and nowhere to put an angle, so the angle
        // is the field and the corners only move.
        val before = box()                              // centre (150, 130)
        val pivot = PdfPoint(150f, 230f)
        val after = PdfTransform.rotate(before, pivot, PI.toFloat())

        assertEquals(PI.toFloat(), after.rotation, 0.001f)
        val bounds = PdfGeometry.bounds(PdfAnnotationCodec.decode(after.geometry))!!
        // Half a turn about a pivot 100 below the centre puts the centre 100 above it.
        assertEquals(150f, bounds.centerX, 0.01f)
        assertEquals(330f, bounds.centerY, 0.01f)
    }

    @Test
    fun `rotation accumulates rather than replacing`() {
        val once = PdfTransform.rotate(box(), PdfPoint(150f, 130f), 0.4f)
        val twice = PdfTransform.rotate(once, PdfPoint(150f, 130f), 0.4f)
        assertEquals(0.8f, twice.rotation, 0.001f)
    }

    @Test
    fun `a zero rotation changes nothing at all`() {
        val before = box()
        assertEquals(before, PdfTransform.rotate(before, PdfPoint(0f, 0f), 0f))
    }

    @Test
    fun `clamping brings a mark dragged off the page back on`() {
        val offLeft = PdfTransform.translate(stroke(), dx = -500f, dy = 0f)
        val fixed = PdfTransform.clampInto(offLeft, pageWidth = 600f, pageHeight = 800f)
        val bounds = PdfGeometry.bounds(PdfAnnotationCodec.decode(fixed.geometry))!!
        assertTrue("still off the page: $bounds", bounds.left >= -0.01f)
    }

    // --------------------------------------------------------------- handles

    @Test
    fun `the rotate knob sits outside the box, above it`() {
        val bounds = PdfRect(100f, 100f, 200f, 160f)
        val knob = PdfSelectionGeometry.rotateHandle(bounds)
        assertEquals(150f, knob.x, 0.01f)
        assertTrue("the knob is inside the box", knob.y < bounds.top)
    }

    @Test
    fun `a touch finds the handle it is nearest, and the body otherwise`() {
        val bounds = PdfRect(100f, 100f, 200f, 160f)
        assertEquals(
            PdfSelectionHandle.TopLeft,
            PdfSelectionGeometry.handleAt(bounds, PdfPoint(102f, 102f)),
        )
        assertEquals(
            PdfSelectionHandle.BottomRight,
            PdfSelectionGeometry.handleAt(bounds, PdfPoint(198f, 158f)),
        )
        assertEquals(
            PdfSelectionHandle.Rotate,
            PdfSelectionGeometry.handleAt(bounds, PdfSelectionGeometry.rotateHandle(bounds)),
        )
        assertEquals(
            PdfSelectionHandle.Move,
            PdfSelectionGeometry.handleAt(bounds, PdfPoint(150f, 130f)),
        )
        assertEquals(
            PdfSelectionHandle.None,
            PdfSelectionGeometry.handleAt(bounds, PdfPoint(400f, 400f)),
        )
    }

    @Test
    fun `a resize holds the opposite corner still`() {
        val bounds = PdfRect(100f, 100f, 200f, 160f)
        assertEquals(
            PdfPoint(200f, 160f),
            PdfSelectionGeometry.anchorFor(bounds, PdfSelectionHandle.TopLeft),
        )
        assertEquals(
            PdfPoint(100f, 100f),
            PdfSelectionGeometry.anchorFor(bounds, PdfSelectionHandle.BottomRight),
        )
    }

    @Test
    fun `dragging a corner to twice its distance doubles the selection`() {
        val bounds = PdfRect(100f, 100f, 200f, 160f)
        val (sx, sy) = PdfSelectionGeometry.scaleFor(
            bounds,
            PdfSelectionHandle.BottomRight,
            to = PdfPoint(300f, 220f),      // anchor is (100,100): 200 wide, 120 tall
        )
        assertEquals(2f, sx, 0.01f)
        assertEquals(2f, sy, 0.01f)
    }

    @Test
    fun `a corner dragged past its anchor does not mirror the selection`() {
        // Flipping handwriting backwards reads as a glitch, never as an intent.
        val bounds = PdfRect(100f, 100f, 200f, 160f)
        val (sx, sy) = PdfSelectionGeometry.scaleFor(
            bounds,
            PdfSelectionHandle.BottomRight,
            to = PdfPoint(50f, 40f),
        )
        assertTrue("mirrored horizontally", sx > 0f)
        assertTrue("mirrored vertically", sy > 0f)
    }

    @Test
    fun `a selection cannot be squashed to nothing`() {
        val bounds = PdfRect(100f, 100f, 200f, 160f)
        val (sx, sy) = PdfSelectionGeometry.scaleFor(
            bounds,
            PdfSelectionHandle.BottomRight,
            to = PdfPoint(100f, 100f),      // dragged onto the anchor itself
        )
        assertTrue("collapsed to zero width", sx > 0f)
        assertTrue("collapsed to zero height", sy > 0f)
    }

    // ------------------------------------------------------------------ tapping

    @Test
    fun `a tap picks the topmost mark under it`() {
        val under = mark(1L, PdfAnnotationKind.PEN, listOf(PdfPoint(100f, 200f), PdfPoint(300f, 200f)), z = 0)
        val over = mark(2L, PdfAnnotationKind.PEN, listOf(PdfPoint(100f, 200f), PdfPoint(300f, 200f)), z = 5)
        assertEquals(
            2L,
            annotationAt(listOf(under, over), PdfPoint(200f, 200f), slop = 6f)?.id,
        )
    }

    @Test
    fun `a tap on empty paper picks nothing`() {
        assertNull(annotationAt(listOf(stroke()), PdfPoint(500f, 500f), slop = 6f))
    }

    @Test
    fun `a tap on a turned box tests the box where it actually is`() {
        val tall = mark(
            3L,
            PdfAnnotationKind.IMAGE,
            listOf(PdfPoint(190f, 100f), PdfPoint(210f, 300f)),
            rotation = (PI / 2).toFloat(),
        )
        // Turned, the box lies horizontally through (280, 200).
        assertNotNull(annotationAt(listOf(tall), PdfPoint(280f, 200f), slop = 2f))
        // And no longer covers where it used to be, well above its centre.
        assertNull(annotationAt(listOf(tall), PdfPoint(200f, 115f), slop = 2f))
    }
}
