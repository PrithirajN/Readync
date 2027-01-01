package io.github.prithirajn.readync.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.prithirajn.readync.net.HttpResponse
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One unseen page of a site, kept open while requests come (closed after 45 s without one), that
 * sends them itself with XMLHttpRequest: the site's own browser, its pass from a bot check and its
 * cookies. For sites whose check refuses the pass when another client carries it (StoryGraph,
 * 20 Dec). Requests go one at a time; redirects are followed by the browser and the final address
 * comes back as the answer's url.
 */
object InBrowserPage {
    private class Open(val origin: String, val view: WebView, var ready: Boolean, var lastUsed: Long)

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    @Volatile private var open: Open? = null
    /** When the page last couldn't get past the check, per site: not tried again for 20 minutes. */
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** What happened last time, for diagnostics. */
    @Volatile var lastNote: String = "not used yet"
    /**
     * A site whose check the unseen page couldn't pass (a check that waits for a page someone can
     * see): shown once in the app, the next time it's open, to be passed there (SiteCheck). Its
     * pass then serves the unseen page too: same browser, same cookies, same user agent.
     */
    val needsCheck = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** Called as the app opens: a check still waiting from an earlier run (the app may have been closed since). */
    fun restore(context: Context) {
        val p = prefs(context)
        val o = p.getString("needs", null) ?: return
        p.getString("ua", null)?.let { agents[o] = it }
        if (needsCheck.value == null) needsCheck.value = o
    }

    /** The user agent each site's page uses, so the shown page is the same browser to the site. */
    val agents = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The shown page got past [origin]'s check: the unseen page may try again at once. */
    fun passed(context: Context, origin: String) {
        failedAt.remove(origin)
        prefs(context).edit().remove("needs").apply()
        // The window shows it's clear for a moment, then closes itself (SiteCheck).
        lastNote = "check passed on a shown page"
    }
    private const val IDLE_MS = 45_000L
    /**
     * Whether a page is still the check: a check's page is small and untitled or titled for it.
     * Cloudflare puts its challenge-platform script on ordinary pages too, so that alone counts
     * only on a small page.
     */
    fun onCheck(html: String, title: String, len: Int): Boolean =
        html.contains("Unusual activity detected", true) || title.contains("just a moment", true) || title.contains("security verification", true) || len < 3000 || html.contains("in-app browsers is not supported", true) || (CHALLENGE.containsMatchIn(html) && len < 15000)

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("site_check", Context.MODE_PRIVATE)

    /** Opened by hand (the tracker's "Open StoryGraph" under a refused request). */
    fun open(context: Context, origin: String, userAgent: String?) {
        if (!userAgent.isNullOrBlank()) agents[origin] = userAgent
        else if (agents[origin] == null) prefs(context).getString("ua", null)?.let { agents[origin] = it }
        prefs(context).edit().remove("later.$origin").apply()
        needsCheck.value = origin
    }

    /** "Later" on the shown check: not shown again for six hours. */
    fun later(context: Context) {
        val o = needsCheck.value ?: return
        prefs(context).edit().remove("needs").putLong("later.$o", System.currentTimeMillis()).apply()
        needsCheck.value = null
    }

    /** A tracker's check that didn't clear unseen (Goodreads): asked of you with its own browser's user agent. */
    fun askFor(context: Context, origin: String, userAgent: String?) {
        if (!userAgent.isNullOrBlank()) agents[origin] = userAgent
        ask(context, origin)
    }

    private fun ask(context: Context, origin: String) {
        val p = prefs(context)
        if (System.currentTimeMillis() - p.getLong("later.$origin", 0L) < 6 * 3600_000L) return
        p.edit().putString("needs", origin).putString("ua", agents[origin]).apply()
        needsCheck.value = origin
    }

    internal val CHALLENGE = Regex("challenge-platform|cf-chl|awsWaf|challenge\\.js", RegexOption.IGNORE_CASE)
    // Headers a page can't set (the browser sets its own).
    private val FORBIDDEN = setOf("cookie", "user-agent", "host", "origin", "referer", "connection", "content-length", "accept-encoding", "upgrade-insecure-requests")

    fun send(context: Context, origin: String, cookieHeader: String, userAgent: String?, method: String, url: String, headers: Map<String, String>, body: String?): Pair<HttpResponse, String?>? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        synchronized(lock) {
            val page = page(context, origin, cookieHeader, userAgent) ?: return null
            page.lastUsed = System.currentTimeMillis()
            val id = "r" + System.nanoTime()
            val hs = JSONObject()
            for ((k, v) in headers) if (k.lowercase() !in FORBIDDEN && !k.lowercase().startsWith("sec-")) hs.put(k, v)
            val script = """(function(){var x=new XMLHttpRequest();x.open(${JSONObject.quote(method)},${JSONObject.quote(url)},true);x.withCredentials=true;
var h=${hs};for(var k in h){try{x.setRequestHeader(k,h[k])}catch(e){}}
x.onload=function(){window['$id']=JSON.stringify({s:x.status,u:x.responseURL,b:x.responseText,ct:x.getResponseHeader('content-type')||''})};
x.onerror=function(){window['$id']=JSON.stringify({s:0})};x.send(${if (body == null) "null" else JSONObject.quote(body)})})()"""
            val latch = CountDownLatch(1)
            var raw: String? = null
            val started = System.currentTimeMillis()
            fun poll() {
                if (latch.count == 0L) return
                if (System.currentTimeMillis() - started > 30_000) { latch.countDown(); return }
                page.view.evaluateJavascript("(function(){var v=window['$id'];return v===undefined?null:v})()") { r ->
                    val v = runCatching { JSONTokener(r).nextValue() as? String }.getOrNull()
                    if (v != null) { raw = v; page.view.evaluateJavascript("delete window['$id']", null); latch.countDown() } else main.postDelayed({ poll() }, 250)
                }
            }
            main.post { page.view.evaluateJavascript(script, null); main.postDelayed({ poll() }, 200) }
            latch.await(32, TimeUnit.SECONDS)
            page.lastUsed = System.currentTimeMillis()
            scheduleClose()
            val o = raw?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
            val code = o.optInt("s")
            lastNote = "request $method ${url.take(60)} → HTTP $code"
            if (code == 0) return null
            // Refused inside the browser too: its pass has run out; a fresh page next time.
            if (code == 403) close()
            val headersOut = mutableMapOf<String, List<String>>()
            o.optString("ct").takeIf { it.isNotEmpty() }?.let { headersOut["content-type"] = listOf(it) }
            val cookies = runCatching { android.webkit.CookieManager.getInstance().getCookie(origin) }.getOrNull()
            return HttpResponse(code, headersOut, o.optString("b"), o.optString("u").ifEmpty { url }) to cookies
        }
    }

    /** The open page for [origin], loaded and past the check; null when it couldn't get there in time. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun page(context: Context, origin: String, cookieHeader: String, userAgent: String?): Open? {
        open?.let { if (it.origin == origin && it.ready) return it }
        if (System.currentTimeMillis() - (failedAt[origin] ?: 0L) < 20 * 60_000L) return null
        close()
        val latch = CountDownLatch(1)
        var made: Open? = null
        val host = runCatching { java.net.URL(origin).host }.getOrNull() ?: return null
        if (!userAgent.isNullOrBlank()) agents[origin] = io.github.prithirajn.readync.net.InBrowser.browserUa(userAgent)!!
        main.post {
            val cm = android.webkit.CookieManager.getInstance()
            cm.setAcceptCookie(true)
            for (part in cookieHeader.split(';')) {
                val kv = part.trim()
                if (kv.indexOf('=') <= 0) continue
                // The browser's own pass from the check stays its own: an older copy kept with the
                // sign-in would replace the one a shown page just earned.
                val name = kv.substringBefore('=').trim()
                if (name == "cf_clearance" || name == "__cf_bm" || name.startsWith("cf_chl")) continue
                cm.setCookie(origin, "$kv; Domain=.${host.removePrefix("www.")}; Path=/; Secure")
            }
            val w = runCatching { Webs.makeUnseen(context.applicationContext) }.getOrNull() ?: run { latch.countDown(); return@post }
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            Webs.asBrowser(w, userAgent)
            // A phone-sized page, as people see it (a check's script may look at the page's size).
            w.layout(0, 0, 1080, 2400)
            val o = Open(origin, w, false, System.currentTimeMillis())
            made = o
            var tries = 0
            var pageText = ""
            fun check() {
                if (latch.count == 0L) return
                w.evaluateJavascript("(function(){var t=(document.body?document.body.innerText:'').replace(/\\s+/g,' ').slice(0,160);var b=[].slice.call(document.querySelectorAll('button,a,input[type=submit]')).map(function(e){return (e.innerText||e.value||'').trim()}).filter(Boolean).slice(0,6).join(' / ');return t+' [buttons: '+b+']'})()") { r -> pageText = runCatching { JSONTokener(r).nextValue() as? String }.getOrNull().orEmpty() }
                w.evaluateJavascript("(function(){return document.documentElement.outerHTML.length+'|'+document.title+'|'+document.documentElement.outerHTML.slice(0,20000)})()") { r ->
                    val v = runCatching { JSONTokener(r).nextValue() as? String }.getOrNull().orEmpty()
                    val len = v.substringBefore('|').toIntOrNull() ?: 0
                    val title = v.substringAfter('|').substringBefore('|')
                    val blocked = InBrowserPage.onCheck(v, title, len)
                    if (!blocked) { o.ready = true; lastNote = "past the check after ${tries + 1}s"; latch.countDown() }
                    else {
                        lastNote = "still on the check (title \"${title.take(40)}\", ${len} chars) after ${tries + 1}s; page says: ${pageText.ifEmpty { "nothing" }}"
                        if (++tries < 25) main.postDelayed({ check() }, 1000) else latch.countDown()
                    }
                }
            }
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView?, u: String?) { main.postDelayed({ check() }, 700) }
            }
            w.loadUrl(origin)
        }
        latch.await(32, TimeUnit.SECONDS)
        val o = made ?: return null
        if (!o.ready) { failedAt[origin] = System.currentTimeMillis(); ask(context, origin); main.post { Webs.doneUnseen(o.view) }; return null }
        failedAt.remove(origin)
        open = o
        return o
    }

    private fun scheduleClose() {
        main.postDelayed({
            val o = open ?: return@postDelayed
            if (System.currentTimeMillis() - o.lastUsed >= IDLE_MS) close()
        }, IDLE_MS + 500)
    }

    private fun close() {
        val o = open ?: return
        open = null
        main.post { Webs.doneUnseen(o.view) }
    }
}
