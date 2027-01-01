package io.github.prithirajn.readync.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.prithirajn.readync.ReadyncApp
import io.github.prithirajn.readync.source.ReelVideo
import io.github.prithirajn.readync.source.BookPrices
import io.github.prithirajn.readync.source.PostBooks
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Links shared to the app (or pasted), worked on in the background so leaving the app doesn't stop
 * them: a social post's books found, or a bookshop's page tracked for its price. Each ends with a
 * notification saying what came of it; tapping it opens Catalogs › Posts or › Deals.
 */
object ShareJobs {
    /** What's being worked on now ("post:<link>" or "price:<link>") and how far it's got. */
    val running = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Set when a post's books were saved: its link and when, for the Posts view to reload and mark it. */
    val lastPost = MutableStateFlow<Pair<String, Long>?>(null)

    /** A post that couldn't be read: its link and why. */
    val postError = MutableStateFlow<Pair<String, String>?>(null)

    /** The last price link worked on: what happened, for the Deals view. */
    val lastPrice = MutableStateFlow<BookPrices.Tracked?>(null)

    fun findPost(context: Context, url: String) = enqueue(context, "post", url, null)

    fun trackPrice(context: Context, url: String, target: Double? = null) = enqueue(context, "price", url, target)

    private fun enqueue(context: Context, kind: String, url: String, target: Double?) {
        val key = "$kind:$url"
        stopped.remove(key)
        running.update { if (key in it) it else it + (key to "Waiting for the network") }
        val req = OneTimeWorkRequestBuilder<ShareWorker>()
            .setInputData(workDataOf("kind" to kind, "url" to url, "target" to (target ?: -1.0)))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag("shared-link")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(kind, url), ExistingWorkPolicy.KEEP, req)
    }

    /** Stops the work on a link ("post:<link>" or "price:<link>"). */
    fun stop(context: Context, key: String) {
        val kind = key.substringBefore(':')
        val url = key.substringAfter(':')
        stopped.add(key)
        WorkManager.getInstance(context).cancelUniqueWork(workName(kind, url))
        // A post's video downloads in a process of its own, which cancelling the job doesn't end.
        if (kind == "post") ReelVideo.stop()
        running.update { it - key }
    }

    /** Jobs you stopped: what they still report as they wind down isn't shown (it put them back). */
    private val stopped = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun wasStopped(key: String) = key in stopped

    internal fun progress(key: String, text: String) { if (key !in stopped) running.update { it + (key to text) } }

    /** The job's name: one per post however its link was shared (a shop page by its whole link). */
    private fun workName(kind: String, url: String) =
        "share-$kind-" + Integer.toHexString((if (kind == "post") PostBooks.keyOf(url) else url).hashCode())
}

/** One shared link's work (see [ShareJobs]). */
class ShareWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): androidx.work.ForegroundInfo {
        val key = "post:" + (inputData.getString("url") ?: "")
        val n = io.github.prithirajn.readync.ui.LiveUpdates.postStarting(applicationContext, key)
        return if (android.os.Build.VERSION.SDK_INT >= 29) androidx.work.ForegroundInfo(io.github.prithirajn.readync.ui.LiveUpdates.POST_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else androidx.work.ForegroundInfo(io.github.prithirajn.readync.ui.LiveUpdates.POST_ID, n)
    }

    override suspend fun doWork(): Result = io.github.prithirajn.readync.sync.AppBusy.job("A shared link") { work() }

    private suspend fun work(): Result {
        val kind = inputData.getString("kind") ?: return Result.success()
        val url = inputData.getString("url") ?: return Result.success()
        val key = "$kind:$url"
        val app = applicationContext as ReadyncApp
        try {
            when (kind) {
                "post" -> post(app, key, url)
                "price" -> price(app, key, url, inputData.getDouble("target", -1.0).takeIf { it >= 0 })
            }
        } finally {
            ShareJobs.running.update { it - key }
            app.store.flush()
        }
        return Result.success()
    }

    private suspend fun post(app: ReadyncApp, key: String, url: String) {
        ShareJobs.progress(key, "Reading the post")
        // A foreground job under its live alert: reading a post works the phone hard (pictures, text
        // recognition, the on-device model), and Android ends a background app doing that unseen.
        runCatching {
            val n = io.github.prithirajn.readync.ui.LiveUpdates.postStarting(app, key)
            setForeground(
                if (android.os.Build.VERSION.SDK_INT >= 29) androidx.work.ForegroundInfo(io.github.prithirajn.readync.ui.LiveUpdates.POST_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                else androidx.work.ForegroundInfo(io.github.prithirajn.readync.ui.LiveUpdates.POST_ID, n),
            )
        }
        // A live alert while it works: each step, with a count and a bar where there is one, and Stop.
        val live = io.github.prithirajn.readync.ui.LiveUpdates
        live.handlers["post.stop:$key"] = { ShareJobs.stop(app, key) }
        live.postReading(app, key, "Reading the post", 0, 0)
        val r = try {
            kotlin.Result.success(PostBooks.find(app, url, { if (!ShareJobs.wasStopped(key)) { ShareJobs.progress(key, it); live.postReading(app, key, it, 0, 0) } },
                { text, done, total -> ShareJobs.progress(key, text); live.postReading(app, key, text, done, total) }))
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Stopped (by you, or by Android after too long): not an error with the post.
            if (!isStopped) ShareJobs.postError.value = url to "It took too long; tap Find the books to try again"
            live.handlers.remove("post.stop:$key")
            live.postDone(app)
            throw e
        } catch (e: Exception) {
            kotlin.Result.failure(e)
        }
        live.handlers.remove("post.stop:$key")
        live.postDone(app)
        r.onSuccess { t ->
            synchronized(PostBooks) {
                PostBooks.save(app, listOf(t) + PostBooks.saved(app).filter { PostBooks.keyOf(it.post.url) != PostBooks.keyOf(t.post.url) && PostBooks.keyOf(it.post.url) != PostBooks.keyOf(url) })
            }
            ShareJobs.lastPost.value = t.post.url to t.at
            runCatching { Notices.postBooks(app, t) }
        }.onFailure { e ->
            val why = e.message ?: "Couldn't read that post"
            ShareJobs.postError.value = url to why
            runCatching { Notices.sharedFailed(app, "Couldn't read that post", why, deals = false, id = url) }
        }
    }

    private fun price(app: ReadyncApp, key: String, url: String, target: Double?) {
        ShareJobs.progress(key, "Reading the shop's page")
        val r = BookPrices.track(app.store, url, target)
        ShareJobs.lastPrice.value = r
        runCatching {
            if (r.ok) Notices.priceTracked(app, app.store, r)
            else Notices.sharedFailed(app, "Couldn't track that link", r.message, deals = true, id = url)
        }
    }
}
