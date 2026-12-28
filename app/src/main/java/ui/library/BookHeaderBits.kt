package io.github.prithirajn.readync.ui

import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.trackers.Tracker
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

/** How many book pages have shown the hint about where the Rate / Progress / Snap / Compare buttons went. */
internal const val BOOK_HINTS = "book.hints"

/**
 * The rating for a touch [along] the five stars (0 to 1): the left third of a star gives its half, the
 * rest the whole star, so a tap anywhere near a star's middle is that star. Rounding to the nearest
 * half gave 3.5 for the middle of the fourth star (27 Dec).
 */
internal fun starsAt(along: Float): Double {
    if (along.isNaN()) return 0.5
    val at = (along.coerceIn(0f, 1f) * 5.0).coerceAtMost(4.999)
    val star = at.toInt()
    return if (at - star < 1.0 / 3) star + 0.5 else star + 1.0
}

/**
 * Your rating on the book's page, under the title: tap a star, or slide along them for halves,
 * and it's saved when you let go. Holding opens the full sheet (the review, and where it goes).
 */
@Composable
internal fun InlineStars(value: Double?, onLongPress: () -> Unit, onSave: (Double?) -> Unit) {
    val c = Cp.colors
    var width by remember { mutableStateOf(1) }
    var sliding by remember { mutableStateOf<Double?>(null) }
    fun at(x: Float): Double = starsAt(x / width)
    val shown = sliding ?: value
    Row(
        Modifier
            .semantics { contentDescription = value?.let { "Your rating, $it stars. Tap to change, hold to review." } ?: "Not rated. Tap a star to rate, hold to review." }
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .pointerInput(value) {
                detectTapGestures(onLongPress = { onLongPress() }, onTap = { onSave(at(it.x)) })
            }
            .pointerInput(value) {
                detectHorizontalDragGestures(
                    onDragStart = { sliding = at(it.x) },
                    onDragEnd = { sliding?.let(onSave); sliding = null },
                    onDragCancel = { sliding = null },
                ) { ch, _ -> sliding = at(ch.position.x) }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 1..5) {
            val fill = ((shown ?: 0.0) - (i - 1)).coerceIn(0.0, 1.0).toFloat()
            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                LucideIcon(R.drawable.lucide_star, Modifier.size(22.dp), c.faint)
                if (fill > 0f) LucideIcon(
                    R.drawable.lucide_star_filled,
                    Modifier.size(22.dp).drawWithContent { clipRect(right = size.width * fill) { this@drawWithContent.drawContent() } },
                    c.warn,
                )
            }
        }
    }
}

/**
 * Under the progress bar: whether your trackers have the book where you are ("In step on 3
 * trackers", or which is behind), from what was last sent to each. Tap for what each says now.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TrackersInStep(state: Snapshot, book: Book, trackers: List<Tracker>, onCompare: () -> Unit) {
    val c = Cp.colors
    val on = trackers.mapNotNull { t ->
        state.link(t.id, book.document)?.takeIf { it.externalId != null && it.source != LinkSource.NONE }?.let { t to it }
    }
    val fin = io.github.prithirajn.readync.data.ReadStatus.FINISHED
    // Finished here: a tracker is behind until it's Finished too (a progress number before the finish doesn't count).
    val behind = on.filter { (_, l) ->
        if (book.status == fin) l.lastStatus != fin else l.lastPercent != null && l.lastPercent < book.percent - 1
    }
    val text = when {
        on.isEmpty() && trackers.any { state.link(it.id, book.document)?.source == LinkSource.NONE } -> "Your trackers are off for this book"
        on.isEmpty() -> "Not on your trackers yet"
        behind.isEmpty() -> "In step on ${on.size} tracker${if (on.size == 1) "" else "s"} \u2713"
        behind.size == 1 -> "On ${on.size} tracker${if (on.size == 1) "" else "s"} \u00B7 ${behind[0].first.name} is behind (" +
            (if (book.status == fin) "not Finished yet" else "${behind[0].second.lastPercent}%") + ")"
        else -> "On ${on.size} trackers \u00B7 ${behind.size} are behind"
    }
    Row(
        Modifier.padding(top = 4.dp).clip(CpShapes.control).clickable(onClickLabel = "Compare trackers", onClick = onCompare).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(R.drawable.lucide_scale, Modifier.size(13.dp), if (behind.isEmpty()) c.quiet else c.accentText)
        HSpace(6)
        Text(text, style = CpType.small, color = if (behind.isEmpty()) c.quiet else c.accentText, maxLines = 1)
    }
}

/**
 * The Sync panel's trackers: a tile each, with a dot for how it stands there (green in step, amber
 * behind, red needs a match or a check, grey off) and a word or two under it. Tap one to open its
 * match and what to do below; the open one is ringed.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun TrackerTiles(state: Snapshot, book: Book, trackers: List<Tracker>, open: String?, onOpen: (String) -> Unit) {
    val c = Cp.colors
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
    ) {
        for (t in trackers) {
            val l = state.link(t.id, book.document)
            val (dot, word) = when {
                l?.source == LinkSource.NONE -> c.faint to "off"
                book.held && l?.externalId == null -> c.faint to "not sent"
                l?.externalId == null -> c.errorText to "needs match"
                !l.confirmed -> c.errorText to "check match"
                // An update queued for it and not gone yet (25 Dec: Finished held back by Goodreads' bot check for hours, the card silent).
                WaitingSend.of(state, t.id, book) != null -> c.warn to "waiting"
                // Finished there too: in step, whatever progress number last went before the finish.
                book.status == io.github.prithirajn.readync.data.ReadStatus.FINISHED && l.lastStatus == io.github.prithirajn.readync.data.ReadStatus.FINISHED ->
                    androidx.compose.ui.graphics.Color(0xFF5DCAA5) to "finished"
                l.lastPercent != null && l.lastPercent < book.shownPercent - 1 -> c.warn to "${l.lastPercent}% \u00B7 behind"
                else -> androidx.compose.ui.graphics.Color(0xFF5DCAA5) to (l.lastPercent?.let { "$it%" } ?: "matched")
            }
            val on = t.id == open
            androidx.compose.foundation.layout.Column(
                Modifier.width(76.dp).clip(CpShapes.control)
                    .clickable(onClickLabel = if (on) "Close ${t.name}" else "Open ${t.name}") { onOpen(t.id) }
                    .padding(vertical = 4.dp)
                    .semantics { contentDescription = "${t.name}: $word" },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box {
                    Box(if (on) Modifier.border(2.dp, c.accentText, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(2.dp) else Modifier.padding(2.dp)) {
                        ServiceTile(t.name, size = 40.dp, muted = l?.source == LinkSource.NONE)
                    }
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(12.dp).clip(androidx.compose.foundation.shape.CircleShape)
                            .background(c.page).padding(2.dp).clip(androidx.compose.foundation.shape.CircleShape).background(dot),
                    )
                }
                Text(t.name, style = CpType.small.copy(fontSize = 11.sp), color = if (on) c.text else c.textMid, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(word, style = CpType.small.copy(fontSize = 11.sp), color = if (dot == c.faint || dot == androidx.compose.ui.graphics.Color(0xFF5DCAA5)) c.quiet else dot, maxLines = 1)
            }
        }
    }
}


/**
 * An update for [book] queued for one tracker and not sent yet: what it is, why it's waiting, and
 * when it's tried next (25 Dec: Goodreads' bot check held back "Finished" for three hours and the
 * book's Goodreads card only showed the last thing that went, so it looked stuck at 99%).
 */
internal object WaitingSend {
    data class Line(val what: String, val why: String?, val nextTry: Long?)

    fun of(state: Snapshot, trackerId: String, book: Book): Line? {
        val p = state.pending[io.github.prithirajn.readync.data.Link.key(trackerId, book.document)] ?: return null
        val l = state.link(trackerId, book.document)
        if (l == null || l.externalId == null || l.source == LinkSource.NONE || !l.confirmed || book.held) return null
        val what = when {
            book.status == io.github.prithirajn.readync.data.ReadStatus.FINISHED && l.lastStatus != io.github.prithirajn.readync.data.ReadStatus.FINISHED -> "Finished"
            book.status == io.github.prithirajn.readync.data.ReadStatus.DNF && l.lastStatus != io.github.prithirajn.readync.data.ReadStatus.DNF -> "Did not finish"
            l.lastPercent != book.shownPercent -> "${book.shownPercent}%"
            else -> "An update"
        }
        val why = p.lastError ?: state.service(trackerId).lastError?.takeIf { "busy" in it || "bot check" in it || "reach" in it }
        val until = io.github.prithirajn.readync.sync.SyncEngine.busyUntil[trackerId]?.takeIf { it > System.currentTimeMillis() }
        return Line(what, why, until)
    }

    fun text(w: Line): String {
        val next = w.nextTry?.let {
            "next try about " + java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        } ?: "goes on the next sync"
        return "Waiting to send: ${w.what}" + (w.why?.let { " \u00B7 ${it.substringBefore(" (").trimEnd('.', ';')}" } ?: "") + " \u00B7 $next"
    }
}
