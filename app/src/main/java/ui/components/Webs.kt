package io.github.prithirajn.readync.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Every web page the app shows or reads, kept quiet when you leave the app. A page left open (an
 * article, a shop, a sign-in) keeps running its scripts after you switch away unless told to stop,
 * and Android closes an app that keeps working in the background ("excessive CPU"). So: on leaving,
 * each page is paused and the pages' timers stop (unless an unseen page is being read for a job, and
 * only for as long as it's read); on coming back they carry on. A page that leaves the screen is
 * destroyed, not left running.
 */
object Webs {
    private val all: MutableSet<WebView> = Collections.newSetFromMap(WeakHashMap())
    private val unseen: MutableSet<WebView> = Collections.newSetFromMap(WeakHashMap())
    private val reading = AtomicInteger(0)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var away = false

    /**
     * The page passed off as the phone's browser: Chrome's user agent (not the WebView's), and no
     * X-Requested-With header naming the app. For sites that refuse in-app pages (StoryGraph).
     */
    fun asBrowser(w: WebView, userAgent: String? = null) {
        w.settings.userAgentString = io.github.prithirajn.readync.net.InBrowser.browserUa(userAgent?.takeIf { it.isNotBlank() } ?: w.settings.userAgentString)
        runCatching {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                androidx.webkit.WebSettingsCompat.setRequestedWithHeaderOriginAllowList(w.settings, emptySet())
        }
    }

    /** A page to show (main thread). */
    fun make(context: Context): WebView = WebView(context).also {
        // Full size, not "wrap content" (an AndroidView's default): a WebView told to wrap its
        // content gives its page a screen height of 0 (CSS vh = 0), so a menu or sign-in sheet sized
        // by the screen shows nothing (Bookswagon's menu, with Sign In in it, on the vivo, 3 Dec).
        it.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        synchronized(all) { all += it }
        // The timers may have been stopped while the app was away with no page left to start them again.
        if (!away) runCatching { it.resumeTimers() }
    }

    /** An unseen page read for a job (main thread); [done] when it's finished with, from any thread. */
    fun makeUnseen(context: Context): WebView {
        val w = WebView(context)
        synchronized(all) { all += w; unseen += w }
        // Its scripts have to run (a bot check, a shop's results) even with the app away.
        if (reading.incrementAndGet() == 1) w.resumeTimers()
        // Never longer than this, whatever happens to whoever asked for it: a page left loading with the
        // timers on is what got the app closed for working too hard in the background (8 Dec).
        main.postDelayed({ doneUnseen(w) }, MAX_UNSEEN_MS)
        return w
    }

    /** An unseen page finished with: destroyed, and the timers stopped again if the app is away. Once per page. */
    fun doneUnseen(w: WebView?) {
        main.post {
            val page = w ?: return@post
            val was = synchronized(all) { all -= page; unseen.remove(page) }
            if (!was) return@post
            runCatching { page.stopLoading(); page.loadUrl("about:blank"); page.destroy() }
            if (reading.decrementAndGet() <= 0) { reading.set(0); if (away) pauseAll() }
        }
    }

    /** How long an unseen page may live (the slowest reads take about a minute). */
    private const val MAX_UNSEEN_MS = 120_000L

    /**
     * Loads [url] once [w] has been laid out with a height: a page loaded into a WebView that is still
     * 0 high (an AndroidView's factory runs before layout) keeps 0 as its screen height (CSS vh), so
     * anything sized by it (a sliding menu, a sign-in sheet) shows nothing.
     */
    fun loadWhenSized(w: WebView, url: String) {
        if (w.height > 0) { w.loadUrl(url); return }
        w.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (v.height <= 0) return
                v.removeOnLayoutChangeListener(this)
                (v as WebView).loadUrl(url)
            }
        })
    }

    /** A shown page leaving the screen (an AndroidView's onRelease): stopped and destroyed. */
    fun release(view: View) {
        val w = view as? WebView ?: (view as? ViewGroup)?.let { g -> (0 until g.childCount).map(g::getChildAt).firstOrNull { it is WebView } as WebView? } ?: return
        synchronized(all) { all -= w }
        runCatching { w.stopLoading(); w.loadUrl("about:blank"); (w.parent as? ViewGroup)?.removeView(w); w.destroy() }
    }

    /** Whether an unseen page is being read now. */
    fun reading() = reading.get() > 0

    /** The app went to the background. */
    fun onAway() {
        away = true
        main.post { pauseAll() }
        // A minute on, anything still about (a page a job forgot) is stopped and the timers with it.
        main.postDelayed({ if (away) settle() }, 60_000L)
    }

    /** Away: shown pages paused, unseen ones older than they should be gone, timers stopped when nothing's read. */
    private fun settle() {
        if (!away) return
        pauseAll()
        if (reading.get() <= 0) synchronized(all) { all.firstOrNull() }?.let { runCatching { it.pauseTimers() } }
    }

    /** The app came back. */
    fun onBack() {
        away = false
        main.post {
            val pages = synchronized(all) { all.toList() }
            pages.forEach { runCatching { it.onResume() } }
            pages.firstOrNull()?.let { runCatching { it.resumeTimers() } }
        }
    }

    private fun pauseAll() {
        if (!away) return
        val pages = synchronized(all) { all.filter { it !in unseen } }
        pages.forEach { runCatching { it.onPause() } }
        // The timers are shared by every page in the app: stopped only when no unseen page is being read.
        if (reading.get() == 0) synchronized(all) { all.firstOrNull() }?.let { runCatching { it.pauseTimers() } }
    }
}
