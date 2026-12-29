package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ProgressAsk
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.trackers.Trackers
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Each book's main source (its "primary"): where its position is trusted from.
 *
 * - A book's primary is the source it first came in from (CrossPoint for CrossPoint's books,
 *   Kindle for one first seen on Kindle…). The order below breaks ties and can grow.
 * - When the primary reports a new position during a sync, the other sources aren't looked at
 *   for that book in that sync (saving their per-book checks, like KOSync's).
 * - A position from another source that's further along isn't taken by itself: the book shows a
 *   card to keep the position here, update to the new one, or (where that source can be written
 *   to) move that source back to the position here. Trackers get nothing for the book until then.
 * - The other sources are ranked for each book (secondary, tertiary…): one whose position you take
 *   moves up, so its reports win over lower-ranked ones.
 * - A source that keeps being further along takes over as the primary, and the old primary
 *   becomes the secondary: when it's more than 10% ahead, or reports reading on 3 days in a row.
 *
 * The sources' own code is unchanged: each one's changes pass through [gate] (on the store),
 * which keeps or holds back each moved book.
 */
object Primary {

    /** The sources, in the order they're trusted when nothing else says (can grow). */
    val ORDER = listOf("crosspoint", "kosync", "koreader", "seekquel", "kindle", "libby", "mihon", "moonreader", "librera", "kobofile", "audible", "hoopla", "everand")

    /** More than this far ahead (0–1), a source takes over as the primary. */
    const val TAKEOVER_LEAD = 0.10

    /** A drop bigger than this (0–1) from the main source is held, and the book asks before using it. */
    const val BIG_DROP = 0.10

    /** A finished book reported this far in (0–1) by any source asks "Reading it again?". */
    const val REREAD_FROM = 0.05

    /** On this many days in a row of reading further, a source takes over as the primary. */
    const val TAKEOVER_DAYS = 3

    /** For sources that report books from the trackers they came from: the book's own origin is the source. */
    const val BY_ORIGIN = "*origin"

    fun name(id: String): String = when (id) {
        "crosspoint" -> "CrossPoint"
        "kosync" -> "KOSync"
        "koreader" -> "KOReader"
        "seekquel" -> "Seekquel"
        "kindle" -> "Kindle"
        "libby" -> "Libby"
        "mihon" -> "Mihon"
        "moonreader" -> "Moon+ Reader"
        "librera" -> "Librera"
        "kobofile" -> "Kobo"
        "audible" -> "Audible"
        "hoopla" -> "hoopla"
        "everand" -> "Everand"
        else -> Trackers.byId(id)?.name ?: id
    }

    /** Sources a position can be written back to (for "move it back"). */
    fun canMoveBack(id: String): Boolean = id == "crosspoint" || id == "kosync" || id == "seekquel" ||
        Trackers.byId(id)?.let { it.writes && it.bringsPositions } == true

    private val current = ThreadLocal<String?>()

    /** Books whose primary reported a new position in this sync: other sources aren't looked at for them. */
    val fresh: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** What changed hands this sync, for the log. */
    val notes = ConcurrentLinkedQueue<String>()

    /** Runs [block] as [source]: every change it makes to the store passes through [gate]. */
    fun <T> within(source: String, block: () -> T): T {
        val prev = current.get()
        current.set(source)
        try {
            return block()
        } finally {
            current.set(prev)
        }
    }

    /** A new sync: nothing reported yet. */
    fun startSync() = fresh.clear()

    /** The primary a book's origin implies, when it hasn't one of its own yet. */
    internal fun inferred(origin: String?): String? = when {
        origin == null -> "crosspoint"
        origin in ORDER -> origin
        origin.startsWith("history:") -> null
        Trackers.byId(origin) != null -> origin
        else -> null
    }

    fun of(s: Snapshot, document: String): String? = s.primaries[document] ?: s.books[document]?.let { inferred(it.origin) }

    /** Where [source] stands for a book: 0 its primary, then its ranked others, then the default order. */
    fun rank(s: Snapshot, document: String, source: String): Int {
        if (of(s, document) == source) return 0
        val ranked = s.sourceRanks[document] ?: emptyList()
        ranked.indexOf(source).takeIf { it >= 0 }?.let { return 1 + it }
        return 100 + ORDER.indexOf(source).let { if (it < 0) ORDER.size else it }
    }

    /** The book's sources by trust: primary, secondary, tertiary… (for showing). */
    fun ranking(s: Snapshot, document: String): List<String> =
        listOfNotNull(of(s, document)) + (s.sourceRanks[document] ?: emptyList()).filter { it != of(s, document) }

    private fun moved(a: Book, b: Book) =
        kotlin.math.abs(a.percentage - b.percentage) > 0.0005 || (b.status != a.status && (b.status == ReadStatus.FINISHED || a.status == ReadStatus.FINISHED))

    /** [b] with its position put back to [a]'s (everything else it learned kept). */
    private fun positionOf(a: Book, b: Book) = b.copy(
        percentage = a.percentage, status = a.status, timestamp = a.timestamp, currentPage = a.currentPage,
        finishedAt = a.finishedAt, manualAt = a.manualAt, held = a.held,
    )

    private fun today() = LocalDate.now().toEpochDay()

    /** [s] with [source]'s run of days for [doc] counted for today; and the count. */
    private fun streak(streaks: MutableMap<String, String>, doc: String, source: String): Int {
        val key = "$doc|$source"
        val (day, count) = streaks[key]?.split(':')?.let { (it.getOrNull(0)?.toLongOrNull() ?: 0L) to (it.getOrNull(1)?.toIntOrNull() ?: 0) } ?: (0L to 0)
        val t = today()
        val next = when (day) {
            t -> count
            t - 1 -> count + 1
            else -> 1
        }
        streaks[key] = "$t:$next"
        return next
    }

    /**
     * The store's check on every change made while a source runs ([within]): books it moved that
     * aren't its own are held back (asked about, or taken over).
     */
    fun gate(old: Snapshot, new: Snapshot): Snapshot {
        val src = current.get() ?: return new
        if (old.books === new.books) return new
        var books: HashMap<String, Book>? = null
        var primaries: HashMap<String, String>? = null
        var ranks: HashMap<String, List<String>>? = null
        var streaks: HashMap<String, String>? = null
        var asks: HashMap<String, ProgressAsk>? = null
        var pending: HashMap<String, io.github.prithirajn.readync.data.Pending>? = null
        var rereadAsks: HashMap<String, ProgressAsk>? = null
        var denied: HashMap<String, Int>? = null
        var toCp = new.toCrossPoint
        var toKo = new.toKosync
        fun books() = books ?: HashMap(new.books).also { books = it }
        fun primaries() = primaries ?: HashMap(new.primaries).also { primaries = it }
        fun ranks() = ranks ?: HashMap(new.sourceRanks).also { ranks = it }
        fun streaks() = streaks ?: HashMap(new.sourceStreaks).also { streaks = it }
        fun asks() = asks ?: HashMap(new.progressAsks).also { asks = it }
        fun pending() = pending ?: HashMap(new.pending).also { pending = it }
        fun rereadAsks() = rereadAsks ?: HashMap(new.rereadAsks).also { rereadAsks = it }
        fun denied() = denied ?: HashMap(new.progressDenied).also { denied = it }
        /** Nothing sent anywhere for [doc] because of this change. */
        fun unqueue(doc: String) {
            val p = pending()
            for (k in new.pending.keys) if (k.endsWith("|$doc")) {
                val was = old.pending[k]
                if (was == null) p.remove(k) else p[k] = was
            }
            if (doc in toCp && doc !in old.toCrossPoint) toCp = toCp - doc
            if (doc in toKo && doc !in old.toKosync) toKo = toKo - doc
        }

        val nowSec = System.currentTimeMillis() / 1000
        for ((doc, nb0) in new.books) {
            // A device whose clock is ahead: its times put back to now (a "newer" report from the
            // future would otherwise win over every real one after it), and a finish day too.
            val nb = if (nb0 !== old.books[doc] && (nb0.timestamp > nowSec + 86_400 || (nb0.finishedAt ?: 0L) > nowSec + 86_400))
                nb0.copy(timestamp = minOf(nb0.timestamp, nowSec), finishedAt = nb0.finishedAt?.let { minOf(it, nowSec) }).also { books()[doc] = it }
            else nb0
            val source = if (src == BY_ORIGIN) nb.origin ?: continue else src
            val ob = old.books[doc]
            if (ob == null) {
                // First seen: where it came from is its primary.
                if (!new.primaries.containsKey(doc) && inferred(nb.origin) != source) primaries()[doc] = source
                continue
            }
            // A finished book reported as being read again: it stays finished (and nothing goes to
            // your trackers) until you say yes on the book. Asked once per read; under 5% (opened to
            // look something up) isn't asked about at all.
            if (ob.status == ReadStatus.FINISHED && nb.status != ReadStatus.FINISHED && !nb.isMangaOrComic && moved(ob, nb)) {
                books()[doc] = positionOf(ob, nb)
                unqueue(doc)
                val finishedAt = ob.finishedAt ?: 0L
                if (nb.percentage >= REREAD_FROM && nb.percentage < 0.98 && new.rereadDenied[doc] != finishedAt) {
                    val was = rereadAsks()[doc]
                    if (was == null || was.source == source || nb.percentage > was.fraction) rereadAsks()[doc] = ProgressAsk(nb.percentage, nb.status, nb.timestamp, source)
                }
                continue
            }
            val primary = of(old, doc)
            if (primary == null) {
                if (moved(ob, nb)) { primaries()[doc] = source; fresh += doc }
                continue
            }
            if (source == primary) {
                if (!moved(ob, nb)) continue
                // Finished there, but at a place behind this one (Seekquel's Read with a stale 26%): the
                // book is finished at the furthest place, never moved back.
                if (nb.status == ReadStatus.FINISHED && nb.percentage < ob.percentage) {
                    books()[doc] = nb.copy(percentage = ob.percentage, timestamp = maxOf(nb.timestamp, ob.timestamp))
                    fresh += doc
                    continue
                }
                val grew = new.grewAt[doc] != old.grewAt[doc] || new.webNovels[doc]?.ongoing == true
                val drop = ob.percentage - nb.percentage
                if (drop > BIG_DROP && nb.status != ReadStatus.FINISHED && !grew && !nb.isMangaOrComic && !trusted(new, doc, source)) {
                    // A big jump back (a reset device, a re-downloaded file, the wrong copy opened):
                    // the furthest position stays; the book asks before using this one.
                    books()[doc] = positionOf(ob, nb)
                    unqueue(doc)
                    val kept = new.progressDenied[doc]
                    // "Keep" said to an earlier jump back: reports below here stay quiet until you pass it.
                    if (kept == null || kept >= Math.round(ob.percentage * 100)) asks()[doc] = ProgressAsk(nb.percentage, nb.status, nb.timestamp, source)
                    continue
                }
                fresh += doc
                // Past where it was: an earlier "Keep" (to a jump back) has done its job.
                new.progressDenied[doc]?.let { k -> if (k <= Math.round(nb.percentage * 100) && nb.percentage >= ob.percentage) denied().remove(doc) }
                // The main source caught up: a waiting jump-back card from it is out of date.
                new.progressAsks[doc]?.let { a -> if (a.source == source && a.fraction < ob.percentage) asks().remove(doc) }
                continue
            }
            if (!moved(ob, nb)) {
                // Another source changing only the status (Reading, Paused…): the primary's stays.
                // (A book you only wanted to read, begun there, is being read.)
                if ((nb.status != ob.status || nb.held != ob.held) && !(ob.status == ReadStatus.TO_READ && nb.status == ReadStatus.READING)) books()[doc] = nb.copy(status = ob.status, held = ob.held)
                continue
            }
            // Another source moved it: held back for now.
            books()[doc] = positionOf(ob, nb)
            unqueue(doc)
            // The primary already reported in this sync, or this is behind where the book is: not looked at.
            if (doc in fresh) continue
            if (nb.percentage < ob.percentage - 0.0005 && nb.status != ReadStatus.FINISHED) continue
            val percent = Math.round(nb.percentage * 100).toInt()
            if (new.progressDenied[doc] == percent) continue
            // Within the same whole percent as here (11.2% against 11%): nothing to choose between.
            if (percent == Math.round(ob.percentage * 100).toInt() && (nb.status == ob.status || nb.status == null)) continue
            // The same place, only now finished there (18 Dec: "CrossPoint 100% · Finished · here 100%"):
            // nothing to choose between either; the book is finished.
            if (nb.status == ReadStatus.FINISHED && ob.status != ReadStatus.FINISHED && percent >= Math.round(ob.percentage * 100).toInt() && percent >= 98) {
                books()[doc] = nb
                for (k in new.pending.keys) if (k.endsWith("|$doc")) pending()[k] = new.pending[k]!!
                if (doc in new.toCrossPoint) toCp = toCp + doc
                if (doc in new.toKosync) toKo = toKo + doc
                asks().remove(doc)
                continue
            }
            // A source you said to always use: its position is taken, no question.
            if (trusted(new, doc, source)) {
                books()[doc] = nb
                for (k in new.pending.keys) if (k.endsWith("|$doc")) pending()[k] = new.pending[k]!!
                if (doc in new.toCrossPoint) toCp = toCp + doc
                if (doc in new.toKosync) toKo = toKo + doc
                ranks()[doc] = (listOf(source) + (new.sourceRanks[doc] ?: emptyList())).filter { it != primary }.distinct()
                asks().remove(doc)
                continue
            }
            val days = streak(streaks(), doc, source)
            val lead = nb.percentage - ob.percentage
            // A main source you picked yourself isn't taken over.
            if (doc !in new.pinnedPrimary && (lead > TAKEOVER_LEAD || days >= TAKEOVER_DAYS)) {
                // It takes over: its position stands, and the old primary becomes the secondary.
                books()[doc] = nb
                for (k in new.pending.keys) if (k.endsWith("|$doc")) pending()[k] = new.pending[k]!!
                if (doc in new.toCrossPoint) toCp = toCp + doc
                if (doc in new.toKosync) toKo = toKo + doc
                primaries()[doc] = source
                ranks()[doc] = (listOf(primary) + (new.sourceRanks[doc] ?: emptyList())).filter { it != source }.distinct()
                asks().remove(doc)
                streaks().keys.removeAll { it.startsWith("$doc|") }
                fresh += doc
                notes += "${nb.displayTitle}: ${name(source)} is now the main source" +
                    (if (lead > TAKEOVER_LEAD) " (${Math.round(lead * 100)}% further along)" else " (read further there $days days in a row)") +
                    "; ${name(primary)} comes next"
                continue
            }
            // Asked about, unless a higher-ranked source already is.
            val existing = asks()[doc]
            if (existing == null || existing.source == source || rank(new, doc, source) < rank(new, doc, existing.source)) {
                asks()[doc] = ProgressAsk(nb.percentage, nb.status, nb.timestamp, source)
            }
        }
        // Cards that would offer the same whole percent as the book already has (asked before this rule): let go.
        val sameAsHere = (asks ?: new.progressAsks).filter { (doc, a) ->
            val b = (books ?: new.books)[doc]
            b != null && a.percent == Math.round(b.percentage * 100).toInt() && (a.status == null || a.status == b.status)
        }.keys
        // A card that only offers "Finished" at the place the book is already at: the book is finished, no question.
        val onlyFinishes = (asks ?: new.progressAsks).filter { (doc, a) ->
            val b = (books ?: new.books)[doc]
            b != null && a.status == ReadStatus.FINISHED && b.status != ReadStatus.FINISHED && a.percent >= 98 && a.percent >= Math.round(b.percentage * 100).toInt()
        }
        for ((doc, a) in onlyFinishes) {
            val b = (books ?: new.books)[doc]!!
            books()[doc] = b.copy(status = ReadStatus.FINISHED, percentage = maxOf(b.percentage, a.fraction), finishedAt = b.finishedAt ?: a.updatedAt, timestamp = maxOf(b.timestamp, a.updatedAt))
            asks().remove(doc)
            // Sent on to the trackers linked to it, as any finish is.
            val nowMs = System.currentTimeMillis()
            for (svc in new.services.values) if (svc.linked && svc.enabled) {
                if (new.link(svc.id, doc)?.source == io.github.prithirajn.readync.data.LinkSource.NONE || b.origin == svc.id || b.held) continue
                pending()[io.github.prithirajn.readync.data.Link.key(svc.id, doc)] = io.github.prithirajn.readync.data.Pending(svc.id, doc, nowMs)
            }
        }
        if (sameAsHere.isNotEmpty()) sameAsHere.forEach { asks().remove(it) }
        run {
            val now = new.copy(books = books ?: new.books, primaries = primaries ?: new.primaries)
            (asks ?: new.progressAsks).filter { (doc, a) -> now.books[doc]?.let { stale(now, it, a) } == true }.keys.forEach { asks().remove(it) }
        }
        if (books == null && primaries == null && asks == null && pending == null && streaks == null && rereadAsks == null && denied == null) return new
        return new.copy(
            books = books ?: new.books, primaries = primaries ?: new.primaries, sourceRanks = ranks ?: new.sourceRanks,
            sourceStreaks = streaks ?: new.sourceStreaks, progressAsks = asks ?: new.progressAsks, pending = pending ?: new.pending,
            toCrossPoint = toCp, toKosync = toKo,
            rereadAsks = rereadAsks ?: new.rereadAsks, progressDenied = denied ?: new.progressDenied,
        )
    }

    /**
     * A card that's out of date. Either the book has been finished here since (24 Dec: "Seekquel
     * went back to 26%" still showing on a finished book; reading it again is asked separately,
     * rereadAsks), or the book here has since moved past the place a source other than its main one
     * offered (25 Dec: Seekquel offered 26% while the book was behind that, CrossPoint, the main
     * source, then took it to 99%, and the card stayed and read "went back"). A main source's own
     * jump back stays until answered.
     */
    fun stale(s: Snapshot, b: Book, a: ProgressAsk): Boolean {
        if (a.status == ReadStatus.FINISHED) return false
        if (b.status == ReadStatus.FINISHED && a.fraction < b.percentage) return true
        return a.source != of(s, b.document) && a.fraction < b.percentage - 0.0005
    }

    /** Whether [source]'s positions for [doc] are taken without asking. */
    fun trusted(s: Snapshot, doc: String, source: String) = source in s.trustedSources || "$doc|$source" in s.trustedFor

    /** Sources [doc] could have a position from: its ranking, then the connected ones. */
    fun candidates(s: Snapshot, doc: String): List<String> {
        val connected = buildList {
            if (s.account != null) add("crosspoint")
            if (s.kosync != null) add("kosync")
            if (KoCalibreReceive.readerOn(s)) add("koreader")
            if (s.service("seekquel").linked) add("seekquel")
            if (s.kindle != null) add("kindle")
            if (s.libby != null) add("libby")
            add("mihon")
            if (s.moon != null) add("moonreader")
            if (io.github.prithirajn.readync.source.Librera.folder(s) != null) add("librera")
            if (io.github.prithirajn.readync.source.KoboFile.on(s)) add("kobofile")
            if (s.audible != null) add("audible")
            if (s.hoopla != null) add("hoopla")
            if (s.everand != null) add("everand")
            // Reading apps that say where you are (Audiobookshelf, Jellyfin…), once linked.
            for (t in Trackers.all) if (t.bringsPositions && s.service(t.id).linked) add(t.id)
        }
        val origin = s.books[doc]?.origin
        // Mihon only for manga and comics.
        return (ranking(s, doc) + connected.filter { it != "mihon" || origin == "mihon" || origin == "anilist" || origin == "myanimelist" || origin == "logged" }).distinct()
    }

    /**
     * You pick [doc]'s main source ([source]), and it stays until you change it; null hands it back
     * to the automatic rule (where it came from, and takeovers).
     */
    fun choose(store: Store, doc: String, source: String?) = store.update { s ->
        if (source == null) return@update s.copy(pinnedPrimary = s.pinnedPrimary - doc)
        val old = of(s, doc)
        s.copy(
            primaries = s.primaries + (doc to source),
            pinnedPrimary = s.pinnedPrimary + doc,
            sourceRanks = s.sourceRanks + (doc to (listOfNotNull(old) + (s.sourceRanks[doc] ?: emptyList())).filter { it != source }.distinct()),
            sourceStreaks = s.sourceStreaks.filterKeys { !it.startsWith("$doc|") },
        )
    }

    /** "Always use [source]": for [doc], or every book when null. Its waiting position (if any) is taken now. */
    fun trust(store: Store, doc: String?, source: String) {
        store.update { s -> if (doc == null) s.copy(trustedSources = s.trustedSources + source) else s.copy(trustedFor = s.trustedFor + "$doc|$source") }
        val waiting = store.snapshot.progressAsks.filter { (d, a) -> a.source == source && (doc == null || d == doc) }.keys
        for (d in waiting) ProgressOverride.acceptSeekquel(store, d)
    }

    /** Back to asking about [source]'s positions (for [doc], or every book when null). */
    fun untrust(store: Store, doc: String?, source: String) = store.update { s ->
        if (doc == null) s.copy(trustedSources = s.trustedSources - source) else s.copy(trustedFor = s.trustedFor - "$doc|$source")
    }

    /** Every waiting card answered the same way: keep the positions here, or take the new ones. */
    fun keepAll(store: Store) { for (d in store.snapshot.progressAsks.keys.toList()) keep(store, d) }

    fun updateAll(store: Store) { for (d in store.snapshot.progressAsks.keys.toList()) runCatching { ProgressOverride.acceptSeekquel(store, d) } }

    /** [source] moved up for [doc]: right after its primary. */
    internal fun promoted(s: Snapshot, doc: String, source: String): Snapshot {
        if (of(s, doc) == source) return s
        val ranked = listOf(source) + (s.sourceRanks[doc] ?: emptyList()).filter { it != source }
        return s.copy(sourceRanks = s.sourceRanks + (doc to ranked))
    }

    /** "Keep": the position here stays; that source's report isn't asked about again until it moves on. */
    fun keep(store: Store, document: String) = store.update { s ->
        val ask = s.progressAsks[document] ?: return@update s
        s.copy(
            progressAsks = s.progressAsks - document,
            progressDenied = s.progressDenied + (document to ask.percent),
            sourceStreaks = s.sourceStreaks - "$document|${ask.source}",
        )
    }

    /**
     * "Move it back": the source is set to the position here (CrossPoint and KOSync are written
     * to; Seekquel gets it sent, even though it's further along). The position here stays.
     */
    fun moveBack(store: Store, document: String) {
        val ask = store.snapshot.progressAsks[document] ?: return
        keep(store, document)
        when (ask.source) {
            "crosspoint" -> store.update { it.copy(toCrossPoint = it.toCrossPoint + document) }
            "kosync" -> store.update { it.copy(toKosync = it.toKosync + document) }
            "seekquel" -> {
                store.update { it.copy(moveBack = it.moveBack + "seekquel|$document") }
                SyncEngine.queue(store, "seekquel", listOf(document))
            }
            // A reading app (Audiobookshelf, Jellyfin…): your place here is sent to it.
            else -> if (canMoveBack(ask.source)) {
                store.update { it.copy(moveBack = it.moveBack + "${ask.source}|$document") }
                SyncEngine.queue(store, ask.source, listOf(document))
            }
        }
    }
}
