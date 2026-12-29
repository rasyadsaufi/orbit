package com.squid.orbit.feature.backup.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.squid.orbit.feature.backup.domain.BackupCancelledException
import com.squid.orbit.feature.backup.domain.CloudOutOfSpaceException
import com.squid.orbit.feature.backup.domain.CloudSignInRequiredException
import com.squid.orbit.feature.backup.domain.CloudUnavailableException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * The automatic backup.
 *
 * ## Why a worker rather than an alarm
 *
 * Because it has to survive the phone being off, the app being swiped away, and
 * Doze — and because the conditions the person set ("only on Wi-Fi", "only
 * while charging") are exactly what WorkManager's constraints express. An alarm
 * that fires on mobile data at 3% battery is not honouring a setting, it is
 * ignoring one.
 *
 * ## What it does not do
 *
 * It does not decide anything. Everything about *what* gets backed up and
 * *where* it goes is already settled in [BackupRepository]; this is the thing
 * that says "now". That is why it is forty lines: a worker with business logic
 * in it is a second code path that only ever runs when nobody is watching.
 */
class AutoBackupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val repo = BackupGraph.repository(applicationContext)
        val settings = repo.currentSettings()

        // The schedule is cancelled when the setting goes off, but a run
        // already queued can still arrive afterwards.
        if (!settings.autoBackupEnabled) return Result.success()

        return try {
            try {
                setForeground(backupForegroundInfo())
            } catch (e: IllegalStateException) {
                // Some Android versions restrict background service starts.
                android.util.Log.w("OrbitBackup", "Foreground backup unavailable (${e.javaClass.simpleName})")
            }
            repo.backUpNow(isCancelled = { isStopped })
            Result.success()
        } catch (e: CloudSignInRequiredException) {
            /*
             * Retrying cannot fix this: it needs a person and a screen. The
             * repository has already recorded the failure on the settings row,
             * so the next time the app is opened the Data Backup screen says
             * what happened instead of quietly showing an old success.
             */
            Result.failure()
        } catch (e: CloudOutOfSpaceException) {
            // Also not fixable by waiting. Same reasoning.
            Result.failure()
        } catch (e: CloudUnavailableException) {
            // A tunnel, a flaky hotel network, Drive having a bad afternoon.
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        } catch (e: BackupCancelledException) {
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure()
        }
    }

    private fun backupForegroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(ChannelId, "Orbit backups", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = NotificationCompat.Builder(applicationContext, ChannelId)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Backing up Orbit")
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(NotificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NotificationId, notification)
        }
    }

    companion object {
        const val WorkName = "orbit-auto-backup"
        private const val ChannelId = "orbit-backup"
        private const val NotificationId = 1042
    }
}

/**
 * Turns the person's settings into a schedule, and takes it away again.
 *
 * Called whenever those settings change, so the schedule on the device and the
 * switches on the screen can never disagree — the usual way that goes wrong is
 * a worker left running against a preference somebody turned off weeks ago.
 */
object AutoBackupScheduler {

    fun apply(context: Context, settings: BackupSettings) {
        val manager = WorkManager.getInstance(context.applicationContext)

        if (!settings.autoBackupEnabled) {
            manager.cancelUniqueWork(AutoBackupWorker.WorkName)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
            )
            .setRequiresCharging(settings.whileChargingOnly)
            // A backup that fills the last of the phone's storage while making a
            // copy of the databases helps nobody.
            .setRequiresStorageNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(
            settings.frequency.approximateDays.toLong(),
            TimeUnit.DAYS,
        )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()

        /*
         * UPDATE rather than KEEP: changing the frequency or the conditions has
         * to take effect. KEEP would leave the old schedule running and the new
         * setting showing on screen, which is the same bug in a different place.
         */
        manager.enqueueUniquePeriodicWork(
            AutoBackupWorker.WorkName,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }
}
