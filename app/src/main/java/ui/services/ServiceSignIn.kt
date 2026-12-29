package io.github.prithirajn.readync.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.prithirajn.readync.Edition
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.trackers.OAuthStart
import io.github.prithirajn.readync.trackers.Tracker
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

/** A server you run (Audiobookshelf, Jellyfin, BookOrbit, another KOSync server): its address, then your login or key. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSignInSheet(vm: AppViewModel, t: Tracker, onClose: () -> Unit) {
    val login = t.serverLogin ?: return
    var server by remember { mutableStateOf(login.defaultServer ?: "") }
    var user by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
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
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Link ${t.name}", style = CpType.section, color = c.text)
            Quiet(login.help)
            VSpace(16)
            // calibre says on the network where it is.
            val found = if (t.id == io.github.prithirajn.readync.trackers.CalibreTracker.id) findCalibre() else null
            if (found != null && server.isBlank()) { PillButton("Found calibre at $found", { server = found; error = null }, outlined = false); VSpace(10) }
            CpTextField(server, { server = it.trim(); error = null }, login.serverLabel, login.serverPlaceholder, keyboard = KeyboardType.Uri)
            login.userLabel?.let { label ->
                VSpace(12)
                CpTextField(user, { user = it; error = null }, label)
            }
            VSpace(12)
            CpTextField(secret, { secret = it; error = null }, login.secretLabel, password = login.secretIsPassword, mono = !login.secretIsPassword)
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            BigButton(
                "Link ${t.name}",
                onClick = {
                    busy = true; error = null
                    vm.linkTracker(t, { t.signInWithServer(server.trim(), user.trim(), secret) }) { e ->
                        busy = false
                        if (e == null) onClose() else error = e
                    }
                },
                busy = busy,
                enabled = server.isNotBlank() && secret.isNotEmpty() && (login.userLabel == null || login.userOptional || user.isNotBlank()),
            )
            VSpace(12)
            Quiet(login.keptNote, color = c.faint)
        }
    }
}

/**
 * Your own app at the service (Spotify), then its sign-in page in here: the page sends you back
 * to a loopback address with a code, which is caught before anything loads and swapped for a login.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OAuthSignInSheet(vm: AppViewModel, t: Tracker, onClose: () -> Unit) {
    var clientId by remember { mutableStateOf("") }
    var started by remember { mutableStateOf<OAuthStart?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val c = Cp.colors
    val clipboard = LocalClipboardManager.current
    val redirect = remember { runCatching { t.oauthStart("0".repeat(32)).redirectUri }.getOrNull() }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Link ${t.name}", style = CpType.section, color = c.text)
            Quiet(t.oauthHelp)
            redirect?.let { r ->
                VSpace(12)
                CpCard {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 10.dp)) {
                            Quiet("Redirect URI", color = c.faint)
                            Text(r, style = CpType.body, color = c.text)
                        }
                        PillButton("Copy", { clipboard.setText(AnnotatedString(r)) })
                    }
                }
            }
            VSpace(12)
            CpTextField(clientId, { clientId = it.trim(); error = null }, "Client ID", mono = true)
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            BigButton(
                "Sign in to ${t.name}",
                onClick = { error = null; started = runCatching { t.oauthStart(clientId) }.onFailure { error = it.message }.getOrNull() },
                busy = busy,
                enabled = clientId.length >= 16,
            )
            VSpace(12)
            Quiet("Only the sign-in tokens are kept, encrypted on this phone, with your app's client ID. No secret is needed.", color = c.faint)
        }
    }
    started?.let { s ->
        OAuthPage(t, s, onClose = { started = null }) { code ->
            started = null
            busy = true
            vm.linkTracker(t, { t.oauthFinish(clientId, code, s) }) { e ->
                busy = false
                if (e == null) onClose() else error = e
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OAuthPage(t: Tracker, start: OAuthStart, onClose: () -> Unit, onCode: (String) -> Unit) {
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val c = Cp.colors
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconCircleButton(R.drawable.lucide_x, "Cancel", onClose)
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text("Sign in to ${t.name}", style = CpType.bodyStrong, color = c.text)
                    Quiet("Sign in and agree; this closes by itself.", maxLines = 1)
                }
                if (loading) CircularProgressIndicator(Modifier.size(16.dp), color = c.faint, strokeWidth = 2.dp)
                HSpace(8)
            }
            error?.let { Text(it, style = CpType.small, color = c.errorText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            RowDivider()
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            /** The way back with the code: caught here, never loaded. */
                            var handled = false
                            fun caught(url: String?): Boolean {
                                if (url == null || !url.startsWith(start.redirectUri)) return false
                                if (handled) return true
                                handled = true
                                val u = Uri.parse(url)
                                val code = u.getQueryParameter("code")
                                when {
                                    u.getQueryParameter("state") != start.state -> error = "That sign-in didn't come from here. Try again."
                                    code != null -> onCode(code)
                                    else -> error = when (val e = u.getQueryParameter("error")) {
                                        "access_denied" -> "You didn't agree, so ${t.name} isn't linked."
                                        null -> "${t.name} didn't send a sign-in code."
                                        else -> "${t.name} said: $e"
                                    }
                                }
                                return true
                            }
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?) = caught(request?.url?.toString())
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (caught(url)) view?.stopLoading() else loading = true
                            }
                            override fun onPageFinished(view: WebView?, url: String?) { loading = false }
                        }
                        loadUrl(start.url)
                    }
                },
            )
        }
    }
}

/** This app's package and the SHA-1 of the key it's signed with: what Google asks for to register it. */
private fun googleIds(context: android.content.Context): Pair<String, String> {
    val pkg = context.packageName
    val sha1 = runCatching {
        if (android.os.Build.VERSION.SDK_INT < 28) return@runCatching "?"
        val info = context.packageManager.getPackageInfo(pkg, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
        val cert = info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray() ?: return@runCatching "?"
        java.security.MessageDigest.getInstance("SHA-1").digest(cert).joinToString(":") { "%02X".format(it) }
    }.getOrDefault("?")
    return pkg to sha1
}

/**
 * Google Books: Google's own account sheet on the phone asks you to let Readync use your Books
 * library (Play services' authorization); no password or secret passes through the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoogleSignInSheet(vm: AppViewModel, t: Tracker, onLinked: () -> Unit = {}, onClose: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var needsSetup by remember { mutableStateOf(false) }
    val c = Cp.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = LocalClipboardManager.current
    val gb = io.github.prithirajn.readync.trackers.GoogleBooksTracker
    fun failed(e: Throwable) {
        busy = false
        val x = gb.explain(e)
        error = x.message
        needsSetup = (e as? com.google.android.gms.common.api.ApiException)?.statusCode == 10
    }
    fun finish(r: com.google.android.gms.auth.api.identity.AuthorizationResult) {
        val token = r.accessToken
        if (token.isNullOrBlank()) { busy = false; error = "Google gave no permission for your Books library"; return }
        val email = runCatching { r.toGoogleSignInAccount()?.email }.getOrNull()
        vm.linkTracker(t, { gb.signInWithAccessToken(token, email) }) { e ->
            busy = false
            if (e == null) { onLinked(); onClose() } else error = e
        }
    }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != android.app.Activity.RESULT_OK) {
            // Google often answers "cancelled" when the problem is on Readync's side (not registered
            // with Google yet), so ask for its real status before blaming the user.
            val real = runCatching { com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(res.data) }.exceptionOrNull()
            val code = (real as? com.google.android.gms.common.api.ApiException)?.statusCode
            if (real != null && code != null && code != 16 && code != 12501) { failed(real); return@rememberLauncherForActivityResult }
            busy = false
            error = "Google closed the sign-in without an answer. If you didn't cancel it, the problem is on Readync's side, not your account: try again later, or send us Share diagnostics."
            return@rememberLauncherForActivityResult
        }
        runCatching { com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(res.data) }
            .onSuccess { finish(it) }
            .onFailure { failed(it) }
    }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Link ${t.name}", style = CpType.section, color = c.text)
            Quiet("Google asks which account, and whether Readync may see your Google Books library. After that you'll see your Play Books books and choose a shelf for each" + (if (Edition.playBooks) "; progress can come from the Play Books screen reader" else "") + ". No password passes through Readync.")
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            if (needsSetup) {
                val (pkg, sha1) = remember { googleIds(context) }
                VSpace(10)
                Quiet(gb.setupHelp.format(pkg, sha1))
                VSpace(8)
                PillButton("Copy package and SHA-1", { clipboard.setText(AnnotatedString("$pkg\n$sha1")) })
            }
            VSpace(16)
            BigButton(
                "Sign in with Google",
                onClick = {
                    busy = true; error = null; needsSetup = false
                    com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context)
                        .authorize(gb.authorizationRequest())
                        .addOnSuccessListener { r ->
                            val pi = r.pendingIntent
                            if (r.hasResolution() && pi != null) {
                                runCatching { launcher.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build()) }.onFailure { failed(it) }
                            } else finish(r)
                        }
                        .addOnFailureListener { failed(it) }
                },
                busy = busy,
            )
            VSpace(12)
            Quiet("Nothing is kept but your account's email: each sync asks Google for a fresh permission, and you can take it back in your Google account (Security › Third-party access).", color = c.faint)
        }
    }
}
