package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Shape assist, and in particular its refusals.
 *
 * ## The test that matters most is the negative one
 *
 * A recogniser that turns a rough circle into a clean one is pleasant. A
 * recogniser that turns the word "the" into a rectangle has ruined a page of
 * notes, and the user cannot get the handwriting back. So the cases below are
 * weighted accordingly: three kinds of shape that must be recognised, and a
 * larger set of things that must be left exactly as they were — handwriting,
 * short marks, open curves, zigzags, spirals.
 *
 * ## The strokes are generated, with noise
 *
 * A perfect mathematical circle proves nothing: nobody draws one. Every shape
 * here is built with jitter added at a scale comparable to real hand tremor, and
 * seeded so a failure is reproducible rather than occasional.
 */
class PdfShapeAssistTest {

    private val random = Random(20261013)

    /** Hand tremor, roughly: a point or two off the ideal path. */
    private fun jitter(amount: Float = 1.6f): Float = (random.nextFloat() - 0.5f) * 2f * amount

    private fun line(
        from: PdfPoint,
        to: PdfPoint,
        steps: Int = 40,
        noise: Float = 1.6f,
    ): List<PdfPoint> = (0..steps).map { step ->
        val t = step.toFloat() / steps
        PdfPoint(
            x = from.x + (to.x - from.x) * t + jitter(noise),
            y = from.y + (to.y - from.y) * t + jitter(noise),
        )
    }

    private fun circle(
        cx: Float,
        cy: Float,
        radius: Float,
        steps: Int = 60,
        noise: Float = 2.5f,
        radiusY: Float = radius,
        sweep: Float = 1f,
    ): List<PdfPoint> = (0..steps).map { step ->
        val angle = (2.0 * Math.PI * sweep * step / steps).toFloat()
        PdfPoint(
            x = cx + radius * cos(angle) + jitter(noise),
            y = cy + radiusY * sin(angle) + jitter(noise),
        )
    }

    private fun rectangle(
        box: PdfRect,
        perSide: Int = 18,
        noise: Float = 2.0f,
    ): List<PdfPoint> {
        val corners = listOf(
            PdfPoint(box.left, box.top),
            PdfPoint(box.right, box.top),
            PdfPoint(box.right, box.bottom),
            PdfPoint(box.left, box.bottom),
            PdfPoint(box.left, box.top),
        )
        val out = mutableListOf<PdfPoint>()
        for (i in 0 until corners.lastIndex) {
            out += line(corners[i], corners[i + 1], steps = perSide, noise = noise)
        }
        return out
    }

    // ------------------------------------------------------- 1. what is accepted

    @Test
    fun `a roughly straight stroke becomes a straight line`() {
        val drawn = line(PdfPoint(100f, 400f), PdfPoint(420f, 430f))
        val result = PdfShapeAssist.recognise(drawn)
        assertNotNull("a hand-drawn line was not recognised", result)
        assertEquals(PdfAnnotationKind.LINE, result!!.kind)
        assertEquals(2, result.geometry.size)
        // The ends are the stroke's own ends, not a fitted extrapolation: a
        // line should start and finish where the user started and finished.
        assertEquals(drawn.first().x.toDouble(), result.geometry[0].x.toDouble(), 0.01)
        assertEquals(drawn.last().x.toDouble(), result.geometry[1].x.toDouble(), 0.01)
    }

    @Test
    fun `a straight stroke is recognised in any direction`() {
        val cases = mapOf(
            "horizontal" to line(PdfPoint(80f, 300f), PdfPoint(500f, 302f)),
            "vertical" to line(PdfPoint(300f, 100f), PdfPoint(298f, 520f)),
            "diagonal" to line(PdfPoint(100f, 100f), PdfPoint(460f, 470f)),
            "backwards" to line(PdfPoint(500f, 480f), PdfPoint(120f, 110f)),
        )
        for ((label, drawn) in cases) {
            val result = PdfShapeAssist.recognise(drawn)
            assertEquals("$label should be a line", PdfAnnotationKind.LINE, result?.kind)
        }
    }

    @Test
    fun `a rough circle becomes a circle`() {
        val drawn = circle(cx = 300f, cy = 400f, radius = 120f)
        val result = PdfShapeAssist.recognise(drawn)
        assertNotNull("a hand-drawn circle was not recognised", result)
        assertEquals(PdfAnnotationKind.ELLIPSE, result!!.kind)

        // Nearly square in, exactly square out: a circle drawn by hand is a few
        // per cent off round, and an ellipse that is visibly 6 % wide looks like
        // the assist failed rather than helped.
        val box = PdfRect.between(result.geometry[0], result.geometry[1])
        assertEquals(
            "a circle should come back round",
            box.width.toDouble(),
            box.height.toDouble(),
            0.5,
        )
    }

    @Test
    fun `a deliberately oval loop stays oval`() {
        // Past the squaring tolerance the user clearly meant an ellipse, and
        // rounding it off would be the assist overruling them.
        val drawn = circle(cx = 300f, cy = 400f, radius = 180f, radiusY = 70f)
        val result = PdfShapeAssist.recognise(drawn)
        assertEquals(PdfAnnotationKind.ELLIPSE, result?.kind)
        val box = PdfRect.between(result!!.geometry[0], result.geometry[1])
        assertTrue("an oval should not be squared up", box.width > box.height * 1.8f)
    }

    @Test
    fun `a rough rectangle becomes a rectangle`() {
        val drawn = rectangle(PdfRect(120f, 200f, 420f, 380f))
        val result = PdfShapeAssist.recognise(drawn)
        assertNotNull("a hand-drawn box was not recognised", result)
        assertEquals(PdfAnnotationKind.RECTANGLE, result!!.kind)

        val box = PdfRect.between(result.geometry[0], result.geometry[1])
        assertEquals(120.0, box.left.toDouble(), 6.0)
        assertEquals(420.0, box.right.toDouble(), 6.0)
    }

    @Test
    fun `a square is a rectangle, not a circle`() {
        // The pair most likely to be confused: same bounding box, and only the
        // fill ratio and the edge adherence separate them.
        val drawn = rectangle(PdfRect(200f, 200f, 400f, 400f))
        assertEquals(PdfAnnotationKind.RECTANGLE, PdfShapeAssist.recognise(drawn)?.kind)
    }

    // ------------------------------------------------------- 2. what is refused

    @Test
    fun `handwriting is left alone`() {
        /*
         * The failure that would ruin the feature.
         *
         * A cursive word is a sequence of loops and reversals: not straight, not
         * closed, and nowhere near the edges of its own bounding box. All three
         * gates refuse it, and if any of them is ever loosened this is the test
         * that should stop it.
         */
        val word = mutableListOf<PdfPoint>()
        var x = 100f
        repeat(4) { letter ->
            // Each letter: up, loop over, down.
            for (step in 0..24) {
                val t = step / 24f
                val angle = (t * 2.0 * Math.PI).toFloat()
                word += PdfPoint(
                    x = x + t * 26f + 7f * sin(angle) + jitter(0.9f),
                    y = 400f - 22f * sin(angle) * (if (letter % 2 == 0) 1f else 0.6f) + jitter(0.9f),
                )
            }
            x += 26f
        }
        assertNull("handwriting must never be snapped", PdfShapeAssist.recognise(word))
    }

    @Test
    fun `a zigzag is not a shape`() {
        val zigzag = mutableListOf<PdfPoint>()
        for (i in 0..7) {
            zigzag += line(
                PdfPoint(100f + i * 40f, if (i % 2 == 0) 300f else 420f),
                PdfPoint(100f + (i + 1) * 40f, if (i % 2 == 0) 420f else 300f),
                steps = 8,
                noise = 0.6f,
            )
        }
        assertNull(PdfShapeAssist.recognise(zigzag))
    }

    @Test
    fun `an open curve is not a circle`() {
        // Three quarters of a loop: closed enough to look like one to the eye,
        // and refused because the ends are nowhere near each other.
        val arc = circle(cx = 300f, cy = 300f, radius = 130f, sweep = 0.72f)
        assertNull("an open arc must not be closed into an ellipse", PdfShapeAssist.recognise(arc))
    }

    @Test
    fun `a spiral is not a circle`() {
        // Ends near the start and encloses area, so closure alone would accept
        // it; the radial variation is what refuses it.
        val spiral = (0..120).map { step ->
            val t = step / 120f
            val angle = (t * 4.0 * Math.PI).toFloat()
            val radius = 30f + t * 120f
            PdfPoint(300f + radius * cos(angle), 300f + radius * sin(angle))
        }
        assertNull(PdfShapeAssist.recognise(spiral))
    }

    @Test
    fun `a small mark is left alone whatever shape it is`() {
        // Below the minimum span: this is the size of a letter, a tick, a dot
        // over an i. None of them is a shape somebody drew on purpose.
        val tinyLine = line(PdfPoint(200f, 200f), PdfPoint(216f, 203f), steps = 10, noise = 0.4f)
        assertNull(PdfShapeAssist.recognise(tinyLine))

        val tinyCircle = circle(cx = 200f, cy = 200f, radius = 8f, noise = 0.3f)
        assertNull(PdfShapeAssist.recognise(tinyCircle))
    }

    @Test
    fun `a flick with too few samples is left alone`() {
        assertNull(PdfShapeAssist.recognise(emptyList()))
        assertNull(PdfShapeAssist.recognise(listOf(PdfPoint(0f, 0f))))
        assertNull(
            PdfShapeAssist.recognise(
                listOf(PdfPoint(0f, 0f), PdfPoint(200f, 200f), PdfPoint(400f, 400f)),
            ),
        )
    }

    @Test
    fun `a line drawn back over itself is left alone, and that is a known limit`() {
        /*
         * Out and back along the same path.
         *
         * This is **not** recognised, and the test records that rather than
         * hiding it. Straightness here is measured against the line between the
         * stroke's two ends, and a retraced stroke ends where it began — so the
         * span is near zero and the measure is undefined. It then fails the
         * closed-shape gates too, because its bounding box is a sliver.
         *
         * Left as handwriting, which is the safe outcome: the user keeps exactly
         * what they drew. Fixing it would mean fitting a line to the whole path
         * instead of to its ends, which would also make several things straight
         * that are not — so the conservative behaviour is kept and the
         * limitation is stated in the report.
         */
        val there = line(PdfPoint(100f, 300f), PdfPoint(420f, 300f), steps = 20, noise = 1.0f)
        val andBack = there.asReversed().map { PdfPoint(it.x, it.y + jitter(1.0f)) }
        assertNull(PdfShapeAssist.recognise(there + andBack))
    }

    // ------------------------------------------------- 3. the hold-to-snap gate

    @Test
    fun `holding still long enough asks for a snap`() {
        val start = PdfPoint(100f, 100f)
        var hold = PdfHoldToSnap().started(start, nowMillis = 1_000L)
        assertTrue("a hold should not fire immediately", !hold.shouldSnap(1_100L))
        assertTrue(hold.shouldSnap(1_000L + PdfHoldToSnap.HoldMillis))
    }

    @Test
    fun `a stroke still being drawn never asks for a snap`() {
        /*
         * The condition that keeps this out of the way. A deliberate slow curve
         * moves more than a couple of points every third of a second, so the
         * anchor keeps resetting and the hold never completes.
         */
        var hold = PdfHoldToSnap().started(PdfPoint(0f, 0f), nowMillis = 0L)
        var time = 0L
        var x = 0f
        repeat(40) {
            time += 60L
            x += 6f // a slow but real pen movement
            hold = hold.moved(PdfPoint(x, 0f), time)
            assertTrue("a moving pen must not trigger a snap at $time", !hold.shouldSnap(time))
        }
    }

    @Test
    fun `hand tremor does not reset the hold`() {
        // The other half of the same condition: holding still is not holding
        // perfectly still, and a tolerance of zero would make the gesture
        // impossible to perform.
        var hold = PdfHoldToSnap().started(PdfPoint(50f, 50f), nowMillis = 0L)
        var time = 0L
        repeat(10) {
            time += 50L
            hold = hold.moved(PdfPoint(50f + jitter(0.8f), 50f + jitter(0.8f)), time)
        }
        assertTrue("tremor should not have reset the clock", hold.shouldSnap(time))
    }

    @Test
    fun `a hold fires once per stroke`() {
        var hold = PdfHoldToSnap().started(PdfPoint(0f, 0f), nowMillis = 0L)
        val fireAt = PdfHoldToSnap.HoldMillis + 10L
        assertTrue(hold.shouldSnap(fireAt))
        hold = hold.consumed()
        assertTrue(
            "a consumed hold must not fire again, or the proposal would flicker back",
            !hold.shouldSnap(fireAt + 1_000L),
        )
    }
}
