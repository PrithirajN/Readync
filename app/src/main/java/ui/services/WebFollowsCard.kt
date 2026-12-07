package io.github.prithirajn.readync.ui

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import io.github.prithirajn.readync.source.WebFollows
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONTokener

/** Your Royal Road follows and Novel Updates reading list, brought in as Want to Read. */
@Composable
internal fun WebFollowsCard(vm: AppViewModel) {
    val c = Cp.colors
    val scope = rememberCoroutineScope()
    var site by remember { mutableStateOf<WebFollows.Site?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Web novels you follow", style = CpType.label, color = c.text)
            Quiet("The stories you follow on Royal Road, or your Novel Updates reading list, as Want to Read. Sign in on the site's own page here (your password goes only to them); ones already in your library are left as they are.")
            VSpace(12)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (s in WebFollows.Site.values()) PillButton("From ${s.title}", { result = null; site = s })
            }
            result?.let { VSpace(8); Quiet(it, color = c.faint) }
        }
    }
    site?.let { s ->
        FollowsWebDialog(s, onStories = { stories ->
            site = null
            scope.launch {
                val n = withContext(Dispatchers.IO) { WebFollows.bringIn(vm.store, s, stories) }
                result = when {
                    stories.isEmpty() -> "Nothing was on your ${s.title} list."
                    n == 0 -> "All ${stories.size} were already here."
                    else -> "$n of ${stories.size} brought in as Want to Read."
                }
                if (n > 0) vm.syncNow(quiet = true)
            }
        }, onClose = { site = null })
    }
}

/** The site's sign-in, then its list page (every page of it) read once you're on it. */
@Composable
private fun FollowsWebDialog(site: WebFollows.Site, onStories: (List<WebFollows.Story>) -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    var status by remember { mutableStateOf("Sign in; your list is read once it opens") }
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to ${site.title}", style = CpType.bodyStrong, color = c.text)
                    Quiet(status)
                }
                PillButton("Close", onClose)
            }
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        CookieManager.getInstance().setAcceptCookie(true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        val found = linkedMapOf<String, WebFollows.Story>()
                        var page = 1
                        var done = false
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, u: String?) {
                                val v = view ?: return
                                if (done) return
                                // Signed in somewhere else on the site: go to the list.
                                val host = android.net.Uri.parse(site.list).host
                                val listPath = android.net.Uri.parse(site.list).path ?: "/"
                                val here = u?.let { android.net.Uri.parse(it) }
                                if (here != null && here.host == host && !(here.path ?: "").contains("login", true) && !(here.path ?: "").startsWith(listPath.trimEnd('/'))) {
                                    v.loadUrl(site.list); return
                                }
                                v.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                                    val html = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return@evaluateJavascript
                                    if (!WebFollows.onList(site, u, html)) return@evaluateJavascript
                                    WebFollows.parse(site, html).forEach { found.putIfAbsent(it.url, it) }
                                    status = "Reading your list… ${found.size} so far"
                                    val next = WebFollows.nextPage(site, html, page)
                                    if (next != null && page < 40) { page++; v.loadUrl(next) }
                                    else { done = true; onStories(found.values.toList()) }
                                }
                            }
                        }
                        loadUrl(site.start)
                    }
                },
            )
        }
    }
}
