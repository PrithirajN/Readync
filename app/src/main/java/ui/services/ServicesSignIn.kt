package io.github.prithirajn.readync.ui

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PasswordSheet(vm: AppViewModel, t: Tracker, onClose: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val c = Cp.colors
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
            Text("Link ${t.name}", style = CpType.section, color = c.text)
            Quiet("Your password is used once to sign in. Only the session token is kept, encrypted.")
            VSpace(16)
            CpTextField(email, { email = it }, "Email", keyboard = KeyboardType.Email)
            VSpace(12)
            CpTextField(password, { password = it }, "Password", password = true)
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            BigButton(
                "Link ${t.name}",
                onClick = {
                    busy = true; error = null
                    vm.linkTracker(t, { t.signInWithPassword(email.trim(), password) }) { e ->
                        busy = false
                        if (e == null) onClose() else error = e
                    }
                },
                busy = busy,
                enabled = email.isNotBlank() && password.isNotEmpty(),
            )
            VSpace(12)
            if (t is io.github.prithirajn.readync.trackers.GoogleViaWeb) {
                // Google accounts (no password): the site's own Google sign-in in your browser (GoogleWebSignIn).
                val context = LocalContext.current
                Quiet("Signed up with Google? Sign in with Google instead: your browser opens ${t.name}'s own Google sign-in, then come back here.")
                VSpace(8)
                PillButton(if (busy) "Waiting for the browser…" else "Sign in with Google", {
                    if (!busy) {
                        busy = true; error = null
                        vm.linkTracker(t, {
                            val r = io.github.prithirajn.readync.trackers.GoogleWebSignIn.run(context.applicationContext, t, t)
                            t.signInWithRefreshToken(r.refreshToken, r.email)
                        }) { e ->
                            busy = false
                            if (e == null) onClose() else error = e
                        }
                    }
                })
                VSpace(8)
                Quiet("Signed up with Apple? Set a password for your email in ${t.name} first.")
            } else Quiet("Signed up with Google or Apple? Set a password for your email in ${t.name} first.")
        }
    }
}

/**
 * A service with no password (Understory, 19 Dec): your email, then the code it emails you. The code
 * is asked for off the main thread; the session it gives is linked like any other.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EmailCodeSheet(vm: AppViewModel, t: Tracker, onClose: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    // The address the last code went to; the code field stays up while this is set.
    var sentTo by remember { mutableStateOf<String?>(null) }
    // After a code is sent the email is locked until it's tapped.
    var emailLocked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var codeAsks by remember { mutableStateOf(0) }
    val codeFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val c = Cp.colors
    val sent = sentTo != null
    val sendCode: () -> Unit = {
        val to = email.trim()
        busy = true; error = null
        scope.launch {
            val e = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { t.requestSignInCode(to) }.exceptionOrNull()
            }
            busy = false
            if (e == null) { sentTo = to; code = ""; emailLocked = true; codeAsks++ }
            else error = e.message ?: "${t.name} didn't send a code"
        }
    }
    // Each time a code goes out, put the cursor in the code field.
    androidx.compose.runtime.LaunchedEffect(codeAsks) {
        if (codeAsks > 0) { kotlinx.coroutines.delay(150); runCatching { codeFocus.requestFocus() } }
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
            Text("Link ${t.name}", style = CpType.section, color = c.text)
            Quiet(if (!sent) "${t.name} has no password: it emails you a login code. Only the session it gives is kept, encrypted."
                else "${t.name} sent a code to $sentTo. It can take a minute; check spam too.")
            VSpace(16)
            CpTextField(
                email, { email = it; error = null }, "Email", keyboard = KeyboardType.Email,
                readOnly = emailLocked,
                fieldModifier = Modifier.onFocusChanged { if (it.isFocused && emailLocked) emailLocked = false },
            )
            if (sent) {
                VSpace(12)
                CpTextField(code, { code = it.trim(); error = null }, "Code from the email", keyboard = KeyboardType.Number,
                    fieldModifier = Modifier.focusRequester(codeFocus))
            }
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            if (!sent) {
                BigButton("Send code", onClick = sendCode, busy = busy, enabled = email.contains('@'))
            } else {
                val to = sentTo ?: ""
                BigButton(
                    "Link ${t.name}",
                    onClick = {
                        busy = true; error = null
                        vm.linkTracker(t, { t.signInWithCode(to, code.trim()) }) { e ->
                            busy = false
                            if (e == null) onClose() else error = e
                        }
                    },
                    busy = busy,
                    enabled = code.isNotBlank(),
                )
                VSpace(8)
                val changed = email.trim() != to
                PillButton(if (changed) "Send a code to the new email" else "Send a new code", { if (email.contains('@') && !busy) sendCode() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TokenSheet(vm: AppViewModel, t: Tracker, onClose: () -> Unit) {
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val c = Cp.colors
    val context = LocalContext.current
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Link ${t.name}", style = CpType.section, color = c.text)
            Quiet(t.tokenHelp)
            VSpace(12)
            t.tokenUrl?.let { url ->
                BigButton("Open ${url.removePrefix("https://").removePrefix("www.")}", {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }, filled = false)
            }
            VSpace(12)
            CpTextField(token, { token = it }, t.tokenLabel, t.tokenPlaceholder, mono = true)
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            BigButton(
                "Link ${t.name}",
                onClick = {
                    busy = true; error = null
                    vm.linkTracker(t, { t.signInWithToken(token) }) { e ->
                        busy = false
                        if (e == null) onClose() else error = e
                    }
                },
                busy = busy,
                enabled = token.isNotBlank(),
            )
            VSpace(12)
            Quiet(t.tokenNote)
        }
    }
}

/** Pairing: show the code, open the tracker's app to approve it, wait for the approval. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PairSheet(vm: AppViewModel, t: Tracker, onClose: () -> Unit) {
    var link by remember { mutableStateOf<DeviceLink?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val c = Cp.colors
    val context = LocalContext.current
    LaunchedEffect(attempt) {
        link = null; error = null
        vm.startDeviceLink(t, onCode = { link = it }) { e -> if (e == null) onClose() else error = e }
    }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = { vm.cancelDeviceLink(); onClose() },
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Link ${t.name}", style = CpType.section, color = c.text)
            Quiet(t.pairingHelp.ifEmpty { "Approve this code in ${t.name}." } + " This sheet closes by itself once you do.")
            VSpace(20)
            val l = link
            when {
                error != null -> {
                    Text(error ?: "", style = CpType.body, color = c.errorText)
                    VSpace(16)
                    BigButton("Get a new code", { attempt++ })
                }
                l == null -> Centered { CircularProgressIndicator(Modifier.size(24.dp), color = c.faint) }
                else -> {
                    CpCard {
                        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Quiet("Your code")
                            VSpace(6)
                            Text(
                                l.userCode,
                                style = CpType.pageTitle.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, letterSpacing = 4.sp),
                                color = c.text,
                            )
                        }
                    }
                    VSpace(16)
                    BigButton("Open ${t.name}", {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l.verificationUri)))
                    })
                    VSpace(12)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = c.faint, strokeWidth = 2.dp)
                        HSpace(8)
                        Quiet("Waiting for approval…")
                    }
                }
            }
        }
    }
}

/** Full-screen WebView on the tracker's own sign-in page; its cookies become the login. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WebSignIn(vm: AppViewModel, t: Tracker, onPassword: (() -> Unit)? = null, onClose: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    val c = Cp.colors

    fun finish() {
        val cookieUrl = t.cookieUrl ?: return
        val cookies = CookieManager.getInstance().getCookie(cookieUrl) ?: ""
        val ua = webView?.settings?.userAgentString ?: ""
        busy = true; error = null
        vm.linkTracker(t, { t.signInWithCookies(cookies, ua) }) { e ->
            busy = false
            if (e == null) onClose() else error = e
        }
    }

    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(
            Modifier
                .fillMaxSize()
                .background(c.page)
                .fullScreenSafe()
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconCircleButton(R.drawable.lucide_x, "Cancel", onClose)
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text("Sign in to ${t.name}", style = CpType.bodyStrong, color = c.text)
                    Quiet("Sign in below, then tap Done.", maxLines = 1)
                    onPassword?.let { go ->
                        Text("Or use your email and password", style = CpType.small, color = c.accentText,
                            modifier = Modifier.bouncyClickable(CpShapes.control) { go() }.padding(vertical = 2.dp))
                    }
                }
                if (loading) CircularProgressIndicator(Modifier.size(16.dp), color = c.faint, strokeWidth = 2.dp)
                HSpace(8)
                PillButton(if (busy) "Checking…" else "Done", { if (!busy) finish() })
            }
            error?.let {
                Text(it, style = CpType.small, color = c.errorText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            RowDivider()
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    CookieManager.getInstance().setAcceptCookie(true)
                    Webs.make(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // StoryGraph refuses sign-in from an app's page (20 Dec): Chrome's user agent, no app header.
                        if (t.id == "storygraph") Webs.asBrowser(this)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { loading = true }
                            override fun onPageFinished(view: WebView?, url: String?) {
                                loading = false
                                CookieManager.getInstance().flush()
                                // "Unusual activity detected": StoryGraph has said no for now. Said plainly, and nothing more is tried.
                                if (t.id == "storygraph") view?.evaluateJavascript("(function(){return document.body?document.body.innerText.slice(0,2000):''})()") { r ->
                                    if (io.github.prithirajn.readync.trackers.StoryGraphTracker.restricted(r.orEmpty())) error = io.github.prithirajn.readync.trackers.StoryGraphTracker.RESTRICTED
                                }
                                // StoryGraph sets this cookie only once you're signed in.
                                val sessionCookie = t.sessionCookie
                                val cookies = t.cookieUrl?.let { CookieManager.getInstance().getCookie(it) } ?: ""
                                if (t.id == "storygraph" && sessionCookie != null && cookies.contains("$sessionCookie=") &&
                                    url?.contains("sign_in") == false && !busy
                                ) finish()
                            }
                        }
                        loadUrl(t.signInUrl ?: "about:blank")
                        webView = this
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmSheet(title: String, body: String, action: String, onConfirm: () -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    GuardedSheet(dragHandle = { SheetGrip() }, onDismissRequest = onClose, sheetState = rememberSheetState(), shape = CpShapes.sheet, containerColor = c.page) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text(title, style = CpType.section, color = c.text)
            VSpace(8)
            Text(body, style = CpType.body, color = c.quiet)
            VSpace(20)
            BigButton(action, { onConfirm(); onClose() }, filled = false, danger = true)
            VSpace(8)
            BigButton("Cancel", onClose, filled = false)
        }
    }
}


/** A KOReader book known only by its ID: how many highlights, two of them, and ways to name it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun UnnamedKoBook(vm: AppViewModel, id: String, value: String) {
    val c = Cp.colors
    val parts = remember(value) { value.split('\u001F') }
    val count = parts.firstOrNull()?.toIntOrNull() ?: 0
    val texts = parts.drop(1)
    var guessing by remember(id) { mutableStateOf(false) }
    var guesses by remember(id) { mutableStateOf<List<io.github.prithirajn.readync.sync.BookGuess.Candidate>?>(null) }
    var failed by remember(id) { mutableStateOf(false) }
    var typing by remember(id) { mutableStateOf(false) }
    var title by remember(id) { mutableStateOf("") }
    var author by remember(id) { mutableStateOf("") }
    CpCard(Modifier.padding(bottom = 8.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text("$count highlight${if (count == 1) "" else "s"} · ${id.take(8)}…", style = CpType.small, color = c.faint)
            for (t in texts.take(2)) {
                VSpace(6)
                Text("\u201C" + (if (t.length > 160) t.take(157).trimEnd() + "…" else t) + "\u201D", style = CpType.body, color = c.textMid, maxLines = 4)
            }
            VSpace(10)
            val g = guesses
            if (g != null) {
                if (g.isEmpty()) Quiet(if (typing) "Nothing found by that name. Save it as you typed it." else "Google Books didn't find these words (it rarely has web novels). Type the name, then Look it up.", color = c.faint)
                else {
                    Text("Is it one of these?", style = CpType.label, color = c.text)
                    for (cand in g) {
                        VSpace(6)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(cand.title, style = CpType.bodyStrong, color = c.text, maxLines = 2)
                                Text(
                                    listOfNotNull(cand.author, cand.year, cand.source).joinToString(" · ") +
                                        (if (cand.asked > 1) " · found ${cand.hits} of ${cand.asked} passages" else ""),
                                    style = CpType.small, color = c.faint, maxLines = 1,
                                )
                            }
                            PillButton("This one", { vm.nameKoBook(id, cand.title, cand.author) }, outlined = false)
                        }
                    }
                }
                VSpace(10)
            }
            if (failed) { Quiet("Couldn't look it up. Check the connection and try again.", color = c.faint); VSpace(8) }
            if (typing) {
                CpTextField(title, { title = it }, "Title")
                VSpace(6)
                CpTextField(author, { author = it }, "Author (optional)")
                VSpace(8)
            }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (typing) {
                    PillButton("Save", { vm.nameKoBook(id, title, author.ifBlank { null }) }, outlined = false)
                    // The name as the catalogues have it (Hardcover knows most self-published series), to pick instead of typing it all.
                    PillButton(if (guessing) "Looking…" else "Look it up", {
                        if (!guessing && title.isNotBlank()) { guessing = true; failed = false; vm.lookUpBookName(title + (if (author.isNotBlank()) " $author" else "")) { r -> guessing = false; if (r == null) failed = true else guesses = r } }
                    })
                    PillButton("Cancel", { typing = false })
                } else {
                    if (texts.isNotEmpty()) PillButton(if (guessing) "Looking…" else if (guesses == null) "Guess" else "Guess again", {
                        if (!guessing) { guessing = true; failed = false; vm.guessKoBook(id) { r -> guessing = false; if (r == null) failed = true else guesses = r } }
                    }, outlined = guesses != null)
                    PillButton("Type the name", { typing = true })
                }
            }
        }
    }
}
