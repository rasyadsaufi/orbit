package com.squid.orbit.feature.backup.domain

import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writing the archive.
 *
 * Deliberately built on `java.io` and `java.util.zip` alone — no Android types
 * anywhere in this file. Partly because it does not need them, and partly
 * because it means the real archiver, byte for byte, can be run against real
 * temporary directories in a test, rather than being the one part of the feature
 * that is only ever exercised on a phone belonging to somebody who is by
 * definition already having a bad day.
 */

/** One module's database, already snapshotted somewhere safe to read. */
data class ModuleSource(
    val module: BackupModule,
    val file: File,
    val schemaVersion: Int,
    val counts: Map<String, Long> = emptyMap(),
)

/** One notes attachment, at the relative path the note already stores. */
data class MediaSource(
    val relativePath: String,
    val file: File,
)

data class BackupRequest(
    val modules: List<ModuleSource>,
    val media: List<MediaSource>,
    val app: AppStamp,
    val device: DeviceStamp,
    val createdAt: Long,
    val offsetMinutes: Int = 0,
    /** The owner's configured name, so a restore brings the greeting back too. */
    val displayName: String? = null,
)

/** Thrown when the caller asked to stop. Not an error; nothing is left behind. */
class BackupCancelledException : IOException("backup cancelled")

/** Told how far along the archive is, so a progress bar can mean something. */
fun interface BackupProgress {
    fun onProgress(bytesWritten: Long, bytesExpected: Long)

    companion object {
        val Ignore = BackupProgress { _, _ -> }
    }
}

object BackupArchiver {

    private const val CopyBuffer = 64 * 1024

    /**
     * Writes a complete archive to [sink] and returns the manifest describing it.
     *
     * The returned manifest is the *truth*, not the request: a photo that was
     * deleted between listing the notes and reaching it in the loop is left out
     * of both the archive and the manifest, and the backup still succeeds.
     * Aborting a whole backup because one thumbnail vanished would mean that the
     * more a person uses their phone during a backup, the less likely they are
     * to have one.
     *
     * A missing *database* is not survivable in the same way — it is the thing
     * being backed up — so that throws.
     *
     * [sink] is left open. Closing it is the caller's job, because the caller is
     * the one who knows whether it is a file, a temp file about to be uploaded,
     * or a pipe into Drive.
     */
    fun write(
        request: BackupRequest,
        sink: OutputStream,
        progress: BackupProgress = BackupProgress.Ignore,
        isCancelled: () -> Boolean = { false },
    ): BackupManifest {
        val expected = request.modules.sumOf { it.file.lengthOrZero() } +
            request.media.sumOf { it.file.lengthOrZero() }
        var written = 0L

        val moduleEntries = mutableListOf<ModuleEntry>()
        val mediaEntries = mutableListOf<MediaEntry>()

        // Not closed here: closing a ZipOutputStream closes what it wraps, and
        // finish() writes the central directory without doing that.
        val zip = ZipOutputStream(BufferedOutputStream(sink))

        for (source in request.modules) {
            checkCancelled(isCancelled)
            if (!source.file.isFile) {
                throw IOException("the ${source.module.label} database was not where the backup expected it")
            }
            // Databases are structured and compress well; it is worth the CPU.
            zip.setLevel(Deflater.DEFAULT_COMPRESSION)
            val result = copyInto(zip, source.module.archivePath, source.file, isCancelled) { done ->
                progress.onProgress(written + done, expected)
            }
            written += result.bytes
            moduleEntries += ModuleEntry(
                key = source.module.key,
                schemaVersion = source.schemaVersion,
                path = source.module.archivePath,
                sizeBytes = result.bytes,
                sha256 = result.sha256,
                counts = source.counts,
            )
        }

        // Photos and videos are already compressed. Deflating them again costs
        // real battery to save approximately nothing.
        zip.setLevel(Deflater.BEST_SPEED)
        for (source in request.media) {
            checkCancelled(isCancelled)
            if (!source.file.isFile) continue
            val path = BackupFormat.notesMediaPath(source.relativePath)
            if (!BackupFormat.isSafeArchivePath(path)) continue
            if (mediaEntries.any { it.path == path }) continue

            val result = copyInto(zip, path, source.file, isCancelled) { done ->
                progress.onProgress(written + done, expected)
            }
            written += result.bytes
            mediaEntries += MediaEntry(path = path, sizeBytes = result.bytes, sha256 = result.sha256)
        }

        val manifest = BackupManifest(
            formatVersion = BackupFormat.FormatVersion,
            createdAt = request.createdAt,
            createdAtOffsetMinutes = request.offsetMinutes,
            app = request.app,
            device = request.device,
            modules = moduleEntries,
            media = mediaEntries,
            displayName = request.displayName,
        )

        zip.setLevel(Deflater.DEFAULT_COMPRESSION)
        zip.putNextEntry(ZipEntry(BackupFormat.ManifestFileName))
        zip.write(manifest.encode().toByteArray(Charsets.UTF_8))
        zip.closeEntry()

        zip.finish()
        zip.flush()
        progress.onProgress(expected, expected)
        return manifest
    }

    private class CopyResult(val bytes: Long, val sha256: String)

    private fun copyInto(
        zip: ZipOutputStream,
        path: String,
        file: File,
        isCancelled: () -> Boolean,
        onBytes: (Long) -> Unit,
    ): CopyResult {
        zip.putNextEntry(ZipEntry(path))
        // The digest is taken from the same bytes that are being stored, not
        // from a second read of the file afterwards — so a bit that flips
        // between the two reads cannot be recorded as correct.
        val digesting = DigestingOutputStream(zip)
        file.inputStream().use { input ->
            val buffer = ByteArray(CopyBuffer)
            while (true) {
                checkCancelled(isCancelled)
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) {
                    digesting.write(buffer, 0, read)
                    onBytes(digesting.bytesWritten)
                }
            }
        }
        zip.closeEntry()
        return CopyResult(digesting.bytesWritten, digesting.digestHex())
    }

    private fun checkCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw BackupCancelledException()
    }

    private fun File.lengthOrZero(): Long = if (isFile) length() else 0L
}
