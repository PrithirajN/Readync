package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.LocalDate

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("\"bookId\":\"(kca://book/[^\"]*)\"")
private val RX_2 = Regex("\"id\":\"(kca://book/[^\"]*)\"")
private val RX_3 = Regex("<script[^>]*\\ssrc=\"([^\"]+)\"")
private val RX_4 = Regex("createServerReference[^(]*\\(\\s*[\"']([0-9a-fA-F]+)[\"']")

/**
 * Goodreads' review editor (/review/edit/{id}) is a Next.js page. Review text and read dates
 * are saved through its "submitReviewFormAction" Server Action, whose id is compiled into the
 * page's script chunks and changes between builds, so it's found from the page each time.
 * Ported from ShelfSync's Goodreads client (MIT).
 */
internal object GoodreadsEditor {

    /** What the editor page holds for this book. */
    class State(
        val bookId: String,
        val sessions: JSONArray,
        val reviewText: String,
        val privateNotes: String,
        val postToBlog: Boolean,
        val addToFeed: Boolean,
        val spoiler: Boolean,
        val owned: Boolean,
        /** Every read on the page, this edition's and your other editions' of the book (7 Dec). */
        val everyRead: List<JSONObject> = emptyList(),
    )

    /** The page's streamed React data: every self.__next_f.push([1,"…"]) string, joined. */
    fun flight(html: String): String? {
        val rows = ArrayList<String>()
        val marker = "self.__next_f.push"
        var from = 0
        while (true) {
            val at = html.indexOf(marker, from)
            if (at < 0) break
            val open = html.indexOf('[', at + marker.length)
            if (open < 0) break
            val end = balancedEnd(html, open) ?: break
            runCatching { JSONArray(html.substring(open, end + 1)) }.getOrNull()?.let { a ->
                if (a.optInt(0, -1) == 1 && a.opt(1) is String) rows.add(a.getString(1))
            }
            from = end + 1
        }
        return if (rows.isEmpty()) null else rows.joinToString("\n")
    }

    /** Index of the bracket that closes the one at [start], skipping strings. */
    fun balancedEnd(text: String, start: Int): Int? {
        val stack = ArrayList<Char>()
        var quoted = false
        var escaped = false
        for (i in start until text.length) {
            val ch = text[i]
            if (quoted) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') quoted = false
                continue
            }
            when (ch) {
                '"' -> quoted = true
                '{' -> stack.add('}')
                '[' -> stack.add(']')
                '}', ']' -> {
                    if (stack.isEmpty() || stack.last() != ch) return null
                    stack.removeAt(stack.size - 1)
                    if (stack.isEmpty()) return i
                }
            }
        }
        return null
    }

    /** The first `"name":` value in [text] of the wanted type (JSONArray, String, Boolean). */
    inline fun <reified T> property(text: String, name: String): T? {
        val needle = "\"$name\":"
        var from = 0
        while (true) {
            val at = text.indexOf(needle, from)
            if (at < 0) return null
            val v = runCatching { JSONTokener(text.substring(at + needle.length)).nextValue() }.getOrNull()
            if (v is T) return v
            from = at + needle.length
        }
    }

    /**
     * This book's own reads and id, by its Goodreads number [legacyId]. The editor page carries
     * other books' shelvings too (7 Dec): the first "readingSessions" on it can be another book's
     * empty list, which read as "no reads yet", so each date sync added the same finished read
     * again (one book had 22). The list is taken from the shelving whose book has this number.
     */
    internal fun ownReads(f: String, legacyId: String): Pair<String, JSONArray>? {
        val marks = Regex("\"legacyId\":\"?" + Regex.escape(legacyId) + "\\b").findAll(f).toList()
        for (m in marks) {
            val before = f.substring(maxOf(0, m.range.first - 400), m.range.first)
            val id = RX_2.findAll(before).lastOrNull()?.groupValues?.get(1) ?: continue
            val nextBook = f.indexOf("\"legacyId\":", m.range.last + 1).let { if (it < 0) f.length else it }
            val at = f.indexOf("\"readingSessions\":", m.range.last + 1)
            if (at < 0 || at > nextBook) continue
            val arr = runCatching { JSONTokener(f.substring(at + "\"readingSessions\":".length)).nextValue() as? JSONArray }.getOrNull() ?: continue
            return id to arr
        }
        return null
    }

    /** Every "readingSessions" list on the page, read together. */
    internal fun allReads(f: String): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        val needle = "\"readingSessions\":"
        var from = 0
        while (true) {
            val at = f.indexOf(needle, from)
            if (at < 0) break
            (runCatching { JSONTokener(f.substring(at + needle.length)).nextValue() }.getOrNull() as? JSONArray)?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let(out::add)
            }
            from = at + needle.length
        }
        return out
    }

    fun state(html: String, legacyId: String? = null): State? {
        val f = flight(html) ?: return null
        val own = legacyId?.let { ownReads(f, it) }
        // Its own reads not found by number: not guessed from another book's (a wrong "none" adds reads).
        if (legacyId != null && own == null) return null
        val sessions = own?.second ?: property<JSONArray>(f, "readingSessions") ?: JSONArray()
        val bookId = own?.first ?: sessions.optJSONObject(0)?.str("bookId")
            ?: RX_1.find(f)?.groupValues?.get(1)
            ?: RX_2.find(f)?.groupValues?.get(1)
            ?: return null
        return State(
            bookId = bookId,
            sessions = sessions,
            reviewText = property<String>(f, "userFormattedText") ?: property<String>(f, "reviewText") ?: "",
            privateNotes = property<String>(f, "initialPrivateNotes") ?: property<String>(f, "privateNotes") ?: "",
            postToBlog = property<Boolean>(f, "initialPostToBlog") == true,
            addToFeed = property<Boolean>(f, "initialAddToUpdateFeed") != false,
            spoiler = property<Boolean>(f, "spoilerStatus") == true,
            owned = property<Boolean>(f, "isAlreadyOwned") == true,
            everyRead = allReads(f),
        )
    }

    /** Script chunk paths on the page that might hold the action, last first (the page chunk loads last). */
    fun chunkPaths(html: String): List<String> {
        val out = LinkedHashSet<String>()
        for (m in RX_3.findAll(html)) {
            val src = m.groupValues[1].replace("&amp;", "&")
            val path = src.removePrefix("https://www.goodreads.com").substringBefore('?').substringBefore('#')
            if (!path.startsWith("/_next/static/chunks/") || !path.endsWith(".js") || path.contains("..")) continue
            if (path.contains("/polyfills-") || path.contains("/webpack-") || path.contains("/app/not-found-")) continue
            if (path.contains("/app/review/edit/") && path.contains("/error-")) continue
            out.add(path)
        }
        return out.toList().reversed()
    }

    /** The action id next to its name: createServerReference("abc123…", …, "submitReviewFormAction"). */
    fun actionId(source: String, name: String = "submitReviewFormAction"): String? {
        val label = "\"$name\""
        var from = 0
        while (true) {
            val at = source.indexOf(label, from)
            if (at < 0) return null
            val prefix = source.substring(maxOf(0, at - 220), at)
            val marker = prefix.lastIndexOf("createServerReference")
            if (marker >= 0) {
                val call = prefix.substring(marker)
                RX_4.find(call)?.groupValues?.get(1)
                    ?.takeIf { it.length >= 32 }?.let { return it }
            }
            from = at + label.length
        }
    }

    /** True unless the action's reply lists errors. */
    fun noErrors(response: String): Boolean {
        val ref = Regex("\"errors\":\"\\\$Q(\\w+)\"").find(response)?.groupValues?.get(1) ?: return true
        val row = Regex("[\\r\\n]$ref:([^\\r\\n]+)").find(response)?.groupValues?.get(1) ?: return false
        return runCatching { JSONArray(row).length() == 0 }.getOrDefault(false)
    }

    /** The router tree Next.js expects for /review/edit/[id]. */
    fun routerTree(bookId: String): String =
        "[\"\",{\"children\":[\"review\",{\"children\":[\"edit\",{\"children\":[[\"id\",\"$bookId\",\"d\"],{\"children\":[\"__PAGE__\",{},null,null]},null,null]}]},null,null]},null,null,true]"

    /** The Server Action's body: the form as the editor would send it. */
    fun body(state: State, reviewText: String, sessions: JSONArray, initialSessions: Any): String {
        val payload = JSONObject()
            .put("bookId", state.bookId)
            .put("reviewText", reviewText)
            .put("spoilerStatus", state.spoiler)
            .put("isOwnedEdition", state.owned)
            .put("privateNotes", state.privateNotes)
            .put("postToBlog", state.postToBlog)
            .put("addToUpdateFeed", state.addToFeed)
            .put("readingSessions", sessions)
            .put("initialReadingSessions", initialSessions)
        return JSONArray().put(payload).put("/review/edit/[id]").toString()
    }

    private fun dateObj(d: LocalDate) = JSONObject()
        .put("__typename", "NullableDate").put("year", d.year).put("month", d.monthValue).put("day", d.dayOfMonth)

    private fun sameDay(v: Any?, d: LocalDate): Boolean {
        val o = v as? JSONObject ?: return false
        return o.optInt("year") == d.year && o.optInt("month") == d.monthValue && o.optInt("day") == d.dayOfMonth
    }

    /** Days between a Goodreads date object and [d]; null when the object has no whole date. */
    private fun daysApart(v: Any?, d: LocalDate): Long? {
        val o = v as? JSONObject ?: return null
        val y = o.optInt("year", 0); val m = o.optInt("month", 0); val day = o.optInt("day", 0)
        if (y == 0 || m == 0 || day == 0) return null
        return kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(LocalDate.of(y, m, day), d))
    }

    /** A whole Goodreads date object as a day; null when part of it is missing. */
    private fun whole(v: Any?): LocalDate? {
        val o = v as? JSONObject ?: return null
        return runCatching { LocalDate.of(o.optInt("year", 0), o.optInt("month", 0), o.optInt("day", 0)) }.getOrNull()
    }

    /** A date with only its year (or year and month) set, agreeing with [d] as far as it goes. */
    private fun partOf(v: Any?, d: LocalDate): Boolean {
        val o = v as? JSONObject ?: return false
        val y = o.optInt("year", 0); val m = o.optInt("month", 0); val day = o.optInt("day", 0)
        return y == d.year && day == 0 && (m == 0 || m == d.monthValue)
    }

    /** A finish this close to an existing one is the same read, its day off a little (see [finishedSessions]). */
    const val NEAR_DAYS = 3L

    private fun after(v: Any?, d: LocalDate): Boolean {
        val o = v as? JSONObject ?: return false
        val y = o.optInt("year", 0); val m = o.optInt("month", 0); val day = o.optInt("day", 0)
        if (y == 0 || m == 0 || day == 0) return false
        return LocalDate.of(y, m, day).isAfter(d)
    }

    fun hasEnd(session: JSONObject): Boolean = (session.opt("endedDate") as? JSONObject)?.optInt("year", 0)?.let { it > 0 } == true

    /**
     * The reading sessions with this finish day, or null when nothing needs to change. One reading
     * of a book is one read on Goodreads, always: the read it belongs to gets the day, and a new read
     * is added only when none of yours can be it (a reread). The read it belongs to, in this order:
     * the open read; the one started that day ([started], or [sentStart], the start sent before for
     * this same read); the one finishing on the day sent before ([sentFinish]: the date corrected
     * here since); one marked read with no date, or only a year/month that agrees; one finishing
     * within [NEAR_DAYS] (a time zone, a day corrected). A read of another edition of yours that
     * finishes that day, or within [NEAR_DAYS], is the same reading: nothing changes.
     * [sentStart]/[sentFinish] are only passed within the same read (no "Read again" since).
     */
    fun finishedSessions(
        state: State, finished: LocalDate, started: LocalDate?, nowMs: Long,
        sentStart: LocalDate? = null, sentFinish: LocalDate? = null,
    ): JSONArray? {
        val src = state.sessions
        for (i in 0 until src.length()) if (sameDay(src.optJSONObject(i)?.opt("endedDate"), finished)) return null
        if (state.everyRead.any { sameDay(it.opt("endedDate"), finished) }) return null
        if (state.everyRead.any { s -> s.str("bookId") != state.bookId && daysApart(s.opt("endedDate"), finished)?.let { it <= NEAR_DAYS } == true }) return null
        val out = JSONArray()
        for (i in 0 until src.length()) out.put(src.opt(i))
        fun mine(i: Int): JSONObject? = out.optJSONObject(i)?.takeIf { it.str("bookId") == state.bookId }
        fun put(i: Int, keepStart: Boolean = false) {
            val copy = JSONObject(out.getJSONObject(i).toString()).put("endedDate", dateObj(finished))
            if (started != null && !keepStart) copy.put("startedDate", dateObj(started))
            out.put(i, copy)
        }
        val pick: Int? = run {
            // The open read.
            (0 until out.length()).firstOrNull { i -> mine(i)?.let { it.str("state") == "READING" && !hasEnd(it) && !after(it.opt("startedDate"), finished) } == true }?.let { return@run it }
            // Started that day.
            (started ?: sentStart)?.let { st -> (out.length() - 1 downTo 0).firstOrNull { i -> mine(i)?.let { sameDay(it.opt("startedDate"), st) } == true } }?.let { return@run it }
            // Finishing on the day sent before (since corrected here).
            sentFinish?.let { sf -> (out.length() - 1 downTo 0).firstOrNull { i -> mine(i)?.let { sameDay(it.opt("endedDate"), sf) } == true } }?.let { return@run it }
            // Marked read with no date, or only a year/month that agrees.
            (out.length() - 1 downTo 0).firstOrNull { i -> mine(i)?.let { !hasEnd(it) && it.str("state") != "READING" } == true }?.let { return@run it }
            (out.length() - 1 downTo 0).firstOrNull { i -> mine(i)?.let { partOf(it.opt("endedDate"), finished) } == true }?.let { return@run it }
            // Finished after this reading began (Goodreads dated it itself, e.g. marked read today).
            (started ?: sentStart)?.let { st ->
                val idx = (0 until out.length()).filter { mine(it) != null }
                val days = idx.map { i -> mine(i)!!.let { whole(it.opt("startedDate")) to whole(it.opt("endedDate")) } }
                ReadPick.overlapping(days, st, finished)?.let { return@run idx[it] }
            }
            // Finishing a few days off.
            (0 until out.length()).mapNotNull { i -> mine(i)?.let { s -> daysApart(s.opt("endedDate"), finished)?.takeIf { it <= NEAR_DAYS }?.let { i to it } } }
                .minByOrNull { it.second }?.first
        }
        if (pick != null) {
            put(pick)
            return out
        }
        if (src.length() >= 25) throw IllegalStateException("Goodreads already has the most reading sessions it allows")
        out.put(
            JSONObject().put("__typename", "ReadingSession").put("id", "new-$nowMs").put("bookId", state.bookId)
                .put("state", "COMPLETED").put("startedDate", dateObj(started ?: finished)).put("endedDate", dateObj(finished))
        )
        return out
    }

    fun hasDay(state: State, finished: LocalDate): Boolean =
        (0 until state.sessions.length()).any { sameDay(state.sessions.optJSONObject(it)?.opt("endedDate"), finished) } ||
            state.everyRead.any { sameDay(it.opt("endedDate"), finished) }
}
