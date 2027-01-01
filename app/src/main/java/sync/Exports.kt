package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.reviewText
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.net.Http
import org.json.JSONArray
import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("([0-9a-fA-F]{32})|([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})")
private val RX_2 = Regex("""[\\/:*?"<>|#^\[\]]""")
private val RX_3 = Regex("\\s+")

/**
 * Your highlights, quotes and notes, from every source, kept in the apps you collect them in:
 *
 * - Readwise: each one sent once through its API (it adds them to your library and its daily review).
 * - Notion: a page per book under a page you choose, the new ones added to it as they come.
 * - Obsidian: a Markdown note per book in a folder of your vault, written again whenever the book's
 *   highlights change; anything you write outside Readync's part of the note is kept.
 *
 * After each sync, from every book (ones held back left out). Readwise and Notion get each
 * highlight once (later edits stay here); Obsidian always has them as they are now.
 */
object Exports {
    var readwise = "https://readwise.io/api/v2"
    var notion = "https://api.notion.com/v1"
    private const val NOTION_VERSION = "2022-06-28"

    /** Notion pages made or added to per sync, so a big first export is spread over a few. */
    private const val NOTION_BOOKS_PER_SYNC = 8

    /** [gone]: what was to be written is no longer there (deleted, in the bin, or not shared with the integration). */
    class ExportException(message: String, val code: Int = 0, val gone: Boolean = false) : Exception(message)

    /** The web novels as of this run, so a highlight can name its chapter (and link it). */
    @Volatile internal var webNovels: Map<String, io.github.prithirajn.readync.data.WebNovel> = emptyMap()

    internal fun chapterOf(c: io.github.prithirajn.readync.source.Clipping): io.github.prithirajn.readync.source.WebChapter? =
        runCatching { io.github.prithirajn.readync.source.WebChapters.forClip(webNovels[c.document], c) }.getOrNull()

    /** The chapter as written beside a highlight: a web novel's from its site, else the reader's own heading. */
    internal fun chapterName(c: io.github.prithirajn.readync.source.Clipping): String? =
        chapterOf(c)?.let { io.github.prithirajn.readync.source.WebChapters.label(it) } ?: c.chapter?.takeIf { it.isNotBlank() }

    /** Each book here with its highlights and notes, in reading order (where in the book, then when). */
    fun books(s: Snapshot): List<Pair<Book, List<Highlights.Item>>> =
        s.books.values.filter { !it.held }.mapNotNull { b ->
            // A handwritten note goes out only once you've marked it to send (its words checked).
            val items = Highlights.forBook(s, b.document).filter { it.clip.text.isNotBlank() &&
                !(io.github.prithirajn.readync.source.KoPencil.isNote(it.clip.id) && SpoilerCheck.blocked(s, it.clip.id)) }
            // KOReader plugins' labels go along as you chose (and in the form you see them), or not at all.
            val labels = io.github.prithirajn.readync.source.KoPluginPrefs.exportLabels(s.extras)
            if (items.isEmpty()) null
            else b to items.map { it.copy(clip = it.clip.copy(tag = if (labels) io.github.prithirajn.readync.source.KoPluginPrefs.shown(s.extras, it.clip.tag) else null)) }.sortedWith(compareBy<Highlights.Item> { it.clip.percent ?: 2.0 }.thenBy { it.clip.createdAt })
        }

    private fun isNote(id: String) = KoHighlightSync.isNote(id)

    private fun iso(sec: Long): String = java.time.Instant.ofEpochSecond(sec).toString()

    // ---- Readwise ----

    /** Whether [token] is a Readwise access token. */
    fun readwiseCheck(token: String): Boolean {
        val r = Http.request("GET", "$readwise/auth/", mapOf("Authorization" to "Token ${token.trim()}"), timeoutMs = 20_000)
        return r.code == 204 || r.ok
    }

    /** One highlight as Readwise takes it. */
    internal fun readwiseItem(b: Book, i: Highlights.Item): JSONObject {
        val c = i.clip
        val note = isNote(c.id)
        val o = JSONObject()
            .put("text", c.text.trim().take(8191))
            .put("title", b.displayTitle.take(511))
            .put("source_type", "readync")
            .put("category", "books")
        b.author?.let { o.put("author", it.take(1024)) }
        b.coverUrl?.let { o.put("image_url", it) }
        // A note on a bookmark has no passage: the note is the highlight, marked as such.
        if (note) o.put("note", "(a note on a bookmark)")
        else c.note?.takeIf { it.isNotBlank() }?.let { o.put("note", it.trim().take(8191)) }
        val page = c.pageIn(b.pageCount)
        when {
            page != null -> o.put("location", page).put("location_type", "page")
            c.percent != null -> o.put("location", Math.round(c.percent * 1000).toInt()).put("location_type", "order")
        }
        if (c.createdAt > 0) o.put("highlighted_at", iso(c.createdAt))
        // A web novel's highlight opens its chapter on the story's site.
        chapterOf(c)?.let { o.put("highlight_url", it.url) }
        return o
    }

    // ---- Readwise's highlights brought back (23 Dec) ----

    /** Extras: "1" when highlights come back from Readwise; the export cursor (an ISO time) and when it last ran (ms). */
    const val RW_IN = "readwise.in"
    private const val RW_CURSOR = "readwise.inCursor"
    private const val RW_AT = "readwise.inAt"

    fun readwiseInOn(s: Snapshot) = s.extras[RW_IN] == "1" && s.readwiseToken != null

    /**
     * Highlights in your Readwise account (Kindle, Apple Books, Kobo, paper books…) onto the matching
     * books here, through its export (/api/v2/export, after crosspoint-sync's readwise.ts fan-in):
     * only what changed since the last run, every 6 hours. Books not in the library aren't added;
     * Readync's and CrossPoint's own highlights there aren't brought back, nor a passage the book
     * already has. They come in as already on Readwise, so never sent there again. Returns how many came.
     */
    internal fun pullReadwise(store: Store, force: Boolean = false): Int {
        val s0 = store.snapshot
        val token = s0.readwiseToken ?: return 0
        if (!readwiseInOn(s0)) return 0
        val now = System.currentTimeMillis()
        if (!force && now - (s0.extras[RW_AT]?.toLongOrNull() ?: 0L) < 6 * 3600_000L) return 0
        val started = java.time.Instant.now().toString()
        val found = ArrayList<io.github.prithirajn.readync.source.Clipping>()
        var cursor: String? = null
        val after = s0.extras[RW_CURSOR]
        val books = s0.books.values.filter { it.title != null }
        // Passages each book already has, to bring none twice (the Kindle source, Readwise's own copy).
        val have = HashMap<String, HashSet<String>>()
        fun norm(t: String) = t.lowercase().replace(RX_3, " ").trim().take(200)
        (s0.cpClips + s0.paperClips + s0.kindleClips + s0.libbyClips + s0.hooplaClips + s0.everandClips + s0.moonClips + s0.historyClips + s0.koClips)
            .forEach { have.getOrPut(it.document) { HashSet() } += norm(it.text) }
        for (page in 0 until 50) {
            val q = listOfNotNull(after?.let { "updatedAfter=" + Http.enc(it) }, cursor?.let { "pageCursor=" + Http.enc(it) }).joinToString("&")
            val r = Http.request("GET", "$readwise/export/" + (if (q.isEmpty()) "" else "?$q"), mapOf("Authorization" to "Token $token"), timeoutMs = 60_000)
            if (r.code == 401 || r.code == 403) throw ExportException("Readwise didn't accept the token; paste a new one.")
            if (r.code == 429) break // the rest next time
            if (!r.ok) throw ExportException("Readwise answered HTTP ${r.code}")
            val o = runCatching { JSONObject(r.body) }.getOrNull() ?: break
            val results = o.optJSONArray("results") ?: JSONArray()
            for (i in 0 until results.length()) {
                val rb = results.optJSONObject(i) ?: continue
                if (rb.optString("category") != "books") continue
                // Sent there by Readync or by the CrossPoint server: already here.
                val source = rb.optString("source").lowercase()
                if (source == "readync" || source.contains("crosspoint")) continue
                val title = rb.optString("readable_title").ifBlank { rb.optString("title") }.takeIf { it.isNotBlank() } ?: continue
                val author = rb.optString("author").takeIf { it.isNotBlank() && it != "null" }
                val book = books.firstOrNull { Matcher.sameBook(title, author, it.title!!, it.author) } ?: continue
                val hs = rb.optJSONArray("highlights") ?: continue
                for (j in 0 until hs.length()) {
                    val h = hs.optJSONObject(j) ?: continue
                    if (h.optBoolean("is_deleted")) continue
                    val text = h.optString("text").trim().takeIf { it.isNotEmpty() } ?: continue
                    val id = "rw:" + h.opt("id")
                    if (!have.getOrPut(book.document) { HashSet() }.add(norm(text))) continue
                    val at = runCatching { java.time.Instant.parse(h.optString("highlighted_at").ifBlank { h.optString("created_at") }).epochSecond }.getOrDefault(now / 1000)
                    found += io.github.prithirajn.readync.source.Clipping(
                        id = id, document = book.document, text = text,
                        note = h.optString("note").trim().takeIf { it.isNotEmpty() && it != "null" },
                        chapter = null, createdAt = at,
                    )
                }
            }
            cursor = o.optString("nextPageCursor").takeIf { it.isNotBlank() && it != "null" } ?: break
        }
        store.update { s ->
            val ids = s.historyClips.map { it.id }.toSet()
            val add = found.filter { it.id !in ids }
            s.copy(
                historyClips = s.historyClips + add,
                readwiseDone = s.readwiseDone + add.map { it.id },
                extras = s.extras + (RW_CURSOR to started) + (RW_AT to now.toString()),
            )
        }
        return found.size
    }

    private fun pushReadwise(store: Store) {
        runCatching { pullReadwise(store) }.onFailure { if (it is ExportException) throw it }
        val s = store.snapshot
        val token = s.readwiseToken ?: return
        // Readwise linked on the crosspoint-sync server too: it sends CrossPoint's own highlights there.
        val cpIds = if ("readwise" in s.serverLinked) s.cpClips.map { it.id }.toSet() else emptySet()
        // Books matched in Readwise Reader with its highlights on get them there, on the book's
        // document (the same Readwise account): sent here as well they'd show twice.
        val reader = s.service("readwise-reader").takeIf { it.linked && it.enabled && it.highlights && !it.needsReauth }
        fun inReader(b: Book) = reader != null &&
            s.link("readwise-reader", b.document)?.let { it.externalId != null && it.source != io.github.prithirajn.readync.data.LinkSource.NONE } == true
        val todo = books(s).filter { (b, _) -> !inReader(b) }
            .flatMap { (b, items) -> items.filter { it.clip.id !in s.readwiseDone && it.clip.id !in cpIds }.map { b to it } }
        if (todo.isEmpty()) return
        // In batches; each batch remembered as sent once Readwise has it.
        for (batch in todo.chunked(100)) {
            val body = JSONObject().put("highlights", JSONArray(batch.map { (b, i) -> readwiseItem(b, i) }))
            val r = Http.request(
                "POST", "$readwise/highlights/",
                mapOf("Authorization" to "Token $token", "Content-Type" to "application/json"),
                body = body.toString(), timeoutMs = 60_000,
            )
            if (r.code == 401 || r.code == 403) throw ExportException("Readwise didn't accept the token; paste a new one.")
            if (!r.ok) throw ExportException("Readwise answered HTTP ${r.code}")
            store.update { x -> x.copy(readwiseDone = x.readwiseDone + batch.map { it.second.clip.id }) }
        }
    }

    // ---- Notion ----

    /** The page id in a Notion link or id ("https://www.notion.so/Reading-1a2b…" -> "1a2b…"); null when there's none. */
    fun notionPageId(link: String): String? =
        RX_1
            .findAll(link.substringBefore('?')).lastOrNull()?.value?.replace("-", "")?.lowercase()

    internal fun notionCall(token: String, method: String, path: String, body: JSONObject? = null, version: String = NOTION_VERSION): JSONObject {
        fun ask() = Http.request(
            method, "$notion$path",
            mapOf("Authorization" to "Bearer $token", "Notion-Version" to version, "Content-Type" to "application/json"),
            body = body?.toString(), timeoutMs = 60_000,
        )
        var r = ask()
        // Too quick for Notion: it says how long to wait. Nothing was written, so it's asked again once.
        if (r.code == 429) {
            Thread.sleep((io.github.prithirajn.readync.net.BusyException.retryAfter(r) ?: 5L).coerceIn(1L, 30L) * 1000)
            r = ask()
        }
        val o = runCatching { JSONObject(r.body) }.getOrNull()
        if (!r.ok) {
            val msg = o?.optString("message")?.takeIf { it.isNotBlank() }
            throw ExportException(
                when {
                    r.code == 401 -> "Notion didn't accept that token. Copy it again from your connection's page."
                    r.code == 404 -> "Notion can't see that page. Open it on a computer, ⋯ › More › Connections, and add your connection."
                    r.code == 429 -> "Notion is busy; it carries on at the next sync."
                    else -> msg ?: "Notion answered HTTP ${r.code}"
                },
                r.code, r.code == 404 || r.code == 400 && msg != null && (msg.contains("archived", true) || msg.contains("trash", true)),
            )
        }
        return o ?: JSONObject()
    }

    /** Hands Notion a picture; its id, to be put on a page (it's thrown away in an hour if it isn't). */
    internal fun notionUpload(token: String, bytes: ByteArray, name: String, type: String, version: String): String {
        val id = notionCall(token, "POST", "/file_uploads", JSONObject().put("filename", name).put("content_type", type), version).optString("id").ifBlank { throw ExportException("Notion didn't take a picture") }
        val edge = "readync" + java.util.UUID.randomUUID().toString().replace("-", "")
        val body = "--$edge\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$name\"\r\nContent-Type: $type\r\n\r\n".toByteArray() + bytes + "\r\n--$edge--\r\n".toByteArray()
        val r = Http.request("POST", "$notion/file_uploads/$id/send", mapOf("Authorization" to "Bearer $token", "Notion-Version" to version, "Content-Type" to "multipart/form-data; boundary=$edge"), timeoutMs = 60_000, raw = body)
        if (!r.ok) throw ExportException(runCatching { JSONObject(r.body).optString("message") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Notion didn't take a picture (HTTP ${r.code})", r.code)
        return id
    }

    /** Whether the integration can reach the page books go under. Null when it can, else why not. */
    fun notionCheck(token: String, parent: String): String? =
        runCatching { notionCall(token.trim(), "GET", "/pages/$parent"); null }.getOrElse { it.message ?: "Couldn't reach Notion" }

    /** Whether [id] is a table's own page (a database), which the token can reach. */
    fun notionIsTable(token: String, id: String): Boolean = runCatching { notionCall(token.trim(), "GET", "/databases/$id") }.isSuccess

    internal fun rich(text: String, italic: Boolean = false, bold: Boolean = false, color: String? = null): JSONArray =
        // Notion takes at most 2000 characters a piece.
        JSONArray(text.chunked(2000).map { part ->
            JSONObject().put("type", "text").put("text", JSONObject().put("content", part))
                .put("annotations", JSONObject().put("italic", italic).put("bold", bold).put("color", color ?: "default"))
        })

    private fun block(type: String, content: JSONObject): JSONObject = JSONObject().put("object", "block").put("type", type).put(type, content)

    /** A highlight as Notion blocks: the passage as a quote, where and when under it, your note in a callout. */
    internal fun notionBlocks(b: Book, i: Highlights.Item): List<JSONObject> {
        val c = i.clip
        val out = ArrayList<JSONObject>()
        val day = if (c.createdAt > 0) java.time.Instant.ofEpochSecond(c.createdAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString() else null
        val where = listOfNotNull(c.tag, chapterName(c), HighlightPosition.label(c), day, i.from).joinToString(" · ")
        if (isNote(c.id)) {
            out += block("callout", JSONObject().put("rich_text", rich(c.text.trim())).put("icon", JSONObject().put("type", "emoji").put("emoji", "📝")))
        } else {
            out += block("quote", JSONObject().put("rich_text", rich(c.text.trim())))
            c.note?.takeIf { it.isNotBlank() }?.let { n ->
                out += block("callout", JSONObject().put("rich_text", rich(n.trim())).put("icon", JSONObject().put("type", "emoji").put("emoji", "💭")))
            }
        }
        if (where.isNotBlank()) out += block("paragraph", JSONObject().put("rich_text", rich(where, italic = true, color = "gray")))
        return out
    }

    /** The book's page under [parent]: its cover, author and series at the top. Returns its id. */
    private fun notionBookPage(token: String, parent: String, b: Book): String {
        val series = QuoteCardText.seriesOf(b.displayTitle)
        val head = listOfNotNull(b.author?.let { "by $it" }, series).joinToString(" · ")
        val page = JSONObject()
            .put("parent", JSONObject().put("page_id", parent))
            .put("icon", JSONObject().put("type", "emoji").put("emoji", "📖"))
            .put("properties", JSONObject().put("title", JSONObject().put("title", rich(b.displayTitle.take(1900)))))
        b.coverUrl?.takeIf { it.startsWith("https://") }?.let { page.put("cover", JSONObject().put("type", "external").put("external", JSONObject().put("url", it))) }
        val kids = ArrayList<JSONObject>()
        if (head.isNotBlank()) kids += block("paragraph", JSONObject().put("rich_text", rich(head, italic = true)))
        kids += block("divider", JSONObject())
        page.put("children", JSONArray(kids))
        return notionCall(token, "POST", "/pages", page).optString("id").takeIf { it.isNotBlank() } ?: throw ExportException("Notion didn't make the page")
    }

    /** With the live bookshelf on, highlights have a table of their own there; otherwise a page per book. */
    private fun pushNotionAll(store: Store) {
        if (NotionOwn.waiting(store.snapshot)) return
        if (NotionShelf.either(store.snapshot)) NotionShelf.push(store, runCatching { io.github.prithirajn.readync.source.SessionLog.load() }.getOrDefault(emptyList())) else pushNotion(store)
    }

    private fun pushNotion(store: Store) {
        val s = store.snapshot
        val token = s.notionToken ?: return
        val parent = s.notionParent ?: return
        var touched = 0
        for ((b, items) in books(s)) {
            val fresh = items.filter { it.clip.id !in store.snapshot.notionDone }
            if (fresh.isEmpty()) continue
            if (touched >= NOTION_BOOKS_PER_SYNC) break
            touched++
            var page = store.snapshot.notionPages[b.document]
            if (page == null) {
                page = notionBookPage(token, parent, b)
                val made = page
                store.update { it.copy(notionPages = it.notionPages + (b.document to made)) }
            }
            // At most 100 blocks a request: a few highlights at a time, each remembered once Notion has it.
            var batch = ArrayList<JSONObject>()
            var ids = ArrayList<String>()
            fun send() {
                if (batch.isEmpty()) return
                try {
                    notionCall(token, "PATCH", "/blocks/$page/children", JSONObject().put("children", JSONArray(batch)))
                } catch (e: ExportException) {
                    // The book's page was deleted in Notion: made again next time.
                    if (e.gone) store.update { it.copy(notionPages = it.notionPages - b.document) }
                    throw e
                }
                val done = ids.toList()
                store.update { it.copy(notionDone = it.notionDone + done) }
                batch = ArrayList(); ids = ArrayList()
            }
            for (i in fresh) {
                val blocks = notionBlocks(b, i)
                if (batch.size + blocks.size > 90) send()
                batch.addAll(blocks); ids += i.clip.id
            }
            send()
        }
    }

    // ---- Obsidian ----

    /** Reads and writes a note in the vault folder you picked (Android folder access): set up by the app. */
    @Volatile var readNote: ((folder: String, name: String) -> String?)? = null
    @Volatile var writeNote: ((folder: String, name: String, text: String) -> Boolean)? = null

    /** The folder in your vault, opened (Obsidian). */
    @Volatile var openVault: ((folder: String) -> NoteFolder)? = null

    const val START = "<!-- readync:start -->"
    const val END = "<!-- readync:end -->"
    /** The same with the bookshelf on: nothing to see in the note. */
    const val FROM = "<span id=\"readync\"></span>"
    const val TILL = "<span id=\"readync-end\"></span>"

    /** A safe file name for the book's note. */
    internal fun noteName(b: Book): String =
        safeName(b.displayTitle).take(120).ifEmpty { "Untitled" } + ".md"
    internal fun safeName(t: String): String = t.replace(RX_2, " ").replace(RX_3, " ").trim()

    internal fun yaml(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"").replace(RX_3, " ") + "\""

    /** Readync's part of the note: what the book is, then every highlight with its note, your rating and review. */
    internal fun noteBody(b: Book, items: List<Highlights.Item>): String = buildString {
        val series = QuoteCardText.seriesOf(b.displayTitle)
        appendLine("## ${QuoteCardText.short(b.displayTitle)}")
        appendLine(listOfNotNull(b.author?.let { "*by $it*" }, series, "${b.percent}% · ${b.status?.label ?: "Reading"}").joinToString(" · "))
        b.rating?.let { r -> appendLine(); appendLine("**My rating:** " + "⭐".repeat(r.toInt()) + (if (r % 1.0 >= 0.5) "½" else "") + " ($r/5)") }
        appendLine()
        if (items.isNotEmpty()) { appendLine("### Highlights"); appendLine() }
        for (i in items) {
            val c = i.clip
            val day = if (c.createdAt > 0) java.time.Instant.ofEpochSecond(c.createdAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString() else null
            val where = listOfNotNull(chapterOf(c)?.let { "[${io.github.prithirajn.readync.source.WebChapters.label(it).replace("]", ")")}](${it.url})" } ?: c.chapter?.takeIf { it.isNotBlank() }, HighlightPosition.label(c), day, c.tag).joinToString(" · ")
            if (isNote(c.id)) {
                appendLine("> [!note] Note" + (if (where.isNotBlank()) " · $where" else ""))
                c.text.trim().lines().forEach { appendLine("> $it") }
            } else {
                c.text.trim().lines().forEach { appendLine("> $it") }
                if (where.isNotBlank()) appendLine(">\n> — *$where*")
                c.note?.takeIf { it.isNotBlank() }?.let { n ->
                    appendLine()
                    appendLine("> [!quote]- My note")
                    n.trim().lines().forEach { appendLine("> $it") }
                }
            }
            appendLine()
        }
        b.reviewText?.let { r ->
            appendLine("### My review")
            appendLine()
            appendLine(r.trim())
            appendLine()
        }
    }

    /** The properties Readync fills in; any others on a note are yours and stay. */
    private val mine = setOf("title", "author", "series", "status", "progress", "rating", "cover", "highlights", "tags", "bar", "stars", "started", "finished", "last_read", "pages", "format", "reviewed", "readync_id", "series_number", "genre", "genres", "release", "published", "owned", "favourite", "shelves", "isbn", "time_read", "readers_rating", "pace", "moods", "tropes", "content_warnings")

    /** A note taken apart: each property with its lines, and what's under them. */
    internal fun apart(note: String): Pair<List<Pair<String, List<String>>>, String> {
        val lines = note.replace("\r\n", "\n").split('\n')
        val end = if (lines.first().trimEnd() == "---") (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" } else null
        end ?: return emptyList<Pair<String, List<String>>>() to note
        val out = ArrayList<Pair<String, MutableList<String>>>()
        for (l in lines.subList(1, end)) {
            if (l.isNotEmpty() && l[0] !in " \t-#" && ':' in l) out += l.substringBefore(':').trim().trim('"', '\'') to arrayListOf(l)
            else if (out.isNotEmpty()) out.last().second += l
        }
        return out to lines.drop(end + 1).joinToString("\n")
    }

    /** The tags on a note, written `[a, b]`, `a, b` or one to a line. */
    private fun tags(lines: List<String>): List<String> =
        (lines.first().substringAfter(':').trim().removeSurrounding("[", "]").split(',') + lines.drop(1).map { it.trim().removePrefix("-") }).map { it.trim().trim('"', '\'') }.filter { it.isNotEmpty() }

    /** The whole note: properties, Readync's part between its markers, and what you wrote yourself kept (text outside the markers, and properties and tags of your own). */
    internal fun note(b: Book, items: List<Highlights.Item>, old: String?, full: Snapshot? = null, cover: String? = null, sessions: List<io.github.prithirajn.readync.source.CrossPointClient.ReadingSession> = emptyList()): String {
        val (props, rest) = old?.let(::apart) ?: (emptyList<Pair<String, List<String>>>() to "")
        val front = buildString {
            appendLine("---")
            appendLine("title: " + yaml(if (full != null) ShelfData.title(b) else QuoteCardText.short(b.displayTitle)))
            b.author?.let { appendLine("author: " + yaml(it)) }
            if (full == null) QuoteCardText.seriesOf(b.displayTitle)?.let { appendLine("series: " + yaml(it)) }
            appendLine("status: " + yaml(b.status?.label ?: "Reading"))
            appendLine("progress: ${if (full != null) b.shownPercent else b.percent}")
            b.rating?.let { appendLine("rating: $it") }
            (cover ?: b.coverUrl)?.let { appendLine("cover: " + yaml(it)) }
            appendLine("highlights: ${items.size}")
            if (full != null) {
                for ((k, v) in ObsidianShelf.properties(full, b, sessions)) if (v != null) appendLine("$k: $v")
                for (k in ObsidianShelf.yours) if (props.none { it.first == k }) appendLine("$k: false")
            }
            appendLine("tags: [" + (listOf("readync", "books") + props.firstOrNull { it.first == "tags" }?.let { tags(it.second) }.orEmpty()).distinct().joinToString(", ") + "]")
            for ((k, lines) in props) if (k !in mine) lines.forEach { appendLine(it) }
            appendLine("---")
        }
        val part = if (full != null) "$FROM\n\n${ObsidianShelf.body(full, b, items, cover, sessions).trimEnd()}\n\n$TILL" else "$START\n${noteBody(b, items)}$END"
        // Either kind of marker may be there: the bookshelf may have been turned on or off since.
        val (first, last) = if (FROM in rest) FROM to TILL else START to END
        val a = rest.indexOf(first); val z = rest.indexOf(last, maxOf(a, 0))
        // A note of your own by that name: Readync's part goes under what you wrote.
        if (a < 0 || z < 0) return front + "\n" + rest.trim('\n').let { if (it.isBlank()) "" else "$it\n\n" } + part + "\n"
        return front + "\n" + rest.substring(0, a).trimStart('\n') + part + rest.substring(z + last.length).ifEmpty { "\n" }
    }

    // ---- all of them ----

    /** Asked for by hand: the Notion bookshelf filled to the end, where a sync does a stretch at a time. */
    fun finishShelf(store: Store) {
        if (!NotionShelf.either(store.snapshot) || !PostingDevice.isThis(store.snapshot) || "notion" in store.snapshot.exportErrors) return
        runCatching { NotionShelf.finish(store) { runCatching { io.github.prithirajn.readync.source.SessionLog.load() }.getOrDefault(emptyList()) } }
            .onFailure { e -> store.update { it.copy(exportErrors = it.exportErrors + ("notion" to (e.message ?: "Couldn't export"))) } }
    }

    /** Each set-up export brought up to date; each one's problem kept for its card (and the others carry on). */
    fun run(store: Store) {
        webNovels = store.snapshot.webNovels
        val jobs = listOf("readwise" to ::pushReadwise, "notion" to ::pushNotionAll, "obsidian" to { x: Store -> ObsidianShelf.push(x) { runCatching { io.github.prithirajn.readync.source.SessionLog.load() }.getOrDefault(emptyList()) } })
        for ((name, job) in jobs) {
            // Readwise and Notion get your highlights from one phone only (Obsidian writes to this phone's own vault).
            if (name != "obsidian" && !PostingDevice.isThis(store.snapshot)) continue
            val on = when (name) {
                "readwise" -> store.snapshot.readwiseToken != null
                "notion" -> store.snapshot.notionToken != null && store.snapshot.notionParent != null
                else -> store.snapshot.obsidianFolder != null
            }
            if (!on) continue
            val r = runCatching { job(store) }
            store.update { s ->
                r.fold(
                    { s.copy(exportErrors = s.exportErrors - name, exportOkAt = s.exportOkAt + (name to System.currentTimeMillis() / 1000)) },
                    { e -> s.copy(exportErrors = s.exportErrors + (name to (e.message ?: "Couldn't export"))) },
                )
            }
        }
        if (PostingDevice.isThis(store.snapshot)) runCatching { Calibre.run(store) }
        // The other places (AnkiDroid, Logseq, a webhook, Telegram, Discord, Tana, Zotero, Reflect, Mem, Roam, Google Docs).
        MoreExports.run(store)
    }
}

/** A book's own name and its series, from its title (as the share cards show them), for code outside the ui package. */
object QuoteCardText {
    fun short(t: String): String = io.github.prithirajn.readync.ui.QuoteCard.shortTitle(t)
    fun seriesOf(t: String): String? = io.github.prithirajn.readync.ui.QuoteCard.seriesLine(t)
}
