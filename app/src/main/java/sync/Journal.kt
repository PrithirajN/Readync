package io.github.prithirajn.readync.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import io.github.prithirajn.readync.MainActivity
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.ReadyncApp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.JournalEntry
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store

/**
 * Your reading journal: short dated entries on a book, each with where you were in it. Written on
 * the book's Journal tab, from the Library's "Write a line", or straight from the notification that
 * comes after a reading session (a preset tapped, or a line typed in the notification itself).
 */
object Journal {

    /** Quick answers: offered as chips in the app and as smart replies in the notification. */
    val PRESETS = listOf(
        "Couldn't put it down", "Slow going", "Didn't see that coming", "Made me think",
        "Beautiful writing", "Lost the thread", "Hit me hard", "Laughed out loud",
    )

    /** The notification offers fewer: the ones that read at a glance. */
    private val NOTICE_PRESETS = listOf("Couldn't put it down", "Slow going", "Didn't see that coming", "Made me think", "Hit me hard")

    const val ASK_KEY = "journal.ask"
    private const val SEEN = "journal.seen."
    private const val ASKED_AT = "journal.askedAt"
    private const val CHANNEL = "journal"
    private const val REPLY = "journal.reply"
    private const val ACTION_SAVE = "io.github.prithirajn.trackersync.JOURNAL_SAVE"
    private const val ACTION_SKIP = "io.github.prithirajn.trackersync.JOURNAL_SKIP"
    private const val EXTRA_DOC = "document"
    private const val EXTRA_ID = "notice"

    /** A session counts as over once the reader has been quiet this long. */
    private const val QUIET_S = 15 * 60L
    /** At most one ask in this long, whatever the book. */
    private const val GAP_S = 3 * 3600L

    fun entries(s: Snapshot, document: String): List<JournalEntry> =
        (s.journal[document] ?: emptyList()).sortedByDescending { it.at }

    /** Every entry, newest first, with its book (entries of books since removed are left out). */
    fun all(s: Snapshot): List<Pair<Book, JournalEntry>> =
        s.journal.flatMap { (doc, list) -> s.books[doc]?.let { b -> list.map { b to it } } ?: emptyList() }.sortedByDescending { it.second.at }

    fun asks(s: Snapshot): Boolean = s.extras[ASK_KEY] != "0"

    fun setAsks(store: Store, on: Boolean) = store.update { s -> s.copy(extras = s.extras + (ASK_KEY to if (on) "1" else "0")) }

    /** Where you are in the book now, as the entry keeps it. */
    private fun placeOf(b: Book): Pair<Double?, Int?> {
        val pct = b.shownPercentage.takeIf { it > 0.0 }
        val page = b.currentPage ?: b.pageCount?.let { n -> pct?.let { Math.round(it * n).toInt().coerceIn(1, n) } }
        return pct to page
    }

    fun add(store: Store, document: String, text: String, preset: String? = null, from: String = "you"): JournalEntry? {
        val t = text.trim()
        if (t.isEmpty() && preset == null) return null
        var made: JournalEntry? = null
        store.update { s ->
            val b = s.books[document] ?: return@update s
            val (pct, page) = placeOf(b)
            val e = JournalEntry(
                id = java.util.UUID.randomUUID().toString(),
                at = System.currentTimeMillis() / 1000,
                text = t, preset = preset, percent = pct, page = page, from = from,
            )
            made = e
            s.copy(journal = s.journal + (document to ((s.journal[document] ?: emptyList()) + e)))
        }
        return made
    }

    fun edit(store: Store, document: String, id: String, text: String, preset: String?) = store.update { s ->
        val list = s.journal[document] ?: return@update s
        s.copy(journal = s.journal + (document to list.map { if (it.id == id) it.copy(text = text.trim(), preset = preset) else it }))
    }

    fun remove(store: Store, document: String, id: String) = store.update { s ->
        val list = (s.journal[document] ?: return@update s).filterNot { it.id == id }
        s.copy(journal = if (list.isEmpty()) s.journal - document else s.journal + (document to list))
    }

    /**
     * Entries' pages worked out again from their percent when the book's print page count changed
     * (25 Dec: Binti's count went from crosspoint-sync's 311 to 112, and an entry at 20% still said
     * p.61, after the p.49 you're on now). Only for books whose place comes as a percent (no reader
     * page), so a page the reader itself gave is never changed. Same snapshot when nothing moved.
     */
    fun repaged(s: io.github.prithirajn.readync.data.Snapshot): io.github.prithirajn.readync.data.Snapshot {
        var changed = false
        val j = s.journal.mapValues { (doc, list) ->
            val b = s.books[doc]
            val n = b?.pageCount?.takeIf { it > 0 }
            if (b == null || n == null || b.currentPage != null) list
            else list.map { e ->
                val want = e.percent?.takeIf { it > 0 }?.let { Math.round(it * n).toInt().coerceIn(1, n) }
                if (want != null && e.page != null && e.page != want) { changed = true; e.copy(page = want) } else e
            }
        }
        return if (changed) s.copy(journal = j) else s
    }

    /** One line for the entry's place: "p. 143 · 72%", "72%", or null. */
    fun placeLabel(e: JournalEntry): String? = listOfNotNull(
        e.page?.let { "p. $it" },
        e.percent?.let { "${Math.round(it * 100)}%" },
    ).joinToString(" · ").ifEmpty { null }

    // ---- after a reading session ------------------------------------------------------------

    /**
     * After a sync: a book you're reading that moved on since last looked at, with the reader quiet
     * for a while (the session is over), gets one notification asking how it went. Not at night,
     * not more than once in a few hours, never for a first look at a book.
     */
    fun afterSession(context: Context, store: Store) {
        if (io.github.prithirajn.readync.data.Demo.on) return
        val s = store.snapshot
        val now = System.currentTimeMillis() / 1000
        val reading = s.books.values.filter { it.status == ReadStatus.READING && !it.held }
        if (reading.isEmpty()) return
        // Remember where each book was, and pick the one that moved and has gone quiet.
        var pick: Pair<Book, Int>? = null
        val seenNow = mutableMapOf<String, String>()
        for (b in reading) {
            val was = s.extras[SEEN + b.document]?.toDoubleOrNull()
            val quiet = now - b.timestamp >= QUIET_S
            if (was == null) { seenNow[SEEN + b.document] = b.percentage.toString(); continue }
            val moved = b.percentage - was
            val pages = b.pageCount?.let { Math.round(moved * it).toInt() }
            val enough = if (pages != null) pages >= 3 else moved >= 0.01
            if (moved > 0 && enough && quiet) {
                if (pick == null || b.timestamp > pick.first.timestamp) pick = b to (pages ?: 0)
            } else if (moved < 0) seenNow[SEEN + b.document] = b.percentage.toString()
        }
        val chosen = pick
        val asked = s.extras[ASKED_AT]?.toLongOrNull() ?: 0L
        val hour = java.time.LocalTime.now().hour
        val canAsk = chosen != null && asks(s) && now - asked >= GAP_S && hour in 7..22 && allowed(context)
        if (chosen != null) seenNow[SEEN + chosen.first.document] = chosen.first.percentage.toString()
        if (canAsk) seenNow[ASKED_AT] = now.toString()
        if (seenNow.isNotEmpty()) store.update { it.copy(extras = it.extras + seenNow) }
        if (canAsk && chosen != null) runCatching { notify(context, chosen.first, chosen.second) }
    }

    private fun allowed(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 33 ||
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun noticeId(document: String) = 7_960 + (document.hashCode() and 0x3F)

    private fun notify(context: Context, b: Book, pages: Int) {
        context.getSystemService(NotificationManager::class.java)
            ?.createNotificationChannel(NotificationChannel(CHANNEL, "Journal after reading", NotificationManager.IMPORTANCE_DEFAULT))
        val id = noticeId(b.document)
        val code = id * 4
        val reply = RemoteInput.Builder(REPLY)
            .setLabel("A line for your journal")
            .setChoices(NOTICE_PRESETS.toTypedArray())
            .build()
        val save = PendingIntent.getBroadcast(
            context, code,
            Intent(context, JournalReceiver::class.java).setAction(ACTION_SAVE).putExtra(EXTRA_DOC, b.document).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val skip = PendingIntent.getBroadcast(
            context, code + 1,
            Intent(context, JournalReceiver::class.java).setAction(ACTION_SKIP).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            context, code + 2,
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_JOURNAL).putExtra(MainActivity.EXTRA_DOCUMENT, b.document)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (pages > 0) "$pages pages of ${b.displayTitle}" else "You read ${b.displayTitle}"
        NotificationManagerCompat.from(context).notify(
            id,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.ic_stat_sync)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
                .setContentTitle(title)
                .setContentText("How did it go? Tap an answer or write a line for your journal.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .addAction(
                    NotificationCompat.Action.Builder(R.drawable.ic_stat_sync, "Write in journal", save)
                        .addRemoteInput(reply)
                        .setAllowGeneratedReplies(false)
                        .build(),
                )
                .addAction(NotificationCompat.Action.Builder(0, "Not now", skip).build())
                .build(),
        )
    }

    internal fun received(context: Context, intent: Intent) {
        val id = intent.getIntExtra(EXTRA_ID, 0)
        val nm = NotificationManagerCompat.from(context)
        if (intent.action == ACTION_SKIP) { nm.cancel(id); return }
        val doc = intent.getStringExtra(EXTRA_DOC) ?: run { nm.cancel(id); return }
        val said = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REPLY)?.toString()?.trim().orEmpty()
        if (said.isEmpty()) { nm.cancel(id); return }
        val store = (context.applicationContext as ReadyncApp).store
        // A preset tapped comes back as its own words: kept as the preset, not as typed text.
        val preset = PRESETS.firstOrNull { it.equals(said, ignoreCase = true) }
        add(store, doc, if (preset != null) "" else said, preset, from = "notification")
        val title = store.snapshot.books[doc]?.displayTitle ?: "your book"
        runCatching {
            nm.notify(
                id,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.ic_stat_sync)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
                    .setContentTitle("In your journal")
                    .setContentText("${preset ?: said} · $title")
                    .setTimeoutAfter(4000)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}

/** Takes the answer given in the journal notification (a preset or a typed line). */
class JournalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val done = goAsync()
        Thread {
            try { runCatching { Journal.received(context, intent) } } finally { done.finish() }
        }.start()
    }
}
