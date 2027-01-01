package io.github.prithirajn.readync.sync

import android.content.Context
import io.github.prithirajn.readync.ReadyncApp

/**
 * The Sunday recap: on Sunday evening a notification with your week in reading (pages, days, books
 * finished); tapping it opens Stats with the recap card to look at or share. On unless turned off
 * on Stats (4 Dec).
 */
object WeeklyRecap {
    private const val WORK = "weekly-recap"
    /** Sunday at 7:30 pm. */
    private const val AT_MIN = 19 * 60 + 30
    private fun prefs(c: Context) = c.getSharedPreferences("recap", Context.MODE_PRIVATE)

    fun on(c: Context): Boolean = prefs(c).getBoolean("on", true)

    fun set(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("on", on).apply()
        schedule(c, replace = true)
    }

    /** At app start (kept as it is if already set) and when turned on or off. */
    fun schedule(c: Context, replace: Boolean = false) {
        val wm = androidx.work.WorkManager.getInstance(c)
        if (!on(c)) { wm.cancelUniqueWork(WORK); return }
        val now = java.time.ZonedDateTime.now()
        var next = now.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY))
            .withHour(AT_MIN / 60).withMinute(AT_MIN % 60).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusWeeks(1)
        val delay = java.time.Duration.between(now, next).toMinutes().coerceAtLeast(1)
        val req = androidx.work.PeriodicWorkRequestBuilder<WeeklyRecapWorker>(7, java.util.concurrent.TimeUnit.DAYS)
            .setInitialDelay(delay, java.util.concurrent.TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(WORK, if (replace) androidx.work.ExistingPeriodicWorkPolicy.UPDATE else androidx.work.ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

class WeeklyRecapWorker(context: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(context, params) {
    override suspend fun doWork(): androidx.work.ListenableWorker.Result = io.github.prithirajn.readync.sync.AppBusy.job("Weekly recap") { work() }

    private suspend fun work(): androidx.work.ListenableWorker.Result {
        val ctx = applicationContext
        if (!WeeklyRecap.on(ctx)) return androidx.work.ListenableWorker.Result.success()
        // A late run (the phone was asleep) on another day: not sent then, the next Sunday's is.
        if (java.time.LocalDate.now().dayOfWeek != java.time.DayOfWeek.SUNDAY) return androidx.work.ListenableWorker.Result.success()
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return androidx.work.ListenableWorker.Result.success()
        val s = (ctx as ReadyncApp).store.snapshot
        val n = s.counted()
        val all = Shelves.allDays(n)
        val r = io.github.prithirajn.readync.ui.StatsMore.recap(n, all, runCatching { Shelves.streak(s, null) }.getOrDefault(0), java.time.LocalDate.now())
        if (r.pages == 0 && r.finished.isEmpty()) return androidx.work.ListenableWorker.Result.success()
        ctx.getSystemService(android.app.NotificationManager::class.java)
            ?.createNotificationChannel(android.app.NotificationChannel("recap", "Sunday reading recap", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val parts = listOfNotNull(
            String.format(java.util.Locale.getDefault(), "%,d pages", r.pages),
            "${r.days} day${if (r.days == 1) "" else "s"} read",
            r.finished.size.takeIf { it > 0 }?.let { "$it finished" },
        )
        androidx.core.app.NotificationManagerCompat.from(ctx).notify(
            7_900,
            androidx.core.app.NotificationCompat.Builder(ctx, "recap")
                .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(io.github.prithirajn.readync.R.drawable.lucide_book_open)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
                .setContentTitle("Your week in reading")
                .setContentText(parts.joinToString(" · ") + if (r.change != null) " · ${if (r.change >= 0) "up" else "down"} ${kotlin.math.abs(r.change)}%" else "")
                .setContentIntent(Notices.openApp(ctx, io.github.prithirajn.readync.MainActivity.ACTION_RECAP, null, 79))
                .setAutoCancel(true)
                .build(),
        )
        return androidx.work.ListenableWorker.Result.success()
    }
}
