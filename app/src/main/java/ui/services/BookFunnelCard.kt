package io.github.prithirajn.readync.ui

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.BookFunnel
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONTokener

/** BookFunnel (Sync › Sources): your BookFunnel library brought in as books. Nothing is sent there. */
@Composable
internal fun BookFunnelCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val scope = rememberSafeScope()
    var signing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val on = BookFunnel.on(state)
    val out = on && state.extras[BookFunnel.OUT] != null
    val count = BookFunnel.all(state).size
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("BookFunnel", style = CpType.label, color = c.text)
            Quiet("The books in your BookFunnel library (reader magnets, review copies, bonus stories) come in on Want to read with their covers. Sign in on BookFunnel's own page here (your password goes only to them); the library is read then and every 12 hours after. Readync only reads it.")
            result?.let { VSpace(8); Quiet(it, color = c.faint) }
            VSpace(12)
            RowDivider()
            VSpace(12)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Quiet(
                    when {
                        out -> "Signed out: sign in again to keep reading your library"
                        on -> buildString {
                            append("$count book${if (count == 1) "" else "s"}")
                            state.extras[BookFunnel.AT]?.toLongOrNull()?.let { append(" · read ${ago(it * 1000)}") }
                        }
                        else -> "Not linked"
                    },
                    color = if (out) c.accentText else c.faint,
                    modifier = Modifier.weight(1f),
                )
                PillButton(if (on && !out) "Read now" else "Sign in", { result = null; signing = true }, outlined = on && !out)
            }
            if (on) {
                VSpace(6)
                Quiet("Stop reading BookFunnel", color = c.faint, modifier = Modifier.padding(vertical = 4.dp).bouncyClickable(androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClickLabel = "Stop") {
                    scope.launch(Dispatchers.IO) { BookFunnel.unlink(vm.store) }
                })
            }
        }
    }
    if (signing) {
        BookFunnelWebDialog(onLibrary = { items ->
            signing = false
            scope.launch {
                val n = withContext(Dispatchers.IO) { BookFunnel.bringIn(vm.store, items) }
                result = when {
                    items.isEmpty() -> "Your BookFunnel library is empty."
                    n == 0 -> "${items.size} book${if (items.size == 1) "" else "s"} in BookFunnel, all already here."
                    else -> "$n of ${items.size} brought in on Want to read."
                }
            }
        }, onClose = { signing = false })
    }
}

/** BookFunnel's sign-in, then your library read once it opens. */
@Composable
private fun BookFunnelWebDialog(onLibrary: (List<BookFunnel.Item>) -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    var status by remember { mutableStateOf("Sign in; your library is read once it opens") }
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to BookFunnel", style = CpType.bodyStrong, color = c.text)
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
                        var done = false
                        var tries = 0
                        fun look(v: WebView, u: String?) {
                            if (done) return
                            v.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                                val html = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return@evaluateJavascript
                                val host = u?.let { android.net.Uri.parse(it) }
                                if (host?.host != "my.bookfunnel.com" || (host.path ?: "").contains("login", true)) return@evaluateJavascript
                                if (!BookFunnel.isLibrary(html)) {
                                    // A page drawn by script may need a moment; elsewhere on the site, go to the library.
                                    if (tries++ < 3) { status = "Reading your library…"; v.postDelayed({ look(v, v.url) }, 1500) } else if (u != BookFunnel.LIBRARY) { tries = 0; v.loadUrl(BookFunnel.LIBRARY) }
                                    return@evaluateJavascript
                                }
                                done = true
                                onLibrary(BookFunnel.parse(html))
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, u: String?) { view?.let { look(it, u) } }
                        }
                        loadUrl(BookFunnel.START)
                    }
                },
            )
        }
    }
}

/** On a book that's in your BookFunnel library: read it there, or get the file from its download page. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun BookFunnelBookCard(vm: AppViewModel, state: Snapshot, book: Book) {
    val context = LocalContext.current
    val scope = rememberSafeScope()
    val info = BookFunnel.info(state, book.document) ?: return
    Column(Modifier.padding(horizontal = 4.dp)) {
        Quiet(if (info.audio) "In your BookFunnel library (audiobook)." else "In your BookFunnel library.")
        VSpace(12)
        BigButton(if (info.audio) "Listen on BookFunnel" else "Read on BookFunnel", { openLink(context, info.readUrl) }, filled = true)
        VSpace(8)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Download page", { openLink(context, info.downloadUrl) })
            PillButton("Not from BookFunnel", { scope.launch(Dispatchers.IO) { vm.store.update { x -> x.copy(extras = x.extras - BookFunnel.key(book.document)) } } })
        }
    }
}
