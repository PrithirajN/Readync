package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.net.Http
import org.json.JSONArray
import org.json.JSONObject

/**
 * More places your highlights and notes go (6 Dec), beside Readwise, Notion and Obsidian:
 *
 * - Sent each once: a webhook (Zapier, Make, n8n…), Telegram, Discord, Tana, Zotero, Reflect,
 *   Mem, Roam, Google Docs and AnkiDroid (a flashcard each).
 * - Written whole: Logseq (a page per book in your graph's folder), like Obsidian.
 *
 * Kept in the snapshot's extras ("moreExports"): each place's settings, what it's been sent and
 * its pages per book. Chat-like places (webhook, Telegram, Discord, Reflect's daily note) get only
 * highlights from after they're set up; the note apps get everything, a few books' worth a sync.
 */
object MoreExports {
    const val KEY = "moreExports"

    /** A setting a place asks for: its key, label, help line, and whether it's a secret. */
    data class Field(val key: String, val label: String, val hint: String? = null, val secret: Boolean = false, val optional: Boolean = false)

    /** A place: its id, name, a line on what it does, how to set it up, its settings, and whether old highlights go too. */
    data class Place(val id: String, val name: String, val what: String, val setup: String, val fields: List<Field>, val pastToo: Boolean, val kind: Kind = Kind.FIELDS)

    enum class Kind { FIELDS, FOLDER, GOOGLE, ANKI, WEBHOOK, PAIR }

    val places = listOf(
        Place("anki", "AnkiDroid", "Each highlight becomes a flashcard, in a deck per book with its cover. With a note on it, your note is the question and the passage the answer.",
            "Needs AnkiDroid on this phone; Readync asks for its permission to add cards.", emptyList(), pastToo = true, kind = Kind.ANKI),
        Place("logseq", "Logseq", "A page per book in your Logseq graph, as an outline: each passage a block, your note under it. Anything you add outside Readync's part is kept.",
            "Choose your graph's pages folder.", emptyList(), pastToo = true, kind = Kind.FOLDER),
        Place("webhook", "Webhook", "Your reading as JSON events to an address of yours, with a token: progress, started and finished, ratings and reviews, and new highlights. For Home Assistant, n8n, Node-RED, Zapier, Make or a script of yours.",
            "Paste the address your automation gives you. The token goes as Authorization: Bearer, or in a header you name; each request is also signed with it (X-Readync-Signature).",
            emptyList(), pastToo = false, kind = Kind.WEBHOOK),
        Place("telegram", "Telegram", "Each new highlight posted to a chat of yours by your own bot.",
            "Make a bot with @BotFather (/newbot) and copy its token; send your bot a message, then use your chat id (from @userinfobot) or a channel's @name with the bot added as admin.",
            listOf(Field("token", "Bot token", secret = true), Field("chat", "Chat id or @channel")), pastToo = false),
        Place("discord", "Discord", "Each new highlight posted in a channel of yours.",
            "In the channel: Edit channel › Integrations › Webhooks › New webhook › Copy webhook URL.",
            listOf(Field("url", "Webhook URL", "https://discord.com/api/webhooks/…", secret = true)), pastToo = false),
        Place(Screvi.ID, "Screvi", "Every highlight into your Screvi library, with your note, for searching and its daily review. CrossPoint books land on the same file there when it came from Screvi's catalog; others by title and author.",
            "Approve a code in Screvi: Readync gets a key that can only add highlights (it shows as \"Readync\" in Screvi's Settings › API; revoking it there ends the link).",
            emptyList(), pastToo = true, kind = Kind.PAIR),
        Place("tana", "Tana", "Highlights into your Tana Inbox: a node per book with its passages under it.",
            "In Tana: Settings › API tokens › Create token for your workspace.",
            listOf(Field("token", "API token", secret = true)), pastToo = true),
        Place("zotero", "Zotero", "Each book an item in your Zotero library (found by title, or made), its highlights notes under it.",
            "zotero.org › Settings › Security › Create new private key (allow library and notes access, with write). Your user ID is shown on the same page.",
            listOf(Field("user", "User ID"), Field("key", "API key", secret = true)), pastToo = true),
        Place("reflect", "Reflect", "Each new highlight added to that day's daily note, under a Highlights list.",
            "reflect.app › Settings › API › Create a token, and your graph's ID from the same page.",
            listOf(Field("token", "Access token", secret = true), Field("graph", "Graph ID")), pastToo = false),
        Place("mem", "Mem", "A note per book in Mem with its highlights; new ones come as a further note.",
            "mem.ai › Settings › API › Create API key.",
            listOf(Field("key", "API key", secret = true)), pastToo = true),
        Place("roam", "Roam", "A page per book in your Roam graph (\"Title (highlights)\"), each passage a block, your note under it.",
            "In Roam: Settings › Graph › API tokens › New API token (edit access), and your graph's name.",
            listOf(Field("graph", "Graph name"), Field("token", "API token", secret = true)), pastToo = true),
        Place("gdocs", "Google Docs", "A Google Doc per book in your Drive, its new highlights added at the end as they come.",
            "Uses the Google sign-in Readync is registered for (see Google Books): turn on the Google Docs API in the same Google Cloud project and add the drive.file scope to its consent screen.", emptyList(), pastToo = true, kind = Kind.GOOGLE),
    )

    // ---- what's kept ----

    fun all(s: Snapshot): JSONObject = s.extras[KEY]?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
    fun of(s: Snapshot, id: String): JSONObject? = all(s).optJSONObject(id)
    fun on(s: Snapshot, id: String) = of(s, id)?.optBoolean("on") == true

    fun update(store: Store, id: String, change: (JSONObject) -> Unit) = store.update { s ->
        val a = all(s)
        val o = a.optJSONObject(id) ?: JSONObject()
        change(o)
        a.put(id, o)
        s.copy(extras = s.extras + (KEY to a.toString()))
    }

    fun stop(store: Store, id: String) = store.update { s ->
        val a = all(s); a.remove(id)
        s.copy(extras = s.extras + (KEY to a.toString()))
    }

    /** Turns [id] on with [settings]; for chat-like places everything already here counts as sent. */
    fun start(store: Store, id: String, settings: Map<String, String>) {
        val place = places.firstOrNull { it.id == id } ?: return
        val existing = if (place.pastToo) emptyList() else Exports.books(store.snapshot).flatMap { (_, items) -> items.map { it.clip.id } }
        update(store, id) { o ->
            for (k in o.keys().asSequence().toList()) o.remove(k)
            o.put("on", true)
            settings.forEach { (k, v) -> o.put(k, v) }
            o.put("sent", JSONArray(existing))
        }
        // The webhook starts from now: each book's state as it is, so only changes go.
        if (id == Webhook.ID) Webhook.baseline(store)
    }

    private fun JSONObject.sent(): MutableSet<String> = optJSONArray("sent")?.let { a -> (0 until a.length()).mapTo(LinkedHashSet()) { a.optString(it) } } ?: LinkedHashSet()

    // ---- the text of a highlight ----

    private fun isNote(i: Highlights.Item) = KoHighlightSync.isNote(i.clip.id)
    private fun place(i: Highlights.Item) = listOfNotNull(i.clip.tag, i.clip.chapter, i.clip.page?.let { "p. $it" }, i.clip.percent?.let { "${Math.round(it * 100)}%" }).joinToString(" · ").ifBlank { null }
    private fun byLine(b: Book) = listOfNotNull(b.displayTitle, b.author).joinToString(" — ")
    private fun day(sec: Long) = java.time.Instant.ofEpochSecond(sec).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()

    private fun plain(b: Book, i: Highlights.Item): String = buildString {
        if (isNote(i)) append("📝 ").append(i.clip.text.trim()) else append("“").append(i.clip.text.trim()).append("”")
        i.clip.note?.takeIf { it.isNotBlank() && !isNote(i) }?.let { append("\n\nNote: ").append(it.trim()) }
        append("\n\n— ").append(byLine(b))
        place(i)?.let { append(" (").append(it).append(")") }
    }

    // ---- sending ----

    class Fail(message: String) : Exception(message)

    private fun ok(r: io.github.prithirajn.readync.net.HttpResponse, what: String): io.github.prithirajn.readync.net.HttpResponse {
        if (r.code == 401 || r.code == 403) throw Fail("$what didn't accept the token (HTTP ${r.code})")
        if (r.code == 429) throw io.github.prithirajn.readync.net.BusyException("$what asked to slow down; the rest go next sync")
        if (!r.ok) throw Fail("$what answered HTTP ${r.code}" + (r.body.take(160).takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""))
        return r
    }

    /** How many highlights a place takes a sync (the rest wait), so a first export doesn't flood it. */
    private const val PER_SYNC = 60

    /** Sends each new highlight to [id] with [send] (a book and its new items at a time); remembers each as it goes. */
    private fun each(store: Store, id: String, send: (o: JSONObject, b: Book, items: List<Highlights.Item>) -> Unit) {
        val o = of(store.snapshot, id) ?: return
        val sent = o.sent()
        var budget = PER_SYNC
        for ((b, items) in Exports.books(store.snapshot)) {
            if (budget <= 0) break
            val todo = items.filter { it.clip.id !in sent }.take(budget)
            if (todo.isEmpty()) continue
            send(of(store.snapshot, id) ?: return, b, todo)
            budget -= todo.size
            sent += todo.map { it.clip.id }
            update(store, id) { it.put("sent", JSONArray(sent.toList())) }
        }
    }

    private fun bookKey(o: JSONObject, b: Book): String? = o.optJSONObject("books")?.optString(b.document)?.ifBlank { null }
    private fun keepBook(store: Store, id: String, b: Book, key: String) = update(store, id) { o -> o.put("books", (o.optJSONObject("books") ?: JSONObject()).put(b.document, key)) }

    private fun webhook(store: Store) = Webhook.run(store, io.github.prithirajn.readync.BuildConfig.VERSION_NAME)

    private fun telegram(store: Store) = each(store, "telegram") { o, b, items ->
        val token = o.optString("token"); val chat = o.optString("chat")
        for (i in items) {
            ok(Http.request("POST", "https://api.telegram.org/bot$token/sendMessage", mapOf("Content-Type" to "application/json"),
                JSONObject().put("chat_id", chat).put("text", plain(b, i).take(4000)).put("disable_web_page_preview", true).toString()), "Telegram")
            Thread.sleep(1100) // Telegram takes about one message a second per chat.
        }
    }

    private fun discord(store: Store) = each(store, "discord") { o, b, items ->
        val url = o.optString("url")
        for (i in items) {
            val embed = JSONObject().put("description", (if (isNote(i)) i.clip.text else "“${i.clip.text.trim()}”" + (i.clip.note?.takeIf { it.isNotBlank() }?.let { "\n\n**Note:** $it" } ?: "")).take(4000))
                .put("author", JSONObject().put("name", byLine(b).take(250))).put("footer", JSONObject().put("text", listOfNotNull(place(i), i.from).joinToString(" · ").take(200)))
                .put("timestamp", java.time.Instant.ofEpochSecond(i.clip.createdAt).toString()).put("color", 0xE5A00D)
            ok(Http.request("POST", url, mapOf("Content-Type" to "application/json"), JSONObject().put("username", "Readync").put("embeds", JSONArray().put(embed)).toString()), "Discord")
            Thread.sleep(600)
        }
    }

    /** Each book's new highlights to Screvi; a book in Screvi's trash is skipped (and said), the others still go. */
    private fun screvi(store: Store) {
        val o = of(store.snapshot, Screvi.ID) ?: return
        val key = o.optString("key").ifBlank { null } ?: throw Fail("Link Screvi again")
        val sent = o.sent()
        var budget = PER_SYNC
        val trashed = ArrayList<String>()
        for ((b, items) in Exports.books(store.snapshot)) {
            if (budget <= 0) break
            val todo = items.filter { it.clip.id !in sent }.take(budget)
            if (todo.isEmpty()) continue
            try {
                Screvi.send(key, b, todo)
            } catch (e: Fail) {
                if (e.message?.contains("trash") == true) { trashed += e.message ?: ""; continue }
                throw e
            }
            budget -= todo.size
            sent += todo.map { it.clip.id }
            update(store, Screvi.ID) { it.put("sent", JSONArray(sent.toList())) }
        }
        if (trashed.isNotEmpty()) throw Fail(trashed.first() + if (trashed.size > 1) " (and ${trashed.size - 1} more)" else "")
    }

    private fun tana(store: Store) = each(store, "tana") { o, b, items ->
        val children = JSONArray()
        for (i in items) {
            val node = JSONObject().put("name", i.clip.text.trim().take(3000))
            val sub = JSONArray()
            i.clip.note?.takeIf { it.isNotBlank() && !isNote(i) }?.let { sub.put(JSONObject().put("name", "Note: $it")) }
            place(i)?.let { sub.put(JSONObject().put("name", it)) }
            if (sub.length() > 0) node.put("children", sub)
            children.put(node)
        }
        val body = JSONObject().put("targetNodeId", "INBOX").put("nodes", JSONArray().put(JSONObject().put("name", "Highlights: ${byLine(b)}").put("children", children)))
        ok(Http.request("POST", "https://europe-west1-tagr-prod.cloudfunctions.net/addToNodeV2", mapOf("Authorization" to "Bearer ${o.optString("token")}", "Content-Type" to "application/json"), body.toString()), "Tana")
    }

    private fun zotero(store: Store) = each(store, "zotero") { o, b, items ->
        val base = "https://api.zotero.org/users/${o.optString("user")}"
        val h = mapOf("Zotero-API-Key" to o.optString("key"), "Zotero-API-Version" to "3", "Content-Type" to "application/json")
        val parent = bookKey(o, b) ?: run {
            // The book's item, found by title, else made.
            val found = jsonArrayOrNull(ok(Http.request("GET", "$base/items/top?q=${Http.enc(b.displayTitle.take(80))}&qmode=titleCreatorYear&limit=5&format=json", h), "Zotero").body)
                ?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }?.firstOrNull { it.optJSONObject("data")?.optString("title")?.equals(b.displayTitle, true) == true }?.optString("key")
            val key = found ?: run {
                val item = JSONObject().put("itemType", "book").put("title", b.displayTitle)
                    .put("creators", JSONArray().apply { b.author?.split(Regex(",\\s*| & | and ")).orEmpty().filter { it.isNotBlank() }.take(5).forEach { put(JSONObject().put("creatorType", "author").put("name", it.trim())) } })
                b.isbn?.let { item.put("ISBN", it) }
                val r = JSONObject(ok(Http.request("POST", "$base/items", h, JSONArray().put(item).toString()), "Zotero").body)
                r.optJSONObject("successful")?.optJSONObject("0")?.optString("key") ?: r.optJSONObject("success")?.optString("0") ?: throw Fail("Zotero didn't make the book's item")
            }
            keepBook(store, "zotero", b, key); key
        }
        val notes = JSONArray()
        for (i in items) {
            val html = buildString {
                append("<blockquote>").append(escape(i.clip.text.trim())).append("</blockquote>")
                i.clip.note?.takeIf { it.isNotBlank() && !isNote(i) }?.let { append("<p>").append(escape(it)).append("</p>") }
                place(i)?.let { append("<p><em>").append(escape(it)).append("</em></p>") }
            }
            notes.put(JSONObject().put("itemType", "note").put("parentItem", parent).put("note", html).put("tags", JSONArray().put(JSONObject().put("tag", "Readync"))))
        }
        ok(Http.request("POST", "$base/items", h, notes.toString()), "Zotero")
    }

    private fun reflect(store: Store) = each(store, "reflect") { o, b, items ->
        for (i in items) {
            val text = (if (isNote(i)) i.clip.text.trim() else "“${i.clip.text.trim()}” — ${byLine(b)}") + (i.clip.note?.takeIf { it.isNotBlank() && !isNote(i) }?.let { " (note: $it)" } ?: "")
            ok(Http.request("PUT", "https://reflect.app/api/graphs/${o.optString("graph")}/daily-notes", mapOf("Authorization" to "Bearer ${o.optString("token")}", "Content-Type" to "application/json"),
                JSONObject().put("date", day(System.currentTimeMillis() / 1000)).put("text", text.take(3000)).put("transform_type", "list-append").put("list_name", "Highlights").toString()), "Reflect")
        }
    }

    private fun mem(store: Store) = each(store, "mem") { o, b, items ->
        val first = bookKey(o, b) == null
        val md = buildString {
            append("# ").append(if (first) "Highlights: " else "More from ").append(byLine(b)).append("\n\n")
            for (i in items) {
                append("> ").append(i.clip.text.trim().replace("\n", "\n> ")).append("\n")
                i.clip.note?.takeIf { it.isNotBlank() && !isNote(i) }?.let { append("\n").append(it.trim()).append("\n") }
                place(i)?.let { append("\n_").append(it).append("_\n") }
                append("\n")
            }
            append("#readync #highlights")
        }
        ok(Http.request("POST", "https://api.mem.ai/v2/notes", mapOf("Authorization" to "Bearer ${o.optString("key")}", "Content-Type" to "application/json"), JSONObject().put("content", md).toString()), "Mem")
        if (first) keepBook(store, "mem", b, "1")
    }

    private fun roam(store: Store) = each(store, "roam") { o, b, items ->
        val url = "https://api.roamresearch.com/api/graph/${Http.enc(o.optString("graph"))}/write"
        val h = mapOf("X-Authorization" to "Bearer ${o.optString("token")}", "Content-Type" to "application/json", "Accept" to "application/json")
        val page = "${b.displayTitle} (highlights)"
        if (bookKey(o, b) == null) {
            // The page made once (Roam answers an error when it's there already, which is fine).
            Http.request("POST", url, h, JSONObject().put("action", "create-page").put("page", JSONObject().put("title", page)).toString())
            keepBook(store, "roam", b, page)
        }
        for (i in items) {
            val uid = "rdy" + Integer.toHexString(i.clip.id.hashCode()).padStart(8, '0')
            val text = (if (isNote(i)) i.clip.text.trim() else "> ${i.clip.text.trim()}") + (place(i)?.let { " ($it)" } ?: "")
            ok(Http.request("POST", url, h, JSONObject().put("action", "create-block").put("location", JSONObject().put("page-title", page).put("order", "last"))
                .put("block", JSONObject().put("string", text.take(5000)).put("uid", uid)).toString()), "Roam")
            i.clip.note?.takeIf { it.isNotBlank() && !isNote(i) }?.let { n ->
                ok(Http.request("POST", url, h, JSONObject().put("action", "create-block").put("location", JSONObject().put("parent-uid", uid).put("order", "last"))
                    .put("block", JSONObject().put("string", n.take(5000))).toString()), "Roam")
            }
        }
    }

    /** Google Docs, with a token for its scope from the app (Play services); null when not signed in for it. */
    @Volatile var googleToken: (() -> String?)? = null

    private fun gdocs(store: Store) = each(store, "gdocs") { o, b, items ->
        val token = googleToken?.invoke() ?: throw Fail("Google wants you to allow Google Docs again: tap Connect")
        val h = mapOf("Authorization" to "Bearer $token", "Content-Type" to "application/json")
        val doc = bookKey(o, b) ?: run {
            val r = JSONObject(ok(Http.request("POST", "https://docs.googleapis.com/v1/documents", h, JSONObject().put("title", "${b.displayTitle} — highlights").toString()), "Google Docs").body)
            val id = r.optString("documentId").ifBlank { throw Fail("Google Docs didn't make the document") }
            keepBook(store, "gdocs", b, id)
            // Its heading.
            insert(h, id, byLine(b) + "\n\n")
            id
        }
        val text = items.joinToString("") { i ->
            buildString {
                append(if (isNote(i)) "Note: " else "“").append(i.clip.text.trim()).append(if (isNote(i)) "" else "”").append("\n")
                i.clip.note?.takeIf { it.isNotBlank() && !isNote(i) }?.let { append("Note: ").append(it.trim()).append("\n") }
                place(i)?.let { append(it).append("\n") }
                append("\n")
            }
        }
        insert(h, doc, text)
    }

    private fun insert(h: Map<String, String>, doc: String, text: String) {
        val body = JSONObject().put("requests", JSONArray().put(JSONObject().put("insertText", JSONObject().put("text", text).put("endOfSegmentLocation", JSONObject()))))
        ok(Http.request("POST", "https://docs.googleapis.com/v1/documents/$doc:batchUpdate", h, body.toString()), "Google Docs")
    }

    // ---- AnkiDroid ----

    /**
     * One flashcard. With a note, the note is what you're asked and the passage is the answer; without
     * one, the passage is, and the answer is where it's from. [deck]: the book's own, inside "Readync".
     */
    data class AnkiCard(val front: String, val back: String, val book: String, val deck: String, val coverUrl: String?, val tags: Set<String>)

    /** Adds a card through AnkiDroid's own API (set by the app); false when it can't. */
    @Volatile var ankiAdd: ((AnkiCard) -> Boolean)? = null

    /** The book's deck: "Readync::Title". Anki nests decks at "::" and doesn't take quotes in a name. */
    internal fun ankiDeck(b: Book): String =
        "Readync::" + b.displayTitle.replace(Regex(":{2,}"), ":").replace('"', '\'').replace(Regex("\\s+"), " ").trim().trim(':').take(90).trim().ifEmpty { "Untitled" }

    internal fun ankiCard(b: Book, i: Highlights.Item): AnkiCard {
        fun html(x: String) = escape(x.trim()).replace("\n", "<br>")
        val passage = html(i.clip.text)
        val note = i.clip.note?.takeIf { it.isNotBlank() }?.let(::html)
        val book = buildString {
            append("<b>").append(escape(b.displayTitle)).append("</b>")
            b.author?.let { append("<br>").append(escape(it)) }
            place(i)?.let { append("<br><small>").append(escape(it)).append("</small>") }
        }
        return AnkiCard(note ?: passage, if (note != null) passage else "", book, ankiDeck(b), b.coverUrl?.takeIf { it.startsWith("http") || it.startsWith("file:") },
            setOf("readync", b.displayTitle.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "_").trim('_').take(40)))
    }

    private fun anki(store: Store) = each(store, "anki") { _, b, items ->
        val add = ankiAdd ?: throw Fail("AnkiDroid isn't reachable: is it installed, and is Readync allowed to add cards?")
        for (i in items) {
            if (isNote(i)) continue
            if (!add(ankiCard(b, i))) throw Fail("AnkiDroid didn't take the card: allow Readync in AnkiDroid's settings (Advanced › AnkiDroid API)")
        }
    }

    // ---- Logseq ----

    private const val BEGIN = "- ## Highlights (Readync)"
    private const val END = "- <!-- end of Readync highlights -->"

    internal fun logseqPage(b: Book, items: List<Highlights.Item>, old: String?): String {
        val part = buildString {
            append(BEGIN).append("\n")
            for (i in items) {
                append("\t- ")
                append(if (isNote(i)) i.clip.text.trim().replace("\n", " ") else "#+BEGIN_QUOTE\n\t  ${i.clip.text.trim().replace("\n", "\n\t  ")}\n\t  #+END_QUOTE")
                append("\n")
                place(i)?.let { append("\t  place:: ").append(it).append("\n") }
                append("\t  added:: [[").append(day(i.clip.createdAt)).append("]]\n")
                i.clip.note?.takeIf { it.isNotBlank() && !isNote(i) }?.let { append("\t\t- ").append(it.trim().replace("\n", " ")).append("\n") }
            }
            append(END).append("\n")
        }
        val head = "title:: ${b.displayTitle}\n" + (b.author?.let { "author:: [[${it.replace(",", "]], [[")}]]\n" } ?: "") + "type:: [[book]]\n\n"
        if (old == null || BEGIN !in old) return (old?.trimEnd()?.plus("\n\n") ?: head) + part
        return old.substringBefore(BEGIN) + part + old.substringAfter(END, "").trimStart('\n').let { if (it.isEmpty()) "" else "\n$it" }
    }

    private fun logseq(store: Store) {
        val o = of(store.snapshot, "logseq") ?: return
        val folder = o.optString("folder").ifBlank { return }
        val read = Exports.readNote ?: return
        val write = Exports.writeNote ?: throw Fail("Folder access isn't available")
        val hashes = o.optJSONObject("hashes") ?: JSONObject()
        for ((b, items) in Exports.books(store.snapshot)) {
            val name = Exports.noteName(b)
            val hash = Integer.toHexString((items.joinToString("|") { it.clip.id + it.clip.text + it.clip.note }).hashCode())
            if (hashes.optString(b.document) == hash) continue
            if (!write(folder, name, logseqPage(b, items, read(folder, name)))) throw Fail("Couldn't write “$name” in that folder; pick it again.")
            hashes.put(b.document, hash)
        }
        update(store, "logseq") { it.put("hashes", hashes) }
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun jsonArrayOrNull(s: String) = runCatching { JSONArray(s) }.getOrNull()

    // ---- all of them ----

    private val jobs: Map<String, (Store) -> Unit> = mapOf(
        "anki" to ::anki, "logseq" to ::logseq, "webhook" to ::webhook, "telegram" to ::telegram, "discord" to ::discord,
        Screvi.ID to ::screvi, "tana" to ::tana, "zotero" to ::zotero, "reflect" to ::reflect, "mem" to ::mem, "roam" to ::roam, "gdocs" to ::gdocs,
    )

    /** Each place that's on brought up to date; each one's problem kept on it (and the others carry on). */
    fun run(store: Store) {
        for ((id, job) in jobs) {
            if (!on(store.snapshot, id)) continue
            // Places on the phone itself (AnkiDroid, a Logseq folder) from this phone; the rest from the posting phone only.
            if (id != "anki" && id != "logseq" && !PostingDevice.isThis(store.snapshot)) continue
            val r = runCatching { job(store) }
            update(store, id) { o ->
                r.fold({ o.remove("error"); o.put("okAt", System.currentTimeMillis() / 1000) }, { e -> o.put("error", e.message ?: "Couldn't send") })
            }
        }
    }

    /** How many have gone to [id]. */
    fun sentCount(s: Snapshot, id: String) = if (id == Webhook.ID) of(s, id)?.optInt("delivered") ?: 0 else of(s, id)?.optJSONArray("sent")?.length() ?: 0

    // ---- files ----

    /** Every highlight as one Markdown file, a section per book. */
    fun markdownFile(s: Snapshot): String = buildString {
        append("# My highlights\n\n_Exported from Readync, ").append(day(System.currentTimeMillis() / 1000)).append("_\n\n")
        for ((b, items) in Exports.books(s)) {
            append("## ").append(b.displayTitle).append("\n")
            b.author?.let { append("*").append(it).append("*\n") }
            append("\n")
            for (i in items) {
                if (isNote(i)) append("📝 ").append(i.clip.text.trim()).append("\n") else append("> ").append(i.clip.text.trim().replace("\n", "\n> ")).append("\n")
                i.clip.note?.takeIf { it.isNotBlank() && !isNote(i) }?.let { append("\n**Note:** ").append(it.trim()).append("\n") }
                append("\n<sub>").append(listOfNotNull(place(i), i.from, day(i.clip.createdAt)).joinToString(" · ")).append("</sub>\n\n")
            }
        }
    }

    /** Every highlight as CSV (one row each), with a header row. */
    fun csvFile(s: Snapshot): String = buildString {
        fun q(v: Any?) = "\"" + (v?.toString() ?: "").replace("\"", "\"\"") + "\""
        append("Title,Author,ISBN,Type,Text,Note,Chapter,Page,Percent,Source,Date\n")
        for ((b, items) in Exports.books(s)) for (i in items) {
            append(listOf(b.displayTitle, b.author, b.isbn, if (isNote(i)) "note" else "highlight", i.clip.text.trim(), i.clip.note, i.clip.chapter, i.clip.page,
                i.clip.percent?.let { Math.round(it * 100) }, i.from, day(i.clip.createdAt)).joinToString(",") { q(it) }).append("\n")
        }
    }

    /** Every highlight as a Kindle "My Clippings.txt", which many highlight tools import. */
    fun clippingsFile(s: Snapshot): String = buildString {
        val fmt = java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy HH:mm:ss", java.util.Locale.ENGLISH)
        for ((b, items) in Exports.books(s)) for (i in items) {
            append(b.displayTitle).append(b.author?.let { " ($it)" } ?: "").append("\r\n")
            append("- Your ").append(if (isNote(i)) "Note" else "Highlight")
            i.clip.page?.let { append(" on page ").append(it) }
            append(" | Added on ").append(fmt.format(java.time.Instant.ofEpochSecond(i.clip.createdAt).atZone(java.time.ZoneId.systemDefault()))).append("\r\n\r\n")
            append(i.clip.text.trim()).append("\r\n==========\r\n")
            i.clip.note?.takeIf { it.isNotBlank() && !isNote(i) }?.let { n ->
                append(b.displayTitle).append(b.author?.let { " ($it)" } ?: "").append("\r\n- Your Note")
                i.clip.page?.let { append(" on page ").append(it) }
                append(" | Added on ").append(fmt.format(java.time.Instant.ofEpochSecond(i.clip.createdAt).atZone(java.time.ZoneId.systemDefault()))).append("\r\n\r\n")
                append(n.trim()).append("\r\n==========\r\n")
            }
        }
    }
}
