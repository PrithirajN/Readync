package io.github.prithirajn.readync.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.prithirajn.readync.MainActivity
import io.github.prithirajn.readync.R
import java.util.concurrent.ConcurrentHashMap

/**
 * Android 16's Live Updates: a notification pinned at the top of the shade, with a chip by the
 * clock, for something under way that you started: a reading session, a book downloading, a post
 * being read for its books, a sync. On Android 16 each has a colourful progress bar in the app's
 * riso inks, with a little rider on it (a bookmark at your page, a magnifier over the covers, a
 * book carried from your sources to your trackers), a dot for each milestone (a book found, where
 * this session began) and a star at the end. Older Android versions get the same as an ordinary
 * notification with a plain bar.
 */
object LiveUpdates {

    private const val CHANNEL = "live-updates"
    const val TIMER_ID = 4100
    const val SYNC_ID = 4101
    const val POST_ID = 4102
    const val SHELF_ID = 4103
    const val BOOKSHELF_ID = 4104
    const val LOOKUP_ID = 4105
    private const val DOWNLOAD_BASE = 4200

    // The app's riso inks: red, yellow, teal, pink.
    // The bar's inks follow the look (24 Dec): Riso's printing inks, or the Highlighter's markers.
    private val RED get() = if (io.github.prithirajn.readync.ui.theme.Look.hi) 0xFFFF5C7A.toInt() else 0xFFFF4152.toInt()
    private val YELLOW get() = if (io.github.prithirajn.readync.ui.theme.Look.hi) 0xFFFFD43B.toInt() else 0xFFFFB511.toInt()
    private val TEAL get() = if (io.github.prithirajn.readync.ui.theme.Look.hi) 0xFF63E6A6.toInt() else 0xFF19C2B2.toInt()
    private val PINK get() = if (io.github.prithirajn.readync.ui.theme.Look.hi) 0xFF7CC4FF.toInt() else 0xFFFF6FB5.toInt()
    private val INKS get() = intArrayOf(RED, YELLOW, TEAL, PINK)

    // Android 16's keys, also set as extras for builders that lack the calls.
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"

    /** What the notification's buttons do, by action name (set while the thing is running). */
    internal val handlers = ConcurrentHashMap<String, () -> Unit>()

    /** A progress bar: coloured segments (lengths), dots on it, where it's at, and its rider. */
    private class Bar(
        val segments: List<Pair<Int, Int>>,
        val value: Int,
        @DrawableRes val rider: Int,
        val points: List<Pair<Int, Int>> = emptyList(),
        @DrawableRes val end: Int? = null,
        val indeterminate: Boolean = false,
    ) {
        val max: Int get() = segments.sumOf { it.first }.coerceAtLeast(1)
    }

    /** One live notification, built the Android 16 way where there is one. */
    private class Live(
        val title: String,
        val text: String,
        val chip: String?,
        val open: PendingIntent,
        val bar: Bar?,
        val actions: List<Pair<String, PendingIntent>> = emptyList(),
        val chronoFrom: Long? = null,
        val bigText: String? = null,
    )

    private fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun channel(context: Context) {
        val ch = NotificationChannel(CHANNEL, "Live updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "A reading session, a download or a sync you started, while it's under way"
            setSound(null, null)
            enableVibration(false)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun open(context: Context, code: Int, action: String? = null, document: String? = null): PendingIntent {
        val i = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        action?.let { i.action = it }
        document?.let { i.putExtra(MainActivity.EXTRA_DOCUMENT, it) }
        return PendingIntent.getActivity(context, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun button(context: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, code,
            Intent(context, LiveUpdateReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun post(context: Context, id: Int, live: Live) {
        if (!allowed(context)) return
        runCatching { NotificationManagerCompat.from(context).notify(id, build(context, live)) }
    }

    private fun build(context: Context, live: Live): Notification {
        channel(context)
        return if (Build.VERSION.SDK_INT >= 36) modern(context, live) else compat(context, live)
    }

    /**
     * The post-reading notification as it starts, for the job to run as a foreground job under it:
     * reading a post (pictures, text recognition, the on-device model) is heavy, and Android ends a
     * background app that works that hard without one showing.
     */
    fun postStarting(context: Context, key: String): Notification = build(context, Live(
        title = "Finding the books in a post",
        text = "Reading the post",
        chip = "Reading",
        open = open(context, 48),
        bar = Bar(listOf(100 to YELLOW), 0, R.drawable.live_magnifier, indeterminate = true),
        actions = listOf("Stop" to button(context, "post.stop:$key", 49)),
    ))

    /** Android 16: the promoted Live Update with its ProgressStyle bar. */
    @RequiresApi(36)
    private fun modern(context: Context, l: Live): Notification {
        val b = Notification.Builder(context, CHANNEL)
            .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.ic_stat_sync)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
            .setContentTitle(l.title)
            .setContentText(l.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(l.open)
        // Asked to be promoted to a Live Update (the flag, as Android 16.0's builder has no call for it).
        b.addExtras(android.os.Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        l.chip?.let { b.setShortCriticalText(it) }
        if (l.chronoFrom != null) b.setUsesChronometer(true).setShowWhen(true).setWhen(l.chronoFrom) else b.setShowWhen(false)
        for ((label, pi) in l.actions) b.addAction(Notification.Action.Builder(null as Icon?, label, pi).build())
        val bar = l.bar
        if (bar != null) {
            val ps = Notification.ProgressStyle()
                .setStyledByProgress(true)
                .setProgressSegments(bar.segments.filter { it.first > 0 }.map { (len, ink) -> Notification.ProgressStyle.Segment(len).setColor(ink) })
                .setProgressPoints(bar.points.filter { it.first in 1 until bar.max }.distinctBy { it.first }.take(32).map { (at, ink) -> Notification.ProgressStyle.Point(at).setColor(ink) })
                .setProgress(bar.value.coerceIn(0, bar.max))
                .setProgressTrackerIcon(Icon.createWithResource(context, bar.rider))
                .setProgressIndeterminate(bar.indeterminate)
            bar.end?.let { ps.setProgressEndIcon(Icon.createWithResource(context, it)) }
            b.setStyle(ps)
        } else if (l.bigText != null) b.setStyle(Notification.BigTextStyle().bigText(l.bigText))
        return b.build()
    }

    /** Before Android 16: the same as an ordinary notification with a plain bar. */
    private fun compat(context: Context, l: Live): Notification {
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.ic_stat_sync)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
            .setContentTitle(l.title)
            .setContentText(l.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(l.open)
            .addExtras(android.os.Bundle().apply {
                putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
                l.chip?.let { putString(EXTRA_SHORT_CRITICAL_TEXT, it) }
            })
        if (l.chronoFrom != null) b.setUsesChronometer(true).setShowWhen(true).setWhen(l.chronoFrom) else b.setShowWhen(false)
        for ((label, pi) in l.actions) b.addAction(0, label, pi)
        l.bar?.let { bar -> b.setProgress(bar.max, bar.value.coerceIn(0, bar.max), bar.indeterminate) }
        l.bigText?.let { b.setStyle(NotificationCompat.BigTextStyle().bigText(it)) }
        return b.build()
    }

    fun cancel(context: Context, id: Int) {
        if (id == POST_ID) foundAt.clear()
        runCatching { NotificationManagerCompat.from(context).cancel(id) }
    }

    // ---- 1. Reading session ----

    /**
     * The reading timer: the clock running on the chip (or "Paused"). The bar is the book: the pages
     * read before this session in teal, the rest in red, a yellow dot where this session began, and
     * a bookmark at your page riding toward the star at the end.
     */
    fun timer(
        context: Context, document: String, title: String, elapsedMs: Long, running: Boolean,
        page: Int, pagesThisSession: Int, pageCount: Int?,
    ) {
        val pages = "$pagesThisSession page${if (pagesThisSession == 1) "" else "s"} this session"
        val text = listOfNotNull(
            if (pageCount != null && pageCount > 0) "Page $page of $pageCount" else "Page $page",
            pages,
            if (!running) "paused" else null,
        ).joinToString(" · ")
        val bar = pageCount?.takeIf { it > 0 }?.let { total ->
            val began = (page - pagesThisSession).coerceIn(0, total)
            Bar(
                segments = listOf(began to TEAL, (total - began) to RED),
                value = page.coerceIn(0, total),
                rider = R.drawable.live_bookmark,
                points = if (pagesThisSession > 0) listOf(began to YELLOW) else emptyList(),
                end = R.drawable.live_star,
            )
        }
        post(context, TIMER_ID, Live(
            title = title,
            text = text,
            chip = if (running) null else "Paused",
            open = open(context, 41, MainActivity.ACTION_OPEN_BOOK, document),
            bar = bar,
            actions = listOf(
                (if (running) "Pause" else "Resume") to button(context, if (running) "timer.pause" else "timer.resume", 42),
                "End" to button(context, "timer.end", 43),
            ),
            // The chip counts up from when the session (less its pauses) began.
            chronoFrom = if (running) System.currentTimeMillis() - elapsedMs else null,
        ))
    }

    // ---- 2. Downloads from your catalogs ----

    fun downloadId(key: String) = DOWNLOAD_BASE + (key.hashCode() and 0x3FF)

    /** A book downloading: how much, how fast, how long left (the percentage on the chip), with Cancel. */
    fun download(context: Context, key: String, name: String, server: String, stage: String, done: Long, total: Long, bytesPerSec: Double) {
        val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else null
        val left = if (total > 0 && bytesPerSec > 1) ((total - done) / bytesPerSec).toLong() else null
        val text = listOfNotNull(
            if (total > 0) "${mb(done)} of ${mb(total)}" else if (done > 0) mb(done) else stage,
            if (bytesPerSec > 1) "${mb(bytesPerSec.toLong())}/s" else null,
            left?.let { if (it >= 60) "${it / 60} min left" else "${it}s left" },
        ).joinToString(" · ")
        post(context, downloadId(key), Live(
            title = name,
            text = "$text · from $server",
            chip = pct?.let { "$it%" } ?: "…",
            open = open(context, 44),
            bar = Bar(listOf(100 to PINK), pct ?: 0, R.drawable.live_arrow, end = R.drawable.live_book, indeterminate = pct == null),
            actions = listOf("Cancel" to button(context, "download.cancel:$key", 45 + (key.hashCode() and 0xFF))),
            bigText = "$text\nFrom $server",
        ))
    }

    /** The download done: an ordinary notification to open the book (the live one goes). */
    fun downloaded(context: Context, key: String, name: String, uri: Uri, type: String) {
        cancel(context, downloadId(key))
        if (!allowed(context)) return
        channel(context)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.ic_stat_sync)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
            .setContentTitle("Downloaded")
            .setContentText(name)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 46 + (key.hashCode() and 0xFF), Intent.createChooser(view, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        runCatching { NotificationManagerCompat.from(context).notify(downloadId(key) + 1000, b.build()) }
    }

    private fun mb(bytes: Long): String =
        if (bytes >= 1_000_000) String.format(java.util.Locale.US, "%.1f MB", bytes / 1_000_000.0) else "${(bytes / 1000).coerceAtLeast(1)} KB"

    // ---- 3. A post being read for its books ----

    /** Where on the bar each book was found (a teal dot each), for the post being read. */
    private val foundAt = java.util.Collections.synchronizedList(ArrayList<Int>())
    private val FOUND = Regex("""(\d+) found""")

    /**
     * A shared post being read: the step ("Looking up cover 3 of 18 · 2 found") with its count on
     * the chip, a bar of the covers in turns of the four inks with a magnifier sweeping along it and
     * a dot dropped for every book found, and Stop. [total] 0 = a step with no count yet.
     */
    fun postReading(context: Context, key: String, step: String, done: Int, total: Int) {
        if (step == "Reading the post") foundAt.clear()
        val found = FOUND.find(step)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        if (total > 0) synchronized(foundAt) { while (foundAt.size < found) foundAt.add(done.coerceIn(1, total)) }
        val bar = if (total > 0) Bar(
            segments = (0 until total).map { 1 to INKS[it % INKS.size] },
            value = done.coerceIn(0, total),
            rider = R.drawable.live_magnifier,
            points = synchronized(foundAt) { foundAt.map { it to TEAL } },
            end = R.drawable.live_book,
        ) else Bar(listOf(100 to YELLOW), 0, R.drawable.live_magnifier, indeterminate = true)
        val title = when {
            found == 1 -> "Found a book in the post"
            found > 1 -> "Found $found books so far"
            else -> "Finding the books in a post"
        }
        post(context, POST_ID, Live(
            title = title,
            text = step.replace(FOUND, "").trimEnd(' ', '·'),
            chip = if (total > 0) "$done/$total" else "Reading",
            open = open(context, 48),
            bar = bar,
            actions = listOf("Stop" to button(context, "post.stop:$key", 49)),
        ))
    }

    /**
     * Web novels going to the reader (8 Dec): the step ("Chapter 12 of 40: …") with its count on the
     * chip, a bar along the chapters, and Stop (between chapters; what's fetched is kept).
     */
    fun shelf(context: Context, title: String, step: String, done: Int, total: Int): Notification {
        val bar = if (total > 0) Bar(listOf(total to TEAL), done.coerceIn(0, total), R.drawable.live_book)
            else Bar(listOf(100 to TEAL), 0, R.drawable.live_book, indeterminate = true)
        val n = build(context, Live(
            title = title,
            text = step,
            chip = if (total > 0) "$done/$total" else "Web novel",
            open = open(context, 50),
            bar = bar,
            actions = listOf("Stop" to button(context, "shelf.stop", 51)),
        ))
        if (allowed(context)) runCatching { NotificationManagerCompat.from(context).notify(SHELF_ID, n) }
        return n
    }

    /**
     * Your Notion bookshelf being filled: the step ("Adding your books") with its count on the chip,
     * a book riding a bar toward the star, and Stop (what's in stays in).
     */
    fun bookshelf(context: Context, step: io.github.prithirajn.readync.sync.NotionShelf.Step, show: Boolean = false): Notification {
        val total = step.total
        val n = build(context, Live(
            title = "Filling your bookshelf",
            text = if (total > 0) "${step.what} · ${step.done} of $total" else step.what,
            chip = if (total > 0) "${step.done}/$total" else "Notion",
            open = open(context, 52),
            bar = if (total > 0) Bar(listOf(total to TEAL), step.done.coerceIn(0, total), R.drawable.live_book, end = R.drawable.live_star)
                else Bar(listOf(100 to YELLOW), 0, R.drawable.live_book, indeterminate = true),
            actions = listOf("Stop" to button(context, "bookshelf.stop", 53)),
        ))
        if (show && allowed(context)) runCatching { NotificationManagerCompat.from(context).notify(BOOKSHELF_ID, n) }
        return n
    }

    /** The bookshelf filled (tap to open it in Notion), or what stopped it. */
    fun bookshelfDone(context: Context, error: String?, books: Int, link: String?) {
        if (!allowed(context)) return
        channel(context)
        val tap = if (error == null && link != null) PendingIntent.getActivity(context, 54, Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) else open(context, 52)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.ic_stat_sync)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
            .setContentTitle(if (error == null) "Your bookshelf is up to date" else "Your bookshelf isn't finished")
            .setContentText(error ?: "$books book${if (books == 1) "" else "s"} in Notion. Tap to open it.")
            .setSilent(true).setAutoCancel(true).setContentIntent(tap)
        runCatching { NotificationManagerCompat.from(context).notify(BOOKSHELF_ID + 1000, b.build()) }
    }

    /** A long look-up going on by itself: how far it is, with Stop ([stop], one of [handlers]); tapping it opens [action]'s page. */
    fun job(context: Context, id: Int, title: String, done: Int, total: Int, chip: String, stop: String, action: String, show: Boolean = false): Notification {
        val n = build(context, Live(
            title = title,
            text = "$done of $total",
            chip = if (total > 0) "$done/$total" else chip,
            open = open(context, id + 60, action),
            bar = Bar(listOf(total.coerceAtLeast(1) to TEAL), done.coerceIn(0, total.coerceAtLeast(1)), R.drawable.live_book, end = R.drawable.live_star),
            actions = listOf("Stop" to button(context, stop, id + 61)),
        ))
        if (show && allowed(context)) runCatching { NotificationManagerCompat.from(context).notify(id, n) }
        return n
    }

    /** What a [job] found, or what stopped it. */
    fun jobDone(context: Context, id: Int, title: String, text: String, action: String) {
        if (!allowed(context)) return
        channel(context)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.ic_stat_sync)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(open(context, id + 60, action))
        runCatching { NotificationManagerCompat.from(context).notify(id + 1000, b.build()) }
    }

    /** The post's reading done (or stopped): the live alert goes (the result has its own notification). */
    fun postDone(context: Context) = cancel(context, POST_ID)

    // ---- 4. A sync you started ----

    /** The four legs of a sync, in the order they run, with a few warm words for each. */
    private val LEGS = listOf("Waking up CrossPoint", "Gathering pages from your sources", "Peeking at your tracker shelves", "Sending your progress out")

    private fun leg(step: String?): Int = when {
        step == null -> 0
        step.startsWith("Sending") -> 3
        step.startsWith("Tracker shelves") -> 2
        step.startsWith("Reading your sources") || step.startsWith("Checking") -> 1
        else -> 0
    }

    /**
     * A sync you started: a book riding a bar of the four legs (CrossPoint, your sources, your
     * trackers' shelves, sending out) in the four inks, a dot between legs, the leg on the chip and
     * the time it's taken under the title.
     */
    fun sync(context: Context, step: String?, startedAt: Long) {
        val i = leg(step)
        val detail = step?.takeIf { it.startsWith("Sending ") && it.endsWith(" to trackers") && it != "Sending to trackers" }
            ?.removePrefix("Sending ")?.removeSuffix(" to trackers")?.let { "Sending $it out" }
        post(context, SYNC_ID, Live(
            title = "Syncing your reading",
            text = detail ?: LEGS[i],
            chip = "${i + 1}/4",
            open = open(context, 47),
            bar = Bar(
                segments = INKS.map { 25 to it },
                value = i * 25 + 12,
                rider = R.drawable.live_book,
                points = listOf(25 to YELLOW, 50 to YELLOW, 75 to YELLOW),
                end = R.drawable.live_star,
            ),
            chronoFrom = startedAt,
        ))
    }
}

/** The Live Updates' buttons (Pause, Resume, End, Cancel), passed to whatever is running. */
class LiveUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val h = LiveUpdates.handlers[action]
        if (h != null) {
            // Back on the main thread, where the screen's state lives.
            android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { h() } }
        } else {
            // Nothing running answers it any more (the app was closed): the notification goes.
            when {
                action.startsWith("timer.") -> LiveUpdates.cancel(context, LiveUpdates.TIMER_ID)
                action.startsWith("download.cancel:") -> LiveUpdates.cancel(context, LiveUpdates.downloadId(action.removePrefix("download.cancel:")))
                action.startsWith("post.stop:") -> LiveUpdates.cancel(context, LiveUpdates.POST_ID)
                action == "bookshelf.stop" -> io.github.prithirajn.readync.sync.ShelfJob.stop(context)
                action == "shelf.stop" -> { io.github.prithirajn.readync.source.NovelShelf.stop.set(true); LiveUpdates.cancel(context, LiveUpdates.SHELF_ID) }
            }
        }
    }
}
