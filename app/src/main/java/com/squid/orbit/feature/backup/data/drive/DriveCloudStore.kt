package com.squid.orbit.feature.backup.data.drive

import com.squid.orbit.feature.backup.domain.BackupProgress
import com.squid.orbit.feature.backup.domain.CloudAccount
import com.squid.orbit.feature.backup.domain.CloudFolderMissingException
import com.squid.orbit.feature.backup.domain.CloudStore
import com.squid.orbit.feature.backup.domain.StoredBackup
import java.io.File

/**
 * Google Drive as a [CloudStore].
 *
 * The whole Drive-specific part of the feature is this class and [DriveApi].
 * Everything above — the archive format, the manifest, the checksums,
 * retention, the restore plan, all three screens — was written and tested
 * against a folder on disk and does not know Drive exists. Swapping the
 * destination was always meant to be one class, and it is.
 *
 * ## The folder id is cached, and it is a cache
 *
 * Looking it up costs a round trip, and every operation needs it, so it is kept
 * after the first call. It is never *persisted*: a folder id in Room would
 * survive the person deleting the folder, signing into a different account, or
 * revoking access, and would then point Orbit at something that is not there —
 * so the cache lives as long as the store instance and no longer.
 *
 * ## If the folder is deleted while the app is running
 *
 * Somebody tidying their Drive mid-afternoon should not cost anybody a backup.
 * An upload that fails because the parent is gone throws the cached id away and
 * goes round once more — which *searches* first, so an `Orbit Backups` that was
 * merely moved is found again, and a new one is created only when there really
 * is none. That is the only way this class ever creates a folder, which is what
 * keeps duplicates impossible.
 */
class DriveCloudStore(
    private val api: DriveApi,
    private val identity: CloudAccount,
) : CloudStore {

    @Volatile
    private var folderId: String? = null

    override fun account(): CloudAccount = identity

    override fun list(): List<StoredBackup> = api.list(folder())

    override fun upload(
        name: String,
        source: File,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ): StoredBackup = try {
        api.upload(folder(), name, source, progress, isCancelled)
    } catch (e: CloudFolderMissingException) {
        // Deleted or moved under us. Find it again — or make it again — and
        // try once. Once, so a persistent failure surfaces rather than loops.
        forgetFolder()
        api.upload(folder(), name, source, progress, isCancelled)
    }

    override fun download(
        id: String,
        target: File,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ) {
        // Asking the listing for the size first means the progress bar has a
        // denominator even when Drive's response carries no Content-Length,
        // which it does not for a `alt=media` download of a large file.
        val expected = runCatching { list().firstOrNull { it.id == id }?.sizeBytes }
            .getOrNull() ?: 0L
        api.download(id, target, expected, progress, isCancelled)
    }

    override fun delete(id: String) = api.delete(id)

    private fun folder(): String =
        folderId ?: synchronized(this) {
            folderId ?: api.findOrCreateFolder().also { folderId = it }
        }

    private fun forgetFolder() {
        synchronized(this) { folderId = null }
    }
}
