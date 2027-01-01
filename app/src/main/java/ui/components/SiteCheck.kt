package io.github.prithirajn.readync.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import org.json.JSONTokener

/**
 * A site's bot check that the unseen page couldn't pass (StoryGraph's Cloudflare check waits for a
 * page someone can see, 20 Dec): the site shown here, once, so the check passes as it does in
 * Chrome. Most pass on their own in a few seconds; some ask for a tap on a box. Closes itself once
 * the site's own page is showing, then sync runs again with the pass.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteCheck() {
    val origin by InBrowserPage.needsCheck.collectAsState()
    val o = origin ?: return
    val context = LocalContext.current
    val c = Cp.colors
    val name = when {
        o.contains("storygraph") -> "StoryGraph"
        o.contains("goodreads") -> "Goodreads"
        else -> runCatching { java.net.URL(o).host.removePrefix("www.") }.getOrDefault(o)
    }
    var passed by remember(o) { mutableStateOf(false) }
    val close = { InBrowserPage.needsCheck.value = null }
    val later = { InBrowserPage.later(context) }
    val onPassed: () -> Unit = { passed = true }
    // The site cleared in a small card at the bottom, by itself (26 Dec: a full-screen site opening on its
    // own was startling; a note asking first lost what he liked, that it cleared by itself). It's a
    // real, visible page, so the check passes as it does in Chrome; Bigger if it wants a tap on a box.
    var big by remember(o) { mutableStateOf(false) }
    if (!big) {
        // A window of its own over whatever is open (30 Dec: as a popup it came up under an open book's page,
        // unseen); what's behind it still takes taps, and nothing is dimmed.
        Dialog(onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
            val holder = androidx.compose.ui.platform.LocalView.current
            androidx.compose.runtime.SideEffect {
                (holder.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.run {
                    clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
                    setGravity(android.view.Gravity.BOTTOM)
                    setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            }
            var shown by remember(o) { mutableStateOf(false) }
            androidx.compose.runtime.LaunchedEffect(o) { shown = true }
            androidx.compose.animation.AnimatedVisibility(
                visible = shown,
                enter = androidx.compose.animation.slideInVertically { it / 2 } + androidx.compose.animation.fadeIn(),
            ) {
                CpCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 96.dp)) {
                    Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (passed) "$name is clear" else "Clearing $name's check\u2026", style = CpType.label, color = c.text)
                                Quiet(if (passed) "Your updates to $name go again." else "Usually a few seconds. If it shows a box, tap it.")
                            }
                            if (!passed) {
                                Quiet("Bigger", color = c.faint, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp).bouncyClickable(androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClickLabel = "Show it bigger") { big = true })
                                Quiet("Later", color = c.faint, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp).bouncyClickable(androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClickLabel = "Later") { later() })
                            }
                        }
                        if (!passed) {
                            VSpace(8)
                            CheckPage(o, Modifier.fillMaxWidth().height(150.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)), onPassed, close)
                        }
                    }
                }
            }
        }
        return
    }
    Dialog(onDismissRequest = { if (passed) close() else later() }, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (passed) "$name is ready" else "$name is checking this phone", style = CpType.bodyStrong, color = c.text)
                    Quiet(if (passed) "Updates to $name go again now." else "Its security check stops updates sent in the background. It usually clears in a few seconds; if it shows a box, tap it.")
                }
                if (passed) PillButton("Done", close) else PillButton("Later", later)
            }
            CheckPage(o, Modifier.fillMaxWidth().weight(1f), onPassed, close)
        }
    }
}

/** The site's page, watched until its check has passed; then its pass is kept and sync runs. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CheckPage(o: String, modifier: Modifier, onPassed: () -> Unit, close: () -> Unit) {
            var passed = false
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = modifier,
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        CookieManager.getInstance().setAcceptCookie(true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        Webs.asBrowser(this, InBrowserPage.agents[o])
                        val view = this
                        var tries = 0
                        fun check() {
                            if (passed) return
                            view.evaluateJavascript("(function(){return document.documentElement.outerHTML.length+'|'+document.title+'|'+document.documentElement.outerHTML.slice(0,20000)})()") { r ->
                                val v = runCatching { JSONTokener(r).nextValue() as? String }.getOrNull().orEmpty()
                                val len = v.substringBefore('|').toIntOrNull() ?: 0
                                val title = v.substringAfter('|').substringBefore('|')
                                val blocked = InBrowserPage.onCheck(v, title, len)
                                if (!blocked) {
                                    passed = true
                                    onPassed()
                                    CookieManager.getInstance().flush()
                                    // Goodreads' updates don't go through this browser: its pass is handed to them.
                                    runCatching { java.net.URL(o).host }.getOrNull()?.let { h -> CookieManager.getInstance().getCookie(o)?.let { io.github.prithirajn.readync.net.BotCheck.passedBy(h, it) } }
                                    InBrowserPage.passed(ctx, o)
                                    // Its pause ends with the check: what waited goes with this sync.
                                    val id = if (o.contains("goodreads")) "goodreads" else if (o.contains("storygraph")) "storygraph" else null
                                    if (id != null) { io.github.prithirajn.readync.sync.SyncEngine.busyUntil.remove(id); io.github.prithirajn.readync.sync.SyncEngine.busyStrikes.remove(id) }
                                    io.github.prithirajn.readync.sync.SyncWorker.runNow(ctx.applicationContext)
                                    view.postDelayed({ close() }, 1500)
                                } else if (++tries < 300) view.postDelayed({ check() }, 1000)
                            }
                        }
                        // A "Continue" that opens a new window or the site's app (StoryGraph's "Continue on
                        // StoryGraph" did nothing, 20 Dec): followed here, in this page.
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(false)
                        webChromeClient = android.webkit.WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(v: WebView?, u: String?) { view.postDelayed({ check() }, 700) }
                            override fun shouldOverrideUrlLoading(v: WebView?, req: android.webkit.WebResourceRequest?): Boolean {
                                val u = req?.url ?: return false
                                if (u.scheme == "http" || u.scheme == "https") return false
                                // intent:// and app links: the web address they carry, if any, opened here instead.
                                val fallback = u.toString().substringAfter("S.browser_fallback_url=", "").substringBefore(';').let { android.net.Uri.decode(it) }
                                    .ifEmpty { u.getQueryParameter("url") ?: u.getQueryParameter("redirect") ?: "" }
                                view.loadUrl(if (fallback.startsWith("http")) fallback else o)
                                return true
                            }
                        }
                        Webs.loadWhenSized(this, o)
                    }
                },
            )
}
