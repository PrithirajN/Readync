package io.github.prithirajn.readync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.MoreExports
import io.github.prithirajn.readync.sync.Webhook
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which events go: a switch each. */
@Composable
private fun WebhookEvents(on: Set<Webhook.Kind>, change: (Set<Webhook.Kind>) -> Unit) {
    for (k in Webhook.Kind.entries) {
        SettingRow(k.label) { CpToggle(k in on, { yes -> change(if (yes) on + k else on - k) }, k.label) }
    }
}

private fun eventsSetting(on: Set<Webhook.Kind>) = Webhook.Kind.entries.filter { it in on }.joinToString(",") { it.key }

/** Setting up the webhook: its address, the token and where it goes, and what's sent. */
@Composable
internal fun WebhookSetup(busy: Boolean, error: String?, start: (Map<String, String>) -> Unit) {
    val c = Cp.colors
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var header by remember { mutableStateOf("") }
    var kinds by remember { mutableStateOf(Webhook.Kind.entries.toSet()) }
    val valid = url.startsWith("https://") || url.startsWith("http://")
    CpTextField(url, { url = it.trim() }, "Webhook address", placeholder = "https://…")
    if (url.startsWith("http://") && !url.startsWith("http://192.168.") && !url.startsWith("http://10.") && !url.contains(".local")) {
        VSpace(4)
        Quiet("This address isn't https, so the token travels unencrypted.", color = c.errorText)
    }
    VSpace(8)
    CpTextField(token, { token = it.trim() }, "Token (optional)", password = true, mono = true)
    VSpace(8)
    MoreOptions("Where the token goes", summary = if (header.isBlank()) "Authorization: Bearer" else header) {
        CpTextField(header, { header = it.trim() }, "Header name", placeholder = "Authorization")
        VSpace(4)
        Quiet("Left empty, it's sent as Authorization: Bearer <token>. Name a header (X-Api-Key, X-Auth-Token…) to send the token in that instead, as it is.", color = c.faint)
    }
    VSpace(10)
    Text("Send", style = CpType.label, color = c.quiet)
    WebhookEvents(kinds) { kinds = it }
    VSpace(6)
    Quiet("It starts from now: what's already here isn't sent, only what changes. You can send everything later.", color = c.faint)
    error?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
    VSpace(10)
    BigButton("Connect", {
        start(mapOf("url" to url, "token" to token, "header" to header, "events" to eventsSetting(kinds)))
    }, busy = busy, enabled = valid && kinds.isNotEmpty())
}

/** The webhook once it's on: how it's going, a test, what's sent, sending everything, stopping. */
@Composable
internal fun WebhookOn(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    val o = MoreExports.of(state, Webhook.ID)
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf(false) }
    val kinds = Webhook.kinds(o)
    val err = o?.optString("error")?.ifBlank { null }
    if (err != null) Quiet(err, color = c.errorText, maxLines = 3)
    else o?.optLong("okAt")?.takeIf { it > 0 }?.let { Quiet("Up to date ${ago(it * 1000)}", color = c.faint, maxLines = 1) }
    val host = o?.optString("url")?.let { runCatching { java.net.URI(it).host }.getOrNull() }
    val delivered = o?.optInt("delivered") ?: 0
    val waiting = remember(state) { Webhook.waiting(state) }
    Quiet(
        listOfNotNull(
            host?.let { "To $it" },
            "$delivered event${if (delivered == 1) "" else "s"} sent",
            waiting.takeIf { it > 0 }?.let { "$it waiting for the next sync" },
            if (o?.optString("token").isNullOrBlank() && o?.optString("secret").isNullOrBlank()) "no token" else "with a token, signed",
        ).joinToString(". ") + ".",
        color = c.faint,
    )
    VSpace(10)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(if (testing) "Sending…" else "Send a test", {
            if (testing) return@PillButton
            testing = true; testResult = null
            scope.launch {
                val why = withContext(Dispatchers.IO) { Webhook.test(vm.store, io.github.prithirajn.readync.BuildConfig.VERSION_NAME) }
                testOk = why == null
                testResult = why ?: "Your webhook took the test event."
                testing = false
            }
        })
        PillButton("Send now", { vm.exportNow() })
    }
    testResult?.let { VSpace(6); Text(it, style = CpType.small, color = if (testOk) c.faint else c.errorText) }
    VSpace(10)
    Text("Send", style = CpType.label, color = c.quiet)
    WebhookEvents(kinds) { k -> MoreExports.update(vm.store, Webhook.ID) { it.put("events", eventsSetting(k)) } }
    VSpace(6)
    MoreOptions("More") {
        Quiet("Every event is JSON with type, id, occurred_at, the book (id, title, author, isbn, pages, status, percent, page, started, finished, rating) and data. Types: book.progress, book.status, book.review, highlight.created, webhook.test. Headers: X-Readync-Event, X-Readync-Delivery, X-Readync-Timestamp and X-Readync-Signature (sha256 HMAC of “timestamp.body” with your token).", color = c.faint)
        VSpace(10)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Send everything again", { Webhook.sendEverything(vm.store); vm.exportNow() })
        }
        VSpace(6)
        Quiet("Every book's state and every highlight, a hundred events a sync.", color = c.faint)
    }
    VSpace(10)
    Column { PillButton("Stop", { MoreExports.stop(vm.store, Webhook.ID) }, danger = true) }
}
