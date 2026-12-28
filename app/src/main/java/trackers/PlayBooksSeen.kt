package io.github.prithirajn.readync.trackers

import android.content.Context
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.sync.Matcher
import org.json.JSONObject

/**
 * What Readync knows about your Play Books books beyond what Google's API gives (it gives no
 * progress since late 2026: "501 Not Implemented"): the shelf you picked for each book after
 * signing in, and what the Play Books screen reader saw in the Play Books app (title, "N% complete",
 * and whether it was listed under the Finished filter). Kept on this phone only.
 */
object PlayBooksSeen {
    private const val PREFS = "playbooks_seen"
    private const val SEEN = "seen"
    private const val PICKS = "picks"
    const val PACKAGE = "com.google.android.apps.books"

    /** One book as the Play Books app showed it. [status] is "finished", "reading" or "new". */
    data class Seen(val title: String, val author: String?, val percent: Int?, val status: String, val at: Long)

    /** A row read off the Play Books screen, before it's kept. */
    data class Row(val title: String, val author: String?, val percent: Int?, val sample: Boolean)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(c: Context): List<Seen> {
        val o = runCatching { JSONObject(prefs(c).getString(SEEN, null) ?: "{}") }.getOrDefault(JSONObject())
        return o.keys().asSequence().mapNotNull { k ->
            val j = o.optJSONObject(k) ?: return@mapNotNull null
            Seen(j.optString("t"), j.optString("a").ifBlank { null }, if (j.has("p")) j.optInt("p") else null, j.optString("s", "new"), j.optLong("at"))
        }.toList()
    }

    /**
     * Keeps what was on screen. [filter] is the Progress filter Play Books had on ("Finished",
     * "In progress", "Not started", or null for all). Returns how many books changed.
     */
    fun keep(c: Context, rows: List<Row>, filter: String?, now: Long = System.currentTimeMillis() / 1000): Int {
        if (rows.isEmpty()) return 0
        val o = runCatching { JSONObject(prefs(c).getString(SEEN, null) ?: "{}") }.getOrDefault(JSONObject())
        var changed = 0
        val samples = prefs(c).getStringSet("samples", emptySet())!!.toMutableSet()
        for (r in rows) {
            val k = Matcher.bookKey(r.title)
            // A sample once is a sample always (its "Sample" line can be cut off at the screen's edge).
            if (r.sample) { samples.add(k); if (o.has(k)) { o.remove(k); changed++ }; continue }
            if (k in samples || isJunk(r.title)) continue
            val old = o.optJSONObject(k)
            val oldPct = old?.takeIf { it.has("p") }?.optInt("p")
            val oldStatus = old?.optString("s")
            val status = statusOf(r.percent, filter, oldStatus, oldPct)
            val author = authorOf(r.author, old?.optString("a"))
            if (old != null && oldPct == r.percent && oldStatus == status && author == old.optString("a")) continue
            o.put(k, JSONObject().put("t", r.title).put("a", author).apply { r.percent?.let { put("p", it) } }.put("s", status)
                // Only learning its author isn't reading: the time stays.
                .put("at", if (old != null && oldPct == r.percent && oldStatus == status) old.optLong("at", now) else now))
            changed++
        }
        prefs(c).edit().putStringSet("samples", samples).apply()
        if (changed > 0) prefs(c).edit().putString(SEEN, o.toString()).apply()
        return changed
    }

    /**
     * The author read now, else the one known before: Play Books' Home and the audiobook player can
     * show a book without one, which used to erase it, and trackers aren't matched without an author.
     */
    internal fun authorOf(now: String?, before: String?): String = now?.takeIf { it.isNotBlank() } ?: before.orEmpty()

    /** Finished stays finished (Play Books keeps the old percent) until the percent moves on: a reread. */
    internal fun statusOf(percent: Int?, filter: String?, oldStatus: String?, oldPercent: Int?): String = when {
        filter.equals("Finished", true) -> "finished"
        filter.equals("Not started", true) -> "new"
        (percent ?: 0) >= 100 -> "finished"
        oldStatus == "finished" && (percent == null || percent == oldPercent) -> "finished"
        (percent ?: 0) > 0 -> "reading"
        else -> "new"
    }

    fun find(c: Context, title: String, author: String?): Seen? {
        val k = Matcher.bookKey(title)
        return all(c).firstOrNull { Matcher.bookKey(it.title) == k } ?: all(c).firstOrNull { Matcher.sameBook(it.title, it.author, title, author) }
    }

    fun status(s: Seen): ReadStatus? = when (s.status) {
        "finished" -> ReadStatus.FINISHED
        "reading" -> ReadStatus.READING
        else -> null
    }

    // ---- shelves you picked by hand (volume id -> status) ----

    fun picks(c: Context): Map<String, ReadStatus> {
        val o = runCatching { JSONObject(prefs(c).getString(PICKS, null) ?: "{}") }.getOrDefault(JSONObject())
        return o.keys().asSequence().mapNotNull { k -> runCatching { k to ReadStatus.valueOf(o.getString(k)) }.getOrNull() }.toMap()
    }

    fun setPicks(c: Context, picks: Map<String, ReadStatus?>) {
        val o = runCatching { JSONObject(prefs(c).getString(PICKS, null) ?: "{}") }.getOrDefault(JSONObject())
        for ((id, st) in picks) if (st == null) o.remove(id) else o.put(id, st.name)
        prefs(c).edit().putString(PICKS, o.toString()).apply()
    }

    // ---- the screen reader ----

    /** You turned the screen reader on in Readync (so Readync can tell you when Android turns it off). */
    fun wanted(c: Context) = io.github.prithirajn.readync.Edition.playBooks && prefs(c).getBoolean("wanted", false)
    fun setWanted(c: Context, on: Boolean) = prefs(c).edit().putBoolean("wanted", on).apply()

    /** Is Readync's Play Books screen reader switched on in Android's settings? */
    fun enabled(c: Context): Boolean {
        val on = android.provider.Settings.Secure.getString(c.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return on.split(':').any { it.startsWith(c.packageName + "/") && it.endsWith("PlayBooksWatcher") }
    }

    /** A piece of text on the Play Books screen, where it sits; [mark] for a download mark ("Not downloaded"…). */
    data class Bit(val text: String, val mark: Boolean, val left: Int = 0, val top: Int = 0, val bottom: Int = 0)

    /** Play Books' own words that are never a book (its tabs and menus). */
    private val NOT_BOOKS = setOf("books", "your books", "shelves", "series", "upcoming", "hidden", "search play books", "ebooks", "audiobooks", "comics", "library", "home", "wishlist", "shop",
        // The filter row's end and the page of an empty list ("Clear all" came in as a book, 28 Dec).
        "clear all", "clear all filters", "no books match your filters", "clear your filters to see all your titles")

    /**
     * The rows on a Play Books screen, from its text in screen order. Each book ends at its download
     * mark. In the library a book is a column of lines at the same left edge: title, then author,
     * then "N% complete" or "Sample · price" (no percent when not started; a sample may have no
     * percent). Only the column right before the mark counts, so tabs and a book cut off at the top
     * (its title scrolled away, its author still showing) aren't taken for books. On Home's
     * continue-reading row it's title then percent.
     */
    fun parse(bits: List<Bit>, library: Boolean): List<Row> {
        // A grid (download marks side by side) shows no progress: every book would look not started.
        val marks = bits.filter { it.mark && it.left > 0 }.map { it.left }
        if (library && marks.isNotEmpty() && marks.max() - marks.min() > 100) return emptyList()
        val pct = Regex("""(\d{1,3})% complete""")
        // A title's line is taller than an author's or a percent's: a lone line no taller than those is an author.
        // (Measured from every line on screen: authors are always there, percents not on the Not started list.)
        val small = bits.filter { !it.mark && it.bottom > it.top && it.left > 0 }.map { it.bottom - it.top }.minOrNull()
        val out = ArrayList<Row>()
        val seg = ArrayList<Bit>()
        for (b in bits) {
            if (!b.mark) { seg += b; continue }
            val row = if (!library) seg.toList() else {
                // The run of lines at the same left edge, one under the other, ending the segment.
                val run = ArrayList<Bit>()
                for (x in seg.asReversed()) {
                    val last = run.firstOrNull()
                    if (last == null || (Math.abs(x.left - last.left) <= 12 && (last.top - x.bottom) in -4..40) || (x.left == 0 && x.top == 0 && last.left == 0)) run.add(0, x) else break
                }
                run
            }
            seg.clear()
            val p = row.indexOfLast { pct.containsMatchIn(it.text) }
            val percent = if (p >= 0) pct.find(row[p].text)!!.groupValues[1].toIntOrNull() else null
            val sample = row.any { it.text.startsWith("Sample") }
            val lines = row.filter { !pct.containsMatchIn(it.text) && !it.text.startsWith("Sample") }
            if (library) {
                val title = lines.firstOrNull() ?: continue
                if (title.text.lowercase() in NOT_BOOKS) continue
                // Only one line left and it's author-sized: the title is scrolled off the top.
                if (lines.size == 1 && small != null && title.bottom > title.top && title.bottom - title.top <= small + 2) continue
                // A row cut off at the bottom: its lines past the edge come with no place, its title not at all.
                if (small != null && title.left == 0 && title.top == 0 && title.bottom == 0) continue
                out += Row(title.text, lines.getOrNull(1)?.text, percent, sample)
            } else {
                if (percent == null) continue
                val title = row.getOrNull(p - 1) ?: continue
                if (title.text.lowercase() in NOT_BOOKS) continue
                out += Row(title.text, null, percent, sample)
            }
        }
        return out
    }

    /** A Library filter that's on, from its chip ("Audiobooks, Format filter"): Format to Audiobooks; null for one that's off ("Format"). */
    fun filterOn(chip: String): Pair<String, String>? {
        val name = chip.substringAfterLast(", ", "").removeSuffix(" filter")
        return if (chip.endsWith(" filter") && name.isNotEmpty()) name to chip.substringBeforeLast(", ") else null
    }

    /** Titles that came from a misread screen (Play Books' tab names) and must go. */
    fun isJunk(title: String) = title.trim().lowercase() in NOT_BOOKS
}
