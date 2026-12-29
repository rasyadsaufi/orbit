package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.PdfToolSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The PDF editor remembering how it was set up.
 *
 * ## What each half is for
 *
 * The round trip proves a preference survives being written down and read back.
 * The gate proves a read that arrives *late* cannot undo a change the user has
 * already made — the failure this feature could most easily introduce, and the
 * same one the Ask Orbit readiness bug was.
 *
 * The queue proves a slider costs one write rather than sixty.
 */
class PdfToolPrefsTest {

    // ------------------------------------------------------- A. nothing stored yet

    @Test
    fun `an install with no row keeps the defaults it already had`() {
        /*
         * The migration adds an empty table and inserts nothing, so every
         * existing install lands here. "No row" *is* how the defaults are
         * expressed, which is why there is no second set of them in SQL to drift
         * out of step with these.
         */
        val defaults = PdfToolState()
        assertEquals(defaults, applyLoadedSettings(defaults, loaded = null, userHasEdited = false))

        assertEquals(PdfToolDefaults.PenWidth.default, defaults.penWidth)
        assertEquals(PdfToolDefaults.PenOpacity.default, defaults.penOpacity)
        assertEquals(PdfToolDefaults.EraserRadius.default, defaults.eraserRadius)
        assertEquals(PdfEraserMode.Stroke, defaults.eraserMode)
        assertEquals(PdfSelectMode.Lasso, defaults.selectMode)
        assertFalse(defaults.drawWithFinger)
        assertTrue(defaults.twoFingerUndo)
        assertFalse(defaults.shapeAssist)
    }

    // ------------------------------------------- B–G. every preference round-trips

    @Test
    fun `every preference the editor offers survives a round trip`() {
        // One assertion per thing a user can change, because a field added to
        // the mapping but forgotten in the other direction would otherwise pass.
        val changed = PdfToolState(
            shape = PdfShapeTool.Ellipse,
            selectMode = PdfSelectMode.Rectangle,
            penColor = 0xFF1E63D0.toInt(),
            penWidth = 3.5f,
            penOpacity = 0.6f,
            highlighterColor = 0xFF7CE87C.toInt(),
            highlighterWidth = 22f,
            highlighterOpacity = 0.5f,
            eraserRadius = 30f,
            eraserMode = PdfEraserMode.Partial,
            textSize = 16f,
            textColor = 0xFFD0342C.toInt(),
            shapeAssist = true,
            drawWithFinger = true,
            twoFingerUndo = false,
            stylusShortcuts = PdfStylusShortcuts(
                primary = PdfStylusAction.TogglePenHighlighter,
                secondary = PdfStylusAction.None,
            ),
        )

        val back = changed.toSettings().toToolState()

        assertEquals(PdfShapeTool.Ellipse, back.shape)
        assertEquals(PdfSelectMode.Rectangle, back.selectMode)
        assertEquals(0xFF1E63D0.toInt(), back.penColor)
        assertEquals(3.5f, back.penWidth, 0.001f)
        assertEquals(0.6f, back.penOpacity, 0.001f)
        assertEquals(0xFF7CE87C.toInt(), back.highlighterColor)
        assertEquals(22f, back.highlighterWidth, 0.001f)
        assertEquals(0.5f, back.highlighterOpacity, 0.001f)
        assertEquals(30f, back.eraserRadius, 0.001f)
        assertEquals(PdfEraserMode.Partial, back.eraserMode)
        assertEquals(16f, back.textSize, 0.001f)
        assertEquals(0xFFD0342C.toInt(), back.textColor)
        assertTrue(back.shapeAssist)
        assertTrue(back.drawWithFinger)
        assertFalse(back.twoFingerUndo)
        assertEquals(PdfStylusAction.TogglePenHighlighter, back.stylusShortcuts.primary)
        assertEquals(PdfStylusAction.None, back.stylusShortcuts.secondary)
    }

    @Test
    fun `draw with finger off stays off in the next document`() {
        // The setting this whole feature is really for: a stylus user turns it
        // off once, and before this it came back on with every document.
        val off = PdfToolState(drawWithFinger = false).toSettings().toToolState()
        assertFalse(off.drawWithFinger)
        assertFalse(PdfInput.canDraw(PdfPointerKind.Finger, off.drawWithFinger))
        assertTrue(PdfInput.canDraw(PdfPointerKind.Stylus, off.drawWithFinger))

        val on = PdfToolState(drawWithFinger = true).toSettings().toToolState()
        assertTrue(PdfInput.canDraw(PdfPointerKind.Finger, on.drawWithFinger))
    }

    @Test
    fun `the partial eraser is still the partial eraser after a restart`() {
        val stored = PdfToolState(eraserMode = PdfEraserMode.Partial).toSettings()
        assertEquals(PdfEraserMode.Partial, stored.toToolState().eraserMode)
        // Stored by name, not ordinal — see toSettings.
        assertEquals("Partial", stored.eraserMode)
    }

    @Test
    fun `enums are stored by name, so reordering one cannot change a setting`() {
        /*
         * An ordinal is a promise never to reorder an enum. Nobody remembers
         * making that promise, and the symptom of breaking it is a user's eraser
         * silently becoming a highlighter after an update.
         */
        val settings = PdfToolState(
            shape = PdfShapeTool.Rectangle,
            selectMode = PdfSelectMode.Rectangle,
            eraserMode = PdfEraserMode.Partial,
            stylusShortcuts = PdfStylusShortcuts(primary = PdfStylusAction.Undo),
        ).toSettings()

        assertEquals("Rectangle", settings.shape)
        assertEquals("Rectangle", settings.selectMode)
        assertEquals("Partial", settings.eraserMode)
        assertEquals("Undo", settings.stylusPrimary)
    }

    @Test
    fun `a value this build does not understand falls back to that one default`() {
        // A row from a later Orbit, or one edited by hand. Losing one preference
        // is a small thing; refusing to open the document over it is not.
        val defaults = PdfToolState()
        val odd = defaults.toSettings().copy(
            eraserMode = "Vaporise",
            selectMode = "Freeform",
            stylusPrimary = "LaunchRocket",
        )
        val back = odd.toToolState()

        assertEquals(defaults.eraserMode, back.eraserMode)
        assertEquals(defaults.selectMode, back.selectMode)
        assertEquals(defaults.stylusShortcuts.primary, back.stylusShortcuts.primary)
        // And the fields either side of the unreadable ones are untouched.
        assertEquals(defaults.penWidth, back.penWidth, 0.001f)
    }

    @Test
    fun `a stored width outside the allowed range is clamped, not drawn`() {
        val absurd = PdfToolState().toSettings().copy(penWidth = 9_000f, highlighterOpacity = 1f)
        val back = absurd.toToolState()
        assertEquals(PdfToolDefaults.PenWidth.max, back.penWidth, 0.001f)
        assertEquals(PdfToolDefaults.HighlighterOpacity.max, back.highlighterOpacity, 0.001f)
    }

    // ------------------------------------------- what is deliberately not stored

    @Test
    fun `the armed tool, the ruler and a held button are not remembered`() {
        /*
         * Reopening with the eraser armed means the first touch destroys
         * something; with Select armed, the first drag moves somebody's
         * handwriting. One tap to pick a tool cannot cost any work, so these
         * stay at their defaults by design rather than by omission.
         */
        val busy = PdfToolState(
            tool = PdfTool.Eraser,
            ruler = PdfRuler(centerX = 100f, centerY = 100f),
            temporaryEraser = true,
        )
        val back = busy.toSettings().toToolState()

        assertEquals(PdfTool.Pen, back.tool)
        assertEquals(null, back.ruler)
        assertFalse(back.temporaryEraser)
    }

    // -------------------------------------------------- I. the late-load guard

    @Test
    fun `a late read cannot undo a change the user already made`() {
        /*
         * The Ask Orbit readiness bug, in a new place: the editor is on screen
         * before the row has been read, the user moves a slider, and the read
         * lands afterwards and assigns the whole state back.
         */
        val stored = PdfToolState(penWidth = 8f).let { it }
        val userJustSet = PdfToolState(penWidth = 2.5f)

        assertEquals(
            "a late read overwrote a newer edit",
            userJustSet,
            applyLoadedSettings(userJustSet, loaded = stored, userHasEdited = true),
        )
        // And when the user has not touched anything, it does apply.
        assertEquals(
            8f,
            applyLoadedSettings(PdfToolState(), loaded = stored, userHasEdited = false).penWidth,
            0.001f,
        )
    }

    @Test
    fun `a load keeps the tool the user armed while it was in flight`() {
        // Arming a tool is not editing a preference, so it does not block the
        // load — but the load must not take the tool back either.
        val onScreen = PdfToolState(tool = PdfTool.Highlighter)
        val stored = PdfToolState(penWidth = 7f, tool = PdfTool.Pen)

        val merged = applyLoadedSettings(onScreen, loaded = stored, userHasEdited = false)
        assertEquals(PdfTool.Highlighter, merged.tool)
        assertEquals(7f, merged.penWidth, 0.001f)
    }

    @Test
    fun `a load leaves the ruler where the user put it`() {
        val withRuler = PdfToolState(ruler = PdfRuler(centerX = 50f, centerY = 60f))
        val merged = applyLoadedSettings(
            withRuler,
            loaded = PdfToolState(penWidth = 6f),
            userHasEdited = false,
        )
        assertEquals(withRuler.ruler, merged.ruler)
        assertEquals(6f, merged.penWidth, 0.001f)
    }

    // ------------------------------------------------------- H. the write queue

    @Test
    fun `a slider dragged across its range costs one write, of the settled value`() {
        var queue = PdfSettingsQueue()
        var now = 1_000L

        // Sixty frames of a drag, 16ms apart.
        repeat(60) { frame ->
            queue = queue.changed(PdfToolState(penWidth = 1f + frame * 0.1f), now)
            assertFalse("wrote mid-drag at frame $frame", queue.shouldFlush(now))
            now += 16L
        }

        // The hand stops.
        now += PdfSettingsQueue.DebounceMillis
        assertTrue(queue.shouldFlush(now))
        assertEquals(1f + 59 * 0.1f, queue.pending!!.penWidth, 0.001f)
    }

    @Test
    fun `a flushed queue has nothing more to say`() {
        val queue = PdfSettingsQueue().changed(PdfToolState(), 0L)
        assertFalse(queue.isEmpty)
        assertTrue(queue.flushed().isEmpty)
        assertFalse(queue.flushed().shouldFlush(999_999L))
    }

    @Test
    fun `an empty queue never asks to be written`() {
        assertTrue(PdfSettingsQueue().isEmpty)
        assertFalse(PdfSettingsQueue().shouldFlush(Long.MAX_VALUE))
    }

    @Test
    fun `a later change replaces an earlier one rather than queueing both`() {
        // One row, so there is nothing to merge: the newest value is the value.
        val queue = PdfSettingsQueue()
            .changed(PdfToolState(penWidth = 2f), 0L)
            .changed(PdfToolState(penWidth = 9f), 50L)
        assertEquals(9f, queue.pending!!.penWidth, 0.001f)
        assertEquals(50L, queue.lastChangeAtMillis)
    }

    // ------------------------------------------------------ the row it writes to

    @Test
    fun `there is only ever one settings row`() {
        assertEquals(PdfToolSettings.RowId, PdfToolState().toSettings().id)
        assertEquals(
            PdfToolSettings.RowId,
            PdfToolState(penWidth = 5f).toSettings().id,
        )
    }

    @Test
    fun `two different setups do not produce the same row`() {
        // Guards the mapping against a field being dropped on the way out: if
        // `drawWithFinger` were not written, these two would be equal.
        assertNotEquals(
            PdfToolState(drawWithFinger = true).toSettings(),
            PdfToolState(drawWithFinger = false).toSettings(),
        )
        assertNotEquals(
            PdfToolState(twoFingerUndo = true).toSettings(),
            PdfToolState(twoFingerUndo = false).toSettings(),
        )
        assertNotEquals(
            PdfToolState(shapeAssist = true).toSettings(),
            PdfToolState(shapeAssist = false).toSettings(),
        )
    }
}
