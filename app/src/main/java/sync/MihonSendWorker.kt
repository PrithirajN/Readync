package io.github.prithirajn.readync.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.prithirajn.readync.ReadyncApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Send to Readync, looked for every 15 minutes (the most often Android lets an app wake itself)
 * while another device is paired: a quick look at your private topic, and a sync only when
 * something new came, so your trackers get it soon after you share a backup there.
 */
class MihonSendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = io.github.prithirajn.readync.sync.AppBusy.job("Send to Readync check") { work() }

    private suspend fun work(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as ReadyncApp
        val store = app.store
        if (store.snapshot.mangaLinks.sendPair == null) { cancel(applicationContext); return@withContext Result.success() }
        val came = runCatching { SyncEngine(store).pollMihonSend() }.getOrDefault(false)
        if (came) SyncWorker.runNow(applicationContext)
        store.flush()
        Result.success()
    }

    companion object {
        private const val NAME = "mihon-send-check"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<MihonSendWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(NAME)
        }
    }
}
