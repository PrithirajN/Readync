package io.github.prithirajn.readync.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONTokener
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Reads a page the way a browser does, unseen: for sites whose bot check (Cloudflare's "Just a
 * moment…") turns plain requests away. It loads the page in a WebView, waits for the check to
 * clear, and hands back the page's HTML. Called off the main thread; the WebView lives on it.
 */
object PageBrowser {
    /** The WebView profile with no sign-ins, for pages read as a visitor (web-novel chapters for an EPUB). */
    private const val CLEAN_PROFILE = "readync-visitor"

    fun install(app: Context) {
        io.github.prithirajn.readync.source.WebNovels.browser = { url -> fetch(app, url) }
        io.github.prithirajn.readync.source.WebNovels.cleanBrowser = { url -> fetch(app, url, clean = true) }
        io.github.prithirajn.readync.source.SeekquelWeb.browser = { url -> fetch(app, url) }
        io.github.prithirajn.readync.source.SffSocials.browser = { url -> fetch(app, url) }
        io.github.prithirajn.readync.source.SffArticleReader.browser = { url -> fetch(app, url, early = true) }
        io.github.prithirajn.readync.source.SffSources.browser = { url -> fetch(app, url, timeoutMs = 18_000) }
        io.github.prithirajn.readync.source.BookPrices.browser = { url -> fetch(app, url, timeoutMs = 20_000) }
        io.github.prithirajn.readync.source.BookPrices.browserUntil = { url, ready -> fetch(app, url, timeoutMs = 25_000, ready = ready) }
        io.github.prithirajn.readync.net.BotCheck.solver = { url, cookies, ua -> clearCheck(app, url, cookies, ua) }
        io.github.prithirajn.readync.net.BotCheck.askUser = { origin, ua -> InBrowserPage.askFor(app, origin, ua) }
        io.github.prithirajn.readync.net.InBrowser.noter = { InBrowserPage.lastNote }
        io.github.prithirajn.readync.net.InBrowser.sender = { origin, cookies, ua, m, u, h, b -> InBrowserPage.send(app, origin, cookies, ua, m, u, h, b) }
    }

    /**
     * Clears a site's bot check (Goodreads' Amazon WAF, StoryGraph's Cloudflare) as a browser would: loads [url] unseen with
     * the saved [cookieHeader] and [userAgent], lets the check's script run, and once the real page
     * shows, hands back the cookies the site then has (the check's own among them). Null if it
     * didn't clear in time. Called off the main thread.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun clearCheck(context: Context, url: String, cookieHeader: String, userAgent: String?, timeoutMs: Long = 25_000): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        val main = Handler(Looper.getMainLooper())
        val latch = CountDownLatch(1)
        var out: String? = null
        var view: WebView? = null
        val gone = java.util.concurrent.atomic.AtomicBoolean(false)
        val host = runCatching { java.net.URL(url).host }.getOrNull() ?: return null
        val domain = "." + host.removePrefix("www.")
        main.post {
            val cm = android.webkit.CookieManager.getInstance()
            cm.setAcceptCookie(true)
            // The saved session goes in first, so the page loads signed in, as it did when you signed in.
            for (part in cookieHeader.split(';')) {
                val kv = part.trim()
                if (kv.indexOf('=') <= 0) continue
                cm.setCookie(url, "$kv; Domain=$domain; Path=/; Secure")
            }
            // Given up on before the main thread got here (the app was frozen in the background, say): no page at all.
            if (gone.get()) return@post
            val w = runCatching { Webs.makeUnseen(context.applicationContext) }.getOrNull() ?: run { latch.countDown(); return@post }
            view = w
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            if (!userAgent.isNullOrBlank()) w.settings.userAgentString = userAgent
            var tries = 0
            var waiting = false
            fun check() {
                if (latch.count == 0L) return
                w.evaluateJavascript("(function(){return document.title+'\\u0001'+document.documentElement.outerHTML.length+'\\u0001'+(function(h){return h.indexOf('awsWaf')>=0||h.indexOf('challenge.js')>=0||h.indexOf('challenge-platform')>=0||h.indexOf('cf-chl')>=0})(document.documentElement.outerHTML)})()") { raw ->
                    waiting = false
                    val s2 = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                    val parts = s2.split('\u0001')
                    val title = parts.getOrNull(0).orEmpty()
                    val length = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    val challenged = parts.getOrNull(2) == "true" || title.contains("human verification", true) || title.contains("just a moment", true) || title.contains("attention required", true) || length < 3000
                    if (!challenged) {
                        cm.flush()
                        out = cm.getCookie(url)
                        latch.countDown()
                    } else if (++tries < (timeoutMs / 1200).toInt()) { waiting = true; main.postDelayed({ check() }, 1200) }
                    else latch.countDown()
                }
            }
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView?, u: String?) {
                    if (!waiting) { waiting = true; main.postDelayed({ check() }, 800) }
                }
            }
            w.loadUrl(url)
        }
        latch.await(timeoutMs + 2_000, TimeUnit.MILLISECONDS)
        // Finished with on the main thread, after anything already waiting there: a page made late is never left running.
        gone.set(true)
        main.post { view?.let { Webs.doneUnseen(it) } }
        return out
    }

    @SuppressLint("SetJavaScriptEnabled")
    /**
     * [ready]: what the page must contain before it's handed back (search results a shop's script
     * fills in after the page itself has loaded); it's looked at again every second or so until then.
     */
    /**
     * Loads a page in the unseen browser, waits until its rendered page matches [ready], then runs
     * [script] there. The script sets `window.__rd` to a string when it's done (it may click
     * through the page first); that string comes back. Blocking; null on timeout.
     */
    fun runScript(context: Context, url: String, ready: Regex, script: String, timeoutMs: Long = 40_000): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        val main = Handler(Looper.getMainLooper())
        val latch = CountDownLatch(1)
        var out: String? = null
        var view: WebView? = null
        val gone = java.util.concurrent.atomic.AtomicBoolean(false)
        val started = System.currentTimeMillis()
        main.post {
            // Given up on before the main thread got here (the app was frozen in the background, say): no page at all.
            if (gone.get()) return@post
            val w = runCatching { Webs.makeUnseen(context.applicationContext) }.getOrNull() ?: run { latch.countDown(); return@post }
            view = w
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            // A phone-sized page, as people see it.
            w.layout(0, 0, 1080, 2400)
            var ran = false
            var polling = false
            fun poll() {
                if (latch.count == 0L) return
                if (System.currentTimeMillis() - started > timeoutMs) { latch.countDown(); return }
                if (!ran) {
                    w.evaluateJavascript("(function(){return document.documentElement.outerHTML})()") { raw ->
                        val page = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                        if (ready.containsMatchIn(page)) { ran = true; w.evaluateJavascript(script, null) }
                        main.postDelayed({ poll() }, 800)
                    }
                } else {
                    w.evaluateJavascript("(function(){return window.__rd===undefined||window.__rd===null?null:String(window.__rd)})()") { raw ->
                        val v = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
                        if (v != null) { out = v; latch.countDown() } else main.postDelayed({ poll() }, 600)
                    }
                }
            }
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView?, u: String?) {
                    if (!polling) { polling = true; main.postDelayed({ poll() }, 600) }
                }
            }
            w.loadUrl(url)
        }
        latch.await(timeoutMs + 2_000, TimeUnit.MILLISECONDS)
        // Finished with on the main thread, after anything already waiting there: a page made late is never left running.
        gone.set(true)
        main.post { view?.let { Webs.doneUnseen(it) } }
        return out
    }

    /** [early]: the page's own text is enough (an article), so it isn't waited for until every advert and picture has loaded. */
    fun fetch(context: Context, url: String, timeoutMs: Long = 25_000, ready: Regex? = null, clean: Boolean = false, early: Boolean = false): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null // never block the screen
        // A browser with none of your sign-ins: only where the phone's WebView can keep one apart.
        if (clean && !androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE)) return null
        val main = Handler(Looper.getMainLooper())
        val latch = CountDownLatch(1)
        var html: String? = null
        var view: WebView? = null
        val gone = java.util.concurrent.atomic.AtomicBoolean(false)
        main.post {
            // Given up on before the main thread got here (the app was frozen in the background, say): no page at all.
            if (gone.get()) return@post
            val w = runCatching { Webs.makeUnseen(context.applicationContext) }.getOrNull() ?: run { latch.countDown(); return@post }
            view = w
            if (clean) {
                val ok = runCatching {
                    androidx.webkit.ProfileStore.getInstance().getOrCreateProfile(CLEAN_PROFILE)
                    androidx.webkit.WebViewCompat.setProfile(w, CLEAN_PROFILE)
                }.isSuccess
                if (!ok) { latch.countDown(); return@post }
            }
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            var tries = 0
            var waiting = false
            fun grab() {
                if (latch.count == 0L) return
                w.evaluateJavascript("(function(){return document.readyState+'\\u0001'+document.title+'\\u0001'+document.documentElement.outerHTML})()") { raw ->
                    waiting = false
                    val s = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                    val loading = s.substringBefore('\u0001') == "loading"
                    val title = s.substringAfter('\u0001', "").substringBefore('\u0001')
                    val page = s.substringAfter('\u0001', "").substringAfter('\u0001', "")
                    val checking = title.contains("just a moment", true) || title.contains("attention required", true) || page.length < 500
                    val notYet = (early && loading) || ready != null && !ready.containsMatchIn(page)
                    if (!checking && !notYet) { html = page; latch.countDown() }
                    else if (++tries < (timeoutMs / 1200).toInt().coerceAtLeast(3)) { waiting = true; main.postDelayed({ grab() }, 1200) }
                    else { if (!checking && page.length >= 500) html = page; latch.countDown() }
                }
            }
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView?, u: String?) {
                    if (!waiting) { waiting = true; main.postDelayed({ grab() }, 500) }
                }
                override fun onPageCommitVisible(v: WebView?, u: String?) {
                    if (early && !waiting) { waiting = true; main.postDelayed({ grab() }, 700) }
                }
            }
            w.loadUrl(url)
            // Looked at after a few seconds whether or not the page says it's shown.
            if (early) main.postDelayed({ if (!waiting) { waiting = true; grab() } }, 3_500)
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        // Finished with on the main thread, after anything already waiting there: a page made late is never left running.
        gone.set(true)
        main.post { view?.let { Webs.doneUnseen(it) } }
        return html
    }
}
