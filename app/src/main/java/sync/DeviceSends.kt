package io.github.prithirajn.readync.sync

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.prithirajn.readync.ReadyncApp
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.source.BookCopies
import io.github.prithirajn.readync.source.CrossPointDevice
import io.github.prithirajn.readync.source.NovelShelf
import io.github.prithirajn.readync.source.Opds
import io.github.prithirajn.readync.source.ShelfPictures
import io.github.prithirajn.readync.source.WebNovels
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Send to CrossPoint (8 Dec): EPUBs go to your reader over your Wi-Fi while its File transfer
 * screen is open, from a book's own copy here, a catalog (OPDS), a file shared to the app, or a
 * web novel made into one EPUB. Each send is a job kept in the store (waiting, sending, on the
 * reader, or failed with why), so nothing is lost if the reader isn't there yet: waiting ones are
 * tried again when it answers.
 *
 * One book is one file on the reader: a book already there is replaced where it is (see
 * [CrossPointDevice.sendBook]); a web novel keeps its chapters' places as it grows (see [NovelShelf]).
 */
object DeviceSends {
    const val KEY = "deviceSends"
    const val HOST = "device.host"
    const val HOST_NAME = "device.hostName"
    const val FOLDER = "device.folder"
    fun pathKey(doc: String) = "device.path.$doc"
    fun autoKey(doc: String) = "device.auto.$doc"
    fun sentChaptersKey(doc: String) = "device.chapters.$doc"

    enum class Kind { COPY, FILE, WEBNOVEL, OPDS, SHELF }

    /** The reader's web novel index (/RoyalRoad/library.json), as last read. */
    const val SHELF_LIB = "shelf.library"
    /** "0": chapters' pictures are left out of web novel books. */
    const val SHELF_IMAGES = "shelf.images"

    /** A web novel job: get (download or add new chapters), fresh (all again), check (every book), updateAll. */
    fun shelfJob(op: String, title: String, url: String? = null, range: NovelShelf.Range? = null, note: String? = null): Job {
        val src = JSONObject().put("op", op).put("url", url ?: JSONObject.NULL)
        if (range != null) src.put("from", range.from).put("to", range.to ?: 0)
        return Job(newId(), Kind.SHELF, title, source = src.toString(), note = note)
    }

    /** Books in the reader's index, as last read. */
    fun shelf(s: io.github.prithirajn.readync.data.Snapshot): List<NovelShelf.Entry> =
        runCatching { NovelShelf.entries(JSONObject(s.extras[SHELF_LIB] ?: "{}")) }.getOrDefault(emptyList()).sortedBy { it.title.lowercase() }
    enum class State { WAITING, SENDING, DONE, FAILED }

    data class Job(
        val id: String,
        val kind: Kind,
        val title: String,
        val author: String? = null,
        val document: String? = null,
        /** A file here (FILE), or an OPDS acquisition: server id, link, type. */
        val source: String? = null,
        val state: State = State.WAITING,
        val note: String? = null,
        val at: Long = System.currentTimeMillis() / 1000,
        val path: String? = null,
        val bytes: Long = 0,
    ) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("kind", kind.name).put("title", title).put("author", author ?: JSONObject.NULL)
            .put("document", document ?: JSONObject.NULL).put("source", source ?: JSONObject.NULL).put("state", state.name)
            .put("note", note ?: JSONObject.NULL).put("at", at).put("path", path ?: JSONObject.NULL).put("bytes", bytes)

        companion object {
            fun fromJson(o: JSONObject) = Job(
                o.optString("id"), runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.FILE), o.optString("title"),
                o.optString("author").takeIf { !o.isNull("author") && it.isNotBlank() }, o.optString("document").takeIf { !o.isNull("document") && it.isNotBlank() },
                o.optString("source").takeIf { !o.isNull("source") && it.isNotBlank() }, runCatching { State.valueOf(o.optString("state")) }.getOrDefault(State.WAITING),
                o.optString("note").takeIf { !o.isNull("note") && it.isNotBlank() }, o.optLong("at"), o.optString("path").takeIf { !o.isNull("path") && it.isNotBlank() }, o.optLong("bytes"),
            )
        }
    }

    /** What's being sent now: job id -> its step ("Sending · 2.1 of 4.0 MB"). */
    val live = MutableStateFlow<Map<String, String>>(emptyMap())

    fun jobs(s: io.github.prithirajn.readync.data.Snapshot): List<Job> =
        runCatching { JSONArray(s.extras[KEY] ?: "[]").let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Job::fromJson) } } }.getOrDefault(emptyList())

    internal fun save(store: Store, f: (List<Job>) -> List<Job>) = store.update { s ->
        val list = f(jobs(s)).sortedByDescending { it.at }
        // The newest 60, and nothing finished more than 30 days ago.
        val now = System.currentTimeMillis() / 1000
        val kept = list.filter { it.state != State.DONE || now - it.at < 30 * 86400L }.take(60)
        s.copy(extras = s.extras + (KEY to JSONArray().apply { kept.forEach { put(it.toJson()) } }.toString()))
    }

    fun update(store: Store, id: String, f: (Job) -> Job) = save(store) { l -> l.map { if (it.id == id) f(it) else it } }

    /** Adds a send (one waiting send per book at a time) and starts sending. */
    fun add(context: Context, store: Store, job: Job) {
        save(store) { l -> l.filterNot { it.state == State.WAITING && ((job.document != null && it.document == job.document) || (job.kind == Kind.SHELF && it.kind == Kind.SHELF && it.source == job.source)) } + job }
        start(context)
    }

    fun start(context: Context) {
        val req = OneTimeWorkRequestBuilder<DeviceSendWorker>().addTag("device-send").build()
        WorkManager.getInstance(context).enqueueUniqueWork("device-send", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    fun retry(context: Context, store: Store, id: String) {
        update(store, id) { it.copy(state = State.WAITING, note = null, at = System.currentTimeMillis() / 1000) }
        start(context)
    }

    fun remove(store: Store, id: String) {
        // A shared file waiting here goes with its job (it was left behind before).
        jobs(store.snapshot).firstOrNull { it.id == id }?.takeIf { it.kind == Kind.FILE || it.kind == Kind.OPDS }?.source
            ?.let { File(it) }?.takeIf { it.parentFile?.name == "device-out" }?.let { runCatching { it.delete() } }
        save(store) { l -> l.filterNot { it.id == id } }
    }

    fun newId() = java.util.UUID.randomUUID().toString().take(12)

    /** A file shared to the app (Files, a browser, a chat), copied here so it can wait for the reader. */
    fun fromUri(context: Context, store: Store, uri: Uri, name: String?): Job? {
        val id = newId()
        val dir = File(context.filesDir, "device-out").apply { mkdirs() }
        val file = File(dir, "$id.epub")
        val ok = runCatching { context.contentResolver.openInputStream(uri)?.use { i -> file.outputStream().use { o -> i.copyTo(o) } } != null }.getOrDefault(false)
        if (!ok || file.length() == 0L) { file.delete(); return null }
        val title = (name ?: uri.lastPathSegment ?: "Book").substringAfterLast('/').removeSuffix(".epub").removeSuffix(".EPUB")
        val job = Job(id, Kind.FILE, title, source = file.absolutePath, bytes = file.length())
        add(context, store, job)
        return job
    }

    /** The reader's address: the one that answered last, else found now (and kept). */
    fun reader(store: Store): String? {
        val saved = store.snapshot.extras[HOST]
        if (saved != null && CrossPointDevice.status(saved) != null) return saved
        val found = CrossPointDevice.discover().firstOrNull() ?: return null
        store.update { s -> s.copy(extras = s.extras + (HOST to found.host) + (HOST_NAME to found.name)) }
        return found.host
    }

    /**
     * Web novels you asked to keep on the reader: when the story has more chapters than the copy
     * sent, a send is added (it waits for the reader like any other). Called after each sync.
     */
    fun newChapters(context: Context, store: Store) {
        val s = store.snapshot
        val waiting = jobs(s).filter { it.state == State.WAITING || it.state == State.SENDING }.mapNotNull { it.document }.toSet()
        for ((doc, w) in s.webNovels) {
            if (s.extras[autoKey(doc)] != "1" || doc in waiting) continue
            val sent = s.extras[sentChaptersKey(doc)]?.toIntOrNull() ?: continue
            if ((w.chapters ?: 0) <= sent) continue
            val book = s.books[doc] ?: continue
            if (book.status == ReadStatus.DNF) continue
            add(context, store, Job(newId(), Kind.WEBNOVEL, book.displayTitle, book.author, doc, note = "${(w.chapters ?: 0) - sent} new chapters"))
        }
        // Waiting sends: tried again when the reader answers.
        if (jobs(store.snapshot).any { it.state == State.WAITING }) start(context)
    }
}

/** Works through the waiting sends while the reader answers. */
class DeviceSendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): androidx.work.ForegroundInfo {
        val n = io.github.prithirajn.readync.ui.LiveUpdates.shelf(applicationContext, "Web novels to your CrossPoint", "Starting", 0, 0)
        val id = io.github.prithirajn.readync.ui.LiveUpdates.SHELF_ID
        return if (android.os.Build.VERSION.SDK_INT >= 29) androidx.work.ForegroundInfo(id, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else androidx.work.ForegroundInfo(id, n)
    }

    override suspend fun doWork(): Result = io.github.prithirajn.readync.sync.AppBusy.job("Sending a book to your reader") { work() }

    private suspend fun work(): Result {
        val app = applicationContext as ReadyncApp
        val store = app.store
        val ds = DeviceSends
        // One left "Sending" when the app was closed mid-send (only one of these runs at a time, so
        // nothing is really sending now): back in the queue. It used to stay stuck, and a web novel
        // stuck there never got its new chapters sent again.
        if (ds.jobs(store.snapshot).any { it.state == DeviceSends.State.SENDING }) {
            ds.save(store) { l -> l.map { if (it.state == DeviceSends.State.SENDING) it.copy(state = DeviceSends.State.WAITING) else it } }
        }
        val waiting = ds.jobs(store.snapshot).filter { it.state == DeviceSends.State.WAITING }
        if (waiting.isEmpty()) return Result.success()
        val host = ds.reader(store)
        if (host == null) {
            for (j in waiting) ds.update(store, j.id) { it.copy(note = "Waiting for your reader: open File transfer on it, on the same Wi-Fi") }
            return Result.success()
        }
        // Web novels can take a long while (sites ask for seconds between chapters): run in front, with the live notification.
        if (waiting.any { it.kind == DeviceSends.Kind.SHELF || it.kind == DeviceSends.Kind.WEBNOVEL }) runCatching { setForeground(getForegroundInfo()) }
        try {
            while (true) {
                val job = ds.jobs(store.snapshot).filter { it.state == DeviceSends.State.WAITING }.minByOrNull { it.at } ?: break
                send(app, store, host, job)
            }
        } finally {
            ds.live.update { emptyMap() }
            store.flush()
        }
        return Result.success()
    }

    private fun step(job: DeviceSends.Job, text: String) = DeviceSends.live.update { it + (job.id to text) }

    private fun send(app: ReadyncApp, store: Store, host: String, job0: DeviceSends.Job) {
        val ds = DeviceSends
        ds.update(store, job0.id) { it.copy(state = DeviceSends.State.SENDING, note = null) }
        val ctx = app.applicationContext
        val key = "device:${job0.id}"
        var job = job0
        try {
            val s = store.snapshot
            val book = job.document?.let { s.books[it] }
            val web = job.document?.let { s.webNovels[it] }
            // A book that is the reader's copy of one sent from here: the first book's record is used (same EPUB, same chapter order).
            val baseDoc = job.document?.let { s.extras["device.for.$it"] ?: it }
            var more = false
            // 1. The EPUB here.
            step(job, "Getting the book ready")
            val file: File = when (job.kind) {
                DeviceSends.Kind.FILE -> File(job.source ?: throw CrossPointDevice.DeviceException("The file is gone")).takeIf { it.isFile }
                    ?: throw CrossPointDevice.DeviceException("The file is gone; share it again")
                DeviceSends.Kind.COPY -> {
                    val c = BookCopies.get(ctx, job.document ?: "") ?: throw CrossPointDevice.DeviceException("No copy of this book here")
                    File(BookCopies.dir(ctx), c.file)
                }
                DeviceSends.Kind.OPDS -> {
                    val (serverId, href, type) = (job.source ?: "").split('\u0001').let { Triple(it.getOrNull(0), it.getOrNull(1), it.getOrNull(2)) }
                    val server = Opds.load(ctx).firstOrNull { it.id == serverId } ?: throw CrossPointDevice.DeviceException("That catalog isn't set up any more")
                    val out = File(File(ctx.filesDir, "device-out").apply { mkdirs() }, "${job.id}.epub")
                    Opds.downloadTo(server, Opds.Acquisition(href ?: "", type, null), out) { p ->
                        step(job, if (p.total > 0) "Downloading · ${p.done * 100 / p.total}%" else "Downloading")
                        io.github.prithirajn.readync.ui.LiveUpdates.download(ctx, key, job.title, server.name, p.stage, p.done, p.total, p.bytesPerSec)
                    }
                    out
                }
                DeviceSends.Kind.SHELF -> { shelf(app, store, host, job, null, null); return }
                DeviceSends.Kind.WEBNOVEL -> {
                    val w = web ?: throw CrossPointDevice.DeviceException("This book isn't linked to its story")
                    // Royal Road, Scribble Hub, AO3: one book that both this app and the reader's web novel plugin keep up to date.
                    if (NovelShelf.canBuild(w)) {
                        val recorded = store.snapshot.extras[ds.pathKey(baseDoc!!)]?.substringBefore('\u0001')
                        val fid = NovelShelf.fictionId(w.url)
                        val inIndex = fid != null && runCatching { NovelShelf.loadLibrary(host).has(fid) }.getOrDefault(false)
                        val itself = book?.origin == null && baseDoc == job.document && recorded == null
                        if (itself && !inIndex) {
                            // On the reader from another app, perhaps; found by its document id there.
                            val there = CrossPointDevice.findByDocument(host, baseDoc)?.path
                            if (there != null) throw CrossPointDevice.DeviceException("Your reader already has this story from another app. It isn't replaced, so its highlights stay.")
                        }
                        shelf(app, store, host, job.copy(source = JSONObject().put("op", "get").put("url", w.url).toString()), baseDoc, recorded)
                        return
                    }
                    throw CrossPointDevice.DeviceException("Books can't be made from ${w.site} yet (Royal Road, Scribble Hub and AO3 can)")
                }
            }
            // 2. Where it goes: the same file as before, the book's own file on the reader, or a new one.
            step(job, "Looking for it on your reader")
            val doc = baseDoc
            val recorded = doc?.let { store.snapshot.extras[ds.pathKey(it)] }?.substringBefore('\u0001')
            val existing = recorded ?: doc?.takeIf { book?.origin == null }?.let { CrossPointDevice.findByDocument(host, it)?.path }
            val folder = s.extras[ds.FOLDER] ?: "/"
            val name = CrossPointDevice.fileName(book?.displayTitle ?: job.title, book?.author ?: job.author)
            // 3. Up it goes.
            val total = file.length()
            val started = System.currentTimeMillis()
            val path = CrossPointDevice.sendBook(host, file, existing, folder, name) { sent, all ->
                val secs = (System.currentTimeMillis() - started) / 1000.0
                step(job, "Sending · ${sent * 100 / all.coerceAtLeast(1)}%")
                io.github.prithirajn.readync.ui.LiveUpdates.download(ctx, key, job.title, "your CrossPoint", "Sending", sent, all, if (secs > 0.3) sent / secs else 0.0)
            }
            io.github.prithirajn.readync.ui.LiveUpdates.cancel(ctx, io.github.prithirajn.readync.ui.LiveUpdates.downloadId(key))
            // 4. Kept: where the book is on the reader, and the reader's id for it (a web novel's story goes with it).
            val onReader = CrossPointDevice.documentId(path)
            if (doc != null) {
                store.update { x ->
                    var e = x.extras + (ds.pathKey(doc) to "$path\u0001$onReader")
                    if (onReader != doc) e = e + ("device.for.$onReader" to doc)
                    val webs = x.webNovels[doc]?.takeIf { onReader != doc && x.webNovels[onReader] == null }?.let { w ->
                        x.webNovels + (onReader to w.copy(copyChapters = e[ds.sentChaptersKey(doc)]?.toIntOrNull() ?: w.copyChapters, copyAt = System.currentTimeMillis() / 1000))
                    } ?: x.webNovels
                    x.copy(extras = e, webNovels = webs)
                }
            }
            if (job.kind == DeviceSends.Kind.FILE || job.kind == DeviceSends.Kind.OPDS) runCatching { file.delete() }
            ds.update(store, job.id) { it.copy(state = DeviceSends.State.DONE, note = job.note, path = path, bytes = total, at = System.currentTimeMillis() / 1000) }
            store.log(null, "Sent “${job.title}” to your CrossPoint" + (if (existing != null) " (replaced the copy there)" else "") + (job.note?.let { " · $it" } ?: ""))
            // A long story goes in parts: the next part straight after.
            if (more) ds.add(ctx, store, job0.copy(id = DeviceSends.newId(), state = DeviceSends.State.WAITING, note = "The rest of the chapters", at = System.currentTimeMillis() / 1000))
        } catch (e: Exception) {
            io.github.prithirajn.readync.ui.LiveUpdates.cancel(ctx, io.github.prithirajn.readync.ui.LiveUpdates.downloadId(key))
            io.github.prithirajn.readync.ui.LiveUpdates.postDone(ctx)
            ds.update(store, job.id) { it.copy(state = DeviceSends.State.FAILED, note = e.message ?: "Couldn't send") }
            store.log(null, "Couldn't send “${job.title}” to your CrossPoint: ${e.message}", error = true)
        } finally {
            DeviceSends.live.update { it - job0.id }
        }
    }

    /** A web novel job: [doc] and [at] when it's for a book here already sent to [at]. */
    private fun shelf(app: ReadyncApp, store: Store, host: String, job: DeviceSends.Job, doc: String?, at: String?) {
        val ds = DeviceSends
        val ctx = app.applicationContext
        val o = runCatching { JSONObject(job.source ?: "{}") }.getOrDefault(JSONObject())
        val op = o.optString("op", "get")
        val url = o.optString("url").takeIf { !o.isNull("url") && it.isNotBlank() }
        val range = if (o.has("from")) NovelShelf.Range(o.optInt("from", 1), o.optInt("to", 0).takeIf { it > 0 }) else null
        val images = store.snapshot.extras[ds.SHELF_IMAGES] != "0"
        val work = File(ctx.cacheDir, "shelf")
        NovelShelf.stop.set(false)
        fun progress(t: String, d: Int, n: Int) {
            step(job, t)
            runCatching { io.github.prithirajn.readync.ui.LiveUpdates.shelf(ctx, job.title, t, d, n) }
        }
        val said = ArrayList<String>()
        val say: (String) -> Unit = { said += it }
        fun keepIndex() = runCatching { NovelShelf.loadLibrary(host) }.getOrNull()?.let { lib ->
            store.update { x -> x.copy(extras = x.extras + (ds.SHELF_LIB to lib.toString())) }
        }
        fun link(d: NovelShelf.Done) {
            val onReader = CrossPointDevice.documentId(d.path)
            val now = System.currentTimeMillis() / 1000
            store.update { x ->
                var e = x.extras + (ds.pathKey(onReader) to "${d.path}\u0001$onReader") + (ds.sentChaptersKey(onReader) to d.total.toString())
                if (doc != null && doc != onReader) e = e + (ds.pathKey(doc) to "${d.path}\u0001$onReader") + ("device.for.$onReader" to doc) + (ds.sentChaptersKey(doc) to d.total.toString())
                val site = when (NovelShelf.sourceOf(d.url)) { NovelShelf.Src.RR -> "Royal Road"; NovelShelf.Src.SH -> "Scribble Hub"; NovelShelf.Src.AO -> "AO3" }
                val canon = WebNovels.canonical(d.url) ?: d.url
                val old = x.webNovels[onReader] ?: doc?.let { x.webNovels[it] }
                val w = (old ?: io.github.prithirajn.readync.data.WebNovel(url = canon, site = site, status = d.status.lowercase().replaceFirstChar { it.uppercase() }, chapters = d.online, tags = emptyList()))
                    .copy(copyChapters = d.total, copyAt = now)
                x.copy(extras = e, webNovels = x.webNovels + (onReader to w))
            }
        }
        try {
            val note = when (op) {
                "check" -> {
                    val r = NovelShelf.checkAll(host, say, ::progress)
                    keepIndex()
                    val n = r.sumOf { it.newCount ?: 0 }
                    "Checked ${r.size}: " + if (n > 0) "$n new chapters in ${r.count { (it.newCount ?: 0) > 0 }}" else "all up to date"
                }
                "updateAll" -> {
                    val lib = NovelShelf.entries(NovelShelf.loadLibrary(host))
                    var added = 0
                    var failed = 0
                    for ((i, e) in lib.withIndex()) {
                        if (NovelShelf.stop.get()) break
                        if (NovelShelf.justChecked(e)) continue
                        progress("${e.title} (${i + 1} of ${lib.size})", i + 1, lib.size)
                        try {
                            val d = NovelShelf.sync(host, e.url, NovelShelf.Options(images = images), ShelfPictures, work, say) { t, _, _ -> progress("${e.title}: $t", i + 1, lib.size) }
                            added += d.added
                            link(d)
                        } catch (x: Exception) { failed++; say("${e.title}: ${x.message}") }
                    }
                    keepIndex()
                    "$added new chapters" + if (failed > 0) "; $failed couldn't be updated" else ""
                }
                else -> {
                    val u = url ?: throw CrossPointDevice.DeviceException("No story link")
                    val d = NovelShelf.sync(host, u, NovelShelf.Options(fresh = op == "fresh", range = range, images = images, at = at), ShelfPictures, work, say, ::progress)
                    link(d)
                    keepIndex()
                    "${d.total} chapters" + (if (d.added > 0) ", ${d.added} new" else ", up to date") +
                        (if (d.keptPlace) "; your place kept" else "") + (if (d.highlights > 0) "; ${d.highlights} highlights kept" else "")
                }
            }
            val stopped = NovelShelf.stop.get()
            ds.update(store, job.id) { it.copy(state = DeviceSends.State.DONE, note = if (stopped) "Stopped · $note" else note, at = System.currentTimeMillis() / 1000) }
            store.log(null, "Web novels on your CrossPoint · ${job.title}: $note")
        } catch (e: Exception) {
            ds.update(store, job.id) { it.copy(state = DeviceSends.State.FAILED, note = e.message ?: "Couldn't finish") }
            store.log(null, "Web novels on your CrossPoint · ${job.title}: ${e.message}" + (said.lastOrNull()?.let { " ($it)" } ?: ""), error = true)
        } finally {
            NovelShelf.stop.set(false)
            io.github.prithirajn.readync.ui.LiveUpdates.cancel(ctx, io.github.prithirajn.readync.ui.LiveUpdates.SHELF_ID)
            runCatching { work.listFiles()?.forEach { it.delete() } }
        }
    }
}
