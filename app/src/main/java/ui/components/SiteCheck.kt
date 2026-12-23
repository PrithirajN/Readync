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
        else -> runCatching { java.net.URL(o).host.removePrefix("www.") }.getOrDefault(o)
    }
    var passed by remember(o) { mutableStateOf(false) }
    val close = { InBrowserPage.needsCheck.value = null }
    val later = { InBrowserPage.later(context) }
    Dialog(onDismissRequest = { if (passed) close() else later() }, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (passed) "$name is ready" else "$name is checking this phone", style = CpType.bodyStrong, color = c.text)
                    Quiet(if (passed) "Updates to $name go again now." else "Its security check stops updates sent in the background. It usually clears in a few seconds; if it shows a box, tap it.")
                }
                if (passed) PillButton("Done", close) else PillButton("Later", later)
            }
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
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
                                    CookieManager.getInstance().flush()
                                    InBrowserPage.passed(ctx, o)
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
    }
}
