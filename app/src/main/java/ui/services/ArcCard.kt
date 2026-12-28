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
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.Arcs
import io.github.prithirajn.readync.sync.arcFromTrackers
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONTokener

/**
 * ARC reviews (Sync › Sources): your shelves on NetGalley, Edelweiss+, BookSirens and Booksprout,
 * brought in as books with their deadlines. Sign in on the site's own page here; the shelf is read
 * then and every 12 hours after. Nothing is ever sent to these sites.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ArcSitesCard(vm: AppViewModel, state: Snapshot, only: Arcs.Site? = null) {
    val c = Cp.colors
    val scope = rememberSafeScope()
    var site by remember { mutableStateOf<Arcs.Site?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text(only?.title ?: "ARC reviews", style = CpType.label, color = c.text)
            Quiet("The review copies you're approved for come in as books, with when your review is due or when they archive. Sign in on the site's own page here (your password goes only to them). Readync only reads your shelf; it never sends anything to these sites. (Beta: built without an account on them.)")
            result?.let { VSpace(8); Quiet(it, color = c.faint) }
            for (s in (only?.let { listOf(it) } ?: Arcs.Site.entries)) {
                val on = state.extras[Arcs.onKey(s)] == "1"
                val out = on && state.extras[Arcs.outKey(s)] != null
                val count = Arcs.all(state).count { it.value.site == s }
                VSpace(12)
                RowDivider()
                VSpace(12)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.title, style = CpType.bodyStrong, color = c.text)
                        Quiet(
                            when {
                                out -> "Signed out: sign in again to keep reading your shelf"
                                on -> buildString {
                                    append("$count ARC${if (count == 1) "" else "s"}")
                                    state.extras[Arcs.atKey(s)]?.toLongOrNull()?.let { append(" · read ${ago(it * 1000)}") }
                                    Arcs.ratio(state, s)?.first?.let { append(" · feedback ratio $it%") }
                                }
                                else -> "Not linked"
                            },
                            color = if (out) c.accentText else c.faint,
                        )
                    }
                    PillButton(if (on && !out) "Read now" else "Sign in", { result = null; site = s }, outlined = on && !out)
                }
                if (on) {
                    VSpace(6)
                    Quiet("Stop reading ${s.title}", color = c.faint, modifier = Modifier.padding(vertical = 4.dp).bouncyClickable(androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClickLabel = "Stop") {
                        scope.launch(Dispatchers.IO) { Arcs.unlink(vm.store, s) }
                    })
                }
            }
            // What's due, soonest first.
            val due = Arcs.dueSoon(state, days = 30).filter { only == null || it.second.site == only }
            if (due.isNotEmpty()) {
                VSpace(14)
                RowDivider()
                VSpace(12)
                DeviceLabel("Due next", color = c.quiet)
                for ((doc, info) in due.take(8)) {
                    val b = state.books[doc] ?: continue
                    Row(Modifier.fillMaxWidth().bouncyClickable(androidx.compose.foundation.shape.RoundedCornerShape(8.dp), onClickLabel = b.displayTitle) { AppActions.pending.value = AppAction.OpenBook(doc) }.padding(vertical = 6.dp)) {
                        Text(b.displayTitle, style = CpType.body, color = c.text, maxLines = 1, modifier = Modifier.weight(1f))
                        Text(Arcs.when_(info).orEmpty(), style = CpType.small, color = if ((info.deadline ?: 0) < Arcs.today()) c.errorText else c.quiet, maxLines = 1)
                    }
                }
            }
        }
    }
    site?.let { s ->
        ArcWebDialog(s, onShelf = { shelf ->
            site = null
            scope.launch {
                val n = withContext(Dispatchers.IO) {
                    val engine = io.github.prithirajn.readync.sync.SyncEngine(vm.store)
                    Arcs.bringIn(vm.store, s, shelf) { past -> engine.arcFromTrackers(past) }
                }
                result = when {
                    shelf.items.isEmpty() -> "Nothing found on your ${s.title} shelf. If it isn't empty, tell me what the page shows; its layout may differ from what Readync expects."
                    n == 0 -> "${shelf.items.size} ARC${if (shelf.items.size == 1) "" else "s"} on ${s.title}, all already here (dates updated)."
                    else -> "$n of ${shelf.items.size} brought in on Want to read."
                }
            }
        }, onClose = { site = null })
    }
}

/** The site's sign-in, then your shelf read once it opens. */
@Composable
private fun ArcWebDialog(site: Arcs.Site, onShelf: (Arcs.Shelf) -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    var status by remember { mutableStateOf("Sign in; your shelf is read once it opens") }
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
                        var done = false
                        var tries = 0
                        // After your shelf: its history (Feedback Sent, Will Not Give Feedback), page by page.
                        var main: Arcs.Shelf? = null
                        val more = ArrayList<Arcs.Item>()
                        val queue = ArrayDeque<Pair<String, Arcs.Part>>()
                        var current: Pair<String, Arcs.Part>? = null
                        var pagesInPart = 0
                        fun finish() { done = true; val m = main ?: Arcs.Shelf(emptyList()); onShelf(m.copy(items = (m.items + more).distinctBy { it.id })) }
                        fun nextPart(v: WebView) {
                            current = queue.removeFirstOrNull()
                            pagesInPart = 0
                            current?.let { (url, _) -> status = "Reading your past ARCs… ${more.size} so far"; v.loadUrl(url) } ?: finish()
                        }
                        fun look(v: WebView, u: String?) {
                            if (done) return
                            v.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                                val html = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return@evaluateJavascript
                                current?.let { (_, part) ->
                                    val items = Arcs.parse(site, html).items
                                    if (items.isEmpty() && tries < 3) { tries++; v.postDelayed({ look(v, v.url) }, 1500); return@evaluateJavascript }
                                    tries = 0
                                    more += Arcs.inPart(items, part, html)
                                    val next = Arcs.nextPage(site, html)?.takeIf { it != u }
                                    if (next != null && ++pagesInPart < 10) { status = "Reading your past ARCs… ${more.size} so far"; v.loadUrl(next) } else nextPart(v)
                                    return@evaluateJavascript
                                }
                                if (!Arcs.onShelf(site, u, html)) {
                                    // Signed in somewhere else on the site: go to the shelf.
                                    val here = u?.let { android.net.Uri.parse(it) }
                                    val signingIn = (here?.path ?: "").contains("login", true) || io.github.prithirajn.readync.source.SiteReading.signedOut(html)
                                    if (u != null && site.host in u && !signingIn && u != site.shelf) v.loadUrl(site.shelf)
                                    return@evaluateJavascript
                                }
                                val shelf = Arcs.parse(site, html)
                                // A page drawn by script may need a moment before its books are there.
                                if (shelf.items.isEmpty() && tries < 4) { tries++; status = "Reading your shelf…"; v.postDelayed({ look(v, v.url) }, 1500); return@evaluateJavascript }
                                tries = 0
                                main = shelf
                                queue.addAll(Arcs.parts(site, html))
                                nextPart(v)
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, u: String?) { view?.let { look(it, u) } }
                        }
                        loadUrl(site.start)
                    }
                },
            )
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
/** On a book that's an ARC: where it's from, its dates, and feedback (opened on the site, never sent from here). */
@Composable
internal fun ArcBookCard(vm: AppViewModel, state: Snapshot, book: Book) {
    val c = Cp.colors
    val context = LocalContext.current
    val scope = rememberSafeScope()
    val info = Arcs.info(state, book.document) ?: return
    fun date(d: Long?) = d?.let { java.time.LocalDate.ofEpochDay(it).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")) }
    Column(Modifier.padding(horizontal = 4.dp)) {
        Quiet(listOfNotNull(
            "From ${info.site.title}",
            date(info.due)?.let { "review due $it" },
            date(info.archive)?.let { "archives $it" },
            date(info.pub)?.let { "published $it" },
        ).joinToString(" · "))
        VSpace(6)
        Quiet(if (info.feedback) "Feedback sent." else Arcs.when_(info)?.let { "Feedback not sent yet · $it" } ?: "Feedback not sent yet", color = if (!info.feedback && (info.deadline ?: Long.MAX_VALUE) < Arcs.today()) c.errorText else c.faint)
        VSpace(12)
        // Your review from the finish flow (else the newest journal line) is copied, then the site's page
        // opens: you paste it into their feedback form and send it yourself.
        val words = book.review?.takeIf { it.isNotBlank() } ?: state.journal[book.document]?.maxByOrNull { it.at }?.text
        BigButton("Give feedback on ${info.site.title}", {
            words?.let {
                val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("Review", it))
                vm.notify("Your review is copied", "Paste it into ${info.site.title}'s feedback form")
            }
            openLink(context, info.url)
        }, filled = book.status == ReadStatus.FINISHED && !info.feedback)
        VSpace(8)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(if (info.feedback) "Mark feedback not sent" else "I've sent feedback", {
                scope.launch(Dispatchers.IO) {
                    vm.store.update { x ->
                        val raw = x.extras[Arcs.key(book.document)] ?: return@update x
                        val o = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return@update x
                        x.copy(extras = x.extras + (Arcs.key(book.document) to o.put("f", !info.feedback).toString()))
                    }
                }
            })
            PillButton("Not an ARC", { scope.launch(Dispatchers.IO) { vm.store.update { x -> x.copy(extras = x.extras - Arcs.key(book.document)) } } })
        }
    }
}
