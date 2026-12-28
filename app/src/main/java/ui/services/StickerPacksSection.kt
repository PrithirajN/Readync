package io.github.prithirajn.readync.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.KoPluginPrefs
import io.github.prithirajn.readync.source.StickerPacks
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * Sticker packs, in the KOReader plugins card: the packs kept here (from the reader, ones you
 * added, free ones), adding more, taking one off, and sending one to the reader over SSH.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StickerPacksSection(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    var turn by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    val packs = remember(turn) { StickerPacks.packs() }
    val done: () -> Unit = { busy = false; turn += 1 }

    Text("Sticker packs", style = CpType.body, color = c.text)
    Quiet(
        if (packs.isEmpty()) "None here yet. Packs on the reader come in when Readync reads KOReader, or add your own."
        else packs.joinToString(" \u00B7 ") { "${it.first} (${it.second})" },
        color = c.faint,
    )
    VSpace(6)
    ThreadsSwitch("Every pack from the reader", "Copy all of KOnnotation's packs, not only the stickers your notes use", KoPluginPrefs.allPacks(state.extras)) {
        vm.setExtra(KoPluginPrefs.ALL_PACKS, if (it) null else "0")
    }
    VSpace(8)
    AddStickerPacks(vm, state, onBusy = { busy = it }) { turn += 1 }
    if (busy) { VSpace(6); Quiet("Working\u2026", color = c.faint) }

    for ((pack, n) in packs) {
        VSpace(10)
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pack, style = CpType.label, color = c.text, modifier = Modifier.weight(1f))
                Quiet(if (n == 1) "1 sticker" else "$n stickers", color = c.faint)
            }
            StickerPacks.Free.entries.firstOrNull { it.id == pack }?.let { Quiet(it.credit, color = c.faint) }
            VSpace(4)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.koSsh != null) PillButton("Send to the reader", {
                    if (!busy) { busy = true; said = null; vm.sendStickerPack(pack) { _, m -> busy = false; said = "$pack: $m" } }
                })
                if (removing == pack) {
                    PillButton("Take it off this phone", { removing = null; busy = true; vm.removeStickerPack(pack, done) }, danger = true)
                    PillButton("Keep it", { removing = null })
                } else PillButton("Remove", { removing = pack }, danger = true)
            }
        }
    }
    said?.let { VSpace(6); Quiet(it, color = c.faint, modifier = Modifier.padding(top = 2.dp)) }
}


/**
 * Ways to add a sticker pack, wherever stickers are picked (25 Dec: the highlight's sticker picker
 * only pointed to Sync › KOReader › KOReader plugins): a zip or a WhatsApp .wastickers pack, a
 * folder, WhatsApp's own stickers folder, your photos, a Telegram pack by its link, the free packs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddStickerPacks(vm: AppViewModel, state: Snapshot, onBusy: (Boolean) -> Unit = {}, onAdded: () -> Unit) {
    val c = Cp.colors
    var busy by remember { mutableStateOf(false) }
    var telegram by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf("") }
    var token by remember { mutableStateOf(state.extras[TG_TOKEN].orEmpty()) }
    val have = remember(busy) { StickerPacks.packs().map { it.first }.toSet() }
    fun start() { busy = true; onBusy(true) }
    val done: () -> Unit = { busy = false; onBusy(false); onAdded() }
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) { start(); vm.importStickerZip(uri, done) } }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) { start(); vm.importStickerFolder(uri, done) } }
    val whatsApp = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) { start(); vm.importWhatsAppStickers(uri, done) } }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris -> if (uris.isNotEmpty()) { start(); vm.stickersFromPhotos(uris, done) } }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton("From WhatsApp", { if (!busy) whatsApp.launch(WHATSAPP_STICKERS) })
        PillButton("From Telegram", { telegram = !telegram })
        PillButton("A zip or .wastickers", { if (!busy) zip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")) })
        PillButton("A folder", { if (!busy) folder.launch(null) })
        PillButton("Your photos", { if (!busy) photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
    }
    Quiet("From WhatsApp: pick its \u201CWhatsApp Stickers\u201D folder (it opens there) for every sticker you've saved, or a .wastickers pack from a sticker maker app.", color = c.faint, modifier = Modifier.padding(top = 4.dp))
    if (telegram) {
        VSpace(8)
        Quiet("Telegram only gives packs to bots: in Telegram, message @BotFather, send /newbot, and paste the token it gives you here. It stays on this phone and only reads sticker packs. Animated stickers come as still pictures.", color = c.faint)
        VSpace(6)
        CpTextField(link, { link = it }, "Pack link", placeholder = "t.me/addstickers/…")
        VSpace(6)
        CpTextField(token, { token = it }, "Bot token", password = true, mono = true)
        VSpace(6)
        PillButton(if (busy) "Adding\u2026" else "Add the pack", {
            if (!busy && link.isNotBlank() && token.isNotBlank()) { start(); vm.addTelegramStickers(link, token) { ok -> done(); if (ok) { link = ""; telegram = false } } }
        }, outlined = false)
    }
    VSpace(10)
    Text("Free packs", style = CpType.label, color = c.text)
    Quiet("${StickerPacks.REACTIONS.size} reactions each, fetched when you add one.", color = c.faint)
    VSpace(6)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (f in StickerPacks.Free.entries) {
            val got = f.id in have
            PillButton(if (got) "${f.title} \u2713" else f.title, { if (!busy && !got) { start(); vm.addFreeStickerPack(f, done) } }, outlined = !got)
        }
    }
    if (busy) { VSpace(6); Quiet("Working\u2026", color = c.faint) }
}
