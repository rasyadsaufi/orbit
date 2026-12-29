package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.notes.data.PdfToolSettings

/**
 * Remembering how the PDF editor was set up, and forgetting what it was doing.
 *
 * ## The line this file draws
 *
 * `PdfToolState` holds two different kinds of thing, and only one of them should
 * outlive a document:
 *
 * - **Preferences** — pen width, colours, opacity, eraser size and mode,
 *   selection mode, shape assist, draw-with-finger, two-finger undo, stylus
 *   mappings. These are facts about the person. They belong in every document
 *   they open and across restarts, and they are what this file persists.
 *
 * - **Interaction state** — which tool is armed, where the ruler is, whether a
 *   stylus button is held down. These are facts about *right now*, and restoring
 *   them would be wrong rather than merely unnecessary. See [toToolState] for
 *   why the active tool in particular is deliberately not remembered.
 *
 * Annotations, last page and zoom are not here at all: they are facts about a
 * document, and `PdfDocState` already keeps them per attachment.
 */

/**
 * The preferences in [state], as the row that stores them.
 *
 * Enums travel as their names rather than their ordinals. An ordinal is a
 * promise never to reorder an enum, which is a promise nobody remembers making;
 * a name survives reordering and fails loudly rather than silently selecting the
 * wrong tool when one is removed.
 */
fun PdfToolState.toSettings(): PdfToolSettings = PdfToolSettings(
    id = PdfToolSettings.RowId,
    shape = shape.name,
    selectMode = selectMode.name,
    penColor = penColor,
    penWidth = penWidth,
    penOpacity = penOpacity,
    highlighterColor = highlighterColor,
    highlighterWidth = highlighterWidth,
    highlighterOpacity = highlighterOpacity,
    eraserRadius = eraserRadius,
    eraserMode = eraserMode.name,
    textSize = textSize,
    textColor = textColor,
    shapeAssist = shapeAssist,
    drawWithFinger = drawWithFinger,
    twoFingerUndo = twoFingerUndo,
    stylusPrimary = stylusShortcuts.primary.name,
    stylusSecondary = stylusShortcuts.secondary.name,
)

/**
 * The stored row as a tool state, with everything it does not store left at its
 * default.
 *
 * ## The active tool is not restored, on purpose
 *
 * A document reopening with the eraser armed is a document where the first touch
 * destroys something. The same goes for Select, where the first drag moves
 * somebody's handwriting. Starting on the pen every time costs one tap and
 * cannot cost any work, so [PdfToolState]'s own default stands.
 *
 * The ruler and the held-button flag are left at their defaults for the same
 * reason in milder form: a ruler lying across a page the user has not opened yet
 * is clutter they did not ask for.
 *
 * ## An unreadable name falls back rather than failing
 *
 * A column holding a value this build does not know — a backup from a later
 * Orbit, a row edited by hand — resolves to the default for that one field
 * instead of throwing. Losing one preference is a small thing; refusing to open
 * the document because of it is not.
 */
fun PdfToolSettings.toToolState(): PdfToolState {
    val defaults = PdfToolState()
    return defaults.copy(
        shape = PdfShapeTool.entries.firstOrNull { it.name == shape } ?: defaults.shape,
        selectMode = PdfSelectMode.entries.firstOrNull { it.name == selectMode }
            ?: defaults.selectMode,
        penColor = penColor,
        penWidth = PdfToolDefaults.PenWidth.clamp(penWidth),
        penOpacity = PdfToolDefaults.PenOpacity.clamp(penOpacity),
        highlighterColor = highlighterColor,
        highlighterWidth = PdfToolDefaults.HighlighterWidth.clamp(highlighterWidth),
        highlighterOpacity = PdfToolDefaults.HighlighterOpacity.clamp(highlighterOpacity),
        eraserRadius = PdfToolDefaults.EraserRadius.clamp(eraserRadius),
        eraserMode = PdfEraserMode.entries.firstOrNull { it.name == eraserMode }
            ?: defaults.eraserMode,
        textSize = textSize,
        textColor = textColor,
        shapeAssist = shapeAssist,
        drawWithFinger = drawWithFinger,
        twoFingerUndo = twoFingerUndo,
        stylusShortcuts = PdfStylusShortcuts(
            primary = PdfStylusAction.entries.firstOrNull { it.name == stylusPrimary }
                ?: defaults.stylusShortcuts.primary,
            secondary = PdfStylusAction.entries.firstOrNull { it.name == stylusSecondary }
                ?: defaults.stylusShortcuts.secondary,
        ),
    )
}

/**
 * What the workspace should show once a settings read comes back.
 *
 * ## The race this exists to lose safely
 *
 * Reading a row takes a moment, and the editor is on screen before it finishes.
 * In that moment the user may already have moved a slider — and a read that
 * arrives afterwards and assigns the whole state would quietly undo it. That is
 * the same shape as the Ask Orbit readiness bug, where a late answer clobbered
 * what the sheet had reached, and the fix is the same: the late value applies
 * only where nothing newer has happened.
 *
 * [userHasEdited] is set by durable changes only. Arming a different tool or
 * putting the ruler out is not an edit to a preference, so it does not block the
 * load — but the load does not overwrite it either, because those fields are
 * carried across from [current] rather than taken from [loaded].
 *
 * A null [loaded] is a device with no row yet, which is every device before this
 * table existed. Nothing changes, and the defaults already on screen stand.
 */
fun applyLoadedSettings(
    current: PdfToolState,
    loaded: PdfToolState?,
    userHasEdited: Boolean,
): PdfToolState {
    if (loaded == null || userHasEdited) return current
    return loaded.copy(
        tool = current.tool,
        ruler = current.ruler,
        temporaryEraser = current.temporaryEraser,
    )
}

/**
 * The newest settings waiting to be written, and when they last changed.
 *
 * ## Why a slider must not write per frame
 *
 * Dragging a thickness slider across its range produces a change every frame.
 * Writing each one means sixty database writes for one adjustment, on the same
 * thread pool the annotations use, while the user is still moving their finger.
 * Holding the newest value and writing once the hand settles costs one write and
 * loses nothing: the intermediate values were never anything the user wanted
 * kept.
 *
 * The same queue handles a toggle, where the debounce is imperceptible, so
 * there is one path rather than two.
 *
 * It is deliberately *not* keyed like `PdfSaveQueue`: there is one row, so a
 * later change simply replaces an earlier one rather than joining a set.
 */
@Immutable
data class PdfSettingsQueue(
    val pending: PdfToolState? = null,
    val lastChangeAtMillis: Long = 0L,
) {
    val isEmpty: Boolean get() = pending == null

    fun changed(state: PdfToolState, nowMillis: Long): PdfSettingsQueue =
        PdfSettingsQueue(pending = state, lastChangeAtMillis = nowMillis)

    fun shouldFlush(nowMillis: Long): Boolean =
        pending != null && nowMillis - lastChangeAtMillis >= DebounceMillis

    fun flushed(): PdfSettingsQueue = PdfSettingsQueue()

    companion object {
        /**
         * 400ms, matching `PdfSaveQueue`.
         *
         * Long enough that a slider drag is one write; short enough that leaving
         * the screen straight after a toggle still catches it, and the workspace
         * flushes on close regardless.
         */
        const val DebounceMillis = 400L
    }
}
