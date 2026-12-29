package com.squid.orbit.feature.notes.ui.pdf

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import com.squid.orbit.feature.notes.ui.share.NotesShareHost
import com.squid.orbit.feature.notes.ui.share.NotesShareSelection
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.NotesGraph
import com.squid.orbit.feature.notes.data.NotesMediaStore
import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import com.squid.orbit.feature.notes.domain.PdfEdit
import com.squid.orbit.feature.notes.domain.PdfGeometry
import com.squid.orbit.feature.notes.domain.PdfHoldToSnap
import com.squid.orbit.feature.notes.domain.PdfInput
import com.squid.orbit.feature.notes.domain.PdfLasso
import com.squid.orbit.feature.notes.domain.PdfPoint
import com.squid.orbit.feature.notes.domain.PdfPointerKind
import com.squid.orbit.feature.notes.domain.PdfPointerSample
import com.squid.orbit.feature.notes.domain.PdfRect
import com.squid.orbit.feature.notes.domain.PdfRenderPolicy
import com.squid.orbit.feature.notes.domain.PdfRuler
import com.squid.orbit.feature.notes.domain.PdfRulerZone
import com.squid.orbit.feature.notes.domain.PdfShapeAssist
import com.squid.orbit.feature.notes.domain.PdfShapeProposal
import com.squid.orbit.feature.notes.domain.PdfStylusButton
import com.squid.orbit.feature.notes.domain.PdfTool
import com.squid.orbit.feature.notes.domain.PdfToolDefaults
import com.squid.orbit.feature.notes.domain.PdfTwoFingerTap
import com.squid.orbit.feature.notes.domain.PdfViewport
import com.squid.orbit.feature.notes.domain.onPage
import com.squid.orbit.feature.notes.domain.points
import com.squid.orbit.feature.notes.domain.rect
import com.squid.orbit.feature.notes.ui.components.NotesEmptyState
import com.squid.orbit.feature.notes.ui.components.NotesIconButton
import com.squid.orbit.feature.notes.ui.media.rememberLocalImage
import androidx.compose.material.icons.rounded.ErrorOutline
import kotlinx.coroutines.delay

/**
 * Reading and annotating a PDF, inside Orbit.
 *
 * ## Nothing here opens another app
 *
 * There is no `ACTION_VIEW`, no chooser, no external viewer. The document is
 * rendered by the platform renderer into this screen's own canvas, and the user
 * stays in Orbit — which is the whole point of the feature, and is enforced by
 * `pdfcheck.py` rather than by this comment.
 *
 * ## The layout is one editor, adapted
 *
 * Phone and tablet share every piece of this file. What changes is where the
 * toolbar sits and how much of it is visible at once, which `PdfToolbar` decides
 * from the available width. Two separate editors would have been two sets of
 * gesture bugs.
 */
@Composable
fun PdfWorkspaceScreen(
    attachmentId: Long,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val context = LocalContext.current
    val viewModel: PdfWorkspaceViewModel = viewModel(
        factory = PdfWorkspaceViewModel.Factory(NotesGraph.repository(context), context),
    )
    val state by viewModel.state.collectAsState()

    LaunchedEffect(attachmentId) { viewModel.open(attachmentId) }

    var sharing by remember { mutableStateOf<NotesShareSelection?>(null) }
    NotesShareHost(sharing) { sharing = null }

    val failure = state.failure

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundBottom),
    ) {
        PdfWorkspaceHeader(
            title = state.displayName,
            subtitle = state.pageLabel,
            onShare = if (state.isReady) ({
                sharing = NotesShareSelection("Share PDF", files = viewModel.shareOptions())
            }) else null,
            onBack = onBack,
        )

        Box(modifier = Modifier.weight(1f)) {
            when {
                state.loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.notes)
                }

                failure != null -> NotesEmptyState(
                    icon = Icons.Rounded.ErrorOutline,
                    title = "Can't open this PDF",
                    message = failure.message,
                    modifier = Modifier.align(Alignment.Center),
                )

                else -> PdfDocumentSurface(
                    state = state,
                    viewModel = viewModel,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (state.isReady) {
            PdfToolbar(
                state = state,
                viewModel = viewModel,
            )
        }
    }

    val notice = state.notice
    if (notice != null) {
        LaunchedEffect(notice) {
            delay(4_000L)
            viewModel.dismissNotice()
        }
    }
}

/** Title, page counter, and the way out. */
@Composable
private fun PdfWorkspaceHeader(
    title: String,
    subtitle: String,
    onShare: (() -> Unit)?,
    onBack: () -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NotesIconButton(
            icon = Icons.Rounded.Close,
            contentDescription = "Close document",
            onClick = onBack,
            size = 36,
            background = colors.surfaceElevated,
        )
        Spacer(Modifier.width(12.dp))
        if (onShare != null) {
            NotesIconButton(
                icon = Icons.Rounded.Share,
                contentDescription = "Share PDF",
                onClick = onShare,
                size = 48,
                background = if (colors.isDark) colors.notes else com.squid.orbit.feature.notes.ui.components.NotesLightAccent,
                tint = Color(0xFF111111),
            )
            Spacer(Modifier.width(8.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }
        }
    }
}

/**
 * The document, the ink on it, and every gesture that puts ink there.
 *
 * ## One pointer loop, not a stack of detectors
 *
 * Compose offers `detectTransformGestures`, `detectDragGestures` and
 * `detectTapGestures`, and none of them can be used here. They do not report
 * which *kind* of pointer is touching the screen, which is the first question
 * this screen has to answer — a stylus draws and a finger scrolls, and that
 * decision has to be made on the down event before anything else happens.
 * Stacking several of them also means two detectors racing to consume the same
 * change, which is how a stroke turns into a scroll half-way through.
 *
 * So there is one loop over raw pointer events and one explicit state machine.
 * The states are mutually exclusive by construction, which is what makes
 * "drawing a stroke can never be interrupted by a palm landing" true rather
 * than hopeful.
 *
 * ## What each kind of pointer does
 *
 * Decided by `PdfInput.canDraw`, which reads the pointer's tool type and the
 * "Draw with finger" setting and nothing else — never pressure. With the
 * setting off, a finger pans and pinches and a stylus draws, and the two cannot
 * be confused because the system tells us which is which.
 */
@Composable
private fun PdfDocumentSurface(
    state: PdfWorkspaceState,
    viewModel: PdfWorkspaceViewModel,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    val context = LocalContext.current
    val configuration = LocalConfiguration.current

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var viewport by remember(state.pages, canvasSize) {
        mutableStateOf(
            PdfViewport(
                pages = state.pages,
                viewportWidthPx = canvasSize.width.toFloat(),
                viewportHeightPx = canvasSize.height.toFloat(),
                zoom = state.initialZoom,
            ).scrolledToPage(state.initialPage).clamped(),
        )
    }

    // The stroke being drawn right now. Not an annotation until the pen lifts.
    var live by remember { mutableStateOf<LiveStroke?>(null) }
    var proposal by remember { mutableStateOf<SnapProposal?>(null) }
    // The loop while it is being drawn. Lives here rather than in the view model
    // because it is a gesture in progress, not a mark: nothing persists it, and
    // a configuration change should forget it rather than restore half a lasso.
    var lasso by remember { mutableStateOf<LiveLasso?>(null) }
    var editing by remember { mutableStateOf<TextTarget?>(null) }

    /*
     * Current values for the gesture loop, without restarting it.
     *
     * `pointerInput` relaunches its block whenever a key changes, which would
     * abandon a gesture in progress — so the keys are fixed and everything the
     * loop needs to read is reached through a `rememberUpdatedState`. Switching
     * tools mid-stroke is not a thing that can happen, but a recomposition from
     * an unrelated state change is, and it must not drop the stroke.
     */
    val currentViewport by rememberUpdatedState(viewport)
    val currentState by rememberUpdatedState(state)

    // Images placed on pages, decoded once each.
    val imagePaths = remember(state.annotations) {
        state.annotations.mapNotNull { it.imagePath }.distinct()
    }
    val images = rememberPlacedImages(imagePaths)

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            val page = viewport.dominantPage()
            viewModel.insertImage(uri, page, state.pageSize(page))
        }
    }

    // Keep the renderer supplied with the pages in view, and drop the rest.
    LaunchedEffect(viewport.zoom, viewport.offsetY, canvasSize, state.pages) {
        if (canvasSize.width <= 0 || state.pages.isEmpty()) return@LaunchedEffect
        val visible = viewport.visiblePages(PdfRenderPolicy.Overscan)
        for (index in visible) {
            viewModel.requestPage(index, viewport.viewportWidthPx, viewport.zoom)
        }
        viewModel.trimPages(visible)
    }

    // Where the user was, remembered when they leave.
    DisposableEffect(Unit) {
        onDispose { viewModel.rememberPosition(currentViewport) }
    }

    // A rotation keeps the page rather than the pixel offset.
    LaunchedEffect(configuration.orientation) {
        viewport = viewport.resized(viewport.viewportWidthPx, viewport.viewportHeightPx)
    }

    Box(
        modifier = modifier
            .background(colors.backgroundBottom)
            .onSizeChanged { canvasSize = it },
    ) {
        if (canvasSize.width > 0) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        val tracker = PdfGestureTracker(
                            viewportOf = { currentViewport },
                            setViewport = { viewport = it },
                            stateOf = { currentState },
                            viewModel = viewModel,
                            onLive = { live = it },
                            onProposal = { proposal = it },
                            onLasso = { lasso = it },
                            onEditText = { editing = it },
                        )
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                // Barrel buttons first: pressing one switches to
                                // the eraser, and the samples in this same event
                                // should already be erasing rather than inking.
                                tracker.onButtons(event.buttons, event.changes)
                                tracker.onEvent(event.changes)
                                // The canvas owns every gesture on it; nothing
                                // behind it should also react.
                                event.changes.forEach { it.consume() }
                            }
                        }
                    },
            ) {
                val visible = viewport.visiblePages(PdfRenderPolicy.Overscan)

                for (index in visible) {
                    val page = state.pageSize(index)
                    val topLeft = viewport.offsetOf(index, PdfPoint(0f, 0f))
                    val size = Size(viewport.pageWidthPx(index), viewport.pageHeightPx(index))
                    if (size.width <= 0f || size.height <= 0f) continue

                    // The page. White underneath, so a page that has not
                    // finished rendering is paper rather than a hole.
                    drawRect(color = Color.White, topLeft = topLeft, size = size)
                    val bitmap = viewModel.rendered[index]?.bitmap
                    if (bitmap != null) {
                        drawImage(
                            image = bitmap.asImageBitmap(),
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(bitmap.width, bitmap.height),
                            dstOffset = IntOffset(topLeft.x.toInt(), topLeft.y.toInt()),
                            dstSize = IntSize(
                                size.width.toInt().coerceAtLeast(1),
                                size.height.toInt().coerceAtLeast(1),
                            ),
                        )
                    }

                    // The marks on it, in z-order. Page-scoped by the model, so
                    // page 3's ink cannot appear on page 2.
                    for (annotation in state.annotations.onPage(index)) {
                        drawAnnotation(
                            annotation = annotation,
                            viewport = viewport,
                            images = { path -> images[path] },
                            hairline = colors.hairline,
                        )
                    }

                    if (index == viewport.dominantPage()) {
                        state.tools.ruler?.let { ruler ->
                            drawRuler(
                                ruler = ruler,
                                viewport = viewport,
                                pageIndex = index,
                                body = colors.notes.copy(alpha = 0.18f),
                                edge = colors.notes,
                            )
                        }
                    }
                }

                // The stroke in progress, drawn straight from the live points
                // so it keeps up with the pen.
                live?.let { stroke ->
                    if (stroke.points.size >= 2) {
                        drawPath(
                            path = strokePath(stroke.points, viewport, stroke.pageIndex),
                            color = Color(stroke.colorArgb).copy(alpha = stroke.opacity),
                            style = Stroke(
                                width = stroke.width * viewport.pageScale(stroke.pageIndex),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }

                // A snapped shape, offered rather than applied.
                proposal?.let { offered ->
                    drawProposal(offered, viewport, colors.notes)
                }

                // The loop being drawn, then the box round what it caught.
                lasso?.let { live ->
                    drawLasso(live.lasso, viewport, live.pageIndex, colors.notes)
                }
                val bounds = state.selectionBounds
                val page = state.selectionPage
                if (bounds != null && page != null) {
                    drawSelection(
                        bounds = bounds,
                        viewport = viewport,
                        pageIndex = page,
                        accent = colors.notes,
                        handleFill = colors.surfaceRaised,
                    )
                }
            }
        }

        proposal?.let { offered ->
            PdfShapeProposalBar(
                proposal = offered.proposal,
                onKeep = {
                    viewModel.addAnnotation(
                        pageIndex = offered.pageIndex,
                        kind = offered.proposal.kind,
                        geometry = offered.proposal.geometry,
                        colorArgb = offered.colorArgb,
                        opacity = offered.opacity,
                        strokeWidth = offered.width,
                    )
                    proposal = null
                },
                onDismiss = {
                    // Declined means "keep what I drew", not "throw it away".
                    viewModel.addAnnotation(
                        pageIndex = offered.pageIndex,
                        kind = offered.rawKind,
                        geometry = offered.rawPoints,
                        colorArgb = offered.colorArgb,
                        opacity = offered.opacity,
                        strokeWidth = offered.width,
                    )
                    proposal = null
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        PdfPageIndicator(
            viewport = viewport,
            modifier = Modifier.align(Alignment.TopEnd),
        )

        state.notice?.let { message ->
            PdfNotice(message = message, modifier = Modifier.align(Alignment.TopCenter))
        }
    }

    // Text box editing, and image insertion, both live outside the canvas.
    editing?.let { target ->
        PdfTextEditorSheet(
            target = target,
            onDismiss = { editing = null },
            onSave = { text, size, color ->
                target.commit(viewModel, text, size, color)
                editing = null
            },
            onDelete = {
                target.existing?.let(viewModel::deleteAnnotation)
                editing = null
            },
        )
    }

    LaunchedEffect(state.tools.tool) {
        if (state.tools.tool == PdfTool.Image) {
            pickImage.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
            // A one-shot tool: picking is the whole action, so it hands control
            // back rather than staying armed and firing again on the next tap.
            viewModel.setTool(PdfTool.Pen)
        }
    }
}

/** The stroke currently under the pen. */
/**
 * The loop as it is being drawn, with the page it belongs to.
 *
 * The page travels with it because a lasso is started on one page and the
 * selection it will produce does not exist yet — so there is nothing else to ask
 * which page to draw it on, and guessing from the viewport would put the outline
 * on the wrong page at a page boundary.
 */
internal data class LiveLasso(val pageIndex: Int, val lasso: PdfLasso)

internal data class LiveStroke(
    val pageIndex: Int,
    val pointerId: Long,
    val points: List<PdfPoint>,
    val colorArgb: Int,
    val opacity: Float,
    val width: Float,
)

/**
 * A clean shape offered in place of a rough one.
 *
 * ## Nothing is stored until the user chooses
 *
 * The first version of this wrote the freehand stroke immediately and then
 * undid it if the shape was kept. That works and is worse: it puts a write and
 * an undo into the common path, and for one frame the document holds a mark the
 * user never asked for — which is visible if the proposal is offered while the
 * previous stroke is still being saved.
 *
 * So the raw points are held here instead, and exactly one of them is ever
 * stored: the snapped shape if the user keeps it, the freehand stroke if they
 * do not. Either way it is one insert and one undo step.
 */
internal data class SnapProposal(
    val proposal: PdfShapeProposal,
    val pageIndex: Int,
    val colorArgb: Int,
    val opacity: Float,
    val width: Float,
    /** What was actually drawn, stored if the proposal is declined. */
    val rawPoints: List<PdfPoint>,
    val rawKind: PdfAnnotationKind,
)

/** A text box being written, new or existing. */
internal data class TextTarget(
    val pageIndex: Int,
    val box: PdfRect,
    val existing: PdfAnnotation? = null,
    val initialText: String = "",
    val initialSize: Float = 12f,
    val initialColor: Int = PdfToolDefaults.DefaultPenColor,
) {
    fun commit(viewModel: PdfWorkspaceViewModel, text: String, size: Float, color: Int) {
        val trimmed = text.trim()
        val current = existing
        if (current != null) {
            if (trimmed.isEmpty()) {
                // Emptied is deleted. A text box with nothing in it is an
                // invisible object the user cannot find again to remove.
                viewModel.deleteAnnotation(current)
            } else {
                viewModel.editAnnotation(
                    current,
                    current.copy(text = trimmed, textSize = size, colorArgb = color),
                )
            }
            return
        }
        if (trimmed.isEmpty()) return
        viewModel.addAnnotation(
            pageIndex = pageIndex,
            kind = PdfAnnotationKind.TEXT,
            geometry = listOf(
                PdfPoint(box.left, box.top),
                PdfPoint(box.right, box.bottom),
            ),
            colorArgb = color,
            opacity = 1f,
            strokeWidth = 0f,
            text = trimmed,
            textSize = size,
        )
    }
}

/** `Page 4 of 12`, or nothing while the document is loading. */
private val PdfWorkspaceState.pageLabel: String
    get() = if (pageCount <= 0) "" else "$pageCount ${if (pageCount == 1) "page" else "pages"}"

/** Decodes the images placed on pages, once each, at a sensible size. */
@Composable
private fun rememberPlacedImages(paths: List<String>): Map<String, ImageBitmap> {
    val context = LocalContext.current
    val out = LinkedHashMap<String, ImageBitmap>(paths.size)
    for (path in paths) {
        val file = remember(path) { NotesMediaStore.resolve(context, path) }
        val image = rememberLocalImage(file, maxEdge = 1600)
        if (image != null) out[path] = image
    }
    return out
}
