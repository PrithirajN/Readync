package io.github.prithirajn.readync.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.source.KoPencil
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/** Your extras (for how KOReader plugins' labels and stickers show), from the app's state. */
@Composable
private fun pluginExtras(): Map<String, String> {
    val vm = LocalToasts.current ?: return emptyMap()
    val extras by androidx.compose.runtime.remember(vm) {
        vm.state.map { it.extras.filterKeys { k -> k.startsWith("koplug.") } }.distinctUntilChanged()
    }.collectAsState(initial = vm.state.value.extras.filterKeys { k -> k.startsWith("koplug.") })
    return extras
}

/** A highlight's name from the reader ("felt › lol", "Handwritten"), as a small tag in [ink], shown as you chose. */
@Composable
internal fun ClipTag(clip: Clipping, ink: Color, modifier: Modifier = Modifier) {
    val tag = io.github.prithirajn.readync.source.KoPluginPrefs.shown(pluginExtras(), rememberClipLook(clip).tag) ?: return
    val c = Cp.colors
    androidx.compose.material3.Text(
        tag, style = CpType.mono.copy(fontSize = 11.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.clip(RoundedCornerShape(5.dp)).background(ink.copy(alpha = 0.22f)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** A KOnnotation sticker on the highlight's note, at the size you chose; nothing when there's none or it's off. */
@Composable
internal fun ClipSticker(clip: Clipping, modifier: Modifier = Modifier) {
    val ref = rememberClipLook(clip).sticker ?: return
    val extras = pluginExtras()
    if (!io.github.prithirajn.readync.source.KoPluginPrefs.stickers(extras)) return
    var bmp by remember(ref) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(ref) {
        bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            io.github.prithirajn.readync.source.KoStickers.file(ref)?.takeIf { it.isFile }?.let { f ->
                runCatching { android.graphics.BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    val b = bmp ?: return
    Image(
        b, contentDescription = "Sticker: " + ref.substringAfter('/').replace('-', ' '),
        contentScale = ContentScale.Fit,
        modifier = modifier.size(io.github.prithirajn.readync.source.KoPluginPrefs.stickerDp(extras).dp),
    )
}

/** A handwritten note's picture (Pencil, in KOReader), when it's kept here; nothing otherwise. */
@Composable
internal fun ClipPicture(clip: Clipping, modifier: Modifier = Modifier) {
    if (!KoPencil.isNote(clip.id)) return
    var bmp by remember(clip.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(clip.id) {
        bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            KoPencil.imageFile(clip.id)?.takeIf { it.isFile }?.let { f ->
                runCatching { android.graphics.BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    val b = bmp ?: return
    Image(
        b, contentDescription = "Your handwriting",
        contentScale = ContentScale.Fit,
        modifier = modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).padding(6.dp),
    )
}
