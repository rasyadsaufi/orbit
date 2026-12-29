package com.squid.orbit.feature.backup.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.squid.orbit.feature.backup.domain.BackupModule
import com.squid.orbit.feature.backup.domain.BackupRetention
import com.squid.orbit.core.profile.DisplayName
import com.squid.orbit.feature.backup.domain.StoredBackup

/**
 * `orbit-backup.db` — what this device remembers about its own backups.
 *
 * A fourth database rather than a table inside one of the other three, for the
 * reason the other three are separate: this one is *about* the others. Putting
 * backup bookkeeping inside `orbit-money.db` would mean a backup archive
 * containing a record of itself, and a restore overwriting the very rows that
 * say what was restored.
 *
 * ## No sync state
 *
 * There is none, on purpose. Drive is storage: the app uploads a whole ZIP and
 * can download a whole ZIP, and it never merges anything. With nothing to merge
 * there is no divergence to track, so there are no revision counters and no
 * per-account baselines — three tables where an earlier draft had four.
 *
 * ## Nothing here is a secret
 *
 * No access token, no refresh token, no OAuth anything. The signed-in account's
 * credentials live with the system's credential store, which is what it is for;
 * this table holds an account id, an address to show on screen, and timestamps.
 * That is a deliberate boundary — a token written into a Room row is a token
 * that ends up in somebody's backup, and this feature's whole job is making
 * backups.
 */

/** How often an automatic backup runs, when automatic backups are on at all. */
enum class BackupFrequency(val label: String, val approximateDays: Int) {
    DAILY("Every day", 1),
    WEEKLY("Every week", 7),
    MONTHLY("Every month", 30),
}

/**
 * The module's preferences and its record of the last run. Exactly one row.
 *
 * Single-row table rather than DataStore, matching Money, Gym and Notes: the
 * whole app reads its settings from Room and there is no second persistence
 * mechanism anywhere in the project to reason about.
 */
@Immutable
@Entity(tableName = "backup_settings")
data class BackupSettings(
    @PrimaryKey val id: Long = RowId,

    val autoBackupEnabled: Boolean = false,
    val frequency: BackupFrequency = BackupFrequency.WEEKLY,

    /** Automatic backups wait for unmetered network. Manual ones never wait. */
    val wifiOnly: Boolean = true,
    val whileChargingOnly: Boolean = false,

    val includeMoney: Boolean = true,
    val includeGym: Boolean = true,
    val includeNotes: Boolean = true,

    /**
     * Whether note photos and videos go into the archive.
     *
     * Separate from [includeNotes] because media is almost all of the size. A
     * person on a small Drive quota can keep every note they have ever written
     * backed up daily and leave the videos out, and the restore screen will tell
     * them plainly that the notes came back without their attachments.
     */
    val includeNotesMedia: Boolean = true,

    val retentionKeepCount: Int = 5,

    /**
     * A random id generated once, on this install, identifying this device to
     * the sync engine.
     *
     * Not the IMEI, not the Android ID, not the advertising id, not anything
     * derived from the hardware or from the person. It exists to answer one
     * question — "did this backup come from this phone or another one" — and it
     * is thrown away when the app is uninstalled, which is exactly how long that
     * question is meaningful.
     */
    val deviceInstallId: String = "",

    val lastBackupAt: Long? = null,
    val lastBackupName: String? = null,
    val lastBackupSizeBytes: Long? = null,

    /**
     * The last failure, kept until the next success.
     *
     * A backup that has been quietly failing for six weeks is the failure mode
     * this whole feature exists to prevent, so the last error survives on the
     * settings row and the screen shows it until a backup actually works.
     */
    val lastFailureAt: Long? = null,
    val lastFailureMessage: String? = null,

    /**
     * Whether the last failure was Google declining to renew Drive access.
     *
     * Kept apart from the message because the screen acts on it: a revoked
     * grant wants a sign-in button, and every other failure wants an
     * explanation. Cleared by the next successful backup, like the rest of the
     * failure fields.
     */
    val reauthRequired: Boolean = false,

    /**
     * The name the Home screen greets its owner by.
     *
     * Here rather than in a module database because it belongs to the person,
     * not to Money, Gym or Notes — and here rather than in a preferences file
     * because this project keeps every setting in Room and has no second
     * persistence mechanism to reason about. Empty means "never configured",
     * which the greeting reads as [DisplayName.Default].
     */
    val displayName: String = "",
) {
    val retention: BackupRetention get() = BackupRetention.fromKeepCount(retentionKeepCount)

    /** What the greeting should actually say, falling back to the default. */
    val resolvedDisplayName: String get() = DisplayName.resolve(displayName)

    /** Which modules a backup taken right now would include. */
    val selectedModules: Set<BackupModule>
        get() = buildSet {
            if (includeMoney) add(BackupModule.MONEY)
            if (includeGym) add(BackupModule.GYM)
            if (includeNotes) add(BackupModule.NOTES)
        }

    companion object {
        const val RowId = 1L
    }
}

/**
 * An account backups have been sent to.
 *
 * Kept as a table rather than a single field so that signing into a second
 * account does not erase what this device knew about the first — switch back and
 * the sync state is still there, instead of reporting "never synced" over
 * backups that plainly exist.
 */
@Immutable
@Entity(tableName = "cloud_accounts")
data class CloudAccountRow(
    @PrimaryKey val accountId: String,
    /** Shown on screen so a person can see where their data is going. Nothing else. */
    val email: String? = null,
    val displayName: String? = null,
    val connectedAt: Long = 0L,
    val isActive: Boolean = false,
)

/**
 * The last listing this device saw, cached.
 *
 * So the Backups screen has something to show on a train. It is explicitly a
 * cache — the list is refreshed whenever the store can be reached, and nothing
 * destructive is ever decided from these rows alone.
 */
@Immutable
@Entity(tableName = "known_backups", primaryKeys = ["accountId", "backupId"])
data class KnownBackupRow(
    val accountId: String,
    val backupId: String,
    val name: String,
    val sizeBytes: Long,
    val createdAt: Long,
    /** From the manifest, once it has been read. Null until then. */
    val deviceInstallId: String? = null,
    val deviceLabel: String? = null,
    val seenAt: Long = 0L,
) {
    companion object {
        fun from(accountId: String, backup: StoredBackup, seenAt: Long): KnownBackupRow =
            KnownBackupRow(
                accountId = accountId,
                backupId = backup.id,
                name = backup.name,
                sizeBytes = backup.sizeBytes,
                createdAt = backup.createdAt,
                seenAt = seenAt,
            )
    }
}
