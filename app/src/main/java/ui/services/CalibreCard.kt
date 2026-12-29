package io.github.prithirajn.readync.ui

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.Calibre
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/** On calibre's page, once it's linked: which column of your library each thing goes into and comes from. */
@Composable
internal fun CalibreColumnsCard(vm: AppViewModel, state: Snapshot) {
    val cal = Calibre.state(state)
    if (cal != null) { CalibreColumns(vm, cal); return }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Your columns", style = CpType.bodyStrong, color = Cp.colors.text)
            Quiet(error ?: "Readync looks at your library's columns on the next sync, or now.", color = if (error != null) Cp.colors.errorText else Cp.colors.textMid, maxLines = 6)
            VSpace(10)
            PillButton(if (busy) "Looking…" else "Look now", { busy = true; vm.withCalibre({ Calibre.prepare(it) }) { e -> busy = false; error = e } })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalibreColumns(vm: AppViewModel, cal: Calibre.State) {
    val c = Cp.colors
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<Calibre.Field?>(null) }
    var showMissing by remember { mutableStateOf(false) }
    fun go(run: (io.github.prithirajn.readync.data.Store) -> Unit) { busy = true; error = null; vm.withCalibre(run) { e -> busy = false; error = e } }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Your columns in ${cal.libraries[cal.library] ?: "calibre"}", style = CpType.bodyStrong, color = c.text)
            Quiet("Each one goes both ways: Readync keeps it up to date, and brings in what you or a plugin put there. What you typed yourself, on either side, is never replaced.", color = c.textMid)
            val wrong = error ?: cal.error
            when {
                wrong != null -> Quiet(wrong, color = c.errorText, maxLines = 6)
                cal.awayAt > cal.okAt -> Quiet("calibre isn't answering. It's caught up the next time it's open on this network" + (if (cal.okAt > 0) " (last ${ago(cal.okAt * 1000)})." else "."), color = c.textMid)
                cal.okAt > 0 -> Quiet("Up to date ${ago(cal.okAt * 1000)} · ${cal.matched} book${if (cal.matched == 1) "" else "s"}", color = c.faint, maxLines = 1)
            }
            if (cal.libraries.size > 1) {
                VSpace(10)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    cal.libraries.forEach { (id, name) -> PillButton(name, { if (id != cal.library) go { Calibre.useLibrary(it, id) } }, outlined = id != cal.library) }
                }
            }
        }
    }
    VSpace(12)
    CpCard {
        Column(Modifier.padding(vertical = 6.dp)) {
            Calibre.Field.entries.forEachIndexed { i, f ->
                if (i > 0) RowDivider()
                val fits = cal.columns.filter { it.type in f.types }
                val now = cal.chosen[f]?.let { k -> cal.columns.firstOrNull { it.key == k } }
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.label, style = CpType.bodyStrong, color = c.text)
                            Quiet(now?.let { it.name } ?: if (fits.isEmpty()) "No column for it yet. Kind to make: ${f.make}" else "Not used", color = if (now != null) c.textMid else c.faint, maxLines = 3)
                        }
                        if (fits.isNotEmpty()) { HSpace(10); PillButton(if (picking == f) "Close" else "Change", { picking = if (picking == f) null else f }) }
                    }
                    if (picking == f) {
                        VSpace(8)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            fits.forEach { col -> PillButton(col.name, { picking = null; go { Calibre.choose(it, f, col.key) } }, outlined = col.key != now?.key) }
                            PillButton("Don't use", { picking = null; go { Calibre.choose(it, f, null) } }, outlined = now != null)
                        }
                    }
                }
            }
        }
    }
    VSpace(10)
    Quiet("calibre doesn't let apps make columns. Make the ones you want in calibre › Preferences › Add your own columns, restart calibre, then look again.", color = c.faint)
    VSpace(8)
    PillButton("Look for columns again", { go { Calibre.refreshColumns(it) } })
    if (cal.missing.isNotEmpty()) {
        VSpace(14)
        CpCard {
            Column(Modifier.padding(16.dp)) {
                Text("${cal.missing.size}${if (cal.missing.size >= 200) "+" else ""} not found in calibre", style = CpType.bodyStrong, color = c.text)
                Quiet("Matched by ISBN, else by title and author. Readync doesn't add books to calibre.", color = c.faint)
                VSpace(8)
                if (showMissing) Quiet(cal.missing.joinToString("\n") { "· $it" }) else PillButton("Show them", { showMissing = true })
            }
        }
    }
    VSpace(14)
    BigButton("Bring up to date now", { go { } }, busy = busy)
}

/** calibre's Content server tells the network it's there: its address, once it's heard on this Wi-Fi. */
@Composable
internal fun findCalibre(): String? {
    val context = LocalContext.current
    var found by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val listen = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                runCatching {
                    nsd?.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(i: NsdServiceInfo, code: Int) {}
                        override fun onServiceResolved(i: NsdServiceInfo) {
                            val host = i.host?.takeIf { it is java.net.Inet4Address }?.hostAddress ?: return
                            found = "$host:${i.port}" + i.attributes["path"]?.let { String(it) }.orEmpty().removeSuffix("/opds")
                        }
                    })
                }
            }
        }
        val on = runCatching { nsd?.discoverServices("_calibre._tcp", NsdManager.PROTOCOL_DNS_SD, listen) }.isSuccess
        onDispose { if (on) runCatching { nsd?.stopServiceDiscovery(listen) } }
    }
    return found
}
