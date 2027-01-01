package io.github.prithirajn.readync.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.prithirajn.readync.ReadyncApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Runs [AutoBackup] on its schedule (and once, on "Back up now"); tells you only when one fails. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = io.github.prithirajn.readync.sync.AppBusy.job("Automatic backup") { work() }

    private suspend fun work(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as ReadyncApp
        val now = inputData.getBoolean("now", false)
        if (!now && !AutoBackup.settings(app).on) return@withContext Result.success()
        app.store.flush()
        val error = AutoBackup.run(app, app.store, io.github.prithirajn.readync.BuildConfig.VERSION_NAME)
        if (error != null) tell(app, error)
        Result.success()
    }

    private fun tell(c: Context, error: String) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Backups", NotificationManager.IMPORTANCE_LOW))
        val open = c.packageManager.getLaunchIntentForPackage(c.packageName)?.let {
            android.app.PendingIntent.getActivity(c, 7, it, android.app.PendingIntent.FLAG_IMMUTABLE)
        }
        runCatching {
            nm.notify(NOTE_ID, NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(io.github.prithirajn.readync.R.drawable.lucide_book_open)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
                .setContentTitle("A backup didn't go everywhere")
                .setContentText(error)
                .setStyle(NotificationCompat.BigTextStyle().bigText(error))
                .setContentIntent(open).setAutoCancel(true).build())
        }
    }

    companion object {
        private const val NAME = "auto-backup"
        private const val CHANNEL = "backups"
        private const val NOTE_ID = 4711

        private fun constraints(s: AutoBackup.Settings) = Constraints.Builder()
            .setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true)
            .apply { if (s.drive || s.dav) setRequiredNetworkType(NetworkType.CONNECTED) }
            .build()

        /** The schedule as set: every few hours, or none. */
        fun schedule(context: Context, changed: Boolean = false) {
            val s = AutoBackup.settings(context)
            val wm = WorkManager.getInstance(context)
            if (!s.on) { wm.cancelUniqueWork(NAME); return }
            val req = PeriodicWorkRequestBuilder<BackupWorker>(s.everyHours.toLong(), TimeUnit.HOURS, 1, TimeUnit.HOURS)
                .setConstraints(constraints(s)).build()
            wm.enqueueUniquePeriodicWork(NAME, if (changed) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP, req)
        }

        /** One backup now. */
        fun now(context: Context) {
            val s = AutoBackup.settings(context)
            val req = OneTimeWorkRequestBuilder<BackupWorker>()
                .setInputData(androidx.work.workDataOf("now" to true))
                .setConstraints(Constraints.Builder().apply { if (s.drive || s.dav) setRequiredNetworkType(NetworkType.CONNECTED) }.build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$NAME-now", ExistingWorkPolicy.KEEP, req)
        }
    }
}
