package io.github.prithirajn.readync.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.source.KoLabels
import io.github.prithirajn.readync.source.KoStickers
import io.github.prithirajn.readync.source.kept
import io.github.prithirajn.readync.sync.ClipLook
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

/** The styles you can pick: what each is drawn as (KOReader's drawer, and the look). */
private val STYLES = listOf(
    Triple("Highlight", "lighten", null), Triple("Underline", "underscore", null), Triple("Wavy", "underscore", "wavy"),
    Triple("Double", "underscore", "double"), Triple("Thick", "underscore", "thick"), Triple("Dashed", "underscore", "dashed"),
    Triple("Dotted", "underscore", "dotted"), Triple("Zigzag", "underscore", "zigzag"), Triple("Strikethrough", "strikeout", null),
    Triple("Invert", "invert", null), Triple("Sidebar", "lighten", "sidebar"), Triple("Frame", "lighten", "frame"),
    Triple("Stripes", "lighten", "stripes"), Triple("Dots", "lighten", "dots"),
)

/**
 * A highlight's look, in its edit sheet: its colour, its style, a label from your KOnnotation
 * presets (or your own), and a sticker. Kept here (extras "look.<id>"), over what the reader gave;
 * "As the reader had it" puts that back. Saved as you tap.
 */
@OptIn(ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun HighlightLookEditor(vm: AppViewModel, state: Snapshot, clip: Clipping) {
    val c = Cp.colors
    val look = remember(clip, state.extras[ClipLook.key(clip.id)]) { ClipLook.of(state.extras, clip) }
    fun save(l: ClipLook) = vm.setExtra(ClipLook.key(clip.id), ClipLook.changes(clip, l))
    val changed = state.extras.containsKey(ClipLook.key(clip.id))

    VSpace(18)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Look", style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
        if (changed) Text(
            if (clip.drawer != null) "As the reader had it" else "Plain again", style = CpType.small, color = c.accentText,
            modifier = Modifier.clip(CpShapes.control).combinedClickable(onClick = { vm.setExtra(ClipLook.key(clip.id), null) }).padding(6.dp),
        )
    }
    VSpace(6)
    // How it looks now.
    val sample = clip.text.trim().let { if (it.length > 140) it.take(140).substringBeforeLast(' ') + "\u2026" else it }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface).padding(12.dp)) {
        if (hasLook(look)) StyledPassage(sample, look, clip.id.hashCode(), CpType.reading.copy(fontSize = 15.sp, lineHeight = 26.sp), c.text)
        else Text(sample, style = CpType.reading.copy(fontSize = 15.sp, lineHeight = 26.sp), color = c.text)
    }

    // Colour.
    VSpace(12)
    Quiet("Colour", color = c.textMid)
    VSpace(6)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (name in ClipLook.COLORS) {
            val on = look.color == name && hasLook(look)
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(ClipLook.colorOf(name, c.isDark))
                    .border(if (on) 3.dp else 1.dp, if (on) c.text else c.hairline, CircleShape)
                    .combinedClickable(role = Role.RadioButton, onClickLabel = ClipLook.colorName(name), onClick = {
                        save(look.copy(color = name, drawer = look.drawer ?: "lighten"))
                    }),
            )
        }
        Text(
            "None", style = CpType.small, color = if (!hasLook(look)) c.page else c.text,
            modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(if (!hasLook(look)) c.text else c.track)
                .combinedClickable(role = Role.RadioButton, onClick = { save(look.copy(drawer = null, mask = null, color = null, mark = null)) })
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }

    // Style.
    VSpace(12)
    Quiet("Style", color = c.textMid)
    VSpace(6)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((name, drawer, mask) in STYLES) {
            val on = hasLook(look) && look.drawer == drawer && (look.mask == mask || (mask == null && look.mask in setOf(null, "highlighter", "underline", "strike", "invert")))
            StyleChip(name, ClipLook(drawer, look.color ?: "yellow", mask, null, null, null), on) { save(look.copy(drawer = drawer, mask = mask, color = look.color ?: "yellow")) }
        }
    }

    // Label, from your presets (or your own).
    val presets = remember(state.extras[KoLabels.EXTRA_PRESETS]) { KoLabels.fromExtras(state.extras) }
    var presetId by remember { mutableStateOf(state.extras[KoLabels.EXTRA_DEFAULT]?.takeIf { it in presets } ?: presets.keys.firstOrNull()) }
    VSpace(12)
    Quiet("Label", color = c.textMid)
    VSpace(6)
    val preset = presets[presetId]
    if (preset != null) {
        if (presets.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (p in presets.values) LookChip(p.title ?: p.id, p.id == presetId, small = true) { presetId = p.id }
            }
            VSpace(8)
        }
        var explain by remember { mutableStateOf<String?>(null) }
        for ((drawer, type) in preset.types.entries.sortedBy { it.value.tab }) {
            val labels = preset.labels.filterKeys { it.first == drawer }
            if (labels.isEmpty()) continue
            Row(verticalAlignment = Alignment.CenterVertically) {
                markIcon(type.icon)?.let { LucideIcon(it, Modifier.size(14.dp), c.textMid); HSpace(4) }
                Text(type.category, style = CpType.label, color = c.text)
            }
            VSpace(4)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((key, l) in labels) {
                    val tag = "${type.category} \u203A ${l.label}"
                    val on = look.tag == tag
                    val fill = ClipLook.colorOf(key.second, c.isDark)
                    Text(
                        l.label, style = CpType.small, color = c.text,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(fill.copy(alpha = if (on) 1f else 0.55f))
                            .border(if (on) 2.dp else 0.dp, if (on) c.text else fill, RoundedCornerShape(8.dp))
                            .combinedClickable(
                                role = Role.RadioButton, onLongClickLabel = "What it means",
                                onLongClick = { explain = l.support?.let { "${l.label}: $it" } },
                                onClick = {
                                    explain = l.support?.let { "${l.label}: $it" }
                                    save(look.copy(tag = tag, drawer = drawer, color = key.second, mask = type.mask, mark = type.icon))
                                },
                            ).padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            VSpace(8)
        }
        explain?.let { Quiet(it, color = c.faint); VSpace(6) }
    } else {
        Quiet("Your KOnnotation presets show here once Readync has read them from KOReader (on this phone or over SSH). You can also type a label.", color = c.faint)
        VSpace(6)
    }
    var own by remember(clip.id) { mutableStateOf(look.tag?.takeIf { !it.contains('\u203A') } ?: "") }
    CpTextField(own, { own = it.take(40) }, "Your own label", "Like \u201Cplot \u203A twist\u201D")
    VSpace(6)
    Row(verticalAlignment = Alignment.CenterVertically) {
        PillButton("Set label", { save(look.copy(tag = own.trim().ifEmpty { null })) })
        if (look.tag != null) { HSpace(6); PillButton("Clear label", { own = ""; save(look.copy(tag = null)) }) }
    }

    // Sticker.
    VSpace(14)
    Quiet("Sticker", color = c.textMid)
    VSpace(6)
    var picking by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (look.sticker != null) { ClipSticker(clip.copy(sticker = look.sticker)); HSpace(10) }
        PillButton(if (look.sticker == null) "Add a sticker" else "Change", { picking = !picking })
        if (look.sticker != null) { HSpace(6); PillButton("Remove", { save(look.copy(sticker = null)) }) }
    }
    if (picking) {
        VSpace(8)
        StickerPicker(vm, state) { ref -> save(look.copy(sticker = ref)); picking = false }
    }
}

/** A style to pick, its name drawn in that style (and the colour chosen); a ring round the one in use. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StyleChip(name: String, look: ClipLook, on: Boolean, onClick: () -> Unit) {
    val c = Cp.colors
    Box(
        Modifier.clip(RoundedCornerShape(10.dp)).background(c.surface)
            .border(if (on) 2.dp else 1.dp, if (on) c.text else c.hairline, RoundedCornerShape(10.dp))
            .combinedClickable(role = Role.RadioButton, onClickLabel = name, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        StyledPassage(name, look, name.hashCode(), CpType.label.copy(lineHeight = 22.sp), c.text, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LookChip(text: String, on: Boolean, small: Boolean = false, onClick: () -> Unit) {
    val c = Cp.colors
    Text(
        text, style = if (small) CpType.small else CpType.label, color = if (on) c.page else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) c.text else c.track)
            .combinedClickable(role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = if (small) 4.dp else 6.dp),
    )
}

/** The stickers kept here, by pack, to pick one. */
@OptIn(ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun StickerPicker(vm: AppViewModel, state: Snapshot, onPick: (String) -> Unit) {
    val c = Cp.colors
    var turn by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    val packs = remember(turn) { KoStickers.kept() }
    // Packs added right here (25 Dec: the picker only pointed to Sync › KOReader › KOReader plugins).
    if (packs.isEmpty() || adding) {
        if (packs.isEmpty()) Quiet("No stickers here yet. Add a pack: your KOnnotation packs also come in once Readync reads KOReader.", color = c.faint)
        VSpace(8)
        AddStickerPacks(vm, state) { turn += 1; adding = false }
        if (packs.isEmpty()) return
        VSpace(10)
    }
    if (!adding) { PillButton("Add a pack", { adding = true }); VSpace(8) }
    var pack by remember { mutableStateOf(packs.keys.first()) }
    if (packs.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in packs.keys) LookChip(p, p == pack, small = true) { pack = p }
        }
        VSpace(8)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (ref in packs[pack].orEmpty()) {
            var bmp by remember(ref) { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(ref) {
                bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    KoStickers.file(ref)?.let { f -> runCatching {
                        val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
                        android.graphics.BitmapFactory.decodeFile(f.path, o)?.asImageBitmap()
                    }.getOrNull() }
                }
            }
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(c.surface)
                    .combinedClickable(role = Role.Button, onClickLabel = ref.substringAfter('/'), onClick = { onPick(ref) }).padding(4.dp),
                contentAlignment = Alignment.Center,
            ) { bmp?.let { Image(it, ref.substringAfter('/'), contentScale = ContentScale.Fit) } }
        }
    }
}
