package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The annotation model: what is stored, how it is read back, and which page it
 * belongs to.
 *
 * ## The codec's contract is that it cannot throw
 *
 * A geometry string is not always something Orbit wrote. It can arrive from a
 * restored backup, from a database copied off another build, or from a row
 * half-written by a process that died mid-insert. A parser that threw on any of
 * those would take down the page it was drawing, so the tests here feed it
 * deliberate rubbish and require an answer rather than an exception.
 */
class PdfAnnotationTest {

    private fun stroke(
        id: Long = 1,
        page: Int = 0,
        points: List<PdfPoint>,
        kind: PdfAnnotationKind = PdfAnnotationKind.PEN,
        z: Int = 0,
        width: Float = 2f,
    ) = PdfAnnotation(
        id = id,
        attachmentId = 7,
        pageIndex = page,
        kind = kind,
        geometry = PdfAnnotationCodec.encode(points),
        colorArgb = 0xFF101010.toInt(),
        strokeWidth = width,
        zOrder = z,
    )

    // ------------------------------------------------------------- 1. the codec

    @Test
    fun `points survive a round trip at the stored precision`() {
        val points = listOf(
            PdfPoint(0f, 0f),
            PdfPoint(72f, 144f),
            PdfPoint(73.5f, 145.25f),
            PdfPoint(595.28f, 841.89f),
            PdfPoint(-12.5f, 3.75f),
        )
        val decoded = PdfAnnotationCodec.decode(PdfAnnotationCodec.encode(points))
        assertEquals(points.size, decoded.size)
        for ((expected, actual) in points.zip(decoded)) {
            // Two decimals of a point: 1/7200 inch, far below the thinnest pen.
            assertEquals(expected.x.toDouble(), actual.x.toDouble(), 0.005)
            assertEquals(expected.y.toDouble(), actual.y.toDouble(), 0.005)
        }
    }

    @Test
    fun `whole numbers are stored without a pointless decimal`() {
        // Most points of a hand-drawn stroke land on a whole fraction, and two
        // bytes a point adds up over a few hundred strokes.
        assertEquals("72,144", PdfAnnotationCodec.encode(listOf(PdfPoint(72f, 144f))))
    }

    @Test
    fun `decoding never throws, whatever it is given`() {
        val rubbish = listOf(
            "",
            "   ",
            ",",
            "abc",
            "1,",
            ",2",
            "1,2,3",
            "NaN,4",
            "1,2  3,4",
            "1,2 bad 5,6",
            "99999999999999999999,1",
            "1,2\n3,4",
            "\u0000\u0001",
            "-,-",
            "1.2.3,4",
        )
        for (input in rubbish) {
            // The contract: an answer, not an exception.
            val decoded = PdfAnnotationCodec.decode(input)
            assertNotNull("decode returned null for `$input`", decoded)
        }
    }

    @Test
    fun `an unreadable point is skipped and the readable ones survive`() {
        /*
         * A damaged stroke loses a point rather than the whole mark. The
         * alternative — refusing the row — would lose a stroke the user can
         * still see most of, and could not erase.
         */
        val decoded = PdfAnnotationCodec.decode("1,2 broken 5,6 ,, 9,10")
        assertEquals(listOf(PdfPoint(1f, 2f), PdfPoint(5f, 6f), PdfPoint(9f, 10f)), decoded)
    }

    @Test
    fun `a non-finite coordinate is refused rather than stored`() {
        // Infinity in a path makes a canvas draw nothing at all, silently, so
        // it is dropped at the boundary.
        assertTrue(PdfAnnotationCodec.decode("Infinity,1 1,1").all { it.x.isFinite() })
    }

    @Test
    fun `an empty list encodes and decodes as nothing`() {
        assertEquals("", PdfAnnotationCodec.encode(emptyList()))
        assertEquals(emptyList<PdfPoint>(), PdfAnnotationCodec.decode(""))
    }

    // --------------------------------------------------------- 2. derived shape

    @Test
    fun `a corner pair is normalised whichever way it was dragged`() {
        val forwards = stroke(
            points = listOf(PdfPoint(10f, 20f), PdfPoint(110f, 220f)),
            kind = PdfAnnotationKind.RECTANGLE,
        )
        val backwards = stroke(
            points = listOf(PdfPoint(110f, 220f), PdfPoint(10f, 20f)),
            kind = PdfAnnotationKind.RECTANGLE,
        )
        assertEquals(forwards.rect, backwards.rect)
        assertEquals(PdfRect(10f, 20f, 110f, 220f), forwards.rect)
    }

    @Test
    fun `a stroke has no rect, and a shape has no stroke path semantics`() {
        assertNull(stroke(points = listOf(PdfPoint(0f, 0f), PdfPoint(1f, 1f))).rect)
        assertNotNull(
            stroke(
                points = listOf(PdfPoint(0f, 0f), PdfPoint(1f, 1f)),
                kind = PdfAnnotationKind.ELLIPSE,
            ).rect,
        )
    }

    @Test
    fun `a bounding box includes half the stroke width`() {
        /*
         * What a hit test has to work against. A 12-point highlighter drawn
         * along a line covers a 12-point band, and a box around the bare path
         * would miss most of what the user can see and tap.
         */
        val wide = stroke(
            points = listOf(PdfPoint(100f, 100f), PdfPoint(200f, 100f)),
            kind = PdfAnnotationKind.HIGHLIGHTER,
            width = 14f,
        )
        val box = wide.boundingBox!!
        assertEquals(93.0, box.left.toDouble(), 0.01)
        assertEquals(207.0, box.right.toDouble(), 0.01)
        assertEquals(14.0, box.height.toDouble(), 0.01)
    }

    // ------------------------------------------------------- 3. what is drawable

    @Test
    fun `a stroke with one point is not drawable`() {
        // A tap is stored as two coincident points by the drawing code, so a
        // single-point row can only come from damage.
        assertFalse(stroke(points = listOf(PdfPoint(5f, 5f))).isUsable)
        assertTrue(stroke(points = listOf(PdfPoint(5f, 5f), PdfPoint(5f, 5f))).isUsable)
    }

    @Test
    fun `a text box with nothing written in it is not drawable`() {
        val empty = stroke(
            points = listOf(PdfPoint(0f, 0f), PdfPoint(100f, 30f)),
            kind = PdfAnnotationKind.TEXT,
        )
        assertFalse(empty.isUsable)
        assertFalse(empty.copy(text = "   ").isUsable)
        assertTrue(empty.copy(text = "note").isUsable)
    }

    @Test
    fun `a zero-sized shape is a mis-tap and is not drawable`() {
        val dot = stroke(
            points = listOf(PdfPoint(50f, 50f), PdfPoint(50f, 50f)),
            kind = PdfAnnotationKind.RECTANGLE,
        )
        assertFalse(dot.isUsable)
        // A line with no width but real height is still a line.
        val vertical = stroke(
            points = listOf(PdfPoint(50f, 50f), PdfPoint(50f, 150f)),
            kind = PdfAnnotationKind.LINE,
        )
        assertTrue(vertical.isUsable)
    }

    @Test
    fun `an unusable row is dropped rather than drawn at the origin`() {
        val annotations = listOf(
            stroke(id = 1, points = listOf(PdfPoint(1f, 1f), PdfPoint(2f, 2f))),
            stroke(id = 2, points = listOf(PdfPoint(9f, 9f))),
            PdfAnnotation(
                id = 3,
                attachmentId = 7,
                pageIndex = 0,
                kind = PdfAnnotationKind.PEN,
                geometry = "hopelessly corrupt",
                colorArgb = 0,
            ),
        )
        assertEquals(listOf(1L), annotations.drawable().map { it.id })
    }

    // ------------------------------------------------------- 4. page separation

    @Test
    fun `marks are page-scoped, §22`() {
        /*
         * Drawing on page 3 must never appear on page 2 or 4. The model
         * enforces it rather than the drawing code: a page's layer is built by
         * filtering, so there is no path by which a mark reaches another page.
         */
        val annotations = listOf(
            stroke(id = 1, page = 2, points = listOf(PdfPoint(1f, 1f), PdfPoint(2f, 2f))),
            stroke(id = 2, page = 3, points = listOf(PdfPoint(1f, 1f), PdfPoint(2f, 2f))),
            stroke(id = 3, page = 2, points = listOf(PdfPoint(3f, 3f), PdfPoint(4f, 4f))),
            stroke(id = 4, page = 4, points = listOf(PdfPoint(1f, 1f), PdfPoint(2f, 2f))),
        )
        assertEquals(listOf(1L, 3L), annotations.onPage(2).map { it.id })
        assertEquals(listOf(2L), annotations.onPage(3).map { it.id })
        assertEquals(emptyList<Long>(), annotations.onPage(0).map { it.id })
    }

    @Test
    fun `draw order is z-order then id`() {
        // Two marks made in the same millisecond still stack in the order they
        // were made, rather than in whatever order the query returned.
        val annotations = listOf(
            stroke(id = 9, points = listOf(PdfPoint(1f, 1f), PdfPoint(2f, 2f)), z = 0),
            stroke(id = 3, points = listOf(PdfPoint(1f, 1f), PdfPoint(2f, 2f)), z = 2),
            stroke(id = 5, points = listOf(PdfPoint(1f, 1f), PdfPoint(2f, 2f)), z = 0),
        )
        assertEquals(listOf(5L, 9L, 3L), annotations.drawable().map { it.id })
    }

    @Test
    fun `the next z-order is per page, not per document`() {
        // So inserting on page 40 does not push page 1's marks into the
        // thousands for no reason.
        val annotations = listOf(
            stroke(id = 1, page = 0, points = listOf(PdfPoint(1f, 1f), PdfPoint(2f, 2f)), z = 7),
            stroke(id = 2, page = 5, points = listOf(PdfPoint(1f, 1f), PdfPoint(2f, 2f)), z = 2),
        )
        assertEquals(8, annotations.nextZOrder(0))
        assertEquals(3, annotations.nextZOrder(5))
        assertEquals(0, annotations.nextZOrder(9))
    }

    // ------------------------------------------------------------ 5. page space

    @Test
    fun `a stored coordinate is a page coordinate, and nothing converts it`() {
        /*
         * A property test for the one invariant the brief is most insistent
         * about: what is stored is page space, so the same annotation read on
         * any device gives the same numbers. There is no device in this test —
         * which is the point. The row holds points, and points do not depend on
         * a screen.
         */
        val mark = stroke(points = listOf(PdfPoint(72f, 144f), PdfPoint(144f, 288f)))
        assertEquals(listOf(PdfPoint(72f, 144f), PdfPoint(144f, 288f)), mark.points)

        // Those same page coordinates land in different screen places on
        // different devices, and come back identical — which is `PdfViewportTest`'s
        // job, and is asserted here only to tie the two together.
        val phone = PdfViewport(listOf(PdfPageSize(595f, 842f)), 1080f, 2160f)
        val tablet = PdfViewport(listOf(PdfPageSize(595f, 842f)), 1600f, 2560f, zoom = 2f)
        assertTrue(phone.fromPage(0, mark.points[0]) != tablet.fromPage(0, mark.points[0]))
        assertEquals(
            mark.points[0].x.toDouble(),
            tablet.toPage(0, tablet.fromPage(0, mark.points[0])).x.toDouble(),
            0.01,
        )
    }

    @Test
    fun `the pdf-native y flip is available for an exporter and used nowhere else`() {
        // Orbit stores y downwards from the top, which is what the renderer and
        // the canvas both use. The PDF specification counts upwards from the
        // bottom, so an exporter needs one subtraction — recorded here so
        // whoever writes one does not have to work out which way up we were.
        assertEquals(842f - 100f, PdfPoint(0f, 100f).pdfNativeY(842f))
    }
}
