package com.squid.orbit.feature.backup.domain

/**
 * One backup as the cloud knows it.
 *
 * [createdAt] is the manifest's timestamp when the manifest has been read, and
 * falls back to the time encoded in the file name, and then to whatever the
 * store reports. That order matters: the manifest is the only one of the three a
 * person cannot change by renaming a file or a sync cannot change by touching
 * an mtime.
 */
data class StoredBackup(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val createdAt: Long,
)

/**
 * How many backups to keep.
 *
 * Deleting an old backup is the only thing in this feature that destroys
 * something, so it is a setting rather than a constant, the default is generous,
 * and [KEEP_ALL] exists because "never throw my backups away" is a completely
 * reasonable thing to want from a backup app.
 */
enum class BackupRetention(val keepCount: Int, val label: String) {
    KEEP_1(1, "Keep only the latest"),
    KEEP_3(3, "Keep the last 3"),
    KEEP_5(5, "Keep the last 5"),
    KEEP_10(10, "Keep the last 10"),
    KEEP_ALL(Int.MAX_VALUE, "Keep every backup"),
    ;

    companion object {
        val Default = KEEP_5

        fun fromKeepCount(count: Int): BackupRetention =
            entries.firstOrNull { it.keepCount == count } ?: Default
    }
}

/** What retention would do, stated before anything is deleted. */
data class RetentionPlan(
    val keep: List<StoredBackup>,
    val delete: List<StoredBackup>,
) {
    val deletedBytes: Long get() = delete.sumOf { it.sizeBytes }
    val deletesAnything: Boolean get() = delete.isNotEmpty()
}

/**
 * Decides which backups to delete after a new one has been uploaded.
 *
 * ## The order of operations
 *
 * This runs *after* the new backup is safely in the cloud and appears in
 * [backups] — never before. Deleting the oldest backup to make room and then
 * failing to upload the new one is the one sequence that leaves somebody with
 * strictly less than they started with, and it is depressingly easy to write by
 * accident.
 *
 * ## The rules
 *
 * - Only files whose names this app recognises are considered at all. A holiday
 *   photo zip that happens to sit in the same Drive folder is not Orbit's to
 *   delete, and a retention sweep that tidies up somebody's unrelated files is
 *   a catastrophe, not a feature.
 * - Newest first, by [StoredBackup.createdAt], with the name and then the id
 *   breaking ties — so two backups made in the same second do not swap places
 *   between two runs and get deleted at random.
 * - [protectedIds] survive regardless. That is how "the backup we are restoring
 *   from right now" stays alive.
 * - At least one backup always survives, whatever the count says. A policy that
 *   can empty the folder is not a retention policy, it is a delete button.
 */
fun planRetention(
    backups: List<StoredBackup>,
    policy: BackupRetention,
    protectedIds: Set<String> = emptySet(),
): RetentionPlan {
    val ours = backups.filter { BackupFormat.parseBackupFileName(it.name) != null }
    val theirs = backups - ours.toSet()

    val ordered = ours.sortedWith(
        compareByDescending<StoredBackup> { it.createdAt }
            .thenByDescending { it.name }
            .thenByDescending { it.id },
    )

    val limit = policy.keepCount.coerceAtLeast(1)
    val keep = mutableListOf<StoredBackup>()
    val delete = mutableListOf<StoredBackup>()

    for (backup in ordered) {
        when {
            keep.size < limit -> keep += backup
            backup.id in protectedIds -> keep += backup
            else -> delete += backup
        }
    }

    // Files we do not recognise are reported as kept rather than quietly
    // dropped from the plan, so anything reading this can see they were seen
    // and left alone.
    return RetentionPlan(keep = keep + theirs, delete = delete)
}
