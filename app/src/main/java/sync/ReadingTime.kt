package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.BusyException
import io.github.prithirajn.readync.source.CrossPointClient
import io.github.prithirajn.readync.trackers.SeekquelTracker
import io.github.prithirajn.readync.trackers.Session
import org.json.JSONObject

/**
 * Time read, out to Seekquel: the reading sessions your CrossPoint measured, as each day's total
 * for the book (Seekquel's POST /sessions takes a day's running total, so sending a day again
 * replaces it rather than adding). Spread over the hours of the day, in the time zone it was read in.
 */
object ReadingTime {
    /**
     * One day's reading of a book: its time, split by hour, and (12 Dec) how much of the book it
     * covered, from where each session started and stopped (basis points of the book), so Seekquel
     * shows pages read that day, not only minutes.
     */
    data class Day(val date: String, val seconds: Int, val hours: Map<Int, Int>, val bp: Int = 0, val printPages: Int = 0, val to: Double = 0.0, val chapter: Int = 0) {
        val fraction: Double? get() = bp.takeIf { it > 0 }?.let { (it / 10_000.0).coerceIn(0.0, 1.0) }
        fun pages(pageCount: Int?): Int? =
            if (pageCount != null && pageCount > 0 && bp > 0) Math.round(bp / 10_000.0 * pageCount).toInt().takeIf { it > 0 }
            else printPages.takeIf { it > 0 }
    }

    /** How far a book moved on one day, from the sync server's activity: print pages and positions 0..1. */
    data class Move(val pages: Int, val from: Double, val to: Double)

    /**
     * Each day's share of the book, where the sessions didn't carry it (12 Dec): the server's session
     * export gives every measured session from 0 and to 0, so pages never went to Seekquel. The day's
     * move from its activity fills it: the share it covered, else its print pages.
     */
    fun withMoves(days: Map<String, Day>, moves: Map<String, Move>?): Map<String, Day> {
        if (moves.isNullOrEmpty()) return days
        return days.mapValues { (date, d) ->
            val m = moves[date] ?: return@mapValues d
            val bp = if (d.bp > 0) d.bp else if (m.to > m.from) Math.round((m.to - m.from).coerceIn(0.0, 1.0) * 10_000).toInt() else 0
            d.copy(bp = bp, printPages = maxOf(d.printPages, m.pages), to = if (m.to > 0) m.to else d.to)
        }
    }

    private fun sig(d: Day) = "${d.seconds}:${d.bp}:${d.printPages}" + if (d.chapter > 0) ":c${d.chapter}" else ""

    /**
     * Each day's chapter (15 Dec): where the day ended ([Day.to], your reader's percentage; today, where
     * the book is now) placed in the book's copy, as the chapter's own number ("Chapter 7" is 7), else
     * its place among the book's chapters. Days stay without one when there's no copy, or before chapter 1.
     */
    fun withChapters(days: Map<String, Day>, document: String, now: Double?): Map<String, Day> {
        val chapterAt = chapterAt(document) ?: return days
        val today = java.time.LocalDate.now().toString()
        return days.mapValues { (date, d) ->
            val at = d.to.takeIf { it > 0 } ?: now?.takeIf { date == today && it > 0 } ?: return@mapValues d
            chapterAt(at)?.let { d.copy(to = at, chapter = it) } ?: d
        }
    }

    private val chapterMaps = object : LinkedHashMap<String, Pair<Long, List<Pair<Double, Int>>>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<Pair<Double, Int>>>>?) = size > 8
    }

    /** Reader's percentage -> chapter number for [document], from its copy on this phone; null without one. */
    internal fun chapterAt(document: String): ((Double) -> Int?)? {
        val ctx = io.github.prithirajn.readync.source.BookCopies.appContext ?: return null
        val copy = io.github.prithirajn.readync.source.BookCopies.get(ctx, document) ?: return null
        val starts = synchronized(chapterMaps) { chapterMaps[document]?.takeIf { it.first == copy.at }?.second }
            ?: (io.github.prithirajn.readync.trackers.Anchors.phoneCopy(document)?.let { chapterStarts(io.github.prithirajn.readync.source.EpubText.outline(it)) } ?: emptyList())
                .also { synchronized(chapterMaps) { chapterMaps[document] = copy.at to it } }
        if (starts.isEmpty()) return null
        return { f ->
            val x = io.github.prithirajn.readync.trackers.Anchors.readerToChars(document, f)
            starts.lastOrNull { it.first <= x + 1e-9 }?.second
        }
    }

    /**
     * Where each chapter starts (share of the book by characters) and its number: the number in its
     * title when the book numbers them, else its place in the contents. Front matter before the first
     * numbered chapter has none.
     */
    internal fun chapterStarts(headings: List<io.github.prithirajn.readync.source.EpubText.Heading>): List<Pair<Double, Int>> {
        val sorted = headings.sortedBy { it.share }
        val a = io.github.prithirajn.readync.trackers.Anchors
        // A title's chapter number: "Chapter 7", "Seven", or (22 Dec) a leading Roman numeral, "III. Captor".
        fun number(t: String): Int? = a.key(t).first
            ?: LEAD_ROMAN.find(t.trim())?.groupValues?.get(1)?.let { a.roman(it.lowercase()) }
        val numbered = sorted.mapNotNull { h -> number(h.title)?.takeIf { it in 1..999 }?.let { h.share to it } }
        if (numbered.size >= 2) return numbered.fold(ArrayList()) { acc, p -> if (acc.isEmpty() || p.second > acc.last().second) acc += p; acc }
        // Unnumbered: counted among the story's own chapters, without the cover, title page, contents,
        // dedication and the like (22 Dec: those had made a 4-chapter book read "Ch. 9").
        return sorted.filterNot { FRONT.containsMatchIn(it.title) }.mapIndexed { i, h -> h.share to i + 1 }
    }

    private val LEAD_ROMAN = Regex("""^([IVXLC]{1,7})(?:[.:\u2014\u2013-]|\s*$|\s+[A-Z])""")
    private val FRONT = Regex("""(?i)^\s*(cover|title page|title|half title|copyright|contents|table of contents|dedication|epigraph|also by|praise|by the same author|acknowledg|about the author|about the publisher|newsletter|map|maps|imprint|colophon|landmark)""")

    /** What was last sent for a book: day -> seconds. */
    const val SENT = "sq.time."
    /** Set once a book's days have gone with pages and its page count (4.99.13). */
    const val PAGES_AGAIN = "sq.time.pages2."
    /** Seekquel hasn't matched the book yet (409): when that was, so it's asked again later. */
    const val WAIT = "sq.time.wait."
    const val AT = "sq.time.at"
    const val EVERY_S = 3600L
    const val WAIT_S = 12 * 3600L

    /** Each local day's reading for a book (any of [docs]), split into hours; days before 2008 left out. */
    fun days(sessions: List<CrossPointClient.ReadingSession>, docs: Set<String>): Map<String, Day> {
        val secs = HashMap<String, IntArray>()
        val moved = HashMap<String, Double>()
        for (s in sessions) {
            if (s.document !in docs || s.secs <= 0) continue
            // How far this sitting moved through the book; a jump back (rereading) counts nothing.
            val bp = if (s.fromBp >= 0 && s.toBp > s.fromBp) (s.toBp - s.fromBp).coerceAtMost(10_000) else 0
            var t = s.start + s.offsetMin * 60L
            var left = s.secs.toLong()
            while (left > 0) {
                val day = java.time.LocalDate.ofEpochDay(Math.floorDiv(t, 86_400L))
                val h = (Math.floorMod(t, 86_400L) / 3600).toInt()
                val part = minOf(left, 3600 - Math.floorMod(t, 3600L))
                if (day.year >= 2008) {
                    secs.getOrPut(day.toString()) { IntArray(24) }[h] += part.toInt()
                    // A sitting across midnight: its progress shared out by time.
                    if (bp > 0) moved.merge(day.toString(), bp * part.toDouble() / s.secs, Double::plus)
                }
                t += part; left -= part
            }
        }
        return secs.mapValues { (d, hrs) ->
            Day(d, hrs.sum(), hrs.withIndex().filter { it.value > 0 }.associate { it.index to it.value }, Math.round(moved[d] ?: 0.0).toInt().coerceIn(0, 10_000))
        }.filterValues { it.seconds > 0 }
    }

    /** What was sent, day by day: its seconds and how much of the book ("1560:84"). */
    fun encode(days: Map<String, Day>): String = JSONObject().apply { days.forEach { (d, v) -> put(d, sig(v)) } }.toString()

    /** Days new or changed since [sent] (as [encode] wrote it), oldest first. Days sent before pages were (seconds only) go again once. */
    fun changed(days: Map<String, Day>, sent: String?): List<Day> {
        val had = runCatching { JSONObject(sent ?: "{}") }.getOrNull() ?: JSONObject()
        return days.values.filter { had.opt(it.date)?.toString() != sig(it) }.sortedBy { it.date }
    }

    /** The books with reading to send: CrossPoint books linked to Seekquel. */
    internal fun books(books: Collection<Book>) = books.filter { it.origin == null }

    /**
     * A book's reading days as days to send, where no session measured them: each day's minutes
     * (measured or worked out) and pages; nothing after tomorrow or before 2008 (Seekquel's range).
     */
    fun fromDays(days: Map<String, io.github.prithirajn.readync.data.ReadDay>?, today: java.time.LocalDate = java.time.LocalDate.now()): Map<String, Day> =
        days.orEmpty().mapNotNull { (date, d) ->
            val day = runCatching { java.time.LocalDate.parse(date) }.getOrNull() ?: return@mapNotNull null
            if (day.year < 2008 || day.isAfter(today.plusDays(1))) return@mapNotNull null
            val m = d.minutes ?: return@mapNotNull null
            if (m <= 0) return@mapNotNull null
            date to Day(date, m * 60, emptyMap(), printPages = d.pages ?: 0, to = d.reached ?: 0.0)
        }.sortedBy { it.first }.toMap()
}

/**
 * One book's reading time to Seekquel straight away, before it's marked Read there (12 Dec): the
 * hourly send could come after the finish, and Seekquel's timeline then showed "Finished reading"
 * with none of that day's pages or minutes (and a day sent after the finish may not be taken).
 * Only the book's days that changed; false when nothing went (no sessions, not matched yet).
 */
internal fun SyncEngine.sendReadingTimeBeforeFinish(book: Book, session: Session): Boolean {
    val t = SeekquelTracker
    val snap = store.snapshot
    val link = snap.link(t.id, book.document) ?: return false
    val tz = -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    val client = snap.account?.takeIf { book.origin == null }?.let { CrossPointClient(it) }
    val raw: Map<String, ReadingTime.Day> = client?.let { c -> ReadingTime.days(c.sessions(tz), setOf(book.document) + book.aliases) } ?: emptyMap()
    // No sessions (another app, by hand): the reading days, measured or worked out.
    val days = if (raw.isEmpty()) ReadingTime.fromDays(ReadPace.fill(snap)[book.document])
        else ReadingTime.withMoves(raw, runCatching { client!!.bookMoves(listOf(book.document), tz)[book.document] }.getOrNull())
    if (days.isEmpty()) return false
    val withCh = ReadingTime.withChapters(days, book.document, book.percentage)
    val todo = ReadingTime.changed(withCh, snap.extras[ReadingTime.SENT + book.document])
    if (todo.isEmpty()) return false
    if (!t.sendReadingTime(session, link.document, todo, book.pageCount)) return false
    store.update { s -> s.copy(extras = s.extras - (ReadingTime.WAIT + book.document) + (ReadingTime.SENT + book.document to ReadingTime.encode(withCh))) }
    val mins = todo.sumOf { it.seconds } / 60
    val pages = todo.sumOf { it.pages(book.pageCount) ?: 0 }
    store.log(t.id, "Reading time to Seekquel before marking ${book.title ?: "a book"} read: ${todo.size} day${if (todo.size == 1) "" else "s"}, $mins min" + (if (pages > 0) ", $pages pages" else ""))
    return true
}

/** Sends your CrossPoint reading time to Seekquel, at most hourly; only days that changed. */
internal fun SyncEngine.sendReadingTime() {
    val t = SeekquelTracker
    val snap = store.snapshot
    val svc = snap.service(t.id)
    if (!svc.linked || !svc.enabled || svc.needsReauth) return
    val account = snap.account
    val now = System.currentTimeMillis() / 1000
    if (now - (snap.extras[ReadingTime.AT]?.toLongOrNull() ?: 0L) < ReadingTime.EVERY_S) return
    val tz = -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    val client = account?.let { CrossPointClient(it) }
    val list = client?.let { runCatching { it.sessions(tz) }.getOrDefault(emptyList()) } ?: emptyList()
    // Each day's move (pages), fetched once for the linked books with reading.
    val withReading = ReadingTime.books(snap.books.values).filter { snap.link(t.id, it.document) != null && list.any { s -> s.document == it.document || s.document in it.aliases } }
    val moves = HashMap<String, Map<String, ReadingTime.Move>>()
    if (client != null) withReading.map { it.document }.chunked(50).forEach { chunk -> runCatching { moves.putAll(client.bookMoves(chunk, tz)) } }
    val session = Session(svc.credential)
    val add = HashMap<String, String>()
    val drop = HashSet<String>()
    val sentTo = ArrayList<String>()
    try {
        for (b in snap.books.values) {
            val link = snap.link(t.id, b.document)?.takeIf { it.externalId != null } ?: continue
            val measured: Map<String, ReadingTime.Day> = if (b.origin == null) ReadingTime.withMoves(ReadingTime.days(list, setOf(b.document) + b.aliases), moves[b.document]) else emptyMap()
            // No measured sessions (another app, set by hand): the reading days, measured or worked out (ReadPace).
            val days = ReadingTime.withChapters(measured.ifEmpty { ReadingTime.fromDays(snap.readingDays[b.document]) }, b.document, b.percentage)
            if (days.isEmpty()) continue
            // Sent before 4.99.13 (pages with the share, which Seekquel didn't show): every day once more.
            val again = b.pageCount != null && snap.extras[ReadingTime.PAGES_AGAIN + b.document] == null
            val todo = if (again) days.values.sortedBy { it.date } else ReadingTime.changed(days, snap.extras[ReadingTime.SENT + b.document])
            if (todo.isEmpty()) continue
            val waited = snap.extras[ReadingTime.WAIT + b.document]?.toLongOrNull()
            if (waited != null && now - waited < ReadingTime.WAIT_S) continue
            val ok = runCatching { t.sendReadingTime(session, link.document, todo, b.pageCount) }
                .onFailure { if (it is AuthException || it is BusyException) throw it }
                .getOrNull() ?: continue
            if (ok) {
                add[ReadingTime.SENT + b.document] = ReadingTime.encode(days)
                if (b.pageCount != null) add[ReadingTime.PAGES_AGAIN + b.document] = "1"
                drop += ReadingTime.WAIT + b.document
                val mins = todo.sumOf { it.seconds } / 60
                val pages = todo.sumOf { it.pages(b.pageCount) ?: 0 }
                val ch = todo.lastOrNull()?.chapter?.takeIf { it > 0 }
                sentTo += "${b.title ?: "a book"} (${todo.size} day${if (todo.size == 1) "" else "s"}, ${mins} min" + (if (pages > 0) ", $pages pages" else "") + (ch?.let { ", chapter $it" } ?: "") + ")"
            } else add[ReadingTime.WAIT + b.document] = now.toString()
        }
    } catch (e: AuthException) {
        store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
    } catch (_: BusyException) {
        // Rate-limited: the rest go next time.
    }
    if (session.changed) store.updateService(t.id) { s -> s.copy(credential = session.encode()) }
    store.update { s -> s.copy(extras = s.extras - drop + add + (ReadingTime.AT to now.toString())) }
    if (sentTo.isNotEmpty()) store.log(t.id, "Reading time to Seekquel: ${sentTo.take(5).joinToString(", ")}" + if (sentTo.size > 5) " and ${sentTo.size - 5} more" else "")
}

/**
 * Reading time to Embertale (as KOReader's statistics would send it): for each book matched there,
 * every reading day (measured, or worked out by ReadPace) as one sample a page, at most hourly.
 * A day goes again only when it grew (more pages); Embertale ignores samples it already has.
 */
internal fun SyncEngine.sendEmbertaleTime() {
    val t = io.github.prithirajn.readync.trackers.EmbertaleTracker
    val snap = store.snapshot
    val svc = snap.service(t.id)
    if (!svc.linked || !svc.enabled || svc.needsReauth) return
    val now = System.currentTimeMillis() / 1000
    if (now - (snap.extras["emb.timeAt"]?.toLongOrNull() ?: 0L) < 3600) return
    val session = Session(svc.credential)
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.LocalDate.now(zone)
    val add = HashMap<String, String>()
    val sent = ArrayList<String>()
    try {
        for (b in snap.books.values) {
            val link = snap.link(t.id, b.document)?.takeIf { it.externalId != null } ?: continue
            val days = snap.readingDays[b.document].orEmpty()
            if (days.isEmpty()) continue
            val key = "emb.time." + b.document
            val had = snap.extras[key]?.split(';')?.mapNotNull { e -> e.split('=').takeIf { it.size == 2 }?.let { it[0] to (it[1].toIntOrNull() ?: 0) } }?.toMap().orEmpty()
            val total = b.pageCount?.takeIf { it > 0 }
            val events = ArrayList<org.json.JSONObject>()
            val done = HashMap(had)
            for ((date, d) in days.toSortedMap()) {
                val day = runCatching { java.time.LocalDate.parse(date) }.getOrNull() ?: continue
                if (day.isAfter(today) || day.year < 2008) continue
                val mins = d.minutes ?: continue
                val pages = d.pages ?: continue
                if (mins <= 0 || pages <= 0 || (had[date] ?: 0) >= pages) continue
                val pagesTotal = total ?: ReadPace.pagesOf(b)
                val end = d.reached?.let { Math.round(it * pagesTotal).toInt() }?.takeIf { it > 0 } ?: pages
                // The day's reading ends in the evening, the way a day's session usually does.
                val startAt = day.atTime(20, 0).atZone(zone).toEpochSecond() - mins * 60L
                events += t.events(b.document, date, startAt, mins * 60, end, pages, total)
                done[date] = pages
                if (events.size >= 1500) break
            }
            if (events.isEmpty()) continue
            for (chunk in events.chunked(500)) t.send(session, listOf(t.document(session, link, null)), chunk)
            add[key] = done.entries.sortedBy { it.key }.takeLast(400).joinToString(";") { "${it.key}=${it.value}" }
            sent += "${b.displayTitle} (${events.size} pages)"
        }
    } catch (e: AuthException) {
        store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
    } catch (e: Exception) {
        store.log(t.id, "Reading time to Embertale: ${e.message}", error = true)
    }
    if (session.changed) store.updateService(t.id) { s -> s.copy(credential = session.encode()) }
    store.update { s -> s.copy(extras = s.extras + add + ("emb.timeAt" to now.toString())) }
    if (sent.isNotEmpty()) store.log(t.id, "Reading time to Embertale: ${sent.take(5).joinToString(", ")}" + if (sent.size > 5) " and ${sent.size - 5} more" else "")
}

/**
 * Your measured reading sessions to Readwise Books (23 Dec), at most hourly: CrossPoint's sittings for
 * each book matched there, since you linked it, with where each began and ended when known (the
 * latest one ends at the book's place here). [ReadwiseBooksTracker.sendSessions] leaves out what
 * Readwise Books already has, so nothing is recorded twice.
 */
internal fun SyncEngine.sendReadwiseBooksSessions() {
    val t = io.github.prithirajn.readync.trackers.ReadwiseBooksTracker
    val snap = store.snapshot
    val svc = snap.service(t.id)
    if (!svc.linked || !svc.enabled || svc.needsReauth) return
    val now = System.currentTimeMillis() / 1000
    if (now - (snap.extras["rwb.at"]?.toLongOrNull() ?: 0L) < 3600) return
    val since = snap.extras["rwb.since"]?.toLongOrNull() ?: run {
        store.update { s -> s.copy(extras = s.extras + ("rwb.since" to now.toString())) }
        now
    }
    val account = snap.account ?: return
    val tz = -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    val list = runCatching { CrossPointClient(account).sessions(tz) }.getOrDefault(emptyList()).filter { it.start >= since && it.secs > 0 }
    if (list.isEmpty()) { store.update { s -> s.copy(extras = s.extras + ("rwb.at" to now.toString())) }; return }
    val session = Session(svc.credential)
    val sentTo = ArrayList<String>()
    try {
        for (b in snap.books.values) {
            val link = snap.link(t.id, b.document)?.takeIf { it.externalId != null && it.source != io.github.prithirajn.readync.data.LinkSource.NONE } ?: continue
            if (b.held) continue
            val docs = setOf(b.document) + b.aliases
            val mine = list.filter { it.document in docs }.sortedBy { it.start }
            if (mine.isEmpty()) continue
            val sittings = mine.mapIndexed { i, s ->
                val from = s.fromBp.takeIf { it > 0 }?.let { it / 10_000.0 }
                val to = s.toBp.takeIf { it > 0 }?.let { it / 10_000.0 } ?: if (i == mine.lastIndex) b.percentage.takeIf { it > 0 } else null
                io.github.prithirajn.readync.trackers.ReadwiseBooksTracker.Sitting(s.start, s.start + s.secs, s.secs, from, to)
            }
            val n = runCatching { t.sendSessions(session, link, sittings) }
                .onFailure { if (it is AuthException || it is BusyException) throw it }
                .getOrDefault(0)
            if (n > 0) sentTo += "${b.title ?: "a book"} ($n)"
        }
    } catch (e: AuthException) {
        store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
    } catch (_: BusyException) {
    }
    if (session.changed) store.updateService(t.id) { s -> s.copy(credential = session.encode()) }
    store.update { s -> s.copy(extras = s.extras + ("rwb.at" to now.toString())) }
    if (sentTo.isNotEmpty()) store.log(t.id, "Reading sessions to Readwise Books: ${sentTo.take(5).joinToString(", ")}" + if (sentTo.size > 5) " and ${sentTo.size - 5} more" else "")
}
