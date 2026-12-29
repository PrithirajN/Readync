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
            ShareJobs.running.value.isNotEmpty() || io.github.prithirajn.readync.ui.Webs.reading() || AppBusy.any() ||
                DeviceSends.live.value.isNotEmpty() ||
                runCatching { (context.applicationContext as io.github.prithirajn.readync.ReadyncApp).store.snapshot.running }.getOrDefault(false)

        fun holdIfBusy(context: android.content.Context) {
            if (!busy(context)) return
            val req = androidx.work.OneTimeWorkRequestBuilder<BusyWorker>().build()
            androidx.work.WorkManager.getInstance(context).enqueueUniqueWork("busy-hold", androidx.work.ExistingWorkPolicy.KEEP, req)
        }
    }
}


/**
 * Longer work started in the app (gathering diagnostics, …) that should keep going if you leave:
 * held by [BusyWorker] like a sync. What's running is also kept on disk, so if Android closes the
 * app for its CPU anyway, the next "closed unexpectedly" line can say what was going on (25 Dec:
 * two closes, 06:42 and 07:33, with nothing to show what was running).
 */
object AppBusy {
    private val running = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var prefs: android.content.SharedPreferences? = null

    fun init(context: android.content.Context) { prefs = context.getSharedPreferences("crashlog", android.content.Context.MODE_PRIVATE) }

    fun any(): Boolean = running.isNotEmpty()

    fun <T> track(context: android.content.Context, name: String, block: () -> T): T {
        running[name] = System.currentTimeMillis()
        cpuAt[name] = cpuMs()
        save()
        // Already in the background (or left just now): held from here.
        runCatching { if (AppVisibility.awayFor(0)) BusyWorker.holdIfBusy(context) }
        try { return block() } finally { ended(name); save() }
    }

    // What ended lately and the CPU the app used while it ran (25 Dec: Android closed Readync six times a
    // day for its CPU with "nothing Readync started was running", so what ran just before is kept too).
    private val cpuAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val recent = java.util.concurrent.ConcurrentLinkedDeque<String>()
    private fun cpuMs(): Long = runCatching { android.os.Process.getElapsedCpuTime() }.getOrDefault(0L)

    private fun ended(name: String) {
        val from = running.remove(name) ?: return
        val cpu = cpuAt.remove(name)?.let { cpuMs() - it } ?: 0L
        recent.addLast("$name|$from|${System.currentTimeMillis()}|$cpu")
        while (recent.size > 16) recent.pollFirst()
    }

    private fun save() {
        val now = System.currentTimeMillis()
        val v = running.entries.joinToString("\n") { "${it.key}|${it.value}" }
        prefs?.edit()?.putString("busyNow", v)?.putString("busyRecent", recent.joinToString("\n"))?.putLong("busyAt", now)?.apply()
    }

    /** Notes a sync step as it changes, so a close mid-sync says which step. */
    fun step(name: String?) {
        running.keys.filter { it.startsWith("Sync: ") }.forEach { ended(it) }
        if (name != null) {
            running["Sync: $name"] = System.currentTimeMillis()
            cpuAt["Sync: $name"] = cpuMs()
        }
        save()
    }

    /** What was running when the app last stopped, as "X (for 40s)", or null; read once at start. */
    fun lastRunning(context: android.content.Context): String? {
        val p = context.getSharedPreferences("crashlog", android.content.Context.MODE_PRIVATE)
        val fmt = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
        fun at(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).format(fmt)
        val now = p.getString("busyNow", null)?.takeIf { it.isNotBlank() }?.lines()?.mapNotNull { l ->
            val name = l.substringBeforeLast('|'); val t = l.substringAfterLast('|').toLongOrNull() ?: return@mapNotNull null
            "$name (from ${at(t)})"
        }.orEmpty()
        // The last few that ended, with the CPU each took: the busiest named first.
        val lately = p.getString("busyRecent", null)?.takeIf { it.isNotBlank() }?.lines()?.mapNotNull { l ->
            val f = l.split('|'); if (f.size < 4) return@mapNotNull null
            Triple(f[0], f[2].toLongOrNull() ?: return@mapNotNull null, f[3].toLongOrNull() ?: 0L)
        }.orEmpty().takeLast(8).sortedByDescending { it.third }.take(4)
            .map { (n, end, cpu) -> "$n (ended ${at(end)}, ${"%.1f".format(cpu / 1000.0)}s CPU)" }
        return (now.ifEmpty { listOf("nothing") }.joinToString(", ") + if (lately.isEmpty()) "" else "; before that: " + lately.joinToString(", ")).takeIf { now.isNotEmpty() || lately.isNotEmpty() }
    }

    fun clearLast(context: android.content.Context) {
        context.getSharedPreferences("crashlog", android.content.Context.MODE_PRIVATE).edit().remove("busyNow").apply()
    }
}
