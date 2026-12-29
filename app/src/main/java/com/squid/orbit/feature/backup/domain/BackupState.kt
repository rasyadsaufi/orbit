package com.squid.orbit.feature.backup.domain

/**
 * How the backup is doing, in the only terms this feature actually has.
 *
 * ## What replaced what
 *
 * An earlier draft of this file was a sync engine: per-account revision
 * counters, a remote fingerprint, and seven states including "changes on both
 * devices". All of that answered a question Orbit does not ask. Drive here is
 * storage — the app uploads a whole ZIP and can download a whole ZIP, and it
 * never merges anything. With no merge there is no divergence, with no
 * divergence there is no conflict, and a screen reporting conflicts that cannot
 * happen is a screen teaching people to distrust it.
 *
 * So the state is four things, and each one has a different next action:
 * connect an account, take your first backup, nothing to do, or look at why the
 * last attempt failed.
 *
 * ## Why the failure outranks the success
 *
 * A backup that succeeded three weeks ago and has failed every night since is
 * *not* "backed up 3 weeks ago" — that phrasing is technically true and
 * practically a lie, because it reads as fine. The failure wins the headline
 * until a backup actually works again. Silent decay is the exact way backup
 * features betray people.
 */
enum class BackupHealth(val label: String) {
    /** No Google account connected, so there is nowhere for a backup to go. */
    NOT_CONNECTED("Not backed up"),

    /** Connected, but nothing has ever been uploaded from this device. */
    NEVER_BACKED_UP("No backup yet"),

    /** A backup exists and the last attempt worked. */
    BACKED_UP("Backed up"),

    /** The most recent attempt failed, whatever came before it. */
    LAST_ATTEMPT_FAILED("Last backup failed"),

    /**
     * Signed in, but Google will no longer issue a token for the Drive.
     *
     * Its own state rather than another failure message, because the action is
     * different and specific: nothing is broken and nothing is lost — the
     * person just has to say yes again. Burying that in "last backup failed"
     * next to a full disk and a flaky network sends them looking for a problem
     * that is not there.
     */
    NEEDS_REAUTH("Sign in again"),
}

data class BackupState(
    val health: BackupHealth,
    val lastBackupAt: Long? = null,
    val lastFailureAt: Long? = null,
    val lastFailureMessage: String? = null,
    val backupCount: Int = 0,
) {
    val label: String get() = health.label

    /** Whether the screen should be drawing attention to itself. */
    val needsAttention: Boolean
        get() = health == BackupHealth.LAST_ATTEMPT_FAILED ||
            health == BackupHealth.NOT_CONNECTED ||
            health == BackupHealth.NEEDS_REAUTH
}

/**
 * Works out the state from what this device recorded.
 *
 * A failure only counts as *the last* attempt if it happened at or after the
 * last success — otherwise it is an old failure that a later backup already
 * put right, and it has no business on the screen.
 */
fun backupStateFor(
    connected: Boolean,
    lastBackupAt: Long?,
    lastFailureAt: Long?,
    lastFailureMessage: String?,
    backupCount: Int = 0,
    reauthRequired: Boolean = false,
): BackupState {
    val failureIsCurrent = lastFailureAt != null &&
        (lastBackupAt == null || lastFailureAt >= lastBackupAt)

    val health = when {
        !connected -> BackupHealth.NOT_CONNECTED
        // Ahead of the generic failure: it is the more specific reading of the
        // same event, and the only one that tells the person what to do.
        failureIsCurrent && reauthRequired -> BackupHealth.NEEDS_REAUTH
        failureIsCurrent -> BackupHealth.LAST_ATTEMPT_FAILED
        lastBackupAt == null -> BackupHealth.NEVER_BACKED_UP
        else -> BackupHealth.BACKED_UP
    }

    return BackupState(
        health = health,
        lastBackupAt = lastBackupAt,
        lastFailureAt = lastFailureAt?.takeIf { failureIsCurrent },
        lastFailureMessage = lastFailureMessage?.takeIf { failureIsCurrent },
        backupCount = backupCount,
    )
}
