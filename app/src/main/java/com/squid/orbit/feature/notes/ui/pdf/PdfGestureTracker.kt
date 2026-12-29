package com.squid.orbit.feature.notes.ui.pdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
// Extension properties on PointerButtons rather than members of it, so they are
// not reachable through the type's own import.
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import com.squid.orbit.feature.notes.domain.PdfButtonState
import com.squid.orbit.feature.notes.domain.PdfEdit
import com.squid.orbit.feature.notes.domain.PdfGeometry
import com.squid.orbit.feature.notes.domain.PdfHoldToSnap
import com.squid.orbit.feature.notes.domain.PdfLasso
import com.squid.orbit.feature.notes.domain.PdfInput
import com.squid.orbit.feature.notes.domain.PdfPoint
import com.squid.orbit.feature.notes.domain.PdfPointerKind
import com.squid.orbit.feature.notes.domain.PdfPointerSample
import com.squid.orbit.feature.notes.domain.PdfRect
import com.squid.orbit.feature.notes.domain.PdfRulerZone
import com.squid.orbit.feature.notes.domain.PdfSelectMode
import com.squid.orbit.feature.notes.domain.PdfSelection
import com.squid.orbit.feature.notes.domain.PdfSelectionGeometry
import com.squid.orbit.feature.notes.domain.PdfSelectionHandle
import com.squid.orbit.feature.notes.domain.PdfTransform
import com.squid.orbit.feature.notes.domain.annotationAt
import com.squid.orbit.feature.notes.domain.PdfShapeAssist
import com.squid.orbit.feature.notes.domain.PdfTool
import com.squid.orbit.feature.notes.domain.PdfTwoFingerTap
import com.squid.orbit.feature.notes.domain.PdfViewport
import com.squid.orbit.feature.notes.domain.onPage
import com.squid.orbit.feature.notes.domain.points

/**
 * Every gesture on the document, as one explicit state machine.
 *
 * ## Why a state machine rather than gesture detectors
 *
 * Because the states genuinely are exclusive and the consequences of letting
 * them overlap are bad. A stroke being drawn must not become a scroll; a pinch
 * must not undo; a drag that started on the ruler must move the ruler and not
 * mark the page. Compose's detectors each assume they are the only thing
 * running and cooperate only by consuming events, which is a protocol for
 * sharing a gesture rather than for deciding whose it is.
 *
 * Here the decision is made once, on the first down, and then held:
 *
 * ```
 * Idle ─┬─ Drawing      an ink-capable pointer, with an ink tool
 *       ├─ Erasing      the same, with the eraser
 *       ├─ Shaping      the same, with the shape tool
 *       ├─ RulerMove    a pointer that landed on the ruler's body
 *       ├─ RulerRotate  a pointer that landed on an end cap
 *       ├─ Dragging     a pointer that landed on a selected object
 *       └─ Navigating   anything else: pan, pinch, two-finger tap, double tap
 * ```
 *
 * Once a state is entered, pointers that were not part of it are ignored until
 * it ends. That one rule is what makes a palm landing mid-sentence harmless.
 *
 * ## The page is fixed when a gesture starts
 *
 * Every state that produces geometry records its page index on the down event
 * and converts every later sample into *that* page's space, clamped to it. A
 * stroke that runs off the bottom of page 3 therefore ends at page 3's edge
 * rather than reappearing at the top of page 4.
 */
internal class PdfGestureTracker(
    private val viewportOf: () -> PdfViewport,
    private val setViewport: (PdfViewport) -> Unit,
    private val stateOf: () -> PdfWorkspaceState,
    private val viewModel: PdfWorkspaceViewModel,
    private val onLive: (LiveStroke?) -> Unit,
    private val onProposal: (SnapProposal?) -> Unit,
    /** The loop being drawn right now, for the canvas to outline. Null when none. */
    private val onLasso: (LiveLasso?) -> Unit,
    private val onEditText: (TextTarget?) -> Unit,
) {

    private sealed interface Gesture {
        data object Idle : Gesture

        data class Drawing(
            val pointerId: Long,
            val pageIndex: Int,
            val points: MutableList<PdfPoint>,
            val colorArgb: Int,
            val opacity: Float,
            val width: Float,
            val kind: PdfAnnotationKind,
            /** Set when the stroke is being pulled onto the ruler's edge. */
            val alongRuler: Boolean,
            var hold: PdfHoldToSnap,
        ) : Gesture

        data class Erasing(
            val pointerId: Long,
            val pageIndex: Int,
            val edits: MutableList<PdfEdit>,
        ) : Gesture

        data class Shaping(
            val pointerId: Long,
            val pageIndex: Int,
            val start: PdfPoint,
            var current: PdfPoint,
        ) : Gesture

        data class RulerMove(val pointerId: Long, val pageIndex: Int, var last: PdfPoint) : Gesture

        data class RulerRotate(val pointerId: Long, val pageIndex: Int) : Gesture

        /** Drawing the loop. Nothing is selected until the finger lifts. */
        data class Lassoing(
            val pointerId: Long,
            val pageIndex: Int,
            val start: PdfPoint,
            val points: MutableList<PdfPoint>,
        ) : Gesture

        /**
         * Moving, resizing or turning what is already selected.
         *
         * [before] is the snapshot taken when the gesture began, and every frame
         * recomputes the result *from it* rather than from the last frame. That
         * is what makes the preview idempotent: dragging back to where you
         * started returns the marks exactly, with no accumulated drift, and the
         * edit settled at the end is one step from `before` to `after`.
         */
        data class Transforming(
            val pointerId: Long,
            val pageIndex: Int,
            val handle: PdfSelectionHandle,
            val before: List<PdfAnnotation>,
            val bounds: PdfRect,
            /** Where the grab landed, for a move; the pivot angle, for a turn. */
            val grab: PdfPoint,
            val startAngle: Float,
        ) : Gesture

        data class Navigating(
            val pointers: MutableMap<Long, Offset>,
            var lastCentroid: Offset,
            var lastSpread: Float,
        ) : Gesture
    }

    private var gesture: Gesture = Gesture.Idle
    private var tap = PdfTwoFingerTap()

    /** For the double-tap zoom. */
    private var lastTapAt = 0L
    private var lastTapAtPosition = Offset.Zero

    private var now: Long = 0L

    /** Last seen state of the two barrel buttons. See [PdfButtonState]. */
    private var buttonState = PdfButtonState()

    /**
     * Barrel buttons on a stylus, mapped to whatever the user assigned them.
     *
     * This reads the platform's flags and [PdfButtonState] decides what they
     * mean, which is the same split the rest of this feature uses: Android's
     * shape here, the judgement somewhere a test can reach.
     *
     * The two bits are the documented compatibility pair. Android reports a
     * stylus's primary barrel button as `BUTTON_SECONDARY` as well as
     * `BUTTON_STYLUS_PRIMARY`, and its secondary as `BUTTON_TERTIARY` as well
     * as `BUTTON_STYLUS_SECONDARY`, so that a stylus button behaves like a
     * right-click in apps that know nothing about styluses; Compose surfaces
     * them as [PointerButtons.isSecondaryPressed] and
     * [PointerButtons.isTertiaryPressed]. Those are read rather than the
     * stylus-specific bits by index, because an index is a number this code
     * cannot check against anything — and paired with the tool-type test below
     * it is the stronger deterministic signal, which is what the brief asks for
     * in place of a vendor SDK.
     */
    fun onButtons(buttons: PointerButtons, changes: List<PointerInputChange>) {
        val (next, edges) = buttonState.next(
            stylusPresent = changes.any { it.type.toPdfPointerKind().isStylus },
            primaryPressed = buttons.isSecondaryPressed,
            secondaryPressed = buttons.isTertiaryPressed,
        )
        buttonState = next
        if (edges.isEmpty()) return

        val shortcuts = stateOf().tools.stylusShortcuts
        for (edge in edges) {
            viewModel.stylusButton(shortcuts.actionFor(edge.button), edge.pressed)
        }
    }

    fun onEvent(changes: List<PointerInputChange>) {
        now = System.currentTimeMillis()
        for (change in changes) {
            when {
                change.pressed && !change.previousPressed -> onDown(change)
                !change.pressed && change.previousPressed -> onUp(change)
                change.pressed -> onMove(change)
            }
        }
    }

    // -------------------------------------------------------------------- down

    private fun onDown(change: PointerInputChange) {
        val state = stateOf()
        val viewport = viewportOf()
        val kind = change.type.toPdfPointerKind()
        val id = change.id.value

        // A gesture already owns the screen. A second pointer joins only a
        // navigation gesture — which is what makes a pinch possible and a palm
        // landing during a stroke harmless.
        val current = gesture
        if (current is Gesture.Navigating) {
            current.pointers[id] = change.position
            current.lastCentroid = centroid(current.pointers)
            current.lastSpread = spread(current.pointers)
            if (state.tools.twoFingerUndo) {
                tap = tap.down(id, change.position.toPdfPoint(), now)
            }
            return
        }
        if (current != Gesture.Idle) return

        val hit = viewport.hitTest(change.position.x, change.position.y) ?: return
        val pageIndex = hit.pageIndex
        val page = state.pageSize(pageIndex)
        val onPagePoint = viewport.clampToPage(pageIndex, hit.point)

        // ---- the ruler comes first, whatever the pointer is -----------------
        //
        // Deliberately before the draw check: the ruler must be movable with a
        // finger even when "Draw with finger" is off, or on a stylus tablet it
        // could only be moved with the pen, which is the hand that is drawing.
        val ruler = state.tools.ruler
        if (ruler != null && pageIndex == viewport.dominantPage()) {
            val band = viewport.screenToPageDistance(pageIndex, RulerSnapBandPx)
            val handle = viewport.screenToPageDistance(pageIndex, RulerHandlePx)
            when (ruler.zoneAt(onPagePoint, band, handle)) {
                PdfRulerZone.Move -> {
                    gesture = Gesture.RulerMove(id, pageIndex, onPagePoint)
                    return
                }

                PdfRulerZone.Rotate -> {
                    gesture = Gesture.RulerRotate(id, pageIndex)
                    return
                }

                // Draw and Outside both fall through: whether drawing happens
                // is still the pointer's and the tool's decision, and the snap
                // is applied per sample in [onMove].
                PdfRulerZone.Draw, PdfRulerZone.Outside -> Unit
            }
        }

        // ---- the select tool picks things up --------------------------------
        if (state.tools.activeTool == PdfTool.Select) {
            beginSelection(state, viewport, id, pageIndex, onPagePoint)
            return
        }

        // ---- a text box is placed by tapping --------------------------------
        if (state.tools.activeTool == PdfTool.Text && hit.inside) {
            val width = page.widthPoints / 2.5f
            val height = state.tools.textSize * 3f
            onEditText(
                TextTarget(
                    pageIndex = pageIndex,
                    box = PdfRect(
                        left = onPagePoint.x,
                        top = onPagePoint.y,
                        right = (onPagePoint.x + width).coerceAtMost(page.widthPoints),
                        bottom = (onPagePoint.y + height).coerceAtMost(page.heightPoints),
                    ),
                    initialSize = state.tools.textSize,
                    initialColor = state.tools.textColor,
                ),
            )
            return
        }

        // ---- drawing, if this pointer is allowed to ------------------------
        if (!state.tools.drawsWith(kind) || !hit.inside) {
            gesture = Gesture.Navigating(
                pointers = mutableMapOf(id to change.position),
                lastCentroid = change.position,
                lastSpread = 0f,
            )
            if (state.tools.twoFingerUndo) {
                tap = tap.down(id, change.position.toPdfPoint(), now)
            }
            return
        }

        when (state.tools.activeTool) {
            PdfTool.Eraser -> {
                val radius = state.tools.eraserRadius
                val edits = mutableListOf<PdfEdit>()
                viewModel.eraseAt(pageIndex, onPagePoint, radius)?.let { edits += it }
                gesture = Gesture.Erasing(id, pageIndex, edits)
                // Previewed as it goes so the ink disappears under the eraser;
                // the whole swipe is persisted and recorded once, on release.
                edits.lastOrNull()?.let(viewModel::applyPreview)
            }

            PdfTool.Shape -> {
                gesture = Gesture.Shaping(id, pageIndex, onPagePoint, onPagePoint)
            }

            PdfTool.Pen, PdfTool.Highlighter -> {
                val sample = PdfPointerSample(onPagePoint, kind, change.pressure, now)
                val snapped = ruler
                    ?.takeIf { pageIndex == viewport.dominantPage() }
                    ?.let { r ->
                        val band = viewport.screenToPageDistance(pageIndex, RulerSnapBandPx)
                        val handle = viewport.screenToPageDistance(pageIndex, RulerHandlePx)
                        if (r.zoneAt(onPagePoint, band, handle) == PdfRulerZone.Draw) r else null
                    }
                val startPoint = snapped?.project(onPagePoint) ?: onPagePoint
                val kindDrawn = if (state.tools.activeTool == PdfTool.Highlighter) {
                    PdfAnnotationKind.HIGHLIGHTER
                } else {
                    PdfAnnotationKind.PEN
                }
                gesture = Gesture.Drawing(
                    pointerId = id,
                    pageIndex = pageIndex,
                    points = mutableListOf(startPoint),
                    colorArgb = state.tools.activeColor,
                    opacity = state.tools.activeOpacity,
                    width = PdfInput.strokeWidth(state.tools.activeWidth, sample),
                    kind = kindDrawn,
                    alongRuler = snapped != null,
                    hold = PdfHoldToSnap().started(startPoint, now),
                )
                publishLive()
            }

            // Image is a one-shot handled by the screen; Ruler and Select never
            // reach here.
            PdfTool.Image, PdfTool.Ruler, PdfTool.Select, PdfTool.Text -> Unit
        }
    }

    /**
     * Starts a selection gesture: a handle if one was grabbed, a lasso otherwise.
     *
     * Order matters. The handles of an existing selection are tested first, so
     * that a drag starting on the outline resizes rather than throwing the
     * selection away and drawing a new loop over it — which is what made the old
     * single-object version feel unpredictable when objects overlapped.
     */
    private fun beginSelection(
        state: PdfWorkspaceState,
        viewport: PdfViewport,
        pointerId: Long,
        pageIndex: Int,
        at: PdfPoint,
    ) {
        val bounds = state.selectionBounds
        if (bounds != null && state.selectionPage == pageIndex) {
            val slop = viewport.screenToPageDistance(pageIndex, SelectionHandleRadiusPx * 2f)
            val handle = PdfSelectionGeometry.handleAt(bounds, at, slop)
            if (handle != PdfSelectionHandle.None) {
                gesture = Gesture.Transforming(
                    pointerId = pointerId,
                    pageIndex = pageIndex,
                    handle = handle,
                    before = state.selected,
                    bounds = bounds,
                    grab = at,
                    startAngle = PdfSelectionGeometry.angleOf(bounds.center, at),
                )
                return
            }
        }

        gesture = Gesture.Lassoing(
            pointerId = pointerId,
            pageIndex = pageIndex,
            start = at,
            points = mutableListOf(at),
        )
        onLasso(LiveLasso(pageIndex, PdfLasso(listOf(at))))
    }

    /**
     * Moving, resizing or turning, recomputed from the snapshot every frame.
     *
     * Each result is previewed as one `Batch`, so the page redraws immediately
     * and the undo stack still sees a single step when the finger lifts.
     */
    private fun transformTo(
        state: PdfWorkspaceState,
        current: Gesture.Transforming,
        at: PdfPoint,
    ) {
        val page = state.pageSize(current.pageIndex)
        val bounds = current.bounds

        val after = when (current.handle) {
            PdfSelectionHandle.Move -> {
                val dx = at.x - current.grab.x
                val dy = at.y - current.grab.y
                current.before.map { PdfTransform.translate(it, dx, dy) }
            }

            PdfSelectionHandle.Rotate -> {
                val angle = PdfSelectionGeometry.angleOf(bounds.center, at) - current.startAngle
                current.before.map { PdfTransform.rotate(it, bounds.center, angle) }
            }

            PdfSelectionHandle.None -> return

            else -> {
                val (sx, sy) = PdfSelectionGeometry.scaleFor(bounds, current.handle, at)
                val anchor = PdfSelectionGeometry.anchorFor(bounds, current.handle)
                current.before.map { PdfTransform.scale(it, anchor, sx, sy) }
            }
        }.map { PdfTransform.clampInto(it, page.widthPoints, page.heightPoints) }

        val edit = editFor(current.before, after) ?: return
        viewModel.applyPreview(edit)
    }

    /**
     * The loop to test against, in whichever shape the tool is set to.
     *
     * A rectangle selection is the same polygon machinery with four corners
     * instead of a traced path, so nothing downstream needs a second code path
     * — `catchesIn` cannot tell the difference, and neither can the canvas.
     */
    private fun lassoOf(state: PdfWorkspaceState, current: Gesture.Lassoing): PdfLasso =
        when (state.tools.selectMode) {
            PdfSelectMode.Lasso -> PdfLasso(current.points.toList())
            PdfSelectMode.Rectangle -> {
                val last = current.points.lastOrNull() ?: current.start
                val box = PdfRect.between(current.start, last)
                PdfLasso(
                    listOf(
                        PdfPoint(box.left, box.top),
                        PdfPoint(box.right, box.top),
                        PdfPoint(box.right, box.bottom),
                        PdfPoint(box.left, box.bottom),
                    ),
                )
            }
        }

    /** Pairs a snapshot with its result as one undoable step. */
    private fun editFor(
        before: List<PdfAnnotation>,
        after: List<PdfAnnotation>,
    ): PdfEdit? = PdfEdit.of(
        before.zip(after)
            .filter { (was, now) -> was != now }
            .map { (was, now) -> PdfEdit.Replaced(was, now) },
    )

    /**
     * Turns the finished loop into a selection — or, if it never really moved,
     * into a tap.
     *
     * The tap case matters: a selection tool that only lassos makes picking up
     * one stroke a chore, and a loop drawn round a single mark is exactly the
     * gesture people avoid. Anything under a fingertip's travel counts as a tap
     * and picks the topmost mark, which is also how the tool behaved before it
     * learned to lasso.
     */
    private fun finishLasso(state: PdfWorkspaceState, current: Gesture.Lassoing) {
        onLasso(null)
        val viewport = viewportOf()
        val slack = viewport.screenToPageDistance(current.pageIndex, SelectTolerancePx)
        val onPage = state.annotations.onPage(current.pageIndex)

        val travelled = PdfGeometry.polylineLength(current.points)
        if (travelled <= slack) {
            viewModel.selectOnly(annotationAt(onPage, current.start, slack)?.id)
            return
        }

        val caught = lassoOf(state, current).catchesIn(onPage)
        viewModel.select(if (caught.isEmpty()) PdfSelection() else PdfSelection.of(caught))
    }

    // -------------------------------------------------------------------- move

    private fun onMove(change: PointerInputChange) {
        val state = stateOf()
        val viewport = viewportOf()
        val id = change.id.value

        when (val current = gesture) {
            Gesture.Idle -> Unit

            is Gesture.Drawing -> {
                if (id != current.pointerId) return
                val raw = viewport.clampToPage(
                    current.pageIndex,
                    viewport.toPage(current.pageIndex, change.position.x, change.position.y),
                )
                val point = if (current.alongRuler) {
                    state.tools.ruler?.project(raw) ?: raw
                } else {
                    raw
                }
                // Samples closer together than this add nothing but storage.
                val last = current.points.lastOrNull()
                if (last == null || last.distanceTo(point) >= MinSampleSpacingPoints) {
                    current.points += point
                    publishLive()
                }

                // Hold still to snap, when the gesture is enabled for this tool.
                current.hold = current.hold.moved(point, now)
                if (!state.tools.shapeAssist && current.hold.shouldSnap(now)) {
                    current.hold = current.hold.consumed()
                    offerShape(state, current)
                }
            }

            is Gesture.Erasing -> {
                if (id != current.pointerId) return
                val at = viewport.clampToPage(
                    current.pageIndex,
                    viewport.toPage(current.pageIndex, change.position.x, change.position.y),
                )
                val edit = viewModel.eraseAt(current.pageIndex, at, state.tools.eraserRadius)
                if (edit != null) {
                    current.edits += edit
                    viewModel.applyPreview(edit)
                }
            }

            is Gesture.Shaping -> {
                if (id != current.pointerId) return
                current.current = viewport.clampToPage(
                    current.pageIndex,
                    viewport.toPage(current.pageIndex, change.position.x, change.position.y),
                )
                publishShapeDraft(state, current)
            }

            is Gesture.RulerMove -> {
                if (id != current.pointerId) return
                val at = viewport.toPage(current.pageIndex, change.position.x, change.position.y)
                val dx = at.x - current.last.x
                val dy = at.y - current.last.y
                current.last = at
                val page = state.pageSize(current.pageIndex)
                viewModel.moveRuler { it.movedBy(dx, dy).clampInto(page.widthPoints, page.heightPoints) }
            }

            is Gesture.RulerRotate -> {
                if (id != current.pointerId) return
                val at = viewport.toPage(current.pageIndex, change.position.x, change.position.y)
                viewModel.moveRuler { it.rotatedTowards(at) }
            }

            is Gesture.Lassoing -> {
                if (id != current.pointerId) return
                val at = viewport.clampToPage(
                    current.pageIndex,
                    viewport.toPage(current.pageIndex, change.position.x, change.position.y),
                )
                current.points += at
                onLasso(LiveLasso(current.pageIndex, lassoOf(state, current)))
            }

            is Gesture.Transforming -> {
                if (id != current.pointerId) return
                val at = viewport.toPage(current.pageIndex, change.position.x, change.position.y)
                transformTo(state, current, at)
            }

            is Gesture.Navigating -> {
                if (id !in current.pointers) return
                current.pointers[id] = change.position
                if (state.tools.twoFingerUndo) {
                    tap = tap.move(id, change.position.toPdfPoint())
                }
                navigate(current, viewport)
            }
        }
    }

    /** Pan with one pointer, pinch with two. */
    private fun navigate(current: Gesture.Navigating, viewport: PdfViewport) {
        val centre = centroid(current.pointers)
        var next = viewport

        if (current.pointers.size >= 2) {
            val spreadNow = spread(current.pointers)
            if (current.lastSpread > 1f && spreadNow > 1f) {
                val ratio = spreadNow / current.lastSpread
                next = next.zoomedAround(centre.x, centre.y, next.zoom * ratio)
            }
            current.lastSpread = spreadNow
        }

        val dx = centre.x - current.lastCentroid.x
        val dy = centre.y - current.lastCentroid.y
        current.lastCentroid = centre
        // Dragging the content right scrolls the view left.
        next = next.scrolledBy(-dx, -dy)
        setViewport(next)
    }

    // ---------------------------------------------------------------------- up

    private fun onUp(change: PointerInputChange) {
        val state = stateOf()
        val id = change.id.value

        when (val current = gesture) {
            Gesture.Idle -> Unit

            is Gesture.Drawing -> {
                if (id != current.pointerId) return
                finishStroke(state, current)
                gesture = Gesture.Idle
            }

            is Gesture.Erasing -> {
                if (id != current.pointerId) return
                // One write and one undo step for the whole swipe.
                PdfEdit.of(current.edits)?.let(viewModel::settle)
                gesture = Gesture.Idle
            }

            is Gesture.Shaping -> {
                if (id != current.pointerId) return
                onLive(null)
                commitShape(state, current)
                gesture = Gesture.Idle
            }

            is Gesture.RulerMove, is Gesture.RulerRotate -> {
                gesture = Gesture.Idle
            }

            is Gesture.Lassoing -> {
                if (id != current.pointerId) return
                finishLasso(state, current)
                gesture = Gesture.Idle
            }

            is Gesture.Transforming -> {
                if (id != current.pointerId) return
                // The state already holds the result of the last preview, so the
                // edit settled here records it rather than applying it again.
                val after = stateOf().selection.resolve(stateOf().annotations)
                editFor(current.before, after)?.let(viewModel::settle)
                gesture = Gesture.Idle
            }

            is Gesture.Navigating -> {
                current.pointers.remove(id)
                if (state.tools.twoFingerUndo) {
                    val (next, earned) = tap.up(id, now)
                    tap = next
                    if (earned) viewModel.undo()
                }
                if (current.pointers.isEmpty()) {
                    maybeDoubleTap(change.position)
                    gesture = Gesture.Idle
                } else {
                    current.lastCentroid = centroid(current.pointers)
                    current.lastSpread = spread(current.pointers)
                }
            }
        }
    }

    /**
     * Double tap to zoom in, and again to come back.
     *
     * Only reached from a navigation gesture that ended with every pointer up,
     * so a stylus stroke can never be read as a tap.
     */
    private fun maybeDoubleTap(position: Offset) {
        val quick = now - lastTapAt <= DoubleTapWindowMillis
        val near = (position - lastTapAtPosition).getDistance() <= DoubleTapSlopPx
        if (quick && near) {
            val viewport = viewportOf()
            val target = if (viewport.zoom > 1.2f) 1f else PdfViewport.DoubleTapZoom
            setViewport(viewport.zoomedAround(position.x, position.y, target))
            lastTapAt = 0L
        } else {
            lastTapAt = now
            lastTapAtPosition = position
        }
    }

    // ----------------------------------------------------------------- strokes

    private fun publishLive() {
        val current = gesture as? Gesture.Drawing ?: return
        onLive(
            LiveStroke(
                pageIndex = current.pageIndex,
                pointerId = current.pointerId,
                points = current.points.toList(),
                colorArgb = current.colorArgb,
                opacity = current.opacity,
                width = current.width,
            ),
        )
    }

    private fun finishStroke(state: PdfWorkspaceState, current: Gesture.Drawing) {
        onLive(null)
        val simplified = PdfGeometry.simplify(current.points, SimplifyTolerancePoints)
        if (simplified.size < 2) {
            /*
             * A tap with the pen. Stored as two coincident points rather than
             * discarded, because a deliberate dot is a mark somebody made — and
             * because the drawing code and the model then agree that a stroke
             * always has at least two points.
             */
            val dot = current.points.firstOrNull() ?: return
            viewModel.addAnnotation(
                pageIndex = current.pageIndex,
                kind = current.kind,
                geometry = listOf(dot, dot),
                colorArgb = current.colorArgb,
                opacity = current.opacity,
                strokeWidth = current.width,
            )
            return
        }

        // Shape Assist, when it is switched on, examines every finished stroke.
        // Hold-to-snap has already had its chance during the stroke.
        if (state.tools.shapeAssist) {
            val recognised = PdfShapeAssist.recognise(simplified)
            if (recognised != null) {
                onProposal(
                    SnapProposal(
                        proposal = recognised,
                        pageIndex = current.pageIndex,
                        colorArgb = current.colorArgb,
                        opacity = current.opacity,
                        width = current.width,
                        rawPoints = simplified,
                        rawKind = current.kind,
                    ),
                )
                return
            }
        }

        viewModel.addAnnotation(
            pageIndex = current.pageIndex,
            kind = current.kind,
            geometry = simplified,
            colorArgb = current.colorArgb,
            opacity = current.opacity,
            strokeWidth = current.width,
        )
    }

    /** Hold-to-snap fired mid-stroke: offer the shape and end the stroke. */
    private fun offerShape(state: PdfWorkspaceState, current: Gesture.Drawing) {
        val simplified = PdfGeometry.simplify(current.points, SimplifyTolerancePoints)
        val recognised = PdfShapeAssist.recognise(simplified) ?: return
        onLive(null)
        onProposal(
            SnapProposal(
                proposal = recognised,
                pageIndex = current.pageIndex,
                colorArgb = current.colorArgb,
                opacity = current.opacity,
                width = current.width,
                rawPoints = simplified,
                rawKind = current.kind,
            ),
        )
        gesture = Gesture.Idle
    }

    // ------------------------------------------------------------------ shapes

    private fun publishShapeDraft(state: PdfWorkspaceState, current: Gesture.Shaping) {
        // Drawn through the live-stroke channel so there is one preview path.
        onLive(
            LiveStroke(
                pageIndex = current.pageIndex,
                pointerId = current.pointerId,
                points = outlineOf(state, current),
                colorArgb = state.tools.penColor,
                opacity = 1f,
                width = state.tools.penWidth,
            ),
        )
    }

    /** The shape being dragged, as a polyline, for the live preview only. */
    private fun outlineOf(state: PdfWorkspaceState, current: Gesture.Shaping): List<PdfPoint> {
        val box = PdfRect.between(current.start, current.current)
        return when (state.tools.shape.kind) {
            PdfAnnotationKind.LINE -> listOf(current.start, current.current)
            PdfAnnotationKind.RECTANGLE -> listOf(
                PdfPoint(box.left, box.top),
                PdfPoint(box.right, box.top),
                PdfPoint(box.right, box.bottom),
                PdfPoint(box.left, box.bottom),
                PdfPoint(box.left, box.top),
            )

            else -> ellipseOutline(box)
        }
    }

    private fun commitShape(state: PdfWorkspaceState, current: Gesture.Shaping) {
        val kind = state.tools.shape.kind
        val geometry = if (kind == PdfAnnotationKind.LINE) {
            listOf(current.start, current.current)
        } else {
            val box = PdfRect.between(current.start, current.current)
            listOf(PdfPoint(box.left, box.top), PdfPoint(box.right, box.bottom))
        }
        val span = current.start.distanceTo(current.current)
        // A tap with the shape tool is a mis-tap, not a zero-sized rectangle.
        if (span < MinObjectSizePoints) return
        viewModel.addAnnotation(
            pageIndex = current.pageIndex,
            kind = kind,
            geometry = geometry,
            colorArgb = state.tools.penColor,
            opacity = 1f,
            strokeWidth = state.tools.penWidth,
        )
    }

    // ------------------------------------------------------------------ helpers

    private fun centroid(pointers: Map<Long, Offset>): Offset {
        if (pointers.isEmpty()) return Offset.Zero
        var x = 0f
        var y = 0f
        for (point in pointers.values) {
            x += point.x
            y += point.y
        }
        return Offset(x / pointers.size, y / pointers.size)
    }

    private fun spread(pointers: Map<Long, Offset>): Float {
        if (pointers.size < 2) return 0f
        val list = pointers.values.toList()
        return (list[0] - list[1]).getDistance()
    }

    private companion object {
        /**
         * How far apart stroke samples are kept, in page points.
         *
         * A digitiser reports far more often than a stroke needs. Dropping
         * samples closer than a quarter point costs nothing visible — it is
         * under a tenth of the thinnest pen's width — and keeps a page of dense
         * handwriting to a sensible number of rows.
         */
        const val MinSampleSpacingPoints = 0.25f

        /** Douglas–Peucker tolerance applied once, when the stroke is finished. */
        const val SimplifyTolerancePoints = 0.35f

        /** Fingertip-sized, in pixels, converted to page points at the current zoom. */
        const val RulerSnapBandPx = 40f
        const val RulerHandlePx = 44f
        const val SelectTolerancePx = 14f

        /** The smallest a placed object may be dragged, in page points. */
        const val MinObjectSizePoints = 8f

        const val DoubleTapWindowMillis = 280L
        const val DoubleTapSlopPx = 40f
    }
}

/** An ellipse as a polyline, for a live preview. */
private fun ellipseOutline(box: PdfRect, steps: Int = 48): List<PdfPoint> {
    val a = box.width / 2f
    val b = box.height / 2f
    return (0..steps).map { step ->
        val angle = (2.0 * Math.PI * step / steps).toFloat()
        PdfPoint(
            x = box.centerX + a * kotlin.math.cos(angle),
            y = box.centerY + b * kotlin.math.sin(angle),
        )
    }
}

/**
 * Android's tool type, named in Orbit's own terms.
 *
 * `PointerType` is Compose's surfacing of `MotionEvent.getToolType`, so this is
 * the standard information every device provides — not a guess from pressure.
 */
internal fun PointerType.toPdfPointerKind(): PdfPointerKind = when (this) {
    PointerType.Stylus -> PdfPointerKind.Stylus
    PointerType.Eraser -> PdfPointerKind.Eraser
    PointerType.Mouse -> PdfPointerKind.Mouse
    PointerType.Touch -> PdfPointerKind.Finger
    else -> PdfPointerKind.Unknown
}

internal fun Offset.toPdfPoint(): PdfPoint = PdfPoint(x, y)
