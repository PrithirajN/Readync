package io.github.prithirajn.readync

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.ui.AppAction
import io.github.prithirajn.readync.ui.AppActions
import io.github.prithirajn.readync.ui.CoverCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("[a-z0-9_]+")
private val RX_2 = Regex("\\s+")
private val RX_3 = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
private val RX_4 = Regex("(?i)<h[1-6][^>]*>")
private val RX_5 = Regex("(?i)</h[1-6]>")
private val RX_6 = Regex("(?i)<br\\s*/?>")
private val RX_7 = Regex("(?i)</?(p|div|li|blockquote|section|tr)[^>]*>")
private val RX_8 = Regex("<[^>]+>")
private val RX_9 = Regex("&#(\\d+);")
private val RX_10 = Regex("(?i)\\bvol(?:ume)?\\.?\\s*(\\d+)")

/**
 * The reading room: your library as a room you can walk round, in 3D (assets/library, three.js
 * in a WebView, all on the phone). The page asks this activity for your books, and covers and
 * fonts come from the app's own cover cache and font resources; nothing is fetched from the web
 * but the covers you'd see anyway.
 */
open class LibraryRoomActivity : Activity() {
    /** Which page in assets/ this room shows: "library" (the reading room) or, in pro, "corner". */
    protected open val page: String = "library"
    /** The colour behind the page while it loads. */
    protected open val backdrop: String = "#170A10"
    private lateinit var web: WebView
    /** Set by the page once the room is built and drawn. Until then touches are held back here: the
     *  page's thread is busy building (textures, shaders) and touches queued behind it made Android
     *  report the app as not responding. */
    @Volatile private var pageReady = false
    private var fileCallback: android.webkit.ValueCallback<Array<android.net.Uri>>? = null
    /** Covers of books not in your library (new releases, deals) the page may show, by index. */
    @Volatile private var extCovers: List<String> = emptyList()
    private var lastPhoto: java.io.File? = null

    companion object {
        internal const val HOST = "appassets.androidplatform.net"
        private const val PICK_AUDIO = 41
        fun open(context: Context) {
            context.startActivity(Intent(context, LibraryRoomActivity::class.java))
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 28) window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val assets = WebViewAssetLoader.Builder().setDomain(HOST)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor(backdrop))
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = true
            setSupportZoom(false)
        }
        web.isVerticalScrollBarEnabled = false
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.addJavascriptInterface(Bridge(), "ReadyncLibrary")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (url.host != HOST) return null // nothing else is loaded
                val path = url.path ?: return null
                return when {
                    path.startsWith("/cover/") -> cover(url.lastPathSegment ?: return null)
                    path.startsWith("/spine/") -> spine(url.lastPathSegment ?: return null)
                    path.startsWith("/shelfphoto/") -> shelfPhoto(url.lastPathSegment ?: return null)
                    path.startsWith("/extcover/") -> extCover(url.lastPathSegment?.toIntOrNull() ?: return null)
                    path.startsWith("/assets/$page/fonts/") -> font(url.lastPathSegment ?: return null)
                    else -> assets.shouldInterceptRequest(url)
                }
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
            // The page's process was stopped (out of memory, or it hung): leave the room rather than
            // take the app down with it.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                finish(); return true
            }
        }
        // "Your own music" in the reading nook: an audio file from the phone, played by the page.
        web.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onShowFileChooser(view: WebView, callback: android.webkit.ValueCallback<Array<android.net.Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                val pick = Intent(Intent.ACTION_GET_CONTENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE)
                return runCatching { startActivityForResult(Intent.createChooser(pick, "Music for the reading nook"), PICK_AUDIO); true }
                    .getOrElse { fileCallback = null; false }
            }
        }
        setContentView(web)
        web.loadUrl("https://$HOST/assets/$page/index.html")
    }

    /** Back: the room handles it first (puts a book back, stops the tour), else the room closes. */
    private fun roomBack() {
        if (!pageReady) { finish(); return }
        web.evaluateJavascript("(window.__back && window.__back()) ? 'y' : 'n'") { r ->
            if (r?.contains("y") != true) finish()
        }
    }

    // Android 13 and later (and always from Android 16): Back arrives here, gesture or button.
    private val backCallback: Any? by lazy {
        if (Build.VERSION.SDK_INT >= 33) android.window.OnBackInvokedCallback { roomBack() } else null
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback as android.window.OnBackInvokedCallback,
        )
    }

    @Deprecated("Back before Android 13")
    override fun onBackPressed() = roomBack()

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean =
        if (!pageReady) true else super.dispatchTouchEvent(ev)

    @Deprecated("Activity's own result for the music picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_AUDIO) {
            val uri = data?.data
            fileCallback?.onReceiveValue(if (resultCode == RESULT_OK && uri != null) arrayOf(uri) else null)
            fileCallback = null
        }
    }

    override fun onResume() { super.onResume(); web.onResume() }
    override fun onPause() { web.onPause(); super.onPause() }
    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback as android.window.OnBackInvokedCallback) }
        web.removeJavascriptInterface("ReadyncLibrary")
        web.destroy()
        super.onDestroy()
    }

    // ---- covers and fonts ----

    private fun cover(encodedDoc: String): WebResourceResponse? {
        val doc = encodedDoc
        val book = (application as ReadyncApp).store.snapshot.books[doc] ?: return notFound()
        val url = book.coverUrl ?: return notFound()
        val bmp = runCatching { CoverCache.load(applicationContext, url, 900) }.getOrNull() ?: return notFound()
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
        return WebResourceResponse("image/jpeg", null, ByteArrayInputStream(out.toByteArray())).apply {
            responseHeaders = mapOf("Cache-Control" to "max-age=86400", "Access-Control-Allow-Origin" to "*")
        }
    }

    /** Your own copy's spine, photographed (SpinePhotos). */
    private fun spine(doc: String): WebResourceResponse? {
        val f = io.github.prithirajn.readync.data.SpinePhotos.get(applicationContext, doc)?.file ?: return notFound()
        return runCatching {
            WebResourceResponse("image/jpeg", null, f.inputStream()).apply {
                responseHeaders = mapOf("Cache-Control" to "no-cache", "Access-Control-Allow-Origin" to "*")
            }
        }.getOrNull() ?: notFound()
    }

    private fun shelfPhoto(name: String): WebResourceResponse? {
        val f = io.github.prithirajn.readync.data.SpinePhotos.shelfPhoto(applicationContext, name) ?: return notFound()
        return runCatching { WebResourceResponse("image/jpeg", null, f.inputStream()) }.getOrNull() ?: notFound()
    }

    private fun extCover(i: Int): WebResourceResponse? {
        val url = extCovers.getOrNull(i) ?: return notFound()
        val bmp = runCatching { CoverCache.load(applicationContext, url, 600) }.getOrNull() ?: return notFound()
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
        return WebResourceResponse("image/jpeg", null, ByteArrayInputStream(out.toByteArray())).apply {
            responseHeaders = mapOf("Cache-Control" to "max-age=86400", "Access-Control-Allow-Origin" to "*")
        }
    }

    /** A font from the app's own res/font (the same files the app is set in), by file name. */
    private fun font(file: String): WebResourceResponse? {
        val name = file.substringBeforeLast('.')
        if (!RX_1.matches(name)) return notFound()
        @SuppressLint("DiscouragedApi")
        val id = resources.getIdentifier(name, "font", packageName)
        if (id == 0) return notFound()
        return runCatching { WebResourceResponse("font/ttf", null, resources.openRawResource(id)) }.getOrNull() ?: notFound()
    }

    private fun notFound() = WebResourceResponse("text/plain", null, 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    // ---- what the page can ask ----

    private inner class Bridge {
        @JavascriptInterface
        fun data(): String = roomData().toString()

        @JavascriptInterface
        fun now(): String = System.currentTimeMillis().toString()

        /** Phones short of memory get a lighter room (lower resolution, no multisampling). */
        @JavascriptInterface
        fun quality(): String {
            val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            return if (am.isLowRamDevice || am.memoryClass < 192) "low" else "high"
        }

        @JavascriptInterface
        fun haptic(kind: String) {
            runOnUiThread {
                val c = when (kind) {
                    "lift" -> HapticFeedbackConstants.LONG_PRESS
                    "thud" -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
                    "page" -> HapticFeedbackConstants.KEYBOARD_TAP
                    else -> HapticFeedbackConstants.CLOCK_TICK
                }
                web.performHapticFeedback(c)
            }
        }

        /** The book's own page in Readync. */
        @JavascriptInterface
        fun openBook(id: String) {
            runOnUiThread {
                // The app is underneath: it opens the book's page as this closes.
                AppActions.pending.value = AppAction.OpenBook(id)
                finish()
            }
        }

        @JavascriptInterface
        fun ready() { pageReady = true }

        /** Every passage you've marked, newest first, for the commonplace book. */
        @JavascriptInterface
        fun highlights(): String = runCatching { highlightsJson().toString() }.getOrDefault("[]")

        /** The chapters of this phone's copy of a book (empty without one). */
        @JavascriptInterface
        fun outline(doc: String): String = runCatching {
            JSONArray().apply {
                io.github.prithirajn.readync.source.BookCopies.outline(applicationContext, doc).forEach { h ->
                    put(JSONObject().put("title", h.title).put("spine", h.spine).put("share", h.share))
                }
            }.toString()
        }.getOrDefault("[]")

        /** One chapter of the copy as paragraphs (headings marked with a leading "# "). */
        @JavascriptInterface
        fun chapter(doc: String, index: Int): String = runCatching {
            val book = io.github.prithirajn.readync.source.BookCopies.open(applicationContext, doc) ?: return "{}"
            val html = book.html(index) ?: return "{}"
            JSONObject().put("index", index).put("count", book.size).put("paras", JSONArray(paragraphs(html))).toString()
        }.getOrDefault("{}")

        /** A reading session from the nook: minutes and pages into the day's reading, the book moved to its page. */
        @JavascriptInterface
        fun logSession(doc: String, minutes: Int, startPage: Int, endPage: Int): String = runCatching { logSessionNow(doc, minutes, startPage, endPage) }
            .getOrElse { it.message ?: "Couldn't save the session" }

        /** "Save my place" from reading at the desk: the book's progress, sent to your trackers. */
        @JavascriptInterface
        fun savePlace(doc: String, fraction: Double): String = runCatching {
            val store = (application as ReadyncApp).store
            io.github.prithirajn.readync.sync.ProgressOverride.set(store, doc, exact = fraction.coerceIn(0.0, 1.0))
            io.github.prithirajn.readync.sync.SyncWorker.runNow(applicationContext)
            "Saved at ${Math.round(fraction * 100)}%"
        }.getOrElse { it.message ?: "Couldn't save your place" }

        /** Lends a book to someone (blank: it's back). */
        @JavascriptInterface
        fun lend(doc: String, to: String) { io.github.prithirajn.readync.data.Lending.set(applicationContext, doc, to.ifBlank { null }) }

        /** Shares text (a passage) with any app. */
        @JavascriptInterface
        fun share(text: String) {
            runOnUiThread {
                runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share")) }
            }
        }

        /** A link (a deal, a new release) in the browser. */
        @JavascriptInterface
        fun openLink(url: String) {
            if (!url.startsWith("https://") && !url.startsWith("http://")) return
            runOnUiThread { runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } }
        }

        /** Adding a book you haven't got (a gap in a series, a new release): the app's Add book, searched for it. */
        @JavascriptInterface
        fun addBook(query: String) {
            runOnUiThread {
                AppActions.pending.value = AppAction.AddFromShare(query.take(200))
                finish()
            }
        }

        /** A photo from photo mode (a JPEG data URL), saved to Pictures/Readync. */
        @JavascriptInterface
        fun savePhoto(dataUrl: String): String = runCatching { savePhotoNow(dataUrl) }.getOrElse { it.message ?: "Couldn't save the photo" }

        /** The last photo, shared. */
        @JavascriptInterface
        fun sharePhoto() {
            val f = lastPhoto ?: return
            runOnUiThread {
                runCatching {
                    val uri = androidx.core.content.FileProvider.getUriForFile(this@LibraryRoomActivity, "$packageName.pages", f)
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"))
                }
            }
        }

        /** Photographing a shelf for real spines: in the app, which opens it as this closes. */
        @JavascriptInterface
        fun scanShelf() {
            runOnUiThread {
                AppActions.pending.value = AppAction.ScanShelf(fromRoom = true)
                finish()
            }
        }

        @JavascriptInterface
        fun close() { runOnUiThread { finish() } }

        @JavascriptInterface
        fun remember(key: String, value: String) { getSharedPreferences("reading-room", MODE_PRIVATE).edit().putString(key, value).apply() }

        @JavascriptInterface
        fun recall(key: String): String? = getSharedPreferences("reading-room", MODE_PRIVATE).getString(key, null)
    }

    private fun allClips(s: io.github.prithirajn.readync.data.Snapshot) =
        (s.cpClips + s.paperClips + s.kindleClips + s.libbyClips + s.hooplaClips + s.everandClips + s.moonClips + s.historyClips + s.koClips)

    private fun highlightsJson(): JSONArray {
        val s = (application as ReadyncApp).store.snapshot
        val owner = HashMap<String, String>()
        for (b in s.books.values) { owner[b.document] = b.document; for (a in b.aliases) owner[a] = b.document }
        val arr = JSONArray()
        allClips(s).filter { it.text.isNotBlank() }
            .distinctBy { (owner[it.document] ?: it.document) + "|" + it.text.trim().take(80) }
            .sortedByDescending { it.createdAt }
            .take(3000)
            .forEach { c ->
                val doc = owner[c.document] ?: c.document
                val b = s.books[doc] ?: return@forEach
                arr.put(JSONObject().put("id", doc).put("title", b.displayTitle).put("author", b.author ?: JSONObject.NULL)
                    .put("text", c.text.trim().replace(RX_2, " ").take(1200)).put("note", c.note ?: JSONObject.NULL)
                    .put("at", c.createdAt).put("chapter", c.chapter ?: JSONObject.NULL))
            }
        return arr
    }

    /** A chapter's XHTML as paragraphs: block elements become paragraphs, headings start "# ". */
    private fun paragraphs(html: String): List<String> {
        val body = html.substringAfter("<body", html).substringAfter('>')
        val marked = body
            .replace(RX_3, " ")
            .replace(RX_4, "\n\u0001")
            .replace(RX_5, "\n")
            .replace(RX_6, "\n")
            .replace(RX_7, "\n")
            .replace(RX_8, "")
        fun unescape(t: String) = t.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&#8217;", "\u2019").replace("&#8220;", "\u201C").replace("&#8221;", "\u201D").replace("&#8212;", "\u2014")
            .replace(RX_9) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: "" }
            .replace("&amp;", "&")
        return marked.split('\n').map { unescape(it).replace(RX_2, " ").trim() }.filter { it.isNotEmpty() && it != "\u0001" }
            .map { if (it.startsWith("\u0001")) "# " + it.drop(1).trim() else it }
    }

    private fun logSessionNow(doc: String, minutes: Int, startPage: Int, endPage: Int): String {
        val store = (application as ReadyncApp).store
        val b = store.snapshot.books[doc] ?: return "That book isn't here any more"
        val pages = (endPage - startPage).coerceAtLeast(0)
        val day = java.time.LocalDate.now().toString()
        store.update { s ->
            val days = s.readingDays[doc].orEmpty()
            val prev = days[day]
            val next = io.github.prithirajn.readync.data.ReadDay(
                pages = ((prev?.pages ?: 0) + pages).takeIf { it > 0 },
                minutes = ((prev?.minutes ?: 0) + minutes.coerceAtLeast(1)).takeIf { it > 0 },
                reached = b.pageCount?.takeIf { it > 0 && endPage > 0 }?.let { (endPage.toDouble() / it).coerceIn(0.0, 1.0) } ?: prev?.reached,
                source = "timer",
            )
            s.copy(
                readingDays = s.readingDays + (doc to (days + (day to next))),
                pagesByDay = if (pages > 0) s.pagesByDay + (day to ((s.pagesByDay[day] ?: 0) + pages)) else s.pagesByDay,
            )
        }
        val moved = endPage > startPage && endPage > 0
        when {
            !moved -> return "Session saved: ${minutes.coerceAtLeast(1)} min"
            io.github.prithirajn.readync.sync.ManualBooks.isManual(b) -> io.github.prithirajn.readync.sync.ManualBooks.setPage(store, doc, endPage)
            b.pageCount != null -> io.github.prithirajn.readync.sync.ProgressOverride.set(store, doc, page = endPage)
            else -> return "Session saved: ${minutes.coerceAtLeast(1)} min, $pages pages"
        }
        io.github.prithirajn.readync.sync.SyncWorker.runNow(applicationContext)
        return "Saved: ${minutes.coerceAtLeast(1)} min, now on page $endPage"
    }

    private fun savePhotoNow(dataUrl: String): String {
        val bytes = android.util.Base64.decode(dataUrl.substringAfter(','), android.util.Base64.DEFAULT)
        val name = "Readync-room-${System.currentTimeMillis()}.jpg"
        // A copy in the cache for sharing, and one in Pictures/Readync to keep.
        val dir = java.io.File(cacheDir, "shares").apply { mkdirs() }
        val f = java.io.File(dir, name).apply { writeBytes(bytes) }
        lastPhoto = f
        if (Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Readync")
            }
            val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return "Couldn't save the photo"
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            return "Saved to Pictures › Readync"
        }
        return "Ready to share"
    }

    /** Your books for the room: shelf, size, stars, highlights (and one to print on its bookplate). */
    private fun roomData(): JSONObject {
        val s = (application as ReadyncApp).store.snapshot
        val clips = (s.cpClips + s.paperClips + s.kindleClips + s.libbyClips + s.hooplaClips + s.everandClips + s.moonClips + s.historyClips + s.koClips)
            .groupBy { it.document }
        val arr = JSONArray()
        val spines = io.github.prithirajn.readync.data.SpinePhotos.all(applicationContext)
        val loans = io.github.prithirajn.readync.data.Lending.all(applicationContext)
        val copies = io.github.prithirajn.readync.source.BookCopies.load(applicationContext)
        for (b in s.books.values) {
            val mine = (listOf(b.document) + b.aliases).flatMap { clips[it].orEmpty() }.distinctBy { it.text.trim().take(80) }
            val quote = mine.map { it.text.trim().replace(RX_2, " ") }.filter { it.length in 40..240 }.maxByOrNull { it.length.coerceAtMost(160) }
            val volume = Regex(":v(\\d+)").find(b.document)?.groupValues?.get(1)?.toIntOrNull()
                ?: RX_10.find(b.displayTitle)?.groupValues?.get(1)?.toIntOrNull()
            val series = if (b.isMangaOrComic) b.document.substringAfter(':').substringBefore(":v") else null
            arr.put(JSONObject().apply {
                put("id", b.document)
                put("title", b.displayTitle)
                put("author", b.author ?: JSONObject.NULL)
                put("status", when (b.status) {
                    ReadStatus.READING -> "READING"; ReadStatus.FINISHED -> "FINISHED"; ReadStatus.TO_READ -> "TO_READ"; ReadStatus.DNF -> "DNF"; else -> JSONObject.NULL
                })
                put("percent", b.percent)
                put("pages", b.pageCount ?: JSONObject.NULL)
                put("rating", b.rating ?: JSONObject.NULL)
                put("cover", if (b.coverUrl != null) "https://$HOST/cover/" + android.net.Uri.encode(b.document) else JSONObject.NULL)
                put("highlights", mine.size)
                put("quote", quote ?: JSONObject.NULL)
                put("finished", b.finishedAt ?: JSONObject.NULL)
                put("started", b.startedAt ?: JSONObject.NULL)
                put("updated", b.timestamp)
                put("manga", b.isMangaOrComic)
                // Genres readers tagged (Hardcover, StoryGraph, Seekquel), for shelving by genre.
                put("genres", JSONArray(s.facts[b.document]?.genres.orEmpty().take(6)))
                put("volume", volume ?: JSONObject.NULL)
                put("series", series ?: JSONObject.NULL)
                // Your own copy's spine, photographed: the picture and its thickness over height.
                val sp = spines[b.document]
                put("spine", if (sp != null) "https://$HOST/spine/" + android.net.Uri.encode(b.document) + "?v=" + sp.at else JSONObject.NULL)
                put("spineAspect", sp?.aspect ?: JSONObject.NULL)
                // Where it stands at home (from its shelf photo), whether it's lent, whether the phone has its text.
                sp?.home?.let { h -> put("home", JSONObject().put("shelf", h.shelf).put("pos", h.pos).put("photo", "https://$HOST/shelfphoto/" + h.photo).put("rect", JSONArray(h.rect))) }
                loans[b.document]?.let { l -> put("lent", JSONObject().put("to", l.to).put("at", l.at)) }
                put("hasCopy", copies.containsKey(b.document))
                put("added", b.timestamp)
                put("page", b.currentPage ?: b.pageCount?.let { Math.round(b.percentage * it).toInt() } ?: JSONObject.NULL)
            })
        }
        val out = JSONObject().put("books", arr).put("now", System.currentTimeMillis()).put("spines", spines.size)
        // The year's goal and the streak (a candle for each day).
        val year = java.time.LocalDate.now().year
        out.put("goal", s.settings.yearGoal).put("year", year)
        out.put("streak", runCatching { io.github.prithirajn.readync.sync.Shelves.streak(s, null) }.getOrDefault(0))
        // Today's passage for the frame on the wall.
        val pool = allClips(s).filter { it.text.trim().length in 50..320 }
        if (pool.isNotEmpty()) {
            val pick = pool[(java.time.LocalDate.now().toEpochDay() % pool.size).toInt()]
            val owner = s.books.values.firstOrNull { it.document == pick.document || pick.document in it.aliases }
            if (owner != null) out.put("quote", JSONObject().put("id", owner.document).put("text", pick.text.trim().replace(RX_2, " "))
                .put("title", owner.displayTitle).put("author", owner.author ?: JSONObject.NULL))
        }
        // New releases and deals, for the next-up table and the bookshop. Their covers come through /extcover/<n>.
        val ext = ArrayList<String>()
        fun coverRef(u: String?): Any = u?.takeIf { it.startsWith("http") }?.let { ext += it; "https://$HOST/extcover/" + (ext.size - 1) } ?: JSONObject.NULL
        val now = System.currentTimeMillis() / 1000
        val rel = JSONArray()
        s.releases.values.filter { !it.skipped && it.key !in s.releasesHidden && it.kind in setOf("book", "volume", "author") }
            .filter { r -> r.date == null || r.date in (now - 45 * 86400)..(now + 120 * 86400) }
            .sortedWith(compareBy({ it.date == null }, { it.date }))
            .take(24)
            .forEach { r ->
                rel.put(JSONObject().put("key", r.key).put("title", r.title).put("series", r.series).put("number", r.number ?: JSONObject.NULL)
                    .put("author", r.author ?: (if (r.kind == "author") r.series else JSONObject.NULL)).put("date", r.date ?: JSONObject.NULL)
                    .put("url", r.url ?: JSONObject.NULL).put("cover", coverRef(r.coverUrl)))
            }
        out.put("releases", rel)
        val deals = JSONArray()
        s.priceWatch.values.mapNotNull { w -> w.best?.let { w to it } }
            .sortedBy { (w, best) -> (best.price ?: 1e9) / ((best.mrp ?: w.lowest ?: best.price ?: 1.0).coerceAtLeast(1.0)) }
            .take(24)
            .forEach { (w, best) ->
                val inLib = s.books[w.document]
                val price = best.price ?: return@forEach
                deals.put(JSONObject().put("id", if (inLib != null) w.document else JSONObject.NULL)
                    .put("title", inLib?.displayTitle ?: w.title ?: "A book").put("author", inLib?.author ?: w.author ?: JSONObject.NULL)
                    .put("price", io.github.prithirajn.readync.ui.rupeesText(price)).put("mrp", best.mrp?.takeIf { it > price }?.let { io.github.prithirajn.readync.ui.rupeesText(it) } ?: JSONObject.NULL)
                    .put("lowest", w.lowest?.let { price <= it + 0.01 } ?: false)
                    .put("store", best.store).put("format", best.format ?: JSONObject.NULL).put("url", best.url ?: w.links.values.firstOrNull() ?: JSONObject.NULL)
                    .put("cover", if (inLib?.coverUrl != null) "https://$HOST/cover/" + android.net.Uri.encode(w.document) else coverRef(w.cover)))
            }
        out.put("deals", deals)
        extCovers = ext
        return out
    }
}
