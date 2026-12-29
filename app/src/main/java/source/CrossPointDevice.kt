package io.github.prithirajn.readync.source

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * A CrossPoint reader on your Wi-Fi, with its file transfer screen open (8 Dec): the same local
 * web server the CrossPoint Sync app and Calibre use. Found by its "hello" answer on UDP 8134 (or
 * an address you type); files go up with POST /upload, listed with /api/files.
 *
 * One book, one file: a book already on the reader is replaced where it is (same folder and
 * name), so it keeps its document id (an MD5 of the file name, the reader's default way of
 * matching), its highlights (kept per file path) and bookmarks. Replacing a file makes the reader
 * drop the book's cache, reading place included, so the place (progress.bin) is read first and
 * put back after.
 */
object CrossPointDevice {
    const val DISCOVERY_PORT = 8134

    data class Found(val name: String, val host: String)
    data class Entry(val path: String, val name: String, val size: Long, val dir: Boolean)

    class DeviceException(message: String) : Exception(message)

    /** Readers answering on this Wi-Fi (a broadcast "hello"), within [waitMs]. */
    fun discover(waitMs: Int = 2500): List<Found> {
        val out = LinkedHashMap<String, Found>()
        runCatching {
            DatagramSocket().use { s ->
                s.broadcast = true
                s.soTimeout = 400
                val hello = "hello".toByteArray()
                s.send(DatagramPacket(hello, hello.size, InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT))
                val end = System.currentTimeMillis() + waitMs
                val buf = ByteArray(256)
                while (System.currentTimeMillis() < end) {
                    val p = DatagramPacket(buf, buf.size)
                    val got = runCatching { s.receive(p); true }.getOrDefault(false)
                    if (!got) continue
                    val msg = String(p.data, 0, p.length)
                    // "crosspoint (on <hostname>);<ws port>"
                    if (!msg.startsWith("crosspoint")) continue
                    val name = Regex("\\(on ([^)]+)\\)").find(msg)?.groupValues?.get(1) ?: "CrossPoint"
                    val host = p.address.hostAddress ?: continue
                    out[host] = Found(name, host)
                }
            }
        }
        return out.values.toList()
    }

    private fun base(host: String) = if (host.startsWith("http")) host.trimEnd('/') else "http://${host.trim().trimEnd('/')}"
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(host: String, path: String, timeoutMs: Int = 6000): Pair<Int, ByteArray> {
        val c = URL(base(host) + path).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs * 3
        return try {
            val code = c.responseCode
            val bytes = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
            code to bytes
        } finally { c.disconnect() }
    }

    /** Is a reader there? Its status JSON, or null. */
    fun status(host: String): JSONObject? = runCatching {
        val (code, body) = get(host, "/api/status", 2500)
        if (code == 200) JSONObject(String(body)) else null
    }.getOrNull()

    /** One folder's files ("/" for the card's root). */
    fun list(host: String, path: String): List<Entry> {
        val (code, body) = get(host, "/api/files?path=" + enc(path))
        if (code != 200) throw DeviceException("The reader didn't list $path (HTTP $code)")
        val text = String(body).trim()
        val arr = runCatching { JSONArray(text) }.getOrElse {
            // Streamed as one JSON object per line on some versions.
            JSONArray().apply { text.lines().filter { it.trim().startsWith("{") }.forEach { put(JSONObject(it.trim().trimEnd(','))) } }
        }
        val dir = if (path.endsWith("/")) path else "$path/"
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Entry(dir + name, name, o.optLong("size"), o.optBoolean("isDirectory"))
        }
    }

    /** The reader's document id for a file: an MD5 of its name (its default "Filename" matching). */
    fun documentId(fileName: String): String {
        val md = MessageDigest.getInstance("MD5").digest(fileName.substringAfterLast('/').toByteArray(Charsets.UTF_8))
        return md.joinToString("") { "%02x".format(it) }
    }

    /**
     * The file on the reader that is this book: its document id is the file name's MD5. Looked for
     * through the card's folders (hidden ones left out), a few levels down.
     */
    fun findByDocument(host: String, document: String, maxEntries: Int = 1500): Entry? {
        val want = document.lowercase()
        var seen = 0
        val queue = ArrayDeque(listOf("/" to 0))
        while (queue.isNotEmpty()) {
            val (dir, depth) = queue.removeFirst()
            val entries = runCatching { list(host, dir) }.getOrNull() ?: continue
            for (e in entries) {
                if (++seen > maxEntries) return null
                if (e.name.startsWith(".")) continue
                if (e.dir) { if (depth < 4) queue.addLast(e.path to depth + 1); continue }
                if (documentId(e.name) == want) return e
            }
        }
        return null
    }

    /**
     * The reader's cache folder for a book at [path] as firmware before Dec 2026 names it:
     * "/.crosspoint/epub_" + its C++ std::hash (libstdc++'s 32-bit MurmurHash2 with seed
     * 0xc70f6907), as an unsigned number. Newer firmware still moves a folder of this name to its
     * own name when the book is next opened, so a place written here is taken up by both.
     */
    fun cacheDir(path: String): String = "/.crosspoint/" + cacheKey(path)

    private fun cacheKey(path: String) = "epub_" + (stdHash(path).toLong() and 0xFFFFFFFFL)

    /**
     * The cache folder that holds the book at [path]'s place now. Firmware from Dec 2026 names it
     * epub_<hash>_<file size>_<file's FAT date and time> (and moves an old epub_<hash> there when
     * the book is opened); older firmware keeps epub_<hash>. Found in the listing of /.crosspoint,
     * with [size] (the book file's size) picking the folder for the file as it is now. The old name
     * when the listing can't be read.
     */
    fun findCacheDir(host: String, path: String, size: Long? = null): String {
        val names = runCatching { list(host, "/.crosspoint") }.getOrNull()
            ?.filter { it.dir }?.map { it.name } ?: return cacheDir(path)
        return "/.crosspoint/" + pickCache(cacheKey(path), names, size)
    }

    /** Picks the book's cache folder among [names] (see [findCacheDir]). */
    internal fun pickCache(key: String, names: List<String>, size: Long?): String {
        val newer = names.mapNotNull { n ->
            if (!n.startsWith(key + "_")) return@mapNotNull null
            val parts = n.removePrefix(key + "_").split('_')
            val s = parts.getOrNull(0)?.toLongOrNull()
            val t = parts.getOrNull(1)?.toLongOrNull()
            if (parts.size != 2 || s == null || t == null) null else Triple(n, s, t)
        }
        val forSize = newer.filter { size != null && it.second == size }
        // A folder for the file as it is now; else the old name while it's there (older firmware,
        // or not opened since the update); else the newest folder of the new kind.
        val pick = forSize.maxByOrNull { it.third } ?: if (key in names) null else newer.maxByOrNull { it.third }
        return pick?.first ?: key
    }

    /** The size of the file at [path] on the reader, from its folder's listing; null when unknown. */
    fun sizeOf(host: String, path: String): Long? = runCatching {
        list(host, path.substringBeforeLast('/').ifEmpty { "/" }).firstOrNull { !it.dir && it.name == path.substringAfterLast('/') }?.size
    }.getOrNull()

    internal fun stdHash(s: String): Int {
        val data = s.toByteArray(Charsets.UTF_8)
        val m = 0x5bd1e995
        var len = data.size
        var h = 0xc70f6907.toInt() xor len
        var i = 0
        while (len >= 4) {
            var k = (data[i].toInt() and 0xff) or ((data[i + 1].toInt() and 0xff) shl 8) or
                ((data[i + 2].toInt() and 0xff) shl 16) or ((data[i + 3].toInt() and 0xff) shl 24)
            k *= m; k = k xor (k ushr 24); k *= m
            h *= m; h = h xor k
            i += 4; len -= 4
        }
        if (len == 3) h = h xor ((data[i + 2].toInt() and 0xff) shl 16)
        if (len >= 2) h = h xor ((data[i + 1].toInt() and 0xff) shl 8)
        if (len >= 1) { h = h xor (data[i].toInt() and 0xff); h *= m }
        h = h xor (h ushr 13); h *= m; h = h xor (h ushr 15)
        return h
    }

    /** A file's bytes from the reader, or null when it isn't there. */
    fun download(host: String, path: String): ByteArray? = runCatching {
        val (code, body) = get(host, "/download?path=" + enc(path))
        if (code == 200) body else null
    }.getOrNull()

    private fun post(host: String, path: String, form: String) {
        val c = URL(base(host) + path).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 6000; c.readTimeout = 20000
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        try {
            c.outputStream.use { it.write(form.toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) throw DeviceException((c.errorStream?.use { String(it.readBytes()) }).orEmpty().ifBlank { "The reader said no (HTTP $code)" })
        } finally { c.disconnect() }
    }

    fun delete(host: String, path: String) = post(host, "/delete", "path=${enc(path)}")

    /** Renames the file at [path] to [name] in the same folder. */
    fun rename(host: String, path: String, name: String) = post(host, "/rename", "path=${enc(path)}&name=${enc(name)}")

    fun mkdir(host: String, parent: String, name: String) {
        val c = URL(base(host) + "/mkdir").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 6000; c.readTimeout = 15000
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        try {
            c.outputStream.use { it.write("path=${enc(parent)}&name=${enc(name)}".toByteArray()) }
            c.responseCode
        } finally { c.disconnect() }
    }

    /**
     * Sends [bytes] or [file] to [dir] on the reader as [name], replacing a file of that name.
     * [progress] gets (sent, total). Throws with the reader's own words when it says no.
     */
    fun upload(host: String, dir: String, name: String, file: File? = null, bytes: ByteArray? = null, progress: (Long, Long) -> Unit = { _, _ -> }) {
        val total = file?.length() ?: bytes?.size?.toLong() ?: 0L
        val boundary = "----readync" + System.nanoTime()
        val head = ("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${name.replace("\"", "'")}\"\r\n" +
            "Content-Type: application/octet-stream\r\n\r\n").toByteArray(Charsets.UTF_8)
        val tail = "\r\n--$boundary--\r\n".toByteArray()
        val c = URL(base(host) + "/upload?path=" + enc(dir) + "&overwrite=1").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 8000; c.readTimeout = 120_000
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        c.setFixedLengthStreamingMode(head.size + total + tail.size)
        try {
            c.outputStream.use { out ->
                out.write(head)
                var sent = 0L
                val input = file?.inputStream() ?: bytes!!.inputStream()
                input.use { inp ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        sent += n
                        progress(sent, total)
                    }
                }
                out.write(tail)
            }
            val code = c.responseCode
            val msg = (if (code in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes()) }.orEmpty()
            if (code !in 200..299) throw DeviceException(msg.ifBlank { "The reader turned the file away (HTTP $code)" })
        } finally { c.disconnect() }
    }

    /**
     * Puts a book on the reader as its one copy: replaces the file at [existing] when it's there
     * (keeping the reading place), else adds it to [folder] as [name]. Returns the path it's at.
     */
    fun sendBook(host: String, file: File, existing: String?, folder: String, name: String, progress: (Long, Long) -> Unit): String {
        val path = existing ?: (folder.trimEnd('/') + "/" + name)
        val dir = path.substringBeforeLast('/').ifEmpty { "/" }
        val fileName = path.substringAfterLast('/')
        // The reading place, kept across the replace (the reader clears the book's cache). Read from
        // wherever the reader keeps it now; put back under the old name, which every firmware takes up.
        val place = if (existing != null) download(host, findCacheDir(host, path, sizeOf(host, path)) + "/progress.bin") else null
        upload(host, dir, fileName, file = file, progress = progress)
        if (place != null && place.size in 4..32) {
            runCatching {
                val cache = cacheDir(path)
                mkdir(host, "/.crosspoint", cache.substringAfterLast('/'))
                upload(host, cache, "progress.bin", bytes = place)
            }
        }
        return path
    }

    /** A file name the reader takes: no slashes or odd characters, ".epub" at the end. */
    fun fileName(title: String, author: String?): String {
        val raw = listOfNotNull(title.trim(), author?.trim()?.takeIf { it.isNotEmpty() }).joinToString(" - ")
        val clean = raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(90).trimEnd('.', ' ')
        return (clean.ifBlank { "Book" }) + ".epub"
    }
}
