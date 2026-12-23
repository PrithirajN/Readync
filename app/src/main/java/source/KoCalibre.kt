package io.github.prithirajn.readync.source

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * KOReader's own "Calibre wireless connect" (20 Dec), with Readync on the Calibre side: nothing
 * installed on the reader. KOReader finds "Calibre" by a broadcast on the network (Readync
 * answers it), connects, and hands over any file in its Calibre inbox folder that it's asked for.
 * With the inbox set to the reader's whole storage, KOReader's own folder is inside it: its
 * settings, its history of every book opened, and each book's settings file wherever KOReader
 * keeps them (next to the book, in docsettings or in hashdocsettings). Those are read exactly as
 * the files on this phone or over SSH are.
 *
 * Only reads: nothing on the reader is written, sent or deleted (KOReader itself takes only ebook
 * files from "Calibre" anyway). The protocol is KOReader's plugins/calibre.koplugin/wireless.lua:
 * messages are "<byte length>[opcode, {json}]"; a file comes back as an OK with its length, then
 * its bytes raw.
 */
object KoCalibre {

    /** Where KOReader broadcasts "hello" to find Calibre (wireless.lua's BROADCAST_PORTS); it tries them in order. */
    val BROADCAST_PORTS = listOf(54982, 48123, 39001, 44044, 59678)
    /** Calibre's usual port for the connection itself. */
    const val TCP_PORT = 9090

    private const val OK = 0
    private const val GET_DEVICE_INFORMATION = 3
    private const val GET_BOOK_COUNT = 6
    private const val GET_INITIALIZATION_INFO = 9
    private const val NOOP = 12
    private const val GET_BOOK_FILE_SEGMENT = 14
    private const val DISPLAY_MESSAGE = 17

    /** Where KOReader keeps its own folder, relative to a storage root: Kindle / Android, Kobo, PocketBook. */
    val KO_DIRS = listOf("koreader", ".adds/koreader", "applications/koreader", "system/koreader")

    class PasswordException(msg: String) : Exception(msg)

    /** One connection from KOReader. */
    class Conn(private val socket: Socket) : AutoCloseable {
        private val input: InputStream = BufferedInputStream(socket.getInputStream())
        private val output: OutputStream = socket.getOutputStream()
        var deviceName: String = "KOReader"
            private set
        var version: String? = null
            private set

        init { socket.soTimeout = 20_000 }

        fun send(op: Int, arg: JSONObject) {
            val json = JSONArray().put(op).put(arg).toString().toByteArray(Charsets.UTF_8)
            output.write(json.size.toString().toByteArray(Charsets.US_ASCII))
            output.write(json)
            output.flush()
        }

        /** The next message: (opcode, its argument). */
        fun receive(): Pair<Int, JSONObject> {
            val len = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0) throw java.io.EOFException("KOReader closed the connection")
                if (b == '['.code) break
                if (b !in '0'.code..'9'.code || len.length > 9) throw java.io.IOException("Not KOReader's Calibre protocol")
                len.append(b.toChar())
            }
            val n = len.toString().toIntOrNull() ?: throw java.io.IOException("Not KOReader's Calibre protocol")
            val body = ByteArray(n)
            body[0] = '['.code.toByte()
            readFully(body, 1, n - 1)
            val a = JSONArray(String(body, Charsets.UTF_8))
            return a.optInt(0, -1) to (a.optJSONObject(1) ?: JSONObject())
        }

        private fun readFully(buf: ByteArray, off: Int, len: Int) {
            var done = 0
            while (done < len) {
                val r = input.read(buf, off + done, len - done)
                if (r < 0) throw java.io.EOFException("KOReader closed the connection")
                done += r
            }
        }

        /**
         * The opening exchange, as Calibre does it: its version and a password challenge, then the
         * device's details. With a [password], KOReader's answer must match it (KOReader sends
         * sha1(password + challenge)); a wrong one is told to KOReader, which says so on screen.
         */
        fun handshake(password: String?) {
            val challenge = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            send(GET_INITIALIZATION_INFO, JSONObject()
                .put("calibre_version", JSONArray(listOf(7, 0, 0)))
                .put("serverProtocolVersion", 1)
                .put("currentLibraryName", "Readync")
                .put("currentLibraryUUID", "readync")
                .put("passwordChallenge", challenge)
                .put("validExtensions", JSONArray(listOf("epub", "kepub", "pdf", "cbz", "fb2", "mobi", "azw3", "txt")))
                .put("canSupportLpathChanges", false)
                .put("canSupportUpdateBooks", false))
            val (op, info) = receive()
            if (op != OK) throw java.io.IOException("KOReader didn't answer the opening")
            version = info.optString("ccVersionNumber").takeIf { it.isNotBlank() }
            if (!password.isNullOrEmpty()) {
                val want = sha1(password + challenge)
                if (!info.optString("passwordHash").equals(want, ignoreCase = true)) {
                    // Calibre's "wrong password" message: KOReader shows it and stops.
                    runCatching { send(DISPLAY_MESSAGE, JSONObject().put("messageKind", 1).put("currentLibraryName", "Readync").put("currentLibraryUUID", "readync")) }
                    throw PasswordException("KOReader's Calibre password doesn't match the one set in Readync")
                }
            }
            send(GET_DEVICE_INFORMATION, JSONObject())
            val (op2, dev) = receive()
            if (op2 == OK) dev.optJSONObject("device_info")?.optString("device_name")?.takeIf { it.isNotBlank() }?.let { deviceName = it }
        }

        /** The books KOReader lists for Calibre (ones that came through a Calibre connection), by their path in the inbox. */
        fun books(): List<String> {
            send(GET_BOOK_COUNT, JSONObject().put("canStream", true).put("canScan", true).put("willUseCachedMetadata", true).put("supportsSync", false))
            val (op, head) = receive()
            if (op != OK) return emptyList()
            val n = head.optInt("count", 0).coerceIn(0, 100_000)
            return (0 until n).mapNotNull { receive().second.optString("lpath").takeIf { it.isNotBlank() } }
        }

        /**
         * A file in KOReader's inbox by its path there, or null when it isn't one (KOReader then
         * answers with a NOOP). Over [maxBytes] it's read and dropped, so the stream stays in step.
         */
        fun fetch(lpath: String, maxBytes: Long = 64L * 1024 * 1024): ByteArray? {
            send(GET_BOOK_FILE_SEGMENT, JSONObject().put("lpath", lpath).put("position", 0).put("thisBook", 0).put("totalBooks", 1).put("canStream", true).put("canStreamBinary", true))
            val (op, arg) = receive()
            if (op != OK) return null
            val len = arg.optLong("fileLength", -1)
            if (len < 0) return null
            if (len > maxBytes) {
                skipFully(len)
                return null
            }
            val buf = ByteArray(len.toInt())
            readFully(buf, 0, buf.size)
            return buf
        }

        private fun skipFully(n: Long) {
            var left = n
            val scratch = ByteArray(64 * 1024)
            while (left > 0) {
                val r = input.read(scratch, 0, minOf(scratch.size.toLong(), left).toInt())
                if (r < 0) throw java.io.EOFException("KOReader closed the connection")
                left -= r
            }
        }

        /** Done: KOReader is told Calibre is "ejecting", says "Disconnected by calibre" and closes. */
        fun finish() {
            runCatching { send(NOOP, JSONObject().put("ejecting", true)) }
            runCatching { Thread.sleep(300) }
        }

        override fun close() { runCatching { socket.close() } }
    }

    fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /**
     * Listens for KOReader: answers its broadcasts and takes its connections, handing each to
     * [onConn] (on its own thread) until [stop]. [name] is what KOReader shows it found.
     */
    class Listener(private val name: String, private val onConn: (Conn) -> Unit, private val port: Int = TCP_PORT) {
        @Volatile private var running = false
        private var server: ServerSocket? = null
        private val udps = ArrayList<DatagramSocket>()
        val boundPort: Int get() = server?.localPort ?: -1

        fun start() {
            running = true
            val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) } }.getOrNull()
                ?: ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(0)) }
            server = s
            Thread({
                while (running) {
                    val sock = runCatching { s.accept() }.getOrNull() ?: continue
                    Thread({ Conn(sock).use { c -> runCatching { onConn(c) } } }, "ko-calibre-conn").start()
                }
            }, "ko-calibre-accept").apply { isDaemon = true }.start()
            for (p in BROADCAST_PORTS) {
                val u = runCatching { DatagramSocket(null).apply { reuseAddress = true; broadcast = true; soTimeout = 1000; bind(InetSocketAddress(p)) } }.getOrNull() ?: continue
                udps += u
                Thread({
                    val buf = ByteArray(512)
                    while (running) {
                        val pkt = DatagramPacket(buf, buf.size)
                        try { u.receive(pkt) } catch (e: SocketTimeoutException) { continue } catch (e: Exception) { if (!running) break else continue }
                        // Calibre's answer, as KOReader reads it: "calibre wireless device client (on NAME);OPDS,PORT".
                        val reply = "calibre wireless device client (on $name);0,${s.localPort}".toByteArray(Charsets.UTF_8)
                        runCatching { u.send(DatagramPacket(reply, reply.size, pkt.address, pkt.port)) }
                    }
                }, "ko-calibre-udp-$p").apply { isDaemon = true }.start()
            }
        }

        fun stop() {
            running = false
            runCatching { server?.close() }
            udps.forEach { runCatching { it.close() } }
            udps.clear()
        }
    }

    /** A book's settings file read from KOReader, with when KOReader last had the book open (unix seconds). */
    data class Item(val key: String, val text: String, val time: Long)

    /** What one connection brought: the books' settings files, and what was found about the reader. */
    data class Received(
        val items: List<Item>,
        val deviceName: String,
        /** KOReader's folder relative to its inbox, or null when the inbox isn't the reader's whole storage. */
        val koDir: String?,
        /** Where KOReader keeps book settings: "doc", "dir" or "hash". */
        val mode: String,
        val booksSeen: Int,
        /** Books KOReader has opened that sit outside its inbox folder, so can't be reached. */
        val outside: Int,
        val statistics: ByteArray? = null,
    )

    /**
     * Everything reachable over [c]: KOReader's folder found inside the inbox, its settings and
     * history read, then each book's settings file looked for where KOReader keeps them.
     * [md5Of] works a book's KOReader ID out from its file, for "hash" mode (or null).
     */
    fun collect(c: Conn, withStatistics: Boolean = true, md5Of: ((ByteArray) -> String)? = { b -> EpubText.partialMd5(b.size.toLong()) { o, n -> if (o >= b.size) null else b.copyOfRange(o.toInt(), minOf(b.size, (o + n).toInt())) } }): Received {
        val listed = runCatching { c.books() }.getOrDefault(emptyList())
        // KOReader's own folder: found when the inbox is the reader's storage (or holds it).
        var koDir: String? = null
        var settingsText: String? = null
        for (d in KO_DIRS) {
            val b = c.fetch("$d/settings.reader.lua", 4L * 1024 * 1024) ?: continue
            koDir = d; settingsText = String(b, Charsets.UTF_8); break
        }
        val settings = settingsText?.let { runCatching { KoSidecar.Lua.parse(it) as? Map<*, *> }.getOrNull() }
        val inbox = (settings?.get("inbox_dir") as? String)?.trimEnd('/')
        val mode = (settings?.get("document_metadata_folder") as? String) ?: "doc"
        // Every book KOReader has opened (its history), with when; and the books Calibre gave it.
        val opened = LinkedHashMap<String, Long>() // inbox-relative path -> last opened
        var outside = 0
        if (koDir != null) {
            val hist = c.fetch("$koDir/history.lua", 8L * 1024 * 1024)?.let { runCatching { KoSidecar.Lua.parse(String(it, Charsets.UTF_8)) }.getOrNull() }
            val entries = when (hist) {
                is List<*> -> hist
                is Map<*, *> -> hist.values.toList()
                else -> emptyList()
            }
            for (e in entries) {
                val m = e as? Map<*, *> ?: continue
                val file = (m["file"] as? String) ?: continue
                val time = (m["time"] as? Double)?.toLong() ?: 0L
                val rel = relative(file, inbox)
                if (rel == null) { outside++; continue }
                if ((opened[rel] ?: -1L) < time) opened[rel] = time
            }
        }
        for (l in listed) if (!opened.containsKey(l)) opened[l] = 0L
        val items = ArrayList<Item>()
        val now = System.currentTimeMillis() / 1000
        for ((rel, time) in opened) {
            val noExt = rel.substringBeforeLast('.', rel)
            val ext = rel.substringAfterLast('.', "_")
            val name = "metadata.$ext.lua"
            // Where KOReader would keep it, its own setting first (as KOReader itself looks).
            val docPath = "$noExt.sdr/$name"
            val dirPath = koDir?.let { d -> inbox?.let { "$d/docsettings$it/$noExt.sdr/$name" } }
            val order = when (mode) { "dir" -> listOf(dirPath, docPath); "hash" -> listOf(null, docPath, dirPath); else -> listOf(docPath, dirPath) }
            var text: String? = null
            var key: String? = null
            for (p in order) {
                if (p == null) {
                    // Hash mode: the book's KOReader ID, from the book itself.
                    val d = koDir ?: continue
                    val bytes = c.fetch(rel, 200L * 1024 * 1024) ?: continue
                    val id = md5Of?.invoke(bytes) ?: continue
                    val hp = "$d/hashdocsettings/${id.take(2)}/$id.sdr/$name"
                    c.fetch(hp, 16L * 1024 * 1024)?.let { text = String(it, Charsets.UTF_8); key = hp }
                } else {
                    c.fetch(p, 16L * 1024 * 1024)?.let { text = String(it, Charsets.UTF_8); key = p }
                }
                if (text != null) break
            }
            val t = text ?: continue
            items += Item("cal:" + (key ?: docPath), t, time.takeIf { it > 0 } ?: now)
        }
        val stats = if (withStatistics && koDir != null) c.fetch("$koDir/settings/statistics.sqlite3", 100L * 1024 * 1024) else null
        return Received(items, c.deviceName, koDir, mode, opened.size, outside, stats)
    }

    /** [path] (absolute on the reader) relative to the [inbox] folder, or null when it's outside it. */
    internal fun relative(path: String, inbox: String?): String? {
        if (inbox == null) return null
        val base = inbox.trimEnd('/') + "/"
        if (!path.startsWith(base)) return null
        return path.removePrefix(base).takeIf { it.isNotEmpty() && !it.split('/').contains("..") }
    }

    /** Collects a ByteArray from a stream (for tests). */
    internal fun readAll(i: InputStream): ByteArray = ByteArrayOutputStream().also { i.copyTo(it) }.toByteArray()
}
