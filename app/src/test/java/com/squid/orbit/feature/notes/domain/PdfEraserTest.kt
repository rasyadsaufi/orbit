package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Erasing marks, and only marks.
 *
 * ## There is no test here that the PDF survives
 *
 * Because there is nothing to test. Nothing in `PdfEraser` can reach the
 * document: it takes annotations and a point and returns what to do with those
 * annotations. The imported file is opened read-only by the operating system
 * (`PdfPageSource`), so "erasing cannot damage the PDF" is a property of the
 * architecture rather than a behaviour to assert. What *is* worth asserting is
 * everything around it: that the right mark is hit, that the wrong one is not,
 * and that a partial erase leaves clean pieces.
 */
class PdfEraserTest {

    private fun mark(
        id: Long,
        kind: PdfAnnotationKind,
        points: List<PdfPoint>,
        page: Int = 0,
        width: Float = 2f,
        z: Int = 0,
    ) = PdfAnnotation(
        id = id,
        attachmentId = 1,
        pageIndex = page,
        kind = kind,
        geometry = PdfAnnotationCodec.encode(points),
        colorArgb = 0xFF000000.toInt(),
        strokeWidth = width,
        zOrder = z,
    )

    /** A horizontal pen stroke from x=100 to x=300 at y=200. */
    private fun horizontalStroke(id: Long = 1, width: Float = 2f) = mark(
        id = id,
        kind = PdfAnnotationKind.PEN,
        points = (0..20).map { PdfPoint(100f + it * 10f, 200f) },
        width = width,
    )

    // ------------------------------------------------------------- 1. hit tests

    @Test
    fun `an eraser on a stroke touches it, and beside it does not`() {
        val stroke = horizontalStroke()
        assertTrue(PdfEraser.touches(stroke, PdfPoint(200f, 200f), radiusPoints = 6f))
        assertTrue(PdfEraser.touches(stroke, PdfPoint(200f, 205f), radiusPoints = 6f))
        assertFalse(PdfEraser.touches(stroke, PdfPoint(200f, 240f), radiusPoints = 6f))
        // Past the end of the stroke, not merely off its infinite line.
        assertFalse(PdfEraser.touches(stroke, PdfPoint(360f, 200f), radiusPoints = 6f))
    }

    @Test
    fun `a wide highlighter is hit anywhere in the band it covers`() {
        /*
         * The reason half the stroke width counts. A 20-point highlighter draws
         * a 20-point band; testing only against its centre line would mean the
         * user tapping visible ink and nothing happening.
         */
        val band = mark(
            id = 1,
            kind = PdfAnnotationKind.HIGHLIGHTER,
            points = listOf(PdfPoint(100f, 200f), PdfPoint(300f, 200f)),
            width = 20f,
        )
        assertTrue(PdfEraser.touches(band, PdfPoint(200f, 209f), radiusPoints = 0f))
        assertFalse(PdfEraser.touches(band, PdfPoint(200f, 215f), radiusPoints = 0f))
    }

    @Test
    fun `an empty rectangle is hit on its outline and not in its middle`() {
        // What the drawn thing suggests should happen: there is no ink in the
        // middle of an outlined box, so there is nothing there to erase.
        val box = mark(
            id = 1,
            kind = PdfAnnotationKind.RECTANGLE,
            points = listOf(PdfPoint(100f, 100f), PdfPoint(300f, 300f)),
        )
        assertTrue(PdfEraser.touches(box, PdfPoint(100f, 200f), radiusPoints = 4f))
        assertTrue(PdfEraser.touches(box, PdfPoint(200f, 300f), radiusPoints = 4f))
        assertFalse(PdfEraser.touches(box, PdfPoint(200f, 200f), radiusPoints = 4f))
    }

    @Test
    fun `an ellipse is hit on its curve and not inside it`() {
        val oval = mark(
            id = 1,
            kind = PdfAnnotationKind.ELLIPSE,
            points = listOf(PdfPoint(100f, 100f), PdfPoint(300f, 200f)),
        )
        // The rightmost point of the curve.
        assertTrue(PdfEraser.touches(oval, PdfPoint(300f, 150f), radiusPoints = 5f))
        assertFalse(PdfEraser.touches(oval, PdfPoint(200f, 150f), radiusPoints = 5f))
    }

    @Test
    fun `a text box and an image are solid, so anywhere inside counts`() {
        for (kind in listOf(PdfAnnotationKind.TEXT, PdfAnnotationKind.IMAGE)) {
            val solid = mark(
                id = 1,
                kind = kind,
                points = listOf(PdfPoint(100f, 100f), PdfPoint(300f, 200f)),
            )
            assertTrue("$kind middle", PdfEraser.touches(solid, PdfPoint(200f, 150f), 2f))
            assertFalse("$kind outside", PdfEraser.touches(solid, PdfPoint(400f, 150f), 2f))
        }
    }

    // --------------------------------------------------------- 2. the two modes

    @Test
    fun `stroke mode removes the whole mark`() {
        val stroke = horizontalStroke()
        val result = PdfEraser.erase(stroke, PdfPoint(200f, 200f), 8f, PdfEraserMode.Stroke)
        assertEquals(PdfErasure.Removed, result)
    }

    @Test
    fun `partial mode cuts a stroke in two and keeps both ends`() {
        val stroke = horizontalStroke()
        val result = PdfEraser.erase(stroke, PdfPoint(200f, 200f), 15f, PdfEraserMode.Partial)
        assertTrue("expected a split, got $result", result is PdfErasure.Split)

        val pieces = (result as PdfErasure.Split).pieces
        assertEquals("a cut through the middle makes two pieces", 2, pieces.size)
        // The left piece ends before the eraser and the right one starts after.
        assertTrue(pieces[0].last().x < 200f)
        assertTrue(pieces[1].first().x > 200f)
        // And nothing that was inside the eraser survived.
        assertTrue(pieces.flatten().none { it.distanceTo(PdfPoint(200f, 200f)) <= 15f })
    }

    @Test
    fun `erasing the end of a stroke leaves one piece`() {
        val stroke = horizontalStroke()
        val result = PdfEraser.erase(stroke, PdfPoint(300f, 200f), 25f, PdfEraserMode.Partial)
        val pieces = (result as PdfErasure.Split).pieces
        assertEquals(1, pieces.size)
        assertTrue(pieces[0].last().x < 290f)
    }

    @Test
    fun `erasing all of a stroke removes it rather than leaving nothing`() {
        /*
         * The distinction matters to the caller: `Removed` means delete the row,
         * and a `Split` with no pieces would mean "replace it with nothing",
         * which is the same outcome reached by a more confusing route.
         */
        val short = mark(
            id = 1,
            kind = PdfAnnotationKind.PEN,
            points = listOf(PdfPoint(200f, 200f), PdfPoint(204f, 200f)),
        )
        val result = PdfEraser.erase(short, PdfPoint(202f, 200f), 40f, PdfEraserMode.Partial)
        assertEquals(PdfErasure.Removed, result)
    }

    @Test
    fun `a speck left by a partial erase is dropped rather than kept`() {
        // Two points a fraction of a point apart is something the user cannot
        // see and cannot find again to erase.
        val pieces = PdfEraser.split(
            points = listOf(
                PdfPoint(0f, 0f),
                PdfPoint(0.3f, 0f),
                PdfPoint(100f, 0f),
                PdfPoint(200f, 0f),
            ),
            at = PdfPoint(50f, 0f),
            reach = 10f,
        )
        assertTrue(
            "the 0.3-point fragment should have been dropped",
            pieces.all { PdfGeometry.polylineLength(it) >= PdfEraser.MinPieceLengthPoints },
        )
    }

    @Test
    fun `partial mode still removes a shape whole`() {
        /*
         * A rectangle with a bite out of it is not a rectangle. Shapes, text and
         * images go whole in both modes, which is stated rather than discovered
         * — an eraser that silently did nothing to a shape would read as a bug.
         */
        /*
         * Each kind is probed where it actually is.
         *
         * An ellipse inscribed in a box does not pass through the box's
         * corners — probing (100,100) for all five reported the ellipse as
         * untouched, which was the test aiming at empty space rather than a bug.
         * So a corner for the box and the line, the leftmost point of the curve
         * for the ellipse, and the middle for the solid kinds.
         */
        val probes = mapOf(
            PdfAnnotationKind.LINE to PdfPoint(100f, 100f),
            PdfAnnotationKind.RECTANGLE to PdfPoint(100f, 100f),
            PdfAnnotationKind.ELLIPSE to PdfPoint(100f, 200f),
            PdfAnnotationKind.TEXT to PdfPoint(200f, 200f),
            PdfAnnotationKind.IMAGE to PdfPoint(200f, 200f),
        )
        for ((kind, at) in probes) {
            val shape = mark(
                id = 1,
                kind = kind,
                points = listOf(PdfPoint(100f, 100f), PdfPoint(300f, 300f)),
            )
            assertTrue("the probe for $kind missed it", PdfEraser.touches(shape, at, 10f))
            val result = PdfEraser.erase(shape, at, 10f, PdfEraserMode.Partial)
            assertEquals("$kind should go whole", PdfErasure.Removed, result)
        }
    }

    @Test
    fun `an eraser that touches nothing changes nothing`() {
        val stroke = horizontalStroke()
        assertEquals(
            PdfErasure.Unaffected,
            PdfEraser.erase(stroke, PdfPoint(0f, 0f), 5f, PdfEraserMode.Stroke),
        )
    }

    // -------------------------------------------------------------- 3. the pass

    @Test
    fun `a pass only reports the page it was given`() {
        // Erasing on page 2 must not reach page 3's ink, however close the
        // coordinates look — the pages have their own coordinate spaces.
        val annotations = listOf(
            horizontalStroke(id = 1),
            mark(
                id = 2,
                kind = PdfAnnotationKind.PEN,
                points = (0..20).map { PdfPoint(100f + it * 10f, 200f) },
                page = 1,
            ),
        )
        val hits = PdfEraser.pass(annotations, 0, PdfPoint(200f, 200f), 8f, PdfEraserMode.Stroke)
        assertEquals(listOf(1L), hits.map { it.first.id })
    }

    @Test
    fun `a pass reports the topmost mark first`() {
        // So a caller erasing one mark at a time takes the one on top, which is
        // what a finger expects to grab.
        val annotations = listOf(
            horizontalStroke(id = 1).copy(zOrder = 0),
            horizontalStroke(id = 2).copy(zOrder = 5),
            horizontalStroke(id = 3).copy(zOrder = 2),
        )
        val hits = PdfEraser.pass(annotations, 0, PdfPoint(200f, 200f), 8f, PdfEraserMode.Stroke)
        assertEquals(listOf(2L, 3L, 1L), hits.map { it.first.id })
    }

    @Test
    fun `a pass over empty space is empty`() {
        assertTrue(
            PdfEraser.pass(
                listOf(horizontalStroke()),
                0,
                PdfPoint(500f, 500f),
                8f,
                PdfEraserMode.Stroke,
            ).isEmpty(),
        )
    }

    @Test
    fun `an unusable row cannot be erased, because it was never drawn`() {
        val corrupt = PdfAnnotation(
            id = 1,
            attachmentId = 1,
            pageIndex = 0,
            kind = PdfAnnotationKind.PEN,
            geometry = "nonsense",
            colorArgb = 0,
        )
        // `pass` works from the drawable set, so a row that draws nothing is
        // not offered to the eraser — consistent with what is on screen.
        assertTrue(
            PdfEraser.pass(listOf(corrupt), 0, PdfPoint(0f, 0f), 50f, PdfEraserMode.Stroke)
                .isEmpty(),
        )
    }
}
