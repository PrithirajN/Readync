package io.github.prithirajn.readync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.ownedByTracker
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.trackers.Trackers
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

/** The "Confirm matches" sheet, opened from Needs you or a source's page. */
object MatchReview {
    val open = mutableStateOf(false)
}

/** One tracker's match for one book, waiting on you: found (to check) or not found (to look for). */
private data class Waiting(val book: Book, val trackerId: String, val found: String?)

private fun waiting(state: Snapshot): List<Waiting> {
    val on = Trackers.all.filter { state.service(it.id).let { v -> v.linked && v.enabled } }.map { it.id }.toSet()
    return state.links.values
        .filter { it.service in on && (it.externalId == null || !it.confirmed) && it.source != LinkSource.NONE }
        .mapNotNull { l ->
            val b = state.books[l.document]?.takeIf { !it.held && !ownedByTracker(it, l.service) } ?: return@mapNotNull null
            Waiting(b, l.service, if (l.externalId != null) listOfNotNull(l.title?.let { "“$it”" }, l.author).joinToString(" · ").ifEmpty { "a book there" } else null)
        }
        .sortedWith(compareByDescending<Waiting> { it.book.timestamp }.thenBy { it.trackerId })
}

/**
 * Every match waiting on you, in one place: each book with what each tracker found for it.
 * "It's right" confirms one; "Confirm all found" confirms every found one at once; a book with no
 * match opens its page to look for one; "Don't sync" leaves that book off that tracker.
 */
@Composable
fun MatchReviewSheet(vm: AppViewModel, state: Snapshot, onClose: () -> Unit) {
    val c = Cp.colors
    val all = remember(state.links, state.books, state.services) { waiting(state) }
    LaunchedEffect(all.isEmpty()) { if (all.isEmpty()) onClose() }
    SettingsSheet("Confirm matches", onClose = onClose) {
        val found = all.filter { it.found != null }
        Quiet("Each book's first sync to a tracker waits until you've checked the book it found there. Nothing is sent before.")
        if (found.size > 1) {
            VSpace(10)
            BigButton("Confirm all ${found.size} found", { vm.confirmMatches(found.map { it.trackerId to it.book.document }) })
        }
        VSpace(12)
        RisoList {
            all.groupBy { it.book.document }.entries.forEachIndexed { i, (doc, rows) ->
                if (i > 0) RowDivider()
                val b = rows.first().book
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
                    BookCover(b.coverUrl, b.displayTitle, 40.dp, 60.dp)
                    HSpace(10)
                    Column(Modifier.weight(1f)) {
                        Text(b.displayTitle, style = CpType.bodyStrong, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        b.author?.let { Quiet(it, maxLines = 1) }
                        for (w in rows) {
                            VSpace(8)
                            val name = Trackers.byId(w.trackerId)?.name ?: w.trackerId
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ServiceTile(name, 22.dp)
                                HSpace(8)
                                Text(if (w.found != null) "$name: ${w.found}" else "$name: no match found", style = CpType.small, color = if (w.found != null) c.textMid else c.errorText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            VSpace(4)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (w.found != null) PillButton("It's right", { vm.confirmMatches(listOf(w.trackerId to doc)) }, outlined = false)
                                PillButton(if (w.found != null) "Change" else "Find it", { onClose(); AppActions.pending.value = AppAction.OpenBook(doc) })
                                Trackers.byId(w.trackerId)?.let { t -> PillButton("Don't sync", { vm.neverSync(t, doc) }, danger = true) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Two books that look like the same one, from different places, for the Library's "same book twice?" card. */
data class LikelyPair(val keep: Book, val other: Book)

/**
 * Books that look like the same book twice (the same title and author, written differently, from
 * two places: Kindle and Readest, a source and CrossPoint): the one to keep is CrossPoint's or a
 * book you added, else the one further along. Pairs you said aren't the same are left out.
 */
fun likelyPairs(state: Snapshot): List<LikelyPair> {
    val no = state.extras[NOT_SAME]?.split('\n')?.toSet().orEmpty()
    val books = state.books.values.filter { it.title != null && !it.isMangaOrComic }
    // Compared only within a few letters' bucket: a library of hundreds stays quick.
    val buckets = books.groupBy { Matcher.baseTitle(it.title!!).filter { ch -> ch.isLetterOrDigit() }.take(4) }
    val out = ArrayList<LikelyPair>()
    for (group in buckets.values) {
        if (group.size < 2) continue
        for (i in group.indices) for (j in i + 1 until group.size) {
            val a = group[i]; val b = group[j]
            if (a.origin == b.origin) continue
            if (listOf(a.document, b.document).sorted().joinToString("|") in no) continue
            if (!Matcher.sameBook(a.title!!, a.author, b.title!!, b.author) || Matcher.differentVolumes(a.title, b.title)) continue
            fun rank(x: Book) = when (x.origin) { null -> 0; "manual" -> 1; else -> 2 }
            val keep = if (rank(a) != rank(b)) (if (rank(a) < rank(b)) a else b) else if (a.percentage >= b.percentage) a else b
            out += LikelyPair(keep, if (keep === a) b else a)
        }
    }
    return out.sortedByDescending { maxOf(it.keep.timestamp, it.other.timestamp) }
}

/** Where a book came from, in a few words. */
private fun fromWhere(b: Book): String = when (val o = b.origin) {
    null -> "CrossPoint"
    "manual" -> "added by you"
    else -> Trackers.byId(o.removePrefix("history:"))?.name ?: o.replaceFirstChar { it.uppercase() }
}

/** The Library's card: the same book twice? Merge them, or say they aren't the same. */
@Composable
fun DuplicatesCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val pairs by produceState(emptyList<LikelyPair>(), state.books, state.extras[NOT_SAME]) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { likelyPairs(state) }.getOrDefault(emptyList()) }
    }
    if (pairs.isEmpty()) return
    var showAll by remember { mutableStateOf(false) }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).fillMaxWidth().clip(CpShapes.card).background(c.surface).padding(14.dp)) {
        Text(if (pairs.size == 1) "The same book twice?" else "${pairs.size} books that may be here twice", style = CpType.bodyStrong, color = c.text)
        Quiet("They look like one book from two places. Merged, its matches, highlights and the furthest place are kept.")
        for (p in (if (showAll) pairs else pairs.take(3))) {
            VSpace(10)
            Row(verticalAlignment = Alignment.CenterVertically) {
                BookCover(p.keep.coverUrl ?: p.other.coverUrl, p.keep.displayTitle, 34.dp, 51.dp)
                HSpace(10)
                Column(Modifier.weight(1f)) {
                    Text(p.keep.displayTitle, style = CpType.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Quiet("${fromWhere(p.keep)} (${p.keep.percent}%) and ${fromWhere(p.other)} (${p.other.percent}%)" +
                        if (p.other.displayTitle != p.keep.displayTitle) " · “${p.other.displayTitle}”" else "", maxLines = 2)
                }
            }
            VSpace(6)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Merge", { vm.merge(p.other.document, p.keep.document, stats = false) { } }, outlined = false)
                PillButton("Not the same", { vm.notSameBooks(p.keep.document, p.other.document) })
            }
        }
        if (pairs.size > 3 && !showAll) { VSpace(8); PillButton("Show all ${pairs.size}", { showAll = true }) }
    }
}
