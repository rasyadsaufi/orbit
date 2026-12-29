package com.squid.orbit.feature.backup.data

import android.content.Context
import android.os.Build
import com.squid.orbit.feature.backup.domain.AppStamp
import com.squid.orbit.feature.backup.domain.BackupArchiver
import com.squid.orbit.feature.backup.domain.BackupFormat
import com.squid.orbit.feature.backup.domain.BackupManifest
import com.squid.orbit.feature.backup.domain.BackupModule
import com.squid.orbit.feature.backup.domain.BackupProgress
import com.squid.orbit.feature.backup.domain.BackupReader
import com.squid.orbit.feature.backup.domain.BackupRequest
import com.squid.orbit.feature.backup.domain.BackupRestorer
import com.squid.orbit.feature.backup.domain.BackupState
import com.squid.orbit.feature.backup.domain.backupStateFor
import com.squid.orbit.feature.backup.domain.CloudSignInRequiredException
import com.squid.orbit.feature.backup.domain.CloudStore
import com.squid.orbit.feature.backup.domain.DeviceStamp
import com.squid.orbit.core.profile.DisplayName
import com.squid.orbit.feature.backup.domain.MediaSource
import com.squid.orbit.feature.backup.domain.ModuleSource
import com.squid.orbit.feature.backup.domain.OpenBackup
import com.squid.orbit.feature.backup.domain.RestoreDestination
import com.squid.orbit.feature.backup.domain.RestorePlan
import com.squid.orbit.feature.backup.domain.RestoreResult
import com.squid.orbit.feature.backup.domain.StoredBackup
import com.squid.orbit.feature.backup.domain.buildRestorePlan
import com.squid.orbit.feature.gym.data.GymDatabase
import com.squid.orbit.feature.money.data.MoneyDatabase
import com.squid.orbit.feature.notes.data.NotesDatabase
import java.io.File
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The one place that knows how to take a backup and how to put one back.
 *
 * It owns the awkward parts: snapshotting three live databases, finding the
 * notes media on disk, deciding what the manifest should say, moving the archive
 * through whatever [CloudStore] is configured, and keeping the sync baseline
 * honest afterwards.
 *
 * ## It does not touch Money, Gym or Notes logic
 *
 * It opens their databases to snapshot them and to count rows, and it replaces
 * their files on restore. It never reads a transaction, a set or a note. The
 * only thing it knows about those modules is where their files are.
 *
 * ## Everything blocking runs off the main thread here
 *
 * [CloudStore] is deliberately a blocking interface — see its own notes — so the
 * dispatch happens once, in this class, rather than being scattered or forgotten.
 */
class BackupRepository(
    private val db: BackupDatabase,
    private val appContext: Context,
    private val storeFactory: (CloudAccountRow) -> CloudStore,
    private val storeOverride: () -> CloudStore? = { null },
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val dao: BackupDao = db.backupDao()

    /** The scratch area. Inside the app's own files, so nothing else can read it. */
    private val workDir: File get() = File(appContext.filesDir, "backup-work")

    private val notesMediaRoot: File get() = File(appContext.filesDir, BackupFormat.NotesMediaLocalDirectory)

    // ----------------------------------------------------------- observation

    val settings: Flow<BackupSettings> = dao.observeSettings(BackupSettings.RowId).map { it ?: BackupSettings() }

    val activeAccount: Flow<CloudAccountRow?> = dao.observeActiveAccount()

    /**
     * The headline the Data Backup screen shows, recomputed whenever the
     * settings, the account or the cached listing move.
     */
    @Suppress("OPT_IN_USAGE")
    val backupState: Flow<BackupState> = dao.observeActiveAccount().flatMapLatest { account ->
        if (account == null) {
            settings.map {
                backupStateFor(
                    connected = false,
                    lastBackupAt = it.lastBackupAt,
                    lastFailureAt = it.lastFailureAt,
                    lastFailureMessage = it.lastFailureMessage,
                )
            }
        } else {
            combine(settings, dao.observeKnownBackups(account.accountId)) { current, known ->
                backupStateFor(
                    connected = true,
                    lastBackupAt = current.lastBackupAt,
                    lastFailureAt = current.lastFailureAt,
                    lastFailureMessage = current.lastFailureMessage,
                    backupCount = known.size,
                    reauthRequired = current.reauthRequired,
                )
            }
        }
    }

    fun knownBackups(accountId: String): Flow<List<KnownBackupRow>> =
        dao.observeKnownBackups(accountId)

    // -------------------------------------------------------------- settings

    /**
     * Reads the settings row, creating it — and this install's device id — the
     * first time anything asks.
     */
    suspend fun currentSettings(): BackupSettings {
        dao.settings(BackupSettings.RowId)?.let { existing ->
            if (existing.deviceInstallId.isNotEmpty()) return existing
            val stamped = existing.copy(deviceInstallId = newInstallId())
            dao.upsertSettings(stamped)
            return stamped
        }
        val fresh = BackupSettings(deviceInstallId = newInstallId())
        dao.insertSettingsIfAbsent(fresh)
        return dao.settings(BackupSettings.RowId) ?: fresh
    }

    suspend fun updateSettings(transform: (BackupSettings) -> BackupSettings) {
        dao.upsertSettings(transform(currentSettings()))
    }

    /**
     * Sets the name the Home screen greets its owner by.
     *
     * A blank entry is ignored rather than stored, so clearing the field by
     * accident cannot silently replace a perfectly good name with nothing.
     */
    suspend fun setDisplayName(raw: String) {
        if (!DisplayName.isStorable(raw)) return
        updateSettings { it.copy(displayName = DisplayName.sanitise(raw)) }
    }

    // -------------------------------------------------------------- accounts

    suspend fun connectAccount(id: String, email: String?, displayName: String?) {
        dao.upsertAccount(
            CloudAccountRow(
                accountId = id,
                email = email,
                displayName = displayName,
                connectedAt = now(),
                isActive = true,
            ),
        )
        dao.makeActive(id)
        forgetStore()
    }

    /**
     * Forgets the connection, and nothing else.
     *
     * The cached listing for that account stays: signing out is not a request to
     * delete anything, and coming back to find the app has no idea your backups
     * exist is alarming in a way that helps nobody.
     */
    suspend fun disconnectAccount() {
        dao.clearActiveAccount()
        forgetStore()
    }

    /**
     * Signs out of the current account and removes what this device knew about
     * it — including the cached listing.
     *
     * Nothing in Drive is touched. The backups stay exactly where they are, and
     * signing back in finds them again.
     */
    suspend fun forgetAccount(accountId: String) {
        dao.forgetKnownBackups(accountId)
        dao.forgetAccount(accountId)
        forgetStore()
    }

    private fun forgetStore() {
        cachedStore = null
        cachedAccountId = null
    }

    // ------------------------------------------------------------- listing

    /** Refreshes the cached listing from the store. Returns what the store said. */
    suspend fun refresh(): List<StoredBackup> = withContext(Dispatchers.IO) {
        val store = requireStore()
        val account = store.account() ?: return@withContext emptyList()
        val backups = store.list()

        dao.upsertKnownBackups(backups.map { KnownBackupRow.from(account.id, it, now()) })
        // Room would generate `NOT IN ()` for an empty list, which SQLite
        // refuses outright — so the empty case is its own statement.
        if (backups.isEmpty()) {
            dao.forgetKnownBackups(account.id)
        } else {
            dao.pruneKnownBackups(account.id, backups.map { it.id })
        }
        backups
    }

    // -------------------------------------------------------------- backing up

    private val _backupTransfer = MutableStateFlow<BackupTransfer?>(null)
    val backupTransfer = _backupTransfer.asStateFlow()

    /** Manual and scheduled backups share the same archive and transfer path. */
    suspend fun backUpNow(
        progress: BackupProgress = BackupProgress.Ignore,
        isCancelled: () -> Boolean = { false },
    ): BackupOutcome = backupLock.withLock {
        runBackup(progress, isCancelled)
    }

    /**
     * One backup at a time, across the whole process.
     *
     * The ViewModel already refuses a second tap, but it does not know about
     * the WorkManager worker, and the worker does not know about the screen.
     * Two of them archiving at once would share the same scratch folder and the
     * same database snapshots, and the one that finished second would upload a
     * ZIP assembled from files the first one had already deleted.
     *
     * A mutex rather than a "busy" flag, so the second caller waits and then
     * takes a real backup instead of silently getting nothing — which for a
     * *manual* Back up now would look exactly like a backup that worked.
     */
    private val backupLock = Mutex()

    private suspend fun runBackup(
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ): BackupOutcome = withContext(Dispatchers.IO) {
        val current = currentSettings()
        val staging = File(workDir, "outgoing").apply { deleteRecursively(); mkdirs() }
        val archiveFile = File(staging, "archive.zip")
        val job = currentCoroutineContext()
        val cancelled = { !job.isActive || isCancelled() }
        var stage = BackupStage.CONNECTING
        fun begin(next: BackupStage, total: Long = 0) {
            stage = next
            _backupTransfer.value = BackupTransfer(next, if (next == BackupStage.FINALIZING) total else 0, total)
            android.util.Log.i("OrbitBackup", "Stage: ${next.label}")
        }

        try {
            begin(BackupStage.CONNECTING)
            /*
             * Inside the try on purpose. Resolving the destination is where a
             * revoked Drive grant shows up, and a failure thrown above this
             * point would never reach [recordFailure] — so an automatic backup
             * would stop working and the screen would go on showing the last
             * success as if nothing had happened.
             */
            val store = requireStore()
            val account = store.account()
                ?: throw CloudSignInRequiredException("Sign in with Google to back up")

            begin(BackupStage.SNAPSHOT)
            val modules = snapshotModules(current, staging)
            val media = if (current.includeNotes && current.includeNotesMedia) {
                collectNotesMedia()
            } else {
                emptyList()
            }

            val createdAt = now()
            val offset = TimeZone.getDefault().getOffset(createdAt) / 60_000

            begin(BackupStage.ARCHIVING)
            val manifest = archiveFile.outputStream().use { out ->
                BackupArchiver.write(
                    request = BackupRequest(
                        modules = modules,
                        media = media,
                        app = appStamp(),
                        device = DeviceStamp(current.deviceInstallId, deviceLabel()),
                        createdAt = createdAt,
                        offsetMinutes = offset,
                        displayName = current.displayName.takeIf { it.isNotBlank() },
                    ),
                    sink = out,
                    progress = progress,
                    isCancelled = cancelled,
                )
            }

            val name = BackupFormat.backupFileName(createdAt, offset)
            val breakdown = runCatching { archiveBreakdown(archiveFile) }.getOrDefault("breakdown unavailable")
            android.util.Log.i("OrbitBackup", "ZIP bytes=${archiveFile.length()}, $breakdown")
            begin(BackupStage.UPLOADING, archiveFile.length())
            val stored = store.upload(name, archiveFile, { done, total ->
                _backupTransfer.value = BackupTransfer(BackupStage.UPLOADING, done, total)
                progress.onProgress(done, total)
            }, cancelled)
            begin(BackupStage.FINALIZING, archiveFile.length())

            recordSuccess(account.id, current, stored, manifest)

            BackupOutcome(stored, manifest)
        } catch (e: Throwable) {
            if (e !is com.squid.orbit.feature.backup.domain.BackupCancelledException &&
                e !is kotlinx.coroutines.CancellationException
            ) {
                android.util.Log.w("OrbitBackup", "Failed during ${stage.label} (${e.javaClass.simpleName})")
                recordFailure(e, stage)
            }
            throw e
        } finally {
            _backupTransfer.value = null
            staging.deleteRecursively()
        }
    }

    private suspend fun snapshotModules(
        settings: BackupSettings,
        staging: File,
    ): List<ModuleSource> = buildList {
        if (settings.includeMoney) {
            val database = MoneyDatabase.get(appContext)
            add(
                ModuleSource(
                    module = BackupModule.MONEY,
                    file = DatabaseSnapshot.capture(database, File(staging, BackupModule.MONEY.databaseName)),
                    schemaVersion = database.openHelper.writableDatabase.version.also {
                        check(it == BackupModule.MONEY.currentSchemaVersion) { "Backup schema mismatch for MONEY" }
                    },
                    counts = DatabaseSnapshot.countRows(database, MoneyCountTables),
                ),
            )
        }
        if (settings.includeGym) {
            val database = GymDatabase.get(appContext)
            add(
                ModuleSource(
                    module = BackupModule.GYM,
                    file = DatabaseSnapshot.capture(database, File(staging, BackupModule.GYM.databaseName)).also {
                        NightfallBackup.capture(appContext, it)
                    },
                    schemaVersion = database.openHelper.writableDatabase.version.also {
                        check(it == BackupModule.GYM.currentSchemaVersion) { "Backup schema mismatch for GYM" }
                    },
                    counts = DatabaseSnapshot.countRows(database, GymCountTables),
                ),
            )
        }
        if (settings.includeNotes) {
            val database = NotesDatabase.get(appContext)
            add(
                ModuleSource(
                    module = BackupModule.NOTES,
                    file = DatabaseSnapshot.capture(database, File(staging, BackupModule.NOTES.databaseName)).also { snapshot ->
                        NightfallBackup.open(snapshot).use { db ->
                            db.execSQL("CREATE TABLE orbit_note_locks (id INTEGER PRIMARY KEY)")
                            for (id in com.squid.orbit.feature.notes.ui.lockIds(appContext))
                                db.execSQL("INSERT INTO orbit_note_locks VALUES (?)", arrayOf(id))
                        }
                    },
                    schemaVersion = database.openHelper.writableDatabase.version.also {
                        check(it == BackupModule.NOTES.currentSchemaVersion) { "Backup schema mismatch for NOTES" }
                    },
                    counts = DatabaseSnapshot.countRows(database, NotesCountTables),
                ),
            )
        }
    }

    /**
     * Every file under `notes_media`, as a path relative to that root.
     *
     * Walked from the filesystem rather than read from the attachments table on
     * purpose: a file the table has forgotten is still the user's photo, and a
     * backup is the wrong moment to be opinionated about tidiness.
     */
    private fun collectNotesMedia(): List<MediaSource> {
        val root = notesMediaRoot
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown()
            .filter { it.isFile }
            .mapNotNull { file ->
                val relative = file.relativeToOrNull(root)?.invariantSeparatorsPath ?: return@mapNotNull null
                MediaSource(relativePath = relative, file = file)
            }
            .toList()
    }

    private suspend fun recordSuccess(
        accountId: String,
        settings: BackupSettings,
        stored: StoredBackup,
        manifest: BackupManifest,
    ) {
        dao.upsertSettings(
            settings.copy(
                lastBackupAt = manifest.createdAt,
                lastBackupName = stored.name,
                lastBackupSizeBytes = stored.sizeBytes,
                lastFailureAt = null,
                lastFailureMessage = null,
                reauthRequired = false,
            ),
        )

        dao.upsertKnownBackups(
            listOf(
                KnownBackupRow.from(accountId, stored, now()).copy(
                    deviceInstallId = manifest.device.installId,
                    deviceLabel = manifest.device.label,
                ),
            ),
        )
    }

    private suspend fun recordFailure(error: Throwable, stage: BackupStage) {
        // The message, never the contents. Nothing from a note, a transaction or
        // a token goes anywhere near this row.
        val message = "${stage.label}: ${error.message ?: error.javaClass.simpleName}".take(200)
        updateSettings {
            it.copy(
                lastFailureAt = now(),
                lastFailureMessage = message,
                reauthRequired = error is CloudSignInRequiredException,
            )
        }
    }

    /**
     * Deletes one backup, on the person's explicit say-so.
     *
     * The cached row is removed only after the store confirms, so a delete that
     * failed leaves the list honest rather than hiding a file that is still
     * there.
     */
    suspend fun deleteBackup(backupId: String) = withContext(Dispatchers.IO) {
        val store = requireStore()
        store.delete(backupId)
        dao.activeAccount()?.let { dao.forgetKnownBackup(it.accountId, backupId) }
        Unit
    }

    // -------------------------------------------------------------- restoring

    /**
     * Downloads a backup and works out what restoring it would do.
     *
     * Nothing is written to the app's data here. The returned plan is what the
     * confirmation screen shows, and the downloaded file stays in scratch until
     * [restore] is called with that same plan or the screen is left.
     */
    suspend fun prepareRestore(
        backupId: String,
        progress: BackupProgress = BackupProgress.Ignore,
        isCancelled: () -> Boolean = { false },
    ): PreparedRestore = withContext(Dispatchers.IO) {
        val store = requireStore()
        val incoming = File(workDir, "incoming").apply { deleteRecursively(); mkdirs() }
        val file = File(incoming, "backup.zip")

        store.download(backupId, file, progress, isCancelled)
        val open = BackupReader.open(file, progress, isCancelled)

        /*
         * Everything the archive actually holds is ticked to begin with — not
         * whatever this device happens to have set for *taking* backups. Those
         * are different questions: a person restoring onto a new phone wants
         * what is in the ZIP, and pre-ticking from a fresh install's defaults
         * would quietly leave a module behind on the screen they are least
         * likely to read carefully.
         */
        PreparedRestore(
            backupId = backupId,
            open = open,
            plan = buildRestorePlan(
                manifest = open.manifest,
                inventory = open.inventory,
                selection = open.manifest.knownModules.toSet(),
            ),
        )
    }

    /** Re-plans a prepared restore with a different tick-box selection. */
    fun replan(prepared: PreparedRestore, selection: Set<BackupModule>): PreparedRestore =
        prepared.copy(
            plan = buildRestorePlan(prepared.open.manifest, prepared.open.inventory, selection),
        )

    /**
     * Carries out a prepared restore.
     *
     * The caller must close the module databases first — see [BackupRestorer] —
     * which in this app means the graphs are reset around this call.
     */
    suspend fun restore(
        prepared: PreparedRestore,
        progress: BackupProgress = BackupProgress.Ignore,
        isCancelled: () -> Boolean = { false },
    ): RestoreResult = backupLock.withLock {
        runRestore(prepared, progress, isCancelled)
    }

    /**
     * Shares [backupLock] with the backup on purpose.
     *
     * A restore closes the three module databases and replaces their files. A
     * backup running at that moment would be snapshotting those same files
     * through a handle that is about to become meaningless, and would then
     * upload the result as if it meant something. They are the two operations
     * that must never overlap, so they take the same lock.
     */
    private suspend fun runRestore(
        prepared: PreparedRestore,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ): RestoreResult = withContext(Dispatchers.IO) {
        /*
         * Replacing a database file that SQLite still has open is undefined on
         * every platform, so the three module databases are closed first. They
         * are not reopened here: Room's singletons would hand out the closed
         * instance, so the app restarts immediately afterwards and everything
         * comes back against the restored files. That restart is the honest
         * cost of an in-place restore, and it is why the screen says so before
         * you agree to it rather than after.
         */
        closeModuleDatabases()

        val result = BackupRestorer.restore(
            archive = prepared.open.file,
            plan = prepared.plan,
            destination = destination(),
            workDir = workDir,
            progress = progress,
            isCancelled = isCancelled,
        )

        /*
         * The greeting comes back with the data. It is written after the
         * restore rather than as part of it, because it lives in
         * orbit-backup.db — the one database a backup deliberately does not
         * contain — and an app that restores two years of transactions and
         * still calls you "Owner" has got the small thing wrong.
         *
         * Only ever set, never cleared: an older archive carries no name, and
         * that is not a reason to forget the one on this phone.
         */
        prepared.open.manifest.displayName
            ?.takeIf { DisplayName.isStorable(it) }
            ?.let { restored -> updateSettings { it.copy(displayName = DisplayName.sanitise(restored)) } }

        File(workDir, "incoming").deleteRecursively()
        result
    }

    /** Drops anything left in scratch. Safe to call at any time. */
    suspend fun discardScratch() = withContext(Dispatchers.IO) {
        workDir.deleteRecursively()
        Unit
    }

    /**
     * Closes Money, Gym and Notes.
     *
     * Only their `close()` is called — nothing in those modules is modified, and
     * nothing here reads a row from any of them.
     */
    private fun closeModuleDatabases() {
        runCatching { MoneyDatabase.get(appContext).close() }
        runCatching { GymDatabase.get(appContext).close() }
        runCatching { NotesDatabase.get(appContext).close() }
    }

    private fun destination(): RestoreDestination = object : RestoreDestination {
        override fun prepareExtras(staged: Map<BackupModule, File>): () -> Unit {
            val gym = staged[BackupModule.GYM]?.let { NightfallBackup.prepare(appContext, it) }
            val locks = staged[BackupModule.NOTES]?.let { snapshot ->
                NightfallBackup.open(snapshot).use { db ->
                    val ids = mutableSetOf<String>()
                    db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='orbit_note_locks'", null).use {
                        if (!it.moveToFirst()) return@let null
                    }
                    db.rawQuery("SELECT id FROM orbit_note_locks", null).use {
                        while (it.moveToNext()) ids.add(it.getLong(0).toString())
                    }
                    db.execSQL("DROP TABLE orbit_note_locks")
                    ids
                }
            }
            return {
                val prefs = appContext.getSharedPreferences("notes_workspace", 0)
                val old = prefs.getStringSet("locked", emptySet())
                try {
                    if (locks != null) check(prefs.edit().putStringSet("locked", locks).commit())
                    gym?.invoke()
                } catch (e: Exception) {
                    if (locks != null) prefs.edit().putStringSet("locked", old).commit()
                    throw e
                }
            }
        }

        override fun databaseFile(module: BackupModule): File =
            appContext.getDatabasePath(module.databaseName)

        override val notesMediaRoot: File get() = this@BackupRepository.notesMediaRoot
    }

    // ----------------------------------------------------------------- bits

    /**
     * The destination for the account that is connected right now.
     *
     * Built per account and cached, because a [CloudStore] looks up the Drive
     * folder on first use and there is no sense paying for that on every call.
     * Switching account throws the old one away rather than reusing it, which
     * is the whole reason the cache is keyed.
     */
    private suspend fun requireStore(): CloudStore {
        storeOverride()?.let { return it }
        val account = dao.activeAccount()
            ?: throw CloudSignInRequiredException("Sign in with Google to back up")
        cachedStore?.takeIf { cachedAccountId == account.accountId }?.let { return it }
        return storeFactory(account).also {
            cachedStore = it
            cachedAccountId = account.accountId
        }
    }

    @Volatile
    private var cachedStore: CloudStore? = null

    @Volatile
    private var cachedAccountId: String? = null

    private fun appStamp(): AppStamp {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
        return AppStamp(
            packageName = appContext.packageName,
            versionCode = code,
            versionName = info.versionName.orEmpty(),
        )
    }

    /**
     * `Pixel 7`, or whatever the maker put there.
     *
     * Model and manufacturer only — the two things that let a person recognise
     * which of their own phones took a backup. No serial, no id, nothing that
     * follows them between apps.
     */
    private fun deviceLabel(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        return when {
            model.isEmpty() -> manufacturer.ifEmpty { "Android device" }
            model.startsWith(manufacturer, ignoreCase = true) -> model
            manufacturer.isEmpty() -> model
            else -> "$manufacturer $model"
        }
    }

    private fun newInstallId(): String = UUID.randomUUID().toString().replace("-", "")

    private companion object {
        val MoneyCountTables = listOf("accounts", "transactions", "budgets", "categories")
        val GymCountTables = listOf("workout_sessions", "exercises", "programs", "food_logs")
        /*
         * `pdf_annotations` is counted; `pdf_doc_state` is not.
         *
         * The manifest's counts are what a restore screen shows a person to
         * answer "is my work in here" — so a document's marks belong in it, and
         * a remembered scroll position does not. One is content, the other is
         * where the user happened to be looking.
         */
        val NotesCountTables =
            listOf("notes", "channels", "attachments", "events", "pdf_annotations")
    }
}

/** What a successful backup produced. */
data class BackupOutcome(
    val stored: StoredBackup,
    val manifest: BackupManifest,
)

/** A downloaded, verified backup and what restoring it would do. */
data class PreparedRestore(
    val backupId: String,
    val open: OpenBackup,
    val plan: RestorePlan,
)
