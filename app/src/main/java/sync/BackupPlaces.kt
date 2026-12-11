package io.github.prithirajn.readync.sync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import io.github.prithirajn.readync.data.Demo
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.ServiceException
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

/**
 * Where a scheduled backup is kept (11 Dec): a folder on the phone, your Google Drive, or a WebDAV
 * server (Nextcloud, Koofr, a NAS…). Each keeps Readync's backups in one folder of its own, and
 * nothing else there is looked at or touched. Blocking; network for the last two.
 */
interface BackupPlace {
    /** One backup there: its name, size and an id the place understands. */
    data class Item(val id: String, val name: String, val size: Long, val at: Long)

    val label: String
    fun list(): List<Item>
    fun put(name: String, file: File)
    fun get(item: Item, out: OutputStream)
    fun delete(item: Item)
}

/** Backups are named readync-backup-2026-12-11_2035.rdbk; only those are listed, kept or removed. */
object BackupNames {
    const val EXT = ".rdbk"
    private val RX = Regex("""^readync-backup-(\d{4}-\d{2}-\d{2}_\d{4,6})(-[a-z0-9]+)?\.rdbk$""")
    fun isOurs(name: String) = RX.matches(name)
    fun make(now: java.time.LocalDateTime = java.time.LocalDateTime.now()): String =
        "readync-backup-" + now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss")) + EXT
}

/** A folder you chose on the phone (or an SD card, or a synced folder another app keeps). */
class FolderPlace(private val context: Context, private val tree: Uri) : BackupPlace {
    override val label = "this phone"
    private val cr get() = context.contentResolver
    private val dir: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    override fun list(): List<BackupPlace.Item> {
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir))
        val out = ArrayList<BackupPlace.Item>()
        cr.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (BackupNames.isOurs(name)) out += BackupPlace.Item(c.getString(0), name, c.getLong(2), c.getLong(3))
            }
        } ?: throw ServiceException("The backup folder can't be opened: choose it again")
        return out
    }

    override fun put(name: String, file: File) {
        val doc = DocumentsContract.createDocument(cr, dir, "application/octet-stream", name)
            ?: throw ServiceException("Couldn't make a file in the backup folder: choose it again")
        try {
            cr.openOutputStream(doc, "wt")?.use { o -> file.inputStream().use { it.copyTo(o, 256 * 1024) } } ?: throw ServiceException("Couldn't write in the backup folder")
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(cr, doc) }
            throw e
        }
    }

    override fun get(item: BackupPlace.Item, out: OutputStream) {
        val u = DocumentsContract.buildDocumentUriUsingTree(tree, item.id)
        cr.openInputStream(u)?.use { it.copyTo(out, 256 * 1024) } ?: throw ServiceException("Couldn't read ${item.name}")
    }

    override fun delete(item: BackupPlace.Item) {
        DocumentsContract.deleteDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, item.id))
    }

    companion object {
        /** A name for the chosen folder ("Download/Readync"), to show. */
        fun describe(tree: Uri): String = runCatching {
            DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifBlank { "the chosen folder" }
        }.getOrDefault("the chosen folder")
    }
}

/**
 * Bytes to and from a server, streamed (a backup can be large). Not through [io.github.prithirajn.readync.net.Http],
 * which holds a whole answer as text. Refused while the sample library shows.
 */
internal object Wire {
    class Reply(val code: Int, val headers: Map<String, List<String>>, val conn: HttpURLConnection) {
        val ok get() = code in 200..299
        fun header(n: String) = headers.entries.firstOrNull { it.key.equals(n, true) }?.value?.firstOrNull()
        fun text(): String = (if (code >= 400) conn.errorStream else conn.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        fun stream(): InputStream = conn.inputStream
    }

    fun call(method: String, url: String, headers: Map<String, String>, body: ByteArray? = null, file: File? = null, timeoutMs: Int = 60_000): Reply {
        if (Demo.on) throw ServiceException("Nothing is sent while the sample library is showing")
        val conn = (URL(url).openConnection() as HttpURLConnection)
        try {
            conn.requestMethod = method
        } catch (e: java.net.ProtocolException) {
            // PROPFIND and MKCOL aren't among the methods it knows: set the field it checks (as Http does).
            val f = HttpURLConnection::class.java.getDeclaredField("method")
            f.isAccessible = true
            f.set(conn, method)
            conn.javaClass.declaredFields.firstOrNull { it.name == "delegate" }?.let { d ->
                d.isAccessible = true
                (d.get(conn) as? HttpURLConnection)?.let { inner -> f.set(inner, method) }
            }
        }
        conn.connectTimeout = 20_000
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Readync (Android)")
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        when {
            file != null -> {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(file.length())
                conn.outputStream.use { o -> file.inputStream().use { it.copyTo(o, 256 * 1024) } }
            }
            body != null -> {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
        }
        return Reply(conn.responseCode, conn.headerFields.filterKeys { it != null }, conn)
    }
}

/**
 * Your Google Drive, in a folder "Readync backups" that Readync makes. Only with Drive's "files this
 * app made" permission (the one Google Docs export uses): Readync sees nothing else in your Drive,
 * and a second phone signed in to the same Google account sees the backups.
 */
class DrivePlace(private val token: () -> String?) : BackupPlace {
    override val label = "Google Drive"
    private val api = "https://www.googleapis.com/drive/v3"

    private fun auth(): Map<String, String> = mapOf("Authorization" to "Bearer " + (token() ?: throw AuthException("Connect Google Drive again (Backup › Google Drive)")))

    private fun check(r: Wire.Reply, what: String): Wire.Reply {
        if (r.code == 401 || r.code == 403) throw AuthException("Google Drive refused $what (HTTP ${r.code}): connect it again")
        if (!r.ok) throw ServiceException("Google Drive couldn't $what (HTTP ${r.code})")
        return r
    }

    private fun q(s: String) = URLEncoder.encode(s, "UTF-8")

    /** The folder's id, made the first time. */
    private fun folder(make: Boolean): String? {
        val r = check(Wire.call("GET", "$api/files?q=" + q("name = '$FOLDER' and mimeType = 'application/vnd.google-apps.folder' and trashed = false") + "&fields=files(id)&spaces=drive", auth()), "look for its folder")
        JSONObject(r.text()).optJSONArray("files")?.optJSONObject(0)?.optString("id")?.ifBlank { null }?.let { return it }
        if (!make) return null
        val body = JSONObject().put("name", FOLDER).put("mimeType", "application/vnd.google-apps.folder").toString().toByteArray()
        val m = check(Wire.call("POST", "$api/files?fields=id", auth() + ("Content-Type" to "application/json; charset=UTF-8"), body), "make its folder")
        return JSONObject(m.text()).getString("id")
    }

    override fun list(): List<BackupPlace.Item> {
        val f = folder(make = false) ?: return emptyList()
        val r = check(Wire.call("GET", "$api/files?q=" + q("'$f' in parents and trashed = false") + "&fields=files(id,name,size,modifiedTime)&pageSize=200&spaces=drive", auth()), "list the backups")
        val a = JSONObject(r.text()).optJSONArray("files") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name")
            if (!BackupNames.isOurs(name)) return@mapNotNull null
            val at = runCatching { java.time.Instant.parse(o.optString("modifiedTime")).toEpochMilli() }.getOrDefault(0L)
            BackupPlace.Item(o.getString("id"), name, o.optString("size").toLongOrNull() ?: 0L, at)
        }
    }

    override fun put(name: String, file: File) {
        val f = folder(make = true)!!
        // A resumable upload: the file is streamed, not held in memory.
        val meta = JSONObject().put("name", name).put("parents", org.json.JSONArray().put(f)).toString().toByteArray()
        val start = check(Wire.call("POST", "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable",
            auth() + mapOf("Content-Type" to "application/json; charset=UTF-8", "X-Upload-Content-Type" to "application/octet-stream", "X-Upload-Content-Length" to file.length().toString()), meta), "start the upload")
        val at = start.header("Location") ?: throw ServiceException("Google Drive gave nowhere to upload to")
        check(Wire.call("PUT", at, mapOf("Content-Type" to "application/octet-stream"), file = file, timeoutMs = 300_000), "take the backup")
    }

    override fun get(item: BackupPlace.Item, out: OutputStream) {
        val r = check(Wire.call("GET", "$api/files/${item.id}?alt=media", auth(), timeoutMs = 300_000), "send ${item.name}")
        r.stream().use { it.copyTo(out, 256 * 1024) }
    }

    override fun delete(item: BackupPlace.Item) {
        val r = Wire.call("DELETE", "$api/files/${item.id}", auth())
        if (r.code != 404) check(r, "remove an old backup")
    }

    companion object { const val FOLDER = "Readync backups" }
}

/** A WebDAV server: the address of a folder there, your user name and (app) password. */
class WebDavPlace(server: String, private val user: String, private val password: String) : BackupPlace {
    override val label = "WebDAV"
    private val base = server.trim().trimEnd('/') + "/" + FOLDER + "/"
    private fun auth() = mapOf("Authorization" to "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray()))

    private fun check(r: Wire.Reply, what: String): Wire.Reply {
        if (r.code == 401 || r.code == 403) throw AuthException("The WebDAV server refused the user name or password")
        if (!r.ok && r.code != 207) throw ServiceException("The WebDAV server couldn't $what (HTTP ${r.code})")
        return r
    }

    private fun ensureFolder() {
        val r = Wire.call("MKCOL", base, auth())
        // 201 made; 405 already there.
        if (r.code != 201 && r.code != 405 && r.code != 301 && !r.ok) check(r, "make the Readync folder")
    }

    override fun list(): List<BackupPlace.Item> {
        val body = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>""".toByteArray()
        val r = Wire.call("PROPFIND", base, auth() + mapOf("Depth" to "1", "Content-Type" to "application/xml; charset=utf-8"), body)
        if (r.code == 404) return emptyList()
        check(r, "list the backups")
        return parse(r.text())
    }

    override fun put(name: String, file: File) {
        ensureFolder()
        check(Wire.call("PUT", base + name, auth() + ("Content-Type" to "application/octet-stream"), file = file, timeoutMs = 300_000), "take the backup")
    }

    override fun get(item: BackupPlace.Item, out: OutputStream) {
        val r = check(Wire.call("GET", base + item.name, auth(), timeoutMs = 300_000), "send ${item.name}")
        r.stream().use { it.copyTo(out, 256 * 1024) }
    }

    override fun delete(item: BackupPlace.Item) {
        val r = Wire.call("DELETE", base + item.name, auth())
        if (r.code != 404) check(r, "remove an old backup")
    }

    /** Checks the address and sign-in (and makes the folder). */
    fun verify() { ensureFolder(); list() }

    companion object {
        const val FOLDER = "Readync"

        /** The entries of a PROPFIND reply that are backups, whatever the namespace prefix. */
        internal fun parse(xml: String): List<BackupPlace.Item> {
            val out = ArrayList<BackupPlace.Item>()
            for (m in Regex("""(?s)<(?:\w+:)?response\b.*?</(?:\w+:)?response>""").findAll(xml)) {
                val r = m.value
                val href = Regex("""(?s)<(?:\w+:)?href>(.*?)</(?:\w+:)?href>""").find(r)?.groupValues?.get(1)?.trim() ?: continue
                val name = java.net.URLDecoder.decode(href.trimEnd('/').substringAfterLast('/').replace("+", "%2B"), "UTF-8")
                if (!BackupNames.isOurs(name)) continue
                val size = Regex("""<(?:\w+:)?getcontentlength>(\d+)<""").find(r)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val at = Regex("""<(?:\w+:)?getlastmodified>([^<]+)<""").find(r)?.groupValues?.get(1)?.let {
                    runCatching { java.time.ZonedDateTime.parse(it.trim(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
                } ?: 0L
                out += BackupPlace.Item(name, name, size, at)
            }
            return out
        }
    }
}
