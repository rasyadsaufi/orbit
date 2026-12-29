package com.squid.orbit.feature.backup.domain

/**
 * Deciding what a restore will do — before it does any of it.
 *
 * ## Why this is a separate, pure step
 *
 * A restore overwrites a person's real financial history, their training log and
 * their notes. There is exactly one moment at which that is reversible: before
 * it starts. So the whole decision — is this archive readable, was it made by a
 * newer Orbit, which modules are actually in it, do the checksums match, how
 * many photos are missing — is computed first, as data, from a manifest and an
 * inventory, with no file handles and no side effects. The screen shows it, the
 * person agrees to it, and only then does anything get written.
 *
 * A plan that says "restore Money and Notes, 2 of 412 photos are missing from
 * this backup" is something a person can consent to. A progress bar that
 * discovers the same fact at 60% is not.
 */

/** What a scan of the archive actually found at one path. */
data class ArchiveEntryInfo(
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
)

/**
 * Everything a scan of an archive found, by path.
 *
 * Note what restore does *not* do with this: it never walks the archive and
 * extracts what it finds. It extracts exactly the paths the manifest lists, and
 * every one of those has already been through [BackupFormat.isSafeArchivePath]
 * during parsing. An archive can therefore contain any entry it likes — a
 * `../../` traversal, a symlink, a 40GB zip bomb — and none of it is ever
 * written, because nothing asked for it.
 */
data class ArchiveInventory(val entries: Map<String, ArchiveEntryInfo>) {

    operator fun get(path: String): ArchiveEntryInfo? = entries[path]

    /**
     * Paths in the archive that the manifest does not mention.
     *
     * Reported for diagnostics only. These are never extracted.
     */
    fun unlistedPaths(manifest: BackupManifest): List<String> {
        val listed = buildSet {
            add(BackupFormat.ManifestFileName)
            manifest.modules.forEach { add(it.path) }
            manifest.media.forEach { add(it.path) }
        }
        return entries.keys.filterNot { it in listed }.sorted()
    }

    companion object {
        val Empty = ArchiveInventory(emptyMap())

        fun of(entries: List<ArchiveEntryInfo>): ArchiveInventory =
            ArchiveInventory(entries.associateBy { it.path })
    }
}

/** Why one module cannot be restored from this archive. */
sealed interface ModuleProblem {

    /** The manifest does not list it — this backup simply does not contain it. */
    data object NotInBackup : ModuleProblem

    /**
     * The backup's schema is ahead of this build.
     *
     * Older is fine and deliberately allowed: Room migrates forward when the
     * restored file is opened, and every migration in this project is
     * non-destructive. Newer is refused, because migrating *backwards* means
     * discarding columns that this build does not know exist, and a restore is
     * not allowed to quietly drop the user's data to make a file fit.
     */
    data class NewerSchema(val found: Int, val supported: Int) : ModuleProblem

    /** The manifest lists a file the archive does not contain. */
    data class FileMissing(val path: String) : ModuleProblem

    /** The file is there, but it is not the length the manifest recorded. */
    data class SizeMismatch(val path: String, val expected: Long, val found: Long) : ModuleProblem

    /** The right length, the wrong bytes. A half-synced or damaged file. */
    data class Corrupt(val path: String) : ModuleProblem

    /** The whole archive is in a layout this build does not understand. */
    data object UnreadableFormat : ModuleProblem
}

/** One module's line on the restore screen. */
data class ModulePlan(
    val module: BackupModule,
    val entry: ModuleEntry?,
    val selected: Boolean,
    val problem: ModuleProblem?,
) {
    /** Present, intact, and within this build's schema range. */
    val restorable: Boolean get() = problem == null && entry != null

    /** Restorable *and* asked for. */
    val willRestore: Boolean get() = selected && restorable

    /** Row counts to show beside the module, e.g. `812 transactions`. */
    val counts: Map<String, Long> get() = entry?.counts.orEmpty()
}

/**
 * Notes media, checked the same way as everything else — but not fatal.
 *
 * A missing or damaged photo is not a reason to refuse to restore two years of
 * notes. The note survives, its attachment does not, and the person is told
 * exactly how many before they agree to anything. Refusing the whole restore
 * over one corrupt thumbnail would be the app protecting its own tidiness at the
 * user's expense.
 */
data class MediaPlan(
    val intact: List<MediaEntry> = emptyList(),
    val missing: List<MediaEntry> = emptyList(),
    val damaged: List<MediaEntry> = emptyList(),
) {
    val total: Int get() = intact.size + missing.size + damaged.size
    val lostCount: Int get() = missing.size + damaged.size
    val intactBytes: Long get() = intact.sumOf { it.sizeBytes }
    val isComplete: Boolean get() = lostCount == 0

    companion object {
        val None = MediaPlan()
    }
}

/** Why the restore cannot proceed at all. */
sealed interface RestoreBlocker {

    /** Written by a newer Orbit, in a layout this build has never seen. */
    data class NewerFormat(val found: Int, val supported: Int) : RestoreBlocker

    /** The person has not ticked anything yet. */
    data object NothingSelected : RestoreBlocker

    /** Everything ticked turned out to be missing, damaged or too new. */
    data object NothingRestorable : RestoreBlocker
}

enum class RestoreReadiness {
    /** Everything selected is present and intact. */
    READY,

    /** It can go ahead, but something will not come back. */
    PARTIAL,

    /** Nothing will happen. */
    BLOCKED,
}

data class RestorePlan(
    val manifest: BackupManifest,
    val modules: List<ModulePlan>,
    val media: MediaPlan,
    val blockers: List<RestoreBlocker>,
) {
    val canRestore: Boolean get() = blockers.isEmpty()

    val restoring: List<BackupModule> get() = modules.filter { it.willRestore }.map { it.module }

    /** Modules the person could tick — the rest are shown disabled, with a reason. */
    val selectable: List<BackupModule> get() = modules.filter { it.restorable }.map { it.module }

    /** Anything ticked that will not come back, and anything that cannot be ticked. */
    val problems: List<ModulePlan>
        get() = modules.filter { it.entry != null && it.problem != null }

    val readiness: RestoreReadiness
        get() = when {
            !canRestore -> RestoreReadiness.BLOCKED
            problems.isNotEmpty() || !media.isComplete -> RestoreReadiness.PARTIAL
            else -> RestoreReadiness.READY
        }

    /** Bytes that will actually be written, for the progress bar to mean something. */
    val bytesToRestore: Long
        get() = modules.filter { it.willRestore }.sumOf { it.entry?.sizeBytes ?: 0L } +
            if (restoring.contains(BackupModule.NOTES)) media.intactBytes else 0L
}

/**
 * Builds the plan from a parsed manifest and a scan of the archive.
 *
 * Pure, and deliberately so: everything that decides whether data gets
 * overwritten is decided here, where it can be tested exhaustively, rather than
 * inside a loop that is already writing files.
 *
 * [inventory] is what the archive really contains, with each entry's size and
 * digest as computed by reading it. Passing [ArchiveInventory.Empty] yields the
 * plan for "the manifest says this, and none of it is there", which is the
 * correct answer for a truncated download.
 */
fun buildRestorePlan(
    manifest: BackupManifest,
    inventory: ArchiveInventory,
    selection: Set<BackupModule> = BackupModule.entries.toSet(),
    supportedFormatVersion: Int = BackupFormat.FormatVersion,
): RestorePlan {
    val formatIsTooNew = manifest.formatVersion > supportedFormatVersion

    val modules = BackupModule.entries.map { module ->
        val entry = manifest.entryFor(module)
        ModulePlan(
            module = module,
            entry = entry,
            selected = module in selection,
            problem = when {
                formatIsTooNew -> ModuleProblem.UnreadableFormat
                entry == null -> ModuleProblem.NotInBackup
                else -> problemWith(entry, module, inventory)
            },
        )
    }

    val notesWillRestore = modules.any { it.module == BackupModule.NOTES && it.willRestore }
    val media = if (notesWillRestore) mediaPlanFor(manifest, inventory) else MediaPlan.None

    val blockers = buildList {
        if (formatIsTooNew) {
            add(RestoreBlocker.NewerFormat(manifest.formatVersion, supportedFormatVersion))
        }
        if (selection.isEmpty()) {
            add(RestoreBlocker.NothingSelected)
        } else if (modules.none { it.willRestore }) {
            add(RestoreBlocker.NothingRestorable)
        }
    }

    return RestorePlan(manifest = manifest, modules = modules, media = media, blockers = blockers)
}

private fun problemWith(
    entry: ModuleEntry,
    module: BackupModule,
    inventory: ArchiveInventory,
): ModuleProblem? {
    if (entry.schemaVersion > module.currentSchemaVersion) {
        return ModuleProblem.NewerSchema(entry.schemaVersion, module.currentSchemaVersion)
    }
    val found = inventory[entry.path] ?: return ModuleProblem.FileMissing(entry.path)
    if (found.sizeBytes != entry.sizeBytes) {
        return ModuleProblem.SizeMismatch(entry.path, entry.sizeBytes, found.sizeBytes)
    }
    if (!Checksums.matches(entry.sha256, found.sha256)) {
        return ModuleProblem.Corrupt(entry.path)
    }
    return null
}

private fun mediaPlanFor(manifest: BackupManifest, inventory: ArchiveInventory): MediaPlan {
    val intact = mutableListOf<MediaEntry>()
    val missing = mutableListOf<MediaEntry>()
    val damaged = mutableListOf<MediaEntry>()
    for (entry in manifest.media) {
        val found = inventory[entry.path]
        when {
            found == null -> missing += entry
            found.sizeBytes != entry.sizeBytes -> damaged += entry
            !Checksums.matches(entry.sha256, found.sha256) -> damaged += entry
            else -> intact += entry
        }
    }
    return MediaPlan(intact = intact, missing = missing, damaged = damaged)
}
