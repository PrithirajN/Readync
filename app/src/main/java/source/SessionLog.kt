package io.github.prithirajn.readync.source

import org.json.JSONObject
import java.io.File

/**
 * The reading sessions your CrossPoint measured, as last read from the server (every fetch of the
 * session log saves it): kept in one file so the Stats tab and book pages can draw from it
 * without asking the server. Each line: doc, start (unix s), secs, tz (UTC offset, minutes), from/to
 * (where in the book, basis points; 0 when unknown).
 */
object SessionLog {
    @Volatile var dir: File? = null
    private const val NAME = "cp-sessions.jsonl"

    @Volatile private var cached: Pair<Long, List<CrossPointClient.ReadingSession>>? = null

    fun save(list: List<CrossPointClient.ReadingSession>) {
        val d = dir ?: return
        if (list.isEmpty()) return
        runCatching {
            d.mkdirs()
            val tmp = File(d, "$NAME.tmp")
            tmp.bufferedWriter().use { w ->
                for (s in list) w.append(JSONObject().put("doc", s.document).put("start", s.start).put("secs", s.secs)
                    .put("tz", s.offsetMin).put("from", s.fromBp).put("to", s.toBp).toString()).append('\n')
            }
            tmp.renameTo(File(d, NAME))
            cached = null
        }
    }

    /** Everything saved, oldest first (empty before the first fetch). */
    fun load(): List<CrossPointClient.ReadingSession> {
        val f = dir?.let { File(it, NAME) } ?: return emptyList()
        if (!f.exists()) return emptyList()
        val at = f.lastModified()
        cached?.takeIf { it.first == at }?.let { return it.second }
        val list = runCatching {
            f.readLines().mapNotNull { line ->
                val o = runCatching { JSONObject(line) }.getOrNull() ?: return@mapNotNull null
                CrossPointClient.ReadingSession(o.optString("doc"), o.optLong("start"), o.optInt("secs"), o.optInt("tz"), o.optInt("from"), o.optInt("to"))
            }.sortedBy { it.start }
        }.getOrDefault(emptyList())
        cached = at to list
        return list
    }

    /** The local day a moment falls on, in the zone it was read in. */
    fun localDay(s: CrossPointClient.ReadingSession, at: Long = s.start): java.time.LocalDate =
        java.time.LocalDate.ofEpochDay(Math.floorDiv(at + s.offsetMin * 60L, 86_400L))

    /** Seconds since local midnight at a moment, in the zone it was read in. */
    fun localSecond(s: CrossPointClient.ReadingSession, at: Long = s.start): Int = Math.floorMod(at + s.offsetMin * 60L, 86_400L).toInt()
}
