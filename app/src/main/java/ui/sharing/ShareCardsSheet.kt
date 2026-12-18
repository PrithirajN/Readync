package io.github.prithirajn.readync.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.util.Currency
import java.util.Locale

/**
 * Where the share cards open from anywhere in the app: a card on the Stats tab (the streak, your
 * speed, you and other readers…), Your year, a Libby page or your highlights set [open] to the card
 * to start on (or [ShareCards.Kind.RECEIPT]'s list with [Ask.kind] null), and AppRoot shows the sheet.
 */
internal object CardShare {
    data class Ask(val kind: ShareCards.Kind? = null, val period: Wrapped.Period = Wrapped.Period.THIS_YEAR)
    val open = mutableStateOf<Ask?>(null)
    fun show(kind: ShareCards.Kind? = null, period: Wrapped.Period = Wrapped.Period.THIS_YEAR) { open.value = Ask(kind, period) }
}

private const val THUMB_W = 240

private fun thumb(b: Bitmap): Bitmap = Bitmap.createScaledBitmap(b, THUMB_W, (THUMB_W * b.height / b.width.toFloat()).toInt(), true)

private fun periodName(p: Wrapped.Period) = when (p) {
    Wrapped.Period.THIS_MONTH -> "This month"; Wrapped.Period.LAST_MONTH -> "Last month"
    Wrapped.Period.THIS_YEAR -> "This year"; Wrapped.Period.LAST_YEAR -> "Last year"
}

/** The price a book is taken to cost on the Library card, where its price isn't watched: yours, or a fair guess in your currency. */
private fun bookPrice(state: Snapshot): Double = state.extras["cards.price"]?.toDoubleOrNull()
    ?: when (runCatching { Currency.getInstance(Locale.getDefault()).currencyCode }.getOrNull()) { "INR" -> 450.0; "JPY" -> 1800.0; else -> 15.0 }

private fun currency(): String = runCatching { Currency.getInstance(Locale.getDefault()).symbol }.getOrDefault("")

/**
 * The way out for a finished picture, the same everywhere (as on the quote card): one big Share,
 * then the rest small and side by side: Save, Copy, Threads, X. With [video] (a picture that moves,
 * like Play's answers) a Picture / Video choice sits above them: Video makes the clip when first
 * asked, then Share and Save send that, and Threads and X step aside (they take pictures here).
 */
@Composable
internal fun CardActions(context: Context, bmp: Bitmap, text: String, video: (suspend ((Float) -> Unit) -> java.io.File?)? = null) {
    val c = Cp.colors
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    var said by remember(bmp) { mutableStateOf<String?>(null) }
    var asVideo by remember { mutableStateOf(false) }
    var clip by remember(bmp) { mutableStateOf<java.io.File?>(null) }
    var making by remember(bmp) { mutableStateOf<Float?>(null) }
    // The clip, made once, then handed to [then].
    fun withClip(then: (java.io.File) -> Unit) {
        clip?.let { then(it); return }
        val make = video ?: return
        if (making != null) return
        scope.launch {
            making = 0f
            val f = runCatching { make { p -> making = p } }.getOrNull()
            making = null
            if (f == null) said = "Couldn't make the video on this phone." else { clip = f; then(f) }
        }
    }
    if (video != null) {
        Segmented(listOf(false, true), asVideo, { if (it) "Video" else "Picture" }, { asVideo = it }, Modifier.fillMaxWidth())
        VSpace(10)
    }
    val m = making
    BigButton(if (m != null) "Making the video… ${(m * 100).toInt()}%" else if (asVideo) "Share video" else "Share", {
        if (asVideo) withClip { f -> runCatching { QuoteVideo.share(context, f, text) } }
        else runCatching { QuoteCard.share(context, bmp, text) }.onFailure { said = "Couldn't open sharing; try Save instead." }
    }, enabled = m == null)
    VSpace(8)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton("Save", {
            if (asVideo) withClip { f -> said = if (runCatching { QuoteVideo.save(context, f) }.getOrDefault(false)) "Saved to Movies › ${io.github.prithirajn.readync.Edition.name}" else "Couldn't save it; use Share instead." }
            else said = if (runCatching { QuoteCard.save(context, bmp) }.getOrDefault(false)) "Saved to Pictures › ${io.github.prithirajn.readync.Edition.name}" else "Couldn't save it; use Share instead."
        }, Modifier.weight(1f))
        if (!asVideo) {
            PillButton("Copy", { said = if (runCatching { QuoteCard.copy(context, bmp) }.isSuccess) "Copied. Paste it into any app that takes pictures." else "Couldn't copy it; use Share instead." }, Modifier.weight(1f))
            PillButton("Threads", { said = runCatching { QuoteCard.postToThreads(context, bmp, text) }.getOrNull()?.let { "Opened Threads" } ?: "Couldn't open Threads" }, Modifier.weight(1f))
            PillButton("X", { said = XPost.said(XPost.pictures(context, listOf(bmp), text), "the card") }, Modifier.weight(0.7f))
        }
    }
    said?.let { VSpace(6); AnimatedQuiet(it, color = c.textMid) }
}

/**
 * A finished picture with a small round button over its top corner ([corner]: Replay on Play's
 * answers), so the action that's about the picture sits on the picture.
 */
@Composable
internal fun PictureWithCorner(bmp: Bitmap, label: String, corner: (@Composable () -> Unit)? = null) {
    Box(Modifier.fillMaxWidth()) {
        Image(bmp.asImageBitmap(), label, Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height).clip(RoundedCornerShape(14.dp)))
        corner?.let { Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) { it() } }
    }
}

/** The look and size pickers every card shares. */
@Composable
internal fun LookPickers(dark: Boolean, size: ShareCards.Size, onDark: (Boolean) -> Unit, onSize: (ShareCards.Size) -> Unit) {
    Segmented(ShareCards.Size.entries, size, { it.label }, onSize, Modifier.fillMaxWidth())
    VSpace(8)
    Segmented(listOf(true, false), dark, { if (it) "Ink" else "Paper" }, onDark, Modifier.fillMaxWidth())
}

/** One card in the list: its picture small (or why it can't be made), its name and what it shows. */
@Composable
private fun CardRow(kind: ShareCards.Kind, thumb: Bitmap?, why: String?, loading: Boolean, onOpen: () -> Unit) {
    val c = Cp.colors
    val ok = thumb != null
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = ok, onClick = onOpen).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(64.dp).aspectRatio(9f / 16f).clip(RoundedCornerShape(8.dp)).background(c.divider), contentAlignment = Alignment.Center) {
            if (thumb != null) Image(thumb.asImageBitmap(), kind.label, Modifier.fillMaxWidth())
            else if (loading) CircularProgressIndicator(Modifier.width(16.dp), color = c.accent, strokeWidth = 2.dp)
        }
        HSpace(12)
        Column(Modifier.weight(1f).alpha(if (ok || loading) 1f else 0.6f)) {
            Text(kind.label, style = CpType.bodyStrong, color = c.text)
            Quiet(if (!ok && !loading && why != null) why else kind.line, maxLines = 2)
        }
    }
}

/**
 * The share cards for a stretch of time: pick the month or year, the size and the look, then a
 * card; it opens large to share or save. Opened from Stats (a card's Share, or Your year › Share
 * cards), a Libby page (the Library card) and Highlights (Highlight hotspots).
 */
@Composable
internal fun StatCardsSheet(vm: AppViewModel, state: Snapshot, start: CardShare.Ask, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var period by remember { mutableStateOf(start.period) }
    var size by remember { mutableStateOf(ShareCards.Size.STORY) }
    var dark by remember { mutableStateOf(c.isDark) }
    var picked by remember { mutableStateOf(start.kind) }
    var price by remember { mutableStateOf(bookPrice(state).let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }) }
    val kinds = remember { ShareCards.Kind.entries.filter { !it.book } }
    val thumbs = remember { mutableStateMapOf<ShareCards.Kind, Bitmap>() }
    val whys = remember { mutableStateMapOf<ShareCards.Kind, String>() }
    var busy by remember { mutableStateOf(false) }
    var big by remember { mutableStateOf<ShareCards.Made?>(null) }
    val opt = ShareCards.Options(bookPrice = price.toDoubleOrNull() ?: 0.0, currency = currency())
    // The list's pictures, small, one after another (a full picture each is too much to keep).
    LaunchedEffect(period, size, dark) {
        thumbs.clear(); whys.clear(); busy = true
        val st = withContext(Dispatchers.Default) { runCatching { ShareCards.Stretch(state, period) }.getOrNull() }
        if (st == null) { busy = false; return@LaunchedEffect }
        for (k in kinds) {
            val made = withContext(Dispatchers.IO) { ShareCards.make(context, k, ShareCards.Look(dark), size, st, null, opt) }
            made.bmp?.let { b -> thumbs[k] = thumb(b); b.recycle() } ?: run { whys[k] = made.why ?: "Nothing to show yet" }
        }
        busy = false
    }
    LaunchedEffect(picked, period, size, dark, opt.bookPrice) {
        big = null
        val k = picked ?: return@LaunchedEffect
        big = withContext(Dispatchers.IO) { runCatching { ShareCards.make(context, k, ShareCards.Look(dark), size, ShareCards.Stretch(state, period), null, opt) }.getOrNull() }
    }
    PlainSheet(picked?.label ?: "Share cards", { if (picked != null && start.kind == null) picked = null else onClose() }) {
        Quiet(picked?.line ?: "Pictures made from your reading, for a month or a year. Pick one to see it large.")
        VSpace(10)
        Segmented(Wrapped.Period.entries, period, { periodName(it) }, { period = it }, Modifier.fillMaxWidth())
        VSpace(8)
        LookPickers(dark, size, { dark = it }, { size = it })
        VSpace(12)
        val k = picked
        if (k == null) {
            for (kind in kinds) CardRow(kind, thumbs[kind], whys[kind], kind !in thumbs && kind !in whys) { picked = kind }
            if (busy) { VSpace(6); Quiet("Drawing the cards…", color = c.faint) }
        } else {
            if (k == ShareCards.Kind.LIBRARY) {
                CpTextField(price, { v -> price = v.filter { it.isDigit() || it == '.' }.take(8) }, "A book's usual price (${currency()})", "Used where a book's price isn't watched", keyboard = KeyboardType.Decimal)
                VSpace(4)
                PillButton("Remember this price", { vm.setExtra("cards.price", price.toDoubleOrNull()?.toString()) })
                VSpace(10)
            }
            val made = big
            when {
                made == null -> CircularProgressIndicator(Modifier.width(22.dp), color = c.accent, strokeWidth = 2.dp)
                made.bmp == null -> Quiet(made.why ?: "Nothing to show yet", color = c.textMid)
                else -> {
                    PictureWithCorner(made.bmp, k.label)
                    VSpace(12)
                    CardActions(context, made.bmp, "My ${k.label.lowercase()} · ${ShareCards.Stretch(state, period).label}")
                }
            }
            VSpace(10)
            PillButton("All cards", { picked = null })
        }
    }
}

/**
 * A book's share cards, on its page: the cover card (as before), and the cards made from your
 * reading of it: where you are, a boarding pass, its library card of days, its barcode, a trading
 * card, its heartbeat, the report once finished, how it made you feel.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BookCardsSheet(state: Snapshot, book: Book, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var size by remember { mutableStateOf(ShareCards.Size.STORY) }
    var dark by remember { mutableStateOf(c.isDark) }
    var picked by remember { mutableStateOf<ShareCards.Kind?>(null) }
    var coverCard by remember { mutableStateOf(false) }
    val kinds = remember(book.document) { ShareCards.bookKinds(state, book) }
    val thumbs = remember { mutableStateMapOf<ShareCards.Kind, Bitmap>() }
    val whys = remember { mutableStateMapOf<ShareCards.Kind, String>() }
    val feelings = remember(book.document) { mutableStateMapOf<String, Int>() }
    val offered = remember(book.document) { ShareCards.feelingsFor(state.facts[book.document]) }
    var big by remember { mutableStateOf<ShareCards.Made?>(null) }
    if (coverCard) { CoverCardSheet(state, book) { coverCard = false }; return }
    LaunchedEffect(size, dark) {
        thumbs.clear(); whys.clear()
        val ob = runCatching { ShareCards.OfBook(state, book) }.getOrNull() ?: return@LaunchedEffect
        for (k in kinds) {
            val made = withContext(Dispatchers.IO) { ShareCards.make(context, k, ShareCards.Look(dark), size, null, ob) }
            made.bmp?.let { b -> thumbs[k] = thumb(b); b.recycle() } ?: run { whys[k] = made.why ?: "Nothing to show yet" }
        }
    }
    val feel = feelings.toMap()
    LaunchedEffect(picked, size, dark, feel) {
        big = null
        val k = picked ?: return@LaunchedEffect
        big = withContext(Dispatchers.IO) { runCatching { ShareCards.make(context, k, ShareCards.Look(dark), size, null, ShareCards.OfBook(state, book), ShareCards.Options(feelings = feel)) }.getOrNull() }
    }
    PlainSheet(picked?.label ?: "Share cards", { if (picked != null) picked = null else onClose() }) {
        Quiet(picked?.line ?: "Pictures of ${book.displayTitle} made from your reading of it. Pick one to see it large.")
        VSpace(10)
        LookPickers(dark, size, { dark = it }, { size = it })
        VSpace(12)
        val k = picked
        if (k == null) {
            if (book.status == io.github.prithirajn.readync.data.ReadStatus.FINISHED || book.rating != null) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { coverCard = true }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(64.dp).aspectRatio(9f / 16f).clip(RoundedCornerShape(8.dp)).background(c.divider))
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text("Cover card", style = CpType.bodyStrong, color = c.text)
                        Quiet("Its cover large, with your stars, rubric and review", maxLines = 2)
                    }
                }
            }
            for (kind in kinds) CardRow(kind, thumbs[kind], whys[kind], kind !in thumbs && kind !in whys) { picked = kind }
        } else {
            if (k == ShareCards.Kind.FEELINGS) {
                Quiet("Tap a feeling to turn it up (0 to 5).", color = c.faint)
                VSpace(6)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (f in offered) {
                        val lv = feelings[f] ?: 0
                        PillButton(if (lv > 0) "$f ${"●".repeat(lv)}" else f, { feelings[f] = (lv + 1) % 6 }, outlined = lv == 0)
                    }
                }
                VSpace(10)
            }
            val made = big
            when {
                made == null -> CircularProgressIndicator(Modifier.width(22.dp), color = c.accent, strokeWidth = 2.dp)
                made.bmp == null -> Quiet(made.why ?: "Nothing to show yet", color = c.textMid)
                else -> {
                    PictureWithCorner(made.bmp, k.label)
                    VSpace(12)
                    CardActions(context, made.bmp, book.displayTitle)
                }
            }
            VSpace(10)
            PillButton("All cards", { picked = null })
        }
    }
}
