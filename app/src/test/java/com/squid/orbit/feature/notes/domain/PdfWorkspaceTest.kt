package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.data.AttachmentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The ruler, the render budget, autosave, and what happens to a PDF that will
 * not open.
 *
 * Four small subjects in one file because each is a handful of assertions and
 * all four are properties of the workspace rather than of a mark on a page.
 */
class PdfWorkspaceTest {

    // -------------------------------------------------------------- the ruler

    private val page = PdfPageSize(595f, 842f)

    @Test
    fun `a ruler lands across the middle of its page`() {
        val ruler = PdfRuler.centredOn(page)
        assertEquals(page.widthPoints / 2f, ruler.centerX)
        assertEquals(page.heightPoints / 2f, ruler.centerY)
        assertEquals(0f, ruler.angleRadians)
        assertTrue("a ruler should fit on the page", ruler.lengthPoints <= page.widthPoints)
    }

    @Test
    fun `the three ruler gestures are told apart by where the touch lands`() {
        /*
         * No timing and no pressure: the zone is a function of position alone,
         * which is what makes it feel the same every time and testable at all.
         */
        val ruler = PdfRuler(centerX = 300f, centerY = 400f, lengthPoints = 400f, widthPoints = 50f)
        val band = 20f
        val handle = 40f

        // The middle of the body slides it.
        assertEquals(PdfRulerZone.Move, ruler.zoneAt(PdfPoint(300f, 400f), band, handle))
        // An end cap turns it.
        assertEquals(PdfRulerZone.Rotate, ruler.zoneAt(PdfPoint(480f, 400f), band, handle))
        assertEquals(PdfRulerZone.Rotate, ruler.zoneAt(PdfPoint(120f, 400f), band, handle))
        // Just off the drawing edge draws.
        assertEquals(PdfRulerZone.Draw, ruler.zoneAt(PdfPoint(300f, 435f), band, handle))
        // Well away from it is nothing to do with the ruler.
        assertEquals(PdfRulerZone.Outside, ruler.zoneAt(PdfPoint(300f, 600f), band, handle))
    }

    @Test
    fun `the far side of the ruler is not a drawing edge`() {
        /*
         * A real ruler has one edge you draw along. Making both sides snap
         * would mean a stroke beside the ruler jumping across it, which is
         * worse than no snap at all.
         */
        val ruler = PdfRuler(centerX = 300f, centerY = 400f, lengthPoints = 400f, widthPoints = 50f)
        assertEquals(
            PdfRulerZone.Outside,
            ruler.zoneAt(PdfPoint(300f, 365f), snapBandPoints = 20f, handlePoints = 40f),
        )
    }

    @Test
    fun `a point projected onto the ruler lands on its edge`() {
        val ruler = PdfRuler(centerX = 300f, centerY = 400f, lengthPoints = 400f, widthPoints = 50f)
        val projected = ruler.project(PdfPoint(350f, 460f))
        // Horizontal ruler: the edge is a constant y, and x is preserved.
        assertEquals(ruler.edgeCenter.y.toDouble(), projected.y.toDouble(), 0.01)
        assertEquals(350.0, projected.x.toDouble(), 0.01)
    }

    @Test
    fun `a stroke drawn past the end of the ruler stops at the end`() {
        // What a pencil against a real ruler does, rather than continuing along
        // an imaginary extension of it.
        val ruler = PdfRuler(centerX = 300f, centerY = 400f, lengthPoints = 400f, widthPoints = 50f)
        val beyond = ruler.project(PdfPoint(900f, 420f))
        assertEquals(500.0, beyond.x.toDouble(), 0.01)
    }

    @Test
    fun `projecting along a rotated ruler produces a straight line`() {
        /*
         * The property that makes the ruler a ruler: whatever wobble the hand
         * puts in, every sample lands on one straight line.
         */
        val ruler = PdfRuler(
            centerX = 300f,
            centerY = 400f,
            angleRadians = 0.6f,
            lengthPoints = 400f,
            widthPoints = 50f,
        )
        val wobbly = (0..20).map { PdfPoint(150f + it * 15f, 380f + (it % 3) * 9f) }
        val projected = wobbly.map { ruler.project(it) }
        assertTrue(
            "projected points should be collinear, error was " +
                "${PdfGeometry.straightnessError(projected)}",
            PdfGeometry.straightnessError(projected) < 0.001f,
        )
    }

    @Test
    fun `rotating points the ruler at where the finger is`() {
        val ruler = PdfRuler(centerX = 300f, centerY = 400f)
        val turned = ruler.rotatedTowards(PdfPoint(300f, 600f))
        // Straight down in page space, where y grows downwards.
        assertEquals((Math.PI / 2).toFloat().toDouble(), turned.angleRadians.toDouble(), 0.01)
        // The centre does not move when it turns.
        assertEquals(300f, turned.centerX)
        assertEquals(400f, turned.centerY)
    }

    @Test
    fun `a ruler cannot be pushed off its page`() {
        val ruler = PdfRuler(centerX = -500f, centerY = 9_000f).clampInto(595f, 842f)
        assertEquals(0f, ruler.centerX)
        assertEquals(842f, ruler.centerY)
    }

    @Test
    fun `the ruler frame is its own inverse`() {
        val ruler = PdfRuler(centerX = 120f, centerY = 700f, angleRadians = -1.2f)
        val point = PdfPoint(333f, 222f)
        val round = ruler.fromLocal(ruler.toLocal(point))
        assertEquals(point.x.toDouble(), round.x.toDouble(), 0.01)
        assertEquals(point.y.toDouble(), round.y.toDouble(), 0.01)
    }

    // ------------------------------------------------------ the render budget

    @Test
    fun `a page is rendered at the width it is shown at, up to the cap`() {
        val at1x = PdfRenderPolicy.renderSize(page, viewportWidthPx = 1080f, zoom = 1f)
        assertEquals(1080, at1x.widthPx)
        // Aspect preserved.
        assertEquals(
            (1080f * page.heightPoints / page.widthPoints).toInt().toDouble(),
            at1x.heightPx.toDouble(),
            1.0,
        )

        /*
         * Beyond 1x the width grows with the zoom until a cap binds, and which
         * cap binds first depends on the page.
         *
         * Asserted as a property rather than as exact pixels, because the exact
         * number is the interaction of two limits: an A4 page on a 1080-pixel
         * phone passes [MaxPagePixels] at a little under 2x, so at 2x it is
         * rendered at about 95 % of the width it is drawn at. That is the
         * intended precedence — memory over the last of the sharpness — and
         * pinning the arithmetic would make the test fail every time the budget
         * is tuned, for no gain.
         */
        val at2x = PdfRenderPolicy.renderSize(page, 1080f, zoom = 2f)
        assertTrue("2x should be sharper than 1x", at2x.widthPx > at1x.widthPx)
        assertTrue(at2x.pixels <= PdfRenderPolicy.MaxPagePixels)
        assertTrue("2x should be within 10% of the drawn width", at2x.widthPx >= 1944)

        // Past the caps the bitmap stops growing: the canvas magnifies what it
        // has, which is slightly soft and always smooth.
        val at6x = PdfRenderPolicy.renderSize(page, 1080f, zoom = 6f)
        assertTrue(at6x.widthPx <= (1080f * PdfRenderPolicy.MaxRenderScale).toInt())
        assertTrue(at6x.pixels <= PdfRenderPolicy.MaxPagePixels)
    }

    @Test
    fun `an enormous page is capped by its pixel count`() {
        // A CAD export really is metres across. The width cap alone would still
        // ask for something enormous, so there is a megapixel backstop.
        val huge = PdfPageSize(20_000f, 30_000f)
        val size = PdfRenderPolicy.renderSize(huge, viewportWidthPx = 2560f, zoom = 2.5f)
        assertTrue(
            "a single page asked for ${size.pixels} pixels",
            size.pixels <= PdfRenderPolicy.MaxPagePixels,
        )
    }

    @Test
    fun `opening a three-hundred-page document cannot allocate the document`() {
        /*
         * The failure this policy exists to prevent, as a number.
         *
         * A phone page is about 6 MB of ARGB_8888. Three hundred of them is
         * 1.8 GB and the app is dead before the first page appears. The cache is
         * bounded by the *screen*, so a 300-page file and a 3-page file have the
         * same ceiling.
         */
        val worst = PdfRenderPolicy.worstCaseBytes(page, viewportWidthPx = 1080f)
        assertTrue(
            "the cache ceiling is ${worst / (1024 * 1024)} MB",
            worst < 120L * 1024L * 1024L,
        )
    }

    @Test
    fun `the cache keeps the pages nearest the view`() {
        val keep = PdfRenderPolicy.pagesToKeep(visible = 10..12, pageCount = 300)
        assertTrue("the visible pages must be kept", keep.containsAll(listOf(10, 11, 12)))
        assertTrue(keep.size <= PdfRenderPolicy.MaxCachedPages)
        // Nearest-first, because the page about to be needed is the one next to
        // the page being looked at.
        assertEquals(11, keep.first())
        assertTrue("nothing far away should be kept", keep.none { abs(it - 11) > 3 })
    }

    @Test
    fun `the cache does not keep pages that do not exist`() {
        val atStart = PdfRenderPolicy.pagesToKeep(visible = 0..1, pageCount = 3)
        assertTrue(atStart.all { it in 0..2 })
        val atEnd = PdfRenderPolicy.pagesToKeep(visible = 2..2, pageCount = 3)
        assertTrue(atEnd.all { it in 0..2 })
        assertTrue(PdfRenderPolicy.pagesToKeep(IntRange.EMPTY, 10).isEmpty())
        assertTrue(PdfRenderPolicy.pagesToKeep(0..1, 0).isEmpty())
    }

    // ------------------------------------------------------------- autosave §24

    @Test
    fun `a change waits for quiet before it is written`() {
        var queue = PdfSaveQueue()
        assertTrue(queue.isEmpty)
        assertFalse(queue.shouldFlush(0L))

        queue = queue.touched(1L, nowMillis = 1_000L)
        assertFalse("a write must not happen mid-drag", queue.shouldFlush(1_100L))
        assertTrue(queue.shouldFlush(1_000L + PdfSaveQueue.DebounceMillis))
    }

    @Test
    fun `a continuing drag keeps pushing the write back`() {
        // Sixty changes a second become one write, which is the whole point.
        var queue = PdfSaveQueue()
        var time = 0L
        repeat(60) {
            time += 16L
            queue = queue.touched(1L, time)
        }
        assertEquals("one object was dragged, so one row is dirty", 1, queue.dirty.size)
        assertFalse(queue.shouldFlush(time))
        assertTrue(queue.shouldFlush(time + PdfSaveQueue.DebounceMillis))
    }

    @Test
    fun `several objects moved in one gesture are all written`() {
        var queue = PdfSaveQueue()
        queue = queue.touched(listOf(1L, 2L, 3L), nowMillis = 500L)
        assertEquals(setOf(1L, 2L, 3L), queue.dirty)
        assertTrue(queue.shouldFlush(500L + PdfSaveQueue.DebounceMillis))
        assertTrue(queue.flushed().isEmpty)
    }

    @Test
    fun `the debounce is shorter than reaching for the back button`() {
        // And leaving flushes unconditionally anyway — this is belt as well as
        // braces, so an ordinary move is written before the user could leave.
        assertTrue(PdfSaveQueue.DebounceMillis in 100..800)
    }

    // ----------------------------------------------- a PDF that will not open

    @Test
    fun `every failure says something a person can act on`() {
        for (failure in PdfOpenFailure.entries) {
            val message = failure.message
            assertTrue("$failure has no message", message.isNotBlank())
            assertTrue("$failure does not end as a sentence", message.endsWith("."))
            // No jargon leaking out of the renderer into the user's face.
            for (word in listOf("exception", "null", "IOException", "SecurityException")) {
                assertFalse("$failure mentions $word", message.contains(word, ignoreCase = true))
            }
        }
    }

    @Test
    fun `a password-protected PDF is refused rather than worked around`() {
        /*
         * The platform renderer cannot open an encrypted document, and Orbit
         * does not pretend otherwise. "Yet" is in the message because the
         * limitation is the renderer's rather than a decision — a future Orbit
         * with a different one could lift it.
         */
        val message = PdfOpenFailure.PasswordProtected.message
        assertTrue(message.contains("password-protected"))
        assertTrue(message.contains("yet"))
    }

    @Test
    fun `the import guard believes a declared type and refuses the rest`() {
        // Passing: a real PDF, with and without parameters on the type.
        assertNull(PdfImportGuard.validate("application/pdf", "CV.pdf", 240_000L))
        assertNull(PdfImportGuard.validate("application/pdf; charset=binary", "CV.pdf", 1L))
        assertNull(PdfImportGuard.validate("APPLICATION/PDF", "CV.pdf", 1L))

        // Refused: something else, whatever it is called.
        assertEquals(
            PdfOpenFailure.NotAPdf,
            PdfImportGuard.validate("video/mp4", "actually-a-pdf.pdf", 1L),
        )
        assertEquals(
            PdfOpenFailure.NotAPdf,
            PdfImportGuard.validate("image/jpeg", "scan.pdf", 1L),
        )
    }

    @Test
    fun `with no declared type the name is the only evidence there is`() {
        assertNull(PdfImportGuard.validate(null, "lecture.pdf", 1L))
        assertNull(PdfImportGuard.validate("", "lecture.PDF", 1L))
        assertEquals(PdfOpenFailure.NotAPdf, PdfImportGuard.validate(null, "lecture.mp4", 1L))
        assertEquals(PdfOpenFailure.NotAPdf, PdfImportGuard.validate(null, "lecture", 1L))
    }

    @Test
    fun `a provider that will not report a size is not treated as empty`() {
        /*
         * Cloud providers routinely report 0. Refusing that would refuse real
         * documents from Drive in order to catch a case the copy itself catches
         * a moment later with a better message.
         */
        assertNull(PdfImportGuard.validate("application/pdf", "from-drive.pdf", 0L))
    }

    @Test
    fun `a PDF larger than the ceiling is refused with the size as the reason`() {
        assertEquals(
            PdfOpenFailure.TooLarge,
            PdfImportGuard.validate("application/pdf", "textbook.pdf", PdfLimits.MaxFileBytes + 1),
        )
        assertNull(
            PdfImportGuard.validate("application/pdf", "textbook.pdf", PdfLimits.MaxFileBytes),
        )
    }

    // --------------------------------------------------------- the document card

    @Test
    fun `a document card names its length and its size`() {
        // The size comes from Notes' own `formatFileSize`, which drops the
        // decimal past 100 of a unit — so this is "234 KB", not "234.4 KB".
        assertEquals("12 pages · 234 KB", formatDocumentSummary(12, 240_000L))
        assertEquals("1 page · 2.3 MB", formatDocumentSummary(1, 2_400_000L))
    }

    @Test
    fun `an unknown page count is omitted rather than shown as zero`() {
        /*
         * A row restored from a backup written before the count was recorded has
         * a 0 in it. "2.3 MB" alone is honest; "0 pages" is not, and is exactly
         * the detail that makes a card look broken.
         */
        assertEquals("2.3 MB", formatDocumentSummary(0, 2_400_000L))
        assertFalse(formatDocumentSummary(0, 2_400_000L).contains("page"))
    }

    @Test
    fun `documents and media are separated, and every attachment is one or the other`() {
        val attachments = listOf(
            Attachment(id = 1, noteId = 1, type = AttachmentType.IMAGE, relativePath = "images/a.jpg"),
            Attachment(id = 2, noteId = 1, type = AttachmentType.PDF, relativePath = "pdf/b.pdf"),
            Attachment(id = 3, noteId = 1, type = AttachmentType.VIDEO, relativePath = "videos/c.mp4"),
            Attachment(id = 4, noteId = 1, type = AttachmentType.PDF, relativePath = "pdf/d.pdf"),
        )
        assertEquals(listOf(2L, 4L), attachments.documents.map { it.id })
        assertEquals(listOf(1L, 3L), attachments.visualMedia.map { it.id })
        assertEquals(
            "an attachment must be either a document or media, never both or neither",
            attachments.size,
            attachments.documents.size + attachments.visualMedia.size,
        )
    }

    @Test
    fun `a pdf attachment is recognised by its type and not by its name`() {
        val mislabelled = Attachment(
            id = 1,
            noteId = 1,
            type = AttachmentType.IMAGE,
            relativePath = "images/a.jpg",
            displayName = "definitely-a.pdf",
        )
        assertFalse(PdfImportGuard.isPdf(mislabelled))
        assertFalse(mislabelled.isPdf)
        assertTrue(mislabelled.isVisualMedia)
    }
}
