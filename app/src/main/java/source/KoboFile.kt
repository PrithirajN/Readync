package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.Snapshot

/**
 * A Kobo e-reader's own library file (.kobo/KoboReader.sqlite, 23 Dec): every book on it with how
 * far you are, whether it's finished and when you last read it, and your highlights and notes,
 * including books you copied onto it yourself, which Kobo's account (and so its StoryGraph sync and
 * Readync's Kobo source) never sees. Read-only: the file is copied and opened read-only, never written.
 *
 * Where the file comes from:
 * - a folder: the Kobo plugged into the phone with a USB cable (it shows as a drive), or a folder a
 *   sync app (Syncthing on the Kobo, say) keeps it in. Chosen once; read each sync it's there.
 * - wirelessly, an SSH server on the Kobo itself (NiLuJe's tools for Kobo, switched on from
 *   NickelMenu, run it beside Kobo's own reader; no KOReader needed): the file read over SFTP with a
 *   key Readync makes, or the Kobo's empty root password.
 */
object KoboFile {
    const val FOLDER = "kobofile.folder"
    private const val ERROR = "kobofile.error"
    private const val OK = "kobofile.ok"
    private const val STAMP = "kobofile.stamp"
    const val ORIGIN = "kobofile"
    const val ON_DEVICE = "/mnt/onboard/.kobo/KoboReader.sqlite"

    /** The library file's bytes from a chosen folder (and its "-wal" journal, newer changes, when there), or null when it isn't reachable (the Kobo unplugged). Set by the app. */
    @Volatile var reader: ((String) -> Pair<ByteArray, ByteArray?>?)? = null
    /** Opens a copy of the file (with its journal) and reads it (Android's SQLite). Set by the app. */
    @Volatile var opener: ((ByteArray, ByteArray?) -> Library)? = null

    private const val SSH = "kobofile.ssh"
    /** Readync's private key for the Kobo; sealed at rest (".secret"). */
    private const val SSH_KEY = "kobofile.sshKey.secret"

    fun folder(s: Snapshot): String? = s.extras[FOLDER]?.takeIf { it.isNotBlank() }

    /** The Kobo's SSH sign-in, when set: address, port, user, its key's public line, and whether it's the empty password. */
    fun ssh(s: Snapshot): io.github.prithirajn.readync.data.KoSshAccount? {
        val o = s.extras[SSH]?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: return null
        val host = o.optString("host").takeIf { it.isNotBlank() } ?: return null
        val blank = o.optBoolean("blank")
        return io.github.prithirajn.readync.data.KoSshAccount(
            host = host, port = o.optInt("port", 22), user = o.optString("user").ifBlank { "root" },
            privateKey = if (blank) null else s.extras[SSH_KEY], publicKey = o.optString("pub").ifBlank { null },
            password = if (blank) "" else null,
        )
    }

    fun setSsh(s: Snapshot, host: String?, port: Int = 22, user: String = "root", blank: Boolean = false, key: Pair<String, String>? = null): Snapshot {
        if (host.isNullOrBlank()) return s.copy(extras = s.extras - SSH - SSH_KEY - ERROR - STAMP)
        val o = org.json.JSONObject().put("host", host.trim()).put("port", port).put("user", user.ifBlank { "root" }).put("blank", blank)
        (key?.second ?: s.extras[SSH]?.let { runCatching { org.json.JSONObject(it).optString("pub") }.getOrNull() }?.ifBlank { null })?.let { o.put("pub", it) }
        var e = s.extras + (SSH to o.toString()) - ERROR - STAMP
        if (key != null) e = e + (SSH_KEY to key.first)
        return s.copy(extras = e)
    }

    /** Set up at all: a folder, or the Kobo over SSH. */
    fun on(s: Snapshot): Boolean = folder(s) != null || ssh(s) != null
    fun error(s: Snapshot): String? = s.extras[ERROR]?.takeIf { it.isNotBlank() }
    fun okAt(s: Snapshot): Long = s.extras[OK]?.toLongOrNull() ?: 0L
    fun note(s: Snapshot, error: String?): Snapshot = s.copy(extras = s.extras + (OK to System.currentTimeMillis().toString()) + (ERROR to (error ?: "")))
    fun set(s: Snapshot, folder: String?): Snapshot = if (folder == null) s.copy(extras = s.extras - FOLDER - ERROR - STAMP) else s.copy(extras = s.extras + (FOLDER to folder) - ERROR - OK - STAMP)
    /** A hash of the last file read, so an unchanged one isn't read again. */
    fun stamp(s: Snapshot): String? = s.extras[STAMP]
    fun stamped(s: Snapshot, stamp: String): Snapshot = s.copy(extras = s.extras + (STAMP to stamp))

    data class Item(
        val contentId: String,
        val title: String,
        val author: String?,
        /** 0–1. */
        val fraction: Double,
        val finished: Boolean,
        /** Unix ms. */
        val lastRead: Long,
        val sideloaded: Boolean,
        val highlights: List<MoonHighlight>,
    )

    data class Library(val items: List<Item>)

    /** The file's books as positions Readync's reading-app import takes (the same path as Moon+ and Librera). */
    fun positions(lib: Library): List<MoonPosition> = lib.items.filter { it.fraction > 0.0 || it.finished || it.highlights.isNotEmpty() }.map { i ->
        val file = i.contentId.substringAfterLast('/').ifBlank { i.title }
        MoonPosition(
            path = "$ORIGIN:" + i.contentId.lowercase(),
            fileName = file,
            savedAt = i.lastRead,
            chapter = null,
            fraction = if (i.finished) 1.0 else i.fraction.coerceIn(0.0, 1.0),
            title = i.title,
            highlights = i.highlights,
            author = i.author,
        )
    }

    /** "2024-05-01T10:20:30Z", "…30.123", "…30+00:00": Kobo writes all of these. Unix ms, or 0. */
    fun time(v: String?): Long {
        val t = v?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
        runCatching { return java.time.Instant.parse(t).toEpochMilli() }
        runCatching { return java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli() }
        runCatching { return java.time.LocalDateTime.parse(t.removeSuffix("Z")).atZone(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() }
        return 0L
    }
}
