package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.reviewText
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.JournalEntry
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.sync.Journal
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import android.graphics.Canvas as BitmapCanvas

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JournalEditSheet(vm: AppViewModel, book: Book, e: JournalEntry, onClose: () -> Unit) {
    var text by remember(e.id) { mutableStateOf(e.text) }
    var preset by remember(e.id) { mutableStateOf(e.preset) }
    var sure by remember(e.id) { mutableStateOf(false) }
    PlainSheet("Journal entry", onClose) {
        Quiet(listOfNotNull(Journal.placeLabel(e), Instant.ofEpochSecond(e.at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a"))).joinToString(" · "))
        VSpace(12)
        MultiLineField(text, { text = it }, "What you wrote", "A line for your journal", minHeight = 80)
        VSpace(10)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Journal.PRESETS.forEach { p -> PillButton(p, { preset = if (preset == p) null else p }, outlined = preset != p) }
        }
        VSpace(16)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Save", {
                if (text.isBlank() && preset == null) Journal.remove(vm.store, book.document, e.id) else Journal.edit(vm.store, book.document, e.id, text, preset)
                onClose()
            }, outlined = false)
            PillButton(if (sure) "Delete it" else "Delete", {
                if (sure) { Journal.remove(vm.store, book.document, e.id); onClose() } else sure = true
            }, danger = sure)
        }
    }
}

/**
 * A book's journal page, as if written in a notebook: the cover taped on, the title and dates in
 * handwriting, your stars, your journal along the way, what you thought (your review), and a few of
 * your highlights marked as with a highlighter. To keep or share as an image.
 */
object JournalPicture {

    private const val W = 1200
    private const val H = 1700

    fun render(context: Context, s: Snapshot, b: Book, dark: Boolean = false): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = BitmapCanvas(bmp)
        val paper = if (dark) 0xFF22201C.toInt() else 0xFFF7F1E3.toInt()
        val ink = if (dark) 0xFFEDE6D8.toInt() else 0xFF2B2A33.toInt()
        val faint = if (dark) 0xFF8D867A.toInt() else 0xFF8A8172.toInt()
        val red = if (dark) 0xFFE8B34B.toInt() else 0xFFC8443A.toInt()
        val rule = if (dark) 0x22FFFFFF else 0x2A3A5A8C
        val margin = 0x55C8443A
        val marker = if (dark) 0x553F7FD0 else 0x66F3D24A
        val hand = runCatching { ResourcesCompat.getFont(context, R.font.caveat) }.getOrNull() ?: Typeface.SERIF
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Paper, ruled lines, a red margin.
        cv.drawColor(paper)
        val lineGap = 54f
        p.color = rule; p.strokeWidth = 2f
        var ly = 210f
        while (ly < H - 40) { cv.drawLine(0f, ly, W.toFloat(), ly, p); ly += lineGap }
        p.color = margin; p.strokeWidth = 3f
        cv.drawLine(150f, 0f, 150f, H.toFloat(), p)

        // The cover, a little crooked, with two strips of tape.
        val cover = b.coverUrl?.let { runCatching { CoverCache.load(context, it, 520) }.getOrNull() }
        val cw = 300f; val ch = 450f
        val cx = W - cw - 90f; val cy = 110f
        if (cover != null) {
            cv.save()
            cv.rotate(4f, cx + cw / 2, cy + ch / 2)
            p.color = 0x33000000; cv.drawRect(cx + 8, cy + 10, cx + cw + 8, cy + ch + 10, p)
            cv.drawBitmap(cover, null, RectF(cx, cy, cx + cw, cy + ch), Paint(Paint.FILTER_BITMAP_FLAG))
            p.color = 0x99EDE3C4.toInt()
            cv.save(); cv.rotate(-12f, cx + 40, cy); cv.drawRect(cx - 20, cy - 22, cx + 110, cy + 22, p); cv.restore()
            cv.save(); cv.rotate(10f, cx + cw - 40, cy + ch); cv.drawRect(cx + cw - 110, cy + ch - 22, cx + cw + 20, cy + ch + 22, p); cv.restore()
            cv.restore()
        }

        val left = 190f
        val textRight = if (cover != null) cx - 40f else W - 90f
        fun layout(text: String, size: Float, width: Float, color: Int, face: Typeface = hand, spacing: Float = 1.0f): StaticLayout {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = face }
            return StaticLayout.Builder.obtain(text, 0, text.length, tp, width.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, spacing).build()
        }
        fun draw(l: StaticLayout, x: Float, y: Float): Float { cv.save(); cv.translate(x, y); l.draw(cv); cv.restore(); return y + l.height }

        var y = 120f
        y = draw(layout(b.displayTitle, 92f, textRight - left, ink), left, y)
        b.author?.let { y = draw(layout("by $it", 48f, textRight - left, faint), left, y + 4) }
        // Stars, drawn by hand.
        b.rating?.let { r ->
            y += 18
            val halves = Math.round(r * 2).toInt().coerceIn(0, 10)
            val full = halves / 2; val half = halves % 2 == 1
            val star = buildString { repeat(full) { append('★') }; if (half) append('½'); repeat(5 - full - (if (half) 1 else 0)) { append('☆') }; append("  "); append(ratingLabel(r)) }
            y = draw(layout(star, 60f, textRight - left, red, Typeface.DEFAULT), left, y)
        }
        val zone = ZoneId.systemDefault()
        val fmt = DateTimeFormatter.ofPattern("d MMM yyyy")
        fun d(t: Long?) = t?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate().format(fmt) }
        val dates = listOfNotNull(d(b.startedAt)?.let { "Started $it" }, if (b.status == ReadStatus.FINISHED) d(b.finishedAt)?.let { "finished $it" } else b.status?.label?.lowercase())
            .joinToString(", ")
        // "Owned · Paperback" (your collection, in the pro build) → "my paperback"; else "my copy".
        val owned = CollectionHooks.ownedLabel(s, b)?.takeIf { it.startsWith("Owned · ") }?.removePrefix("Owned · ")?.lowercase()?.let { "my $it" }
            ?: if (b.owned) "my copy" else null
        val meta = listOfNotNull(dates.ifEmpty { null }, b.pageCount?.let { "$it pages" }, owned).joinToString(" · ")
        if (meta.isNotEmpty()) y = draw(layout(meta, 40f, textRight - left, faint), left, y + 14)
        y = maxOf(y + 40, if (cover != null) cy + ch + 70 else y + 40)

        val width = W - left - 90f
        // Along the way: the journal, oldest first, a few of them.
        val notes = (s.journal[b.document] ?: emptyList()).filter { it.shown.isNotBlank() }.sortedBy { it.at }
        if (notes.isNotEmpty()) {
            y = draw(layout("Along the way", 50f, width, red), left, y)
            val shown = if (notes.size <= 5) notes else notes.take(2) + notes.takeLast(3)
            for (e in shown) {
                if (y > H - 520) break
                val stamp = listOfNotNull(e.page?.let { "p. $it" } ?: e.percent?.let { "${Math.round(it * 100)}%" }, Instant.ofEpochSecond(e.at).atZone(zone).toLocalDate().format(DateTimeFormatter.ofPattern("d MMM"))).joinToString(", ")
                val line = (if (e.text.isNotBlank() && e.preset != null) "${e.preset}. ${e.text}" else e.shown).take(220)
                y = draw(layout("$stamp — $line", 42f, width, ink, spacing = 1.05f), left, y + 6) + 4
            }
            y += 30
        }
        // What you thought.
        val review = b.reviewText
        if (review != null && y < H - 400) {
            y = draw(layout("What I thought", 50f, width, red), left, y)
            val l = layout(review.take(900), 46f, width, ink, spacing = 1.08f)
            val room = (H - 260 - y).toInt()
            y = draw(if (l.height > room * 0.6f) layout(review.take(420).trimEnd() + "…", 46f, width, ink, spacing = 1.08f) else l, left, y + 6)
            y += 34
        }
        // A few highlights, marked.
        val clips = Highlights.forBook(s, b.document).map { it.clip }.filter { !io.github.prithirajn.readync.sync.KoHighlightSync.isNote(it.id) && it.text.length in 30..320 }
            .sortedByDescending { it.text.length.coerceAtMost(200) }.take(3)
        if (clips.isNotEmpty() && y < H - 300) {
            y = draw(layout("Lines I marked", 50f, width, red), left, y)
            for (c in clips) {
                if (y > H - 220) break
                val l = layout("“" + Highlights.tidyText(c.text) + "”", 42f, width, ink, spacing = 1.05f)
                // A highlighter stroke behind each line of it.
                p.color = marker
                for (i in 0 until l.lineCount) {
                    val top = y + 10 + l.getLineTop(i); val bottom = y + 10 + l.getLineBottom(i)
                    cv.drawRoundRect(RectF(left - 6, top + (bottom - top) * 0.35f, left + l.getLineWidth(i) + 6, bottom - 4), 8f, 8f, p)
                }
                y = draw(l, left, y + 10) + 18
            }
        }
        // Signed off in the corner.
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = faint; textSize = 30f; typeface = Typeface.create("sans-serif", Typeface.NORMAL); textAlign = Paint.Align.RIGHT }
        cv.drawText("Readync", W - 70f, H - 50f, tp)
        return bmp
    }
}

@Composable
fun JournalSheet(state: Snapshot, book: Book, onClose: () -> Unit) {
    val context = LocalContext.current
    var dark by remember { mutableStateOf(false) }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(dark, book.reviewText, book.rating, state.journal[book.document]) {
        bmp = withContext(Dispatchers.IO) { runCatching { JournalPicture.render(context, state, book, dark) }.getOrNull() }
    }
    PlainSheet("Journal page", onClose) {
        Quiet("This book's page, as if written in a notebook: the cover taped on, your dates and stars, your journal along the way, what you thought (your review) and lines you highlighted.")
        VSpace(12)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Paper", { dark = false }, outlined = dark)
            PillButton("Night", { dark = true }, outlined = !dark)
        }
        VSpace(12)
        val b = bmp
        if (b == null) Quiet("Writing the page…") else {
            Image(b.asImageBitmap(), contentDescription = "Journal page for ${book.displayTitle}", modifier = Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height).clip(RoundedCornerShape(10.dp)))
            VSpace(12)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Share", { runCatching { QuoteCard.share(context, b, book.displayTitle) } }, outlined = false)
                PillButton("Save image", { said = if (runCatching { QuoteCard.save(context, b) }.getOrDefault(false)) "Saved to your photos" else "Couldn't save it; use Share instead." })
            }
        }
        said?.let { VSpace(8); Quiet(it) }
    }
}
