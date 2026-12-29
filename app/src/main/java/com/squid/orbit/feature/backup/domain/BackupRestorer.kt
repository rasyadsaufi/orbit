package com.squid.orbit.feature.backup.domain

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Putting a backup back, without ever leaving the app half-restored.
 *
 * ## The order, and why it is this order
 *
 * A restore replaces live databases. There is a window in the middle of that
 * where Money has been swapped and Notes has not, and if the process dies in
 * that window — the phone runs out of storage, Android kills the app, the
 * battery goes — the person is left with two halves of two different snapshots
 * and no way to tell. So:
 *
 * 1. **Extract to staging first.** Every selected database comes out of the
 *    archive into a scratch folder and is checksummed on the way. If anything
 *    is wrong, we stop here, delete the scratch folder, and the app has not
 *    been touched at all.
 * 2. **Move the current databases aside, not away.** The files being replaced
 *    are moved into a rollback folder, not deleted. This is the emergency
 *    snapshot, and it costs one rename rather than a copy.
 * 3. **Swap in the new ones**, deleting each database's `-wal` and `-shm`
 *    siblings as we go — see below, because this is the step that eats people.
 * 4. **If step 3 fails anywhere, put everything back** from the rollback folder
 *    and report the failure. All or nothing.
 * 5. Only on success is the rollback folder deleted.
 *
 * ## The write-ahead log
 *
 * SQLite in WAL mode keeps recent commits in `orbit-money.db-wal`, not in
 * `orbit-money.db`. Replace the database file and leave its WAL behind, and the
 * next open replays a write-ahead log belonging to a *different database* over
 * the restored one. The symptom is a restore that appears to work and then shows
 * transactions from before the restore, which is about the most confusing
 * outcome available. Every swap here deletes `-wal` and `-shm` alongside.
 *
 * ## What the caller must have done
 *
 * Closed the databases. Nothing in this file can do that — the Room instances
 * live in the module graphs — and replacing a file that SQLite has open is
 * undefined on every platform. The caller closes, restores, and lets the graphs
 * rebuild.
 */

/** Where each module's database lives on this device. */
interface RestoreDestination {
    /** Stage optional module files before touching live data. Commit after the DB swaps. */
    fun prepareExtras(staged: Map<BackupModule, File>): () -> Unit = {}
    fun databaseFile(module: BackupModule): File

    /** `filesDir/notes_media` — the root the attachments' relative paths hang off. */
    val notesMediaRoot: File
}

data class RestoreResult(
    val restored: List<BackupModule>,
    val mediaWritten: Int,
    val mediaAlreadyPresent: Int,
    val mediaLost: Int,
    val bytesWritten: Long,
)

/**
 * A restore that did not happen.
 *
 * [rolledBack] says whether the device was put back as it was. False means the
 * failure happened before anything was touched — which is the same outcome, and
 * is distinguished only so the message can avoid saying "restored your previous
 * data" when there was nothing to restore.
 */
class RestoreFailedException(
    message: String,
    val rolledBack: Boolean,
    cause: Throwable? = null,
) : IOException(message, cause)

object BackupRestorer {

    private const val CopyBuffer = 64 * 1024

    /**
     * Carries out [plan] against [destination], using [workDir] as scratch.
     *
     * [plan] must have come from [buildRestorePlan] over this same archive, and
     * must be one that [RestorePlan.canRestore] allows. It is checked again here
     * anyway, because "the screen would not have let you" is not a safety
     * property.
     */
    fun restore(
        archive: File,
        plan: RestorePlan,
        destination: RestoreDestination,
        workDir: File,
        progress: BackupProgress = BackupProgress.Ignore,
        isCancelled: () -> Boolean = { false },
    ): RestoreResult {
        if (!plan.canRestore) {
            throw RestoreFailedException("this backup cannot be restored", rolledBack = false)
        }

        val staging = File(workDir, "staging")
        val rollback = File(workDir, "rollback")
        staging.recreate()
        rollback.recreate()

        val expected = plan.bytesToRestore
        var written = 0L
        val createdMedia = mutableListOf<File>()

        // Hoisted, because the recovery path has to be able to reach it from
        // *any* failure after the first file is moved — including one thrown by
        // the moving loop itself.
        val movedAside = LinkedHashMap<File, File>()

        try {
            // ---------------------------------------------- 1. extract & verify
            val staged = LinkedHashMap<BackupModule, File>()
            ZipFile(archive).use { zip ->
                for (modulePlan in plan.modules.filter { it.willRestore }) {
                    checkCancelled(isCancelled)
                    val entry = modulePlan.entry!!
                    val target = File(staging, modulePlan.module.databaseName)
                    extractVerified(zip, entry.path, entry.sha256, entry.sizeBytes, target) { done ->
                        progress.onProgress(written + done, expected)
                    }
                    written += entry.sizeBytes
                    staged[modulePlan.module] = target
                }

                // -------------------------------------------- 2. notes media
                if (plan.restoring.contains(BackupModule.NOTES)) {
                    for (media in plan.media.intact) {
                        checkCancelled(isCancelled)
                        val relative = BackupFormat.notesMediaRelativePath(media.path) ?: continue
                        val target = File(destination.notesMediaRoot, relative)

                        /*
                         * An attachment already on disk under the same name is
                         * the same attachment: these names are generated ids,
                         * not user-chosen filenames. Skipping it keeps the
                         * rollback cheap — we only ever have to delete what we
                         * created, never restore megabytes we overwrote.
                         */
                        if (target.exists()) continue

                        target.parentFile?.mkdirs()
                        extractVerified(zip, media.path, media.sha256, media.sizeBytes, target) { done ->
                            progress.onProgress(written + done, expected)
                        }
                        createdMedia += target
                        written += media.sizeBytes
                    }
                }
            }

            val commitExtras = destination.prepareExtras(staged)
            // ------------------------------------- 3. move the live files aside
            for (module in staged.keys) {
                val live = destination.databaseFile(module)
                for (file in live.withSqliteSiblings()) {
                    if (!file.exists()) continue
                    val kept = File(rollback, file.name)
                    if (!file.renameTo(kept)) {
                        file.copyTo(kept, overwrite = true)
                        file.delete()
                    }
                    movedAside[file] = kept
                }
            }

            // ------------------------------------------------- 4. swap them in
            try {
                for ((module, file) in staged) {
                    val live = destination.databaseFile(module)
                    live.parentFile?.mkdirs()
                    if (!file.renameTo(live)) {
                        file.copyTo(live, overwrite = true)
                        file.delete()
                    }
                }
                commitExtras()
            } catch (e: Exception) {
                putBack(movedAside, createdMedia)
                throw RestoreFailedException(
                    "the restore could not finish, so your data was put back as it was",
                    rolledBack = true,
                    cause = e,
                )
            }

            // ---------------------------------------------------- 5. clean up
            staging.deleteRecursively()
            rollback.deleteRecursively()
            progress.onProgress(expected, expected)

            return RestoreResult(
                restored = staged.keys.toList(),
                mediaWritten = createdMedia.size,
                mediaAlreadyPresent = plan.media.intact.size - createdMedia.size,
                mediaLost = plan.media.lostCount,
                bytesWritten = written,
            )
        } catch (e: RestoreFailedException) {
            staging.deleteRecursively()
            throw e
        } catch (e: Exception) {
            // Anything else: undo whatever had been started. If the move-aside
            // loop had already begun, that means putting those files back.
            val hadStarted = movedAside.isNotEmpty()
            putBack(movedAside, createdMedia)
            staging.deleteRecursively()
            rollback.deleteRecursively()
            if (e is BackupCancelledException) throw e
            throw RestoreFailedException(
                if (hadStarted) {
                    "the restore could not finish, so your data was put back as it was"
                } else {
                    "the backup could not be unpacked, so nothing was changed"
                },
                rolledBack = hadStarted,
                cause = e,
            )
        }
    }

    /**
     * Extracts one entry, hashing on the way, and refuses to keep what does not
     * match.
     *
     * The check is here as well as in the plan on purpose. The plan was built
     * from a scan that happened earlier — possibly minutes earlier, over a file
     * that a sync client may have replaced underneath us — and the bytes that
     * matter are the ones being written now, not the ones that were read then.
     */
    private fun extractVerified(
        zip: ZipFile,
        path: String,
        expectedSha: String,
        expectedSize: Long,
        target: File,
        onBytes: (Long) -> Unit,
    ) {
        val entry = zip.getEntry(path)
            ?: throw IOException("'$path' is no longer in the archive")

        val digesting = DigestingInputStream(zip.getInputStream(entry))
        target.outputStream().use { out ->
            val buffer = ByteArray(CopyBuffer)
            while (true) {
                val read = digesting.read(buffer, 0, buffer.size)
                if (read < 0) break
                if (read > 0) {
                    out.write(buffer, 0, read)
                    onBytes(digesting.bytesRead)
                }
            }
        }

        if (digesting.bytesRead != expectedSize || !Checksums.matches(expectedSha, digesting.digestHex())) {
            target.delete()
            throw IOException("'$path' did not match the manifest — the backup is damaged")
        }
    }

    private fun putBack(movedAside: Map<File, File>, createdMedia: List<File>) {
        for ((original, kept) in movedAside) {
            if (!kept.exists()) continue
            original.delete()
            if (!kept.renameTo(original)) {
                runCatching { kept.copyTo(original, overwrite = true) }
            }
        }
        createdMedia.forEach { it.delete() }
    }

    /** A SQLite database is three files, and forgetting the other two is a bug. */
    private fun File.withSqliteSiblings(): List<File> =
        listOf(this, File("$path-wal"), File("$path-shm"), File("$path-journal"))

    private fun File.recreate() {
        deleteRecursively()
        mkdirs()
    }

    private fun checkCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw BackupCancelledException()
    }
}
