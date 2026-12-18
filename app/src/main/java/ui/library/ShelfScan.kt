package io.github.prithirajn.readync.ui

import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.SpinePhotos
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Taking a photo with the camera app, or choosing one: [onPhoto] gets it. */
@Composable
private fun rememberPhotoSource(onPhoto: (Uri) -> Unit): Pair<() -> Unit, () -> Unit> {
    val context = LocalContext.current
    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    val camera = io.github.prithirajn.readync.ui.rememberPhotoTaker { ok ->
        val u = pendingUri
        if (ok && u != null) onPhoto(u)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) onPhoto(uri) }
    val takePhoto = {
        val (_, uri) = PageScanner.newPhoto(context)
        pendingUri = uri
        runCatching { camera.launch(uri) }
        Unit
    }
    val choose = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    return takePhoto to choose
}

/** One spine on the review screen: where it is, which book (if any), and whether to keep it. */
private class Pick(rect: RectF, document: String?, val text: String) {
    var rect by mutableStateOf(rect)
    var document by mutableStateOf(document)
    var keep by mutableStateOf(document != null)
}

/**
 * Real spines for the reading room from a photo of a shelf: Readync finds the spines and which of
 * your books each one is, you check them (change a book, fix a spine's edges, skip one), and the
 * kept ones are saved on this phone.
 */
@Composable
fun ShelfScanDialog(state: Snapshot, onClose: () -> Unit, onOpenRoom: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    var image by remember { mutableStateOf<Bitmap?>(null) }
    val picks = remember { mutableStateListOf<Pick>() }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf<Pick?>(null) }
    var choosing by remember { mutableStateOf<Pick?>(null) }
    var selected by remember { mutableStateOf<Pick?>(null) }
    // Which shelf at home this photo is of, so the reading room can say where a book stands.
    val knownShelves = remember { SpinePhotos.shelves(context) }
    var shelfName by remember { mutableStateOf(knownShelves.firstOrNull() ?: "Living room, shelf 1") }

    val (takePhoto, choose) = rememberPhotoSource { uri ->
        busy = "Finding the spines…"; error = null; saved = null; picks.clear(); image = null
        scope.launch {
            val r = runCatching {
                withContext(Dispatchers.Default) {
                    val photo = SpineFinder.load(context, uri) ?: throw IllegalStateException("That photo couldn't be read")
                    SpineFinder.analyse(photo, state.books.values)
                }
            }
            busy = null
            r.onSuccess { res ->
                image = res.image
                res.spines.forEach { picks += Pick(it.rect, it.document, it.text) }
                if (res.spines.isEmpty()) error = "No spines found on that photo. Try again closer, square to the shelf, in good light."
            }.onFailure { error = it.message ?: "That didn't work" }
        }
    }

    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Real spines", style = CpType.section, color = c.text)
                    Quiet(when {
                        saved != null -> "Saved"
                        image != null -> "${picks.count { it.keep && it.document != null }} of ${picks.size} spines matched to your books"
                        else -> "From a photo of your shelf"
                    })
                }
                IconCircleButton(R.drawable.lucide_x, "Close", onClose)
            }
            val img = image
            when {
                busy != null -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(Modifier.size(28.dp), color = c.accent)
                        Spacer(Modifier.height(12.dp))
                        Quiet(busy ?: "")
                    }
                }
                saved != null -> Column(Modifier.fillMaxWidth().weight(1f).padding(20.dp)) {
                    Text(if (saved == 1) "1 spine saved" else "$saved spines saved", style = CpType.section, color = c.text)
                    VSpace(6)
                    Quiet("They're on the shelves in the reading room now, at your copies' real proportions.")
                    VSpace(20)
                    BigButton("Walk into the reading room", onOpenRoom)
                    VSpace(10)
                    BigButton("Photograph another shelf", takePhoto, filled = false)
                }
                img == null -> Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(20.dp)) {
                    Text("Photograph a shelf", style = CpType.bodyStrong, color = c.text)
                    VSpace(6)
                    Quiet("Readync finds each spine and which of your books it is, then you check them. The photo stays on this phone.")
                    VSpace(14)
                    CpCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Tip("One row of books, filling the frame, the camera held square to the shelf.")
                            Tip("Daylight or a lamp behind you; no flash (it glares on glossy jackets).")
                            Tip("Spines pulled level with the shelf's edge, so the light falls evenly.")
                        }
                    }
                    error?.let { VSpace(14); Text(it, style = CpType.small, color = c.errorText) }
                    VSpace(20)
                    BigButton("Take a photo", takePhoto)
                    VSpace(10)
                    BigButton("Choose a photo", choose, filled = false)
                    VSpace(14)
                    Quiet("Already have the spines you want? One book's spine can also be photographed from its Edit book page.", color = c.faint)
                }
                else -> {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp)) {
                        item {
                            ShelfOverview(img, picks, selected) { selected = it }
                            VSpace(8)
                            Quiet(
                                "Tap a spine to find it below. Change the book, fix its edges, or skip it.",
                                modifier = Modifier.padding(horizontal = 16.dp), color = c.faint,
                            )
                            VSpace(4)
                            Column(Modifier.padding(horizontal = 16.dp)) {
                                CpTextField(shelfName, { shelfName = it }, "Which shelf is this?", placeholder = "Living room, shelf 2")
                                Quiet("So the reading room can tell you where each book stands at home.", color = c.faint)
                            }
                            VSpace(8)
                        }
                        items(picks.toList(), key = { System.identityHashCode(it) }) { p ->
                            SpineRow(img, p, state, p === selected,
                                onChange = { choosing = p }, onAdjust = { editing = p }, onToggle = { p.keep = !p.keep })
                        }
                        item {
                            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PillButton("Add a spine by hand", {
                                    val w = img.width; val h = img.height
                                    val p = Pick(RectF(w * 0.46f, h * 0.15f, w * 0.54f, h * 0.85f), null, "")
                                    picks += p; editing = p
                                })
                                PillButton("Retake", takePhoto)
                            }
                        }
                    }
                    val ready = picks.filter { it.keep && it.document != null }
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        BigButton(if (ready.size == 1) "Save 1 spine" else "Save ${ready.size} spines", {
                            busy = "Saving…"
                            scope.launch {
                                val n = withContext(Dispatchers.IO) {
                                    var k = 0
                                    val photo = runCatching { SpinePhotos.saveShelfPhoto(context, img) }.getOrNull()
                                    val shelf = shelfName.trim().ifEmpty { "A shelf" }
                                    // Left to right along the shelf, as they stand.
                                    for ((i, p) in ready.sortedBy { it.rect.left }.withIndex()) runCatching {
                                        val home = photo?.let {
                                            SpinePhotos.Home(shelf, i + 1, it, listOf(p.rect.left / img.width.toDouble(), p.rect.top / img.height.toDouble(), p.rect.right / img.width.toDouble(), p.rect.bottom / img.height.toDouble()))
                                        }
                                        SpinePhotos.save(context, p.document!!, SpineFinder.crop(img, p.rect), home); k++
                                    }
                                    k
                                }
                                busy = null; saved = n; image = null; picks.clear()
                            }
                        }, enabled = ready.isNotEmpty())
                    }
                }
            }
        }
        editing?.let { p ->
            val im = image
            if (im != null) SpineEditor(im, p.rect) { r -> if (r != null) p.rect = r; editing = null; if (p.document == null && r != null) choosing = p }
        }
        choosing?.let { p ->
            BookChooser(state, p.text) { doc ->
                if (doc != null) {
                    // A book on one spine only: it leaves any other it was on.
                    picks.filter { it !== p && it.document == doc }.forEach { it.document = null; it.keep = false }
                    p.document = doc; p.keep = true
                }
                choosing = null
            }
        }
    }
}

@Composable
private fun Tip(text: String) {
    val c = Cp.colors
    Row {
        Text("•", style = CpType.body, color = c.accentText)
        Spacer(Modifier.width(8.dp))
        Text(text, style = CpType.body, color = c.textMid)
    }
}

/** The straightened photo with each found spine outlined (matched in the accent ink, unmatched dashed red). */
@Composable
private fun ShelfOverview(img: Bitmap, picks: List<Pick>, selected: Pick?, onSelect: (Pick) -> Unit) {
    val c = Cp.colors
    val bmp = remember(img) { img.asImageBitmap() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(10.dp))
            .aspectRatio(img.width.toFloat() / img.height)
            .onSizeChanged { size = it }
            .pointerInput(picks.size, size) {
                detectTapGestures { o ->
                    val k = size.width / img.width.toFloat()
                    picks.firstOrNull { it.rect.left * k <= o.x && o.x <= it.rect.right * k && it.rect.top * k <= o.y && o.y <= it.rect.bottom * k }?.let(onSelect)
                }
            },
    ) {
        Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Canvas(Modifier.fillMaxSize()) {
            val k = this.size.width / img.width
            for (p in picks) {
                val r = p.rect
                val col = when {
                    !p.keep -> Color.White.copy(alpha = 0.35f)
                    p.document != null -> c.accent
                    else -> c.errorText
                }
                drawRect(col, Offset(r.left * k, r.top * k), Size(r.width() * k, r.height() * k),
                    style = Stroke(width = if (p === selected) 4.dp.toPx() else 2.dp.toPx()))
            }
        }
    }
}

@Composable
private fun SpineRow(img: Bitmap, p: Pick, state: Snapshot, selected: Boolean, onChange: () -> Unit, onAdjust: () -> Unit, onToggle: () -> Unit) {
    val c = Cp.colors
    val thumb = remember(p.rect) { runCatching { SpineFinder.crop(img, p.rect).asImageBitmap() }.getOrNull() }
    val book = p.document?.let { state.books[it] }
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) c.accentTint else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.height(96.dp).width(40.dp), contentAlignment = Alignment.Center) {
            if (thumb != null) Image(thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(book?.displayTitle ?: "Which book?", style = CpType.bodyStrong, color = if (book == null) c.errorText else if (p.keep) c.text else c.faint, maxLines = 2, overflow = TextOverflow.Ellipsis)
            book?.author?.let { Quiet(it, maxLines = 1) }
            if (book == null && p.text.isNotBlank()) Quiet("Read: “${p.text.take(60)}”", maxLines = 2, color = c.faint)
            VSpace(6)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallLink(if (book == null) "Choose" else "Change", onChange)
                SmallLink("Edges", onAdjust)
                if (book != null) SmallLink(if (p.keep) "Skip" else "Keep", onToggle)
            }
        }
    }
}

@Composable
private fun SmallLink(text: String, onClick: () -> Unit) {
    val c = Cp.colors
    Text(text, style = CpType.small, color = c.accentText, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp))
}

/** Which book a spine is: your library, searchable; what was read on the spine to start with. */
@Composable
private fun BookChooser(state: Snapshot, read: String, onPick: (String?) -> Unit) {
    val c = Cp.colors
    var query by remember { mutableStateOf("") }
    val all = remember(state.books) { state.books.values.sortedBy { it.displayTitle.lowercase() } }
    val shown = remember(query, all) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) all else all.filter { it.displayTitle.lowercase().contains(q) || (it.author ?: "").lowercase().contains(q) }
    }
    Dialog(onDismissRequest = { onPick(null) }, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Which book is it?", style = CpType.section, color = c.text, modifier = Modifier.weight(1f))
                IconCircleButton(R.drawable.lucide_x, "Close", { onPick(null) })
            }
            if (read.isNotBlank()) { Quiet("Read on the spine: “${read.take(80)}”", color = c.faint); VSpace(8) }
            CpTextField(query, { query = it }, "Search your library", placeholder = "Title or author")
            VSpace(8)
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(shown, key = { it.document }) { b ->
                    Column(Modifier.fillMaxWidth().clickable { onPick(b.document) }.padding(vertical = 10.dp)) {
                        Text(b.displayTitle, style = CpType.bodyStrong, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        b.author?.let { Quiet(it, maxLines = 1) }
                    }
                }
            }
        }
    }
}

/**
 * Fixing a spine's edges: the photo round the spine, zoomed so it's wide enough to work on, with
 * its four edges to drag.
 */
@Composable
private fun SpineEditor(img: Bitmap, start: RectF, onDone: (RectF?) -> Unit) {
    val c = Cp.colors
    var rect by remember { mutableStateOf(RectF(start)) }
    // The part of the photo shown: the spine with room round it.
    val view = remember {
        val cx = start.centerX(); val halfW = max(start.width() * 3f, img.width * 0.08f)
        val top = max(0f, start.top - start.height() * 0.15f); val bottom = min(img.height.toFloat(), start.bottom + start.height() * 0.15f)
        RectF(max(0f, cx - halfW), top, min(img.width.toFloat(), cx + halfW), bottom)
    }
    val part = remember(view) { Bitmap.createBitmap(img, view.left.toInt(), view.top.toInt(), max(1, view.width().toInt()), max(1, view.height().toInt())).asImageBitmap() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val grab = with(LocalDensity.current) { 36.dp.toPx() }
    Dialog(onDismissRequest = { onDone(null) }, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Spine edges", style = CpType.section, color = c.text)
                    Quiet("Drag each edge to the spine's own edge")
                }
                PillButton("Done", { onDone(rect) }, outlined = false)
            }
            Box(Modifier.fillMaxWidth().weight(1f).padding(16.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .heightIn(max = 2000.dp)
                        .aspectRatio(view.width() / view.height())
                        .onSizeChanged { size = it }
                        .pointerInput(size) {
                            var edge = -1
                            detectDragGestures(
                                onDragStart = { o ->
                                    val k = size.width / view.width()
                                    val l = (rect.left - view.left) * k; val r = (rect.right - view.left) * k
                                    val t = (rect.top - view.top) * k; val b = (rect.bottom - view.top) * k
                                    val d = listOf(abs(o.x - l), abs(o.x - r), abs(o.y - t), abs(o.y - b))
                                    val i = d.indices.minByOrNull { d[it] } ?: -1
                                    edge = if (i >= 0 && d[i] < grab * 1.5f) i else -1
                                },
                                onDrag = { ch, delta ->
                                    ch.consume()
                                    val k = size.width / view.width()
                                    val n = RectF(rect)
                                    when (edge) {
                                        0 -> n.left = (n.left + delta.x / k).coerceIn(view.left, n.right - 4)
                                        1 -> n.right = (n.right + delta.x / k).coerceIn(n.left + 4, view.right)
                                        2 -> n.top = (n.top + delta.y / k).coerceIn(view.top, n.bottom - 8)
                                        3 -> n.bottom = (n.bottom + delta.y / k).coerceIn(n.top + 8, view.bottom)
                                    }
                                    rect = n
                                },
                            )
                        },
                ) {
                    Image(part, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    Canvas(Modifier.fillMaxSize()) {
                        val k = this.size.width / view.width()
                        val l = (rect.left - view.left) * k; val r = (rect.right - view.left) * k
                        val t = (rect.top - view.top) * k; val b = (rect.bottom - view.top) * k
                        val shade = Color.Black.copy(alpha = 0.45f)
                        drawRect(shade, Offset.Zero, Size(l, this.size.height))
                        drawRect(shade, Offset(r, 0f), Size(this.size.width - r, this.size.height))
                        drawRect(shade, Offset(l, 0f), Size(r - l, t))
                        drawRect(shade, Offset(l, b), Size(r - l, this.size.height - b))
                        drawRect(c.accent, Offset(l, t), Size(r - l, b - t), style = Stroke(2.dp.toPx()))
                        val hs = 7.dp.toPx()
                        listOf(Offset(l, (t + b) / 2), Offset(r, (t + b) / 2), Offset((l + r) / 2, t), Offset((l + r) / 2, b)).forEach {
                            drawCircle(Color.White, hs, it); drawCircle(c.accent, hs, it, style = Stroke(2.dp.toPx()))
                        }
                    }
                }
            }
        }
    }
}

/** One book's spine from its own photo: Readync finds the spine, you fix its edges, it's saved. */
@Composable
fun SpinePhotoSheet(book: Book, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var start by remember { mutableStateOf<RectF?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var has by remember { mutableStateOf(SpinePhotos.get(context, book.document) != null) }
    val (takePhoto, choose) = rememberPhotoSource { uri ->
        busy = true; error = null
        scope.launch {
            val r = runCatching {
                withContext(Dispatchers.Default) {
                    val photo = SpineFinder.load(context, uri) ?: throw IllegalStateException("That photo couldn't be read")
                    SpineFinder.findOne(photo, book)
                }
            }
            busy = false
            r.onSuccess { res -> image = res.image; start = res.spines.firstOrNull()?.rect ?: start }.onFailure { error = it.message ?: "That didn't work" }
        }
    }
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Spine photo", style = CpType.section, color = c.text, modifier = Modifier.weight(1f))
                IconCircleButton(R.drawable.lucide_x, "Close", onClose)
            }
            VSpace(6)
            Quiet("A photo of ${book.displayTitle}'s spine, your own copy, for the reading room's shelves. Kept on this phone.")
            VSpace(14)
            Quiet("Stand it upright, or photograph it on the shelf with its neighbours; the spine top at the top.", color = c.faint)
            error?.let { VSpace(12); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(20)
            BigButton("Take a photo", takePhoto, busy = busy)
            VSpace(10)
            BigButton("Choose a photo", choose, filled = false)
            if (has) {
                VSpace(10)
                BigButton("Remove its spine photo", { SpinePhotos.remove(context, book.document); has = false }, filled = false, danger = true)
            }
        }
        val im = image; val st = start
        if (im != null && st != null) SpineEditor(im, st) { r ->
            if (r != null) {
                scope.launch {
                    withContext(Dispatchers.IO) { SpinePhotos.save(context, book.document, SpineFinder.crop(im, r)) }
                    image = null; onClose()
                }
            } else image = null
        }
    }
}
