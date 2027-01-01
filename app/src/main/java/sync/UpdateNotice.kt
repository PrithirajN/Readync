package io.github.prithirajn.readync.sync

import android.content.Context
import io.github.prithirajn.readync.ReadyncApp

/**
 * New versions, told without asking (17 Dec): the release repo (Settings > App update: the
 * repository and token there) is looked at twice a day and at app start (at most every 6 h). A
 * newer version gives one notification and, in the app, one popup; each only once per version.
 * "Later" on the popup keeps it quiet until the next version. On unless turned off on the App
 * update card. Nothing is downloaded or installed here: Update opens Obtainium or the release page.
 */
object UpdateNotice {
    private const val WORK = "update-check"
    private const val EVERY_MS = 6 * 3_600_000L
    private fun prefs(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE)

    data class Found(val version: String, val notes: String)

    fun on(c: Context): Boolean = prefs(c).getBoolean("on", true)

    fun set(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("on", on).apply()
        schedule(c, replace = true)
    }

    fun schedule(c: Context, replace: Boolean = false) {
        val wm = androidx.work.WorkManager.getInstance(c)
        if (!on(c)) { wm.cancelUniqueWork(WORK); return }
        val req = androidx.work.PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, java.util.concurrent.TimeUnit.HOURS, 2, java.util.concurrent.TimeUnit.HOURS)
            .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
            .setInitialDelay(30, java.util.concurrent.TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(WORK, if (replace) androidx.work.ExistingPeriodicWorkPolicy.UPDATE else androidx.work.ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun current(): String = io.github.prithirajn.readync.BuildConfig.VERSION_NAME

    /** The newer version found last, while it is still newer than this one. */
    fun found(c: Context): Found? {
        val p = prefs(c)
        val v = p.getString("latest", null) ?: return null
        if (!AppUpdater.isNewer(v, current())) return null
        return Found(v, p.getString("notes", "").orEmpty())
    }

    /** The popup for [found], unless it was already let go for that version. */
    fun toShow(c: Context): Found? = found(c)?.takeIf { on(c) && prefs(c).getString("dismissed", null) != it.version }

    fun dismiss(c: Context, version: String) { prefs(c).edit().putString("dismissed", version).apply() }

    fun due(c: Context): Boolean = on(c) && System.currentTimeMillis() - prefs(c).getLong("checkedAt", 0L) > EVERY_MS

    /** Looks at the releases; true when a newer version is known afterwards. Quiet on any error. */
    fun check(c: Context): Boolean {
        val app = c.applicationContext as? ReadyncApp ?: return false
        val s = app.store.snapshot.settings
        val res = runCatching {
            AppUpdater.checkUpdate(s.githubRepo ?: AppUpdater.DEFAULT_REPO, s.githubToken?.takeIf { it.isNotBlank() }, current())
        }.getOrNull()
        prefs(c).edit().putLong("checkedAt", System.currentTimeMillis()).apply()
        if (res is AppUpdater.CheckResult.Available) remember(c, res.release.versionName, res.release.notes)
        return found(c) != null
    }

    /** Also used by the manual "Check for update", so the popup knows what it found. */
    fun remember(c: Context, version: String, notes: String) {
        prefs(c).edit().putString("latest", version).putString("notes", notes.take(4000)).apply()
    }

    /** The notification, once per version. */
    fun notify(c: Context) {
        val f = found(c) ?: return
        val p = prefs(c)
        if (!on(c) || p.getString("notified", null) == f.version) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        c.getSystemService(android.app.NotificationManager::class.java)
            ?.createNotificationChannel(android.app.NotificationChannel("app-update", "New versions of Readync", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(c).notify(
                7_950,
                androidx.core.app.NotificationCompat.Builder(c, "app-update")
                    .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(io.github.prithirajn.readync.R.drawable.lucide_book_open)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
                    .setContentTitle("Readync ${f.version} is out")
                    .setContentText("You have ${current()}. Tap to see what's new.")
                    .setContentIntent(Notices.openApp(c, null, null, 95))
                    .setAutoCancel(true)
                    .build(),
            )
            p.edit().putString("notified", f.version).apply()
        }
    }

    /** Release notes as plain lines for the popup (markdown marks taken off). */
    fun plain(notes: String): String = notes.lines()
        .map { it.trim().trimStart('#', '>').trim().replace("**", "").replace("__", "").replace(Regex("^[-*] "), "• ") }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
}

class UpdateCheckWorker(context: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(context, params) {
    override suspend fun doWork(): androidx.work.ListenableWorker.Result = io.github.prithirajn.readync.sync.AppBusy.job("Looking for a new version") { work() }

    private suspend fun work(): androidx.work.ListenableWorker.Result {
        val ctx = applicationContext
        if (!UpdateNotice.on(ctx)) return androidx.work.ListenableWorker.Result.success()
        if (UpdateNotice.check(ctx)) UpdateNotice.notify(ctx)
        return androidx.work.ListenableWorker.Result.success()
    }
}
