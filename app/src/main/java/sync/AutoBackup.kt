package io.github.prithirajn.readync.sync

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import io.github.prithirajn.readync.data.Demo
import io.github.prithirajn.readync.data.KeystoreSecrets
import io.github.prithirajn.readync.data.Secrets
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.net.ServiceException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backups on a schedule, like Mihon's (11 Dec): everything a second phone needs to carry on from
 * exactly where this one is: the library and every place in every book, highlights, sessions,
 * tracker and service sign-ins, matches, price watches, settings, the app's own preferences (reading
 * mode, bedtime, cards, lending…), your photos (covers, spines) and, unless you leave them out,
 * the book files Readync keeps.
 *
 * Sealed with a password you choose ([Vault]); the schedule keeps only the key made from it, sealed
 * by this phone's Keystore. Kept in a folder on the phone, and if you want, in your Google Drive or
 * on a WebDAV server. The newest few are kept in each place, older ones removed.
 *
 * Not in it: the on-device AI model (downloaded again), pictures cached from the web, and sites
 * you signed in to inside Readync's own browser (their cookies stay on this phone).
 */
object AutoBackup {
    const val FORMAT = "readync-backup"
    const val VERSION = 2
    private const val PREFS = "auto-backup"
    /** Ask for the password again after this long, so it isn't forgotten (as Signal asks for its PIN). */
    const val CHECK_EVERY_MS = 21L * 24 * 3600_000

    /** Inside the sealed file secrets are plain: the whole file is what's sealed. */
    private object Open : Secrets {
        override fun seal(plain: String) = plain
        override fun open(sealed: String): String? = sealed
    }

    // ---- settings ----

    data class Settings(
        /** Hours between backups; 0 is off. */
        val everyHours: Int = 0,
        /** How many to keep in each place. */
        val keep: Int = 4,
        /** Book files (EPUBs Readync keeps, web chapters) too. */
        val books: Boolean = true,
        /** The folder chosen on the phone (a document tree); null keeps them in Readync's own folder. */
        val folder: String? = null,
        val drive: Boolean = false,
        val davServer: String? = null,
        val davUser: String? = null,
        val hasKey: Boolean = false,
        val lastAt: Long = 0,
        val lastSize: Long = 0,
        val lastError: String? = null,
        val lastWhere: String? = null,
        val checkedAt: Long = 0,
    ) {
        val on get() = everyHours > 0 && hasKey
        val dav get() = !davServer.isNullOrBlank()
    }

    private fun prefs(c: Context): SharedPreferences = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val sealer by lazy { KeystoreSecrets() }

    fun settings(c: Context): Settings = prefs(c).let { p ->
        Settings(
            everyHours = p.getInt("every", 0), keep = p.getInt("keep", 4), books = p.getBoolean("books", true),
            folder = p.getString("folder", null), drive = p.getBoolean("drive", false),
            davServer = p.getString("davServer", null), davUser = p.getString("davUser", null),
            hasKey = key(c) != null,
            lastAt = p.getLong("lastAt", 0), lastSize = p.getLong("lastSize", 0), lastError = p.getString("lastError", null),
            lastWhere = p.getString("lastWhere", null), checkedAt = p.getLong("checkedAt", 0),
        )
    }

    fun edit(c: Context, block: SharedPreferences.Editor.() -> Unit) { prefs(c).edit().apply(block).apply(); changes.value++ }

    /** Bumped on every change, so the card shows it. */
    val changes = kotlinx.coroutines.flow.MutableStateFlow(0)

    private fun key(c: Context): Vault.Key? = prefs(c).getString("key", null)?.let { sealer.open(it) }?.let { Vault.Key.decode(it) }

    /** Sets (or changes) the password: the key made from it is kept, never the password. Slow (PBKDF2). */
    fun setPassword(c: Context, password: String) {
        if (password.length < Vault.MIN_PASSWORD) throw ServiceException("Use a password of at least ${Vault.MIN_PASSWORD} characters")
        val k = Vault.derive(password)
        edit(c) { putString("key", sealer.seal(k.encode())); putString("check", k.check()); putLong("checkedAt", System.currentTimeMillis()) }
    }

    /** Whether [password] is the one backups are sealed with. Slow (PBKDF2). */
    fun isPassword(c: Context, password: String): Boolean {
        val k = key(c) ?: return false
        return Vault.derive(password, k.salt, k.iterations).check() == k.check()
    }

    /** The password checked (the reminder): asked again in three weeks. */
    fun checked(c: Context) = edit(c) { putLong("checkedAt", System.currentTimeMillis()) }

    fun davPassword(c: Context): String? = prefs(c).getString("davPassword", null)?.let { sealer.open(it) }
    fun setDav(c: Context, server: String?, user: String?, password: String?) = edit(c) {
        if (server.isNullOrBlank()) { remove("davServer"); remove("davUser"); remove("davPassword") }
        else { putString("davServer", server.trim()); putString("davUser", user?.trim()); putString("davPassword", sealer.seal(password ?: "")) }
    }

    /** Turns the schedule and its password off; backups already made stay where they are. */
    fun forget(c: Context) = edit(c) { putInt("every", 0); remove("key"); remove("check") }

    // ---- places ----

    /** Readync's own folder, when no folder was chosen (removed with the app: choose a folder to keep them). */
    fun ownDir(c: Context): File = File(c.getExternalFilesDir(null) ?: c.filesDir, "backups").apply { mkdirs() }

    fun places(c: Context, s: Settings = settings(c)): List<BackupPlace> = listOfNotNull(
        s.folder?.let { FolderPlace(c, Uri.parse(it)) } ?: DirPlace(ownDir(c)),
        if (s.drive) DrivePlace { MoreExports.googleToken?.invoke() } else null,
        if (s.dav) WebDavPlace(s.davServer!!, s.davUser ?: "", davPassword(c) ?: "") else null,
    )

    /** A plain folder (Readync's own). */
    class DirPlace(private val dir: File) : BackupPlace {
        override val label = "this phone"
        override fun list() = dir.listFiles()?.filter { BackupNames.isOurs(it.name) }?.map { BackupPlace.Item(it.path, it.name, it.length(), it.lastModified()) } ?: emptyList()
        override fun put(name: String, file: File) { val t = File(dir, "$name.part"); file.copyTo(t, overwrite = true); t.renameTo(File(dir, name)) }
        override fun get(item: BackupPlace.Item, out: java.io.OutputStream) { File(item.id).inputStream().use { it.copyTo(out) } }
        override fun delete(item: BackupPlace.Item) { File(item.id).delete() }
    }

    // ---- what goes in ----

    /** Top-level things in the app's files that aren't yours to carry over, or come back by themselves. */
    private val SKIP_FILES = setOf("models", "model-cache", "soundfont", "sim", "ad-hosts.txt", "last-crash.txt", "last-exit.txt", "backup-work", "shares")
    /** Book files: big; left out if you choose. */
    val BOOK_DIRS = setOf("books", "book-copies", "webchapters")
    /** Preferences that are this phone's alone (or this schedule's: its key is sealed by this phone). */
    private val SKIP_PREFS = setOf("crashlog", "startup", PREFS)

    private fun skipFile(top: String, books: Boolean) =
        top.startsWith("tracker-sync.json") || top in SKIP_FILES || (!books && top in BOOK_DIRS) ||
            top.startsWith(".") || top.startsWith("PersistedInstallation") || top.startsWith("generatefid") || top.startsWith("profileinstaller")

    /** The app's own preference files: those with plain names (libraries' are named like packages). */
    private fun prefNames(c: Context): List<String> = File(c.applicationInfo.dataDir, "shared_prefs").listFiles()
        ?.map { it.name.removeSuffix(".xml") }?.filter { !it.contains('.') && it !in SKIP_PREFS && !it.startsWith("_") }?.sorted() ?: emptyList()

    internal fun prefsToJson(all: Map<String, *>): JSONObject {
        val o = JSONObject()
        for ((k, v) in all) when (v) {
            is String -> o.put(k, JSONObject().put("s", v))
            is Int -> o.put(k, JSONObject().put("i", v))
            is Long -> o.put(k, JSONObject().put("l", v))
            is Float -> o.put(k, JSONObject().put("f", v.toDouble()))
            is Boolean -> o.put(k, JSONObject().put("b", v))
            is Set<*> -> o.put(k, JSONObject().put("ss", JSONArray(v.filterIsInstance<String>())))
        }
        return o
    }

    internal fun jsonToPrefs(o: JSONObject, e: SharedPreferences.Editor) {
        for (k in o.keys()) {
            val v = o.optJSONObject(k) ?: continue
            when {
                v.has("s") -> e.putString(k, v.getString("s"))
                v.has("i") -> e.putInt(k, v.getInt("i"))
                v.has("l") -> e.putLong(k, v.getLong("l"))
                v.has("f") -> e.putFloat(k, v.getDouble("f").toFloat())
                v.has("b") -> e.putBoolean(k, v.getBoolean("b"))
                v.has("ss") -> e.putStringSet(k, v.getJSONArray("ss").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
            }
        }
    }

    /** What a backup holds, as its first entry says. */
    data class Manifest(val at: Long, val app: String, val phone: String, val books: Int, val files: Int, val withBooks: Boolean)

    /** Writes the backup's contents (not yet sealed) as a zip. */
    fun pack(c: Context, s: Snapshot, books: Boolean, out: java.io.OutputStream, appVersion: String): Manifest {
        val files = c.filesDir
        val list = ArrayList<Pair<String, File>>()
        files.listFiles()?.sortedBy { it.name }?.forEach { top ->
            if (skipFile(top.name, books)) return@forEach
            top.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".tmp") }.forEach { f ->
                list += f.relativeTo(files).invariantSeparatorsPath to f
            }
        }
        val m = Manifest(System.currentTimeMillis(), appVersion, android.os.Build.MODEL ?: "phone", s.books.size, list.size, books)
        ZipOutputStream(out).use { z ->
            fun text(name: String, t: String) { z.putNextEntry(ZipEntry(name)); z.write(t.toByteArray()); z.closeEntry() }
            text("readync.json", JSONObject().put("format", FORMAT).put("v", VERSION).put("at", m.at).put("app", m.app)
                .put("phone", m.phone).put("books", m.books).put("files", m.files).put("withBooks", books).toString())
            text("snapshot.json", Store.encode(s.copy(running = false), Open).put("exportedAt", m.at).toString())
            val prefs = JSONObject()
            for (n in prefNames(c)) prefs.put(n, prefsToJson(c.getSharedPreferences(n, Context.MODE_PRIVATE).all))
            text("prefs.json", prefs.toString())
            for ((rel, f) in list) {
                z.putNextEntry(ZipEntry("files/$rel").apply { time = f.lastModified() })
                runCatching { f.inputStream().use { it.copyTo(z, 64 * 1024) } }
                z.closeEntry()
            }
        }
        return m
    }

    /** A work folder of its own for each backup made or opened (a scheduled one may run alongside). */
    private fun work(c: Context) = File(File(c.cacheDir, "backup-work"), System.nanoTime().toString()).apply { mkdirs() }

    /** Makes a sealed backup in a work file. */
    fun make(c: Context, store: Store, key: Vault.Key, books: Boolean, appVersion: String): Pair<File, Manifest> {
        val dir = work(c)
        val zip = File(dir, "plain.zip")
        try {
            val m = zip.outputStream().buffered().use { pack(c, store.snapshot, books, it, appVersion) }
            val sealed = File(dir, "sealed.rdbk")
            zip.inputStream().buffered().use { i -> sealed.outputStream().buffered().use { o -> Vault.seal(i, o, key) } }
            zip.delete()
            return sealed to m
        } catch (e: Throwable) {
            // A backup that couldn't be made (phone full, say) leaves no half-made copy behind.
            dir.deleteRecursively()
            throw e
        }
    }

    /** Backs up now, to every place set; the newest [Settings.keep] stay in each. Blocking; network. */
    fun run(c: Context, store: Store, appVersion: String): String? {
        if (Demo.on) return "Not while the sample library is showing"
        val s = settings(c)
        val key = key(c) ?: return "Set a password for backups first".also { edit(c) { putString("lastError", it) } }
        // A phone with nothing on it yet (a new one) makes no backup: an empty one would push real ones
        // out of the places they share (the newest few are kept).
        if (store.snapshot.books.isEmpty() && store.snapshot.account == null) return "Nothing to back up yet".also { edit(c) { putString("lastError", it) } }
        val (file, _) = try { make(c, store, key, s.books, appVersion) } catch (e: Exception) {
            val why = e.message ?: "Couldn't make the backup"
            edit(c) { putString("lastError", why) }
            return why
        }
        val name = BackupNames.make()
        val done = ArrayList<String>()
        val failed = ArrayList<String>()
        for (p in places(c, s)) {
            try {
                p.put(name, file)
                done += p.label
                // The newest few stay; older ones (Readync's only) go.
                runCatching { p.list().sortedByDescending { it.name }.drop(s.keep.coerceAtLeast(1)).forEach { p.delete(it) } }
            } catch (e: Exception) {
                failed += "${p.label}: ${e.message ?: "failed"}"
            }
        }
        val size = file.length()
        file.parentFile?.deleteRecursively()
        edit(c) {
            if (done.isNotEmpty()) { putLong("lastAt", System.currentTimeMillis()); putLong("lastSize", size); putString("lastWhere", done.joinToString(", ")) }
            if (failed.isEmpty()) remove("lastError") else putString("lastError", failed.joinToString("; "))
        }
        return failed.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    // ---- back in ----

    /** An opened backup, ready to put in place: what it holds and the snapshot in it. */
    class Opened(val manifest: Manifest, val snapshot: Snapshot, internal val zip: File)

    /** Opens a sealed backup with its password (into a work file). Wrong password: an error, nothing changed. */
    fun open(c: Context, sealed: java.io.InputStream, password: String): Opened {
        val dir = work(c)
        val zip = File(dir, "restore.zip")
        zip.outputStream().buffered().use { o -> Vault.open(sealed.buffered(), o) { h -> Vault.derive(password, h.salt, h.iterations) } }
        var manifest: Manifest? = null
        var snap: Snapshot? = null
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                when (e.name) {
                    "readync.json" -> JSONObject(String(z.readBytes())).let { o ->
                        if (o.optString("format") != FORMAT) throw ServiceException("That isn't a Readync backup")
                        if (o.optInt("v") > VERSION) throw ServiceException("That backup is from a newer Readync: update the app first")
                        manifest = Manifest(o.optLong("at"), o.optString("app"), o.optString("phone"), o.optInt("books"), o.optInt("files"), o.optBoolean("withBooks"))
                    }
                    "snapshot.json" -> snap = Store.decode(JSONObject(String(z.readBytes())), Open).copy(running = false)
                }
                if (manifest != null && snap != null) break
            }
        }
        return Opened(manifest ?: throw ServiceException("The backup is damaged"), snap ?: throw ServiceException("The backup is damaged"), zip)
    }

    /**
     * Puts an opened backup in place of what's on this phone: its files, preferences and data. The
     * app is then started again, so everything reads what came back. [keepOther]: Readync stays on
     * the other phone too, and that one keeps sending.
     */
    fun restore(c: Context, store: Store, o: Opened, keepOther: Boolean) {
        val files = c.filesDir.canonicalFile
        val cleared = HashSet<String>()
        ZipInputStream(o.zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                when {
                    e.name == "prefs.json" -> {
                        val all = JSONObject(String(z.readBytes()))
                        for (n in all.keys()) {
                            if (n.contains('.') || n in SKIP_PREFS) continue
                            val ed = c.getSharedPreferences(n, Context.MODE_PRIVATE).edit().clear()
                            jsonToPrefs(all.getJSONObject(n), ed)
                            ed.commit()
                        }
                    }
                    e.name.startsWith("files/") && !e.isDirectory -> {
                        val rel = e.name.removePrefix("files/")
                        val top = rel.substringBefore('/')
                        if (skipFile(top, books = true)) continue
                        val dest = File(files, rel).canonicalFile
                        // Nothing outside the app's own files, whatever a file says.
                        if (!dest.path.startsWith(files.path + File.separator)) continue
                        // A folder in the backup replaces this phone's (so nothing stale stays).
                        if (cleared.add(top)) File(files, top).takeIf { it.isDirectory }?.deleteRecursively()
                        dest.parentFile?.mkdirs()
                        val tmp = File(dest.path + ".part")
                        tmp.outputStream().use { z.copyTo(it, 64 * 1024) }
                        if (!tmp.renameTo(dest)) { dest.delete(); tmp.renameTo(dest) }
                        if (e.time > 0) dest.setLastModified(e.time)
                    }
                }
            }
        }
        store.replace(if (keepOther) PostingDevice.keep(o.snapshot) else PostingDevice.claim(c, o.snapshot))
        store.flush()
        o.zip.parentFile?.deleteRecursively()
    }

    /** An opened backup not put in place: its unsealed copy goes at once (it holds your sign-ins). */
    fun discard(o: Opened) { o.zip.parentFile?.deleteRecursively() }

    /** Work left from a backup cut off midway (the app stopped): removed at start. */
    fun cleanUp(c: Context) { runCatching { File(c.cacheDir, "backup-work").deleteRecursively(); File(c.cacheDir, "backup-fetch.rdbk").delete() } }

    /** Starts Readync again (after a restore), on its first screen. */
    fun restartApp(c: Context) {
        val i = c.packageManager.getLaunchIntentForPackage(c.packageName)?.apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK) } ?: return
        val pi = android.app.PendingIntent.getActivity(c, 0, i, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_CANCEL_CURRENT)
        (c.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager).set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 400, pi)
        Runtime.getRuntime().exit(0)
    }
}
