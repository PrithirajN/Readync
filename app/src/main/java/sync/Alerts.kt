package io.github.prithirajn.readync.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.prithirajn.readync.MainActivity
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.source.Arcs
import io.github.prithirajn.readync.source.WebNovels
import org.json.JSONObject

/**
 * Your own alerts (22 Dec 2026, his ask: "custom notification for books for a specific author or
 * genre"): authors you follow (read or not), genres you follow, and, if you want, a followed author's
 * new book listed on NetGalley. Kept in extras: `alerts.authors` and `alerts.genres` (one a line),
 * `alerts.arcs` = "1", `alerts.told.<key>` (said once), `alerts.arc.<id>` (a NetGalley find, JSON),
 * `alerts.arcAt.<author>` (looked at, daily).
 *
 * Authors are looked up the way "Authors you've read" already is (Goodreads, else Hardcover; their
 * announced and coming books) and come under Releases; genres are matched against Coming soon (Reactor's
 * lists, upcoming LitRPG, manga and comics). Each is told once, when first seen.
 */
object Alerts {
    const val AUTHORS = "alerts.authors"
    const val GENRES = "alerts.genres"
    const val ARCS = "alerts.arcs"
    private const val CHANNEL = "alerts"

    /** The genres Coming soon sorts by, to pick from. */
    val GENRE_CHOICES = listOf("Fantasy", "Science fiction", "Horror", "Romantasy", "Young adult", "LitRPG", "Crossover", "Manga", "Comics")

    fun authors(s: Snapshot): List<String> = s.extras[AUTHORS]?.split('\n')?.map { it.trim() }?.filter { it.length > 1 }.orEmpty()
    fun genres(s: Snapshot): List<String> = s.extras[GENRES]?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
    fun arcsOn(s: Snapshot) = s.extras[ARCS] == "1"

    fun follows(s: Snapshot, author: String?): Boolean =
        author != null && authors(s).any { Matcher.authorsAgree(it, author) == true || Matcher.baseTitle(it) == Matcher.baseTitle(author) }

    private fun genreHit(s: Snapshot, genre: String?): Boolean {
        val g = genre?.lowercase() ?: return false
        return genres(s).any { f -> val x = f.lowercase(); g.contains(x) || x.contains(g) || (x == "science fiction" && g.contains("sci")) }
    }

    fun setAuthors(store: Store, list: List<String>) = store.update { x ->
        val v = list.map { it.trim() }.filter { it.length > 1 }.distinctBy { Matcher.baseTitle(it) }.joinToString("\n")
        x.copy(extras = if (v.isEmpty()) x.extras - AUTHORS else x.extras + (AUTHORS to v))
    }

    fun setGenres(store: Store, list: List<String>) = store.update { x ->
        val v = list.distinct().joinToString("\n")
        x.copy(extras = if (v.isEmpty()) x.extras - GENRES else x.extras + (GENRES to v))
    }

    fun setArcs(store: Store, on: Boolean) = store.update { x -> x.copy(extras = if (on) x.extras + (ARCS to "1") else x.extras - ARCS) }

    /** What to say: followed authors' books and followed genres' books not told yet, seen in the last two weeks. */
    fun news(s: Snapshot, nowS: Long = System.currentTimeMillis() / 1000): List<Triple<String, String, String>> {
        val out = ArrayList<Triple<String, String, String>>()
        val recent = nowS - 14 * 86_400
        for (r in s.releases.values) {
            if (r.skipped || r.seenAt < recent) continue
            val key = "alerts.told.${r.key}"
            if (s.extras[key] != null) continue
            val day = r.date?.let { java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy").format(java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault())) }
            when {
                r.kind == "author" && follows(s, r.author ?: r.series) ->
                    out += Triple(key, "New from ${r.author ?: r.series}: ${r.title}", listOfNotNull(day?.let { "Out $it" }, r.number).joinToString(" \u00B7 ").ifEmpty { "Announced" })
                r.kind == "sff" && (genreHit(s, r.genre) || follows(s, r.author)) ->
                    out += Triple(key, "${r.genre ?: "Coming soon"}: ${r.title}", listOfNotNull(r.author, day?.let { "out $it" }).joinToString(" \u00B7 "))
            }
        }
        // A followed author's book listed on NetGalley.
        for ((k, v) in s.extras) {
            if (!k.startsWith("alerts.arc.") || k.startsWith("alerts.arcAt.")) continue
            val key = "alerts.told.$k"
            if (s.extras[key] != null) continue
            val o = runCatching { JSONObject(v) }.getOrNull() ?: continue
            out += Triple(key, "On NetGalley: ${o.optString("t")}", "By ${o.optString("a")} \u00B7 request it there")
        }
        return out
    }

    fun notify(context: Context, store: Store) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val news = news(store.snapshot)
        if (news.isEmpty()) return
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(CHANNEL, "Your alerts (authors and genres)", NotificationManager.IMPORTANCE_DEFAULT))
        val nm = NotificationManagerCompat.from(context)
        for ((i, n) in news.take(3).withIndex()) {
            runCatching {
                nm.notify(
                    8_100 + (n.first.hashCode() and 0x3FF),
                    NotificationCompat.Builder(context, CHANNEL).setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.lucide_book_open)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
                        .setContentTitle(n.second).setContentText(n.third)
                        .setContentIntent(Notices.openApp(context, MainActivity.ACTION_RELEASES, code = 60 + i)).setAutoCancel(true).build(),
                )
            }
        }
        if (news.size > 3) runCatching {
            nm.notify(
                8_099,
                NotificationCompat.Builder(context, CHANNEL).setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.lucide_book_open)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
                    .setContentTitle("${news.size - 3} more from your alerts").setContentText(news.drop(3).take(4).joinToString(", ") { it.second.substringAfter(": ") })
                    .setContentIntent(Notices.openApp(context, MainActivity.ACTION_RELEASES, code = 59)).setAutoCancel(true).build(),
            )
        }
        val now = (System.currentTimeMillis() / 1000).toString()
        store.update { x -> x.copy(extras = x.extras + news.associate { it.first to now }) }
    }
}

/**
 * NetGalley's catalog for each followed author (when NetGalley is linked and "ARCs too" is on): its
 * search in the signed-in browser, once a day per author, three authors a run. Only their own books
 * (the author must agree), and not ones already on your shelf. Only read; nothing is requested.
 */
internal fun SyncEngine.arcAuthorWatch() {
    val s0 = store.snapshot
    if (!Alerts.arcsOn(s0) || Arcs.Site.NETGALLEY !in Arcs.linked(s0)) return
    val now = System.currentTimeMillis() / 1000
    var looked = 0
    for (author in Alerts.authors(s0)) {
        if (looked >= 3 || SyncEngine.syncWanted) return
        val atKey = "alerts.arcAt.${Matcher.baseTitle(author)}"
        if (now - (store.snapshot.extras[atKey]?.toLongOrNull() ?: 0L) < 86_400) continue
        looked++
        store.update { x -> x.copy(extras = x.extras + (atKey to now.toString())) }
        val html = WebNovels.signedInPage("https://www.netgalley.com/catalog/search?text=" + java.net.URLEncoder.encode(author, "UTF-8")) ?: continue
        val mine = Arcs.all(store.snapshot).values.map { it.url }.toSet()
        for (it in Arcs.parse(Arcs.Site.NETGALLEY, html).items) {
            if (it.url in mine || Matcher.authorsAgree(author, it.author) != true) continue
            val k = "alerts.arc.${it.id}"
            if (store.snapshot.extras[k] != null) continue
            val o = JSONObject().put("t", it.title).put("a", it.author ?: author).put("u", it.url).put("at", now)
            store.update { x -> x.copy(extras = x.extras + (k to o.toString())) }
        }
    }
}
