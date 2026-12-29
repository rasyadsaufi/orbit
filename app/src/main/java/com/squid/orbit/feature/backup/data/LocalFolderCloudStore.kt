package com.squid.orbit.feature.backup.data

import com.squid.orbit.feature.backup.domain.BackupCancelledException
import com.squid.orbit.feature.backup.domain.BackupFormat
import com.squid.orbit.feature.backup.domain.BackupProgress
import com.squid.orbit.feature.backup.domain.CloudAccount
import com.squid.orbit.feature.backup.domain.CloudBackupMissingException
import com.squid.orbit.feature.backup.domain.CloudException
import com.squid.orbit.feature.backup.domain.CloudOutOfSpaceException
import com.squid.orbit.feature.backup.domain.CloudStore
import com.squid.orbit.feature.backup.domain.StoredBackup
import java.io.File
import java.io.IOException

/**
 * A [CloudStore] that is a folder.
 *
 * This is not a mock and it is not scaffolding to be thrown away. It is the
 * store that makes the whole feature testable end to end without a network, and
 * it is a real capability in its own right: "keep my backups in a folder on this
 * phone" is a perfectly good answer for somebody who does not want their
 * financial history in anybody's cloud, and it is the only answer available when
 * Drive is down.
 *
 * Everything above it — retention, the sync engine, the restore flow, the
 * screens — cannot tell the difference, which is the point of the interface.
 *
 * ## Writing through a temporary name
 *
 * An upload writes to `<name>.part` and renames on success. A half-written file
 * that carries the real name is the worst possible artefact of an interrupted
 * backup: it lists as a backup, it sorts as the newest backup, retention counts
 * it as the backup that lets it delete an older one, and it cannot be restored.
 * The rename is the moment it becomes real.
 */
class LocalFolderCloudStore(
    private val root: File,
    private val accountLabel: String = "This device",
) : CloudStore {

    private val partSuffix = ".part"

    override fun account(): CloudAccount =
        CloudAccount(id = "local:${root.absolutePath}", email = null, displayName = accountLabel)

    override fun list(): List<StoredBackup> {
        val files = root.listFiles() ?: return emptyList()
        return files
            .filter { it.isFile && !it.name.endsWith(partSuffix) }
            .map { file ->
                StoredBackup(
                    id = file.name,
                    name = file.name,
                    sizeBytes = file.length(),
                    // The name is checked first because it is what this app
                    // wrote; a file's timestamp is whatever the last thing to
                    // touch it decided, which includes a sync client.
                    createdAt = BackupFormat.parseBackupFileName(file.name)
                        ?.toEpochMillis()
                        ?: file.lastModified(),
                )
            }
            .sortedByDescending { it.createdAt }
    }

    override fun upload(
        name: String,
        source: File,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ): StoredBackup {
        if (!source.isFile) throw CloudException("there is nothing to upload")
        require(!name.contains('/') && !name.contains('\\') && name.isNotBlank()) {
            "a backup name is a file name, not a path"
        }

        root.mkdirs()
        val partial = File(root, name + partSuffix)
        val target = File(root, name)

        try {
            copy(source, partial, progress, isCancelled)
        } catch (e: Throwable) {
            partial.delete()
            throw when (e) {
                is BackupCancelledException -> e
                is IOException -> outOfSpaceOr(e)
                else -> CloudException("the backup could not be written", e)
            }
        }

        target.delete()
        if (!partial.renameTo(target)) {
            partial.delete()
            throw CloudException("the backup could not be put in place")
        }

        return StoredBackup(
            id = target.name,
            name = target.name,
            sizeBytes = target.length(),
            createdAt = BackupFormat.parseBackupFileName(target.name)
                ?.toEpochMillis()
                ?: target.lastModified(),
        )
    }

    override fun download(
        id: String,
        target: File,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ) {
        val source = resolve(id)
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, target.name + partSuffix)
        try {
            copy(source, partial, progress, isCancelled)
        } catch (e: Throwable) {
            partial.delete()
            throw e
        }
        target.delete()
        if (!partial.renameTo(target)) {
            partial.delete()
            throw CloudException("the downloaded backup could not be put in place")
        }
    }

    /**
     * Deleting something already gone is a success, not a failure.
     *
     * Two devices running retention within a minute of each other is an
     * ordinary Tuesday, and the second one should finish quietly rather than
     * raising an error about a job the first one already did.
     */
    override fun delete(id: String) {
        val file = safePath(id) ?: return
        if (!file.delete() && file.exists()) {
            throw CloudException("that backup could not be deleted")
        }
    }

    /**
     * Ids here are file names, so this is also the check that an id from
     * somewhere else cannot reach outside the folder.
     */
    private fun resolve(id: String): File {
        val file = safePath(id) ?: throw CloudBackupMissingException(id)
        if (!file.isFile) throw CloudBackupMissingException(id)
        return file
    }

    /** Null for anything that is not a plain file name inside this folder. */
    private fun safePath(id: String): File? {
        if (id.isBlank() || id.contains('/') || id.contains('\\')) return null
        if (id == "." || id == "..") return null
        return File(root, id)
    }

    private fun copy(
        source: File,
        target: File,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ) {
        val total = source.length()
        var done = 0L
        source.inputStream().use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (isCancelled()) throw BackupCancelledException()
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        output.write(buffer, 0, read)
                        done += read
                        progress.onProgress(done, total)
                    }
                }
                output.flush()
            }
        }
        progress.onProgress(total, total)
    }

    /**
     * A full disk and a broken disk arrive as the same exception type and are
     * told apart only by the message, which is unpleasant but is genuinely how
     * the platform reports it. Getting this right matters because the advice
     * differs completely: one means "free some space", the other means "this is
     * not going to work".
     */
    private fun outOfSpaceOr(e: IOException): CloudException {
        val message = e.message.orEmpty().lowercase()
        return if (message.contains("no space") || message.contains("enospc")) {
            CloudOutOfSpaceException()
        } else {
            CloudException("the backup could not be written", e)
        }
    }
}
