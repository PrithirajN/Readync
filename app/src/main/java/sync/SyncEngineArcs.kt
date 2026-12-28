package io.github.prithirajn.readync.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.prithirajn.readync.MainActivity
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.source.Arcs
import io.github.prithirajn.readync.source.SiteReading
import io.github.prithirajn.readync.source.WebNovels

/**
 * Your ARC shelves read again (every 12 hours each), in the unseen browser that has your sign-in
 * there: new approvals come in, dates and "feedback sent" follow the site. Signed out → said once on
 * the site's page under Sources, nothing else changes.
 */
internal fun SyncEngine.arcShelves() {
    val now = System.currentTimeMillis() / 1000
    for (site in Arcs.linked(store.snapshot)) {
        if (SyncEngine.syncWanted) return
        if (now - (store.snapshot.extras[Arcs.atKey(site)]?.toLongOrNull() ?: 0L) < 12 * 3600L) continue
        store.update { s -> s.copy(extras = s.extras + (Arcs.atKey(site) to now.toString())) }
        val html = WebNovels.signedInPage(site.shelf)
        if (html == null || SiteReading.signedOut(html)) {
            if (store.snapshot.extras[Arcs.outKey(site)] == null) store.log(null, "${site.title}: signed out; sign in again under Sync › Sources › ARC reviews", error = true)
            store.update { s -> s.copy(extras = s.extras + (Arcs.outKey(site) to now.toString())) }
            continue
        }
        val first = Arcs.parse(site, html)
        // The shelf's history too (Feedback Sent, Will Not Give Feedback), a few pages of each.
        val more = ArrayList<Arcs.Item>()
        for ((url, part) in Arcs.parts(site, html)) {
            var next: String? = url
            var pages = 0
            while (next != null && pages < 10 && !SyncEngine.syncWanted) {
                val page = WebNovels.signedInPage(next) ?: break
                more += Arcs.inPart(Arcs.parse(site, page).items, part, page)
                next = Arcs.nextPage(site, page)?.takeIf { it != next }
                pages++
            }
        }
        val shelf = first.copy(items = (first.items + more).distinctBy { it.id })
        if (shelf.items.isEmpty()) continue
        val n = Arcs.bringIn(store, site, shelf) { past -> arcFromTrackers(past) }
        if (n > 0) store.log(null, "${site.title}: $n new ARC${if (n == 1) "" else "s"} on Want to read")
    }
}

/**
 * Past ARCs not in your library yet, looked for in the libraries of the trackers Readync can read
 * (Goodreads, StoryGraph, Hardcover, Seekquel…): one found there is brought in from there, with your
 * read dates, rating and review, and linked to that entry, so nothing is sent there again. ARC id → document.
 */
internal fun SyncEngine.arcFromTrackers(past: List<Arcs.Item>): Map<String, String> {
    val out = HashMap<String, String>()
    val todo = past.toMutableList()
    for (t in io.github.prithirajn.readync.trackers.Trackers.all) {
        if (todo.isEmpty()) break
        if (!t.readsLibrary) continue
        val svc = store.snapshot.service(t.id)
        if (!svc.linked || !svc.enabled || svc.needsReauth) continue
        val session = io.github.prithirajn.readync.trackers.Session(svc.credential)
        val lib = libraries[t.id] ?: runCatching { t.library(session) }.getOrNull()?.also { libraries[t.id] = it } ?: continue
        SyncEngine.keepSession(store, t.id, session)
        val found = todo.mapNotNull { a -> lib.firstOrNull { b -> Matcher.sameBook(a.title, a.author, b.title, b.author) }?.let { a to it } }
        if (found.isEmpty()) continue
        runCatching { importLibrary(t, found.map { it.second }) }
        for ((a, b) in found) {
            val s = store.snapshot
            val doc = SyncEngine.importedDocument(t.id, b.id).takeIf { it in s.books }
                ?: s.books.values.firstOrNull { x -> x.title != null && Matcher.sameBook(b.title, b.author, x.title, x.author) }?.document
                ?: continue
            out[a.id] = doc
            todo.remove(a)
        }
    }
    return out
}

/** A reminder three days before an ARC's review is due or it archives: once per deadline, 9:00–21:59. */
object ArcNotices {
    private const val CHANNEL = "arcs"

    fun run(context: Context, store: Store) {
        val hour = java.time.LocalTime.now().hour
        if (hour !in 9..21) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val s = store.snapshot
        val today = Arcs.today()
        for ((doc, info) in Arcs.dueSoon(s, days = 3, today = today)) {
            val d = info.deadline ?: continue
            if (d < today || s.extras[Arcs.toldKey(doc)] == d.toString()) continue
            val b = s.books[doc] ?: continue
            store.update { x -> x.copy(extras = x.extras + (Arcs.toldKey(doc) to d.toString())) }
            context.getSystemService(NotificationManager::class.java)
                ?.createNotificationChannel(NotificationChannel(CHANNEL, "ARC deadlines", NotificationManager.IMPORTANCE_DEFAULT))
            val id = 7_990 + (doc.hashCode() and 0x3F)
            val open = PendingIntent.getActivity(
                context, id,
                Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_BOOK).putExtra(MainActivity.EXTRA_DOCUMENT, doc)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            runCatching {
                NotificationManagerCompat.from(context).notify(
                    id,
                    NotificationCompat.Builder(context, CHANNEL)
                        .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.ic_stat_sync)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
                        .setContentTitle(b.displayTitle)
                        .setContentText("ARC from ${info.site.title}: ${Arcs.when_(info, today) ?: "due soon"}")
                        .setContentIntent(open)
                        .setAutoCancel(true)
                        .build(),
                )
            }
        }
    }
}

/** Your BookFunnel library read again every 12 hours, in the unseen browser that has your sign-in there. */
internal fun SyncEngine.bookFunnelLibrary() {
    val bf = io.github.prithirajn.readync.source.BookFunnel
    if (!bf.on(store.snapshot)) return
    val now = System.currentTimeMillis() / 1000
    if (now - (store.snapshot.extras[bf.AT]?.toLongOrNull() ?: 0L) < 12 * 3600L) return
    store.update { s -> s.copy(extras = s.extras + (bf.AT to now.toString())) }
    val html = WebNovels.signedInPage(bf.LIBRARY)
    if (html == null || !bf.isLibrary(html)) {
        if (store.snapshot.extras[bf.OUT] == null) store.log(null, "BookFunnel: signed out; sign in again under Sync › Sources › BookFunnel", error = true)
        store.update { s -> s.copy(extras = s.extras + (bf.OUT to now.toString())) }
        return
    }
    val n = bf.bringIn(store, bf.parse(html))
    if (n > 0) store.log(null, "BookFunnel: $n new book${if (n == 1) "" else "s"} on Want to read")
}
