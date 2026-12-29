package com.squid.orbit.feature.backup.data

import android.content.Context
import com.squid.orbit.BuildConfig
import com.squid.orbit.feature.backup.data.drive.DriveApi
import com.squid.orbit.feature.backup.data.drive.DriveCloudStore
import com.squid.orbit.feature.backup.data.drive.GoogleDriveTokenSource
import com.squid.orbit.feature.backup.data.drive.OkHttpDriveTransport
import com.squid.orbit.feature.backup.domain.CloudAccount
import com.squid.orbit.feature.backup.domain.CloudStore
import java.io.File

/**
 * Manual wiring for the backup module, mirroring `MoneyGraph`, `GymGraph` and
 * `NotesGraph`.
 *
 * ## One function decides where backups go
 *
 * [storeFor] is it. Given the account the person signed into, it returns a
 * Drive-backed [CloudStore]; everything above — the archive format, retention,
 * the restore plan, all three screens — was written and tested against a folder
 * on disk and cannot tell the difference.
 *
 * [LocalFolderCloudStore] is still here and still works. It is not exposed in
 * the UI, because "back up to a folder on the same phone you are backing up"
 * protects against nothing that matters; it stays because it is the
 * implementation the archive and restore tests run against, and because it is
 * the thing [useStore] injects when something needs a destination with no
 * network in it.
 */
object BackupGraph {

    /** Where the unexposed on-device store keeps archives. App-private. */
    private const val LocalBackupDirName = "backups"

    @Volatile
    private var repo: BackupRepository? = null

    @Volatile
    private var override: CloudStore? = null

    fun repository(context: Context): BackupRepository {
        val app = context.applicationContext
        return repo ?: synchronized(this) {
            repo ?: BackupRepository(
                db = BackupDatabase.get(app),
                appContext = app,
                storeFactory = { account -> storeFor(app, account) },
                storeOverride = { override },
            ).also { repo = it }
        }
    }

    /** The destination for one connected account. */
    private fun storeFor(context: Context, account: CloudAccountRow): CloudStore = DriveCloudStore(
        api = DriveApi(
            transport = OkHttpDriveTransport(),
            diagnostic = { android.util.Log.i("OrbitBackup", it) },
            tokens = GoogleDriveTokenSource(context.applicationContext),
        ),
        identity = CloudAccount(
            id = account.accountId,
            email = account.email,
            displayName = account.displayName,
        ),
    )

    /**
     * The on-device folder store.
     *
     * Not reachable from the UI. Kept for tests and for anything that needs a
     * destination without a network.
     */
    fun localStore(context: Context): CloudStore = LocalFolderCloudStore(
        root = File(context.applicationContext.filesDir, LocalBackupDirName),
        accountLabel = "This device",
    )

    /** Lets a test take over the destination for the whole module. */
    fun useStore(store: CloudStore?) {
        override = store
    }

    /**
     * Whether this build was given a Google OAuth client id.
     *
     * A build without one is perfectly valid — it compiles, it runs, every
     * other feature works — it just cannot sign in. The screen says that
     * plainly rather than showing a button that fails with something cryptic
     * the moment it is pressed.
     */
    val isGoogleConfigured: Boolean
        get() = BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()

    val googleWebClientId: String
        get() = BuildConfig.GOOGLE_WEB_CLIENT_ID
}
