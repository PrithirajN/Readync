package io.github.prithirajn.readync.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.conflate
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import io.github.prithirajn.readync.ui.theme.Pixel
import io.github.prithirajn.readync.ui.theme.DarkGadget
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedContent
import io.github.prithirajn.readync.ui.BookShot.Options
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The book photo studio: the picture fills the top and you work on it directly (move, pinch and
 * twist the book; or draw on its page), with whole moods and a time-of-day dial for the light,
 * and the finer choices in cards that open one at a time, each saying in a line what it's set to.
 */
@Composable
fun BookStudio(
    base: BookShot.Content,
    /** The page's own text, read off a photo earlier (null when not yet). */
    pageText: String?,
    onPageText: (String?) -> Unit,
    plain: String,
    onClose: () -> Unit,
    /** Your whole note, even when the picture was opened with it left off. */
    fullNote: String? = base.note,
    /** The book's cover, to lie on the desk as "My book". */
    coverUrl: String? = null,
) {
    val c = Cp.colors
    val context = LocalContext.current
    val tick = rememberTick()
    var o by remember { mutableStateOf(BookShot.saved(context)) }
    var showMark by remember { mutableStateOf(BookShot.markOn(context)) }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    // The picture as last drawn, with how its camera saw the page (so strokes land where you draw).
    var shot by remember { mutableStateOf<BookShot.Shot?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    // Your note for this picture: as it is on the highlight to start with, yours to change here.
    var noteText by remember { mutableStateOf(if (base.standalone) base.text else (fullNote ?: base.note).orEmpty()) }
    var noteOn by remember { mutableStateOf(base.standalone || !base.note.isNullOrBlank()) }
    var drawing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    // A photo of yours printed on the page, and your book's cover on the desk.
    var plate by remember { mutableStateOf<Bitmap?>(null) }
    var cover by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(coverUrl) {
        if (cover == null && coverUrl != null) cover = withContext(Dispatchers.IO) { runCatching { CoverCache.load(context, coverUrl, 900) }.getOrNull() }
    }
    var page by remember { mutableStateOf(pageText) }
    var reading by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    // A word about the picture as a whole (saved, couldn't open a photo…), under the buttons.
    var hint by remember { mutableStateOf<String?>(null) }
    // A message (saved, copied, couldn't open…) says its piece, then goes, so the controls don't stay pushed down.
    LaunchedEffect(hint) { if (hint != null) { delay(3500); hint = null } }
    var drawTool by remember { mutableStateOf(BookShot.Mark.PEN) }
    val strokes = remember { mutableStateListOf<BookShot.Stroke>() }
    var strokesVersion by remember { mutableStateOf(0) }
    val currentShot by rememberUpdatedState(shot)
    val live = remember { mutableStateListOf<Offset>() }
    var imgW by remember { mutableStateOf(1) }

    // The passage found on the page photo (or not).
    val found = remember(page, base.text) { if (base.standalone) null else page?.let { io.github.prithirajn.readync.sync.PageContext.find(it, base.text) } }
    val content = run {
        val withPage = if (found != null) base.copy(before = found.before, after = found.after) else base
        val n = noteText.trim()
        when {
            // A note on its own is the picture: it can't be left off, only reworded.
            base.standalone -> withPage.copy(text = n.ifEmpty { base.text }, note = null)
            else -> withPage.copy(note = n.takeIf { noteOn && it.isNotEmpty() })
        }
    }

    // What the picture on screen was drawn with: while it's being redrawn, the picture is moved,
    // zoomed and turned by the difference, so it follows your fingers straight away.
    var shotO by remember { mutableStateOf<Options?>(null) }
    var finished by remember { mutableStateOf<Any?>(null) }
    // Quick drafts (no focus blur or grain, the pages reused) as fast as they can be drawn, always
    // of the latest settings, so pinching and turning update almost as you go.
    LaunchedEffect(Unit) {
        snapshotFlow { listOf(o, showMark, photo, content, strokesVersion, plate, cover) }
            .conflate()
            .collect { ask ->
                @Suppress("UNCHECKED_CAST")
                val ao = ask[0] as Options
                busy = true
                val snapshot = strokes.toList()
                val r = withContext(Dispatchers.Default) { runCatching { BookShot.shoot(context, ask[3] as BookShot.Content, ao, ask[2] as Bitmap?, snapshot, ask[1] as Boolean, draft = true, plate = ask[5] as Bitmap?, cover = ask[6] as Bitmap?) } }
                // A draft never replaces the finished picture of the same settings.
                if (finished != ask) r.onSuccess { shot = it; bmp = it.bitmap; shotO = ao; failed = null }
                r.onFailure { failed = if (it is OutOfMemoryError) "Not enough memory for that one. Try a smaller shape, or less blur and grain." else "Couldn't draw it that way. Try another setting." }
            }
    }
    // The finished picture, with its focus and grain, once you've stopped for a moment.
    LaunchedEffect(o, showMark, photo, content, strokesVersion, plate, cover) {
        BookShot.save(context, o)
        BookShot.setMark(context, showMark)
        val ask = listOf(o, showMark, photo, content, strokesVersion, plate, cover)
        delay(320)
        busy = true
        val snapshot = strokes.toList()
        val r = withContext(Dispatchers.Default) { runCatching { BookShot.shoot(context, content, o, photo, snapshot, showMark, plate = plate, cover = cover) } }
        r.onSuccess { shot = it; bmp = it.bitmap; shotO = o; failed = null; finished = ask }
        // Out of memory or a bad setting: keep the last good picture and say so, rather than closing.
        r.onFailure { failed = if (it is OutOfMemoryError) "Not enough memory for that one. Try a smaller shape, or less blur and grain." else "Couldn't draw it that way. Try another setting." }
        busy = false
    }

    // A photo of yours, read off the main thread at a sensible size and turned the right way up.
    var loading by remember { mutableStateOf<Uri?>(null) }
    var deleteAfter by remember { mutableStateOf<java.io.File?>(null) }
    LaunchedEffect(loading) {
        val uri = loading ?: return@LaunchedEffect
        val b = withContext(Dispatchers.IO) { loadUpright(context, uri) }
        deleteAfter?.let { runCatching { it.delete() } }; deleteAfter = null
        loading = null
        if (b == null) hint = "Couldn't open that picture."
        else { photo = b; o = o.copy(desk = BookShot.Desk.PHOTO) }
    }

    // Your own background: from the gallery, or taken now with the camera.
    val pickBackground = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) loading = uri
    }
    var loadingPlate by remember { mutableStateOf<Uri?>(null) }
    var loadingCover by remember { mutableStateOf<Uri?>(null) }
    LaunchedEffect(loadingPlate) {
        val uri = loadingPlate ?: return@LaunchedEffect
        val b = withContext(Dispatchers.IO) { loadUpright(context, uri) }
        loadingPlate = null
        if (b == null) hint = "Couldn't open that picture." else plate = b
    }
    LaunchedEffect(loadingCover) {
        val uri = loadingCover ?: return@LaunchedEffect
        val b = withContext(Dispatchers.IO) { loadUpright(context, uri) }
        loadingCover = null
        if (b == null) hint = "Couldn't open that picture." else cover = b
    }
    val pickPlate = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) loadingPlate = uri }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) loadingCover = uri }
    // Which mark you're setting, and the first word picked for it (waiting for the last).
    var markSel by remember { mutableStateOf(0) }
    var pickFrom by remember { mutableStateOf<Int?>(null) }
    val quoteWords = remember(content.text) { BookShot.words(content.text).take(400) }
    var shotFile by remember { mutableStateOf<Pair<java.io.File, Uri>?>(null) }
    val takeBackground = io.github.prithirajn.readync.ui.rememberPhotoTaker { ok ->
        val f = shotFile ?: return@rememberPhotoTaker
        if (ok) { deleteAfter = f.first; loading = f.second } else runCatching { f.first.delete() }
    }

    var pageFile by remember { mutableStateOf<Pair<java.io.File, Uri>?>(null) }
    // The page itself, photographed (an e-reader's screen or a paper page) or a screenshot: its text.
    suspend fun readPage(uri: Uri) {
        reading = true; said = null
        val text = runCatching { withContext(Dispatchers.IO) { io.github.prithirajn.readync.sync.PageContext.join(PageScanner.read(context, uri)) } }.getOrNull()
        reading = false
        pageFile?.first?.let { f -> if (pageFile?.second == uri) runCatching { f.delete() } }
        if (text.isNullOrBlank()) { said = "No text found on that picture."; return }
        val hit = io.github.prithirajn.readync.sync.PageContext.find(text, base.text)
        if (hit == null) { said = "Couldn't find this passage on that page. Is it the right one?"; return }
        page = text
        onPageText(text)
        o = o.copy(mode = BookShot.Mode.CONTEXT)
        said = "Found it: the page's real text is around your passage now."
        tick()
    }
    var pendingPage by remember { mutableStateOf<Uri?>(null) }
    LaunchedEffect(pendingPage) { pendingPage?.let { readPage(it); pendingPage = null } }
    val takePage = io.github.prithirajn.readync.ui.rememberPhotoTaker { ok ->
        val f = pageFile ?: return@rememberPhotoTaker
        if (ok) pendingPage = f.second else runCatching { f.first.delete() }
    }
    val pickPage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) pendingPage = uri }

    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    val view = LocalView.current
    // The flash on the viewfinder when a picture is shared, saved or copied.
    val flash = remember { Animatable(0f) }
    fun fire() { scope.launch { flash.snapTo(0.75f); flash.animateTo(0f, tween(420)) }; Haptics.confirm(view) }
    fun share() { bmp?.let { b -> runCatching { QuoteCard.share(context, b, plain) }.onSuccess { fire() }.onFailure { hint = "Couldn't open sharing; try Save instead." } } }
    fun save() {
        bmp?.let {
            val ok = runCatching { QuoteCard.save(context, it) }.getOrDefault(false)
            hint = if (ok) "Saved to Pictures › ${io.github.prithirajn.readync.Edition.name}." else "Couldn't save here; use Share and pick your gallery."
            if (ok) fire()
        }
    }
    fun copy() { bmp?.let { runCatching { QuoteCard.copy(context, it) }.onSuccess { fire(); hint = "Copied. Paste it into any app that takes pictures." }.onFailure { hint = "Couldn't copy it; use Share instead." } } }
    var mood by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf(StudioTab.LOOKS) }
    var moved by remember { mutableStateOf(false) }
    // The how-to hint shows for a few seconds per tab, then gets out of the picture's way.
    LaunchedEffect(tab) { moved = false; delay(3500); moved = true }
    var full by remember { mutableStateOf(false) }

    // Undo and redo: every pause in your changes is a step. Pan, zoom and twist count too.
    val past = remember { mutableStateListOf<Options>() }
    val future = remember { mutableStateListOf<Options>() }
    var committed by remember { mutableStateOf(o) }
    LaunchedEffect(o) {
        delay(450)
        if (o != committed) { past += committed; if (past.size > 60) past.removeAt(0); future.clear(); committed = o }
    }
    fun undo() {
        if (o != committed) { past += committed; committed = o }
        val prev = past.removeLastOrNull() ?: return
        future += o; o = prev; committed = prev; mood = null; Haptics.tick(view)
    }
    fun redo() {
        val next = future.removeLastOrNull() ?: return
        past += o; o = next; committed = next; mood = null; Haptics.tick(view)
    }

    val screenH = LocalConfiguration.current.screenHeightDp.dp
    val viewH by animateDpAsState(if (full) screenH * 0.86f else screenH * 0.46f, spring(dampingRatio = 0.85f, stiffness = 260f), label = "viewH")

    Dialog(onDismissRequest = onClose, properties = FullScreen) {
      DarkGadget {
        val c = Cp.colors
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            // Top: close; undo and redo; the picture's shape; share.
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconCircleButton(io.github.prithirajn.readync.R.drawable.lucide_x, "Close", onClose, tint = c.text)
                SmallKey("↶", "Undo", past.isNotEmpty() || o != committed) { undo() }
                SmallKey("↷", "Redo", future.isNotEmpty()) { redo() }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { FormatPicker(o.format) { o = o.copy(format = it) } }
                Key({ share() }, Modifier.height(38.dp), kind = KeyKind.SIGNAL, shape = CpShapes.pill, ledge = 2.dp, label = "Share") {
                    Text("Share", style = CpType.label, color = keyText(KeyKind.SIGNAL), modifier = Modifier.padding(horizontal = 16.dp))
                }
            }

            // The viewfinder. Move, pinch and twist the book; in Light, drag the sun; or draw on the page.
            Box(
                Modifier.fillMaxWidth().height(viewH).padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(20.dp)).background(c.screen).padding(10.dp),
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                        val blink = rememberInfiniteTransition(label = "dev").animateFloat(0.25f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "devBlink")
                        Box(Modifier.graphicsLayer { alpha = if (busy) blink.value else 1f }) { Led(true, size = 6.dp, color = if (failed != null) c.error else c.accent) }
                        Spacer(Modifier.width(6.dp))
                        DeviceLabel(
                            (if (busy) "Developing" else if (failed != null) "Check" else "Live") + " · ${o.light.label} · ${o.desk.label}" + if (drawing) " · drawing" else "",
                            color = c.screenDim, modifier = Modifier.weight(1f),
                        )
                        MiniKey("Save", bmp != null) { save() }
                        Spacer(Modifier.width(6.dp))
                        MiniKey("Copy", bmp != null) { copy() }
                        Spacer(Modifier.width(6.dp))
                        MiniKey(if (full) "⤡" else "⤢", true, if (full) "Smaller" else "Full screen") { full = !full }
                    }
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        val b = bmp
                        if (b == null && failed != null) Text(failed!!, style = CpType.body, color = c.screenText, modifier = Modifier.padding(24.dp))
                        else if (b == null) CircularProgressIndicator(Modifier.size(28.dp), color = c.accent, strokeWidth = 2.dp)
                        else {
                            fun bookSize(cur: Options): Pair<Float, Float> {
                                val shown = imgW.toFloat() / cur.format.w
                                val bw = when (cur.book) { BookShot.Book.OPEN -> 2 * BookShot.FIT_OPEN; BookShot.Book.PAGE -> BookShot.FIT_PAGE; BookShot.Book.CARD -> BookShot.FIT_CARD; BookShot.Book.PRINTED -> BookShot.FIT_PRINTED; BookShot.Book.DATAPAD -> BookShot.FIT_PAD } * cur.format.w * cur.zoom * shown
                                val bh = bw * when (cur.book) { BookShot.Book.CARD -> 760f / 1200f; BookShot.Book.OPEN -> 1300f / 1800f; BookShot.Book.DATAPAD -> 1440f / 1000f; BookShot.Book.PRINTED -> 1250f / 1000f; else -> 1300f / 900f }
                                return bw to bh
                            }
                            val gestures = if (drawing) Modifier.pointerInput(drawTool, o.markColor, o.book) {
                                detectDragGestures(
                                    onDragStart = { live.clear(); live.add(it) },
                                    onDrag = { change, _ -> change.consume(); live.add(change.position) },
                                    onDragEnd = {
                                        val scale = b.width.toFloat() / imgW.coerceAtLeast(1)
                                        val pts = ArrayList<Float>()
                                        val at = currentShot?.pageAt ?: { x: Float, y: Float -> BookShot.pageAt(x, y) }
                                        for (p in live) at(p.x * scale, p.y * scale)?.let { pts += it[0]; pts += it[1] }
                                        if (pts.size >= 4) { strokes += BookShot.Stroke(drawTool, o.markColor.color, pts, o.book); strokesVersion++; Haptics.tick(view) }
                                        else if (live.size > 3) hint = "Draw on the page itself."
                                        live.clear()
                                    },
                                    onDragCancel = { live.clear() },
                                )
                            } else Modifier.pointerInput(o.format, o.book) {
                                detectTransformGestures { _, pan, zoom, rotation ->
                                    moved = true
                                    val cur = o
                                    val (bw, bh) = bookSize(cur)
                                    o = cur.copy(
                                        panX = (cur.panX - pan.x / bw).coerceIn(-0.7f, 0.7f),
                                        panY = (cur.panY - pan.y / bh).coerceIn(-0.7f, 0.7f),
                                        zoom = (cur.zoom * zoom).coerceIn(0.5f, BookShot.ZOOM_MAX),
                                        rotate = (cur.rotate + rotation).coerceIn(-BookShot.ROTATE_MAX, BookShot.ROTATE_MAX),
                                    )
                                }
                            }
                            Box(Modifier.aspectRatio(b.width.toFloat() / b.height).clip(RoundedCornerShape(8.dp))) {
                                Image(
                                    b.asImageBitmap(), "Your book photo", contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize().onSizeChanged { imgW = it.width }.then(gestures)
                                        // Until the new picture is drawn, this one moves with your fingers.
                                        .graphicsLayer {
                                            val was = shotO
                                            if (was != null && !drawing && was.book == o.book && was.format == o.format) {
                                                val (bw, bh) = bookSize(o)
                                                val k = o.zoom / was.zoom
                                                scaleX = k; scaleY = k
                                                rotationZ = o.rotate - was.rotate
                                                val dx = -(o.panX - was.panX) * bw; val dy = -(o.panY - was.panY) * bh
                                                val a = Math.toRadians(o.rotate.toDouble())
                                                translationX = (dx * kotlin.math.cos(a) - dy * kotlin.math.sin(a)).toFloat()
                                                translationY = (dx * kotlin.math.sin(a) + dy * kotlin.math.cos(a)).toFloat()
                                            }
                                        },
                                )
                                // Corner marks, as in a camera's finder, and the flash.
                                Canvas(Modifier.fillMaxSize()) {
                                    val m = 8.dp.toPx(); val l = 16.dp.toPx(); val w = 2.dp.toPx(); val col = Color.White.copy(alpha = 0.8f)
                                    for (corner in 0..3) {
                                        val sx = if (corner % 2 == 0) 1f else -1f; val sy = if (corner < 2) 1f else -1f
                                        val x = if (sx > 0) m else size.width - m; val y = if (sy > 0) m else size.height - m
                                        drawLine(col, Offset(x, y), Offset(x + l * sx, y), w); drawLine(col, Offset(x, y), Offset(x, y + l * sy), w)
                                    }
                                    if (flash.value > 0f) drawRect(Color.White.copy(alpha = flash.value))
                                }
                                // In Light: the sun itself, to drag where the light comes from.
                                if (tab == StudioTab.LIGHT && !drawing && o.light != BookShot.Light.NONE) SunHandle(o) { angle, pos -> o = o.copy(lightAngle = angle, lightPos = pos) }
                                if (live.size > 1) Canvas(Modifier.fillMaxSize()) {
                                    val path = androidx.compose.ui.graphics.Path().apply { moveTo(live[0].x, live[0].y); for (p in live.drop(1)) lineTo(p.x, p.y) }
                                    val col = when (drawTool) { BookShot.Mark.HIGHLIGHTER -> Color(o.markColor.color).copy(alpha = 0.5f); BookShot.Mark.PEN -> Color(o.markColor.color); else -> Color(0xAA55524E) }
                                    drawPath(path, col, style = Stroke(width = if (drawTool == BookShot.Mark.HIGHLIGHTER) 16.dp.toPx() else 2.dp.toPx(), cap = StrokeCap.Round))
                                }
                                androidx.compose.animation.AnimatedVisibility(!moved && !drawing, Modifier.align(Alignment.BottomCenter).padding(10.dp), enter = fadeIn(), exit = fadeOut(tween(400))) {
                                    Text(if (tab == StudioTab.LIGHT) "Drag the sun to move the light" else "Drag to move the book · pinch to zoom · twist to turn", style = CpType.small, color = Color.White,
                                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xAA000000)).padding(horizontal = 10.dp, vertical = 5.dp))
                                }
                                failed?.let { msg ->
                                    Text(msg, style = CpType.small, color = Color.White, modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp)
                                        .clip(RoundedCornerShape(10.dp)).background(Color(0xCC000000)).padding(horizontal = 10.dp, vertical = 6.dp))
                                }
                            }
                        }
                    }
                    // While drawing: the pens, undo and clear, along the bottom of the finder.
                    AnimatedVisibility(drawing) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            ChipKey("✓ Done", true) { drawing = false }
                            for (t in listOf(BookShot.Mark.PEN, BookShot.Mark.PENCIL, BookShot.Mark.HIGHLIGHTER)) ChipKey(t.label, drawTool == t) { drawTool = t }
                            val here = strokes.count { it.book == null || it.book == o.book }
                            if (here > 0) ChipKey("Undo stroke", false) { strokes.indexOfLast { it.book == null || it.book == o.book }.takeIf { it >= 0 }?.let { strokes.removeAt(it); strokesVersion++ } }
                            if (here > 0) ChipKey("Clear", false) { strokes.removeAll { it.book == null || it.book == o.book }; strokesVersion++ }
                        }
                    }
                }
            }
            hint?.let { AnimatedQuiet(it, Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp), color = c.textMid) }

            // The tab's controls, then the tabs along the bottom.
            Box(Modifier.fillMaxWidth().weight(1f)) {
                AnimatedContent(
                    tab,
                    transitionSpec = {
                        val d = if (targetState.ordinal > initialState.ordinal) 1 else -1
                        (slideInHorizontally(spring(dampingRatio = 0.86f, stiffness = 400f)) { it / 4 * d } + fadeIn(tween(200)))
                            .togetherWith(slideOutHorizontally(tween(160)) { -it / 5 * d } + fadeOut(tween(120)))
                    },
                    label = "tab",
                ) { t ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp)) {
                        when (t) {
                            StudioTab.LOOKS -> {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ChipKey("🎲 Shuffle", false) { o = BookShot.surprise(o); mood = null; tick() }
                                    ChipKey("⌖ Centre", false) { o = o.copy(panX = 0f, panY = 0f, zoom = BookShot.DEFAULT_ZOOM, rotate = 1.5f) }
                                    ChipKey("↺ Start over", false) { o = Options(format = o.format); strokes.clear(); strokesVersion++; mood = null }
                                }
                                VSpace(10)
                                // The light by the time of day: a dial you scrub, a click at each step.
                                TimeDial(o.dayTime) { o = BookShot.atTime(o, it) }
                                val moods = remember(base.sectors) { BookShot.moodsFor(base.sectors) }
                                val suited = moods.filter { m -> m.sectors.any { it in base.sectors } }
                                val worlds = moods.filter { it !in suited && !it.everyday }
                                val everyday = moods.filter { it.everyday }
                                for ((title, group) in listOf("For this book" to suited, "Everyday" to everyday, (if (suited.isEmpty()) "Worlds" else "More worlds") to worlds)) {
                                    if (group.isEmpty()) continue
                                    DeviceLabel(title, color = c.quiet, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                                    FilmStrip {
                                        for (m in group) FilmFrame(m.name, Color(m.from), Color(m.to), mood == m.name) { o = m.apply(o); mood = m.name; tick() }
                                    }
                                }
                            }
                            StudioTab.LIGHT -> {
                                Pills(BookShot.Light.entries, o.light, { it.label }) { o = o.copy(light = it) }
                                if (o.light != BookShot.Light.NONE) {
                                    VSpace(10)
                                    LightPad(o) { angle, pos -> o = o.copy(lightAngle = angle, lightPos = pos) }
                                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        DeviceLabel(lightFrom(o.lightAngle, o.lightPos), color = c.accent, modifier = Modifier.weight(1f))
                                        ChipKey("Centre", false) { o = o.copy(lightAngle = 0f, lightPos = 0f) }
                                    }
                                    Group("Colour")
                                    Pills(BookShot.Tint.entries, o.tint, { it.label }) { o = o.copy(tint = it) }
                                    Dial("Strength", o.strength, "Faint", "Strong") { o = o.copy(strength = it) }
                                    Dial("Softness", o.softness, "Crisp", "Soft") { o = o.copy(softness = it) }
                                    Dial("Warmth", o.warmth, "Cool daylight", "Warm") { o = o.copy(warmth = it) }
                                    if (o.light in BEAMS) Dial("Beam width", o.beamWidth, "Narrow", "Wide") { o = o.copy(beamWidth = it) }
                                    Dial("Haze", o.haze, "Clear air", "Hazy") { o = o.copy(haze = it) }
                                    if (o.haze > 0.05f && o.tiltDeg < 12f) Quiet("Tilt the camera to see more of the light in the air.", color = c.faint)
                                }
                                Group("Shadow")
                                Dial("Length", o.shadowLength, "Short", "Long") { o = o.copy(shadowLength = it) }
                                Dial("Softness", o.shadowSoft, "Hard", "Soft") { o = o.copy(shadowSoft = it) }
                                Dial("Darkness", o.shadowDark, "Light", "Dark") { o = o.copy(shadowDark = it) }
                                Group("Finish")
                                Dial("Vignette", o.vignette, "None", "Heavy") { o = o.copy(vignette = it) }
                                Group("In the air")
                                Pills(BookShot.Air.entries, o.air, { it.label }) { o = o.copy(air = it) }
                                VSpace(10)
                                ChipKey("↺ Reset light", false) {
                                    val d = Options()
                                    o = o.copy(light = d.light, tint = d.tint, strength = d.strength, softness = d.softness, warmth = d.warmth, lightAngle = d.lightAngle, lightPos = d.lightPos,
                                        beamWidth = d.beamWidth, haze = d.haze, shadowLength = d.shadowLength, shadowSoft = d.shadowSoft, shadowDark = d.shadowDark, vignette = d.vignette, air = d.air)
                                }
                            }
                            StudioTab.CAMERA -> {
                                Pills(BookShot.Angle.entries, o.angle, { it.label }) { o = o.copy(angle = it, tilt = -1f) }
                                Dial("Tilt", o.tiltDeg / BookShot.TILT_MAX, "Overhead", "Low", "${o.tiltDeg.roundToInt()}°") { o = o.copy(tilt = it * BookShot.TILT_MAX) }
                                Dial("Zoom", (o.zoom - 0.5f) / (BookShot.ZOOM_MAX - 0.5f), "Far", "Close", String.format(java.util.Locale.US, "%.1f×", o.zoom)) { o = o.copy(zoom = 0.5f + it * (BookShot.ZOOM_MAX - 0.5f)) }
                                Dial("Rotate", (o.rotate + BookShot.ROTATE_MAX) / (2 * BookShot.ROTATE_MAX), "Left", "Right", "${o.rotate.roundToInt()}°") { o = o.copy(rotate = ((it * 2f - 1f) * BookShot.ROTATE_MAX).let { r -> if (kotlin.math.abs(r) < 2f) 0f else r }) }
                                Dial("Focus blur", o.focus, "All sharp", "Dreamy") { o = o.copy(focus = it) }
                                Dial("Exposure", (o.exposure + 1f) / 2f, "Darker", "Brighter", (if (o.exposure > 0.005f) "+" else "") + String.format(java.util.Locale.US, "%.1f", o.exposure)) { o = o.copy(exposure = it * 2f - 1f) }
                                Dial("Film grain", o.filmGrain, "Clean", "Grainy") { o = o.copy(filmGrain = it) }
                                VSpace(10)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ChipKey("⌖ Centre", false) { o = o.copy(panX = 0f, panY = 0f, zoom = BookShot.DEFAULT_ZOOM, rotate = 1.5f) }
                                    ChipKey("↺ Reset camera", false) { val d = Options(); o = o.copy(angle = d.angle, tilt = -1f, zoom = d.zoom, rotate = d.rotate, focus = d.focus, exposure = 0f, filmGrain = d.filmGrain, panX = 0f, panY = 0f) }
                                }
                            }
                            StudioTab.BOOK -> {
                                Pills(BookShot.Book.entries, o.book, { it.label }) { o = o.copy(book = it, panX = 0f, panY = 0f) }
                                if (o.book == BookShot.Book.PRINTED) {
                                    Group("The card")
                                    Segmented(listOf(false, true), o.cardDark, { if (it) "Dark" else "Light" }, onPick = { o = o.copy(cardDark = it) })
                                    VSpace(8)
                                    Segmented(BookShot.Finish.entries, o.finish, { it.label }, onPick = { o = o.copy(finish = it) })
                                    ToggleRow("Coffee ring", "Where a cup stood on it.", o.coffeeRing) { o = o.copy(coffeeRing = it) }
                                }
                                if (o.book == BookShot.Book.OPEN) {
                                    Group("Quote on")
                                    Segmented(BookShot.Side.entries, o.side, { it.label }, onPick = { o = o.copy(side = it) })
                                }
                                if (o.book == BookShot.Book.OPEN || o.book == BookShot.Book.PAGE) {
                                    Group("Shape")
                                    if (o.book == BookShot.Book.OPEN || cover != null) Dial("Close the book", o.closeBook, "Wide open", if (cover != null) "Shut" else "Half shut",
                                        if (cover != null && o.closeBook >= BookShot.CLOSED_AT) "Shut" else "${(o.closeBook * 60).roundToInt()}°") { o = o.copy(closeBook = it) }
                                    if (cover != null) Quiet("Close it all the way to show its cover.", color = c.faint)
                                    Dial("Curve into the spine", o.spineCurve / 1.5f, "Flat", "Deep") { o = o.copy(spineCurve = it * 1.5f) }
                                    Dial("Left page curl", (o.leftCurl + 1f) / 2f, "Down", "Up", curlShown(o.leftCurl)) { o = o.copy(leftCurl = snapZero(it * 2f - 1f)) }
                                    Dial("Right page curl", (o.rightCurl + 1f) / 2f, "Down", "Up", curlShown(o.rightCurl)) { o = o.copy(rightCurl = snapZero(it * 2f - 1f)) }
                                }
                                Group("Paper")
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    for (p in BookShot.Paper.entries) Dot(Color(p.color), p.label, p == o.paper) { o = o.copy(paper = p) }
                                }
                                Dial("Show-through", o.show, "None", "Thin paper") { o = o.copy(show = it) }
                                Dial("Paper texture", o.grain, "Smooth", "Rough") { o = o.copy(grain = it) }
                                Group("On the page")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PillButton(if (plate == null) "Add a photo" else "Change photo", { pickPlate.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
                                    if (plate != null) PillButton("Remove", { plate = null })
                                }
                                Quiet(if (o.book == BookShot.Book.OPEN) "Printed on the facing page, as a plate in a book." else "Tucked on the page as a small print.", color = c.faint)
                                ToggleRow("Ribbon bookmark", "A satin ribbon lying down the page.", o.ribbon) { o = o.copy(ribbon = it) }
                                ToggleRow("Pressed leaf", "A dried leaf kept between the pages.", o.leaf) { o = o.copy(leaf = it) }
                                ToggleRow("Dog-ear", "The top corner turned down.", o.dogEar) { o = o.copy(dogEar = it) }
                                Group("My book")
                                ToggleRow("Its length and your place", "As thick as the book is, open where your passage is.", o.myBook) { o = o.copy(myBook = it) }
                                if (cover != null) Quiet("Its cover shows when you close the book all the way (Shape › Close the book), and colours the boards with From my cover.", color = c.faint)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                                    PillButton(if (cover == null) "Pick a picture of its cover" else "Use another picture", { pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
                                }
                                if (o.book == BookShot.Book.OPEN || o.book == BookShot.Book.PAGE) {
                                    Group("Wear")
                                    ToggleRow("Foxing", "Brown age spots, thickest toward the edges.", o.foxing) { o = o.copy(foxing = it) }
                                    ToggleRow("Coffee ring", "Where a cup stood on the page.", o.coffeeRing) { o = o.copy(coffeeRing = it) }
                                    ToggleRow("Sticky tabs", "Page flags sticking out of the edge.", o.tabs) { o = o.copy(tabs = it) }
                                    Group("Cover")
                                    Pills(BookShot.Cloth.entries, o.cloth, { it.label }) { o = o.copy(cloth = it) }
                                    Dial("Cover round the pages", o.coverRound, "None", "Full") { o = o.copy(coverRound = it) }
                                }
                            }
                            StudioTab.TEXT -> {
                                // The real page: photograph it (e-reader or paper) or pick a screenshot. (Not for a note on its own.)
                                if (!base.standalone) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface).border(1.dp, c.divider, RoundedCornerShape(14.dp)).padding(12.dp)) {
                                    Text(if (found != null) "✓ The page's real text is around your passage" else "Show the real page around it", style = CpType.bodyStrong, color = c.text)
                                    Quiet(
                                        if (found != null) "Read off your photo of the page. Take another if it's not quite right."
                                        else "Photograph the page on your e-reader (or physical book), or choose a photo or screenshot of it from your gallery. The text is read on your phone and your passage found in it.",
                                        color = c.faint,
                                    )
                                    VSpace(8)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PillButton(if (reading) "Reading…" else "Photograph the page", {
                                            if (!reading) { val p = PageScanner.newPhoto(context); pageFile = p; runCatching { takePage.launch(p.second) } }
                                        })
                                        PillButton("From gallery", { if (!reading) pickPage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
                                        if (found != null) PillButton("Remove", { page = null; onPageText(null) })
                                    }
                                    said?.let { VSpace(6); Text(it, style = CpType.small, color = c.textMid) }
                                }
                                if (!base.standalone) {
                                    VSpace(10)
                                    Pills(BookShot.Mode.entries, o.mode, { it.label }) { o = o.copy(mode = it) }
                                    Quiet(
                                        if (o.mode != BookShot.Mode.QUOTE && found == null && base.others.isEmpty()) "No page text yet: photograph the page above, or it shows your passage on its own."
                                        else if (o.mode != BookShot.Mode.QUOTE && found == null) "Until you photograph the page, its text is your other highlights from this book."
                                        else o.mode.hint,
                                        color = c.faint,
                                    )
                                }
                                Group("Typeface")
                                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (fc in BookShot.Face.entries) {
                                        val on = fc == o.face
                                        Key({ if (!on) { o = o.copy(face = fc); tick() } }, Modifier.size(width = 70.dp, height = 70.dp), kind = KeyKind.PLAIN, shape = RoundedCornerShape(14.dp), ledge = if (on) 1.dp else 3.dp, role = Role.RadioButton, label = fc.label) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text("Ag", style = TextStyle(fontFamily = FontFamily(Font(fc.res)), fontSize = 24.sp, color = if (on) c.text else c.textMid))
                                                Text(fc.label.uppercase(), style = CpType.mono.copy(fontSize = 8.5.sp), color = if (on) c.accent else c.quiet, maxLines = 1)
                                                Spacer(Modifier.height(4.dp))
                                                GlowBar(on, width = 20.dp)
                                            }
                                        }
                                    }
                                }
                                Dial("Size", (o.size - 0.75f) / 0.65f, "Small", "Large", "${(o.size * 100).toInt()}%") { o = o.copy(size = 0.75f + it * 0.65f) }
                                Dial("Line spacing", (o.spacing - 1.2f) / 0.6f, "Tight", "Airy", String.format(java.util.Locale.US, "%.2f", o.spacing)) { o = o.copy(spacing = 1.2f + it * 0.6f) }
                                Group("Ink")
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    for (i in BookShot.Ink.entries) Dot(Color(i.color), null, i == o.ink) { o = o.copy(ink = i) }
                                    Box(Modifier.weight(1f))
                                    Text("Italic", style = CpType.label, color = c.textMid)
                                    CpToggle(o.italic, { o = o.copy(italic = it) }, "Italic quote")
                                }
                                Group("Book title")
                                Segmented(BookShot.Head.entries, o.head, { it.label }, onPick = { o = o.copy(head = it) })
                                if (o.head != BookShot.Head.OFF) Dial("Spacing", o.headSpace, "Close", "Roomy") { o = o.copy(headSpace = it) }
                                Group("Margins")
                                Dial("Page sides", o.margins, "Narrow", "Wide") { o = o.copy(margins = it) }
                                ToggleRow("${io.github.prithirajn.readync.Edition.name} mark", "A small mark in the corner of the picture.", showMark) { showMark = it }
                            }
                            StudioTab.INK -> {
                                Segmented(listOf(false, true), drawing, { if (it) "Draw by hand" else "Marks" }, onPick = { drawing = it })
                                VSpace(10)
                                val spans = o.marks.ifEmpty { listOf(BookShot.MarkSpan(o.mark, o.markColor)) }
                                val sel = markSel.coerceIn(0, spans.size - 1)
                                fun setSpans(l: List<BookShot.MarkSpan>) {
                                    o = o.copy(marks = if (l.size == 1 && l[0].whole) emptyList() else l, mark = l[0].tool, markColor = l[0].color)
                                }
                                fun setCur(sp: BookShot.MarkSpan) = setSpans(spans.toMutableList().also { it[sel] = sp })
                                val cur = spans[sel]
                                // Several marks, each its own tool and colour over its own words.
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (i in spans.indices) ChipKey("Mark ${i + 1}", i == sel) { markSel = i; pickFrom = null }
                                    if (!base.standalone && spans.size < 6) ChipKey("+ Add mark", false) {
                                        val used = spans.map { it.color }.toSet()
                                        val col = BookShot.MarkColor.entries.firstOrNull { it !in used } ?: BookShot.MarkColor.entries.first()
                                        setSpans(spans + BookShot.MarkSpan(BookShot.Mark.HIGHLIGHTER, col, 0, 0)); markSel = spans.size; pickFrom = null
                                    }
                                    if (spans.size > 1) ChipKey("Remove mark ${sel + 1}", false) { setSpans(spans.filterIndexed { i, _ -> i != sel }); markSel = (sel - 1).coerceAtLeast(0); pickFrom = null }
                                }
                                VSpace(10)
                                Pills(BookShot.Mark.entries, cur.tool, { it.label }) { setCur(cur.copy(tool = it)) }
                                Quiet(markHint(cur.tool), color = c.faint)
                                VSpace(8)
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    for (m in BookShot.MarkColor.entries) Dot(Color(m.color), null, m == cur.color) { setCur(cur.copy(color = m)) }
                                }
                                if (!base.standalone && quoteWords.isNotEmpty() && cur.tool != BookShot.Mark.NONE) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)) {
                                        DeviceLabel("Words for mark ${sel + 1}", color = c.quiet, modifier = Modifier.weight(1f))
                                        ChipKey("Whole quote", cur.whole) { setCur(cur.copy(from = -1, to = -1)); pickFrom = null }
                                    }
                                    Quiet(if (pickFrom != null) "Now tap the last word." else "Tap the first word, then the last.", color = c.faint)
                                    VSpace(6)
                                    WordPicker(quoteWords, spans, sel, pickFrom) { i ->
                                        val from = pickFrom
                                        if (from == null) { pickFrom = i; setCur(cur.copy(from = i, to = i)) }
                                        else { setCur(cur.copy(from = minOf(from, i), to = maxOf(from, i))); pickFrom = null }
                                        Haptics.tick(view)
                                    }
                                }
                                if (drawing) Quiet("Draw on the page in the picture; your strokes bend with the paper.", color = c.faint)
                                Group("Margin note")
                                if (!base.standalone) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("Your note on the page", style = CpType.body, color = c.text, modifier = Modifier.weight(1f))
                                        CpToggle(noteOn, { noteOn = it }, "Your note on the page")
                                    }
                                    VSpace(6)
                                }
                                OutlinedTextField(
                                    value = noteText, onValueChange = { noteText = it.take(600); if (!base.standalone && it.isNotBlank()) noteOn = true },
                                    label = { Text(if (base.standalone) "Your note" else "Note for this picture") },
                                    modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5,
                                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.divider, focusedTextColor = c.text, unfocusedTextColor = c.text),
                                )
                                Quiet(
                                    if (base.standalone) "A note on its own goes on a notes page, as at the back of a book. Changes here are for this picture only."
                                    else "Changes here are for this picture only; your highlight keeps its note.",
                                    color = c.faint,
                                )
                                VSpace(8)
                                Pills(BookShot.NoteStyle.entries, o.noteStyle, { it.label }) { o = o.copy(noteStyle = it) }
                                if (!base.standalone && o.noteStyle != BookShot.NoteStyle.STICKY && o.book != BookShot.Book.CARD) {
                                    VSpace(10)
                                    Text("Where it goes", style = CpType.small, color = c.textMid)
                                    VSpace(4)
                                    Pills(BookShot.NotePlace.entries, o.notePlace, { it.label }) { o = o.copy(notePlace = it) }
                                    ToggleRow(
                                        "Bracket and arrow",
                                        if (o.notePlace == BookShot.NotePlace.UNDER) "Not needed with the note right under the passage." else "A bracket beside the passage, with an arrow to your note.",
                                        o.noteLink,
                                    ) { o = o.copy(noteLink = it) }
                                }
                                if (o.noteStyle == BookShot.NoteStyle.PEN || o.noteStyle == BookShot.NoteStyle.STICKY) {
                                    VSpace(8)
                                    Text(if (o.noteStyle == BookShot.NoteStyle.STICKY) "Sticky note colour" else "Pen colour", style = CpType.small, color = c.textMid)
                                    VSpace(4)
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        for (m in BookShot.MarkColor.entries) Dot(Color(m.color), null, m == o.markColor) { o = o.copy(markColor = m) }
                                    }
                                }
                                Dial("Note size", (o.noteSize - 0.6f) / 1f, "Small", "Large", "${(o.noteSize * 100).roundToInt()}%") { o = o.copy(noteSize = 0.6f + it) }
                                Dial("Note angle", (o.noteAngle + 15f) / 30f, "Left", "Right", "${o.noteAngle.roundToInt()}°") { o = o.copy(noteAngle = it * 30f - 15f) }
                            }
                            StudioTab.DESK -> {
                                Group("Surface", top = 0)
                                Pills(BookShot.Desk.entries, o.desk, { it.label }) {
                                    if (it == BookShot.Desk.PHOTO && photo == null) pickBackground.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    else o = o.copy(desk = it)
                                }
                                Group("Background")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PillButton("Take photo", {
                                        val p = PageScanner.newPhoto(context)
                                        shotFile = p
                                        runCatching { takeBackground.launch(p.second) }
                                    })
                                    PillButton("Upload", { pickBackground.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
                                }
                                if (o.desk == BookShot.Desk.PHOTO) Dial("Photo blur", o.photoBlur, "Sharp", "Soft") { o = o.copy(photoBlur = it) }
                                VSpace(10)
                                Pills(BookShot.Room.entries.filter { it != BookShot.Room.PHOTO || photo != null }, o.room, { it.label }) { o = o.copy(room = it) }
                                if (o.room != BookShot.Room.NONE) {
                                    Dial("Room in view", o.roomView, "A sliver", "Lots") { o = o.copy(roomView = it) }
                                    Dial("Blur", o.roomBlur, "Sharp", "Soft") { o = o.copy(roomBlur = it) }
                                    if (o.tiltDeg < 12f) Quiet("Tilt the camera to see more of the room.", color = c.faint)
                                }
                            }
                        }
                        VSpace(16)
                    }
                }
            }
            TabBar(tab) { tab = it }
        }
      }
    }
}

/** The editor's seven tabs, each a glyph and a name. */
private enum class StudioTab(val label: String, val glyph: String) {
    LOOKS("Looks", "✦"), LIGHT("Light", "☀"), CAMERA("Camera", "◎"), BOOK("Book", "▤"), TEXT("Text", "Aa"), INK("Ink", "✎"), DESK("Desk", "▦"),
}

/** The lights whose beam can be wider or narrower. */
private val BEAMS = setOf(BookShot.Light.SUNBEAM, BookShot.Light.BLINDS, BookShot.Light.WINDOW, BookShot.Light.LEAVES, BookShot.Light.FLASH, BookShot.Light.DAYLIGHT)

private fun snapZero(v: Float) = if (kotlin.math.abs(v) < 0.06f) 0f else v
private fun curlShown(v: Float) = if (v == 0f) "Flat" else (if (v > 0) "↑ " else "↓ ") + "${(kotlin.math.abs(v) * 100).roundToInt()}"

private fun markHint(m: BookShot.Mark) = when (m) {
    BookShot.Mark.HIGHLIGHTER -> "A highlighter pen across the passage, a little uneven as by hand."
    BookShot.Mark.PEN -> "Underlined in pen."
    BookShot.Mark.PENCIL -> "Underlined lightly in pencil."
    else -> "No marks on the passage."
}

/** Where the light comes from, in words: "From top left", "From the right"… */
private fun lightFrom(angle: Float, pos: Float): String {
    val h = when { angle < -25f -> "left"; angle > 25f -> "right"; else -> "" }
    val v = when { pos < -0.3f -> "top"; pos > 0.3f -> "bottom"; else -> "" }
    return when {
        h.isEmpty() && v.isEmpty() -> "From straight above"
        h.isEmpty() -> "From the $v"
        v.isEmpty() -> "From the $h"
        else -> "From $v $h"
    }
}

/**
 * The passage as words to tap: each word tinted by the marks over it, the one you're setting
 * outlined, the first word you picked (waiting for the last) underlined.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun WordPicker(words: List<String>, spans: List<BookShot.MarkSpan>, sel: Int, pickFrom: Int?, onTap: (Int) -> Unit) {
    val c = Cp.colors
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF4EEE2)).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for ((i, w) in words.withIndex()) {
            val over = spans.withIndex().filter { (_, sp) -> sp.tool != BookShot.Mark.NONE && (sp.whole || i in sp.from..sp.to) }
            val top = over.lastOrNull()?.value
            val mine = over.any { it.index == sel }
            Text(
                w, style = CpType.body.copy(fontSize = 15.sp), color = Color(0xFF231E18),
                modifier = Modifier.clip(RoundedCornerShape(4.dp))
                    .background(if (top != null && top.tool == BookShot.Mark.HIGHLIGHTER) Color(top.color.color).copy(alpha = 0.55f) else Color.Transparent)
                    .then(if (mine) Modifier.border(1.5.dp, c.accent, RoundedCornerShape(4.dp)) else Modifier)
                    .drawBehind {
                        if (top != null && top.tool != BookShot.Mark.HIGHLIGHTER) drawLine(if (top.tool == BookShot.Mark.PEN) Color(top.color.color) else Color(0xFF77746C), Offset(0f, size.height - 2f), Offset(size.width, size.height - 2f), 2f)
                        if (pickFrom == i) drawLine(c.accent, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 4f)
                    }
                    .clickable(role = Role.Button, onClickLabel = w) { onTap(i) }
                    .padding(horizontal = 3.dp, vertical = 1.dp),
            )
        }
    }
}

/** A small heading over a group of controls. */
@Composable
private fun Group(text: String, top: Int = 16) {
    DeviceLabel(text, color = Cp.colors.quiet, modifier = Modifier.padding(top = top.dp, bottom = 6.dp))
}

/** A setting you turn on or off: its name, a line on what it does, and the switch. */
@Composable
private fun ToggleRow(title: String, line: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = Cp.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = CpType.body, color = c.text)
            Text(line, style = CpType.small, color = c.faint)
        }
        CpToggle(on, onChange, title)
    }
}

/** A key with a symbol on it, for undo and redo; dim when there's nothing to do. */
@Composable
private fun SmallKey(symbol: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    val c = Cp.colors
    Key({ if (enabled) onClick() }, Modifier.size(38.dp).graphicsLayer { alpha = if (enabled) 1f else 0.35f }, shape = RoundedCornerShape(12.dp), ledge = 2.dp, label = label) {
        Text(symbol, style = CpType.section.copy(fontSize = 18.sp), color = c.text)
    }
}

/** A tiny pill in the finder's status line: Save, Copy, full screen. */
@Composable
private fun MiniKey(text: String, enabled: Boolean, label: String = text, onClick: () -> Unit) {
    val c = Cp.colors
    Text(
        text, style = CpType.mono.copy(fontSize = 11.sp), color = if (enabled) c.screenText else c.screenDim,
        modifier = Modifier.clip(CpShapes.pill).border(1.dp, c.screenDim.copy(alpha = 0.5f), CpShapes.pill)
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button) { onClick() }
            .padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

/** The tabs along the bottom: a glyph over each name, the chosen one lit with a light under it. */
@Composable
private fun TabBar(selected: StudioTab, onPick: (StudioTab) -> Unit) {
    val c = Cp.colors
    val view = LocalView.current
    Row(
        Modifier.fillMaxWidth().background(c.screen).padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        for (t in StudioTab.entries) {
            val on = t == selected
            val col by animateColorAsState(if (on) c.accent else c.screenDim, tween(180), label = "tabCol")
            Column(
                Modifier.weight(1f).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, role = Role.Tab, onClickLabel = t.label) {
                    if (!on) { Haptics.tick(view); onPick(t) }
                }.padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(t.glyph, style = CpType.section.copy(fontSize = 17.sp), color = col)
                Text(t.label.uppercase(), style = CpType.mono.copy(fontSize = 9.sp, letterSpacing = 0.6.sp), color = col, maxLines = 1)
                Spacer(Modifier.height(4.dp))
                Led(on, size = 4.dp)
            }
        }
    }
}

/**
 * The sun over the picture, in Light: drag it and the light follows. Across sets the slant of the
 * shadows, up and down where they fall (the same as the little pad below).
 */
@Composable
private fun SunHandle(o: Options, onChange: (Float, Float) -> Unit) {
    val cur by rememberUpdatedState(o)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val fx = (change.position.x / w).coerceIn(0f, 1f); val fy = (change.position.y / h).coerceIn(0f, 1f)
                    onChange(fx * 180f - 90f, fy * 2f - 1f)
                }
            },
        ) {
            val p = Offset((cur.lightAngle + 90f) / 180f * size.width, (cur.lightPos + 1f) / 2f * size.height)
            drawCircle(Color(0x55FFD27A), radius = 26.dp.toPx(), center = p)
            for (k in 0 until 8) {
                val a = k * Math.PI / 4
                val r1 = 15.dp.toPx(); val r2 = 21.dp.toPx()
                drawLine(Color(0xFFFFC14D), Offset(p.x + (kotlin.math.cos(a) * r1).toFloat(), p.y + (kotlin.math.sin(a) * r1).toFloat()), Offset(p.x + (kotlin.math.cos(a) * r2).toFloat(), p.y + (kotlin.math.sin(a) * r2).toFloat()), 2.5.dp.toPx(), cap = StrokeCap.Round)
            }
            drawCircle(Color(0xFFFFB347), radius = 11.dp.toPx(), center = p)
            drawCircle(Color.White, radius = 11.dp.toPx(), center = p, style = Stroke(2.dp.toPx()))
        }
    }
}

/**
 * A picture from [uri] at most about 1600px across (big enough for the photo, small enough not to
 * run out of memory), turned upright when the camera saved it on its side. Null when it can't be read.
 */
private fun loadUpright(context: android.content.Context, uri: Uri): Bitmap? = runCatching {
    val r = context.contentResolver
    val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    r.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return@runCatching null
    var sample = 1
    while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= 1600) sample *= 2
    val b = r.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return@runCatching null
    val turn = runCatching {
        r.openInputStream(uri)?.use { s ->
            when (android.media.ExifInterface(s).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
    }.getOrDefault(0f)
    if (turn == 0f) b
    else android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(turn) }, true).also { if (it !== b) b.recycle() }
}.getOrNull()

private fun timeName(t: Float) = when {
    t < 0.15f -> "Dawn"
    t < 0.35f -> "Morning"
    t < 0.6f -> "Midday"
    t < 0.78f -> "Afternoon"
    t < 0.9f -> "Golden hour"
    else -> "Night, by lamp"
}

/** A tool key under the finder: a symbol on a dark key, its name under it. */
@Composable
private fun ToolKey(symbol: String, label: String, onClick: () -> Unit) {
    val c = Cp.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Key(onClick, Modifier.size(width = 50.dp, height = 48.dp), shape = RoundedCornerShape(15.dp), label = label) {
            Text(symbol, style = CpType.section.copy(fontSize = 18.sp), color = c.text)
        }
        Spacer(Modifier.height(5.dp))
        DeviceLabel(label, color = c.quiet)
    }
}

/**
 * The shutter: an orange dome in a recessed ring. It sinks and glows under your finger and goes
 * off with a firm click: it shares the picture.
 */
@Composable
private fun Shutter(enabled: Boolean, onClick: () -> Unit) {
    val c = Cp.colors
    val view = LocalView.current
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    LaunchedEffect(pressed) { if (pressed && enabled) Haptics.press(view) }
    val sink by animateFloatAsState(if (pressed) 0.9f else 1f, spring(dampingRatio = 0.45f, stiffness = 650f), label = "shutter")
    val glow by animateFloatAsState(if (pressed) 1f else 0.45f, tween(160), label = "shutterGlow")
    Box(
        Modifier.size(78.dp).clip(CircleShape).background(Color.Black)
            .drawBehind { drawCircle(Brush.verticalGradient(listOf(Color.Black, Color(0xFF1A1917))), radius = size.minDimension / 2 - 2.dp.toPx()) }
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClickLabel = "Share") { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(62.dp)
                .graphicsLayer { scaleX = sink; scaleY = sink; alpha = if (enabled) 1f else 0.4f }
                .drawBehind { drawCircle(c.accent.copy(alpha = 0.35f * glow), radius = size.minDimension * 0.62f) }
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(lerpColor(c.accent, Color.White, 0.4f), c.accent, lerpColor(c.accent, Color.Black, 0.18f)), center = Offset(70f, 55f), radius = 160f)),
            contentAlignment = Alignment.Center,
        ) { Text("Share", style = CpType.label, color = Color.White) }
    }
}

/** A small key with words on it: orange when it's the chosen one (or [on]), plain otherwise. */
@Composable
private fun ChipKey(text: String, on: Boolean, plainWhenOff: Boolean = true, onClick: () -> Unit) {
    val kind = if (on) KeyKind.SIGNAL else KeyKind.PLAIN
    Key(onClick, Modifier.height(36.dp), kind = kind, shape = CpShapes.pill, ledge = 2.dp, role = Role.RadioButton, label = text) {
        Text(text, style = CpType.label, color = keyText(kind), modifier = Modifier.padding(horizontal = 14.dp), maxLines = 1)
    }
}

/** The picture's shape as three little frames in a recessed strip; a key slides under the chosen one. */
@Composable
private fun FormatPicker(selected: BookShot.Format, onPick: (BookShot.Format) -> Unit) {
    val c = Cp.colors
    val view = LocalView.current
    val all = BookShot.Format.entries
    val at by animateFloatAsState(all.indexOf(selected).toFloat(), spring(dampingRatio = 0.7f, stiffness = 520f), label = "fmtAt")
    Box(Modifier.clip(RoundedCornerShape(12.dp)).background(c.screen).padding(3.dp)) {
        Box(Modifier.size(36.dp, 32.dp).graphicsLayer { translationX = at * (36.dp.toPx() + 2.dp.toPx()) }.clip(RoundedCornerShape(9.dp)).background(c.keyTop))
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (f in all) {
                val on = f == selected
                val edge by animateColorAsState(if (on) c.accent else c.faint, tween(180), label = "fmtEdge")
                Box(
                    Modifier.size(36.dp, 32.dp).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, role = Role.RadioButton, onClickLabel = f.label) {
                        if (!on) { Haptics.tick(view); onPick(f) }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.height(18.dp).aspectRatio(f.w.toFloat() / f.h).border(1.6.dp, edge, RoundedCornerShape(2.dp)))
                }
            }
        }
    }
}

/**
 * The time of day as a dial: a ruler of ticks under a fixed orange needle, dragged sideways, with a
 * click at each step and the time's name in pixel type. A tap on either side steps it along.
 */
@Composable
private fun TimeDial(value: Float, onChange: (Float) -> Unit) {
    val c = Cp.colors
    val view = LocalView.current
    val current by rememberUpdatedState(value)
    val steps = 24
    var lastStep by remember { mutableStateOf((value * steps).roundToInt()) }
    fun set(v: Float) {
        val nv = v.coerceIn(0f, 1f)
        val st = (nv * steps).roundToInt()
        if (st != lastStep) { lastStep = st; Haptics.tick(view) }
        onChange(nv)
    }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().height(40.dp)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { ch, dx -> ch.consume(); set(current - dx / (size.width * 1.4f)) }
                }
                .pointerInput(Unit) {
                    detectTapGestures { p -> set(current + if (p.x < size.width / 2) -1f / steps else 1f / steps) }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val span = size.width * 1.4f
                val cx = size.width / 2
                // The sky across the day, faint behind the ticks.
                val sky = listOf(Color(0xFFFFB7A0), Color(0xFFFFE2A8), Color(0xFFFFF4D6), Color(0xFFFFCF7A), Color(0xFFFF8A5C), Color(0xFF2B3566))
                drawRect(Brush.horizontalGradient(sky.map { it.copy(alpha = 0.16f) }, startX = cx - current * span, endX = cx + (1f - current) * span), size = androidx.compose.ui.geometry.Size(size.width, size.height * 0.62f))
                for (i in 0..steps) {
                    val x = cx + (i.toFloat() / steps - current) * span
                    if (x < -4f || x > size.width + 4f) continue
                    val fade = 1f - (kotlin.math.abs(x - cx) / cx).coerceIn(0f, 1f)
                    val major = i % 4 == 0
                    val h = if (major) size.height * 0.5f else size.height * 0.26f
                    drawLine(c.textMid.copy(alpha = 0.25f + 0.65f * fade), Offset(x, size.height * 0.56f - h), Offset(x, size.height * 0.56f), if (major) 2.dp.toPx() else 1.2.dp.toPx())
                }
                // The needle.
                drawCircle(c.accent.copy(alpha = 0.25f), 9.dp.toPx(), Offset(cx, size.height * 0.3f))
                drawLine(c.accent, Offset(cx, 0f), Offset(cx, size.height * 0.62f), 3.dp.toPx(), cap = StrokeCap.Round)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            DeviceLabel("Dawn", color = c.faint)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                AnimatedContent(timeName(value), transitionSpec = { (fadeIn(tween(160)) + slideInVertically { it / 2 }) togetherWith (fadeOut(tween(100)) + slideOutVertically { -it / 2 }) }, label = "timeName") { t ->
                    Text(t.uppercase(), style = CpType.screenSmall.copy(fontFamily = Pixel, fontSize = 17.sp), color = c.accent)
                }
            }
            DeviceLabel("Night", color = c.faint)
        }
    }
}

/** A strip of film: sprocket holes along both edges, frames in between, scrolling sideways. */
@Composable
private fun FilmStrip(content: @Composable () -> Unit) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().background(Color.Black)
            .drawBehind {
                val hole = 6.dp.toPx(); val gap = 6.dp.toPx(); val hh = 4.dp.toPx()
                var x = 0f
                while (x < size.width) {
                    drawRoundRect(c.keyTop, Offset(x, 3.dp.toPx()), androidx.compose.ui.geometry.Size(hole, hh), androidx.compose.ui.geometry.CornerRadius(1.5f))
                    drawRoundRect(c.keyTop, Offset(x, size.height - 3.dp.toPx() - hh), androidx.compose.ui.geometry.Size(hole, hh), androidx.compose.ui.geometry.CornerRadius(1.5f))
                    x += hole + gap
                }
            }
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/** One mood on the film: its colours as a frame, its name under it; outlined in orange when chosen. */
@Composable
private fun FilmFrame(name: String, from: Color, to: Color, on: Boolean, onClick: () -> Unit) {
    val c = Cp.colors
    val ring by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 500f), label = "frameRing")
    Column(Modifier.width(80.dp).bouncyClickable(RoundedCornerShape(6.dp), pressedScale = 0.94f, onClickLabel = name) { onClick() }) {
        Box(
            Modifier.fillMaxWidth().height(52.dp)
                .drawBehind {
                    if (ring > 0f) drawRoundRect(c.accent.copy(alpha = ring), Offset(-3.dp.toPx(), -3.dp.toPx()), androidx.compose.ui.geometry.Size(size.width + 6.dp.toPx(), size.height + 6.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()), style = Stroke(2.dp.toPx() * ring))
                }
                .clip(RoundedCornerShape(4.dp))
                .background(Brush.linearGradient(listOf(from, to))),
        )
        Text(name.uppercase(), style = CpType.mono.copy(fontSize = 9.sp), color = if (on) c.accent else c.quiet, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
    }
}

/** The settings as camera modes: names in a row, the chosen one bright with a light under it. */
@Composable
private fun ModeDial(modes: List<String>, selected: String, label: (String) -> String, onPick: (String) -> Unit) {
    val c = Cp.colors
    val view = LocalView.current
    val scroll = rememberScrollState()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        for (m in modes) {
            val on = m == selected
            val col by animateColorAsState(if (on) c.text else c.faint, tween(180), label = "modeCol")
            Column(
                Modifier.clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, role = Role.Tab, onClickLabel = label(m)) {
                    if (!on) { Haptics.tick(view); onPick(m) }
                }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(label(m).uppercase(), style = CpType.mono.copy(fontSize = 11.5.sp, letterSpacing = 1.sp), color = col)
                Spacer(Modifier.height(6.dp))
                Led(on, size = 5.dp)
            }
        }
    }
}

/** Choices: three or fewer as a sliding strip, more as a scrolling row of keys (orange for the chosen one). */
@Composable
private fun <T> Pills(items: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    if (items.size <= 3) {
        Segmented(items, selected, label, onPick)
        return
    }
    val view = LocalView.current
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (it in items) ChipKey(label(it), it == selected) { if (it != selected) { Haptics.tick(view); onPick(it) } }
    }
}

/**
 * A slider as a bar of lit segments with a little key to drag along it (or tap where you want it),
 * clicking at each segment, its setting in pixel type beside its name.
 */
@Composable
private fun Dial(label: String, value: Float, low: String, high: String, shown: String? = null, onChange: (Float) -> Unit) {
    val c = Cp.colors
    val view = LocalView.current
    val segs = 16
    val v = value.coerceIn(0f, 1f)
    var lastSeg by remember { mutableStateOf((v * segs).toInt()) }
    var held by remember { mutableStateOf(false) }
    fun set(x: Float, width: Float) {
        val nv = (x / width).coerceIn(0f, 1f)
        val sg = (nv * segs).toInt()
        if (sg != lastSeg) { lastSeg = sg; Haptics.tick(view) }
        onChange(nv)
    }
    val lift by animateFloatAsState(if (held) 1.15f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "knobLift")
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = CpType.label, color = c.text, modifier = Modifier.weight(1f))
            Text(shown ?: "${(v * 100).roundToInt()}", style = CpType.screenSmall.copy(fontFamily = Pixel, fontSize = 15.sp), color = c.accent)
        }
        Box(
            Modifier.fillMaxWidth().height(30.dp)
                .pointerInput(Unit) {
                    detectTapGestures(onPress = { p -> held = true; set(p.x, size.width.toFloat()); tryAwaitRelease(); held = false })
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { held = true },
                        onDragEnd = { held = false },
                        onDragCancel = { held = false },
                    ) { ch, _ -> ch.consume(); set(ch.position.x, size.width.toFloat()) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                val gap = 3.dp.toPx()
                val w = (size.width - gap * (segs - 1)) / segs
                for (i in 0 until segs) {
                    val lit = (i + 0.5f) / segs <= v
                    drawRoundRect(if (lit) c.accent else c.screenOff, Offset(i * (w + gap), 0f), androidx.compose.ui.geometry.Size(w, size.height), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                }
            }
            // The knob: a small light key with a groove, lifted while held.
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                val x = (maxWidth - 24.dp) * v
                Box(
                    Modifier.padding(start = x).size(24.dp)
                        .graphicsLayer { scaleX = lift; scaleY = lift }
                        .shadow(4.dp, RoundedCornerShape(7.dp))
                        .clip(RoundedCornerShape(7.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFFF3F2EE), Color(0xFFCFCCC4))))
                        .drawBehind { drawLine(Color(0xFF77746C), Offset(size.width / 2, 6.dp.toPx()), Offset(size.width / 2, size.height - 6.dp.toPx()), 2.dp.toPx(), cap = StrokeCap.Round) },
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            DeviceLabel(low, color = c.faint, modifier = Modifier.weight(1f))
            DeviceLabel(high, color = c.faint)
        }
    }
}

/**
 * Where the light falls, set by dragging on a little page: across turns the slant of the shadows,
 * up and down moves them over the page. The pad shows the pattern as you drag.
 */
@Composable
private fun LightPad(o: Options, onChange: (Float, Float) -> Unit) {
    val c = Cp.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(width = 120.dp, height = 96.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFF2E8D3))
                .border(1.dp, c.divider, RoundedCornerShape(12.dp))
                .pointerInput(Unit) {
                    fun set(p: Offset) {
                        val fx = (p.x / size.width).coerceIn(0f, 1f); val fy = (p.y / size.height).coerceIn(0f, 1f)
                        onChange(fx * 180f - 90f, fy * 2f - 1f)
                    }
                    detectDragGestures(onDragStart = { set(it) }) { change, _ -> change.consume(); set(change.position) }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val ang = Math.toRadians(o.lightAngle.toDouble())
                val cx = size.width / 2; val cy = size.height / 2
                val nx = -kotlin.math.sin(ang).toFloat(); val ny = kotlin.math.cos(ang).toFloat()
                val off = o.lightPos * size.height * 0.5f
                // The pattern, roughly: stripes for blinds, a band for a sunbeam, a glow for a lamp.
                val shade = Color(0x66302418)
                drawRect(shade)
                when (o.light) {
                    BookShot.Light.LAMP -> drawCircle(Color(0xCCFFE2A8), radius = size.height * 0.6f, center = Offset(size.width * (0.15f + 0.35f * (1f + o.lightPos)), size.height * 0.1f))
                    else -> {
                        val bands = if (o.light == BookShot.Light.BLINDS) (-5..5).map { it * size.height * 0.15f } else listOf(0f)
                        val width = if (o.light == BookShot.Light.BLINDS) size.height * 0.08f else size.height * 0.3f
                        for (b in bands) {
                            val bx = cx + nx * (off + b); val by = cy + ny * (off + b)
                            val dx = kotlin.math.cos(ang).toFloat() * size.width; val dy = kotlin.math.sin(ang).toFloat() * size.width
                            drawLine(Color(0xDDFFF0D0), Offset(bx - dx, by - dy), Offset(bx + dx, by + dy), strokeWidth = width)
                        }
                    }
                }
                drawCircle(Color(0xFFFFB347), radius = 6.dp.toPx(), center = Offset((o.lightAngle + 90f) / 180f * size.width, (o.lightPos + 1f) / 2f * size.height))
            }
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text("Aim the light", style = CpType.label, color = c.text)
            Text("Drag across to slant the shadows, up or down to move them over the page.", style = CpType.small, color = c.faint)
        }
    }
}

/** A colour to pick: a glossy drop that pops a ring of orange around itself when chosen. */
@Composable
private fun Dot(color: Color, label: String?, on: Boolean, onClick: () -> Unit) {
    val c = Cp.colors
    val ring by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.45f, stiffness = 500f), label = "dotRing")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(38.dp)
                .drawBehind { if (ring > 0f) drawCircle(c.accent, radius = size.minDimension / 2 * (0.82f + 0.18f * ring), style = Stroke(2.5.dp.toPx() * ring)) }
                .padding(5.dp)
                .bouncyClickable(CircleShape, pressedScale = 0.85f, role = Role.RadioButton, onClickLabel = label ?: "Colour") { onClick() }
                .background(Brush.radialGradient(listOf(lerpColor(color, Color.White, 0.25f), color), center = Offset(18f, 14f), radius = 70f))
                .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape),
        )
        if (label != null) Text(label, style = CpType.small, color = if (on) c.text else c.faint, modifier = Modifier.padding(top = 3.dp))
    }
}
