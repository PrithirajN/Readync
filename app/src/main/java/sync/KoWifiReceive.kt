package io.github.prithirajn.readync.sync

import android.content.Context
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.prithirajn.readync.ReadyncApp
import io.github.prithirajn.readync.source.KoCalibre
import io.github.prithirajn.readync.source.KoStats
import io.github.prithirajn.readync.source.KoWifi
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File

/**
 * KOReader over Wi-Fi with nothing installed (24 Dec, see [KoWifi]): Readync listens for a while
 * (15 minutes, in a notification) on this phone's port 8080 for KOReader's "Export highlights ›
 * XMNote" and its WebDAV cloud storage (the statistics Cloud sync). Exported books are kept as
 * settings files with the Calibre connection's ([KoCalibreReceive]), so the next sync reads them like
 * KOReader's own; their reading time per day, and any statistics.sqlite3 put on the WebDAV, go into
 * reading days ([koreaderStats]).
 */
object KoWifiReceive {
    const val PASSWORD = "koWifi.password"
    const val INFO = "koWifi.info"
    const val OK_AT = "koWifi.okAt"
    const val ERROR = "koWifi.error"
    const val UNTIL = "koWifi.until"
    private const val WORK = "ko-wifi-receive"
    const val MINUTES = 15

    /** True only while this app's listener runs (an update or a stopped app leaves "until" behind; this says it's gone). */
    @Volatile var running = false

    /** filesDir/ko-wifi: "dav/" (the WebDAV files) and "days.json" (exported books' reading time). */
    @Volatile var dir: File? = null
    val davRoot: File? get() = dir?.let { File(it, "dav") }

    fun start(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<KoWifiWorker>().build())
    }

    fun stop(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(WORK)

    /** This phone's addresses on Wi-Fi or its hotspot, to type into KOReader. */
    fun addresses(): List<String> = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().filter { it.isSiteLocalAddress }.map { (ni.name ?: "") to it.hostAddress } }
            // Wi-Fi and the hotspot only (wlan, swlan, ap…): a mobile-data address can't be reached from the reader.
            .filter { (n, _) -> n.startsWith("wlan") || n.startsWith("swlan") || n.startsWith("ap") || n.startsWith("softap") || n.startsWith("wifi") || n.startsWith("eth") }
            .mapNotNull { it.second }.distinct()
    }.getOrDefault(emptyList())

    /** Keeps one book from the XMNote export: with its Json export (if that came), as one settings file; and its reading days. */
    @Synchronized
    fun keep(b: KoWifi.Book) {
        val key = KoWifi.keyOf(b.title, b.author)
        raw(key, "xm", b.raw)
        rebuild(key)
        if (b.days.isEmpty()) return
        val d = dir ?: return
        d.mkdirs()
        val f = File(d, "days.json")
        val all = runCatching { JSONObject(f.readText()) }.getOrNull() ?: JSONObject()
        val days = JSONObject()
        for ((day, v) in b.days) days.put(day, org.json.JSONArray().put(v.first).put(v.second))
        all.put(key, JSONObject().put("title", b.title).put("author", b.author).put("days", days))
        f.writeText(all.toString())
    }

    /** A Json export uploaded to the WebDAV: each book in it, with its XMNote export (if that came). Returns how many books and highlights. */
    @Synchronized
    fun keepExport(file: File): Pair<Int, Int> {
        if (!file.name.endsWith(".json", true)) return 0 to 0
        val docs = KoWifi.exportDocs(runCatching { file.readText() }.getOrDefault(""))
        var entries = 0
        for (doc in docs) {
            val key = KoWifi.keyOf(doc.optString("title"), doc.optString("author"))
            raw(key, "ex", doc)
            rebuild(key)
            entries += doc.optJSONArray("entries")?.length() ?: 0
        }
        return docs.size to entries
    }

    private fun books(): File? = dir?.let { File(it, "books").apply { mkdirs() } }

    private fun raw(key: String, kind: String, json: JSONObject) {
        books()?.let { File(it, key.removePrefix("wifi:") + ".$kind.json").writeText(json.toString()) }
    }

    private fun rawOf(key: String, kind: String): JSONObject? =
        books()?.let { File(it, key.removePrefix("wifi:") + ".$kind.json") }?.takeIf { it.exists() }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }

    /** The book's settings file again from what both exports brought, kept for the KOReader sync to read. */
    private fun rebuild(key: String) {
        val text = KoWifi.combined(rawOf(key, "xm"), rawOf(key, "ex"))
        KoCalibreReceive.saveItems(listOf(KoCalibre.Item(key, text, System.currentTimeMillis() / 1000)), "Wi-Fi")
    }

    /** What came in for reading days: exported books' time per day, and statistics databases put on the WebDAV. */
    fun statsBooks(): List<KoStats.Book> {
        val out = ArrayList<KoStats.Book>()
        dir?.let { File(it, "days.json") }?.takeIf { it.exists() }?.let { f ->
            val all = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return@let
            for (k in all.keys()) {
                val o = all.optJSONObject(k) ?: continue
                val days = o.optJSONObject("days") ?: continue
                val map = days.keys().asSequence().associateWith { day ->
                    val a = days.optJSONArray(day)
                    KoStats.Day(pages = 0, seconds = a?.optLong(0) ?: 0L, total = 0)
                }
                out += KoStats.Book(null, o.optString("title"), o.optString("author").takeIf { it.isNotBlank() }, map)
            }
        }
        davRoot?.walkTopDown()?.filter { it.isFile && it.name == "statistics.sqlite3" }?.forEach { out += KoStats.read(it.readBytes()) }
        return out
    }

    fun describe(books: Int, entries: Int, files: Int): String = listOfNotNull(
        if (books > 0) "$books book${if (books == 1) "" else "s"}, $entries highlight${if (entries == 1) "" else "s"} and note${if (entries == 1) "" else "s"}" else null,
        if (files > 0) "$files file${if (files == 1) "" else "s"} by WebDAV" else null,
    ).joinToString(" \u00B7 ")
}

/** Listens for KOReader's XMNote export and WebDAV for [KoWifiReceive.MINUTES] minutes. */
class KoWifiWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo = KoCalibreReceive.note(applicationContext, "Starting\u2026")

    override suspend fun doWork(): Result = io.github.prithirajn.readync.sync.AppBusy.job("KOReader over Wi-Fi") { work() }

    private suspend fun work(): Result {
        val app = applicationContext as ReadyncApp
        val store = app.store
        val root = KoWifiReceive.davRoot ?: return Result.failure()
        val until = System.currentTimeMillis() + KoWifiReceive.MINUTES * 60_000L
        store.update { it.copy(extras = it.extras + (KoWifiReceive.UNTIL to until.toString()) - KoWifiReceive.ERROR) }
        val books = java.util.concurrent.atomic.AtomicInteger()
        val entries = java.util.concurrent.atomic.AtomicInteger()
        val files = java.util.concurrent.atomic.AtomicInteger()
        val changed = java.util.concurrent.atomic.AtomicBoolean(false)
        fun info() = KoWifiReceive.describe(books.get(), entries.get(), files.get())
        fun status() = KoCalibreReceive.note(applicationContext,
            if (books.get() + files.get() == 0) "In KOReader: Export highlights \u203A XMNote, or Cloud sync. Listening for ${KoWifiReceive.MINUTES} minutes."
            else "Received ${info()}. Still listening.")
        runCatching { setForeground(status()) }
        val server = KoWifi.Server(
            davRoot = root.apply { mkdirs() },
            password = store.snapshot.extras[KoWifiReceive.PASSWORD]?.takeIf { it.isNotBlank() },
            onBook = { b -> KoWifiReceive.keep(b); books.incrementAndGet(); entries.addAndGet(b.entries); changed.set(true) },
            onFile = { _, f ->
                files.incrementAndGet()
                // KOReader's Json export uploaded here: its books, with their highlights' styles and places.
                val (n, e) = KoWifiReceive.keepExport(f)
                if (n > 0) { books.addAndGet(n); entries.addAndGet(e) }
                changed.set(true)
            },
        )
        try {
            server.start()
        } catch (e: Exception) {
            store.update { it.copy(extras = it.extras + (KoWifiReceive.ERROR to "Couldn't listen on port ${KoWifi.PORT}: ${e.message ?: "it's in use"}") - KoWifiReceive.UNTIL) }
            return Result.failure()
        }
        KoWifiReceive.running = true
        try {
            var quietFor = 0
            while (System.currentTimeMillis() < until && !isStopped) {
                delay(2_000)
                if (changed.get()) quietFor++
                // A few seconds after the last book or file came in: note it and sync, once per batch.
                if (changed.get() && quietFor >= 3) {
                    changed.set(false)
                    quietFor = 0
                    val info = info()
                    store.update { it.copy(extras = it.extras + mapOf(KoWifiReceive.INFO to info, KoWifiReceive.OK_AT to System.currentTimeMillis().toString()) - KoWifiReceive.ERROR) }
                    store.log(null, "KOReader over Wi-Fi: $info")
                    runCatching { setForeground(status()) }
                    SyncWorker.runNow(applicationContext)
                }
            }
        } finally {
            KoWifiReceive.running = false
            server.stop()
            store.update { it.copy(extras = it.extras - KoWifiReceive.UNTIL) }
        }
        return Result.success()
    }
}
