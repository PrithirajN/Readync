package io.github.prithirajn.readync.source

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Executors

// Patterns used inside functions, built once (not on every call).
private val RX_DAV_UNSAFE = Regex("""[\\:*?"<>|]""")

/**
 * KOReader over Wi-Fi with nothing installed on the reader (24 Dec), two of KOReader's own features
 * answered by Readync on this phone (port 8080, on your Wi-Fi or this phone's hotspot):
 *
 * - **Export highlights › XMNote** (plugins/exporter.koplugin/target/xmnote.lua): KOReader POSTs
 *   each book to `http://<phone>:8080/send` as JSON (title, author, readingStatus 2 reading /
 *   3 complete / 4 abandoned, readingStatusChangedDate, entries [{text, note, chapter, page, time}],
 *   fuzzyReadingDurations [{date ms, durationSeconds, position}]) and wants `{"code":200}` back.
 *   Each book becomes a KOReader-style settings file (see [sidecarOf]) read like the others.
 * - **Cloud storage › WebDAV** (plugins/cloudstorage.koplugin/providers/webdav.lua), which the
 *   statistics plugin's Cloud sync uses: PROPFIND to pick a folder, GET (with an ETag) and PUT (with
 *   If-Match: 412 when it's changed) to sync its statistics.sqlite3; MKCOL, DELETE. Files are kept
 *   under [davRoot]. "Upload file" in KOReader's cloud storage lands there too.
 *
 * Plain JVM (no Android) so it's tested on the desk.
 */
object KoWifi {
    const val PORT = 8080

    /** A book that came in from KOReader's XMNote export. */
    data class Book(val title: String, val author: String, val status: Int?, val statusAt: Long?, val sidecar: String, val days: Map<String, Pair<Long, Int>>, val entries: Int, val raw: JSONObject = JSONObject())

    /** Reads one XMNote export body. Days: "yyyy-MM-dd" (this phone's time zone) -> (seconds, last page). */
    fun book(json: JSONObject, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Book? {
        val title = json.optString("title").trim().takeIf { it.isNotEmpty() } ?: return null
        val author = json.optString("author").trim()
        val status = json.optInt("readingStatus", 0).takeIf { it in 2..4 }
        val statusAt = json.optLong("readingStatusChangedDate", 0L).takeIf { it > 0 }
        val days = HashMap<String, Pair<Long, Int>>()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = zone }
        json.optJSONArray("fuzzyReadingDurations")?.let { a ->
            for (i in 0 until a.length()) {
                val d = a.optJSONObject(i) ?: continue
                val at = d.optLong("date", 0L).takeIf { it > 0 } ?: continue
                val secs = d.optLong("durationSeconds", 0L)
                if (secs <= 0) continue
                val day = fmt.format(java.util.Date(at))
                val prev = days[day]
                days[day] = (secs + (prev?.first ?: 0)) to maxOf(d.optInt("position", 0), prev?.second ?: 0)
            }
        }
        val entries = json.optJSONArray("entries")
        return Book(title, author, status, statusAt, sidecarOf(json, zone), days, entries?.length() ?: 0, json)
    }

    /** The book as a KOReader settings file, from its XMNote export alone. */
    fun sidecarOf(json: JSONObject, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String = combined(json, null, zone)

    /**
     * The books in a file from KOReader's Json export (one book, or {"documents": [...]}), as
     * uploaded to Readync's WebDAV: each with entries carrying the highlight's style ("drawer"),
     * colour and place ("pn_xp", KOReader's xpointer in an EPUB).
     */
    fun exportDocs(text: String): List<JSONObject> = runCatching {
        val o = JSONObject(text)
        o.optJSONArray("documents")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
            ?: listOfNotNull(o.takeIf { it.has("entries") && it.optString("title").isNotBlank() })
    }.getOrDefault(emptyList())

    /** A book's key in Readync for both exports: its title and author. */
    fun keyOf(title: String, author: String) = "wifi:" + hash(title.trim().lowercase() + "|" + author.trim().lowercase()).take(16)

    /**
     * The book as a KOReader settings file (what [KoSidecar.parse] reads), from its XMNote export
     * ([xm]: status, finished date) and/or its Json export ([ex]: each highlight's style, colour and
     * place). A highlight in both is one (same time and text), with the Json one's style and place.
     * Without a place, a stand-in from its page, time and text keeps each highlight its own.
     */
    fun combined(xm: JSONObject?, ex: JSONObject?, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        val base = xm ?: ex ?: JSONObject()
        val out = StringBuilder("-- from KOReader's highlight export, received by Readync\nreturn {\n")
        val title = base.optString("title").trim()
        val author = base.optString("author").trim()
        out.append("    [\"doc_props\"] = {\n        [\"title\"] = ").append(lua(title)).append(",\n")
        if (author.isNotEmpty()) out.append("        [\"authors\"] = ").append(lua(author)).append(",\n")
        out.append("    },\n")
        ex?.optInt("number_of_pages", 0)?.takeIf { it > 0 }?.let { out.append("    [\"doc_pages\"] = ").append(it).append(",\n") }
        val dt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).apply { timeZone = zone }
        when (xm?.optInt("readingStatus", 0)) {
            3 -> {
                out.append("    [\"percent_finished\"] = 1,\n")
                out.append("    [\"summary\"] = {\n        [\"status\"] = \"complete\",\n")
                xm.optLong("readingStatusChangedDate", 0L).takeIf { it > 0 }?.let {
                    out.append("        [\"modified\"] = ").append(lua(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = zone }.format(java.util.Date(it * 1000)))).append(",\n")
                }
                out.append("    },\n")
            }
            4 -> out.append("    [\"summary\"] = {\n        [\"status\"] = \"abandoned\",\n    },\n")
        }
        // Each highlight once: by its time and text; the Json export's adds style, colour and place.
        val merged = LinkedHashMap<String, JSONObject>()
        fun idOf(e: JSONObject) = e.optLong("time", 0L).toString() + ":" + hash(e.optString("text").trim()).take(12)
        for (src in listOfNotNull(xm, ex)) {
            val a = src.optJSONArray("entries") ?: continue
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                if (e.optString("sort", "highlight") != "highlight" && e.optString("text").isBlank()) continue
                val id = idOf(e)
                val have = merged[id]
                if (have == null) merged[id] = JSONObject(e.toString())
                else for (k in listOf("drawer", "color", "pn_xp", "chapter", "note")) if (have.optString(k).isBlank() && e.optString(k).isNotBlank()) have.put(k, e.get(k))
            }
        }
        out.append("    [\"annotations\"] = {\n")
        var n = 0
        for (e in merged.values) {
            val text = e.optString("text").trim()
            val note = e.optString("note").trim()
            if (text.isEmpty() && note.isEmpty()) continue
            val time = e.optLong("time", 0L)
            val page = e.optInt("page", 0)
            n++
            out.append("        [").append(n).append("] = {\n")
            out.append("            [\"text\"] = ").append(lua(text.ifEmpty { note })).append(",\n")
            if (note.isNotEmpty() && text.isNotEmpty()) out.append("            [\"note\"] = ").append(lua(note)).append(",\n")
            e.optString("chapter").trim().takeIf { it.isNotEmpty() }?.let { out.append("            [\"chapter\"] = ").append(lua(it)).append(",\n") }
            if (page > 0) out.append("            [\"pageno\"] = ").append(page).append(",\n")
            if (time > 0) out.append("            [\"datetime\"] = ").append(lua(dt.format(java.util.Date(time * 1000)))).append(",\n")
            e.optString("drawer").takeIf { it.isNotBlank() }?.let { out.append("            [\"drawer\"] = ").append(lua(it)).append(",\n") }
            e.optString("color").takeIf { it.isNotBlank() }?.let { out.append("            [\"color\"] = ").append(lua(it)).append(",\n") }
            // Its place: KOReader's xpointer when the Json export gave it, else a stand-in.
            val xp = e.optString("pn_xp").takeIf { it.startsWith("/body") }
            out.append("            [\"pos0\"] = ").append(lua(xp ?: "xmnote:$page:$time:${hash(text).take(12)}")).append(",\n")
            if (xp != null) out.append("            [\"page\"] = ").append(lua(xp)).append(",\n")
            out.append("            [\"pos1\"] = \"\",\n")
            out.append("        },\n")
        }
        out.append("    },\n}\n")
        return out.toString()
    }

    private fun lua(s: String): String {
        val b = StringBuilder("\"")
        for (ch in s) when (ch) {
            '\\' -> b.append("\\\\")
            '"' -> b.append("\\\"")
            '\n' -> b.append("\\n")
            '\r' -> b.append("\\r")
            '\t' -> b.append("\\t")
            else -> if (ch.code < 32) b.append("\\").append(ch.code.toString().padStart(3, '0')) else b.append(ch)
        }
        return b.append('"').toString()
    }

    fun hash(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** A file's ETag: its size and content hash, quoted (KOReader sends it back in If-Match). */
    fun etag(f: File): String = "\"" + f.length().toString(16) + "-" + hash(f.readBytes().let { String(it, Charsets.ISO_8859_1) }).take(16) + "\""

    // ---- the server ----

    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)

    /**
     * Listens on [port] (8080, which KOReader's XMNote export always uses) for KOReader's XMNote export
     * and WebDAV, until [stop]. [onBook] gets each exported book; [onFile] each file PUT to WebDAV.
     * [password], when set, is asked of WebDAV (any user name); XMNote's export has none.
     */
    class Server(
        private val davRoot: File,
        private val password: String?,
        private val onBook: (Book) -> Unit,
        private val onFile: (String, File) -> Unit,
        private val port: Int = PORT,
        private val bind: InetAddress? = null,
    ) {
        @Volatile private var socket: ServerSocket? = null
        private val pool = Executors.newFixedThreadPool(4)

        fun start(): Int {
            val s = ServerSocket(port, 16, bind).apply { reuseAddress = true }
            socket = s
            Thread({
                while (!s.isClosed) {
                    val c = runCatching { s.accept() }.getOrNull() ?: break
                    pool.execute { runCatching { c.use { serve(it) } } }
                }
            }, "koreader-wifi").apply { isDaemon = true }.start()
            return s.localPort
        }

        fun stop() {
            runCatching { socket?.close() }
            pool.shutdownNow()
        }

        private fun serve(c: Socket) {
            c.soTimeout = 60_000
            val input = BufferedInputStream(c.getInputStream())
            val out = c.getOutputStream()
            // Keep-alive: several requests on one connection (LuaSocket closes after each, but others may not).
            repeat(20) {
                val r = read(input) ?: return
                handle(r, out)
                out.flush()
                if (r.headers["connection"]?.lowercase() == "close") return
            }
        }

        internal fun handle(r: Request, out: OutputStream) {
            if (r.method == "POST" && r.path.trimEnd('/') == "/send") {
                val ok = runCatching { book(JSONObject(String(r.body, Charsets.UTF_8))) }.getOrNull()
                if (ok == null) return respond(out, 400, "application/json", """{"code":400,"message":"Readync couldn't read that book"}""".toByteArray())
                runCatching { onBook(ok) }
                return respond(out, 200, "application/json", """{"code":200,"message":"Received by Readync"}""".toByteArray())
            }
            if (password != null && !authorized(r.headers["authorization"])) {
                return respond(out, 401, "text/plain", "Readync needs its password".toByteArray(), mapOf("WWW-Authenticate" to "Basic realm=\"Readync\""))
            }
            val rel = java.net.URLDecoder.decode(r.path.substringBefore('?'), "UTF-8").trim('/')
            if (rel.split('/').any { it == ".." } || RX_DAV_UNSAFE.containsMatchIn(rel)) return respond(out, 403, "text/plain", ByteArray(0))
            val f = if (rel.isEmpty()) davRoot else File(davRoot, rel)
            when (r.method) {
                "OPTIONS" -> respond(out, 200, "text/plain", ByteArray(0), mapOf("DAV" to "1", "Allow" to "OPTIONS, GET, HEAD, PUT, DELETE, PROPFIND, MKCOL, POST"))
                "PROPFIND" -> {
                    davRoot.mkdirs()
                    if (!f.exists()) return respond(out, 404, "text/plain", ByteArray(0))
                    val depth = r.headers["depth"] ?: "1"
                    val items = buildList { add(f); if (f.isDirectory && depth != "0") f.listFiles()?.sortedBy { it.name }?.let { addAll(it) } }
                    respond(out, 207, "application/xml; charset=utf-8", multistatus(items).toByteArray(), mapOf())
                }
                "GET", "HEAD" -> {
                    if (!f.isFile) return respond(out, 404, "text/plain", ByteArray(0))
                    val bytes = f.readBytes()
                    respond(out, 200, "application/octet-stream", if (r.method == "HEAD") ByteArray(0) else bytes, mapOf("ETag" to etag(f)), length = bytes.size.toLong())
                }
                "PUT" -> {
                    val match = r.headers["if-match"]?.trim()?.removePrefix("W/")
                    if (match != null && match != "*" && (!f.isFile || etag(f) != match)) return respond(out, 412, "text/plain", ByteArray(0))
                    f.parentFile?.mkdirs()
                    val tmp = File(f.parentFile, ".${f.name}.part")
                    tmp.writeBytes(r.body)
                    if (f.exists()) f.delete()
                    tmp.renameTo(f)
                    runCatching { onFile(rel, f) }
                    respond(out, 201, "text/plain", ByteArray(0), mapOf("ETag" to etag(f)))
                }
                "MKCOL" -> { f.mkdirs(); respond(out, 201, "text/plain", ByteArray(0)) }
                "DELETE" -> { if (f.isDirectory) f.deleteRecursively() else f.delete(); respond(out, 204, "text/plain", ByteArray(0)) }
                else -> respond(out, 405, "text/plain", ByteArray(0))
            }
        }

        private fun authorized(h: String?): Boolean {
            if (h == null || !h.startsWith("Basic ", true)) return false
            val dec = runCatching { String(java.util.Base64.getDecoder().decode(h.substring(6).trim()), Charsets.UTF_8) }.getOrNull() ?: return false
            return dec.substringAfter(':') == password
        }

        private fun multistatus(items: List<File>): String {
            val http = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }
            val b = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<d:multistatus xmlns:d=\"DAV:\">\n")
            for (f in items) {
                if (f.name.startsWith(".") && f != davRoot) continue
                val rel = f.relativeTo(davRoot).invariantSeparatorsPath
                val href = "/" + rel.split('/').filter { it.isNotEmpty() }.joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") } + if (f.isDirectory && rel.isNotEmpty()) "/" else ""
                b.append("<d:response><d:href>").append(href).append("</d:href><d:propstat><d:prop>")
                b.append("<d:displayname>").append(xml(f.name)).append("</d:displayname>")
                if (f.isDirectory) b.append("<d:resourcetype><d:collection/></d:resourcetype>")
                else b.append("<d:resourcetype/>").append("<d:getcontentlength>").append(f.length()).append("</d:getcontentlength>")
                    .append("<d:getetag>").append(xml(etag(f))).append("</d:getetag>")
                b.append("<d:getlastmodified>").append(http.format(java.util.Date(f.lastModified()))).append("</d:getlastmodified>")
                b.append("</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>\n")
            }
            return b.append("</d:multistatus>\n").toString()
        }

        private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }

    /** One HTTP/1.1 request (Content-Length or chunked body), or null at the end of the connection. */
    fun read(i: InputStream): Request? {
        val first = line(i) ?: return null
        if (first.isBlank()) return null
        val parts = first.split(' ')
        if (parts.size < 2) return null
        val headers = HashMap<String, String>()
        while (true) {
            val l = line(i) ?: break
            if (l.isEmpty()) break
            val k = l.substringBefore(':').trim().lowercase()
            headers[k] = l.substringAfter(':', "").trim()
        }
        val body = when {
            headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true -> {
                val buf = ByteArrayOutputStream()
                while (true) {
                    val size = line(i)?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: break
                    if (size == 0) { while ((line(i) ?: "").isNotEmpty()) Unit; break }
                    buf.write(exact(i, size))
                    line(i)
                }
                buf.toByteArray()
            }
            else -> headers["content-length"]?.toLongOrNull()?.takeIf { it > 0 }?.let { exact(i, it.coerceAtMost(200_000_000).toInt()) } ?: ByteArray(0)
        }
        return Request(parts[0].uppercase(), parts[1], headers, body)
    }

    private fun exact(i: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var at = 0
        while (at < n) {
            val got = i.read(b, at, n - at)
            if (got < 0) break
            at += got
        }
        return if (at == n) b else b.copyOf(at)
    }

    private fun line(i: InputStream): String? {
        val b = ByteArrayOutputStream()
        while (true) {
            val c = i.read()
            if (c < 0) return if (b.size() == 0) null else b.toString(Charsets.ISO_8859_1.name())
            if (c == '\n'.code) break
            if (c != '\r'.code) b.write(c)
            if (b.size() > 16_384) break
        }
        return b.toString(Charsets.ISO_8859_1.name())
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray, extra: Map<String, String> = emptyMap(), length: Long = body.size.toLong()) {
        val reason = when (code) { 200 -> "OK"; 201 -> "Created"; 204 -> "No Content"; 207 -> "Multi-Status"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"; 412 -> "Precondition Failed"; else -> "OK" }
        val h = StringBuilder("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: $length\r\n")
        for ((k, v) in extra) h.append(k).append(": ").append(v).append("\r\n")
        h.append("Server: Readync\r\n\r\n")
        out.write(h.toString().toByteArray(Charsets.ISO_8859_1))
        out.write(body)
    }
}
