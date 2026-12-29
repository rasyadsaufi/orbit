package com.squid.orbit.feature.backup.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.squid.orbit.feature.backup.data.AutoBackupScheduler
import com.squid.orbit.feature.backup.data.BackupFrequency
import com.squid.orbit.feature.backup.data.BackupGraph
import com.squid.orbit.feature.backup.data.BackupRepository
import com.squid.orbit.feature.backup.data.BackupSettings
import com.squid.orbit.feature.backup.data.CloudAccountRow
import com.squid.orbit.feature.backup.data.KnownBackupRow
import com.squid.orbit.feature.backup.data.PreparedRestore
import com.squid.orbit.feature.backup.domain.BackupCancelledException
import com.squid.orbit.feature.backup.domain.BackupModule
import com.squid.orbit.feature.backup.domain.BackupProgress
import com.squid.orbit.feature.backup.data.drive.AuthorizationStep
import com.squid.orbit.feature.backup.data.drive.GoogleDriveAuth
import com.squid.orbit.feature.backup.data.drive.SignInCancelledException
import com.squid.orbit.feature.backup.domain.BackupHealth
import com.squid.orbit.feature.backup.domain.BackupState
import com.squid.orbit.feature.backup.domain.CloudAccount
import com.squid.orbit.feature.backup.domain.RestoreResult
import com.squid.orbit.feature.backup.domain.formatBytes
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The long-running thing currently happening, if any. */
enum class BackupJob(val label: String) {
    SIGNING_IN("Signing in"),
    BACKING_UP("Backing up"),
    REFRESHING("Checking"),
    PREPARING("Checking this backup"),
    RESTORING("Restoring"),
    DELETING("Deleting"),
}

/** One line of feedback. Mirrors `NotesNotice`. */
@Immutable
data class BackupNotice(val message: String, val isError: Boolean = false)

@Immutable
data class BackupUiState(
    val ready: Boolean = false,
    val settings: BackupSettings = BackupSettings(),
    val account: CloudAccountRow? = null,
    val backupState: BackupState = BackupState(BackupHealth.NOT_CONNECTED),
    val backups: List<KnownBackupRow> = emptyList(),
    val googleConfigured: Boolean = true,
) {
    val signedIn: Boolean get() = account != null
}

/**
 * State for every backup screen.
 *
 * One ViewModel for the whole module, scoped to the nav graph — the same shape
 * Money, Gym and Notes use — so the settings screen, the list and the restore
 * confirmation are all looking at one truth. It matters more here than
 * elsewhere: a restore screen showing a plan built against a backup the list has
 * since refreshed away is exactly the kind of thing that ends badly.
 *
 * ## Progress is a number, not a spinner
 *
 * A backup can take a minute. An indeterminate spinner for a minute is
 * indistinguishable from a hang, and the difference matters because the person
 * is deciding whether to close the app during it. So [progress] is a real
 * fraction wherever the underlying work can report one.
 */
class BackupViewModel(private val repo: BackupRepository) : ViewModel() {

    @Suppress("OPT_IN_USAGE")
    val state: StateFlow<BackupUiState> = repo.activeAccount.flatMapLatest { account ->
        combine(
            repo.settings,
            repo.backupState,
            account?.let { repo.knownBackups(it.accountId) } ?: flowOf(emptyList()),
        ) { settings, backupState, backups ->
            BackupUiState(
                ready = true,
                settings = settings,
                account = account,
                backupState = backupState,
                backups = backups,
                googleConfigured = BackupGraph.isGoogleConfigured,
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = BackupUiState(),
    )

    private val _job = MutableStateFlow<BackupJob?>(null)
    val job: StateFlow<BackupJob?> = _job.asStateFlow()

    /** 0f..1f while something is transferring, null when there is nothing to show. */
    private val _progress = MutableStateFlow<Float?>(null)
    val progress: StateFlow<Float?> = _progress.asStateFlow()
    val backupTransfer = repo.backupTransfer

    private val _notice = MutableStateFlow<BackupNotice?>(null)
    val notice: StateFlow<BackupNotice?> = _notice.asStateFlow()

    /** The downloaded, checked backup the restore screen is asking about. */
    private val _prepared = MutableStateFlow<PreparedRestore?>(null)
    val prepared: StateFlow<PreparedRestore?> = _prepared.asStateFlow()

    /** Set once a restore has actually replaced files. The screen restarts the app. */
    private val _restoreFinished = MutableStateFlow<RestoreResult?>(null)
    val restoreFinished: StateFlow<RestoreResult?> = _restoreFinished.asStateFlow()

    /**
     * The consent screen Google wants shown, when it wants one.
     *
     * A `PendingIntent` rather than anything this class can launch itself: only
     * an Activity can show it, so the screen collects this, launches it, and
     * hands the result back through [onConsentResult].
     */
    private val _consentRequest = MutableStateFlow<PendingIntent?>(null)
    val consentRequest: StateFlow<PendingIntent?> = _consentRequest.asStateFlow()

    private var running: Job? = null
    private var cancelRequested = false

    // ------------------------------------------------------------- settings

    fun setAutoBackup(enabled: Boolean) = edit { it.copy(autoBackupEnabled = enabled) }

    fun setFrequency(frequency: BackupFrequency) = edit { it.copy(frequency = frequency) }

    fun setWifiOnly(enabled: Boolean) = edit { it.copy(wifiOnly = enabled) }

    fun setWhileChargingOnly(enabled: Boolean) = edit { it.copy(whileChargingOnly = enabled) }


    fun setIncludeNotesMedia(enabled: Boolean) = edit { it.copy(includeNotesMedia = enabled) }

    /**
     * Sets the name Home greets its owner by.
     *
     * Goes through the repository rather than [edit] so the blank-entry guard
     * lives in one place — the Home greeting and a restore both read the same
     * field, and only one of them has a screen to validate on.
     */
    fun setDisplayName(raw: String) {
        viewModelScope.launch { repo.setDisplayName(raw) }
    }

    /**
     * Turning a module off is allowed to leave nothing selected only up to a
     * point: a backup of nothing is not a backup, so the last one stays on.
     */
    fun setInclude(module: BackupModule, enabled: Boolean) = edit { current ->
        val next = when (module) {
            BackupModule.MONEY -> current.copy(includeMoney = enabled)
            BackupModule.GYM -> current.copy(includeGym = enabled)
            BackupModule.NOTES -> current.copy(includeNotes = enabled)
        }
        if (next.selectedModules.isEmpty()) current else next
    }

    /**
     * Applies a settings change and re-applies the schedule in the same breath.
     *
     * Together on purpose. The usual way automatic backup goes wrong is a
     * worker left running against a preference somebody turned off weeks ago,
     * and the way that happens is scheduling being a separate call somebody
     * forgot at one of six call sites.
     */
    private fun edit(transform: (BackupSettings) -> BackupSettings) {
        viewModelScope.launch {
            repo.updateSettings(transform)
            schedule?.invoke(repo.currentSettings())
        }
    }

    /** Set once by the screen, which is the only thing here with a Context. */
    private var schedule: ((BackupSettings) -> Unit)? = null

    fun attachScheduler(context: Context) {
        val app = context.applicationContext
        schedule = { settings -> AutoBackupScheduler.apply(app, settings) }
    }

    // ------------------------------------------------------------- the account

    /**
     * Signs in, then asks for the Drive scope.
     *
     * Two steps because on Android they are two things — see
     * [GoogleDriveAuth]. The account is recorded only once *both* have
     * succeeded: an account row with no Drive access behind it would make the
     * screen claim a destination that cannot be written to.
     */
    fun signIn(activity: Activity) = start(BackupJob.SIGNING_IN) {
        val account = GoogleDriveAuth.chooseAccount(activity, BackupGraph.googleWebClientId)
        when (val step = GoogleDriveAuth.authorize(activity)) {
            is AuthorizationStep.NeedsConsent -> {
                pendingAccount = account
                _consentRequest.value = step.pendingIntent
                null
            }

            is AuthorizationStep.Authorized -> {
                repo.connectAccount(account.id, account.email, account.displayName)
                BackupNotice("Signed in as ${account.email ?: account.displayName ?: "Google"}")
            }
        }
    }

    /** Held between asking for consent and getting it back. */
    private var pendingAccount: CloudAccount? = null

    fun onConsentResult(context: Context, data: Intent?) {
        _consentRequest.value = null
        val account = pendingAccount ?: return
        pendingAccount = null

        start(BackupJob.SIGNING_IN) {
            when (GoogleDriveAuth.resultFrom(context.applicationContext, data)) {
                is AuthorizationStep.Authorized -> {
                    repo.connectAccount(account.id, account.email, account.displayName)
                    BackupNotice("Signed in as ${account.email ?: "Google"}")
                }

                is AuthorizationStep.NeedsConsent ->
                    BackupNotice("Orbit needs permission to use your Drive", isError = true)
            }
        }
    }

    fun dismissConsent() {
        _consentRequest.value = null
        pendingAccount = null
    }

    /**
     * Signs out and forgets what this device knew about the account.
     *
     * Nothing in Drive is touched — the ZIPs stay exactly where they are, and
     * signing back in finds them again. That is worth being sure of before
     * writing this: "sign out" must never be a synonym for "delete my backups".
     */
    fun signOut() = start(BackupJob.SIGNING_IN) {
        val accountId = state.value.account?.accountId
        if (accountId != null) repo.forgetAccount(accountId) else repo.disconnectAccount()
        BackupNotice("Signed out · your backups are still in Drive")
    }

    // ------------------------------------------------------------- the work

    fun refresh() = start(BackupJob.REFRESHING) {
        repo.refresh()
        null
    }

    fun backUpNow() = start(BackupJob.BACKING_UP) {
        val outcome = repo.backUpNow(isCancelled = ::cancelled)
        BackupNotice("Backed up · ${formatBytes(outcome.stored.sizeBytes)}")
    }

    fun deleteBackup(backupId: String) = start(BackupJob.DELETING) {
        // The cached row goes only after the store agrees the file is gone, so
        // a failed delete leaves the list showing what is actually there.
        repo.deleteBackup(backupId)
        BackupNotice("Backup deleted")
    }

    fun prepareRestore(backupId: String) = start(BackupJob.PREPARING) {
        _prepared.value = repo.prepareRestore(backupId, reportProgress(), ::cancelled)
        null
    }

    fun setRestoreSelection(module: BackupModule, enabled: Boolean) {
        val current = _prepared.value ?: return
        val selection = current.plan.modules
            .filter { if (it.module == module) enabled else it.selected }
            .map { it.module }
            .toSet()
        _prepared.value = repo.replan(current, selection)
    }

    fun confirmRestore() {
        val prepared = _prepared.value ?: return
        start(BackupJob.RESTORING) {
            _restoreFinished.value = repo.restore(prepared, reportProgress(), ::cancelled)
            null
        }
    }

    fun clearPrepared() {
        _prepared.value = null
        viewModelScope.launch { repo.discardScratch() }
    }

    /** Asks whatever is running to stop at the next chunk boundary. */
    fun cancel() {
        cancelRequested = true
    }

    fun dismissNotice() {
        _notice.value = null
    }

    // ------------------------------------------------------------ internals

    private fun cancelled(): Boolean = cancelRequested

    private fun reportProgress() = BackupProgress { done, total ->
        _progress.value = if (total > 0L) (done.toDouble() / total).toFloat().coerceIn(0f, 1f) else null
    }

    /**
     * Runs one job at a time.
     *
     * Deliberately not queued: two backups at once would race over the same
     * scratch folder, and a restore starting while a backup is mid-upload is not
     * something any amount of locking makes sensible. A second tap while
     * something is running is simply ignored.
     */
    private fun start(job: BackupJob, block: suspend () -> BackupNotice?) {
        if (running?.isActive == true) return
        cancelRequested = false
        _job.value = job
        _progress.value = null
        running = viewModelScope.launch {
            try {
                block()?.let { _notice.value = it }
            } catch (e: BackupCancelledException) {
                _notice.value = BackupNotice("Stopped")
            } catch (e: SignInCancelledException) {
                // Backing out of the account picker is a decision, not a fault.
                Unit
            } catch (e: Throwable) {
                // The message only. Nothing from a note, a transaction or an
                // account ever reaches a toast.
                _notice.value = BackupNotice(
                    message = e.message?.takeIf { it.isNotBlank() } ?: "That didn't work",
                    isError = true,
                )
            } finally {
                _job.value = null
                _progress.value = null
                cancelRequested = false
            }
        }
    }

    class Factory(private val repo: BackupRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = BackupViewModel(repo) as T
    }
}
