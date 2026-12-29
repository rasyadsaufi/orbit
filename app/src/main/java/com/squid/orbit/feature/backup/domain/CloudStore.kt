package com.squid.orbit.feature.backup.domain

import java.io.File
import java.io.IOException

/**
 * The seam between this feature and wherever backups actually live.
 *
 * ## Why there is a seam at all
 *
 * Everything above this interface — the archive format, the manifest, the
 * checksums, retention, the sync engine, the screens — is about backups. None
 * of it is about Google. Putting Drive behind an interface means all of that can
 * be built and tested against a folder on disk first, and it means the day
 * something better comes along (or Drive changes its API again, which it will)
 * the change is one class, not the feature.
 *
 * It also means the honest thing is possible: Phase 1 ships with
 * [LocalFolderCloudStore] and everything above it fully exercised, rather than
 * four thousand lines of Drive integration that nobody has been able to run.
 *
 * ## Why these are blocking calls
 *
 * Uploads and downloads are blocking I/O all the way down — Drive's own client
 * is, and so is a file copy. Making the interface `suspend` would add a
 * coroutines dependency to code whose entire job is to move bytes, and would
 * hide the fact that every one of these calls must be dispatched off the main
 * thread anyway. The caller does that once, in the repository, where it belongs.
 *
 * ## What it is never asked to do
 *
 * Read a backup's contents. The store moves whole files and lists them; it never
 * looks inside one. Parsing is [BackupReader]'s job, and keeping that boundary
 * sharp is why a store implementation can be forty lines.
 */
interface CloudStore {

    /** The signed-in account, or null when there is none. */
    fun account(): CloudAccount?

    /** Backups in the account's Orbit folder, newest first. */
    fun list(): List<StoredBackup>

    /**
     * Uploads [source] under [name] and returns it as the store now sees it.
     *
     * The returned [StoredBackup.id] is the store's own handle, and it is what
     * everything afterwards — retention, sync revisions, restore — refers to.
     */
    fun upload(
        name: String,
        source: File,
        progress: BackupProgress = BackupProgress.Ignore,
        isCancelled: () -> Boolean = { false },
    ): StoredBackup

    /** Fetches a backup into [target], overwriting whatever is there. */
    fun download(
        id: String,
        target: File,
        progress: BackupProgress = BackupProgress.Ignore,
        isCancelled: () -> Boolean = { false },
    )

    /** Removes a backup. Only ever called with an id that [list] returned. */
    fun delete(id: String)
}

/**
 * Who we are signed in as.
 *
 * [id] is the stable account identifier the sync state is keyed by. [email] is
 * for display only — showing a person which account their backups are going to
 * is the whole point of the row — and it is never sent anywhere, never written
 * into a manifest, and never used as a key.
 */
data class CloudAccount(
    val id: String,
    val email: String?,
    val displayName: String? = null,
)

/** Base for the things that go wrong out there rather than in here. */
open class CloudException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** No account connected. The caller offers sign-in; it does not retry. */
class CloudSignInRequiredException(message: String = "no account is connected") :
    CloudException(message)

/** The network, or the store, is not reachable right now. Worth retrying later. */
class CloudUnavailableException(message: String, cause: Throwable? = null) :
    CloudException(message, cause)

/** Out of space at the far end. Retrying will not help; deleting might. */
class CloudOutOfSpaceException(message: String = "there is no room left in that account") :
    CloudException(message)

/** A backup that was there when we listed it, and is not there now. */
class CloudBackupMissingException(val id: String) :
    CloudException("that backup is no longer in the account")

/**
 * The backup folder itself is gone.
 *
 * Distinct from a missing backup, because the response is different: a missing
 * *backup* is one file somebody deleted, while a missing *folder* means the
 * store should go and look for it again — and make it again if it really is
 * gone — rather than failing. The store handles that itself; this type exists
 * so that when it cannot, the screen has something honest to say.
 */
class CloudFolderMissingException(message: String = "the backup folder is no longer there") :
    CloudException(message)
