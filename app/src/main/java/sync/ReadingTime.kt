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
    data class Day(val date: String, val seconds: Int, val hours: Map<Int, Int>, val bp: Int = 0, val printPages: Int = 0) {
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
            d.copy(bp = bp, printPages = maxOf(d.printPages, m.pages))
        }
    }

    private fun sig(d: Day) = "${d.seconds}:${d.bp}:${d.printPages}"

    /** What was last sent for a book: day -> seconds. */
    const val SENT = "sq.time."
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
    if (book.origin != null) return false
    val account = snap.account ?: return false
    val link = snap.link(t.id, book.document) ?: return false
    val tz = -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    val client = CrossPointClient(account)
    val raw = ReadingTime.days(client.sessions(tz), setOf(book.document) + book.aliases)
    if (raw.isEmpty()) return false
    val days = ReadingTime.withMoves(raw, runCatching { client.bookMoves(listOf(book.document), tz)[book.document] }.getOrNull())
    val todo = ReadingTime.changed(days, snap.extras[ReadingTime.SENT + book.document])
    if (todo.isEmpty()) return false
    if (!t.sendReadingTime(session, link.document, todo, book.pageCount)) return false
    store.update { s -> s.copy(extras = s.extras - (ReadingTime.WAIT + book.document) + (ReadingTime.SENT + book.document to ReadingTime.encode(days))) }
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
    val account = snap.account ?: return
    val now = System.currentTimeMillis() / 1000
    if (now - (snap.extras[ReadingTime.AT]?.toLongOrNull() ?: 0L) < ReadingTime.EVERY_S) return
    val tz = -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    val client = CrossPointClient(account)
    val list = client.sessions(tz)
    // Each day's move (pages), fetched once for the linked books with reading.
    val withReading = ReadingTime.books(snap.books.values).filter { snap.link(t.id, it.document) != null && list.any { s -> s.document == it.document || s.document in it.aliases } }
    val moves = HashMap<String, Map<String, ReadingTime.Move>>()
    withReading.map { it.document }.chunked(50).forEach { chunk -> runCatching { moves.putAll(client.bookMoves(chunk, tz)) } }
    val session = Session(svc.credential)
    val add = HashMap<String, String>()
    val drop = HashSet<String>()
    val sentTo = ArrayList<String>()
    try {
        for (b in ReadingTime.books(snap.books.values)) {
            val link = snap.link(t.id, b.document) ?: continue
            val days = ReadingTime.withMoves(ReadingTime.days(list, setOf(b.document) + b.aliases), moves[b.document])
            if (days.isEmpty()) continue
            val todo = ReadingTime.changed(days, snap.extras[ReadingTime.SENT + b.document])
            if (todo.isEmpty()) continue
            val waited = snap.extras[ReadingTime.WAIT + b.document]?.toLongOrNull()
            if (waited != null && now - waited < ReadingTime.WAIT_S) continue
            val ok = runCatching { t.sendReadingTime(session, link.document, todo, b.pageCount) }
                .onFailure { if (it is AuthException || it is BusyException) throw it }
                .getOrNull() ?: continue
            if (ok) {
                add[ReadingTime.SENT + b.document] = ReadingTime.encode(days)
                drop += ReadingTime.WAIT + b.document
                val mins = todo.sumOf { it.seconds } / 60
                val pages = todo.sumOf { it.pages(b.pageCount) ?: 0 }
                sentTo += "${b.title ?: "a book"} (${todo.size} day${if (todo.size == 1) "" else "s"}, ${mins} min" + (if (pages > 0) ", $pages pages" else "") + ")"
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
