package io.github.prithirajn.readync.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.MoreExports
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The other places highlights go (AnkiDroid, Logseq, a webhook, Telegram…), and all of them saved as a file. */
@Composable
fun MoreExportsSection(vm: AppViewModel, state: Snapshot) {
    for (p in MoreExports.places) {
        VSpace(12)
        MorePlaceCard(vm, state, p)
    }
    VSpace(20)
    HighlightFiles(state)
}

@Composable
private fun MorePlaceCard(vm: AppViewModel, state: Snapshot, p: MoreExports.Place) {
    val c = Cp.colors
    val ctx = LocalContext.current
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    val o = MoreExports.of(state, p.id)
    val on = o?.optBoolean("on") == true
    var open by remember { mutableStateOf(false) }
    val values = remember { mutableStateMapOf<String, String>() }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun start(settings: Map<String, String>) {
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { MoreExports.start(vm.store, p.id, settings) }
            open = false; values.clear(); busy = false
            vm.exportNow()
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        start(mapOf("folder" to uri.toString()))
    }
    val ankiAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start(emptyMap()) else error = "AnkiDroid's permission wasn't given. Allow it in Settings › Apps › Readync › Permissions › Additional permissions."
    }
    val google = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != android.app.Activity.RESULT_OK) { busy = false; error = "Google sign-in was cancelled"; return@rememberLauncherForActivityResult }
        runCatching { com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data) }
            .onSuccess { r -> r.accessToken?.let { GoogleDocsAuth.remember(it); start(emptyMap()) } ?: run { busy = false; error = "Google gave no permission for Google Docs" } }
            .onFailure { busy = false; error = it.message ?: "Google sign-in failed" }
    }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ServiceTile(p.name, 36.dp)
                HSpace(12)
                Text(p.name, style = CpType.bodyStrong, color = c.text)
            }
            if (on && p.kind == MoreExports.Kind.WEBHOOK) {
                WebhookOn(vm, state)
            } else if (on) {
                val err = o?.optString("error")?.ifBlank { null }
                if (err != null) Quiet(err, color = c.errorText, maxLines = 3)
                else o?.optLong("okAt")?.takeIf { it > 0 }?.let { Quiet("Up to date ${ago(it * 1000)}", color = c.faint, maxLines = 1) }
                val n = MoreExports.sentCount(state, p.id)
                Quiet(if (p.kind == MoreExports.Kind.FOLDER) p.what else "$n sent. ${p.what}", color = c.faint)
                VSpace(10)
                PillButton("Stop", { MoreExports.stop(vm.store, p.id) }, danger = true)
            } else {
                Quiet(p.what, color = c.faint)
                VSpace(10)
                if (!open) PillButton("Set up", { open = true; error = null }) else {
                    Quiet(p.setup, color = c.faint)
                    VSpace(10)
                    when (p.kind) {
                        MoreExports.Kind.FIELDS -> {
                            for (f in p.fields) {
                                CpTextField(values[f.key] ?: "", { values[f.key] = it.trim(); error = null }, f.label, placeholder = f.hint ?: "", password = f.secret, mono = f.secret)
                                VSpace(8)
                            }
                            error?.let { Text(it, style = CpType.small, color = c.errorText); VSpace(6) }
                            BigButton("Connect", { start(p.fields.associate { it.key to (values[it.key] ?: "") }) }, busy = busy,
                                enabled = p.fields.all { it.optional || !values[it.key].isNullOrBlank() })
                        }
                        MoreExports.Kind.WEBHOOK -> WebhookSetup(busy = busy, error = error) { settings -> start(settings) }
                        MoreExports.Kind.PAIR -> ScreviPair { key -> start(mapOf("key" to key)) }
                        MoreExports.Kind.FOLDER -> {
                            error?.let { Text(it, style = CpType.small, color = c.errorText); VSpace(6) }
                            PillButton("Choose the folder", { folder.launch(null) })
                        }
                        MoreExports.Kind.ANKI -> {
                            error?.let { Text(it, style = CpType.small, color = c.errorText); VSpace(6) }
                            BigButton("Turn on", {
                                when {
                                    !AnkiBridge.installed(ctx) -> error = "AnkiDroid isn't installed on this phone (it's free on Google Play and F-Droid)."
                                    AnkiBridge.allowed(ctx) -> start(emptyMap())
                                    else -> ankiAsk.launch(AnkiBridge.PERMISSION)
                                }
                            }, busy = busy)
                        }
                        MoreExports.Kind.GOOGLE -> {
                            error?.let { Text(it, style = CpType.small, color = c.errorText); VSpace(6) }
                            BigButton("Connect", {
                                busy = true; error = null
                                com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(ctx).authorize(GoogleDocsAuth.request())
                                    .addOnSuccessListener { r ->
                                        val pi = r.pendingIntent
                                        if (r.hasResolution() && pi != null) runCatching { google.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build()) }.onFailure { busy = false; error = it.message }
                                        else r.accessToken?.let { GoogleDocsAuth.remember(it); start(emptyMap()) } ?: run { busy = false; error = "Google gave no permission for Google Docs" }
                                    }
                                    .addOnFailureListener { busy = false; error = io.github.prithirajn.readync.trackers.GoogleBooksTracker.explain(it).message }
                            }, busy = busy)
                        }
                    }
                }
            }
        }
    }
}

/** Every highlight saved as one file: Markdown, CSV, or a Kindle "My Clippings.txt". */
@Composable
private fun HighlightFiles(state: Snapshot) {
    val c = Cp.colors
    val ctx = LocalContext.current
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    var pending by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val kind = pending ?: return@rememberLauncherForActivityResult
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.Default) {
                when (kind) { "md" -> MoreExports.markdownFile(state); "csv" -> MoreExports.csvFile(state); else -> MoreExports.clippingsFile(state) }
            }
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write((if (kind == "csv") "\uFEFF" else "").toByteArray() + text.toByteArray(Charsets.UTF_8)) } != null }.getOrDefault(false)
            }
            done = if (ok) "Saved." else "Couldn't save the file."
        }
    }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Save as a file", style = CpType.bodyStrong, color = c.text)
            Quiet("All your highlights and notes at once, to keep or bring into another app: Markdown (a section per book), CSV (for spreadsheets) or Kindle's “My Clippings.txt” (which most highlight tools import).", color = c.faint)
            VSpace(10)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Markdown", { pending = "md"; done = null; save.launch("Highlights.md") })
                PillButton("CSV", { pending = "csv"; done = null; save.launch("Highlights.csv") })
                PillButton("My Clippings", { pending = "txt"; done = null; save.launch("My Clippings.txt") })
            }
            done?.let { VSpace(6); Quiet(it, color = c.faint) }
        }
    }
}


/** Screvi's device pairing: a code to approve at app.screvi.com/pair, then the key it gives (asked for until approved). */
@Composable
private fun ScreviPair(onLinked: (String) -> Unit) {
    val c = Cp.colors
    val ctx = LocalContext.current
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    var pairing by remember { mutableStateOf<io.github.prithirajn.readync.sync.Screvi.Pairing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val p = pairing
    if (p == null) {
        error?.let { Text(it, style = CpType.small, color = c.errorText); VSpace(6) }
        BigButton("Link with Screvi", {
            busy = true; error = null
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { io.github.prithirajn.readync.sync.Screvi.begin() } }
                busy = false
                r.onSuccess { pairing = it }.onFailure { error = it.message ?: "Couldn't reach Screvi" }
            }
        }, busy = busy)
    } else {
        Quiet("Open Screvi and approve this code:", color = c.faint)
        VSpace(6)
        Text(p.code, style = CpType.section, color = c.text)
        VSpace(10)
        PillButton("Open Screvi", {
            runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(p.urlComplete ?: p.url))) }
        })
        VSpace(8)
        error?.let { Text(it, style = CpType.small, color = c.errorText); VSpace(6) }
        Quiet("Waiting for you to approve it…", color = c.faint)
        LaunchedEffect(p.pollToken) {
            val until = System.currentTimeMillis() + p.expiresIn * 1000L
            while (System.currentTimeMillis() < until) {
                kotlinx.coroutines.delay(p.interval * 1000L)
                when (val r = withContext(Dispatchers.IO) { io.github.prithirajn.readync.sync.Screvi.poll(p.pollToken) }) {
                    is io.github.prithirajn.readync.sync.Screvi.Poll.Linked -> { onLinked(r.key); return@LaunchedEffect }
                    is io.github.prithirajn.readync.sync.Screvi.Poll.Failed -> { error = r.message; pairing = null; return@LaunchedEffect }
                    else -> {}
                }
            }
            error = "The code expired. Start again."; pairing = null
        }
    }
}
