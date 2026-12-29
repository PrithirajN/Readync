package io.github.prithirajn.readync.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.source.ListImport
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * Deals › Import a list: an Amazon wish list (its link), a Bookswagon or Atlantic Books wishlist
 * (read off the page, signed in, in here), or a CSV file. Each book on it is tracked.
 */
@Composable
internal fun ImportListSheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var amazon by remember { mutableStateOf(false) }
    var shop by remember { mutableStateOf<ListImport.WishShop?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
        if (text == null) { said = "Couldn't open that file"; return@rememberLauncherForActivityResult }
        runCatching { ListImport.fromCsv(text) }
            .onSuccess { rows -> vm.importList(rows, "CSV file") { m, ok -> if (ok) { vm.notify(m); onClose() } else said = m } }
            .onFailure { said = it.message ?: "Couldn't read that file" }
    }
    PlainSheet("Import a list", onClose) {
        Quiet("Every book on it is tracked here, looked for at ${io.github.prithirajn.readync.source.BookPrices.lookedAt()}, and you're told when one drops.")
        VSpace(14)
        ImportChoice("Amazon wish list", "Paste its link (the list has to be Public or Shared)") { amazon = true }
        // Bookswagon's and Atlantic Books' wishlists are Indian shops'.
        if (io.github.prithirajn.readync.data.Regions.current.code == "IN") for (s in ListImport.wishShops) ImportChoice("${s.name} wishlist", "Sign in to ${s.name} in here and open your wishlist") { shop = s }
        ImportChoice("CSV file", "Columns Title, Author, ISBN, and Link or Target price if you have them. A Goodreads or StoryGraph export works as it is (its to-read books).") {
            said = null
            pick.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream"))
        }
        said?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
    }
    if (amazon) WishListSheet(vm) { amazon = false; onClose() }
    shop?.let { s -> ShopWishlistPage(vm, s, onClose = { shop = null }) { shop = null; onClose() } }
}

@Composable
private fun ImportChoice(title: String, line: String, onClick: () -> Unit) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().clip(CpShapes.control).bouncyClickable(CpShapes.control, pressedScale = 0.99f, onClickLabel = "Import from $title", onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = CpType.bodyStrong, color = c.text)
            Quiet(line)
        }
    }
    RowDivider()
}

/**
 * A shop's site in here, where you sign in yourself and open your wishlist; Import reads the book
 * pages the open page links to and tracks each. Its sign-in stays in the app's web pages, not read.
 */
/** Lets the shop pages be inspected from a computer while open (testing only; off in releases to him). */
private const val SHOP_PAGE_INSPECT = false

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ShopWishlistPage(vm: AppViewModel, shop: ListImport.WishShop, onClose: () -> Unit, onDone: () -> Unit) {
    val c = Cp.colors
    var loading by remember { mutableStateOf(true) }
    var said by remember { mutableStateOf<String?>(null) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var found by remember { mutableStateOf<List<ListImport.Row>?>(null) }
    var skip by remember { mutableStateOf(setOf<Int>()) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (SHOP_PAGE_INSPECT) runCatching { WebView.setWebContentsDebuggingEnabled(false) } } }
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconCircleButton(R.drawable.lucide_x, "Close", onClose)
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text("${shop.name} wishlist", style = CpType.bodyStrong, color = c.text)
                    Quiet(shop.help, maxLines = 3)
                }
                if (loading) { CircularProgressIndicator(Modifier.size(16.dp), color = c.faint, strokeWidth = 2.dp); HSpace(8) }
                // Import at the top, not under the page: at the bottom it went under the OnePlus's
                // navigation bar and couldn't be tapped (3 Dec).
                PillButton("Import", {
                    said = null
                    web?.evaluateJavascript(ListImport.PAGE_LINKS_JS) { result ->
                        // The page's answer comes back as a JSON string holding the JSON list.
                        val json = runCatching { org.json.JSONTokener(result).nextValue() as? String }.getOrNull().orEmpty()
                        val rows = ListImport.fromPage(shop.id, json)
                        if (rows.isEmpty()) said = "No books on this page yet: open your wishlist (signed in), then tap Import."
                        else found = rows
                    }
                }, outlined = false)
                HSpace(4)
            }
            said?.let { Text(it, style = CpType.small, color = c.errorText, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) }
            RowDivider()
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // As the phone's browser shows the shop: its own page width, and without the
                        // app-WebView marks in the browser name, which some shops' menus and sign-ins treat differently.
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.userAgentString = settings.userAgentString.replace("; wv)", ")").replace(Regex("""Version/\d+\.\d+ """), "")
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        // For testing the shop pages from a computer (Chrome's chrome://inspect), only while this page is open.
                        if (io.github.prithirajn.readync.BuildConfig.DEBUG || SHOP_PAGE_INSPECT) WebView.setWebContentsDebuggingEnabled(true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) { loading = true }
                            override fun onPageFinished(view: WebView?, url: String?) { loading = false }
                        }
                        // Loaded once it has its size: a page started while the view is still 0 high
                        // reads its screen as 0 high for good (CSS vh = 0), and the shop's menu, with
                        // Sign In in it, opened 0 high (seen on the vivo, 3 Dec).
                        Webs.loadWhenSized(this, shop.start)
                        web = this
                    }
                },
            )
        }
    }
    // What the page linked to, all ticked: a shop's page can show other books too (bestsellers,
    // "you may also like"), so they're shown to untick before anything's tracked.
    found?.let { rows ->
        PlainSheet("${rows.size} book${if (rows.size == 1) "" else "s"} on the page", { found = null }) {
            Quiet("Untick any that aren't on your wishlist (the page can show other books too).")
            VSpace(8)
            // A long list: all of them off (or on) at once, to tick just a few.
            PillButton(if (skip.size == rows.size) "Tick all" else "Untick all", {
                skip = if (skip.size == rows.size) emptySet() else rows.indices.toSet()
            })
            VSpace(6)
            for ((i, r) in rows.withIndex()) {
                Row(
                    Modifier.fillMaxWidth().clip(CpShapes.control).bouncyClickable(CpShapes.control, pressedScale = 0.99f) { skip = if (i in skip) skip - i else skip + i }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = i !in skip, onCheckedChange = { on -> skip = if (on) skip - i else skip + i })
                    HSpace(6)
                    Text(r.title ?: r.isbn ?: r.link.orEmpty().substringAfterLast('/'), style = CpType.body, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            VSpace(14)
            val keep = rows.filterIndexed { i, _ -> i !in skip }
            BigButton("Track ${keep.size}", {
                vm.importList(keep, "${shop.name} wishlist") { m, ok -> found = null; if (ok) { vm.notify(m); onDone() } else said = m }
            }, enabled = keep.isNotEmpty())
        }
    }
}
