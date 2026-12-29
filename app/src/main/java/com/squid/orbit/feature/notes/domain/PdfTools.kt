package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.notes.data.PdfAnnotationKind

/**
 * The tools, their presets, and the workspace's settings.
 *
 * ## Presets rather than a number field
 *
 * Nobody chooses a pen by typing 1.4. Four widths per tool, named by what they
 * are for, is how a pen is chosen on paper and how it should be chosen here —
 * and it means a thickness can be changed with one tap on a toolbar instead of a
 * keyboard appearing over the document.
 *
 * The widths are in page points, like everything else stored, so a Fine pen is
 * the same fine on a phone and on a tablet.
 *
 * ## Why the palette is small
 *
 * Eight ink colours and five highlighters. A full colour picker is a lot of UI
 * for a decision that is nearly always "the usual one", and the restraint keeps
 * the toolbar readable on a phone. The ink colours are chosen to read against
 * white paper — this is ink on a document, not on Orbit's dark chrome, so the
 * theme's own accents would be invisible here and are deliberately not used.
 */

/** What the pointer does while this tool is selected. */
enum class PdfTool(val label: String) {
    Pen("Pen"),
    Highlighter("Highlighter"),
    Eraser("Eraser"),
    Shape("Shape"),
    Ruler("Ruler"),
    Text("Text"),
    Image("Image"),

    /** Pick marks up, move them, resize them, delete them. */
    Select("Select"),
    ;

    /** Whether using this tool lays down freehand ink. */
    val isInk: Boolean get() = this == Pen || this == Highlighter

    /** The kind of annotation this tool creates, if it creates one directly. */
    val creates: PdfAnnotationKind?
        get() = when (this) {
            Pen -> PdfAnnotationKind.PEN
            Highlighter -> PdfAnnotationKind.HIGHLIGHTER
            Text -> PdfAnnotationKind.TEXT
            Image -> PdfAnnotationKind.IMAGE
            Eraser, Shape, Ruler, Select -> null
        }
}

/**
 * How the Selection tool gathers marks.
 *
 * Lasso is the default because it is what the brief asked for and what a hand
 * does naturally — a ring round some handwriting. Rectangle is kept for the
 * case a lasso is bad at: a column of text or a table, where a dragged box is
 * both quicker and more precise than tracing the outline of something already
 * rectangular.
 */
enum class PdfSelectMode(val label: String) {
    Lasso("Lasso"),
    Rectangle("Rectangle"),
}

/** Which shape the Shape tool draws when it is used directly. */
enum class PdfShapeTool(val label: String, val kind: PdfAnnotationKind) {
    Line("Line", PdfAnnotationKind.LINE),
    Rectangle("Rectangle", PdfAnnotationKind.RECTANGLE),
    Ellipse("Ellipse", PdfAnnotationKind.ELLIPSE),
}

/** A named stroke width, in page points. */
@Immutable
data class PdfWidthPreset(val label: String, val points: Float)

/**
 * A continuous setting, with the ends a slider runs between.
 *
 * ## Why this replaced the four named widths
 *
 * Fine / Medium / Bold / Marker is four answers to a question that has an
 * infinity of them, and the one the user wants is reliably between two of them.
 * A slider has no such gaps — and more importantly it can show the result while
 * it moves, which four buttons cannot: picking "Bold" tells you a word, whereas
 * dragging a thickness shows you the stroke.
 *
 * [clamp] exists because the value also arrives from restored state and from a
 * slider's own floating-point arithmetic, and a width of zero draws nothing
 * while a huge one is a rendering accident. The range is the authority on what
 * is sane, so the clamp lives with it rather than at each call site.
 */
@Immutable
data class PdfRange(
    val min: Float,
    val max: Float,
    val default: Float,
) {
    init {
        require(min < max) { "empty range: $min..$max" }
    }

    fun clamp(value: Float): Float = when {
        value.isNaN() -> default
        value < min -> min
        value > max -> max
        else -> value
    }

    /** Where [value] sits across the range, 0–1, for a slider's position. */
    fun fraction(value: Float): Float = (clamp(value) - min) / (max - min)

    /** The value at [fraction] across the range, for a slider's result. */
    fun at(fraction: Float): Float = clamp(min + (max - min) * fraction)
}

object PdfToolDefaults {

    /**
     * Pen width in page points: a fine liner at one end, a fat marker at the
     * other, and everything between.
     */
    val PenWidth = PdfRange(min = 0.4f, max = 12f, default = 2.0f)

    /** Wide enough to cover a line of text at the bottom, a heading at the top. */
    val HighlighterWidth = PdfRange(min = 4f, max = 40f, default = 14f)

    /** Eraser radius in page points. */
    val EraserRadius = PdfRange(min = 3f, max = 48f, default = 12f)

    /**
     * Pen opacity.
     *
     * Not down to zero: a stroke the user cannot see is one they will draw
     * again, and then find both of them later. A fifth of full is faint enough
     * for a pencil-like underlay and still visible.
     */
    val PenOpacity = PdfRange(min = 0.2f, max = 1f, default = 1f)

    /**
     * Highlighter opacity.
     *
     * Capped below full on purpose. A highlighter at full opacity is a pen that
     * hides the words underneath, which defeats the tool — so the top of this
     * range is the point where printed text is still comfortably legible, and
     * the slider adjusts within what a highlighter can honestly be.
     */
    val HighlighterOpacity = PdfRange(min = 0.1f, max = 0.6f, default = 0.32f)

    val TextSizes = listOf(
        PdfWidthPreset("Small", 9f),
        PdfWidthPreset("Medium", 12f),
        PdfWidthPreset("Large", 16f),
        PdfWidthPreset("Heading", 22f),
    )

    /**
     * Ink colours, as opaque ARGB.
     *
     * Read against paper, not against Orbit's chrome. Black first because it is
     * what most marks are.
     */
    val InkColors = listOf(
        0xFF1A1A1AL.toInt(), // near-black, softer than pure black on screen
        0xFF1E63D0L.toInt(), // blue
        0xFFD0342CL.toInt(), // red
        0xFF1C7A4AL.toInt(), // green
        0xFF7A3FB5L.toInt(), // violet
        0xFFD2691EL.toInt(), // orange
        0xFF0F7F8CL.toInt(), // teal
        0xFF6B6B6BL.toInt(), // grey
    )

    /**
     * Highlighter colours, stored opaque.
     *
     * Translucency is [DefaultHighlighterOpacity] on the annotation rather than
     * alpha baked into the colour, so a highlighter's two properties stay
     * separate and the stored value can never say opaque yellow while drawing
     * translucent.
     */
    val HighlighterColors = listOf(
        0xFFFFE14DL.toInt(), // yellow
        0xFF7CE87CL.toInt(), // green
        0xFF7CD3FFL.toInt(), // blue
        0xFFFF9EC4L.toInt(), // pink
        0xFFFFB85CL.toInt(), // orange
    )

    /**
     * 0.32.
     *
     * Low enough that printed text stays comfortably legible under a stroke —
     * which is the whole point of a highlighter and the one thing it must not
     * get wrong — and high enough that the colour is unmistakable. Two passes
     * over the same words darken, as they do with a real highlighter, because
     * each stroke is a separate translucent mark.
     *
     * Now the *default* rather than the only value, since the panel has a
     * slider; kept as a named constant because it is also where the highlighter
     * starts and what the reset returns to.
     */
    const val DefaultHighlighterOpacity = 0.32f

    const val DefaultPenColor = 0xFF1A1A1A.toInt()
    const val DefaultHighlighterColor = 0xFFFFE14D.toInt()
}

/**
 * The squiggle the settings panel draws to show what the current tool will do.
 *
 * Page-space points in a box of [width] × [height], so the preview is drawn by
 * the same code that draws a real stroke rather than by a second renderer that
 * could disagree with it. A preview that lies about the width or the opacity is
 * worse than no preview, and the way to stop it lying is to give it the same
 * input a stroke gets.
 *
 * The shape is a sine wave rather than a straight line because a straight line
 * hides the two things a user is actually judging: how the ends cap and how the
 * stroke reads where it turns.
 */
fun previewStroke(
    width: Float,
    height: Float,
    samples: Int = 48,
): List<PdfPoint> {
    if (width <= 0f || height <= 0f || samples < 2) return emptyList()
    val midline = height / 2f
    val amplitude = height / 2f * 0.72f
    return (0 until samples).map { index ->
        val t = index.toFloat() / (samples - 1)
        PdfPoint(
            x = t * width,
            y = midline - amplitude * kotlin.math.sin(t * 2f * kotlin.math.PI.toFloat()),
        )
    }
}

/**
 * Everything the toolbar holds, as one value.
 *
 * One object rather than a dozen pieces of state so that what the pointer will
 * do is a single question with a single answer, and so the whole configuration
 * can be handed to a test.
 */
@Immutable
data class PdfToolState(
    val tool: PdfTool = PdfTool.Pen,
    val shape: PdfShapeTool = PdfShapeTool.Line,
    val selectMode: PdfSelectMode = PdfSelectMode.Lasso,

    val penColor: Int = PdfToolDefaults.DefaultPenColor,
    val penWidth: Float = PdfToolDefaults.PenWidth.default,
    val penOpacity: Float = PdfToolDefaults.PenOpacity.default,

    val highlighterColor: Int = PdfToolDefaults.DefaultHighlighterColor,
    val highlighterWidth: Float = PdfToolDefaults.HighlighterWidth.default,
    val highlighterOpacity: Float = PdfToolDefaults.HighlighterOpacity.default,

    val eraserRadius: Float = PdfToolDefaults.EraserRadius.default,
    val eraserMode: PdfEraserMode = PdfEraserMode.Stroke,

    val textSize: Float = 12f,
    val textColor: Int = PdfToolDefaults.DefaultPenColor,

    /** Shape Assist: snap a rough line, box or circle as soon as it is drawn. */
    val shapeAssist: Boolean = false,

    /** See `PdfInput`. Off by default, which is what makes a stylus pleasant. */
    val drawWithFinger: Boolean = false,

    val twoFingerUndo: Boolean = true,
    val stylusShortcuts: PdfStylusShortcuts = PdfStylusShortcuts(),

    /** Where the ruler is, or null when it is put away. */
    val ruler: PdfRuler? = null,

    /**
     * Set while a stylus button mapped to [PdfStylusAction.Eraser] is held.
     *
     * Separate from [tool] so that releasing the button returns to whatever was
     * selected before, without the workspace having to remember it.
     */
    val temporaryEraser: Boolean = false,
) {
    /** The tool actually in force, button overrides included. */
    val activeTool: PdfTool get() = if (temporaryEraser) PdfTool.Eraser else tool

    val rulerVisible: Boolean get() = ruler != null

    /** Colour of the mark the active tool would make. */
    val activeColor: Int
        get() = when (activeTool) {
            PdfTool.Highlighter -> highlighterColor
            PdfTool.Text -> textColor
            else -> penColor
        }

    /** Width of the mark the active tool would make, in page points. */
    val activeWidth: Float
        get() = when (activeTool) {
            PdfTool.Highlighter -> PdfToolDefaults.HighlighterWidth.clamp(highlighterWidth)
            PdfTool.Eraser -> PdfToolDefaults.EraserRadius.clamp(eraserRadius)
            else -> PdfToolDefaults.PenWidth.clamp(penWidth)
        }

    /**
     * How opaque the mark would be.
     *
     * Both settings are clamped on the way out rather than only on the way in.
     * A restored state from a future build, a slider's floating-point drift or a
     * hand-edited row could all put a value outside what the tool allows, and an
     * opacity above 1 or below 0 is a drawing bug rather than a preference.
     */
    val activeOpacity: Float
        get() = when (activeTool) {
            PdfTool.Highlighter -> PdfToolDefaults.HighlighterOpacity.clamp(highlighterOpacity)
            PdfTool.Pen -> PdfToolDefaults.PenOpacity.clamp(penOpacity)
            else -> 1f
        }

    /**
     * Whether a pointer of this kind, right now, draws rather than navigates.
     *
     * The single place the setting and the tool meet. Select never draws — it
     * picks things up — and with the ruler out, drawing is still drawing; the
     * ruler only changes where the ink lands.
     */
    fun drawsWith(kind: PdfPointerKind): Boolean {
        if (activeTool == PdfTool.Select) return false
        return PdfInput.canDraw(kind, drawWithFinger)
    }

    /** Pen and highlighter swapped, for the stylus-button shortcut. */
    fun togglePenHighlighter(): PdfToolState = copy(
        tool = if (tool == PdfTool.Highlighter) PdfTool.Pen else PdfTool.Highlighter,
    )
}
