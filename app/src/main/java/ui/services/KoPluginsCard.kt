package io.github.prithirajn.readync.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.KoLabels
import io.github.prithirajn.readync.source.KoPencil
import io.github.prithirajn.readync.source.KoPluginPrefs
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * KOReader plugins, on the KOReader page: what came in from KOnnotation Suite (labels, stickers)
 * and Pencil (handwriting), and how they show and travel. Only when KOReader's own files are read
 * (on this phone or over SSH), since that's where the plugins keep them.
 */
@Composable
internal fun KoPluginsCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val x = state.extras
    val counts = remember(state.koClips, x[KoLabels.EXTRA_PRESETS]) {
        Triple(
            KoLabels.fromExtras(x).size,
            state.koClips.count { it.tag != null && !KoPencil.isNote(it.id) },
            state.koClips.count { KoPencil.isNote(it.id) } to state.koClips.count { it.sticker != null },
        )
    }
    var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    CpCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).animateContentSize()) {
            Quiet(
                listOf(
                    "KOnnotation Suite: " + if (counts.first == 0) "no presets found yet" else "${counts.first} preset${if (counts.first == 1) "" else "s"}, ${counts.second} labelled highlight${if (counts.second == 1) "" else "s"}, ${counts.third.second} with a sticker",
                    "Pencil: " + if (counts.third.first == 0) "no handwriting yet" else "${counts.third.first} handwritten note${if (counts.third.first == 1) "" else "s"}",
                ).joinToString("\n"),
                color = c.faint,
            )

            val labelsWord = when (x[KoPluginPrefs.LABELS] ?: "full") { "full" -> "category \u203A label"; "label" -> "label only"; "category" -> "category only"; else -> "off" }
            Fold("Labels", labelsWord + if (KoPluginPrefs.exportLabels(x)) ", in exports" else "", open, { open = it }) {
            Quiet("What each highlight's style and colour mean in KOnnotation, shown on the highlight.", color = c.faint)
            VSpace(8)
            Segmented(
                listOf("full", "label", "category", "off"), x[KoPluginPrefs.LABELS] ?: "full",
                { when (it) { "full" -> "felt \u203A lol"; "label" -> "lol"; "category" -> "felt"; else -> "Off" } },
                { vm.setExtra(KoPluginPrefs.LABELS, it.takeIf { v -> v != "full" }) }, Modifier.fillMaxWidth(),
            )
            VSpace(6)
            ThreadsSwitch("Labels in exports", "Notion, Obsidian, Markdown and the rest get the label beside each highlight", KoPluginPrefs.exportLabels(x)) {
                vm.setExtra(KoPluginPrefs.EXPORT_LABELS, if (it) null else "0")
            }
            }

            val stickersWord = if (!KoPluginPrefs.stickers(x)) "off" else when (x[KoPluginPrefs.STICKER_SIZE] ?: "m") { "s" -> "on, small"; "l" -> "on, large"; else -> "on, medium" } +
                if (KoPluginPrefs.stickerCards(x)) ", on share pictures" else ""
            Fold("Stickers", stickersWord, open, { open = it }) {
            ThreadsSwitch("Stickers on highlights", "The sticker on a note, beside it", KoPluginPrefs.stickers(x)) {
                vm.setExtra(KoPluginPrefs.STICKERS, if (it) null else "0")
            }
            if (KoPluginPrefs.stickers(x)) {
                VSpace(4)
                Segmented(
                    listOf("s", "m", "l"), x[KoPluginPrefs.STICKER_SIZE] ?: "m", { when (it) { "s" -> "Small"; "l" -> "Large"; else -> "Medium" } },
                    { vm.setExtra(KoPluginPrefs.STICKER_SIZE, it.takeIf { v -> v != "m" }) }, Modifier.fillMaxWidth(),
                )
            }
            VSpace(6)
            ThreadsSwitch("Stickers on share pictures", "Stuck in a corner of the picture when you share a highlight (you can still take it off there)", KoPluginPrefs.stickerCards(x)) {
                vm.setExtra(KoPluginPrefs.STICKER_CARDS, if (it) null else "0")
            }
            }

            val packs = remember(state.koClips) { io.github.prithirajn.readync.source.StickerPacks.packs() }
            Fold("Sticker packs", if (packs.isEmpty()) "none yet" else "${packs.size} pack${if (packs.size == 1) "" else "s"}, ${packs.sumOf { it.second }} stickers", open, { open = it }) {
                StickerPacksSection(vm, state)
            }

            Fold("Handwritten notes", if ((x[KoPluginPrefs.PENCIL] ?: "hold") == "send") "sent once read" else "kept here till you check", open, { open = it }) {
            Quiet("Pencil's notes come in with their picture, and the words are read on your phone. Reading handwriting can get words wrong.", color = c.faint)
            VSpace(8)
            Segmented(
                listOf("hold", "send"), x[KoPluginPrefs.PENCIL] ?: "hold",
                { if (it == "send") "Send once read" else "Keep here till I check" },
                { vm.setExtra(KoPluginPrefs.PENCIL, it.takeIf { v -> v == "send" }) }, Modifier.fillMaxWidth(),
            )
            }
            VSpace(4)
        }
    }
}

/** One part of the plugins card as a single line (its name, what it's set to); tap to open it, one at a time. */
@Composable
private fun Fold(title: String, summary: String, open: String?, setOpen: (String?) -> Unit, content: @Composable () -> Unit) {
    val c = Cp.colors
    val on = open == title
    VSpace(6)
    RowDivider()
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = if (on) "Close $title" else "Open $title") { setOpen(if (on) null else title) }.padding(vertical = 10.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(title, style = CpType.body, color = c.text)
        Text("  \u00B7  $summary", style = CpType.small, color = c.quiet, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        LucideIcon(if (on) io.github.prithirajn.readync.R.drawable.lucide_chevron_down else io.github.prithirajn.readync.R.drawable.lucide_chevron_right, Modifier.size(14.dp), c.quiet)
    }
    if (on) { content(); VSpace(6) }
}
