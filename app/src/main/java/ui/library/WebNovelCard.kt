package io.github.prithirajn.readync.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.WebNovel
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * A web novel's story on its site: status, chapters and words, its tags, a link to open it, and
 * whether you've caught up. [editing] shows the field for setting or changing the story's link.
 */
@Composable
fun WebNovelCard(vm: AppViewModel, book: Book, web: WebNovel?, grown: Boolean, editing: Boolean, onEditing: (Boolean) -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var link by remember(book.document) { mutableStateOf(web?.url ?: "") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // What the sites found for this book, looked for as soon as the card opens to pick or change.
    var found by remember(book.document) { mutableStateOf<List<io.github.prithirajn.readync.source.WebNovels.Found>?>(null) }
    var searching by remember(book.document) { mutableStateOf(false) }
    var pasting by remember(book.document) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(editing, book.document) {
        if (editing && found == null && !searching) {
            searching = true
            vm.webCandidates(book.document) { f -> found = f ?: emptyList(); searching = false }
        }
    }
    if (web == null && !editing) return
    VSpace(16)
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text(if (web?.fanfic == true) "Fan fiction" else "Web novel", style = CpType.bodyStrong, color = c.text)
            if (web != null) {
                Quiet(web.line())
                val tags = web.tags.ifEmpty { book.titleTags }
                if (tags.isNotEmpty()) Quiet(tags.take(8).joinToString(", "), color = c.faint)
                when {
                    web.ongoing && book.percent >= 98 -> Quiet("You're caught up with the latest chapter. It stays Reading on your trackers until the story is complete.", color = c.accentText)
                    web.ongoing -> Quiet("Ongoing: it isn't marked Finished when you reach the latest chapter.", color = c.faint)
                }
                if (grown) {
                    Quiet("It got longer while you read (new chapters), so its percentage is of the longer book now.", color = c.faint)
                }
                // Where you are in chapters, and what's out past it.
                val at = web.chapterAt(book.percentage)
                val behind = web.behind(book.percentage)
                if (at != null && book.percentage > 0) {
                    VSpace(6)
                    Text(
                        "About chapter $at" + (web.chapters?.let { " of $it" } ?: "") + when {
                            behind == null -> ""
                            behind == 0 -> " · caught up"
                            else -> " · $behind new since your copy"
                        },
                        style = CpType.bodyStrong, color = if ((behind ?: 0) > 0) c.accentText else c.text,
                    )
                    if ((behind ?: 0) > 0 && web.copyChapters != null) Quiet("Your copy has ${web.copyChapters} chapters. Download it again to read on; it stays the same book here.", color = c.faint)
                    // The chapter itself, from the story's chapter list, and the next one to read on the site.
                    val list = remember(web.url, web.chapters) { io.github.prithirajn.readync.source.WebChapters.cached(web.url) }
                    val here = list?.getOrNull(at - 1)
                    val next = list?.getOrNull(at)
                    if (here != null || next != null) {
                        VSpace(4)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Quiet(here?.let { io.github.prithirajn.readync.source.WebChapters.label(it) } ?: "", Modifier.weight(1f), color = c.faint, maxLines = 2)
                            next?.let { n -> PillButton("Read on", { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(n.url))) } }) }
                        }
                    }
                    // Read on the story's own site (kept in step from there).
                    web.siteRead?.let { n ->
                        Quiet("On ${web.site}: read to ${web.siteReadTitle ?: "chapter $n"}" + (if (web.siteReadAt > 0) " · " + ago(web.siteReadAt * 1000) else ""), color = c.faint)
                    }
                    // What trackers get when the story has more than your copy, or you read further on the site.
                    io.github.prithirajn.readync.sync.WebProgress.of(web, book.percent)?.let { p ->
                        Quiet("Trackers get ${p.percent}% (${p.line}), how far through the whole story you are.", color = c.faint)
                    }
                }
                web.latestTitle?.let { t ->
                    val whenText = web.latestAt?.let { a -> " · " + ago(a * 1000) } ?: ""
                    VSpace(4)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Quiet("Newest: $t$whenText", Modifier.weight(1f), color = c.faint, maxLines = 2)
                        web.latestUrl?.let { u -> PillButton("Open", { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))) } }) }
                    }
                }
                if (web.ongoing && io.github.prithirajn.readync.source.WebNovels.feedUrl(web.url) != null) {
                    Quiet("While you're reading it, new chapters are checked for every few hours, with an alert (New & upcoming).", color = c.faint)
                } else if (web.ongoing) {
                    Quiet("While you're reading it, new chapters are checked for once a day, with an alert (New & upcoming).", color = c.faint)
                }
                // The story as one EPUB on your CrossPoint, kept up as chapters come out.
                run {
                    val st by vm.state.collectAsState()
                    val canSend = remember(book.document, st.webNovels, st.extras, st.account) { sendWhat(context, st, book) == SendWhat.WEBNOVEL }
                    if (canSend) {
                        var sending by remember(book.document) { mutableStateOf(false) }
                        val dl by io.github.prithirajn.readync.sync.DeviceSends.live.collectAsState()
                        VSpace(8)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Quiet(deviceLine(st, book, dl) ?: if (st.extras[io.github.prithirajn.readync.sync.DeviceSends.autoKey(book.document)] == "1") "New chapters go to your CrossPoint by themselves" else "Read it on your CrossPoint as one book that grows with the story", Modifier.weight(1f), color = c.faint, maxLines = 2)
                            PillButton("Send to CrossPoint", { sending = true })
                        }
                        if (sending) SendToCrossPointSheet(vm, st, book) { sending = false }
                    }
                }
                // Published as books too.
                web.published?.let { n ->
                    VSpace(8)
                    Text("Published as $n book${if (n == 1) "" else "s"}" + (web.pubSeries?.let { " ($it)" } ?: ""), style = CpType.bodyStrong, color = c.text)
                    web.pubNext?.let { nx ->
                        val day = web.pubNextAt?.let { d -> java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy").format(java.time.Instant.ofEpochSecond(d).atZone(java.time.ZoneId.systemDefault())) }
                        val out = web.pubNextAt?.let { it <= System.currentTimeMillis() / 1000 } ?: false
                        Quiet("Next: " + (web.pubNextNo?.let { "Book $it, " } ?: "") + "\u201C$nx\u201D" + (day?.let { if (out) " · out $it" else " · coming $it" } ?: ""), color = c.faint)
                    }
                    web.pubUrl?.let { u -> VSpace(4); PillButton("See the books", { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))) } }) }
                }
                if (web.found && !editing) {
                    Quiet("Found by searching ${web.site}. Not this story? Tap Change.", color = c.faint)
                }
            } else {
                Quiet("Looked for on Royal Road, AO3, Scribble Hub and Wattpad. Pick the story; its details are used when adding it to a tracker, and an ongoing story isn't marked Finished when you catch up.")
            }
            if (editing) {
                VSpace(10)
                val list = found
                when {
                    searching || list == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = c.faint, strokeWidth = 2.dp)
                        HSpace(10)
                        Quiet("Searching Royal Road, AO3, Scribble Hub and Wattpad…")
                    }
                    list.isEmpty() -> {
                        // Say which sites couldn't be read, rather than that the story isn't there.
                        val trouble = io.github.prithirajn.readync.source.WebNovels.problems.entries
                            .filter { it.key in setOf("Royal Road", "AO3", "Scribble Hub", "Wattpad") }
                            .sortedBy { it.key }
                        if (trouble.isEmpty()) {
                            Quiet("None of the sites has a story by that title. Paste its link instead.", color = c.faint)
                        } else {
                            Quiet(
                                "Nothing found, but not every site could be searched: " +
                                    trouble.joinToString("; ") { "${it.key} (${it.value})" } +
                                    ". Search again in a minute, or paste the link.",
                                color = c.warn,
                            )
                        }
                    }
                    else -> CpCard {
                        list.take(6).forEachIndexed { i, f ->
                            if (i > 0) RowDivider()
                            val current = web?.url == f.url
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .bouncyClickable(androidx.compose.ui.graphics.RectangleShape, pressedScale = 0.99f, enabled = !busy && !current) {
                                        busy = true
                                        vm.setStoryLink(book.document, f.url) { e -> busy = false; error = e; if (e == null) onEditing(false) }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(f.title, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    Quiet(listOfNotNull(f.site, f.author?.let { "by $it" }).joinToString(" · "), maxLines = 1)
                                }
                                when {
                                    current -> Chip("Linked", color = c.accentText, background = c.accentTint)
                                    f.clear -> Chip("Best match", color = c.accentText, background = c.accentTint)
                                }
                            }
                        }
                    }
                }
                error?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
                if (pasting || (list != null && list.isEmpty())) {
                    VSpace(10)
                    CpTextField(link, { link = it; error = null }, "Story link", placeholder = "royalroad.com/fiction/… or archiveofourown.org/works/…")
                }
                VSpace(10)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pasting || (list != null && list.isEmpty())) {
                        PillButton(if (busy) "Reading the page…" else "Save link", {
                            if (busy) return@PillButton
                            busy = true
                            vm.setStoryLink(book.document, link) { e -> busy = false; error = e; if (e == null) onEditing(false) }
                        }, outlined = false)
                    } else {
                        PillButton("Paste a link instead", { pasting = true })
                    }
                    if (list != null && !searching) PillButton("Search again", {
                        searching = true
                        vm.webCandidates(book.document) { f -> found = f ?: emptyList(); searching = false }
                    })
                    PillButton("Cancel", { onEditing(false) })
                    if (web != null) PillButton("Not a web novel", { vm.setStoryLink(book.document, "") { onEditing(false) } }, danger = true)
                }
            } else if (web != null) {
                VSpace(10)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Open on ${web.site}", {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(web.url))) }
                    })
                    PillButton("Change", { found = null; onEditing(true) })
                }
            }
        }
    }
}
