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
    data class Day(val date: String, val seconds: Int, val hours: Map<Int, Int>)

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
        for (s in sessions) {
            if (s.document !in docs || s.secs <= 0) continue
            var t = s.start + s.offsetMin * 60L
            var left = s.secs.toLong()
            while (left > 0) {
                val day = java.time.LocalDate.ofEpochDay(Math.floorDiv(t, 86_400L))
                val h = (Math.floorMod(t, 86_400L) / 3600).toInt()
                val part = minOf(left, 3600 - Math.floorMod(t, 3600L))
                if (day.year >= 2008) secs.getOrPut(day.toString()) { IntArray(24) }[h] += part.toInt()
                t += part; left -= part
            }
        }
        return secs.mapValues { (d, hrs) ->
            Day(d, hrs.sum(), hrs.withIndex().filter { it.value > 0 }.associate { it.index to it.value })
        }.filterValues { it.seconds > 0 }
    }

    fun encode(days: Map<String, Day>): String = JSONObject().apply { days.forEach { (d, v) -> put(d, v.seconds) } }.toString()

    /** Days new or changed since [sent] (as [encode] wrote it), oldest first. */
    fun changed(days: Map<String, Day>, sent: String?): List<Day> {
        val had = runCatching { JSONObject(sent ?: "{}") }.getOrNull() ?: JSONObject()
        return days.values.filter { had.optInt(it.date, -1) != it.seconds }.sortedBy { it.date }
    }

    /** The books with reading to send: CrossPoint books linked to Seekquel. */
    internal fun books(books: Collection<Book>) = books.filter { it.origin == null }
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
    val list = CrossPointClient(account).sessions(tz)
    val session = Session(svc.credential)
    val add = HashMap<String, String>()
    val drop = HashSet<String>()
    val sentTo = ArrayList<String>()
    try {
        for (b in ReadingTime.books(snap.books.values)) {
            val link = snap.link(t.id, b.document) ?: continue
            val days = ReadingTime.days(list, setOf(b.document) + b.aliases)
            if (days.isEmpty()) continue
            val todo = ReadingTime.changed(days, snap.extras[ReadingTime.SENT + b.document])
            if (todo.isEmpty()) continue
            val waited = snap.extras[ReadingTime.WAIT + b.document]?.toLongOrNull()
            if (waited != null && now - waited < ReadingTime.WAIT_S) continue
            val ok = runCatching { t.sendReadingTime(session, link.document, todo) }
                .onFailure { if (it is AuthException || it is BusyException) throw it }
                .getOrNull() ?: continue
            if (ok) {
                add[ReadingTime.SENT + b.document] = ReadingTime.encode(days)
                drop += ReadingTime.WAIT + b.document
                val mins = todo.sumOf { it.seconds } / 60
                sentTo += "${b.title ?: "a book"} (${todo.size} day${if (todo.size == 1) "" else "s"}, ${mins} min)"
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
