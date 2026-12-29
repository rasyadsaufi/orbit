package com.squid.orbit.feature.backup.domain

import com.squid.orbit.core.json.JsonException
import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * Reading an archive well enough to decide whether to trust it.
 *
 * Nothing here writes anything. It opens the zip, reads the manifest, and then
 * measures exactly the entries the manifest claims — producing the
 * [ArchiveInventory] that [buildRestorePlan] turns into a decision.
 *
 * ## Only what was asked for
 *
 * The scan iterates the *manifest's* paths and looks each one up, rather than
 * walking the archive and processing what it finds. An archive can therefore
 * contain a thousand stowaway entries, a traversal path, or a single entry that
 * decompresses to forty gigabytes, and none of it is read: nothing asked for it.
 * The stowaways are still *named* in [ArchiveInventory.unlistedPaths], because
 * silently ignoring something odd and telling nobody is its own small failure.
 *
 * And for the entries that *are* read, the reader stops one byte past the size
 * the manifest declared. A zip bomb's whole trick is that the declared size and
 * the real one differ; refusing to keep reading past the declaration turns that
 * from an out-of-disk crash into an ordinary "this file is not the size it said
 * it was".
 */

/** An archive that has been opened and measured, ready to plan a restore from. */
data class OpenBackup(
    val file: File,
    val manifest: BackupManifest,
    val inventory: ArchiveInventory,
)

/** The archive is not one of ours, or not readable at all. */
class BackupUnreadableException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

object BackupReader {

    /** Reads just the manifest — cheap, and enough to list a backup on screen. */
    fun readManifest(archive: File): BackupManifest = withZip(archive) { zip ->
        val entry = zip.getEntry(BackupFormat.ManifestFileName)
            ?: throw BackupUnreadableException(
                "this zip has no ${BackupFormat.ManifestFileName}, so it is not an Orbit backup",
            )
        // A manifest is kilobytes. A "manifest" that is not is not one.
        if (entry.size > MaxManifestBytes) {
            throw BackupUnreadableException("the manifest in this file is implausibly large")
        }
        val text = zip.getInputStream(entry).use { it.readBytes() }.toString(Charsets.UTF_8)
        try {
            parseBackupManifest(text)
        } catch (e: JsonException) {
            throw BackupUnreadableException("this backup's manifest is damaged: ${e.message}", e)
        }
    }

    /**
     * Reads the manifest and measures every file it lists.
     *
     * This is the expensive call — it hashes the whole archive — so it belongs
     * behind an explicit "check this backup" step, not on a list screen.
     */
    fun open(
        archive: File,
        progress: BackupProgress = BackupProgress.Ignore,
        isCancelled: () -> Boolean = { false },
    ): OpenBackup = withZip(archive) { zip ->
        val manifest = zip.getEntry(BackupFormat.ManifestFileName)?.let { entry ->
            val text = zip.getInputStream(entry).use { it.readBytes() }.toString(Charsets.UTF_8)
            try {
                parseBackupManifest(text)
            } catch (e: JsonException) {
                throw BackupUnreadableException("this backup's manifest is damaged: ${e.message}", e)
            }
        } ?: throw BackupUnreadableException(
            "this zip has no ${BackupFormat.ManifestFileName}, so it is not an Orbit backup",
        )

        val declared = manifest.modules.map { it.path to it.sizeBytes } +
            manifest.media.map { it.path to it.sizeBytes }
        val expected = declared.sumOf { it.second }
        var done = 0L

        val found = mutableListOf<ArchiveEntryInfo>()
        for ((path, size) in declared) {
            if (isCancelled()) throw BackupCancelledException()
            val entry = zip.getEntry(path) ?: continue
            val measured = measure(zip, path, entry, size)
            found += measured
            done += measured.sizeBytes
            progress.onProgress(done, expected)
        }

        // Everything present that the manifest did not mention, named but not
        // read. Sizes come from the zip's own index, never from decompressing.
        val listed = buildSet {
            add(BackupFormat.ManifestFileName)
            declared.forEach { add(it.first) }
        }
        val stowaways = zip.entries().asSequence()
            .filterNot { it.isDirectory }
            .map { it.name }
            .filterNot { it in listed }
            .map { ArchiveEntryInfo(path = it, sizeBytes = -1L, sha256 = "") }
            .toList()

        OpenBackup(
            file = archive,
            manifest = manifest,
            inventory = ArchiveInventory.of(found + stowaways),
        )
    }

    /**
     * Hashes one entry, reading at most one byte past its declared size.
     *
     * When more than that is there, the reported size is deliberately wrong-by-
     * one-and-upward rather than exact: the plan only needs to know "not the
     * size it claimed", and finding out the true size of a decompression bomb
     * means decompressing a bomb.
     */
    private fun measure(
        zip: ZipFile,
        path: String,
        entry: java.util.zip.ZipEntry,
        declaredSize: Long,
    ): ArchiveEntryInfo {
        val limit = declaredSize + 1
        var read = 0L
        val digesting = DigestingInputStream(zip.getInputStream(entry))
        val buffer = ByteArray(64 * 1024)
        while (read < limit) {
            val want = minOf(buffer.size.toLong(), limit - read).toInt()
            val count = digesting.read(buffer, 0, want)
            if (count < 0) break
            read += count
        }
        return ArchiveEntryInfo(
            path = path,
            sizeBytes = read,
            // Meaningless if the entry was longer than declared, and never
            // consulted in that case: a size mismatch is decided first.
            sha256 = digesting.digestHex(),
        )
    }

    private fun <T> withZip(archive: File, block: (ZipFile) -> T): T {
        if (!archive.isFile) throw BackupUnreadableException("that backup file is not there")
        val zip = try {
            ZipFile(archive)
        } catch (e: ZipException) {
            throw BackupUnreadableException("this file is not a readable zip archive", e)
        }
        return zip.use(block)
    }

    private const val MaxManifestBytes = 8L * 1024 * 1024
}
