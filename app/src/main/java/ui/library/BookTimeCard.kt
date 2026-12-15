package io.github.prithirajn.readync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.source.BookCopies
import io.github.prithirajn.readync.source.SessionLog
import io.github.prithirajn.readync.sync.ReadingLog
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Words in a book copy kept here, counted once and remembered. */
private object WordCounts {
    fun of(context: android.content.Context, document: String): Int? {
        val prefs = context.getSharedPreferences("word-counts", android.content.Context.MODE_PRIVATE)
        prefs.getInt(document, -1).takeIf { it >= 0 }?.let { return it.takeIf { n -> n > 0 } }
        if (!BookCopies.has(context, document)) return null
        val book = BookCopies.open(context, document) ?: return null
        val n = (0 until book.size).sumOf { i -> book.chapter(i)?.let { ReadingLog.countWords(it.text) } ?: 0 }
        prefs.edit().putInt(document, n).apply()
        return n.takeIf { it > 0 }
    }
}

/**
 * A book's time (KOReader's "Current book", KoShelf's and Readest's per-book stats): time read,
 * sessions, a typical and the longest one, minutes a page and pages an hour, words a minute when
 * there's a copy here, time left at your speed and the day it'd be done at your usual time a day;
 * then where in the book the time went.
 */
@Composable
fun BookTimeCard(book: Book, days: Map<String, ReadDay>?) {
    val context = LocalContext.current.applicationContext
    val finished = book.status == ReadStatus.FINISHED || book.percent >= 99
    val data = produceState<Pair<ReadingLog.BookTime, Int?>?>(null, book, days) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val t = ReadingLog.bookTime(SessionLog.load(), setOf(book.document) + book.aliases, book.pageCount, book.percentage, finished, days)
                    ?: return@runCatching null
                val words = if (t.sessions > 0) runCatching { WordCounts.of(context, book.document) }.getOrNull() else null
                t to words
            }.getOrNull()
        }
    }.value ?: return
    val (t, words) = data
    val c = Cp.colors
    val fmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val cells = buildList {
        add((if (t.estimated) "Time read, about" else "Time read") to readTime(t.seconds))
        if (t.sessions > 0) add("Sessions" to "${t.sessions}")
        if (t.sessions > 1) add("A typical one" to readTime(t.averageSecs.toLong()))
        if (t.sessions > 1) add("Longest" to readTime(t.longestSecs.toLong()))
        t.secsPerPage?.let { s ->
            add("A page" to (if (s < 90) "${Math.round(s)} s" else String.format(Locale.getDefault(), "%.1f min", s / 60)))
            add("An hour" to "${Math.round(3600 / s)} pages")
        }
        // Words a minute: the book's words over the time it took to read the part you've read.
        if (words != null && t.seconds >= 1800 && !t.estimated) {
            val read = if (finished) 1.0 else book.percentage
            if (read >= 0.05) add("Words a minute" to "${Math.round(words * read / (t.seconds / 60.0))}")
        }
        t.secsPerDay?.let { add("A reading day" to readTime(it.toLong())) }
        t.leftSecs?.let { add("Time left" to readTime(it)) }
        t.doneAround?.let { add("Done around" to fmt.format(it)) }
        t.lastRead?.let { add("Last read" to ago(it * 1000)) }
    }
    VSpace(16)
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Your time with it", style = CpType.small, color = c.quiet)
            if (t.estimated) {
                VSpace(4)
                Text("Worked out from the pages you read each day at your usual pace; it follows your pace as more is measured.", style = CpType.small, color = c.quiet)
            }
            VSpace(10)
            for (row in cells.chunked(2)) {
                Row(Modifier.fillMaxWidth()) {
                    for ((label, value) in row) {
                        Column(Modifier.weight(1f).padding(bottom = 12.dp)) {
                            Text(label, style = CpType.small, color = c.quiet)
                            Text(value, style = CpType.section.copy(fontFamily = io.github.prithirajn.readync.ui.theme.Figures, fontSize = 19.sp, fontFeatureSettings = "'lnum'"), color = c.text)
                        }
                    }
                    if (row.size == 1) Box(Modifier.weight(1f))
                }
            }
            if (t.leftSecs != null && t.doneAround != null) Quiet("Time left at your speed in this book; the day at your usual time a reading day.", color = c.faint)
            // Where in the book the time went (KoShelf's page heatmap): a bar per 5%, taller where you were slower.
            if (t.bands.count { it > 0 } >= 3) {
                VSpace(14)
                val max = t.bands.max().coerceAtLeast(1)
                val slow = t.bands.withIndex().maxByOrNull { it.value }!!.index
                Text("Where the time went", style = CpType.small, color = c.quiet)
                Text("Most time around ${slow * 5}–${slow * 5 + 5}%", style = CpType.body, color = c.text)
                VSpace(8)
                Row(
                    Modifier.fillMaxWidth().height(56.dp).semantics { contentDescription = "Minutes spent along the book: " + t.bands.withIndex().filter { it.value > 0 }.joinToString(", ") { (i, s) -> "${i * 5}% ${Math.round(s / 60.0)} minutes" } },
                    horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = androidx.compose.ui.Alignment.Bottom,
                ) {
                    val at = (book.percentage * 20).toInt().coerceIn(0, 19)
                    t.bands.forEachIndexed { i, s ->
                        Box(
                            Modifier.weight(1f).fillMaxHeight((s.toFloat() / max).coerceIn(0.04f, 1f)).clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                                .background(if (s <= 0) c.track else if (i == slow) c.accent else if (!finished && i == at) c.accentText.copy(alpha = 0.7f) else c.accent.copy(alpha = 0.45f)),
                        )
                    }
                }
                VSpace(4)
                Row(Modifier.fillMaxWidth()) {
                    Text("start", style = CpType.mono, color = c.quiet, modifier = Modifier.weight(1f))
                    Text("50%", style = CpType.mono, color = c.quiet, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text("end", style = CpType.mono, color = c.quiet, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
            }
            if (t.sessions > 0) Quiet("From the sessions your CrossPoint measured.", color = c.faint)
        }
    }
}
