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

    /** On screen now. False too in a process Android started for a job alone, which was never opened. */
    @Volatile var onScreen = false
        private set

    /** Called once from the app's start: follows the whole app going to and from the background. */
    fun follow(app: android.content.Context) {
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    backgroundSince = System.currentTimeMillis()
                    onScreen = false
                    // Pages left open stop running their scripts; work still going (a list being
                    // imported, a book looked up at the shops) is held in a background job till it ends.
                    runCatching { io.github.prithirajn.readync.ui.Webs.onAway() }
                    runCatching { BusyWorker.holdIfBusy(app) }
                }
                androidx.lifecycle.Lifecycle.Event.ON_START -> {
                    backgroundSince = 0L
                    onScreen = true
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

    // Background jobs going now (name -> since). Apart from [running]: a job holds the app by itself,
    // so it must not make BusyWorker hold it too.
    private val jobs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Notes a background job while it runs, so the next "closed unexpectedly" line can name it (31 Dec). */
    suspend fun <T> job(name: String, block: suspend () -> T): T {
        val key = "$JOB$name"
        jobs[key] = System.currentTimeMillis()
        cpuAt[key] = cpuMs()
        save()
        try { return block() } finally { ended(key, jobs); save() }
    }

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

    private fun ended(name: String, from0: java.util.concurrent.ConcurrentHashMap<String, Long> = running) {
        val from = from0.remove(name) ?: return
        val cpu = cpuAt.remove(name)?.let { cpuMs() - it } ?: 0L
        recent.addLast("$name|$from|${System.currentTimeMillis()}|$cpu")
        while (recent.size > 16) recent.pollFirst()
    }

    private fun save() {
        val now = System.currentTimeMillis()
        val v = (jobs.entries + running.entries).joinToString("\n") { "${it.key}|${it.value}" }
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
        return BusyLog.describe(p.getString("busyNow", null), p.getString("busyRecent", null), p.getString("bgCpu", null), java.time.ZoneId.systemDefault())
    }

    /**
     * While the app is away, the CPU each of its threads used in the last minute, kept for the last
     * few minutes: Android closes a background app for about 6 seconds of CPU in 5 minutes, and on
     * 31 Dec (14:35) nothing Readync had noted was running then. Costs a few ms a minute; Android
     * freezes the thread with the app.
     */
    fun watchBackground() {
        Thread({
            var before: Map<String, Long>? = null
            var total = 0L
            var at = 0L
            val kept = ArrayDeque<String>()
            while (true) {
                try { Thread.sleep(BG_EVERY_MS) } catch (_: InterruptedException) { return@Thread }
                runCatching {
                    if (AppVisibility.onScreen) {
                        before = null
                        if (kept.isNotEmpty()) { kept.clear(); prefs?.edit()?.remove("bgCpu")?.apply() }
                        return@runCatching
                    }
                    val now = threadCpu(); val sum = cpuMs(); val time = System.currentTimeMillis()
                    val was = before
                    if (was != null && sum - total >= 100) {
                        kept.addLast(BusyLog.sample(at, time, sum - total, was, now))
                        while (kept.size > 6) kept.removeFirst()
                        prefs?.edit()?.putString("bgCpu", kept.joinToString("\n"))?.apply()
                    }
                    before = now; total = sum; at = time
                }
            }
        }, "bg-cpu").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    /** CPU so far (ms) of each of this app's threads, by "id name". */
    private fun threadCpu(): Map<String, Long> {
        val tick = 1000L / android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK).coerceAtLeast(1)
        return java.io.File("/proc/self/task").listFiles().orEmpty().mapNotNull { d ->
            runCatching { BusyLog.threadStat(java.io.File(d, "stat").readText(), tick) }.getOrNull()?.let { (n, ms) -> "${d.name} $n" to ms }
        }.toMap()
    }

    private const val BG_EVERY_MS = 60_000L
    internal const val JOB = "Job: "

    fun clearLast(context: android.content.Context) {
        context.getSharedPreferences("crashlog", android.content.Context.MODE_PRIVATE).edit().remove("busyNow").remove("bgCpu").apply()
    }
}

/** The words for what ran before Android closed the app, from what [AppBusy] kept. */
internal object BusyLog {
    /** Less than this and a step only looked and had nothing to do (a service that isn't connected). */
    private const val DID_NOTHING_MS = 50L

    /** A thread's name and CPU (ms) from its /proc stat line, "12 (name) S …"; the name may hold spaces or brackets. */
    fun threadStat(line: String, tickMs: Long): Pair<String, Long>? {
        val open = line.indexOf('('); val close = line.lastIndexOf(')')
        if (open < 0 || close < open) return null
        val f = line.substring(close + 1).trim().split(' ')
        val ticks = (f.getOrNull(11)?.toLongOrNull() ?: return null) + (f.getOrNull(12)?.toLongOrNull() ?: return null)
        return line.substring(open + 1, close).replace('|', ' ').replace(';', ' ').replace('=', ' ') to ticks * tickMs
    }

    /** "from|to|total|name=ms;name=ms": the busiest threads between two looks, same-named ones together. */
    fun sample(from: Long, to: Long, totalMs: Long, was: Map<String, Long>, now: Map<String, Long>): String {
        val by = HashMap<String, Long>()
        for ((k, ms) in now) {
            val used = ms - (was[k] ?: 0L)
            if (used > 0) by.merge(k.substringAfter(' ').replace(Regex("[-_ ]?\\d+$"), ""), used, Long::plus)
        }
        return "$from|$to|$totalMs|" + by.entries.sortedByDescending { it.value }.take(6).joinToString(";") { "${it.key}=${it.value}" }
    }

    fun describe(busyNow: String?, busyRecent: String?, bgCpu: String?, zone: java.time.ZoneId): String? {
        val fmt = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
        fun at(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(zone).format(fmt)
        fun secs(ms: Long) = String.format(java.util.Locale.US, "%.1fs", ms / 1000.0)
        fun lines(s: String?) = s?.takeIf { it.isNotBlank() }?.lines().orEmpty()
        val now = lines(busyNow).mapNotNull { l ->
            val t = l.substringAfterLast('|').toLongOrNull() ?: return@mapNotNull null
            "${l.substringBeforeLast('|')} (from ${at(t)})"
        }
        // The last few that ended and did something, the busiest first. Every step is gone through each
        // sync, so one for a service that isn't connected was named here too (Embertale, 31 Dec).
        val lately = lines(busyRecent).mapNotNull { l ->
            val f = l.split('|'); if (f.size < 4) return@mapNotNull null
            Triple(f[0], f[2].toLongOrNull() ?: return@mapNotNull null, f[3].toLongOrNull() ?: 0L)
        }.filter { it.third >= DID_NOTHING_MS }.takeLast(8).sortedByDescending { it.third }.take(4)
            .map { (n, end, cpu) -> "$n (ended ${at(end)}, ${secs(cpu)} CPU)" }
        val samples = lines(bgCpu).map { it.split('|') }.filter { it.size >= 4 }
        val threads = HashMap<String, Long>()
        for (f in samples) for (p in f[3].split(';')) p.substringAfterLast('=').toLongOrNull()?.let { threads.merge(p.substringBeforeLast('='), it, Long::plus) }
        val away = if (samples.isEmpty()) null else
            "in the background ${at(samples.first()[0].toLongOrNull() ?: 0L)}–${at(samples.last()[1].toLongOrNull() ?: 0L)}: ${secs(samples.sumOf { it[2].toLongOrNull() ?: 0L })} CPU" +
                threads.entries.sortedByDescending { it.value }.take(5).joinToString(", ") { "${it.key} ${secs(it.value)}" }.let { if (it.isEmpty()) "" else " ($it)" }
        if (now.isEmpty() && lately.isEmpty() && away == null) return null
        return listOfNotNull(
            now.ifEmpty { listOf("nothing it had noted") }.joinToString(", "),
            lately.takeIf { it.isNotEmpty() }?.let { "before that: " + it.joinToString(", ") },
            away,
        ).joinToString("; ")
    }
}
