package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The webhook with a token (12 Dec): only what changed goes, signed, with the token where asked. */
class WebhookTest {
    private val book = Book("d", "Tender Is the Flesh", "Agustina Bazterrica", 0.37, ReadStatus.READING, 1_000L, pageCount = 211)
    private fun snap(vararg b: Book) = Snapshot().copy(books = b.associateBy { it.document })
    private val all = Webhook.Kind.entries.toSet()

    @Test fun aNewBookIsTheStartingPoint() {
        assertTrue(Webhook.events(snap(book), all, emptyMap(), emptySet()).isEmpty())
        // Unless everything is asked for again.
        val again = Webhook.events(snap(book), all, emptyMap(), emptySet(), fromScratch = true)
        assertEquals(listOf("book.status", "book.progress"), again.map { it.type })
    }

    @Test fun progressThenFinish() {
        val sent = mapOf("d" to Webhook.Sent.now(book))
        assertTrue(Webhook.events(snap(book), all, sent, emptySet()).isEmpty())
        val on = book.copy(percentage = 0.52, timestamp = 2_000L)
        val e = Webhook.events(snap(on), all, sent, emptySet())
        assertEquals(listOf("book.progress"), e.map { it.type })
        assertEquals(52, e[0].data.getInt("percent"))
        assertEquals(37, e[0].data.getInt("previous_percent"))
        // Finished: the status goes, not a last percent.
        val done = on.copy(percentage = 1.0, status = ReadStatus.FINISHED, finishedAt = 3_000L)
        val f = Webhook.events(snap(done), all, sent, emptySet())
        assertEquals(listOf("book.status"), f.map { it.type })
        assertEquals("reading", f[0].data.getString("from"))
        assertEquals("finished", f[0].data.getString("to"))
    }

    @Test fun onlyTheKindsOn() {
        val sent = mapOf("d" to Webhook.Sent.now(book))
        val rated = book.copy(percentage = 0.6, rating = 4.5)
        assertEquals(listOf("book.review"), Webhook.events(snap(rated), setOf(Webhook.Kind.REVIEW), sent, emptySet()).map { it.type })
        assertEquals(setOf(Webhook.Kind.PROGRESS, Webhook.Kind.HIGHLIGHT), Webhook.kinds(JSONObject().put("events", "progress,highlight")))
        assertEquals(all, Webhook.kinds(JSONObject()))
    }

    @Test fun theBody() {
        val sent = mapOf("d" to Webhook.Sent.now(book))
        val e = Webhook.events(snap(book.copy(percentage = 0.5, currentPage = 106)), all, sent, emptySet()).single()
        val o = JSONObject(Webhook.body(e, "4.88.0"))
        assertEquals("book.progress", o.getString("type"))
        assertEquals("Tender Is the Flesh", o.getJSONObject("book").getString("title"))
        assertEquals(106, o.getJSONObject("book").getInt("page"))
        assertEquals("4.88.0", o.getJSONObject("app").getString("version"))
        assertEquals(1, o.getInt("schema"))
    }

    @Test fun signedAndAuthorised() {
        // A known HMAC-SHA256: key "key", message "1.{}".
        assertEquals("sha256=" + hmac("key", "1.{}"), Webhook.signature("key", 1, "{}"))
        val bearer = Webhook.headers("abc123", null, "book.progress", "x", 1, "{}", "4.88.0")
        assertEquals("Bearer abc123", bearer["Authorization"])
        assertEquals("book.progress", bearer["X-Readync-Event"])
        assertTrue(bearer["X-Readync-Signature"]!!.startsWith("sha256="))
        val custom = Webhook.headers("abc123", "X-Api-Key", "book.progress", "x", 1, "{}", "4.88.0")
        assertEquals("abc123", custom["X-Api-Key"])
        assertNull(custom["Authorization"])
        // A token that already says its scheme is sent as it is.
        assertEquals("Token abc", Webhook.headers("Token abc", "", "t", "x", 1, "{}", "v")["Authorization"])
        val none = Webhook.headers(null, null, "t", "x", 1, "{}", "v")
        assertNull(none["Authorization"]); assertNull(none["X-Readync-Signature"])
    }

    private fun hmac(key: String, msg: String): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(key.toByteArray(), "HmacSHA256"))
        return mac.doFinal(msg.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
