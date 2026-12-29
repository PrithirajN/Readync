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
import androidx.compose.runtime.collectAsState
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

/** Your follows and reading lists on web-novel sites, brought in as Want to Read, and kept in step both ways. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun WebFollowsCard(vm: AppViewModel, only: WebFollows.Site? = null) {
    val sites = only?.let { listOf(it) } ?: WebFollows.Site.values().toList()
    val c = Cp.colors
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    var site by remember { mutableStateOf<WebFollows.Site?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text(only?.title ?: "Web novels you follow", style = CpType.label, color = c.text)
            Quiet(if (only != null) "Your ${only.title} list comes in as Want to Read. Sign in on ${only.title}'s own page here (your password goes only to them); ones already in your library are left as they are."
                else "The stories you follow on Royal Road, or your Novel Updates reading list, as Want to Read. Sign in on the site's own page here (your password goes only to them); ones already in your library are left as they are.")
            VSpace(12)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (s in sites) PillButton(if (only != null) "Sign in and bring in my list" else "From ${s.title}", { result = null; site = s })
            }
            result?.let { VSpace(8); Quiet(it, color = c.faint) }
            // Two-way with each site: your place there comes in, chapters you read here go out.
            val state by vm.state.collectAsState()
            val ws = io.github.prithirajn.readync.sync.WebSiteSync
            VSpace(12)
            RowDivider()
            for (st in sites) {
                val on = ws.on(state, st.key)
                val out = on && state.extras[ws.outKey(st.key)] != null
                VSpace(12)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Keep ${st.title} in step" + if (st.beta) " (beta)" else "", style = CpType.bodyStrong, color = c.text)
                        Quiet(
                            when {
                                out -> "Signed out of ${st.title}: sign in again with From ${st.title}."
                                on && st == WebFollows.Site.NOVEL_UPDATES -> "Every few hours: the chapter your reading list is on comes here. (Chapters aren't sent back: Novel Updates links to other sites.)"
                                on && st == WebFollows.Site.AO3 -> "Every few hours: works in your history come here as Reading, and chapters you reach in your reader are opened there so your history shows them."
                                on -> "Every few hours: where you've read to there comes here, and chapters you reach in your reader are marked read there."
                                else -> "Sign in with From ${st.title} first; then your reading there and here stay in step."
                            },
                            color = if (out) c.accentText else c.faint,
                        )
                    }
                    CpToggle(on, { v -> scope.launch(Dispatchers.IO) { ws.set(vm.store, st.key, v); if (v) vm.syncNow(quiet = true) } }, "Keep ${st.title} in step")
                }
                // AO3: kudos when you finish a work (off unless you turn it on; it's public on the work).
                if (st == WebFollows.Site.AO3 && on) {
                    VSpace(6)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Quiet("Leave kudos when I finish a work (public on the work)", Modifier.weight(1f), color = c.faint)
                        CpToggle(state.extras[ws.KUDOS] == "1", { v -> scope.launch(Dispatchers.IO) { vm.store.update { x -> x.copy(extras = if (v) x.extras + (ws.KUDOS to "1") else x.extras - ws.KUDOS) } } }, "Leave kudos when I finish")
                    }
                }
            }
        }
    }
    site?.let { s ->
        FollowsWebDialog(s, onStories = { stories ->
            site = null
            scope.launch {
                val n = withContext(Dispatchers.IO) { WebFollows.bringIn(vm.store, s, stories) }
                // Signed in again: that site's two-way sync can read your list once more.
                withContext(Dispatchers.IO) {
                    val ws = io.github.prithirajn.readync.sync.WebSiteSync
                    vm.store.update { x -> x.copy(extras = x.extras - ws.outKey(s.key) - ws.atKey(s.key)) }
                }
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
                                v.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                                    val html = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return@evaluateJavascript
                                    if (!WebFollows.onList(site, u, html)) {
                                        // Signed in somewhere else on the site: go to the list (AO3's is under your name).
                                        val host = android.net.Uri.parse(site.list).host?.removePrefix("www.")
                                        val here = u?.let { android.net.Uri.parse(it) }
                                        val onSite = here?.host?.removePrefix("www.") == host
                                        val signingIn = (here?.path ?: "").contains("login", true) || io.github.prithirajn.readync.source.SiteReading.signedOut(html)
                                        val target = if (onSite && !signingIn) WebFollows.listUrl(site, html) else null
                                        if (target != null && target != u && (site != WebFollows.Site.ROYAL_ROAD || !(here?.path ?: "").startsWith("/my/follows"))) v.loadUrl(target)
                                        return@evaluateJavascript
                                    }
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
