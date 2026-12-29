package com.squid.orbit.feature.notes.ui.pdf

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.data.NotesMediaStore
import com.squid.orbit.feature.notes.data.NotesRepository
import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import com.squid.orbit.feature.notes.data.PdfDocState
import com.squid.orbit.feature.notes.data.PdfOpenResult
import com.squid.orbit.feature.notes.data.PdfPageSource
import com.squid.orbit.feature.notes.domain.PdfEdit
import com.squid.orbit.feature.notes.domain.PdfEraser
import com.squid.orbit.feature.notes.domain.PdfErasure
import com.squid.orbit.feature.notes.domain.PdfHistory
import com.squid.orbit.feature.notes.domain.PdfOpenFailure
import com.squid.orbit.feature.notes.domain.PdfPageSize
import com.squid.orbit.feature.notes.domain.PdfPoint
import com.squid.orbit.feature.notes.domain.PdfRect
import com.squid.orbit.feature.notes.domain.PdfRenderPolicy
import com.squid.orbit.feature.notes.domain.PdfRuler
import com.squid.orbit.feature.notes.domain.PdfSaveQueue
import com.squid.orbit.feature.notes.domain.PdfSelection
import com.squid.orbit.feature.notes.domain.PdfSettingsQueue
import com.squid.orbit.feature.notes.domain.PdfStylusAction
import com.squid.orbit.feature.notes.domain.PdfToolDefaults
import com.squid.orbit.feature.notes.domain.PdfToolState
import com.squid.orbit.feature.notes.domain.PdfTool
import com.squid.orbit.feature.notes.domain.PdfAnnotationCodec
import com.squid.orbit.feature.notes.domain.PdfViewport
import com.squid.orbit.feature.notes.domain.applyLoadedSettings
import com.squid.orbit.feature.notes.domain.toSettings
import com.squid.orbit.feature.notes.domain.toToolState
import com.squid.orbit.feature.notes.domain.nextZOrder
import com.squid.orbit.feature.notes.domain.rect
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One open PDF: its pages, its marks, and the undo stack for this visit.
 *
 * ## The annotations are read once, then owned here
 *
 * Every other screen in Orbit collects a Room `Flow` and renders whatever
 * arrives. This one does not, and the reason is specific to editing: a stroke
 * has to appear under the pen on the frame it is drawn, not on the frame the
 * database gets round to emitting. So the list is loaded once, held in memory,
 * and every edit is applied to it immediately and written through afterwards.
 *
 * That is safe because this is the only writer. Nothing else in the app creates
 * or removes a mark on a PDF, so there is no second source of truth to
 * reconcile with — and if there ever is, the honest fix is a merge here, not a
 * `Flow` that overwrites what the user is in the middle of drawing. The feed's
 * badge counts *do* come from a Flow, which is why drawing a stroke updates the
 * card behind this screen without this screen re-reading anything.
 *
 * ## The renderer is held open for as long as the document is
 *
 * Opening a PDF parses its cross-reference table and measures every page, so
 * re-opening it per page would be absurd. [source] stays open until
 * [onCleared], which the navigation graph calls when the document is left, and
 * the file descriptor goes with it.
 *
 * ## Page bitmaps live here and nowhere else
 *
 * [rendered] is bounded by `PdfRenderPolicy` and is memory only. No bitmap is
 * ever written to disk, which is what keeps the brief's two promises — the PDF
 * is not turned into stored screenshots, and no render cache can reach a backup
 * — true by construction rather than by an exclusion rule.
 */
class PdfWorkspaceViewModel(
    private val repo: NotesRepository,
    private val appContext: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(PdfWorkspaceState())
    val state: StateFlow<PdfWorkspaceState> = _state.asStateFlow()

    /**
     * Rendered pages, by index.
     *
     * A Compose snapshot map rather than part of [state], because a page
     * arriving should redraw that page and not re-emit a state object holding
     * every annotation in the document.
     */
    val rendered: SnapshotStateMap<Int, RenderedPage> = mutableStateMapOf()

    private var source: PdfPageSource? = null
    private var attachment: Attachment? = null
    private var attachmentId: Long = 0L

    private val renderJobs = mutableMapOf<Int, Job>()
    private var saveQueue = PdfSaveQueue()
    private var flushJob: Job? = null

    private var settingsQueue = PdfSettingsQueue()
    private var settingsFlushJob: Job? = null

    /**
     * Whether the user has changed a preference since this workspace opened.
     *
     * The guard against a late settings read landing on top of a change the user
     * has already made — the same failure as the Ask Orbit readiness bug, where
     * an answer that arrived late assigned over what the sheet had reached. Set
     * by [updateTools] only: arming a different tool or putting the ruler out is
     * not a change to a preference.
     */
    private var toolsEdited = false

    /** One rendered page and the width it was rendered at. */
    @Immutable
    data class RenderedPage(val bitmap: Bitmap, val widthPx: Int)

    // ------------------------------------------------------------------ open

    fun open(id: Long) {
        if (attachmentId == id && !_state.value.loading) return
        attachmentId = id
        toolsEdited = false
        viewModelScope.launch {
            _state.update { PdfWorkspaceState(loading = true) }

            // Read before the document, so the editor's first frame already has
            // the user's own pen rather than showing a default and then jumping.
            // `applyLoadedSettings` still guards it, because "before the
            // document" is not the same as "before the user can touch anything".
            val saved = runCatching { repo.pdfToolSettings() }.getOrNull()?.toToolState()
            _state.update {
                it.copy(tools = applyLoadedSettings(it.tools, saved, toolsEdited))
            }

            val row = repo.attachmentById(id)
            if (row == null || !row.isPdf) {
                _state.update { it.copy(loading = false, failure = PdfOpenFailure.Unreadable) }
                return@launch
            }
            attachment = row

            val file = NotesMediaStore.fileFor(appContext, row)
            if (file == null || !file.isFile) {
                // The row survived but the app's own copy did not. Honest about
                // which: this is not "the original was moved", because the
                // original stopped mattering at import.
                _state.update { it.copy(loading = false, failure = PdfOpenFailure.Unreadable) }
                return@launch
            }

            when (val opened = PdfPageSource.open(file)) {
                is PdfOpenResult.Failed ->
                    _state.update { it.copy(loading = false, failure = opened.failure) }

                is PdfOpenResult.Opened -> {
                    source = opened.source
                    val marks = repo.annotationsFor(id)
                    val saved = repo.docState(id)
                    _state.update {
                        PdfWorkspaceState(
                            loading = false,
                            displayName = row.displayName.ifBlank { "Document" },
                            pages = opened.source.pageSizes,
                            annotations = marks,
                            initialPage = saved?.lastPageIndex
                                ?.coerceIn(0, opened.source.pageCount - 1) ?: 0,
                            // Zoom is restored only within a band that makes
                            // sense on whatever screen this is now. Reopening a
                            // document at 6x on a different device is
                            // disorienting rather than helpful.
                            initialZoom = (saved?.lastZoom ?: 1f).coerceIn(1f, 2f),
                        )
                    }
                }
            }
        }
    }

    /**
     * Rendered pages are dropped, never recycled.
     *
     * `Bitmap.recycle` was the first instinct and it is the wrong one here. A
     * page can be replaced by a sharper render, or trimmed as it scrolls away,
     * at any moment — including while a frame that draws it is in flight. A
     * recycled bitmap handed to a canvas is an immediate crash, and it would be
     * the kind that happens on a fast scroll on someone else's device and never
     * on mine.
     *
     * Dropping the reference is also sufficient. Since API 26 a bitmap's pixel
     * memory is native memory owned by the Java object and freed when it is
     * collected, so there is nothing `recycle` buys on a minSdk-26 app except
     * the opportunity to free something still in use.
     */
    override fun onCleared() {
        // Leaving flushes. A debounce that Back can outrun is not a debounce.
        flushPending(detached = true)
        settingsFlushJob?.cancel()
        flushSettings(detached = true)
        renderJobs.values.forEach { it.cancel() }
        rendered.clear()
        source?.close()
        source = null
        super.onCleared()
    }

    // --------------------------------------------------------------- rendering

    /**
     * Asks for one page at a given width, if it is not already there.
     *
     * Re-renders when the requested width has grown past
     * [PdfRenderPolicy.MaxRenderScale]-worth of slack, so a pinch does not
     * queue a render per frame — the canvas scales what it has during the
     * gesture and asks for a sharper one when the zoom settles.
     */
    fun requestPage(index: Int, viewportWidthPx: Float, zoom: Float) {
        val document = source ?: return
        if (index !in 0 until document.pageCount) return

        val size = PdfRenderPolicy.renderSize(document.pageSize(index), viewportWidthPx, zoom)
        val existing = rendered[index]
        if (existing != null && existing.widthPx >= size.widthPx) return
        if (renderJobs[index]?.isActive == true) return

        renderJobs[index] = viewModelScope.launch {
            val bitmap = document.render(index, size.widthPx, size.heightPx)
            if (bitmap != null) rendered[index] = RenderedPage(bitmap, size.widthPx)
            renderJobs.remove(index)
        }
    }

    /** Drops pages that have scrolled far enough away to stop being worth keeping. */
    fun trimPages(visible: IntRange) {
        val document = source ?: return
        val keep = PdfRenderPolicy.pagesToKeep(visible, document.pageCount).toSet()
        val drop = rendered.keys.filter { it !in keep }
        for (index in drop) {
            renderJobs.remove(index)?.cancel()
            rendered.remove(index)
        }
    }

    // ------------------------------------------------------------------ tools

    fun setTool(tool: PdfTool) = _state.update {
        // Leaving Select drops the selection: an outline still showing round
        // marks that can no longer be dragged is a lie about what a tap will do.
        val keepSelection = tool == PdfTool.Select
        it.copy(
            tools = it.tools.copy(tool = tool),
            selection = if (keepSelection) it.selection else PdfSelection(),
        )
    }

    /**
     * Changes a preference: on screen now, in the database shortly.
     *
     * The write is never waited for. A pen that stalls mid-stroke because Room
     * is busy is a worse outcome than a preference that persists 400ms late.
     */
    fun updateTools(transform: (PdfToolState) -> PdfToolState) {
        toolsEdited = true
        var updated: PdfToolState? = null
        _state.update { current ->
            val next = transform(current.tools)
            updated = next
            current.copy(tools = next)
        }
        updated?.let { rememberSettings(it) }
    }

    /** Queues the editor's preferences, debounced. See [PdfSettingsQueue]. */
    private fun rememberSettings(tools: PdfToolState) {
        settingsQueue = settingsQueue.changed(tools, System.currentTimeMillis())
        settingsFlushJob?.cancel()
        settingsFlushJob = viewModelScope.launch {
            delay(PdfSettingsQueue.DebounceMillis)
            flushSettings()
        }
    }

    /**
     * Writes the queued preferences, if any.
     *
     * [detached] runs the write outside `viewModelScope`, for the same reason
     * [flushPending] does: a launch started in `onCleared` is cancelled before
     * it reaches the database.
     */
    private fun flushSettings(detached: Boolean = false) {
        val queued = settingsQueue.pending ?: return
        settingsQueue = settingsQueue.flushed()
        val settings = queued.toSettings()
        if (detached) {
            repo.saveDetached { savePdfToolSettings(settings) }
        } else {
            viewModelScope.launch { runCatching { repo.savePdfToolSettings(settings) } }
        }
    }

    /** Replaces what is picked up — a lasso's catch, a tap's one mark, or nothing. */
    fun select(selection: PdfSelection) = _state.update { it.copy(selection = selection) }

    fun selectOnly(id: Long?) =
        select(if (id == null) PdfSelection() else PdfSelection.of(setOf(id)))

    /**
     * Deletes everything selected, as one undoable step.
     *
     * The assets of an inserted image go with it, which `PdfEdit.Removed`
     * already arranges through the repository — this only has to name the rows.
     */
    fun deleteSelection() {
        val state = _state.value
        val doomed = state.selection.resolve(state.annotations)
        if (doomed.isEmpty()) return
        val edit = PdfEdit.of(doomed.map { PdfEdit.Removed(it) }) ?: return
        _state.update { it.copy(annotations = edit.apply(it.annotations), selection = PdfSelection()) }
        settle(edit)
    }

    /** Puts the ruler on the page being looked at, or takes it away. */
    fun toggleRuler(page: PdfPageSize) = _state.update {
        it.copy(
            tools = it.tools.copy(
                ruler = if (it.tools.ruler == null) PdfRuler.centredOn(page) else null,
            ),
        )
    }

    fun moveRuler(transform: (PdfRuler) -> PdfRuler) = _state.update {
        val ruler = it.tools.ruler ?: return@update it
        it.copy(tools = it.tools.copy(ruler = transform(ruler)))
    }

    /**
     * A stylus button pressed or released.
     *
     * Held actions set a flag rather than changing the tool, so letting go
     * returns to whatever was selected without this having to remember it.
     */
    fun stylusButton(action: PdfStylusAction, pressed: Boolean) {
        when (action) {
            PdfStylusAction.None -> Unit
            PdfStylusAction.Eraser ->
                _state.update { it.copy(tools = it.tools.copy(temporaryEraser = pressed)) }

            PdfStylusAction.Undo -> if (pressed) undo()
            PdfStylusAction.TogglePenHighlighter ->
                if (pressed) _state.update { it.copy(tools = it.tools.togglePenHighlighter()) }
        }
    }

    // ------------------------------------------------------------- annotations

    /**
     * Records one edit: in memory now, in the database next.
     *
     * The order is the point. The list is updated synchronously so the next
     * frame draws the result, and the write follows on a coroutine. Inserts
     * come back with their real ids and are swapped in, because an undo of an
     * insert has to be able to name the row it is removing.
     */
    fun commit(edit: PdfEdit) {
        _state.update {
            it.copy(
                annotations = edit.apply(it.annotations),
                history = it.history.record(edit),
            )
        }
        viewModelScope.launch {
            val stored = repo.applyEdit(edit)
            if (stored.isNotEmpty()) adoptIds(edit.inserted, stored)
        }
    }

    /**
     * Replaces the temporary ids of just-inserted marks with their stored ones.
     *
     * A mark is drawn with `id = 0` so it can be shown before Room has been
     * asked. That is fine for one frame and not fine for the undo stack, which
     * addresses rows by id — so as soon as the insert returns, both the list and
     * the history are rewritten to use the real ones.
     */
    private fun adoptIds(temporary: List<PdfAnnotation>, stored: List<PdfAnnotation>) {
        if (temporary.size != stored.size) return
        _state.update { current ->
            var annotations = current.annotations
            var history = current.history
            temporary.forEachIndexed { index, temp ->
                val real = stored[index]
                if (temp.id == real.id) return@forEachIndexed
                annotations = annotations.map { if (it === temp || it == temp) real else it }
                history = PdfHistory(
                    past = history.past.map { it.withIdSwapped(temp, real) },
                    future = history.future.map { it.withIdSwapped(temp, real) },
                )
            }
            current.copy(annotations = annotations, history = history)
        }
    }

    /**
     * Applies an edit to what is on screen, and nothing else.
     *
     * What an eraser drag needs. A swipe across a page produces an erasure per
     * sample, and all three of the obvious approaches are wrong:
     *
     * - persisting each one means dozens of writes for one gesture;
     * - recording each one in history means dozens of undos to take it back;
     * - waiting until release means the ink does not disappear under the eraser,
     *   which makes it impossible to aim.
     *
     * So the drag previews here — in memory, immediately, so the page responds —
     * and [settle] persists and records the whole swipe once, on release.
     */
    fun applyPreview(edit: PdfEdit) {
        _state.update { it.copy(annotations = edit.apply(it.annotations)) }
    }

    /**
     * Persists and records an edit that has already been previewed.
     *
     * Deliberately does **not** apply it: the state already holds the result,
     * and applying a second time would, for an erasure that split a stroke, add
     * the pieces twice.
     */
    fun settle(edit: PdfEdit) {
        _state.update { it.copy(history = it.history.record(edit)) }
        viewModelScope.launch {
            val stored = repo.applyEdit(edit)
            if (stored.isNotEmpty()) adoptIds(edit.inserted, stored)
        }
    }

    fun undo() {
        val (edit, history) = _state.value.history.undo() ?: return
        _state.update {
            it.copy(
                annotations = edit.apply(it.annotations),
                history = history,
                selection = PdfSelection(),
            )
        }
        viewModelScope.launch {
            val stored = repo.applyEdit(edit)
            if (stored.isNotEmpty()) adoptIds(edit.inserted, stored)
        }
    }

    fun redo() {
        val (edit, history) = _state.value.history.redo() ?: return
        _state.update {
            it.copy(
                annotations = edit.apply(it.annotations),
                history = history,
                selection = PdfSelection(),
            )
        }
        viewModelScope.launch {
            val stored = repo.applyEdit(edit)
            if (stored.isNotEmpty()) adoptIds(edit.inserted, stored)
        }
    }

    /** A finished mark, placed on a page. */
    fun addAnnotation(
        pageIndex: Int,
        kind: PdfAnnotationKind,
        geometry: List<PdfPoint>,
        colorArgb: Int,
        opacity: Float,
        strokeWidth: Float,
        text: String? = null,
        textSize: Float = 0f,
        imagePath: String? = null,
    ) {
        if (geometry.isEmpty()) return
        val now = System.currentTimeMillis()
        val annotation = PdfAnnotation(
            attachmentId = attachmentId,
            pageIndex = pageIndex,
            kind = kind,
            geometry = PdfAnnotationCodec.encode(geometry),
            colorArgb = colorArgb,
            opacity = opacity,
            strokeWidth = strokeWidth,
            text = text,
            textSize = textSize,
            imagePath = imagePath,
            zOrder = _state.value.annotations.nextZOrder(pageIndex),
            createdAt = now,
            updatedAt = now,
        )
        commit(PdfEdit.Added(annotation))
    }

    /**
     * One eraser pass at one point.
     *
     * Returns the edit so a drag can be accumulated into a single undo step
     * rather than one per sample — an eraser swipe is one gesture, and taking it
     * back should be one undo.
     */
    fun eraseAt(pageIndex: Int, at: PdfPoint, radiusPoints: Float): PdfEdit? {
        val current = _state.value
        val passes = PdfEraser.pass(
            current.annotations,
            pageIndex,
            at,
            radiusPoints,
            current.tools.eraserMode,
        )
        if (passes.isEmpty()) return null

        val edits = mutableListOf<PdfEdit>()
        for ((annotation, erasure) in passes) {
            when (erasure) {
                PdfErasure.Unaffected -> Unit
                PdfErasure.Removed -> edits += PdfEdit.Removed(annotation)
                is PdfErasure.Split -> {
                    edits += PdfEdit.Removed(annotation)
                    erasure.pieces.forEachIndexed { offset, piece ->
                        edits += PdfEdit.Added(
                            annotation.copy(
                                id = 0,
                                geometry = PdfAnnotationCodec.encode(piece),
                                zOrder = annotation.zOrder + offset,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }
        }
        return PdfEdit.of(edits)
    }

    /** Text or style changed on an existing mark. */
    fun editAnnotation(before: PdfAnnotation, after: PdfAnnotation) {
        if (before == after) return
        commit(PdfEdit.Replaced(before, after.copy(updatedAt = System.currentTimeMillis())))
    }

    fun deleteAnnotation(annotation: PdfAnnotation) {
        commit(PdfEdit.Removed(annotation))
    }

    // ------------------------------------------------------------ inserted art

    /**
     * Copies a picked image in and places it on a page.
     *
     * Sized to a third of the page width at the image's own aspect ratio, which
     * is big enough to see and small enough to be obviously a thing to be moved.
     * Square is the fallback when the dimensions could not be read.
     */
    fun insertImage(uri: Uri, pageIndex: Int, page: PdfPageSize) {
        viewModelScope.launch {
            when (val result = NotesMediaStore.importPdfAsset(appContext, uri)) {
                is NotesMediaStore.PdfAssetResult.Failure ->
                    _state.update { it.copy(notice = result.message) }

                is NotesMediaStore.PdfAssetResult.Success -> {
                    val width = page.widthPoints / 3f
                    val aspect = if (result.width > 0 && result.height > 0) {
                        result.height.toFloat() / result.width.toFloat()
                    } else {
                        1f
                    }
                    val height = (width * aspect).coerceAtMost(page.heightPoints / 2f)
                    val box = PdfRect(
                        left = (page.widthPoints - width) / 2f,
                        top = (page.heightPoints - height) / 2f,
                        right = (page.widthPoints + width) / 2f,
                        bottom = (page.heightPoints + height) / 2f,
                    )
                    addAnnotation(
                        pageIndex = pageIndex,
                        kind = PdfAnnotationKind.IMAGE,
                        geometry = listOf(
                            PdfPoint(box.left, box.top),
                            PdfPoint(box.right, box.bottom),
                        ),
                        colorArgb = PdfToolDefaults.DefaultPenColor,
                        opacity = 1f,
                        strokeWidth = 0f,
                        imagePath = result.relativePath,
                    )
                }
            }
        }
    }

    internal fun shareOptions(): List<com.squid.orbit.feature.notes.ui.share.NotesExport> {
        val row = attachment ?: return emptyList()
        val sourceFile = NotesMediaStore.fileFor(appContext, row) ?: return emptyList()
        val snapshot = state.value
        val original = com.squid.orbit.feature.notes.ui.share.originalExport(row, sourceFile).copy(label = "Original PDF")
        val base = original.name.substringBeforeLast('.')
        val annotated = com.squid.orbit.feature.notes.ui.share.NotesExport(
            "$base - annotated.pdf", "application/pdf", label = "PDF with annotations",
        ) { output ->
            writeAnnotatedPdf(appContext, sourceFile, output, snapshot.pages, snapshot.annotations)
        }
        return listOf(original, annotated)
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    // ----------------------------------------------------------------- saving

    private fun scheduleFlush() {
        if (flushJob?.isActive == true) return
        flushJob = viewModelScope.launch {
            delay(PdfSaveQueue.DebounceMillis)
            flushPending()
        }
    }

    /**
     * Writes the coalesced in-place changes.
     *
     * [detached] means "use a scope that outlives this screen", which is what
     * leaving needs: a `viewModelScope` launch started in [onCleared] is
     * cancelled before it runs, so a flush triggered by Back would write
     * nothing — which is exactly the work this is here to protect.
     */
    private fun flushPending(detached: Boolean = false) {
        val queue = saveQueue
        if (queue.isEmpty) return
        saveQueue = queue.flushed()
        val dirty = _state.value.annotations.filter { it.id in queue.dirty }
        if (dirty.isEmpty()) return
        if (detached) {
            repo.saveDetached { updateAnnotations(dirty) }
        } else {
            viewModelScope.launch { repo.updateAnnotations(dirty) }
        }
    }

    /** Remembers the page and zoom for next time. */
    fun rememberPosition(viewport: PdfViewport) {
        if (attachmentId == 0L || viewport.isEmpty) return
        repo.saveDetached {
            saveDocState(
                PdfDocState(
                    attachmentId = attachmentId,
                    lastPageIndex = viewport.dominantPage(),
                    lastZoom = viewport.zoom,
                ),
            )
        }
    }

    class Factory(
        private val repo: NotesRepository,
        private val context: Context,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            PdfWorkspaceViewModel(repo, context.applicationContext) as T
    }
}

/** Everything the workspace needs to draw itself. */
@Immutable
data class PdfWorkspaceState(
    val loading: Boolean = true,
    /** Set when the document could not be opened. Nothing else is usable then. */
    val failure: PdfOpenFailure? = null,
    val displayName: String = "",
    val pages: List<PdfPageSize> = emptyList(),
    val annotations: List<PdfAnnotation> = emptyList(),
    val tools: PdfToolState = PdfToolState(),
    val history: PdfHistory = PdfHistory(),
    /** What the Select tool is holding: no marks, one, or many. */
    val selection: PdfSelection = PdfSelection(),
    val initialPage: Int = 0,
    val initialZoom: Float = 1f,
    /** A one-off message: an image that would not copy, and the like. */
    val notice: String? = null,
) {
    val pageCount: Int get() = pages.size
    val isReady: Boolean get() = !loading && failure == null && pages.isNotEmpty()
    /** The marks currently picked up, in the order they are drawn. */
    val selected: List<PdfAnnotation> get() = selection.resolve(annotations)

    /** The box drawn round the selection, or null when nothing is held. */
    val selectionBounds: PdfRect? get() = selection.bounds(annotations)

    /** Which page the selection sits on. Null when it is empty. */
    val selectionPage: Int? get() = selected.firstOrNull()?.pageIndex

    fun pageSize(index: Int): PdfPageSize = pages.getOrNull(index) ?: PdfPageSize.Fallback
}

/**
 * The same edit with one annotation's placeholder id replaced by its real one.
 *
 * Needed because a mark is put on screen before Room has given it an id, and
 * the undo stack built in that instant refers to the placeholder. Without this,
 * undoing a freshly drawn stroke would try to delete row 0.
 */
private fun PdfEdit.withIdSwapped(from: PdfAnnotation, to: PdfAnnotation): PdfEdit = when (this) {
    is PdfEdit.Added -> if (annotation == from) PdfEdit.Added(to) else this
    is PdfEdit.Removed -> if (annotation == from) PdfEdit.Removed(to) else this
    is PdfEdit.Replaced -> this
    is PdfEdit.Batch -> PdfEdit.Batch(edits.map { it.withIdSwapped(from, to) })
}

/** The box a placed mark occupies, for the selection handles. */
internal fun PdfAnnotation.placedRect(): PdfRect? = rect

