package io.github.prithirajn.readync.sync

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.prithirajn.readync.ReadyncApp
import io.github.prithirajn.readync.ui.LiveUpdates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * The Notion bookshelf filled when you ask for it: a job of its own under a live alert (the step, how
 * far it's got, Stop), so it goes on until everything is in, also after you leave the app.
 */
object ShelfJob {
    private const val WORK = "notion-bookshelf"
    private val going = MutableStateFlow(false)
    val running: StateFlow<Boolean> get() = going

    /** Starts it; false when it's already going. */
    fun start(context: Context): Boolean {
        if (!going.compareAndSet(false, true)) return false
        NotionShelf.halt = false
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ShelfWorker>().build())
        return true
    }

    /** Stops after the row it's on; what's in stays in, and the rest goes in later. */
    fun stop(context: Context) {
        NotionShelf.halt = true
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        LiveUpdates.cancel(context, LiveUpdates.BOOKSHELF_ID)
        going.value = false
    }

    internal fun began() { going.value = true; NotionShelf.halt = false }
    internal fun ended() { going.value = false }
}

/** See [ShelfJob]. */
class ShelfWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val n = LiveUpdates.bookshelf(applicationContext, NotionShelf.step.value)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(LiveUpdates.BOOKSHELF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(LiveUpdates.BOOKSHELF_ID, n)
    }

    override suspend fun doWork(): Result {
        val app = applicationContext as ReadyncApp
        if (io.github.prithirajn.readync.data.Demo.on) { ShelfJob.ended(); return Result.success() }
        ShelfJob.began()
        try {
            // Without it (Android may refuse from the background) the job still runs, for a shorter while.
            runCatching { setForeground(getForegroundInfo()) }
            LiveUpdates.handlers["bookshelf.stop"] = { ShelfJob.stop(app) }
            coroutineScope {
                val alert = launch {
                    var last: NotionShelf.Step? = null
                    while (true) { NotionShelf.step.value.let { if (it != last && !NotionShelf.halt) { last = it; LiveUpdates.bookshelf(app, it, show = true) } }; delay(1000) }
                }
                try { withContext(Dispatchers.IO) { Exports.run(app.store); if (!NotionShelf.halt) Exports.finishShelf(app.store) } } finally { alert.cancel() }
            }
            val s = app.store.snapshot
            if (!NotionShelf.halt && ("notion" in s.exportErrors || !NotionShelf.more(s))) LiveUpdates.bookshelfDone(app, s.exportErrors["notion"], NotionShelf.progress(s).first, NotionShelf.link(s))
        } finally {
            LiveUpdates.handlers.remove("bookshelf.stop")
            LiveUpdates.cancel(app, LiveUpdates.BOOKSHELF_ID)
            ShelfJob.ended()
            app.store.flush()
        }
        return Result.success()
    }
}
