package com.squid.orbit.feature.notes.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.squid.orbit.feature.notes.domain.PdfImportGuard
import com.squid.orbit.feature.notes.domain.PdfLimits
import com.squid.orbit.feature.notes.domain.PdfOpenFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * Where the app keeps its own copies of the pictures and videos you attach.
 *
 * ## Why a copy at all
 *
 * What the system photo picker hands back is a temporary grant on somebody
 * else's content, not a file. The permission is scoped to the moment, and the
 * original can be renamed, moved or deleted from the gallery at any time. A note
 * that stored the picker's URI would work perfectly until the day it silently
 * did not — which is the worst possible failure for a notebook.
 *
 * So the file is copied once, into storage this app owns, and Room records where
 * the copy went. From then on the note is independent of the picker, of the
 * gallery, and of any permission.
 *
 * ```
 * <app files dir>/notes_media/
 *   ├── images/
 *   ├── videos/
 *   ├── thumbs/      poster frames generated for videos
 *   ├── pdf/         imported documents, never modified after the copy
 *   └── pdf_assets/  images placed onto PDF pages as annotations
 * ```
 *
 * `Context.filesDir` is app-private: nothing else on the device can read it, it
 * needs no permission at all, and it is removed when the app is uninstalled.
 * **No storage permission is requested anywhere in this module.**
 *
 * ## Everything under this root is backed up; nothing outside it is
 *
 * The backup module builds its archive by walking this directory
 * (`BackupRepository.collectNotesMedia`), so a file put here is in every
 * subsequent backup and a file put anywhere else is in none. That is the whole
 * mechanism, and it decides where two kinds of PDF data live:
 *
 * - the imported document and the images annotations own are **durable** — they
 *   cannot be recreated from anything, so they go here and are archived;
 * - rendered page bitmaps are **derived** — they can be remade from the
 *   document at any time, so they are never written to disk at all and live only
 *   in memory, which is what keeps a render cache out of the archive by
 *   construction rather than by an exclusion rule someone has to remember.
 *
 * ## Only ever the app's own copies are deleted
 *
 * Every delete path in this file resolves through [resolve], which refuses
 * anything that is not inside the media root. The user's gallery originals are
 * never touched — the app does not even hold a handle to them after the import
 * returns.
 */
object NotesMediaStore {

    private const val RootDirName = "notes_media"
    private const val ImagesDirName = "images"
    private const val VideosDirName = "videos"
    private const val ThumbsDirName = "thumbs"
    private const val PdfDirName = "pdf"

    /**
     * Images placed on PDF pages.
     *
     * Kept apart from `images/` because the ownership is different: a file in
     * `images/` belongs to an attachment row on a note, and a file here belongs
     * to a [PdfAnnotation] on a document. Mixing them would make "which rows
     * reference this file" two queries instead of one and make it possible for
     * deleting a PDF to take an image a note was showing.
     */
    private const val PdfAssetsDirName = "pdf_assets"

    /** Longest edge of a generated video poster frame, in pixels. */
    private const val ThumbnailMaxEdge = 720

    private const val ThumbnailQuality = 82

    fun root(context: Context): File =
        File(context.filesDir, RootDirName).apply { mkdirs() }

    private fun dir(context: Context, name: String): File =
        File(root(context), name).apply { mkdirs() }

    /**
     * Turns a stored [Attachment.relativePath] into a real file.
     *
     * Returns null for anything that escapes the media root — a `..` segment, an
     * absolute path, a symlink pointing outside. Nothing in this app writes such
     * a row, but this is the single choke point every read and every delete goes
     * through, so it is the right place to be certain.
     */
    fun resolve(context: Context, relativePath: String): File? {
        if (relativePath.isBlank()) return null
        val rootPath = root(context).canonicalFile
        val candidate = File(rootPath, relativePath)
        val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        val inside = canonical.path == rootPath.path ||
            canonical.path.startsWith(rootPath.path + File.separator)
        return if (inside) canonical else null
    }

    fun fileFor(context: Context, attachment: Attachment): File? =
        resolve(context, attachment.relativePath)

    fun thumbnailFor(context: Context, attachment: Attachment): File? =
        resolve(context, attachment.thumbnailPath)

    /** Everything known about a file after it has been copied in. */
    data class Imported(
        val relativePath: String,
        val thumbnailPath: String,
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val width: Int,
        val height: Int,
        val durationMs: Long,
        /** PDF only. 0 for anything else, and for a PDF that could not be read. */
        val pageCount: Int = 0,
    )

    /** Why an import did not happen, in words that can be shown to a person. */
    sealed interface ImportResult {
        data class Success(val imported: Imported) : ImportResult
        data class Failure(val message: String) : ImportResult
    }

    /**
     * Copies one picked item into app storage and reads what it can about it.
     *
     * **Atomic from the caller's point of view.** The bytes go to a `.part` file
     * first and are renamed into place only once the stream has been fully
     * consumed; if anything throws, every partial file is removed and a
     * [ImportResult.Failure] comes back. There is no path here that leaves a
     * half-written file behind for a database row to point at.
     *
     * The original is never modified, never moved and never re-encoded. Quality
     * is preserved exactly, which is why a large video stays large — the size is
     * reported so the choice is visible rather than made silently.
     */
    suspend fun import(
        context: Context,
        uri: Uri,
        type: AttachmentType,
    ): ImportResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(resolver, uri)
        val declaredMime = resolver.getType(uri)
        val mimeType = declaredMime.orEmpty().ifEmpty { fallbackMime(type) }

        /*
         * A PDF is checked before a byte is copied.
         *
         * The cheap half of the two-gate import: the type the provider declares
         * and the size it reports, which is enough to refuse a video somebody
         * tapped by mistake without first spending thirty seconds copying it.
         * The expensive half — is this actually a readable, unencrypted PDF —
         * needs a real file and happens below, after the copy.
         */
        if (type == AttachmentType.PDF) {
            val reported = queryReportedSize(resolver, uri)
            val refusal = PdfImportGuard.validate(declaredMime, displayName, reported)
            if (refusal != null) return@withContext ImportResult.Failure(refusal.message)
        }

        val extension = extensionFor(displayName, mimeType, type)

        val subdir = when (type) {
            AttachmentType.IMAGE -> ImagesDirName
            AttachmentType.VIDEO -> VideosDirName
            AttachmentType.PDF -> PdfDirName
        }
        val fileName = "${UUID.randomUUID()}$extension"
        val target = File(dir(context, subdir), fileName)
        val staging = File(target.parentFile, "$fileName.part")

        try {
            val copied = resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(staging).use { output -> input.copyTo(output) }
            } ?: return@withContext ImportResult.Failure(
                "That file could not be opened. It may have been moved or removed.",
            )
            if (copied <= 0L) {
                staging.delete()
                return@withContext ImportResult.Failure("That file is empty.")
            }
            if (!staging.renameTo(target)) {
                staging.delete()
                return@withContext ImportResult.Failure("The file could not be saved.")
            }
        } catch (io: IOException) {
            staging.delete()
            target.delete()
            return@withContext ImportResult.Failure(
                io.message?.takeIf { it.isNotBlank() }
                    ?: "The file could not be copied to this device.",
            )
        } catch (security: SecurityException) {
            staging.delete()
            target.delete()
            return@withContext ImportResult.Failure(
                "Permission to read that file has already expired. Pick it again.",
            )
        }

        val relative = "$subdir/$fileName"

        /*
         * The second gate: the copy is now a real file, so the renderer can be
         * asked whether it is a PDF it can actually open.
         *
         * Only here can "password-protected" and "damaged" be told apart, and
         * only here can a file that merely *claimed* to be a PDF be caught. A
         * refusal deletes the copy — a note must never gain an attachment
         * pointing at a document that cannot be opened, because that is
         * indistinguishable from a note that lost its file.
         */
        var pageCount = 0
        if (type == AttachmentType.PDF) {
            /*
             * The ceiling, enforced on what actually arrived.
             *
             * The pre-copy guard checked the size the provider *reported*, which
             * is often not reported at all — so this is the check that cannot be
             * evaded. It runs before the renderer, because there is no point
             * parsing 400 MB that is about to be deleted.
             */
            if (target.length() > PdfLimits.MaxFileBytes) {
                target.delete()
                return@withContext ImportResult.Failure(PdfOpenFailure.TooLarge.message)
            }

            when (val opened = PdfPageSource.open(target)) {
                is PdfOpenResult.Opened -> {
                    pageCount = opened.source.pageCount
                    opened.source.close()
                }

                is PdfOpenResult.Failed -> {
                    target.delete()
                    return@withContext ImportResult.Failure(opened.failure.message)
                }
            }
        }

        val probe = when (type) {
            AttachmentType.IMAGE -> probeImage(target)
            AttachmentType.VIDEO -> probeVideo(context, target)
            // A document has no pixel size. Its shape is per page, and the
            // renderer reports it when the workspace opens.
            AttachmentType.PDF -> Probe(0, 0, 0L)
        }
        val thumbnail = if (type == AttachmentType.VIDEO) {
            writeVideoThumbnail(context, target, fileName)
        } else {
            ""
        }

        ImportResult.Success(
            Imported(
                relativePath = relative,
                thumbnailPath = thumbnail,
                displayName = displayName,
                mimeType = mimeType,
                sizeBytes = target.length(),
                width = probe.width,
                height = probe.height,
                durationMs = probe.durationMs,
                pageCount = pageCount,
            ),
        )
    }

    /**
     * Copies an image the user placed on a PDF page into `pdf_assets/`.
     *
     * Separate from [import] because what comes back is not an attachment: the
     * file belongs to a [PdfAnnotation], the row that references it is in a
     * different table, and nothing about a note's media grid should show it.
     *
     * The size is read so the annotation can be placed at the image's own aspect
     * ratio rather than squashed into a square, and the whole thing is copied for
     * the same reason every other file here is: the picker's grant expires and
     * the original can be deleted tomorrow.
     */
    suspend fun importPdfAsset(context: Context, uri: Uri): PdfAssetResult =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val displayName = queryDisplayName(resolver, uri)
            val mimeType = resolver.getType(uri).orEmpty().ifEmpty { "image/*" }
            val extension = extensionFor(displayName, mimeType, AttachmentType.IMAGE)

            val fileName = "${UUID.randomUUID()}$extension"
            val target = File(dir(context, PdfAssetsDirName), fileName)
            val staging = File(target.parentFile, "$fileName.part")

            try {
                val copied = resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(staging).use { output -> input.copyTo(output) }
                } ?: return@withContext PdfAssetResult.Failure(
                    "That image could not be opened. It may have been moved or removed.",
                )
                if (copied <= 0L) {
                    staging.delete()
                    return@withContext PdfAssetResult.Failure("That image is empty.")
                }
                if (!staging.renameTo(target)) {
                    staging.delete()
                    return@withContext PdfAssetResult.Failure("The image could not be saved.")
                }
            } catch (error: Exception) {
                staging.delete()
                target.delete()
                return@withContext PdfAssetResult.Failure(
                    "Orbit couldn't copy that image. This device may be out of storage.",
                )
            }

            val probe = probeImage(target)
            PdfAssetResult.Success(
                relativePath = "$PdfAssetsDirName/$fileName",
                width = probe.width,
                height = probe.height,
            )
        }

    /** An image copied in for a PDF annotation, or why it was not. */
    sealed interface PdfAssetResult {
        data class Success(
            val relativePath: String,
            val width: Int,
            val height: Int,
        ) : PdfAssetResult

        data class Failure(val message: String) : PdfAssetResult
    }

    /**
     * Removes files annotations owned, by relative path.
     *
     * Goes through [resolve] like every other delete here, so a stored path that
     * tried to escape the media root cannot reach anything.
     */
    fun deletePaths(context: Context, relativePaths: Collection<String>) {
        relativePaths.forEach { path -> resolve(context, path)?.delete() }
    }

    /**
     * Removes the app's copies for one attachment.
     *
     * Only files inside the media root can be reached from here — see [resolve].
     * A missing file is not an error: the row is going away either way, and
     * refusing to clean up the rest because one file already vanished would be
     * the wrong trade.
     */
    fun delete(context: Context, attachment: Attachment) {
        fileFor(context, attachment)?.delete()
        thumbnailFor(context, attachment)?.delete()
    }

    fun delete(context: Context, attachments: List<Attachment>) {
        attachments.forEach { delete(context, it) }
    }

    /**
     * Files in the media root that no attachment row points at any more.
     *
     * Deleting a note removes its files directly, so this should always come back
     * empty; it exists because "should" is not "does", and an orphaned 400 MB
     * video is worth being able to find. Nothing calls it automatically.
     */
    fun orphanedFiles(context: Context, referenced: Set<String>): List<File> {
        val rootPath = root(context)
        val known = referenced.mapNotNull { resolve(context, it)?.path }.toHashSet()
        return listOf(
            ImagesDirName,
            VideosDirName,
            ThumbsDirName,
            PdfDirName,
            PdfAssetsDirName,
        )
            .map { File(rootPath, it) }
            .flatMap { it.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && it.path !in known }
    }

    // ------------------------------------------------------------- probing

    private data class Probe(val width: Int, val height: Int, val durationMs: Long)

    /**
     * Reads an image's size without decoding it.
     *
     * `inJustDecodeBounds` reads the header only, so a 50-megapixel photo costs
     * nothing here. The Exif orientation is then applied, because a phone camera
     * routinely stores a portrait photo as a landscape buffer plus a "rotate 90"
     * tag — trusting the raw numbers lays the feed out sideways.
     */
    private fun probeImage(file: File): Probe {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.path, options) }
        var width = options.outWidth.coerceAtLeast(0)
        var height = options.outHeight.coerceAtLeast(0)

        val rotation = runCatching {
            when (
                ExifInterface(file.path).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            ) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }.getOrDefault(0)

        if (rotation == 90 || rotation == 270) {
            val swap = width
            width = height
            height = swap
        }
        return Probe(width, height, 0L)
    }

    private fun probeVideo(context: Context, file: File): Probe {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.fromFile(file))
            val rotation = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            var width = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            var height = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val swap = width
                width = height
                height = swap
            }
            val duration = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            Probe(width, height, duration)
        } catch (error: Exception) {
            // A codec this device cannot parse is not a reason to lose the file;
            // the video still plays, it just has no reported size or duration.
            Probe(0, 0, 0L)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Writes a small JPEG poster frame beside the video.
     *
     * Generated once, at import, so scrolling a channel never has to open a video
     * decoder. An empty string back means no frame could be read — the feed then
     * shows a plain play tile, which is honest rather than broken.
     */
    private fun writeVideoThumbnail(context: Context, video: File, baseName: String): String {
        val retriever = MediaMetadataRetriever()
        var frame: Bitmap? = null
        return try {
            retriever.setDataSource(context, Uri.fromFile(video))
            frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return ""
            val scaled = scaleToFit(frame, ThumbnailMaxEdge)
            val name = "$baseName.jpg"
            val out = File(dir(context, ThumbsDirName), name)
            FileOutputStream(out).use { stream ->
                scaled.compress(Bitmap.CompressFormat.JPEG, ThumbnailQuality, stream)
            }
            if (scaled !== frame) scaled.recycle()
            "$ThumbsDirName/$name"
        } catch (error: Exception) {
            ""
        } finally {
            frame?.recycle()
            runCatching { retriever.release() }
        }
    }

    private fun scaleToFit(source: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= maxEdge || longest == 0) return source
        val scale = maxEdge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            source,
            (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    // -------------------------------------------------------------- naming

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
        val name = runCatching {
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            }
        }.getOrNull()
        return name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty()
    }

    /**
     * The extension for the stored copy.
     *
     * Taken from the MIME type where possible and from the original name only as
     * a fallback, because the extension matters for what can open the file later
     * and the MIME type is the more trustworthy of the two.
     */
    private fun extensionFor(displayName: String, mimeType: String, type: AttachmentType): String {
        val fromMime = when (mimeType.lowercase()) {
            "image/jpeg", "image/jpg" -> ".jpg"
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/gif" -> ".gif"
            "image/heic" -> ".heic"
            "image/heif" -> ".heif"
            "image/bmp" -> ".bmp"
            "video/mp4" -> ".mp4"
            "video/3gpp" -> ".3gp"
            "video/webm" -> ".webm"
            "video/x-matroska" -> ".mkv"
            "video/quicktime" -> ".mov"
            "application/pdf" -> ".pdf"
            else -> ""
        }
        if (fromMime.isNotEmpty()) return fromMime

        val suffix = displayName.substringAfterLast('.', "")
        if (suffix.isNotEmpty() && suffix.length <= 5 && suffix.all { it.isLetterOrDigit() }) {
            return ".${suffix.lowercase()}"
        }
        return when (type) {
            AttachmentType.IMAGE -> ".jpg"
            AttachmentType.VIDEO -> ".mp4"
            AttachmentType.PDF -> ".pdf"
        }
    }

    private fun fallbackMime(type: AttachmentType): String = when (type) {
        AttachmentType.IMAGE -> "image/*"
        AttachmentType.VIDEO -> "video/*"
        AttachmentType.PDF -> PdfLimits.MimeType
    }

    /**
     * The size the provider reports, or 0 when it will not say.
     *
     * Zero is not treated as an empty file by the import guard's caller: a
     * provider that declines to report a size is common, and refusing those
     * would refuse legitimate documents from cloud storage. The real size is
     * known after the copy, and the limit is enforced again there — see
     * [import], where the copied file's own length is what is stored.
     */
    private fun queryReportedSize(resolver: ContentResolver, uri: Uri): Long {
        val projection = arrayOf(OpenableColumns.SIZE)
        return runCatching {
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                    cursor.getLong(index)
                } else {
                    0L
                }
            }
        }.getOrNull() ?: 0L
    }
}
