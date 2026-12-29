package io.github.prithirajn.readync.ui

import androidx.compose.foundation.layout.height
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.sync.Health
import io.github.prithirajn.readync.sync.AppUpdater
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.prithirajn.readync.trackers.DeviceLink
import io.github.prithirajn.readync.trackers.HighlightSupport
import io.github.prithirajn.readync.trackers.PrivacySupport
import io.github.prithirajn.readync.trackers.SignInKind
import io.github.prithirajn.readync.trackers.Tracker
import io.github.prithirajn.readync.trackers.Trackers
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * An extra KOSync server (KOReader's, or self-hosted). KOSync can't list books, so it's asked
 * about the books already here, and newer progress on it reaches the trackers.
 */
@Composable
internal fun KindleCard(vm: AppViewModel, state: Snapshot, onLink: () -> Unit, onRemove: () -> Unit) {
    val c = Cp.colors
    val k = state.kindle
    CpCard {
        if (k == null) {
            Column(Modifier.padding(16.dp)) {
                Quiet("Read on Kindle or the Kindle app? Link your Amazon account to sync Whispersync reading progress and pull your highlights & notes directly into your library.")
                VSpace(12)
                PillButton("Link Amazon Kindle", onLink)
            }
        } else {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("Kindle", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text(k.name ?: "Amazon Kindle", style = CpType.bodyStrong, color = c.text)
                        Quiet(k.domain, maxLines = 1)
                        val err = state.kindleError
                        if (err != null) {
                            AnimatedQuiet(err, color = c.errorText, maxLines = 2)
                        } else {
                            val since = state.kindleOkAt.takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Not checked yet"
                            AnimatedQuiet(since, color = c.faint, maxLines = 1)
                        }
                    }
                    Health.kindle(state)?.let { h -> HealthLight(h) { vm.checkKindle() } }
                    if (state.kindleError != null) {
                        PillButton("Sign in", onLink)
                        HSpace(6)
                    }
                    PillButton("Disconnect", onRemove, danger = true)
                }
                VSpace(10)
                RowDivider()
                VSpace(10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sync highlights & notes", style = CpType.body, color = c.text)
                        Quiet("Pull your Kindle highlights into each book", color = c.faint)
                    }
                    CpToggle(k.syncHighlights, { vm.setKindleHighlights(it) }, "Sync highlights")
                }
                KindleSentRow(vm, state)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KindleSignInSheet(vm: AppViewModel, onClose: () -> Unit) {
    var domain by remember { mutableStateOf(stateDomainOrDefault(vm)) }
    var inWeb by remember { mutableStateOf(false) }
    val c = Cp.colors
    if (inWeb) {
        KindleWebDialog(domain, onDone = { cookies, ua ->
            inWeb = false
            vm.saveKindleAccount(domain, cookies, ua) { onClose() }
        }, onClose = { inWeb = false })
        return
    }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
        ) {
            Text("Link Amazon Kindle", style = CpType.section, color = c.text)
            VSpace(8)
            Quiet("Sign in to your Amazon account in a secure browser. Your session is encrypted with the phone's Keystore to sync your Whispersync progress, highlights and notes.")
            VSpace(14)
            Text("Your Amazon Store", style = CpType.label, color = c.textMid)
            VSpace(6)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (item in io.github.prithirajn.readync.source.KindleClient.REGIONAL_DOMAINS) {
                    val d = item.first
                    val label = item.second
                    val on = domain == d
                    Box(Modifier.bouncyClickable(CpShapes.pill, pressedScale = 0.92f) { domain = d }) {
                        Chip(label, color = if (on) c.accentText else c.quiet, background = if (on) c.accentTint else c.divider)
                    }
                }
            }
            VSpace(20)
            BigButton("Sign in to Amazon", { inWeb = true })
        }
    }
}

internal fun stateDomainOrDefault(vm: AppViewModel): String =
    // Your country's Kindle site (read.amazon.co.uk, read.amazon.com…), as chosen under Deals' country.
    vm.state.value.kindle?.domain ?: io.github.prithirajn.readync.data.Regions.of(vm.state.value).kindleHost

@Composable
internal fun KindleWebDialog(domain: String, onDone: (String, String) -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    val url = "https://$domain/notebook"
    var detectedCookies by remember { mutableStateOf<String?>(null) }
    var detectedUa by remember { mutableStateOf<String?>(null) }
    Dialog(
        onDismissRequest = onClose,
        properties = FullScreen,
    ) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to Amazon", style = CpType.bodyStrong, color = c.text)
                    Quiet(if (detectedCookies != null) "Session detected! Tap Done to finish." else "Complete sign-in until your Kindle Notebook loads.")
                }
                HSpace(8)
                if (detectedCookies != null) {
                    PillButton("Done", { onDone(detectedCookies!!, detectedUa ?: "") })
                } else {
                    PillButton("Close", onClose)
                }
            }
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    Webs.make(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        val ua = settings.userAgentString
                        detectedUa = ua
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, currentUrl: String?) {
                                cm.flush()
                                val u = (currentUrl ?: "").lowercase()
                                val onKindle = u.startsWith("https://${domain.lowercase()}") &&
                                    !u.contains("/ap/signin") && !u.contains("/ap/mfa") && !u.contains("/ap/cvf")
                                val rootDomain = domain.removePrefix("read.")
                                val c1 = cm.getCookie("https://$domain") ?: ""
                                val c2 = cm.getCookie("https://www.$rootDomain") ?: ""
                                val c3 = currentUrl?.let { cm.getCookie(it) } ?: ""
                                val merged = io.github.prithirajn.readync.net.CookieJar.parse("$c2; $c1; $c3").header()
                                val hasAuth = merged.contains("at-main") || merged.contains("at-acb") ||
                                    merged.contains("sess-at-") || merged.contains("x-main") ||
                                    merged.contains("x-acb") || merged.contains("session-token")
                                if (onKindle && merged.contains("session-id") && hasAuth) {
                                    detectedCookies = merged
                                }
                            }
                        }
                        loadUrl(url)
                    }
                },
            )
        }
    }
}

/**
 * Libby: loans brought in from a linked account, and Libby's own Reading Journey exports opened
 * from a file (position, highlights, borrow dates), which work with or without a link.
 */
@Composable
internal fun LibbyCard(vm: AppViewModel, state: Snapshot, onLink: () -> Unit, onRemove: () -> Unit) {
    val c = Cp.colors
    val l = state.libby
    var importing by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            importing = true
            importError = null
            vm.importLibbyJourney(uris) { err -> importing = false; importError = err }
        }
    }
    CpCard {
        if (l == null) {
            Column(Modifier.padding(16.dp)) {
                Quiet("Borrow ebooks or audiobooks on Libby? Link your account to bring in your loans and their borrow dates.")
                VSpace(12)
                PillButton("Link Libby", onLink)
            }
        } else {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("Libby", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text(l.name ?: "Libby", style = CpType.bodyStrong, color = c.text)
                        val err = state.libbyError
                        if (err != null) {
                            AnimatedQuiet(err, color = c.errorText, maxLines = 2)
                        } else {
                            val since = state.libbyOkAt.takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Not checked yet"
                            AnimatedQuiet(since, color = c.faint, maxLines = 1)
                        }
                    }
                    Health.libby(state)?.let { h -> HealthLight(h) { vm.checkLibby() } }
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.libbyError != null) PillButton("Link again", onLink)
                    // This year's loans as a borrower's card, with what borrowing saved you.
                    if (state.books.values.any { CardStats.isLibby(it) }) PillButton("Library card", { CardShare.show(ShareCards.Kind.LIBRARY) })
                    PillButton("Disconnect", onRemove, danger = true)
                }
                VSpace(10)
                RowDivider()
                VSpace(10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sync highlights & notes", style = CpType.body, color = c.text)
                        Quiet("When Libby hands them over with a loan", color = c.faint)
                    }
                    CpToggle(l.syncHighlights, { vm.setLibbyHighlights(it) }, "Sync highlights")
                }
                VSpace(10)
                RowDivider()
                VSpace(10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Include borrowed history", style = CpType.body, color = c.text)
                        Quiet("Also bring in past loans you've tagged Borrowed", color = c.faint)
                    }
                    CpToggle(l.syncBorrowedTag, { vm.setLibbyBorrowedTag(it) }, "Include borrowed history")
                }
            }
        }
    }
    VSpace(16)
    SectionTitle("Reading Journey")
    VSpace(8)
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Quiet("For a book's position and highlights: in Libby open the book's Reading Journey, tap Actions → Export Reading Journey → Data, and save the file. Open one or several here; position only moves forward.")
            VSpace(12)
            BigButton(
                if (importing) "Reading…" else "Open Journey files",
                { pick.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                filled = false,
                busy = importing,
                enabled = !importing,
            )
            importError?.let { VSpace(8); Quiet(it, color = c.errorText) }
        }
    }
}

/**
 * Links Libby through libbyapp.com, where Libby's own sign-in runs: a library card, or Libby's
 * "Copy from another device" with the code your phone's Libby app gives. A token can be pasted
 * instead. Libby on the phone is left as it is.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibbySignInSheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Cp.colors
    var inWeb by remember { mutableStateOf(false) }
    var showToken by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    var linking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    if (inWeb) {
        LibbyWebDialog(
            onDone = { identity, chip ->
                inWeb = false
                linking = true
                vm.connectLibbyWithInput(identity, chip) { err ->
                    linking = false
                    if (err == null) onClose() else error = err
                }
            },
            onClose = { inWeb = false },
        )
        return
    }

    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
        ) {
            Text("Link Libby", style = CpType.section, color = c.text)
            VSpace(12)
            CpCard {
                Column(Modifier.padding(16.dp)) {
                    Text("1  Tap Sign in on libbyapp.com below", style = CpType.body, color = c.text)
                    VSpace(6)
                    Text("2  Add your library card there, or choose Copy From Another Device and follow Libby's steps with the Libby app on your phone", style = CpType.body, color = c.text)
                    VSpace(6)
                    Text("3  When your card shows, tap Done at the top", style = CpType.body, color = c.text)
                }
            }
            VSpace(16)
            BigButton(if (linking) "Linking…" else "Sign in on libbyapp.com", { inWeb = true }, busy = linking, enabled = !linking)
            error?.let {
                VSpace(8)
                Quiet(it, color = c.errorText)
            }
            VSpace(12)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                PillButton(if (showToken) "Hide token" else "Have a token? Paste it", { showToken = !showToken })
            }
            if (showToken) {
                VSpace(12)
                CpTextField(token, { token = it; error = null }, "Libby identity token", placeholder = "eyJ…", mono = true)
                VSpace(10)
                BigButton(
                    if (linking) "Linking…" else "Link",
                    {
                        linking = true
                        error = null
                        vm.connectLibbyWithInput(token.trim()) { err ->
                            linking = false
                            if (err == null) onClose() else error = err
                        }
                    },
                    busy = linking,
                    enabled = token.trim().length > 20 && !linking,
                )
            }
        }
    }
}

/** libbyapp.com in a web view: once you're signed in there, its own saved sign-in links Libby here. */
@Composable
internal fun LibbyWebDialog(onDone: (String, String?) -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    var detectedIdentity by remember { mutableStateOf<String?>(null) }
    var detectedChip by remember { mutableStateOf<String?>(null) }
    var hasCards by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(1500)
            wv.evaluateJavascript(
                "(function(){try{var id=localStorage.getItem('dewey:sentry.identity');var ch=localStorage.getItem('dewey:sentry.chip');var cards=localStorage.getItem('dewey:patron:card:all');return JSON.stringify({id:id?JSON.parse(id):null,chip:ch?JSON.parse(ch):null,cards:cards?JSON.parse(cards):null});}catch(e){return '';}})()"
            ) { raw ->
                if (!raw.isNullOrBlank() && raw != "null" && raw != "\"\"") {
                    runCatching {
                        val unquoted = org.json.JSONTokener(raw).nextValue()?.toString() ?: ""
                        if (unquoted.startsWith("{")) {
                            val obj = org.json.JSONObject(unquoted)
                            val id = obj.optString("id").takeIf { it.startsWith("eyJ") }
                            val ch = obj.optString("chip").takeIf { it.isNotBlank() && it != "null" }
                            val cardsArr = obj.optJSONObject("cards")?.optJSONArray("all")
                            if (id != null) {
                                detectedIdentity = id
                                detectedChip = ch
                                if (cardsArr != null && cardsArr.length() > 0) hasCards = true
                            }
                        }
                    }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = FullScreen,
    ) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to Libby", style = CpType.bodyStrong, color = c.text)
                    Quiet(
                        when {
                            hasCards -> "Library card found. Tap Done."
                            detectedIdentity != null -> "Add your library card in Libby, then tap Done."
                            loaded -> "Add your card, or Copy From Another Device."
                            else -> "Loading libbyapp.com…"
                        }
                    )
                }
                HSpace(8)
                detectedIdentity?.let { id ->
                    PillButton("Done", { onDone(id, detectedChip) })
                    HSpace(6)
                }
                PillButton("Close", onClose)
            }
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        // Full size from the start: Libby lays its screens out from the first size it sees.
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        @Suppress("DEPRECATION")
                        settings.databaseEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) { loaded = true }
                        }
                        webViewRef = this
                        // Libby's own start: add a library card, or copy from another device.
                        loadUrl("https://libbyapp.com/interview/welcome")
                    }
                },
            )
        }
    }
}

/** Everand: your Saved titles and reading history, with progress, merged into the books you already have. */
@Composable
internal fun EverandCard(vm: AppViewModel, state: Snapshot, onLink: () -> Unit, onRemove: () -> Unit) {
    val c = Cp.colors
    val e = state.everand
    CpCard {
        if (e == null) {
            Column(Modifier.padding(16.dp)) {
                Quiet("Read or listen on Everand? Link it and the titles in your Saved list and reading history come in with how far you are, and finished ones as finished, with your highlights and notes. A title you also have elsewhere stays one book, at whichever place is further along, and your trackers get it.")
                VSpace(12)
                PillButton("Link Everand", onLink)
            }
        } else {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("Everand", 40.dp, muted = !e.enabled)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text("Everand", style = CpType.bodyStrong, color = c.text)
                        val err = state.everandError
                        if (err != null) AnimatedQuiet(err, color = c.errorText, maxLines = 2)
                        else AnimatedQuiet(state.everandOkAt.takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Not checked yet", color = c.faint, maxLines = 1)
                    }
                    Health.everand(state)?.let { st -> HealthLight(st) { vm.checkEverand() } }
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.everandError != null) PillButton("Sign in again", onLink)
                    PillButton("Disconnect", onRemove, danger = true)
                }
                VSpace(10)
                RowDivider()
                VSpace(10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sync from Everand", style = CpType.body, color = c.text)
                        Quiet("Read your titles and progress on each sync", color = c.faint)
                    }
                    CpToggle(e.enabled, { vm.setEverandEnabled(it) }, "Sync from Everand")
                }
                VSpace(10)
                RowDivider()
                VSpace(10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sync highlights & notes", style = CpType.body, color = c.text)
                        Quiet("From Everand's reader, for ebooks and comics", color = c.faint)
                    }
                    CpToggle(e.syncHighlights, { vm.setEverandHighlights(it) }, "Sync highlights")
                }
            }
        }
    }
}

/**
 * everand.com in a web view: you sign in there (email, Google or Facebook, as on Everand), and the
 * sign-in the website keeps is used for reading your titles. Done appears once your Saved list answers.
 */
@Composable
internal fun EverandWebDialog(vm: AppViewModel, onClose: () -> Unit) {
    val c = Cp.colors
    var loaded by remember { mutableStateOf(false) }
    var linking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var signedIn by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        while (!signedIn) {
            kotlinx.coroutines.delay(2000)
            // Signed in once the Saved list answers from the page itself (a signed-out one answers 401).
            wv.evaluateJavascript(
                "(function(){try{var x=new XMLHttpRequest();x.open('GET','/saved/items/mixed/1',false);x.setRequestHeader('Accept','application/json');x.setRequestHeader('X-Requested-With','XMLHttpRequest');x.send();return x.status;}catch(e){return 0;}})()"
            ) { raw -> if (raw?.trim() == "200" && wv.url?.contains("everand.com") == true) signedIn = true }
        }
    }

    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to Everand", style = CpType.bodyStrong, color = c.text)
                    Quiet(
                        when {
                            error != null -> error!!
                            linking -> "Linking…"
                            signedIn -> "Signed in. Tap Done."
                            loaded -> "Sign in the way you do on Everand. Your password isn't seen or kept here."
                            else -> "Loading everand.com…"
                        },
                        color = if (error != null) c.errorText else c.quiet,
                    )
                }
                HSpace(8)
                if (signedIn && !linking) {
                    PillButton("Done", {
                        val cookies = CookieManager.getInstance().getCookie(io.github.prithirajn.readync.source.EverandClient.BASE)
                        if (cookies.isNullOrBlank()) { error = "Couldn't read the sign-in. Try signing in again."; return@PillButton }
                        linking = true
                        error = null
                        vm.connectEverand(cookies) { err -> linking = false; if (err == null) onClose() else error = err }
                    })
                    HSpace(6)
                }
                PillButton("Close", onClose)
            }
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) { loaded = true }
                        }
                        webViewRef = this
                        loadUrl(io.github.prithirajn.readync.source.EverandClient.SIGN_IN_URL)
                    }
                },
            )
        }
    }
}

/** hoopla: your borrows, how far in you are, and your highlights, merged into the books you already have. */
@Composable
internal fun HooplaCard(vm: AppViewModel, state: Snapshot, onLink: () -> Unit, onRemove: () -> Unit) {
    val c = Cp.colors
    val h = state.hoopla
    CpCard {
        if (h == null) {
            Column(Modifier.padding(16.dp)) {
                Quiet("Borrow ebooks, audiobooks or comics on hoopla? Link it and what you're reading comes in, with your highlights and notes. A title you also have elsewhere stays one book, at whichever place is further along, and your trackers get it.")
                VSpace(12)
                PillButton("Link hoopla", onLink)
            }
        } else {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("hoopla", 40.dp, muted = !h.enabled)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text("hoopla", style = CpType.bodyStrong, color = c.text)
                        val err = state.hooplaError
                        if (err != null) AnimatedQuiet(err, color = c.errorText, maxLines = 2)
                        else AnimatedQuiet(state.hooplaOkAt.takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Not checked yet", color = c.faint, maxLines = 1)
                    }
                    Health.hoopla(state)?.let { st -> HealthLight(st) { vm.checkHoopla() } }
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.hooplaError != null) PillButton("Sign in again", onLink)
                    PillButton("Disconnect", onRemove, danger = true)
                }
                VSpace(10)
                RowDivider()
                VSpace(10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sync from hoopla", style = CpType.body, color = c.text)
                        Quiet("Read your borrows and progress on each sync", color = c.faint)
                    }
                    CpToggle(h.enabled, { vm.setHooplaEnabled(it) }, "Sync from hoopla")
                }
                VSpace(10)
                RowDivider()
                VSpace(10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sync highlights & notes", style = CpType.body, color = c.text)
                        Quiet("From hoopla's reader, for ebooks and comics", color = c.faint)
                    }
                    CpToggle(h.syncHighlights, { vm.setHooplaHighlights(it) }, "Sync highlights")
                }
            }
        }
    }
}

/**
 * Links hoopla through hoopladigital.com: you sign in there (with your library card or hoopla
 * email), and the sign-in the website gets is kept for reading your borrows. A token can be
 * pasted instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HooplaSignInSheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Cp.colors
    var inWeb by remember { mutableStateOf(false) }
    var showToken by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    var linking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun link(t: String) {
        linking = true
        error = null
        vm.connectHoopla(t) { err -> linking = false; if (err == null) onClose() else error = err }
    }
    if (inWeb) {
        HooplaWebDialog(onDone = { t -> inWeb = false; link(t) }, onClose = { inWeb = false })
    }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
        ) {
            Text("Link hoopla", style = CpType.section, color = c.text)
            VSpace(12)
            CpCard {
                Column(Modifier.padding(16.dp)) {
                    Text("1  Tap Sign in on hoopladigital.com below", style = CpType.body, color = c.text)
                    VSpace(6)
                    Text("2  Sign in the way you do in hoopla: your library card, or your hoopla email", style = CpType.body, color = c.text)
                    VSpace(6)
                    Text("3  When it says you're signed in, tap Done at the top", style = CpType.body, color = c.text)
                }
            }
            VSpace(8)
            Quiet("Your password is typed into hoopla's own page and isn't seen or kept here.", color = c.faint)
            VSpace(16)
            BigButton(if (linking) "Linking…" else "Sign in on hoopladigital.com", { inWeb = true }, busy = linking, enabled = !linking)
            error?.let {
                VSpace(8)
                Quiet(it, color = c.errorText)
            }
            VSpace(12)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                PillButton(if (showToken) "Hide token" else "Have a token? Paste it", { showToken = !showToken })
            }
            if (showToken) {
                VSpace(12)
                CpTextField(token, { token = it; error = null }, "hoopla token", placeholder = "Bearer …", mono = true)
                VSpace(10)
                BigButton(
                    if (linking) "Linking…" else "Link",
                    { link(token.trim()) },
                    busy = linking,
                    enabled = io.github.prithirajn.readync.source.HooplaClient.tokenFrom(token) != null && !linking,
                )
            }
        }
    }
}

/**
 * hoopladigital.com in a web view. Once you're signed in, the website sends its sign-in with each
 * request to hoopla's gateway; that's caught here (and looked for in the site's saved sign-in).
 */
@Composable
internal fun HooplaWebDialog(onDone: (String) -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    var found by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var wentToHistory by remember { mutableStateOf(false) }

    LaunchedEffect(webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        while (found == null) {
            kotlinx.coroutines.delay(1500)
            // The website keeps your sign-in in its "token" cookie once you've signed in.
            val t = io.github.prithirajn.readync.source.HooplaClient.tokenFromCookies(CookieManager.getInstance().getCookie("https://www.hoopladigital.com"))
            if (t != null) found = t
        }
    }

    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to hoopla", style = CpType.bodyStrong, color = c.text)
                    Quiet(
                        when {
                            found != null -> "Signed in. Tap Done."
                            loaded -> "Sign in with your library card or hoopla email."
                            else -> "Loading hoopladigital.com…"
                        }
                    )
                }
                HSpace(8)
                found?.let { t ->
                    PillButton("Done", { onDone(t) })
                    HSpace(6)
                }
                PillButton("Close", onClose)
            }
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView?, request: android.webkit.WebResourceRequest?): android.webkit.WebResourceResponse? {
                                val r = request ?: return null
                                if (r.url?.host?.endsWith("hoopladigital.com") == true) {
                                    val auth = r.requestHeaders?.entries?.firstOrNull { it.key.equals("Authorization", ignoreCase = true) }?.value
                                    io.github.prithirajn.readync.source.HooplaClient.tokenFrom(auth ?: "")?.let { t ->
                                        if (auth?.startsWith("Bearer", ignoreCase = true) == true) view?.post { if (found == null) found = t }
                                    }
                                }
                                return null
                            }
                            override fun onPageFinished(view: WebView?, url: String?) {
                                loaded = true
                                // Signed in and away from the sign-in page: open your history, which asks the gateway with the sign-in.
                                if (found == null && !wentToHistory && url != null && !url.contains("/login") && url.contains("hoopladigital.com")) {
                                    wentToHistory = true
                                    view?.loadUrl(io.github.prithirajn.readync.source.HooplaClient.HISTORY_URL)
                                }
                            }
                        }
                        webViewRef = this
                        loadUrl(io.github.prithirajn.readync.source.HooplaClient.SIGN_IN_URL)
                    }
                },
            )
        }
    }
}

/** Audible: what you're listening to, merged into the books you already have. */
@Composable
internal fun AudibleCard(vm: AppViewModel, state: Snapshot, onLink: () -> Unit, onRemove: () -> Unit) {
    val c = Cp.colors
    val a = state.audible
    CpCard {
        if (a == null) {
            Column(Modifier.padding(16.dp)) {
                Quiet("Listen on Audible? Link it and what you're listening to now comes in. A title you also have as an ebook stays one book, at whichever place is further along, and your trackers get it.")
                VSpace(12)
                PillButton("Link Audible", onLink)
            }
        } else {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("Audible", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text(a.name?.let { "$it \u00B7 Audible" } ?: "Audible", style = CpType.bodyStrong, color = c.text)
                        Quiet("Store: ${a.store}", maxLines = 1)
                        val err = state.audibleError
                        if (err != null) AnimatedQuiet(err, color = c.errorText, maxLines = 2)
                        else AnimatedQuiet(state.audibleOkAt.takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Not checked yet", color = c.faint, maxLines = 1)
                    }
                    Health.audible(state)?.let { h -> HealthLight(h) { vm.checkAudible() } }
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.audibleError != null) PillButton("Sign in again", onLink)
                    PillButton("Disconnect", onRemove, danger = true)
                }
                VSpace(10)
                Quiet("Brings in titles you're part-way through; one you finish is marked Finished. Your reader's own position isn't changed.", color = c.faint)
                VSpace(10)
                val history = state.extras[io.github.prithirajn.readync.sync.AUDIBLE_HISTORY] == "1"
                SettingRow("Bring in what you've finished") {
                    CpToggle(history, { vm.setAudibleHistory(it) }, "Bring in what you've finished")
                }
                Quiet("Every title you've finished on Audible, as past reading with its finish date: kept here and sent to no tracker until you turn one on. One you're re-reading isn't marked finished by it.", color = c.faint)
            }
        }
    }
}

/** Pick your Audible store, then sign in on Amazon's page for it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudibleSignInSheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Cp.colors
    var signIn by remember { mutableStateOf<io.github.prithirajn.readync.source.AudibleClient.Companion.SignIn?>(null) }
    var linking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    signIn?.let { si ->
        AudibleWebDialog(
            si,
            onCode = { code ->
                signIn = null
                linking = true
                vm.finishAudibleSignIn(si, code) { e -> linking = false; if (e == null) onClose() else error = e }
            },
            onClose = { signIn = null },
        )
        return
    }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
        ) {
            Text("Link Audible", style = CpType.section, color = c.text)
            VSpace(6)
            Quiet("Pick your Audible store, then sign in on Amazon's page. ${io.github.prithirajn.readync.Edition.name} is added to your Audible devices (as \u201CAudible for iPhone\u201D); your password isn't seen or kept.")
            VSpace(12)
            if (linking) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = c.faint, strokeWidth = 2.dp)
                    HSpace(10)
                    Quiet("Linking\u2026")
                }
            } else {
                CpCard {
                    io.github.prithirajn.readync.source.AudibleClient.STORES.forEachIndexed { i, st ->
                        if (i > 0) RowDivider()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .bouncyClickable(RectangleShape, pressedScale = 0.99f, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = st.name) {
                                    error = null
                                    signIn = vm.startAudibleSignIn(st)
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(st.name, style = CpType.body, color = c.text, modifier = Modifier.weight(1f))
                            Quiet("audible.${st.domain}", color = c.faint)
                        }
                    }
                }
            }
            error?.let { VSpace(10); Quiet(it, color = c.errorText) }
        }
    }
}

/** Amazon's sign-in page in a web view; the code it lands on is caught and the page closes. */
@Composable
internal fun AudibleWebDialog(
    signIn: io.github.prithirajn.readync.source.AudibleClient.Companion.SignIn,
    onCode: (String) -> Unit,
    onClose: () -> Unit,
) {
    val c = Cp.colors
    var done by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to Audible ${signIn.store.name}", style = CpType.bodyStrong, color = c.text)
                    Quiet("On Amazon's own page")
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
                        fun check(url: String?): Boolean {
                            val code = url?.let { io.github.prithirajn.readync.source.AudibleClient.codeFrom(it) } ?: return false
                            if (!done) { done = true; onCode(code) }
                            return true
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean =
                                check(request?.url?.toString())
                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                if (check(url)) view?.stopLoading()
                            }
                        }
                        loadUrl(signIn.url)
                    }
                },
            )
        }
    }
}
