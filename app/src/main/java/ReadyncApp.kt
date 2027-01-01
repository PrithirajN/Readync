package io.github.prithirajn.readync

import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.WebSettings
import io.github.prithirajn.readync.data.KeystoreSecrets
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.sync.SyncEngine
import io.github.prithirajn.readync.sync.SyncWorker
import io.github.prithirajn.readync.trackers.HighlightSupport
import io.github.prithirajn.readync.trackers.Trackers
import io.github.prithirajn.trackersync.widget.SyncWidget
import java.io.File
import io.github.prithirajn.readync.ui.BookShot as BS

class ReadyncApp : Application(), androidx.work.Configuration.Provider {
    /**
     * Your library, read from its file on its own thread as soon as the app starts, so the reading
     * happens while Android is still making the screen; whatever needs it first waits for it there.
     */
    private lateinit var storeLoad: java.util.concurrent.FutureTask<Store>

    /** What was running when the app last stopped (AppBusy), for the next "closed unexpectedly" line. */
    private var lastRunning: String? = null
    val store: Store get() {
        if (storeLoad.isDone || Looper.myLooper() != Looper.getMainLooper()) return storeLoad.get()
        // The screen waiting for it: how long, for the start's timings.
        val t0 = android.os.SystemClock.elapsedRealtime()
        return storeLoad.get().also { Startup.note("store wait", android.os.SystemClock.elapsedRealtime() - t0) }
    }

    /**
     * Background work saved before the code moved to the readync package still names the old
     * classes (io.github.prithirajn.trackersync.sync.SyncWorker…): it's run by the same class at
     * its new name, so a sync or download waiting at the update isn't lost.
     */
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder().setWorkerFactory(object : androidx.work.WorkerFactory() {
            override fun createWorker(appContext: android.content.Context, workerClassName: String, workerParameters: androidx.work.WorkerParameters): androidx.work.ListenableWorker? {
                val old = "io.github.prithirajn.trackersync."
                if (!workerClassName.startsWith(old)) return null
                val moved = "io.github.prithirajn.readync." + workerClassName.removePrefix(old)
                return runCatching {
                    Class.forName(moved).asSubclass(androidx.work.ListenableWorker::class.java)
                        .getDeclaredConstructor(android.content.Context::class.java, androidx.work.WorkerParameters::class.java)
                        .newInstance(appContext, workerParameters)
                }.getOrNull()
            }
        }).build()

    /** The model's memory given back when the system is short of it and the app isn't on screen. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) io.github.prithirajn.readync.ai.LocalModel.release()
    }

    private fun isSimProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) getProcessName()
        else runCatching { File("/proc/self/cmdline").readText().trimEnd('\u0000') }.getOrDefault("")
        return name.endsWith(":sim")
    }

    override fun onCreate() {
        val appStart = android.os.SystemClock.elapsedRealtime()
        Startup.note("before app", Startup.sinceStart())
        super.onCreate()
        io.github.prithirajn.readync.ui.theme.Look.load(this)
        io.github.prithirajn.readync.trackers.BookFormat.of = { doc -> runCatching { store.snapshot.books[doc]?.format }.getOrNull() }
        // Where the phone is (SIM, else mobile network), for the country Deals starts in. Read here, kept here.
        io.github.prithirajn.readync.data.Regions.phoneCountry = runCatching {
            val tm = getSystemService(android.telephony.TelephonyManager::class.java)
            (tm?.simCountryIso?.ifBlank { null } ?: tm?.networkCountryIso?.ifBlank { null })?.uppercase()
        }.getOrNull()
        // The reading sim (pro) runs its 3D engine in a process of its own (":sim"); nothing of the
        // app's own start (the store, syncs, posting, migrations) may run there, or two processes
        // would write the same files.
        if (isSimProcess()) return
        // Which work started in the app should hand over to a background job when you leave it.
        // What was running when the app last stopped, read before anything new is noted.
        val wasRunning = runCatching { io.github.prithirajn.readync.sync.AppBusy.lastRunning(this) }.getOrNull()
        runCatching { io.github.prithirajn.readync.sync.AppBusy.clearLast(this); io.github.prithirajn.readync.sync.AppBusy.init(this) }
        lastRunning = wasRunning
        runCatching { io.github.prithirajn.readync.sync.AppVisibility.follow(this) }
        io.github.prithirajn.readync.sync.AppBusy.watchBackground()
        // Started first thing (not earlier, in attachBaseContext: the keystore that opens your sign-ins
        // must be ready, or they'd read as missing).
        storeLoad = java.util.concurrent.FutureTask {
            Startup.time("store") { Store(File(filesDir, "tracker-sync.json"), KeystoreSecrets()) }
                .also { Startup.note("keystore", KeystoreSecrets.spentNanos.get() / 1_000_000) }
        }
        Thread(storeLoad, "store-load").apply { priority = Thread.MAX_PRIORITY }.start()
        // Web novels' chapter lists, a file per story.
        io.github.prithirajn.readync.source.WebChapters.dir = File(filesDir, "webchapters")
        io.github.prithirajn.readync.source.SessionLog.dir = File(filesDir, "sessions")
        io.github.prithirajn.readync.source.KoReadingPlaces.dir = File(filesDir, "ko-places")
        io.github.prithirajn.readync.source.CrossPointPlaces.dir = File(filesDir, "cp-places")
        io.github.prithirajn.readync.source.HeardPlaces.dir = File(filesDir, "heard-places")
        io.github.prithirajn.readync.trackers.ReadestTracker.cacheDir = File(filesDir, "readest")
        io.github.prithirajn.readync.sync.KeptRows.dir = File(filesDir, "source-days")
        // A tracker login renewed while in use is kept, whichever part of the app used it.
        io.github.prithirajn.readync.trackers.Session.renewed = { was, now -> io.github.prithirajn.readync.sync.SessionKeeper.renewed(store, was, now) }
        io.github.prithirajn.readync.source.KoStats.tmpDir = cacheDir
        // What went wrong, written down if the app ever closes on its own (offered to share next time).
        CrashLog.install(this)
        // Look like the system WebView, which is what signed in to StoryGraph and Goodreads. Asking for
        // it starts the whole WebView (slow, on every start), so the one saved last time is used, and
        // it's asked again in the background for next time (it changes when the WebView updates).
        val uaPrefs = getSharedPreferences("startup", MODE_PRIVATE)
        uaPrefs.getString("userAgent", null)?.let { Http.defaultUserAgent = it } ?: Startup.time("ua") {
            Http.defaultUserAgent = runCatching { WebSettings.getDefaultUserAgent(this) }.getOrDefault(Http.defaultUserAgent)
        }
        Thread({
            Thread.sleep(8_000)
            runCatching { WebSettings.getDefaultUserAgent(this) }.getOrNull()?.let { ua ->
                if (ua != uaPrefs.getString("userAgent", null)) uaPrefs.edit().putString("userAgent", ua).apply()
            }
        }, "user-agent").apply { priority = Thread.MIN_PRIORITY; isDaemon = true }.start()
        // What needs your library goes on once it's read, off the screen's thread (see the end).
        // The on-device model, when one is set up (Services → On-device AI); loaded on first use.
        io.github.prithirajn.readync.ai.Ai.provider = { io.github.prithirajn.readync.ai.LocalModel.get(this) }
        // Web novel sites behind a bot check are read through an unseen browser instead.
        io.github.prithirajn.readync.ui.PageBrowser.install(this)
        // Fable's "Book photo" quote style: the share sheet's book photo, square, in your saved look.
        io.github.prithirajn.readync.trackers.FableTracker.pagePicture = { clip, title, author ->
            val book = store.snapshot.books[clip.document]
            BS.png(
                this,
                BS.Content(
                    text = clip.text.trim(), author = author, title = title, chapter = clip.chapter,
                    page = clip.pageIn(book?.pageCount), others = BS.othersFor(store.snapshot, clip),
                ).let { c ->
                    // The real page around it, when you've photographed it.
                    // (or, without a photo, from the app's own copy of the book).
                    val page = store.snapshot.clipPages[clip.id]
                        ?: runCatching { io.github.prithirajn.readync.source.BookCopies.around(this, clip.document, clip.text, clip.spine, percent = clip.percent) }.getOrNull()
                    val found = page?.let { io.github.prithirajn.readync.sync.PageContext.find(it, clip.text) }
                    if (found != null) c.copy(before = found.before, after = found.after) else c
                },
                BS.saved(this).copy(format = BS.Format.SQUARE),
                mark = BS.markOn(this),
            )
        }
        // The app's own copies of books (from your OPDS catalogs), for the words around a quote.
        io.github.prithirajn.readync.source.BookCopies.install(this)
        // A downloaded copy is checked against your highlights of the book before it's kept.
        io.github.prithirajn.readync.source.BookCopies.highlightsOf = { doc ->
            io.github.prithirajn.readync.sync.Highlights.forBook(store.snapshot, doc).map { it.clip.text to it.clip.percent }
        }
        // Posts made in your name (Threads, Micro.blog) are told about in a notification.
        io.github.prithirajn.readync.sync.Notices.app = this
        io.github.prithirajn.readync.source.BookCopies.onBackground = { book, copy, why ->
            io.github.prithirajn.readync.sync.Notices.bookCopy(this, book, copy, why)
        }
        // Mihon's automatic backups, from the folder you chose.
        io.github.prithirajn.readync.ui.MihonFolder.install(this)
        io.github.prithirajn.readync.sync.ShelfJob.watch(this)
        io.github.prithirajn.readync.ui.LibreraFolder.install(this)
        io.github.prithirajn.readync.ui.KoboFileReader.install(this)
        io.github.prithirajn.readync.ui.KoSidecarFolder.install(this)
        // Pencil's handwritten notes (a KOReader plugin): their pictures kept here, their words read on the phone.
        io.github.prithirajn.readync.source.KoPencil.dir = java.io.File(filesDir, "pencil")
        io.github.prithirajn.readync.source.KoStickers.dir = java.io.File(filesDir, "stickers")
        io.github.prithirajn.readync.source.KoPencil.ocr = { f ->
            val recognizer = com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                com.google.android.gms.tasks.Tasks.await(
                    recognizer.process(com.google.mlkit.vision.common.InputImage.fromFilePath(this, android.net.Uri.fromFile(f))),
                    30, java.util.concurrent.TimeUnit.SECONDS,
                ).text
            } finally {
                recognizer.close()
            }
        }
        io.github.prithirajn.readync.sync.KoCalibreReceive.dir = java.io.File(filesDir, "ko-calibre")
        io.github.prithirajn.readync.sync.KoWifiReceive.dir = java.io.File(filesDir, "ko-wifi")
        io.github.prithirajn.readync.source.BookFiles.dir = filesDir
        // A book's copy kept for quotes counts as its book file too (bookmarks' pages, exact places).
        run {
            val ids = java.util.concurrent.ConcurrentHashMap<String, String>()
            val app = this
            io.github.prithirajn.readync.sync.KoPlacement.copyFor = { doc ->
                io.github.prithirajn.readync.source.BookCopies.get(app, doc)?.let { c ->
                    val f = java.io.File(io.github.prithirajn.readync.source.BookCopies.dir(app), c.file)
                    val id = ids.getOrPut(c.file + "|" + f.length()) {
                        runCatching {
                            java.io.RandomAccessFile(f, "r").use { r ->
                                io.github.prithirajn.readync.source.EpubText.partialMd5(r.length()) { o, n -> ByteArray(n).also { b -> r.seek(o); r.readFully(b) } }
                            }
                        }.getOrDefault("")
                    }
                    io.github.prithirajn.readync.sync.KoPlacement.Found(io.github.prithirajn.readync.sync.KoPlacement.COPY + doc, id == doc)
                }
            }
        }
        io.github.prithirajn.readync.ui.ExportFolder.install(this)
        io.github.prithirajn.readync.ui.AnkiBridge.install(this)
        io.github.prithirajn.readync.ui.GoogleDocsAuth.install(this)
        Thread({
            // Which phone sends (with one phone, this one, without a word).
            runCatching { io.github.prithirajn.readync.sync.PostingDevice.start(this, store) }
            // Closes the error handler can't see (native crashes, not responding, killed for memory), from Android's record.
            runCatching { CrashLog.recordExits(this, lastRunning) { line -> store.log(null, line, error = true) } }
            // Last time's crash, in the sync log too (once).
            runCatching {
                CrashLog.pending(this)?.let { r ->
                    val line = "Readync closed unexpectedly: " + CrashLog.headline(r)
                    if (store.snapshot.log.none { it.message == line }) store.log(null, line, error = true)
                }
            }
            runCatching { fixLinksFromV010() }
            runCatching { resendFromV011() }
            runCatching { highlightsFromV012() }
            runCatching { io.github.prithirajn.readync.sync.PlayBooksMove.run(store) }
            // The worker checks whether there's anything to sync; schedule it with the saved settings.
            runCatching { SyncWorker.schedule(this, store.snapshot.settings) }
            // 4.16.7: StoryGraph progress was held back with Only me, and a highlight resend could leave the bar
            // at the last highlight's place: each book being read is looked at there once more, and sent where behind.
            runCatching {
                store.update { st ->
                    if (st.extras["sg.requeue1"] != null) st else {
                        val now = System.currentTimeMillis()
                        val add = st.links.values.filter { l ->
                            l.service == "storygraph" && l.externalId != null && l.confirmed &&
                                st.books[l.document]?.status == io.github.prithirajn.readync.data.ReadStatus.READING
                        }.associate { l -> l.key to io.github.prithirajn.readync.data.Pending("storygraph", l.document, now) }
                        st.copy(pending = add + st.pending, extras = st.extras + ("sg.requeue1" to "1"))
                    }
                }
            }
            // News and releases, on their own every three hours.
            runCatching { io.github.prithirajn.readync.sync.FeedsWorker.schedule(this) }
            // Mihon on another device (Send to Readync): looked for every 15 minutes while paired.
            if (store.snapshot.mangaLinks.sendPair != null) runCatching { io.github.prithirajn.readync.sync.MihonSendWorker.schedule(this) }
            // The Sunday reading recap (on unless turned off on Stats).
            runCatching { io.github.prithirajn.readync.sync.WeeklyRecap.schedule(this) }
            // New versions: twice a day, a notification and a popup once per version.
            runCatching { io.github.prithirajn.readync.sync.UpdateNotice.schedule(this) }
            runCatching { io.github.prithirajn.readync.sync.AutoBackup.cleanUp(this); io.github.prithirajn.readync.sync.BackupWorker.schedule(this) }
            runCatching { watchForWidget() }
        }, "app-start").start()
        Startup.note("app", android.os.SystemClock.elapsedRealtime() - appStart)
    }

    /**
     * Redraws the home-screen widget when the app's state changes. A sync changes it many
     * times in a row, so redraws wait for a quiet half second.
     */
    private fun watchForWidget() {
        val main = Handler(Looper.getMainLooper())
        val redraw = Runnable { io.github.prithirajn.trackersync.widget.Widgets.refreshAll(this) }
        store.addListener {
            main.removeCallbacks(redraw)
            main.postDelayed(redraw, 500)
        }
    }

    /**
     * 0.1.0 auto-matched Goodreads books to the first edition search returned (an audiobook,
     * a 0-rating stray) and rounded Pagebound pages down. Once, on upgrade: re-match
     * Goodreads' automatic links and resend Pagebound progress. Manual links stay as they are.
     */
    private fun fixLinksFromV010() {
        val prefs = getSharedPreferences("migrations", MODE_PRIVATE)
        if (prefs.getBoolean("v011-rematch", false)) return
        val links = store.snapshot.links.values
        val goodreads = links.filter { it.service == "goodreads" && it.source == LinkSource.AUTO }.map { it.document }
        val pagebound = links.filter { it.service == "pagebound" && it.externalId != null }.map { it.document }
        if (goodreads.isNotEmpty() || pagebound.isNotEmpty()) {
            store.update { s ->
                s.copy(links = s.links
                    .filterValues { !(it.service == "goodreads" && it.source == LinkSource.AUTO) }
                    .mapValues { (_, l) -> if (l.service == "pagebound") l.copy(lastPercent = null) else l })
            }
            if (goodreads.isNotEmpty()) SyncEngine.queue(store, "goodreads", goodreads)
            if (pagebound.isNotEmpty()) SyncEngine.queue(store, "pagebound", pagebound)
        }
        prefs.edit().putBoolean("v011-rematch", true).apply()
    }

    /**
     * Up to 0.1.1, progress older than a day was never sent to Fable and Goodreads, and a
     * status change recorded the percentage as sent even when it wasn't. Once, on upgrade:
     * forget what was recorded as sent and queue every linked book again.
     */
    private fun resendFromV011() {
        val prefs = getSharedPreferences("migrations", MODE_PRIVATE)
        if (prefs.getBoolean("v012-resend", false)) return
        val linked = store.snapshot.links.values.filter { it.externalId != null && it.source != LinkSource.NONE }
        if (linked.isNotEmpty()) {
            store.update { s -> s.copy(links = s.links.mapValues { (_, l) -> l.copy(lastPercent = null) }) }
            for ((service, links) in linked.groupBy { it.service }) {
                SyncEngine.queue(store, service, links.map { it.document })
            }
        }
        prefs.edit().putBoolean("v012-resend", true).apply()
    }

    /** 0.2.0 adds highlights: switch them on for an already-linked StoryGraph (private journal). */
    private fun highlightsFromV012() {
        val prefs = getSharedPreferences("migrations", MODE_PRIVATE)
        if (prefs.getBoolean("v020-highlights", false)) return
        val since = System.currentTimeMillis() / 1000 - SyncEngine.RECENT_DAYS * SyncEngine.DAY
        for (t in Trackers.all) {
            if (t.highlights == HighlightSupport.PRIVATE_JOURNAL && store.snapshot.service(t.id).linked) {
                store.updateService(t.id) { it.copy(highlights = true, highlightsSince = since) }
            }
        }
        prefs.edit().putBoolean("v020-highlights", true).apply()
    }
}
