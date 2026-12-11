package io.github.prithirajn.readync.sync

/**
 * Whether the app is on screen, for work started in the app itself (a sync you pulled for, the
 * Threads and price checks after it): once the app has been in the background a little while,
 * that work stops at its next step and a background job takes over. Android closes a background
 * app that keeps using the CPU outside a job ("excessive CPU", 29 Nov 02:10, twice), but lets a
 * job run.
 */
object AppVisibility {
    @Volatile private var backgroundSince = 0L

    /** Called once from the app's start: follows the whole app going to and from the background. */
    fun follow(app: android.content.Context) {
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    backgroundSince = System.currentTimeMillis()
                    // Pages left open stop running their scripts; work still going (a list being
                    // imported, a book looked up at the shops) is held in a background job till it ends.
                    runCatching { io.github.prithirajn.readync.ui.Webs.onAway() }
                    runCatching { BusyWorker.holdIfBusy(app) }
                }
                androidx.lifecycle.Lifecycle.Event.ON_START -> {
                    backgroundSince = 0L
                    runCatching { io.github.prithirajn.readync.ui.Webs.onBack() }
                }
                else -> {}
            }
        })
    }

    /** True when the app has been in the background longer than [ms]. */
    fun awayFor(ms: Long): Boolean = backgroundSince != 0L && System.currentTimeMillis() - backgroundSince > ms
}

/**
 * Holds the app as a background job while work started in it is still going after you leave
 * (ShareJobs' running work, an unseen page being read): a job may use the CPU; an app merely in
 * the background may not ("excessive CPU", 3 Dec 18:37 and 19:17, twice each: the app and its web
 * pages' process). Ends when the work does, or after 9 minutes.
 */
class BusyWorker(context: android.content.Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val end = System.currentTimeMillis() + 9 * 60_000L
        while (System.currentTimeMillis() < end && busy(applicationContext) && AppVisibility.awayFor(0)) kotlinx.coroutines.delay(2_000)
        return Result.success()
    }

    companion object {
        /**
         * Work still going in the app itself: a shared link, an unseen page, a sync you started (its
         * step in hand finishes after you leave), or a book going to your reader. While any is, a job
         * holds the app, since a cached app working is closed for "excessive CPU".
         */
        fun busy(context: android.content.Context): Boolean =
            ShareJobs.running.value.isNotEmpty() || io.github.prithirajn.readync.ui.Webs.reading() ||
                DeviceSends.live.value.isNotEmpty() ||
                runCatching { (context.applicationContext as io.github.prithirajn.readync.ReadyncApp).store.snapshot.running }.getOrDefault(false)

        fun holdIfBusy(context: android.content.Context) {
            if (!busy(context)) return
            val req = androidx.work.OneTimeWorkRequestBuilder<BusyWorker>().build()
            androidx.work.WorkManager.getInstance(context).enqueueUniqueWork("busy-hold", androidx.work.ExistingWorkPolicy.KEEP, req)
        }
    }
}
