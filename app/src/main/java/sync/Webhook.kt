package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.reviewText
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.net.Http
import org.json.JSONArray
import org.json.JSONObject

/**
 * Your reading sent to a webhook of your own, with a token (12 Dec): progress, status changes,
 * ratings and reviews, and new highlights, each as one JSON event. For Home Assistant, n8n,
 * Node-RED, Zapier, Make, a script of yours, anything that takes a POST.
 *
 * Every request carries:
 * - the token, as `Authorization: Bearer <token>` or in a header you name (`X-Api-Key: <token>`);
 * - `X-Readync-Event` (the event type), `X-Readync-Delivery` (its id, the same on a retry),
 *   `X-Readync-Timestamp` (unix seconds) and, with a token, `X-Readync-Signature`:
 *   `sha256=` + hex HMAC-SHA256 of `<timestamp>.<body>` keyed by the token, so a receiver can
 *   check it came from you and wasn't replayed.
 *
 * An event that isn't taken (no 2xx) is sent again next sync, in order; nothing after it goes
 * first. 410 Gone turns the webhook off. Settings and what's been sent live with the other places
 * in [MoreExports] ("webhook"): url, token, header, events, and per book the last state sent.
 */
object Webhook {
    const val ID = "webhook"
    const val VERSION = 1

    /** The kinds of event, as named in `type` and in the settings. */
    enum class Kind(val key: String, val label: String) {
        PROGRESS("progress", "Progress"),
        STATUS("status", "Started, finished, paused, didn't finish"),
        REVIEW("review", "Ratings and reviews"),
        HIGHLIGHT("highlight", "Highlights and notes"),
    }

    /** One event to send: its type, a stable id (so a retry is recognisable), the book and what happened. */
    data class Event(val type: String, val id: String, val book: Book, val data: JSONObject, val at: Long)

    /** What was last sent for a book, so only changes go. */
    data class Sent(val percent: Int?, val status: String?, val rating: Double?, val review: Int?) {
        fun json(): JSONObject = JSONObject().apply {
            percent?.let { put("p", it) }; status?.let { put("s", it) }; rating?.let { put("r", it) }; review?.let { put("v", it) }
        }
        companion object {
            fun of(o: JSONObject?): Sent? = o?.let {
                Sent(if (it.has("p")) it.optInt("p") else null, it.optString("s").ifBlank { null }, if (it.has("r")) it.optDouble("r") else null, if (it.has("v")) it.optInt("v") else null)
            }
            fun now(b: Book) = Sent(b.percent, b.status?.name, b.rating, b.reviewText?.hashCode())
        }
    }

    /** The events on: all of them unless some were turned off. */
    fun kinds(o: JSONObject?): Set<Kind> {
        val raw = o?.optString("events")?.takeIf { it.isNotBlank() } ?: return Kind.entries.toSet()
        val on = raw.split(',').map { it.trim() }.toSet()
        return Kind.entries.filter { it.key in on }.toSet()
    }

    private fun iso(sec: Long) = java.time.Instant.ofEpochSecond(sec).toString()
    private fun day(sec: Long?) = sec?.takeIf { it > 0 }?.let { java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString() }
    private fun statusName(s: String?) = when (s) {
        ReadStatus.READING.name -> "reading"; ReadStatus.FINISHED.name -> "finished"; ReadStatus.DNF.name -> "did_not_finish"
        ReadStatus.PAUSED.name -> "paused"; null -> null; else -> s.lowercase()
    }

    /** The book as every event carries it. */
    fun bookJson(b: Book): JSONObject = JSONObject()
        .put("id", b.document)
        .put("title", b.displayTitle)
        .put("author", b.author ?: JSONObject.NULL)
        .put("isbn", b.isbn ?: JSONObject.NULL)
        .put("pages", b.pageCount ?: JSONObject.NULL)
        .put("cover", b.coverUrl ?: JSONObject.NULL)
        .put("status", statusName(b.status?.name) ?: JSONObject.NULL)
        .put("percent", b.percent)
        .put("page", b.currentPage ?: b.pageCount?.let { Math.round(b.percentage * it).toInt() } ?: JSONObject.NULL)
        .put("started", day(b.startedAt) ?: JSONObject.NULL)
        .put("finished", day(b.finishedAt) ?: JSONObject.NULL)
        .put("rating", b.rating ?: JSONObject.NULL)

    /**
     * The events since what was sent ([sent], per book) for the [kinds] on, oldest change first
     * within a book: status before progress, so "finished" isn't followed by a stale percent.
     * Highlights not in [sentHighlights]. A book never sent before gives no book events (it's
     * taken as the starting point), unless [fromScratch].
     */
    fun events(s: Snapshot, kinds: Set<Kind>, sent: Map<String, Sent>, sentHighlights: Set<String>, fromScratch: Boolean = false): List<Event> {
        val out = ArrayList<Event>()
        for (b in s.books.values.filter { !it.held }.sortedBy { it.timestamp }) {
            val was = sent[b.document]
            val now = Sent.now(b)
            if (was != null || fromScratch) {
                val before = was ?: Sent(null, null, null, null)
                val at = b.timestamp.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000)
                if (Kind.STATUS in kinds && now.status != null && now.status != before.status) {
                    out += Event("book.status", "status:${b.document}:${now.status}:${b.finishedAt ?: b.startedAt ?: at}", b,
                        JSONObject().put("from", statusName(before.status) ?: JSONObject.NULL).put("to", statusName(now.status)), at)
                }
                if (Kind.PROGRESS in kinds && now.percent != null && now.percent != before.percent && b.status != ReadStatus.FINISHED) {
                    out += Event("book.progress", "progress:${b.document}:${now.percent}:$at", b,
                        JSONObject().put("percent", now.percent).put("previous_percent", before.percent ?: JSONObject.NULL)
                            .put("page", b.currentPage ?: b.pageCount?.let { Math.round(b.percentage * it).toInt() } ?: JSONObject.NULL), at)
                }
                if (Kind.REVIEW in kinds && (now.rating != before.rating || now.review != before.review) && (now.rating != null || now.review != null)) {
                    out += Event("book.review", "review:${b.document}:${now.rating}:${now.review}", b,
                        JSONObject().put("rating", b.rating ?: JSONObject.NULL).put("review", b.review?.takeIf { it.isNotBlank() } ?: JSONObject.NULL).apply { b.oneLiner?.takeIf { it.isNotBlank() }?.let { put("one_liner", it) } }, at)
                }
            }
        }
        if (Kind.HIGHLIGHT in kinds) {
            for ((b, items) in Exports.books(s)) for (i in items) {
                if (i.clip.id in sentHighlights) continue
                val c = i.clip
                out += Event("highlight.created", "highlight:${c.id}", b, JSONObject()
                    .put("id", c.id)
                    .put("kind", if (KoHighlightSync.isNote(c.id)) "note" else "highlight")
                    .put("text", c.text)
                    .put("note", c.note?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
                    .put("chapter", Exports.chapterName(c) ?: JSONObject.NULL)
                    .put("page", c.pageIn(b.pageCount) ?: JSONObject.NULL)
                    .put("percent", c.percent?.let { Math.round(it * 1000) / 10.0 } ?: JSONObject.NULL)
                    .put("source", i.from)
                    .put("created_at", if (c.createdAt > 0) iso(c.createdAt) else JSONObject.NULL),
                    c.createdAt.takeIf { it > 0 } ?: b.timestamp)
            }
        }
        return out
    }

    /** The JSON an event is sent as. */
    fun body(e: Event, version: String): String = JSONObject()
        .put("type", e.type)
        .put("id", e.id)
        .put("occurred_at", iso(e.at))
        .put("schema", VERSION)
        .put("app", JSONObject().put("name", "Readync").put("version", version))
        .put("book", bookJson(e.book))
        .put("data", e.data)
        .toString()

    /** `sha256=` + hex HMAC-SHA256 of "<timestamp>.<body>", keyed by [token]. */
    fun signature(token: String, timestamp: Long, body: String): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(token.toByteArray(), "HmacSHA256"))
        return "sha256=" + mac.doFinal("$timestamp.$body".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** The headers for one delivery. [header] blank or "Authorization" sends the token as a bearer token. */
    fun headers(token: String?, header: String?, type: String, id: String, timestamp: Long, body: String, version: String): Map<String, String> {
        val h = linkedMapOf(
            "Content-Type" to "application/json",
            "User-Agent" to "Readync/$version",
            "X-Readync-Event" to type,
            "X-Readync-Delivery" to id,
            "X-Readync-Timestamp" to timestamp.toString(),
        )
        if (!token.isNullOrBlank()) {
            val name = header?.trim()?.takeIf { it.isNotEmpty() } ?: "Authorization"
            h[name] = if (name.equals("Authorization", ignoreCase = true) && !token.contains(' ')) "Bearer $token" else token
            h["X-Readync-Signature"] = signature(token, timestamp, body)
        }
        return h
    }

    class Fail(message: String) : Exception(message)

    /** How many events go a sync (the rest wait), so turning on "send everything" doesn't flood the receiver. */
    private const val PER_SYNC = 100

    private fun stateOf(o: JSONObject): MutableMap<String, Sent> {
        val st = o.optJSONObject("state") ?: return HashMap()
        return st.keys().asSequence().mapNotNull { k -> Sent.of(st.optJSONObject(k))?.let { k to it } }.toMap(HashMap())
    }

    private fun highlightsOf(o: JSONObject): MutableSet<String> =
        o.optJSONArray("sent")?.let { a -> (0 until a.length()).mapTo(LinkedHashSet()) { a.optString(it) } } ?: LinkedHashSet()

    /** On setup: what's here now is the starting point (nothing old floods in). */
    fun baseline(store: Store) {
        val s = store.snapshot
        val state = JSONObject()
        s.books.values.filter { !it.held }.forEach { state.put(it.document, Sent.now(it).json()) }
        val hl = Exports.books(s).flatMap { (_, items) -> items.map { it.clip.id } }
        MoreExports.update(store, ID) { o -> o.put("state", state).put("sent", JSONArray(hl)).remove("scratch") }
    }

    /** Sends every book's current state and every highlight again, a hundred events a sync. */
    fun sendEverything(store: Store) = MoreExports.update(store, ID) { o -> o.put("state", JSONObject()).put("sent", JSONArray()).put("scratch", true) }

    /** One delivery; throws [Fail] on anything but 2xx. */
    private fun deliver(o: JSONObject, type: String, id: String, body: String, version: String) {
        val url = o.optString("url").ifBlank { throw Fail("No webhook address") }
        // Older setups had only a secret, sent as X-Readync-Secret: still sent that way.
        val legacy = o.optString("secret").ifBlank { null }
        val token = o.optString("token").ifBlank { null } ?: legacy
        val header = if (o.optString("token").isBlank() && legacy != null) "X-Readync-Secret" else o.optString("header").ifBlank { null }
        val ts = System.currentTimeMillis() / 1000
        val r = Http.request("POST", url, headers(token, header, type, id, ts, body, version), body, timeoutMs = 20_000)
        when {
            r.ok || r.code in 200..299 -> Unit
            r.code == 410 -> throw Gone()
            r.code == 401 || r.code == 403 -> throw Fail("The webhook didn't accept the token (HTTP ${r.code})")
            r.code == 429 -> throw io.github.prithirajn.readync.net.BusyException("The webhook asked to slow down; the rest go next sync")
            else -> throw Fail("The webhook answered HTTP ${r.code}" + (r.body.take(160).takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""))
        }
    }

    class Gone : Exception("The webhook answered 410 Gone, so it's turned off")

    /** A "webhook.test" event, to check the address and token from the settings. Null when it was taken, else why not. */
    fun test(store: Store, version: String): String? {
        val o = MoreExports.of(store.snapshot, ID) ?: return "The webhook isn't set up"
        val b = store.snapshot.books.values.filter { !it.held }.maxByOrNull { it.timestamp }
        val body = JSONObject()
            .put("type", "webhook.test").put("id", "test:${System.currentTimeMillis()}").put("occurred_at", iso(System.currentTimeMillis() / 1000))
            .put("schema", VERSION).put("app", JSONObject().put("name", "Readync").put("version", version))
            .put("book", b?.let { bookJson(it) } ?: JSONObject.NULL)
            .put("data", JSONObject().put("message", "Readync can reach your webhook."))
            .toString()
        return runCatching { deliver(o, "webhook.test", "test", body, version) }.exceptionOrNull()?.let { it.message ?: "Couldn't send" }
    }

    /** Brings the webhook up to date: sends what changed, in order, remembering each as it's taken. */
    fun run(store: Store, version: String) {
        val o = MoreExports.of(store.snapshot, ID) ?: return
        // Set up before book events existed: it had only highlights. Its books start from now.
        if (!o.has("state")) baseline(store)
        val o2 = MoreExports.of(store.snapshot, ID) ?: return
        val kinds = kinds(o2)
        val state = stateOf(o2)
        val hl = highlightsOf(o2)
        val scratch = o2.optBoolean("scratch")
        val todo = events(store.snapshot, kinds, state, hl, fromScratch = scratch).take(PER_SYNC)
        try {
            for (e in todo) {
                deliver(o2, e.type, e.id, body(e, version), version)
                if (e.type == "highlight.created") hl += e.data.optString("id")
                else state[e.book.document] = merge(state[e.book.document], e)
                MoreExports.update(store, ID) { x ->
                    x.put("sent", JSONArray(hl.toList()))
                    x.put("state", JSONObject().apply { state.forEach { (k, v) -> put(k, v.json()) } })
                    x.put("delivered", (x.optInt("delivered")) + 1)
                    x.put("lastType", e.type)
                }
            }
        } catch (g: Gone) {
            MoreExports.update(store, ID) { x -> x.put("on", false) }
            throw Fail(g.message ?: "Gone")
        }
        // Books with nothing to send (a kind turned off, or no change) still move their starting point on.
        val after = MoreExports.of(store.snapshot, ID) ?: return
        val st = stateOf(after)
        var moved = false
        for (b in store.snapshot.books.values.filter { !it.held }) {
            if (st[b.document] == null && !scratch) { st[b.document] = Sent.now(b); moved = true }
        }
        val left = events(store.snapshot, kinds, st, highlightsOf(after), fromScratch = scratch)
        MoreExports.update(store, ID) { x ->
            if (moved) x.put("state", JSONObject().apply { st.forEach { (k, v) -> put(k, v.json()) } })
            if (scratch && left.isEmpty()) x.remove("scratch")
        }
    }

    /** What's recorded as sent for a book once [e] was taken. */
    private fun merge(was: Sent?, e: Event): Sent {
        val now = Sent.now(e.book)
        val base = was ?: Sent(null, null, null, null)
        return when (e.type) {
            "book.status" -> base.copy(status = now.status)
            "book.progress" -> base.copy(percent = now.percent)
            "book.review" -> base.copy(rating = now.rating, review = now.review)
            else -> base
        }
    }

    /** Events still waiting (for the settings line). */
    fun waiting(s: Snapshot): Int {
        val o = MoreExports.of(s, ID) ?: return 0
        if (!o.has("state")) return 0
        return events(s, kinds(o), stateOf(o), highlightsOf(o), o.optBoolean("scratch")).size
    }
}
