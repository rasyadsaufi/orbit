package com.squid.orbit.feature.notes.data

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.squid.orbit.feature.notes.domain.PdfOpenFailure
import com.squid.orbit.feature.notes.domain.PdfPageSize
import com.squid.orbit.feature.notes.domain.PdfLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException

/**
 * Reading a PDF, using the renderer Android already has.
 *
 * ## Why `android.graphics.pdf.PdfRenderer` and not a library
 *
 * It is in the platform, from API 21, so it adds **no dependency at all** — no
 * new artifact, no version to pin, no change to AGP, Gradle, Kotlin or the NDK,
 * and nothing extra in the APK. It works with no network. It renders a page to a
 * bitmap at any size, which is exactly the one operation this feature needs,
 * and it does it with the same engine the rest of the system uses, so a document
 * looks here as it looks in the system's own print preview.
 *
 * `androidx.pdf:pdf-viewer` was the alternative and was rejected. It is a far
 * larger surface than is wanted — it brings its own fragment, its own gestures,
 * its own toolbar and its own selection UI, none of which could be used, since
 * the annotation layer has to own the gestures. It would also have meant a
 * dependency bump and, at the time of writing, a library still moving under its
 * own alpha. Orbit's toolchain is pinned deliberately, and a feature that can be
 * built on the platform is not a reason to move it.
 *
 * The one thing the platform renderer cannot do is open an encrypted PDF, and
 * that is reported rather than worked around — see [PdfOpenFailure.PasswordProtected].
 *
 * ## The file is opened read-only, by the operating system
 *
 * [ParcelFileDescriptor.MODE_READ_ONLY]. Not "we are careful not to write to
 * it" — the descriptor handed to the renderer cannot be written through, so the
 * promise that the imported document is immutable is enforced a layer below
 * this code rather than by its good behaviour. A bug here cannot corrupt the
 * user's document.
 *
 * ## One page at a time, under a lock
 *
 * `PdfRenderer` allows exactly one open page per document and is not safe to
 * use from two threads. Both constraints are met by the [mutex]: every operation
 * that touches the renderer takes it, opens a page, uses it and closes it before
 * releasing. That makes concurrent render requests — which is what fast
 * scrolling produces — queue rather than crash.
 */
class PdfPageSource private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    /**
     * Every page's size, measured when the document was opened.
     *
     * Measured eagerly, and that is a considered choice. The layout needs the
     * full height of the document to exist before anything can be scrolled, and
     * a layout built on the assumption that every page matches page one jumps
     * under the user's finger each time a different-sized page is discovered.
     *
     * The cost is one page open per page, which reads a page dictionary rather
     * than rasterising anything: well under a millisecond each, so a 300-page
     * document measures in a fraction of a second on a background thread. It is
     * bounded by [PdfLimits.MaxPages].
     */
    val pageSizes: List<PdfPageSize>,
) : Closeable {

    private val mutex = Mutex()

    @Volatile
    private var closed = false

    val pageCount: Int get() = pageSizes.size

    fun pageSize(index: Int): PdfPageSize =
        pageSizes.getOrNull(index) ?: PdfPageSize.Fallback

    /**
     * One page, rasterised to the size asked for.
     *
     * The bitmap is filled white before rendering. `PdfRenderer` draws only what
     * the page's content covers and leaves everything else as it found it, so an
     * un-filled bitmap shows through as transparent — which composites to black
     * against Orbit's dark chrome and makes a perfectly ordinary document look
     * like a fault. White is also the honest answer: a PDF page's implicit
     * background is white, and the brief asks for the page to keep its own
     * appearance rather than be themed.
     *
     * Null on any failure, including a bitmap allocation that could not be
     * satisfied. The caller draws a placeholder — a page that will not render is
     * not a reason to lose the document or the annotations on it, which remain
     * perfectly valid page-space geometry whether or not the page beneath them
     * can be drawn.
     */
    suspend fun render(index: Int, widthPx: Int, heightPx: Int): Bitmap? {
        if (closed || index !in 0 until pageCount) return null
        if (widthPx <= 0 || heightPx <= 0) return null

        return withContext(Dispatchers.IO) {
            mutex.withLock {
                if (closed) return@withLock null
                var bitmap: Bitmap? = null
                try {
                    bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    renderer.openPage(index).use { page ->
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                    bitmap
                } catch (error: OutOfMemoryError) {
                    // A render that cannot be afforded is a softer page, not a
                    // dead app. `PdfRenderPolicy` caps the size precisely so
                    // this is unreachable in practice.
                    bitmap?.recycle()
                    null
                } catch (error: Exception) {
                    bitmap?.recycle()
                    null
                }
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
    }

    companion object {

        /** `%PDF-` — the five bytes every PDF starts with. */
        private val PdfMagic = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D)

        /**
         * Opens a PDF, or says why not.
         *
         * ## Telling "not a PDF" from "a damaged PDF"
         *
         * `PdfRenderer` raises the same `IOException` for both, which would
         * leave the user with one message covering two quite different
         * situations — one means "pick a different file", the other means "this
         * file is broken". So the header is checked first: five bytes read from
         * the front of the file. A file with no `%PDF-` on it is not a PDF
         * whatever its name says; a file that has one and still will not open is
         * damaged.
         */
        suspend fun open(file: File): PdfOpenResult = withContext(Dispatchers.IO) {
            if (!file.isFile) return@withContext PdfOpenResult.Failed(PdfOpenFailure.Unreadable)
            if (file.length() == 0L) return@withContext PdfOpenResult.Failed(PdfOpenFailure.NotAPdf)
            if (!hasPdfHeader(file)) return@withContext PdfOpenResult.Failed(PdfOpenFailure.NotAPdf)

            var descriptor: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            try {
                descriptor = ParcelFileDescriptor.open(
                    file,
                    ParcelFileDescriptor.MODE_READ_ONLY,
                )
                renderer = PdfRenderer(descriptor)

                val count = renderer.pageCount
                if (count <= 0) {
                    renderer.close()
                    descriptor.close()
                    return@withContext PdfOpenResult.Failed(PdfOpenFailure.NoPages)
                }
                if (count > PdfLimits.MaxPages) {
                    renderer.close()
                    descriptor.close()
                    return@withContext PdfOpenResult.Failed(PdfOpenFailure.Corrupt)
                }

                val sizes = ArrayList<PdfPageSize>(count)
                for (index in 0 until count) {
                    sizes += runCatching {
                        renderer.openPage(index).use { page ->
                            PdfPageSize(page.width.toFloat(), page.height.toFloat())
                        }
                    }.getOrDefault(PdfPageSize.Fallback)
                }

                PdfOpenResult.Opened(PdfPageSource(descriptor, renderer, sizes))
            } catch (security: SecurityException) {
                // What the platform renderer raises for an encrypted document.
                runCatching { renderer?.close() }
                runCatching { descriptor?.close() }
                PdfOpenResult.Failed(PdfOpenFailure.PasswordProtected)
            } catch (io: IOException) {
                runCatching { renderer?.close() }
                runCatching { descriptor?.close() }
                // The header was there, so it meant to be a PDF.
                PdfOpenResult.Failed(PdfOpenFailure.Corrupt)
            } catch (error: Exception) {
                runCatching { renderer?.close() }
                runCatching { descriptor?.close() }
                PdfOpenResult.Failed(PdfOpenFailure.Unreadable)
            }
        }

        /**
         * How many pages a file has, for the import probe.
         *
         * Opens and closes, which costs the page measurement above. Called once
         * per import, never from the feed — which is why the count is stored on
         * the attachment row.
         */
        suspend fun probePageCount(file: File): Int = when (val result = open(file)) {
            is PdfOpenResult.Opened -> result.source.use { it.pageCount }
            is PdfOpenResult.Failed -> 0
        }

        /** Whether a file is a PDF and can be opened, with the reason if not. */
        suspend fun validate(file: File): PdfOpenFailure? = when (val result = open(file)) {
            is PdfOpenResult.Opened -> {
                result.source.close()
                null
            }

            is PdfOpenResult.Failed -> result.failure
        }

        private fun hasPdfHeader(file: File): Boolean = runCatching {
            file.inputStream().use { stream ->
                val head = ByteArray(PdfMagic.size)
                val read = stream.read(head)
                read == PdfMagic.size && head.contentEquals(PdfMagic)
            }
        }.getOrDefault(false)
    }
}

/** A document that opened, or the reason it did not. */
sealed interface PdfOpenResult {
    data class Opened(val source: PdfPageSource) : PdfOpenResult
    data class Failed(val failure: PdfOpenFailure) : PdfOpenResult
}
