package com.squid.orbit.feature.notes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Who may draw, and what a two-finger tap means.
 *
 * ## The two-finger tap is the interesting half
 *
 * Its whole job is to be told apart from a pinch, and a pinch starts
 * identically — two pointers go down. Everything that separates them happens
 * afterwards, so the tests below are mostly about gestures that must **not**
 * undo: a zoom, a two-finger scroll, a slow tap, a three-finger rest.
 *
 * Getting this wrong is costly in an asymmetric way. A missed undo means the
 * user taps again. A false undo during a pinch silently removes the stroke they
 * just drew, while they are looking at a different part of the page.
 */
class PdfInputTest {

    // ------------------------------------------------------------ pointer policy

    @Test
    fun `with draw-with-finger off, a finger cannot draw and a stylus can`() {
        assertFalse(PdfInput.canDraw(PdfPointerKind.Finger, drawWithFinger = false))
        assertTrue(PdfInput.canDraw(PdfPointerKind.Stylus, drawWithFinger = false))
        assertTrue(PdfInput.canDraw(PdfPointerKind.Eraser, drawWithFinger = false))
    }

    @Test
    fun `with draw-with-finger on, a finger draws`() {
        assertTrue(PdfInput.canDraw(PdfPointerKind.Finger, drawWithFinger = true))
        // And a stylus is unaffected: the setting adds a pointer, it does not
        // swap which one draws.
        assertTrue(PdfInput.canDraw(PdfPointerKind.Stylus, drawWithFinger = true))
    }

    @Test
    fun `an unknown pointer is treated as a finger`() {
        /*
         * The conservative direction. On a device that will not say what is
         * touching it, the setting the user chose is honoured rather than
         * overridden by a guess — so with the setting off, an unidentified
         * touch scrolls, which is the safe reading.
         */
        assertFalse(PdfInput.canDraw(PdfPointerKind.Unknown, drawWithFinger = false))
        assertTrue(PdfInput.canDraw(PdfPointerKind.Unknown, drawWithFinger = true))
    }

    @Test
    fun `navigation is the exact complement of drawing`() {
        // What makes the setting coherent rather than two independent rules.
        for (kind in PdfPointerKind.entries) {
            for (setting in listOf(true, false)) {
                assertEquals(
                    "$kind with drawWithFinger=$setting",
                    !PdfInput.canDraw(kind, setting),
                    PdfInput.shouldNavigate(kind, setting),
                )
            }
        }
    }

    @Test
    fun `a stylus always draws, so it never scrolls`() {
        // On a tablet the pen is for marking and the hand is for moving the
        // page. A stylus drag that scrolled would make writing impossible.
        assertFalse(PdfInput.shouldNavigate(PdfPointerKind.Stylus, drawWithFinger = false))
        assertFalse(PdfInput.shouldNavigate(PdfPointerKind.Stylus, drawWithFinger = true))
    }

    // ---------------------------------------------------------------- pressure

    @Test
    fun `pressure only varies a stylus stroke, and only where it is reported`() {
        val base = 2f

        val heavy = PdfInput.strokeWidth(
            base,
            PdfPointerSample(PdfPoint(0f, 0f), PdfPointerKind.Stylus, pressure = 1f),
        )
        val light = PdfInput.strokeWidth(
            base,
            PdfPointerSample(PdfPoint(0f, 0f), PdfPointerKind.Stylus, pressure = 0f),
        )
        assertEquals(base.toDouble(), heavy.toDouble(), 0.001)
        assertEquals((base * PdfInput.MinPressureFactor).toDouble(), light.toDouble(), 0.001)
        assertTrue(light < heavy)
    }

    @Test
    fun `a device that reports no pressure draws an even line`() {
        /*
         * Why pressure is nullable rather than defaulted to 1.
         *
         * "This digitiser does not measure pressure" and "the user is pressing
         * as hard as they can" must not be the same value. A device that
         * reports nothing should give an even stroke, not the widest possible
         * one — and certainly not a stroke that varies with a number it made up.
         */
        val unknown = PdfInput.strokeWidth(
            3f,
            PdfPointerSample(PdfPoint(0f, 0f), PdfPointerKind.Stylus, pressure = null),
        )
        assertEquals(3.0, unknown.toDouble(), 0.001)
    }

    @Test
    fun `a finger stroke ignores pressure entirely`() {
        // Finger pressure readings are unreliable and often constant, so a
        // finger stroke is exactly the width that was chosen.
        val finger = PdfInput.strokeWidth(
            4f,
            PdfPointerSample(PdfPoint(0f, 0f), PdfPointerKind.Finger, pressure = 0.1f),
        )
        assertEquals(4.0, finger.toDouble(), 0.001)
    }

    // ------------------------------------------------------- two-finger tap, §38

    /** Two fingers down, held [durationMs], each moved by [movePx], then up. */
    private fun twoFingerGesture(
        durationMs: Long,
        movePx: Float = 0f,
        spreadChange: Float = 0f,
        startSpread: Float = 200f,
    ): Boolean {
        var tap = PdfTwoFingerTap()
        val left = PdfPoint(400f, 800f)
        val right = PdfPoint(400f + startSpread, 800f)

        tap = tap.down(1L, left, 0L)
        tap = tap.down(2L, right, 5L)

        // One sample half-way through, carrying whatever movement and spread
        // change the case is about.
        tap = tap.move(1L, PdfPoint(left.x + movePx, left.y))
        tap = tap.move(2L, PdfPoint(right.x + movePx + spreadChange, right.y))

        val (afterFirst, firstEarned) = tap.up(1L, durationMs)
        assertFalse("undo must wait for the whole gesture", firstEarned)
        val (_, earned) = afterFirst.up(2L, durationMs)
        return earned
    }

    @Test
    fun `a quick, still two-finger tap undoes once`() {
        assertTrue(twoFingerGesture(durationMs = 120L))
    }

    @Test
    fun `a pinch zooms and does not undo`() {
        /*
         * The case this exists for.
         *
         * Note that each finger moves only 30px — under a generous movement
         * threshold — but the gap between them changes by 60px, which is 30 %
         * of the span. A detector that only measured per-finger travel would
         * fire an undo in the middle of a small, fast zoom.
         */
        assertFalse(
            "a pinch must never undo",
            twoFingerGesture(durationMs = 120L, movePx = -30f, spreadChange = 60f),
        )
    }

    @Test
    fun `a two-finger scroll does not undo`() {
        // Both fingers travel together: the spread is unchanged, so only the
        // movement test can refuse this one.
        assertFalse(twoFingerGesture(durationMs = 150L, movePx = 90f))
    }

    @Test
    fun `a slow two-finger hold does not undo`() {
        assertFalse(
            twoFingerGesture(durationMs = PdfTwoFingerTap.MaxDurationMillis + 50L),
        )
    }

    @Test
    fun `a single-finger tap does not undo`() {
        var tap = PdfTwoFingerTap()
        tap = tap.down(1L, PdfPoint(100f, 100f), 0L)
        val (_, earned) = tap.up(1L, 80L)
        assertFalse("one finger is a tap on the page, not an undo", earned)
    }

    @Test
    fun `a three-finger gesture does not undo`() {
        // A hand resting on a tablet. Once disqualified, the gesture cannot
        // recover by fingers lifting until all of them are up.
        var tap = PdfTwoFingerTap()
        tap = tap.down(1L, PdfPoint(100f, 100f), 0L)
        tap = tap.down(2L, PdfPoint(300f, 100f), 5L)
        tap = tap.down(3L, PdfPoint(500f, 100f), 10L)

        var earned = false
        for (id in listOf(1L, 2L, 3L)) {
            val (next, got) = tap.up(id, 100L)
            tap = next
            earned = earned || got
        }
        assertFalse(earned)
    }

    @Test
    fun `one finger sliding while the other stays still does not undo`() {
        /*
         * The bug this test was written for.
         *
         * An earlier version judged stillness on release by reading the pointer
         * tracks — but the first finger's track had already been dropped by its
         * own release, so a gesture where one finger swept the page and the
         * other sat still looked perfectly motionless and undid the user's last
         * stroke. Movement is now recorded as it happens, into state that
         * survives the pointer.
         */
        var tap = PdfTwoFingerTap()
        tap = tap.down(1L, PdfPoint(400f, 800f), 0L)
        tap = tap.down(2L, PdfPoint(600f, 800f), 5L)

        // Finger 1 sweeps; finger 2 never moves.
        tap = tap.move(1L, PdfPoint(400f, 1_000f))

        val (afterFirst, _) = tap.up(1L, 100L)
        val (_, earned) = afterFirst.up(2L, 110L)
        assertFalse("a one-finger sweep must not undo", earned)
    }

    @Test
    fun `a cancelled gesture is forgotten rather than judged`() {
        var tap = PdfTwoFingerTap()
        tap = tap.down(1L, PdfPoint(0f, 0f), 0L)
        tap = tap.down(2L, PdfPoint(100f, 0f), 0L)
        tap = tap.cancelled()
        assertEquals(0, tap.activeCount)
        val (_, earned) = tap.up(1L, 50L)
        assertFalse(earned)
    }

    @Test
    fun `lifting both fingers leaves no state behind for the next gesture`() {
        // Otherwise the gesture after an undo inherits a `sawTwo` and can fire
        // on a single tap.
        var tap = PdfTwoFingerTap()
        tap = tap.down(1L, PdfPoint(0f, 0f), 0L)
        tap = tap.down(2L, PdfPoint(200f, 0f), 0L)
        val (afterFirst, _) = tap.up(1L, 50L)
        val (clean, earned) = afterFirst.up(2L, 60L)
        assertTrue(earned)
        assertEquals(PdfTwoFingerTap(), clean)
    }

    // ----------------------------------------------------------- stylus buttons

    @Test
    fun `the default mapping is what a pen already does elsewhere`() {
        val shortcuts = PdfStylusShortcuts()
        assertEquals(PdfStylusAction.Eraser, shortcuts.actionFor(PdfStylusButton.Primary))
        assertEquals(PdfStylusAction.Undo, shortcuts.actionFor(PdfStylusButton.Secondary))
    }

    @Test
    fun `a button can be remapped without disturbing the other`() {
        val remapped = PdfStylusShortcuts()
            .with(PdfStylusButton.Primary, PdfStylusAction.TogglePenHighlighter)
        assertEquals(
            PdfStylusAction.TogglePenHighlighter,
            remapped.actionFor(PdfStylusButton.Primary),
        )
        assertEquals(PdfStylusAction.Undo, remapped.actionFor(PdfStylusButton.Secondary))
    }

    @Test
    fun `a button down is reported once, not on every event it stays down for`() {
        /*
         * The reason this state machine exists. Android reports button state on
         * every pointer event rather than as press and release events, so a
         * stylus held down with its button pressed reports "down" sixty-odd
         * times a second. Acting on the state instead of the edge would, for a
         * button mapped to Undo, undo the document away.
         */
        var state = PdfButtonState()
        val (first, firstEdges) = state.next(
            stylusPresent = true,
            primaryPressed = true,
            secondaryPressed = false,
        )
        state = first
        assertEquals(listOf(PdfButtonEdge(PdfStylusButton.Primary, pressed = true)), firstEdges)

        // Three more events with nothing changed.
        repeat(3) {
            val (next, edges) = state.next(
                stylusPresent = true,
                primaryPressed = true,
                secondaryPressed = false,
            )
            state = next
            assertTrue("a held button reported an edge again: $edges", edges.isEmpty())
        }

        val (_, release) = state.next(
            stylusPresent = true,
            primaryPressed = false,
            secondaryPressed = false,
        )
        assertEquals(listOf(PdfButtonEdge(PdfStylusButton.Primary, pressed = false)), release)
    }

    @Test
    fun `a mouse pressing the same bits is not a stylus button`() {
        // Android reports a stylus's barrel buttons through the bits a mouse
        // uses for right- and middle-click, deliberately, so that a stylus
        // button works in apps that know nothing about styluses. Without the
        // tool-type test a mouse would silently switch tools.
        val (state, edges) = PdfButtonState().next(
            stylusPresent = false,
            primaryPressed = true,
            secondaryPressed = true,
        )
        assertTrue("a mouse click produced a stylus edge: $edges", edges.isEmpty())
        assertEquals(PdfButtonState(), state)
    }

    @Test
    fun `releasing the stylus releases a held button rather than leaving it stuck`() {
        // Lifting the pen away mid-press stops reporting a stylus at all. The
        // button must come back up, or a mapped eraser would stay on for ever.
        val (down, _) = PdfButtonState().next(
            stylusPresent = true,
            primaryPressed = true,
            secondaryPressed = false,
        )
        val (after, edges) = down.next(
            stylusPresent = false,
            primaryPressed = true,
            secondaryPressed = false,
        )
        assertEquals(listOf(PdfButtonEdge(PdfStylusButton.Primary, pressed = false)), edges)
        assertEquals(PdfButtonState(), after)
    }

    @Test
    fun `both buttons changing at once report both edges`() {
        val (state, edges) = PdfButtonState().next(
            stylusPresent = true,
            primaryPressed = true,
            secondaryPressed = true,
        )
        assertEquals(
            listOf(
                PdfButtonEdge(PdfStylusButton.Primary, pressed = true),
                PdfButtonEdge(PdfStylusButton.Secondary, pressed = true),
            ),
            edges,
        )
        assertEquals(PdfButtonState(primaryDown = true, secondaryDown = true), state)
    }

    @Test
    fun `a device that reports no buttons never produces an edge`() {
        // Which is the honest behaviour on hardware that exposes nothing: the
        // feature does nothing rather than claiming support it cannot have.
        var state = PdfButtonState()
        repeat(5) {
            val (next, edges) = state.next(
                stylusPresent = true,
                primaryPressed = false,
                secondaryPressed = false,
            )
            state = next
            assertTrue(edges.isEmpty())
        }
        assertEquals(PdfButtonState(), state)
    }

    @Test
    fun `only the eraser action lasts while the button is held`() {
        // Undo and the pen swap are one-shot: repeating them for as long as a
        // button is down would undo the whole document.
        assertTrue(PdfStylusAction.Eraser.isHeld)
        assertFalse(PdfStylusAction.Undo.isHeld)
        assertFalse(PdfStylusAction.TogglePenHighlighter.isHeld)
        assertFalse(PdfStylusAction.None.isHeld)
    }

    // -------------------------------------------------------------- tool state

    @Test
    fun `a temporary eraser overrides the tool without losing it`() {
        val tools = PdfToolState(tool = PdfTool.Highlighter, temporaryEraser = true)
        assertEquals(PdfTool.Eraser, tools.activeTool)
        // Releasing the button restores the highlighter, because the tool was
        // never changed.
        assertEquals(PdfTool.Highlighter, tools.copy(temporaryEraser = false).activeTool)
    }

    @Test
    fun `the select tool never draws, whatever is touching the screen`() {
        val tools = PdfToolState(tool = PdfTool.Select, drawWithFinger = true)
        assertFalse(tools.drawsWith(PdfPointerKind.Stylus))
        assertFalse(tools.drawsWith(PdfPointerKind.Finger))
    }

    @Test
    fun `the active colour and width follow the active tool`() {
        val tools = PdfToolState(
            tool = PdfTool.Highlighter,
            penColor = 0xFF000000.toInt(),
            penWidth = 2f,
            highlighterColor = 0xFFFFE14D.toInt(),
            highlighterWidth = 14f,
        )
        assertEquals(0xFFFFE14D.toInt(), tools.activeColor)
        assertEquals(14f, tools.activeWidth)
        assertEquals(PdfToolDefaults.DefaultHighlighterOpacity, tools.activeOpacity)

        val pen = tools.copy(tool = PdfTool.Pen)
        assertEquals(0xFF000000.toInt(), pen.activeColor)
        assertEquals(2f, pen.activeWidth)
        assertEquals(1f, pen.activeOpacity)
    }

    @Test
    fun `a highlighter is translucent enough to read through`() {
        // The one number that decides whether a highlighter is a highlighter or
        // a wide opaque pen that hides the text it marks.
        assertTrue(PdfToolDefaults.DefaultHighlighterOpacity < 0.5f)
        assertTrue(PdfToolDefaults.DefaultHighlighterOpacity > 0.15f)
    }

    // ------------------------------------------------- continuous tool settings

    @Test
    fun `a range clamps anything outside it and survives a NaN`() {
        /*
         * These values do not only come from a slider. They come back from
         * restored state, and a slider's own arithmetic can land a hair outside
         * its ends. A width of zero draws nothing and an opacity above 1 is a
         * rendering bug, so the range is the authority rather than each caller.
         */
        val range = PdfRange(min = 1f, max = 10f, default = 4f)
        assertEquals(1f, range.clamp(-5f))
        assertEquals(10f, range.clamp(99f))
        assertEquals(7f, range.clamp(7f))
        assertEquals(4f, range.clamp(Float.NaN))
    }

    @Test
    fun `a range converts to and from a slider position`() {
        val range = PdfRange(min = 2f, max = 12f, default = 4f)
        assertEquals(0f, range.fraction(2f), 0.001f)
        assertEquals(1f, range.fraction(12f), 0.001f)
        assertEquals(0.5f, range.fraction(7f), 0.001f)
        assertEquals(7f, range.at(0.5f), 0.001f)
        // Round trip, which is what stops a slider drifting as it is dragged.
        assertEquals(9.3f, range.at(range.fraction(9.3f)), 0.001f)
    }

    @Test
    fun `pen and highlighter each carry their own opacity`() {
        // Replacing the fixed presets meant opacity had to become real state.
        // Before, a highlighter was translucent by constant and a pen could not
        // be translucent at all.
        val tools = PdfToolState(
            tool = PdfTool.Pen,
            penOpacity = 0.5f,
            highlighterOpacity = 0.2f,
        )
        assertEquals(0.5f, tools.activeOpacity, 0.001f)
        assertEquals(0.2f, tools.copy(tool = PdfTool.Highlighter).activeOpacity, 0.001f)
    }

    @Test
    fun `a highlighter cannot be turned up into an opaque pen`() {
        // The cap is what keeps a highlighter honest: at full opacity it hides
        // the words it is meant to mark, which is not a setting, it is a
        // different tool.
        val tools = PdfToolState(tool = PdfTool.Highlighter, highlighterOpacity = 1f)
        assertTrue(
            "a highlighter reached full opacity: ${tools.activeOpacity}",
            tools.activeOpacity <= PdfToolDefaults.HighlighterOpacity.max,
        )
        assertTrue(tools.activeOpacity < 1f)
    }

    @Test
    fun `an out-of-range width is clamped on the way out, not trusted`() {
        // A value restored from a future build, or hand-edited, must not draw.
        val absurd = PdfToolState(tool = PdfTool.Pen, penWidth = 9_000f)
        assertEquals(PdfToolDefaults.PenWidth.max, absurd.activeWidth, 0.001f)
        val zero = PdfToolState(tool = PdfTool.Eraser, eraserRadius = 0f)
        assertEquals(PdfToolDefaults.EraserRadius.min, zero.activeWidth, 0.001f)
    }

    @Test
    fun `the preview stroke fills its box and is drawn as a real stroke would be`() {
        // The preview exists to tell the truth about the current settings, so it
        // is page-space points handed to the same drawing code a real stroke
        // uses — not a second renderer that could disagree with it.
        val points = previewStroke(width = 100f, height = 40f)
        assertTrue(points.size > 8)
        assertEquals(0f, points.first().x, 0.01f)
        assertEquals(100f, points.last().x, 0.01f)
        assertTrue("left its box", points.all { it.y in 0f..40f })
        // It has to bend, or it shows nothing about how a stroke turns.
        assertTrue("the preview is a straight line", points.map { it.y }.distinct().size > 4)
    }

    @Test
    fun `a preview in no space at all is empty rather than a crash`() {
        assertTrue(previewStroke(width = 0f, height = 40f).isEmpty())
        assertTrue(previewStroke(width = 100f, height = 0f).isEmpty())
        assertTrue(previewStroke(width = 100f, height = 40f, samples = 1).isEmpty())
    }

    @Test
    fun `swapping pen and highlighter is symmetrical`() {
        val pen = PdfToolState(tool = PdfTool.Pen)
        assertEquals(PdfTool.Highlighter, pen.togglePenHighlighter().tool)
        assertEquals(PdfTool.Pen, pen.togglePenHighlighter().togglePenHighlighter().tool)

        // From any other tool the shortcut lands on the highlighter, which is
        // the useful behaviour: it is a shortcut *to* marking, not a toggle
        // that does nothing from the eraser.
        val eraser = PdfToolState(tool = PdfTool.Eraser)
        assertEquals(PdfTool.Highlighter, eraser.togglePenHighlighter().tool)
    }
}
