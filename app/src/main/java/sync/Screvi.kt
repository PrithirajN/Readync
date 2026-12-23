package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.net.BusyException
import io.github.prithirajn.readync.net.Http
import org.json.JSONArray
import org.json.JSONObject

/**
 * Screvi (screvi.com), a place to keep, search and review highlights (23 Dec), as crosspoint-sync's
 * screvi.ts sends them. Linked by Screvi's device pairing: you approve a code at app.screvi.com/pair
 * and Readync gets a key that can only add highlights. Each highlight goes with the book's document id
 * (for a CrossPoint book, the file's own hash, so one downloaded from Screvi's catalog lands on exactly
 * that book) and its title and author; Screvi places it, making the book if it has none. It drops a
 * passage the book already has, so nothing goes twice; a note edited later stays as it was there.
 */
object Screvi {
    const val ID = "screvi"
    private const val BASE = "https://api.screvi.com"
    /**
     * The client Screvi links. "crosspoint" for now: Screvi's developer agreed Readync may use the
     * CrossPoint Sync link until Readync has its own client id (promised, 23 Dec); then only this changes.
     */
    private const val CLIENT = "crosspoint"
    /** How the link shows in Screvi (Settings › API); revoking it there ends it. */
    private const val DEVICE_NAME = "Readync"
    const val PAIR_PAGE = "https://app.screvi.com/pair"
    private const val MAX = 500

    private val JSON = mapOf("Accept" to "application/json", "Content-Type" to "application/json")

    data class Pairing(val pollToken: String, val code: String, val url: String, val urlComplete: String?, val interval: Int, val expiresIn: Int)

    sealed class Poll {
        object Pending : Poll()
        data class Linked(val key: String) : Poll()
        data class Failed(val message: String) : Poll()
    }

    /** Starts a link: the code to approve at [Pairing.url]. */
    fun begin(): Pairing {
        val r = Http.request("POST", "$BASE/api/device-pairing/start", JSON, JSONObject().put("client", CLIENT).put("device_name", DEVICE_NAME).toString(), timeoutMs = 20_000)
        val o = runCatching { JSONObject(r.body) }.getOrNull() ?: JSONObject()
        val token = o.optString("poll_token").ifBlank { null }
        val code = o.optString("code").ifBlank { null }
        if (r.code != 201 || token == null || code == null) throw MoreExports.Fail("Screvi didn't start the link: " + (o.optString("error").ifBlank { null } ?: "HTTP ${r.code}"))
        return Pairing(
            token, code, o.optString("verification_url").ifBlank { PAIR_PAGE },
            o.optString("verification_url_complete").ifBlank { null },
            o.optInt("interval", 5).coerceAtLeast(2), o.optInt("expires_in", 600),
        )
    }

    /** Whether the code was approved yet; a dropped connection or a busy server is still waiting. */
    fun poll(pollToken: String): Poll {
        val r = runCatching { Http.request("POST", "$BASE/api/device-pairing/poll", JSON, JSONObject().put("poll_token", pollToken).toString(), timeoutMs = 20_000) }.getOrNull() ?: return Poll.Pending
        val o = runCatching { JSONObject(r.body) }.getOrNull() ?: JSONObject()
        if (r.code == 200) return when (o.optString("status")) {
            "approved" -> o.optString("api_key").ifBlank { null }?.let { Poll.Linked(it) } ?: Poll.Failed("Screvi approved the link without a key. Start again.")
            "denied" -> Poll.Failed("The request was declined in Screvi.")
            "expired" -> Poll.Failed("The code expired. Start again.")
            else -> Poll.Pending
        }
        return if (r.code >= 500 || r.code == 429) Poll.Pending else Poll.Failed(o.optString("error").ifBlank { null } ?: "Screvi answered HTTP ${r.code}")
    }

    private fun clip(s: String?, max: Int = MAX): String? = s?.trim()?.takeIf { it.isNotEmpty() }?.let { t -> t.codePoints().toArray().take(max).joinToString("") { String(Character.toChars(it)) } }

    /** One book's new highlights to Screvi, in one request. */
    fun send(key: String, b: Book, items: List<Highlights.Item>) {
        val title = clip(b.displayTitle) ?: throw BusyException("No title for this book yet", 3600)
        val book = JSONObject().put("document", b.document).put("title", title)
        clip(b.author)?.let { book.put("author", it) }
        val clippings = JSONArray()
        for (i in items) {
            val c = i.clip
            if (c.text.isBlank()) continue
            val o = JSONObject().put("text", c.text.trim()).put("created_at", c.createdAt)
            c.note?.trim()?.takeIf { it.isNotEmpty() }?.let { o.put("note", it) }
            clip(c.chapter)?.let { o.put("chapter", it) }
            c.spine?.let { o.put("spine", it) }
            c.start?.let { o.put("start_offset", it) }
            c.end?.let { o.put("end_offset", it) }
            clippings.put(o)
        }
        if (clippings.length() == 0) return
        val r = Http.request(
            "POST", "$BASE/api/crosspoint/clippings", JSON + ("x-api-key" to key),
            JSONObject().put("books", JSONArray().put(book.put("clippings", clippings))).toString(), timeoutMs = 30_000,
        )
        val body = runCatching { JSONObject(r.body) }.getOrNull()
        when {
            r.code == 401 -> throw MoreExports.Fail("Screvi no longer accepts this link. Stop it and link it again.")
            // A key without write access, or a lapsed Screvi subscription.
            r.code == 403 -> throw MoreExports.Fail("Screvi refused: " + (body?.optString("message")?.ifBlank { null } ?: body?.optString("error")?.ifBlank { null } ?: "forbidden"))
            r.code == 429 -> throw BusyException("Screvi asked to slow down; the rest go next sync", BusyException.retryAfter(r))
            r.code >= 500 -> throw BusyException("Screvi answered HTTP ${r.code}; will try again", 600)
            !r.ok -> throw MoreExports.Fail("Screvi answered HTTP ${r.code}" + (body?.optString("message")?.ifBlank { null }?.let { ": $it" } ?: ""))
        }
        // Only an answer that can be read counts: a cut-off one could hide a book in Screvi's trash.
        if (body?.optJSONArray("results") == null) throw BusyException("Couldn't read Screvi's answer; will try again", 600)
        // A book deleted in Screvi stays deleted: nothing was added there, so these aren't counted as sent.
        if ((body.optJSONArray("skipped_deleted_books")?.length() ?: 0) > 0)
            throw MoreExports.Fail("“$title” is in the Screvi trash; restore it in Screvi and its highlights go next sync.")
    }
}
