package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.Account
import org.json.JSONArray
import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("\\s+")
private val RX_2 = Regex("DocFragment\\[(\\d+)\\]")

/** One KOReader highlight or note, from a sync plugin's file. [createdAt] is unix seconds. */
data class KoAnnotation(
    /** Stable for the same highlight between syncs: its position in the book, else its time and text. */
    val key: String,
    val text: String,
    val note: String?,
    val chapter: String?,
    val pageno: Int?,
    val createdAt: Long,
    val updatedAt: Long?,
    /** Its chapter as the book file's spine index (0 first), from KOReader's position ("/body/DocFragment[N]…"), for CrossPoint. */
    val spine: Int? = null,
    /** A note left on a bookmark (no passage): [text] is the note itself. */
    val bookmark: Boolean = false,
    /** KOReader's highlight style ("lighten", "underscore", "strikeout", "invert") and colour ("yellow"…). */
    val drawer: String? = null,
    val color: String? = null,
    /** A label saved on the highlight itself (KOnnotation's "category › label"), when the file has one. */
    val label: String? = null,
    /** KOnnotation's sticker on its note ("pack/name"). */
    val sticker: String? = null,
)

/** A KOReader page bookmark: its place ([page], KOReader's position in the book), its label and when it was made (unix seconds). */
data class KoBookmark(val page: String, val label: String?, val createdAt: Long)

/** One book's file from a KOReader sync plugin: what names the book, and its highlights. */
data class KoFile(
    /** The file's path on the server. */
    val path: String,
    /** KOReader's document ID when the file is named by it (AnnotationSync's default), else null. */
    val documentId: String?,
    /** The book's file name, when the sync file is named after it (HighlightSync, or AnnotationSync's "use filename"). */
    val bookName: String?,
    val annotations: List<KoAnnotation>,
    /** The book's own title and author, when the file says (KOReader's sidecar does). */
    val title: String? = null,
    val author: String? = null,
    /** How many pages KOReader lays the book out in, when the file says (its sidecar does). */
    val pages: Int? = null,
    /** The book's own file name as KOReader has it ("Dune - Frank Herbert.epub"), when known exactly, for "Filename" matching. */
    val fileName: String? = null,
    /** Its page bookmarks (EPUB positions only). */
    val bookmarks: List<KoBookmark> = emptyList(),
    /** Your rating in KOReader's book status (1–5 stars), from its sidecar. */
    val rating: Double? = null,
    /** Your review in KOReader's book status (its "note"), from its sidecar. */
    val review: String? = null,
    /** The KOnnotation preset this book uses ("ks-special"…), from its sidecar. */
    val labelPreset: String? = null,
    /** Pencil plugin's handwritten notes in this book, from its sidecar folder. */
    val pencil: List<KoPencil.Note> = emptyList(),
)

/**
 * Where KOReader is in a book, from AnnotationSync's "<document ID>.progress.json" (or
 * "<book file name>.progress.json"): its newest position from any of your devices.
 */
data class KoPosition(
    val path: String,
    val documentId: String?,
    val bookName: String?,
    val percentage: Double,
    /** Unix seconds. */
    val timestamp: Long,
    val device: String?,
    /** KOReader's page there, in its own layout. */
    val page: Int? = null,
    /** The book's own file name, when the position file is named after it. */
    val fileName: String? = null,
    /** KOReader's exact place (an XPointer, "/body/DocFragment[16]/body/p[24]/text().12"), when it gives one. */
    val xpointer: String? = null,
)

/**
 * KOReader highlights and notes from the files its sync plugins keep in cloud storage (Koofr or
 * any WebDAV), one JSON file per book:
 *
 * - HighlightSync (gitalexcampos/highlightsync.koplugin): "<book file name>.sdr.json", KOReader's
 *   annotation list as it is.
 * - AnnotationSync (dani84bs/AnnotationSync.koplugin): "<KOReader document ID>.json" (or
 *   "<book file name>.json" with "Use filename instead of hash"), the annotations keyed by their
 *   place, deleted ones kept with "deleted" set.
 *
 * Each annotation is KOReader's own: the passage ("text"), your "note", "chapter", "pageno",
 * "datetime" (and "datetime_updated"), "drawer" (its style), "pos0"/"pos1" (where it is).
 * Bookmarks (no passage) are left out unless they carry a note. AnnotationSync's
 * "….progress.json" files give where you are in each book. Nothing here writes; only the opt-in
 * "Also give CrossPoint highlights to KOReader" adds to HighlightSync's file.
 */
class KoHighlightsClient(account: Account) {
    private val dav = MoonReaderClient(account)

    fun verify(): Boolean = dav.verify()

    /** EPUBs in [folder] and a few levels below it (a Calibre library keeps each book in Author/Title/). */
    fun epubs(folder: String, depth: Int = 3): List<MoonReaderClient.Entry> {
        val out = ArrayList<MoonReaderClient.Entry>()
        var level = listOf(folder)
        var seen = 0
        repeat(depth + 1) {
            val next = ArrayList<String>()
            for (dir in level) {
                val entries = runCatching { dav.list(dav.urlFor(dir)) }.getOrElse { if (it is io.github.prithirajn.readync.net.AuthException) throw it else emptyList() }
                for (e in entries) {
                    if (e.folder) { if (++seen < 1500) next += dav.relative(e.path) }
                    else if (e.path.endsWith(".epub", true)) out += e.copy(path = dav.relative(e.path))
                }
            }
            if (next.isEmpty()) return out
            level = next
        }
        return out
    }

    /** A folder holding your EPUBs, found by looking for one: the top folder it's in ("/Calibre Library", "/Books"). */
    fun findBooksFolder(): String? {
        val likely = listOf("/Calibre Library", "/Calibre", "/Books", "/eBooks", "/Ebooks", "/KOReader", "/Documents")
        val hit = dav.findFolders(likely, max = 1) { it.path.endsWith(".epub", true) }.firstOrNull() ?: return null
        val top = hit.split('/').filter { it.isNotEmpty() }.firstOrNull() ?: return "/"
        return "/$top"
    }

    /** A book file's bytes. */
    fun bytes(rel: String): ByteArray? = dav.fetch(rel)

    /**
     * Where KOReader's statistics "Synchronize" keeps its database on this storage
     * (".../statistics.sqlite3"): [hint] while it's still there, else looked for. Null when it isn't.
     */
    fun findStatistics(hint: String?): String? {
        fun isStats(e: MoonReaderClient.Entry) = e.path.substringAfterLast('/').equals("statistics.sqlite3", true)
        hint?.let { h -> if (walk(h.substringBeforeLast('/').ifEmpty { "/" }, 1).any { isStats(it) }) return h }
        val folder = dav.findFolders(likely + listOf("/KOReader/statistics", "/statistics", "/Statistics"), max = 1) { isStats(it) }.firstOrNull() ?: return null
        return folder.trimEnd('/') + "/statistics.sqlite3"
    }

    /** Where the plugins usually keep their files, tried before looking through everything. */
    private val likely = listOf(
        "/KOReader", "/koreader", "/KOReader/highlights", "/KOReader/annotations", "/Highlights", "/highlights",
        "/HighlightSync", "/AnnotationSync", "/Annotations", "/annotations", "/Apps/KOReader", "/Books", "/books",
    )

    /** Folders holding the plugins' files: [hints] if they still have some, else found. */
    fun findFolders(hints: List<String> = emptyList(), lookAgain: Boolean = false): List<String> {
        val ok = hints.filter { h -> walk(h, 1).any { isSyncFile(it.path) || isProgressFile(it.path) } || walk(h, SUB_DEPTH, onlySidecars = true).isNotEmpty() }
        if (ok.isNotEmpty() && !lookAgain) return ok
        // Looked for again now and then (11 Dec): the plugin may have been pointed at another folder, and the
        // old one, still holding last week's files, would otherwise be read for ever.
        val found = dav.findFolders(likely, max = 3) { isSyncFile(it.path) || isProgressFile(it.path) || isSidecar(it.path) }
            // A sidecar deep in a books folder (/books/Author/Book.sdr/metadata.epub.lua, 14 Dec): the books
            // folder at the top is the one kept, and read with everything under it.
            .map { f -> if (f.contains(".sdr", true)) "/" + (f.split('/').firstOrNull { it.isNotEmpty() } ?: "") else f }
        return (ok + found).distinctBy { it.trimEnd('/').lowercase() }
    }

    /**
     * Every book's file in [folders], read when it changed since [known] (path -> "last
     * modified" as the server gave it); [seen] gets every file's stamp.
     */
    fun files(
        folders: List<String>, known: Map<String, String> = emptyMap(), seen: MutableMap<String, String> = HashMap(),
        positions: MutableList<KoPosition>? = null,
    ): List<KoFile> {
        val out = ArrayList<KoFile>()
        val done = HashSet<String>()
        for (folder in folders) {
            // The folder and the ones under it (14 Dec: books kept in author folders, each with its own
            // .sdr folders, or a plugin saving into subfolders): a file is read once however it's reached.
            val entries = filesUnder(folder).filter { done.add(dav.relative(it.path)) }
            // KOReader's own sidecars (a books folder synced whole, .sdr folders and all): highlights and places.
            for (e in entries.filter { isSidecar(it.path) }) {
                val rel = dav.relative(e.path)
                val stamp = e.stamp
                if (stamp != null && known[rel] == stamp) { seen[rel] = stamp; continue }
                val bytes = dav.fetch(rel) ?: continue
                val text = String(bytes, Charsets.UTF_8)
                KoSidecar.parse(rel, text)?.let { out += it }
                val ms = modifiedAt(e.modified) * 1000
                if (positions != null) KoSidecar.position(rel, text, ms)?.let { positions += it.copy(device = "KOReader (synced folder)") }
                stamp?.let { seen[rel] = it }
            }
            // AnnotationSync's position files, when asked for.
            // AnnotationSync's position files: tiny, so the newest few are read every time, changed or not
            // (11 Dec: a file KOReader had rewritten went unread when the server's date for it didn't move).
            if (positions != null) for ((i, e) in entries.filter { isProgressFile(it.path) }.sortedByDescending { modifiedAt(it.modified) }.withIndex()) {
                val rel = dav.relative(e.path)
                val stamp = e.stamp
                if (i >= ALWAYS_READ_PLACES && stamp != null && known[rel] == stamp) { seen[rel] = stamp; continue }
                val bytes = dav.fetch(rel) ?: continue
                parseProgress(rel, String(bytes, Charsets.UTF_8))?.let(positions::add)
                stamp?.let { seen[rel] = it }
            }
            for (e in entries.filter { isSyncFile(it.path) }) {
                val rel = dav.relative(e.path)
                val stamp = e.stamp
                if (stamp != null && known[rel] == stamp) { seen[rel] = stamp; continue }
                val bytes = dav.fetch(rel) ?: continue
                val parsed = parse(rel, String(bytes, Charsets.UTF_8)) ?: continue
                stamp?.let { seen[rel] = it }
                out += parsed
            }
        }
        return out
    }

    /**
     * The plugins' files and KOReader's sidecars under [folder]: the whole tree is walked at most
     * every few hours (a library in author folders is hundreds of listings); in between, only the
     * folders that had such files last time are listed.
     */
    private fun filesUnder(folder: String): List<MoonReaderClient.Entry> {
        val key = dav.urlFor(folder)
        val now = System.currentTimeMillis()
        val known = dirsWithFiles[key]?.takeIf { now - it.first < WALK_EVERY_MS }?.second
        fun relevant(e: MoonReaderClient.Entry) = isSyncFile(e.path) || isProgressFile(e.path) || isSidecar(e.path)
        if (known != null) return known.flatMap { d ->
            runCatching { dav.list(dav.urlFor(d)) }.getOrElse { if (it is io.github.prithirajn.readync.net.AuthException) throw it else emptyList() }.filter { !it.folder }
        }
        val all = walk(folder, SUB_DEPTH).filter { relevant(it) }
        dirsWithFiles[key] = now to (listOf(folder) + all.map { dav.relative(it.path).substringBeforeLast('/').ifEmpty { "/" } }).distinct()
        return all
    }

    /**
     * The files in [folder] and up to [depth] levels below it (at most 1,500 folders looked in);
     * with [onlySidecars], stops at the first KOReader sidecar.
     */
    private fun walk(folder: String, depth: Int, onlySidecars: Boolean = false): List<MoonReaderClient.Entry> {
        val out = ArrayList<MoonReaderClient.Entry>()
        var level = listOf(folder)
        var seen = 0
        repeat(depth) {
            val next = ArrayList<String>()
            for (dir in level) {
                val entries = runCatching { dav.list(dav.urlFor(dir)) }.getOrElse { if (it is io.github.prithirajn.readync.net.AuthException) throw it else emptyList() }
                for (e in entries) {
                    if (e.folder) { if (++seen < 1500) next += dav.relative(e.path) }
                    else if (!onlySidecars) out += e
                    else if (isSidecar(e.path)) { out += e; return out }
                }
            }
            if (next.isEmpty()) return out
            level = next
        }
        return out
    }

    companion object {
        /** How far below a plugin or books folder files are looked for (Author/Book.sdr/metadata.epub.lua is 3). */
        const val SUB_DEPTH = 4
        /** How often the whole tree under a folder is walked again (new books, new author folders). */
        const val WALK_EVERY_MS = 2 * 3600_000L
        /** Per folder: when it was last walked, and the folders under it that had files then. */
        private val dirsWithFiles = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<String>>>()

        /** KOReader's own per-book settings file, in a book's ".sdr" folder. */
        internal fun isSidecar(path: String): Boolean {
            val parts = path.trimEnd('/').split('/')
            val name = parts.lastOrNull()?.lowercase() ?: return false
            val dir = parts.getOrNull(parts.size - 2)?.lowercase() ?: return false
            return dir.endsWith(".sdr") && name.startsWith("metadata.") && name.endsWith(".lua") && !name.endsWith(".old.lua")
        }

        private val hex32 = Regex("(?i)^[0-9a-f]{32}$")
        /** Position files read on every sync whatever their stamp: the most recently changed ones. */
        const val ALWAYS_READ_PLACES = 20

        private fun modifiedAt(m: String?): Long = m?.let { runCatching { java.time.ZonedDateTime.parse(it.trim(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() }.getOrNull() } ?: 0L

        /** A plugin's per-book file (not its progress or settings files). */
        internal fun isSyncFile(path: String): Boolean {
            val name = path.substringAfterLast('/')
            if (!name.endsWith(".json", true)) return false
            val lower = name.lowercase()
            if (lower.endsWith(".progress.json") || lower.startsWith("settings") || lower.startsWith("annotationsync") || lower == "sync.json") return false
            return true
        }

        /** AnnotationSync's per-book position file. */
        internal fun isProgressFile(path: String) = path.substringAfterLast('/').lowercase().endsWith(".progress.json")

        /** A position file: each device's place ({"Kindle": {"percentage": 0.42, "timestamp": "…"}}); the newest counts. */
        internal fun parseProgress(path: String, json: String, now: Long = System.currentTimeMillis() / 1000): KoPosition? {
            val o = runCatching { JSONObject(json.trim()) }.getOrNull() ?: return null
            var best: KoPosition? = null
            for (device in o.keys()) {
                val d = o.optJSONObject(device) ?: continue
                // A device AnnotationSync purged ({"removed": true, …}) isn't a place (11 Dec).
                if (d.optBoolean("removed", false)) continue
                val pct = d.optDouble("percentage", Double.NaN).takeIf { !it.isNaN() && it >= 0.0 }?.coerceAtMost(1.0) ?: continue
                val at = timeOf(d.optString("timestamp", "")) ?: d.optLong("timestamp", 0L).takeIf { it > 0 }?.let { if (it > 10_000_000_000L) it / 1000 else it } ?: continue
                // A device whose clock runs a day or more ahead would hide every other device's newer reading.
                if (at > now + 86_400) continue
                if (best == null || at > best.timestamp) {
                    val (docId, name) = nameOf(path.substringBeforeLast(".progress.json").substringBeforeLast(".PROGRESS.JSON") + ".json")
                    best = KoPosition(path, docId, name, pct, at, device, d.optInt("page", 0).takeIf { it > 0 }, fileNameOf(path),
                        xpointer = d.optString("xpointer", "").takeIf { it.startsWith("/body") && it.length < 4096 })
                }
            }
            return best
        }

        /**
         * The book's exact file name from a plugin's file named after it: AnnotationSync's "Use
         * filename" keeps it whole ("Dune - Frank Herbert.epub.json"); HighlightSync's ".sdr.json"
         * has characters changed, so it isn't exact. Null for files named by document ID.
         */
        internal fun fileNameOf(path: String): String? {
            val base = path.substringAfterLast('/').let { n ->
                when {
                    n.endsWith(".progress.json", true) -> n.dropLast(".progress.json".length)
                    n.endsWith(".json", true) -> n.dropLast(5)
                    else -> n
                }
            }
            if (hex32.matches(base) || base.endsWith(".sdr", true)) return null
            return base.takeIf { it.contains('.') }
        }

        /** What a sync file's name says about its book. */
        internal fun nameOf(path: String): Pair<String?, String?> {
            val base = path.substringAfterLast('/').removeSuffix(".json").removeSuffix(".JSON")
            if (hex32.matches(base)) return base.lowercase() to null
            // HighlightSync: the sidecar folder's name ("Red_Rising.sdr"), with characters other
            // than letters, digits, ".", "-" and "_" made "_".
            val name = base.removeSuffix(".sdr").removeSuffix(".SDR")
            return null to name.replace('_', ' ').replace(RX_1, " ").trim()
        }

        private fun timeOf(s: String?): Long? {
            val t = s?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            // KOReader writes local time: "2024-03-09 18:20:11".
            return runCatching {
                java.time.LocalDateTime.parse(t.replace(' ', 'T')).atZone(java.time.ZoneId.systemDefault()).toEpochSecond()
            }.getOrNull() ?: runCatching { java.time.OffsetDateTime.parse(t).toEpochSecond() }.getOrNull()
        }

        /** A plugin's file: a list (HighlightSync) or a map keyed by place (AnnotationSync). Null when it's neither. */
        internal fun parse(path: String, json: String): KoFile? {
            val t = json.trim()
            val entries: List<Pair<String?, JSONObject>> = when {
                t.startsWith("[") -> runCatching { JSONArray(t) }.getOrNull()?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { null to it } } }
                t.startsWith("{") -> runCatching { JSONObject(t) }.getOrNull()?.let { o ->
                    // Some versions wrap the list: {"annotations": [...]}.
                    o.optJSONArray("annotations")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { null to it } } }
                        ?: o.keys().asSequence().mapNotNull { k -> o.optJSONObject(k)?.let { k to it } }.toList()
                }
                else -> null
            } ?: return null
            val (docId, bookName) = nameOf(path)
            val list = entries.mapNotNull { (k, a) ->
                if (a.optBoolean("deleted", false)) return@mapNotNull null
                val text = a.optString("text", "").trim()
                // KOnnotation's sticker mark ("[sticker: pack/name]") is for the reader's page, not the note.
                val note = KoLabels.withoutSticker(a.optString("note", ""))?.trim()?.takeIf { it.isNotEmpty() }
                val isHighlight = a.has("pos0") && a.has("pos1")
                if (text.isEmpty() && note == null) return@mapNotNull null
                if (!isHighlight && note == null) return@mapNotNull null // a plain bookmark
                val created = timeOf(a.optString("datetime", "")) ?: timeOf(a.optString("datetime_updated", "")) ?: 0L
                val place = k ?: if (isHighlight) listOf(a.opt("pos0"), a.opt("pos1")).joinToString("||") { (it ?: "").toString() }
                    else "BOOKMARK|" + (a.opt("page") ?: "")
                // A note on a bookmark: KOReader fills "text" with "in <chapter>", so the note is what's kept.
                val bookmark = !isHighlight
                KoAnnotation(
                    key = place.takeIf { it.isNotBlank() && it != "BOOKMARK|" } ?: "$created|${text.take(40)}",
                    text = if (bookmark) note!! else text.ifEmpty { note ?: "" },
                    note = if (bookmark) null else note?.takeIf { text.isNotEmpty() },
                    bookmark = bookmark,
                    chapter = a.optString("chapter", "").trim().takeIf { it.isNotEmpty() },
                    pageno = a.optInt("pageno", 0).takeIf { it > 0 },
                    createdAt = created,
                    updatedAt = timeOf(a.optString("datetime_updated", "")),
                    spine = listOf(a.opt("pos0"), a.opt("page")).firstNotNullOfOrNull { p ->
                        (p as? String)?.let { RX_2.find(it)?.groupValues?.get(1)?.toIntOrNull()?.minus(1)?.takeIf { n -> n >= 0 } }
                    },
                    drawer = a.optString("drawer", "").takeIf { it.isNotEmpty() },
                    color = a.optString("color", "").takeIf { it.isNotEmpty() },
                    label = KoLabels.savedLabel(a),
                    sticker = KoStickers.refOf(a.optString("note", "")),
                )
            }
            val marks = entries.mapNotNull { (_, a) ->
                if (a.optBoolean("deleted", false) || a.has("pos0")) return@mapNotNull null
                val page = (a.opt("page") as? String)?.takeIf { it.startsWith("/body/") } ?: return@mapNotNull null
                val label = a.optString("text", "").trim().takeIf { it.isNotEmpty() && !it.startsWith("in ") }
                KoBookmark(page, label, timeOf(a.optString("datetime", "")) ?: 0L)
            }
            return KoFile(path, docId, bookName, list, fileName = fileNameOf(path), bookmarks = marks)
        }
    }
}
