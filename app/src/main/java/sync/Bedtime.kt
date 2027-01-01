package io.github.prithirajn.readync.sync

import android.content.Context
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.ReadyncApp

/**
 * The wind-down nudge: at the bedtime you set, a quiet notification with the book you're reading and
 * your page, to swap scrolling for it. Tapping opens that book. Off until you set a time.
 */
object Bedtime {
    private const val WORK = "bedtime-nudge"
    private fun prefs(c: Context) = c.getSharedPreferences("bedtime", Context.MODE_PRIVATE)

    /** Minutes after midnight, or null when off. */
    fun time(c: Context): Int? = prefs(c).getInt("at", -1).takeIf { it >= 0 }

    fun set(c: Context, minutes: Int?) {
        prefs(c).edit().putInt("at", minutes ?: -1).apply()
        val wm = androidx.work.WorkManager.getInstance(c)
        if (minutes == null) { wm.cancelUniqueWork(WORK); return }
        val now = java.time.ZonedDateTime.now()
        var next = now.withHour(minutes / 60).withMinute(minutes % 60).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val delay = java.time.Duration.between(now, next).toMinutes().coerceAtLeast(1)
        val req = androidx.work.PeriodicWorkRequestBuilder<BedtimeWorker>(1, java.util.concurrent.TimeUnit.DAYS)
            .setInitialDelay(delay, java.util.concurrent.TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(WORK, androidx.work.ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun label(minutes: Int): String = java.time.LocalTime.of(minutes / 60, minutes % 60).format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
}

class BedtimeWorker(context: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(context, params) {
    override suspend fun doWork(): androidx.work.ListenableWorker.Result = io.github.prithirajn.readync.sync.AppBusy.job("Bedtime reminder") { work() }

    private suspend fun work(): androidx.work.ListenableWorker.Result {
        val ctx = applicationContext
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return androidx.work.ListenableWorker.Result.success()
        val s = (ctx as ReadyncApp).store.snapshot
        // The book you've read most lately; not if you've already read today.
        val book = s.books.values.filter { it.status == ReadStatus.READING }.maxByOrNull { it.timestamp } ?: return androidx.work.ListenableWorker.Result.success()
        val today = java.time.LocalDate.now().toString()
        if (s.readingDays[book.document]?.get(today)?.let { (it.pages ?: 0) > 0 || (it.minutes ?: 0) > 0 } == true) return androidx.work.ListenableWorker.Result.success()
        ctx.getSystemService(android.app.NotificationManager::class.java)
            ?.createNotificationChannel(android.app.NotificationChannel("bedtime", "Bedtime reading nudge", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val where = book.currentPage?.let { "page $it" } ?: "${book.percent}%"
        androidx.core.app.NotificationManagerCompat.from(ctx).notify(
            7_800,
            androidx.core.app.NotificationCompat.Builder(ctx, "bedtime")
                .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(io.github.prithirajn.readync.R.drawable.lucide_book_open)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
                .setContentTitle("Wind down with ${book.displayTitle}?")
                .setContentText("You're on $where. A few pages before sleep beats the scroll.")
                .setContentIntent(Notices.openApp(ctx, io.github.prithirajn.readync.MainActivity.ACTION_OPEN_BOOK, book.document, 78))
                .setAutoCancel(true)
                .build(),
        )
        return androidx.work.ListenableWorker.Result.success()
    }
}
