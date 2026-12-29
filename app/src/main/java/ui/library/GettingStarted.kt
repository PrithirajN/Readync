package io.github.prithirajn.readync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

// Getting started, "Did you know?" and "Things you can do" (4 Dec): the first steps ticked off as
// they're done, then one of the less obvious things Readync does each day, and all of them in a sheet.

private val TRACKERS = setOf("hardcover", "goodreads", "storygraph", "fable", "pagebound", "seekquel", "literal", "bookwyrm", "librarything", "neodb", "popfeed", "understory", "oku")

private class Step(val title: String, val line: String, val done: Boolean, val go: () -> Unit)

private fun steps(s: Snapshot): List<Step> = answeredSteps(s) ?: listOf(
    Step("Connect where you read", "Your CrossPoint account, KOReader, a reading app, or add a paper book", s.account != null || s.services.values.any { it.linked && it.id !in TRACKERS } || s.books.isNotEmpty()) { AppActions.pending.value = AppAction.Services },
    Step("Link a book tracker", "Hardcover, Goodreads, StoryGraph, Fable, Pagebound or Seekquel", s.services.values.any { it.linked && it.id in TRACKERS }) { AppActions.pending.value = AppAction.Services },
    Step("Sync for the first time", "Pull down on Library, or tap the ribbon at the top", s.lastRun > 0 || s.services.values.any { it.lastSync > 0 }) { AppActions.pending.value = AppAction.Sync },
    Step("Set this year's goal", "How many books you'd like to read, on Stats", s.settings.yearGoal > 0) { AppActions.pending.value = AppAction.StatsTab },
)

/**
 * The first steps from the first-run answers (13 Dec): connecting each place you said you read,
 * then linking the tracker you named, then the first sync. Null when there are no answers (an
 * install from before), and the general steps are used.
 */
private fun answeredSteps(s: Snapshot): List<Step>? {
    val reads = FirstRun.reads(s).takeIf { it.isNotEmpty() } ?: return null
    val linkedSource = s.account != null || s.services.values.any { it.linked && it.id !in TRACKERS } || s.books.isNotEmpty()
    val names = FirstRun.readers.associate { it.id to it.name }
    val out = mutableListOf<Step>()
    for (r in reads.take(2)) {
        val done = when (r) {
            "crosspoint" -> s.account != null
            "kobo", "pocketbook" -> s.service(r).linked
            "mihon" -> s.mihon != null || s.mangaLinks.sendPair != null
            "paper" -> s.books.isNotEmpty()
            "koreader" -> linkedSource || io.github.prithirajn.readync.sync.KoCalibreReceive.readerOn(s)
            else -> linkedSource
        }
        val name = names[r] ?: "where you read"
        out += Step(if (r == "paper") "Add the book you're reading" else "Connect $name", when (r) {
            "crosspoint" -> "Sign in to CrossPoint Sync"
            "koreader" -> "Its books, highlights and notes, with nothing to install on the reader"
            "paper" -> "A photo of its cover or barcode"
            "mihon" -> "Its backups, on this phone or another"
            else -> "Readync reads where you are, nothing else"
        }, done) { AppActions.pending.value = FirstRun.goTo(r) }
    }
    FirstRun.tracker(s)?.let { id ->
        val name = FirstRun.trackers.firstOrNull { it.first == id }?.second ?: id
        out += Step("Link $name", "Where your progress, finished books and ratings will go", s.service(id).linked) { AppActions.pending.value = AppAction.ServicePage("link:$id") }
    } ?: run {
        out += Step("Link a book tracker", "Hardcover, Goodreads, StoryGraph… whichever you use", s.services.values.any { it.linked && it.id in TRACKERS }) { AppActions.pending.value = AppAction.Services }
    }
    out += Step("Sync for the first time", "Pull down on Library, or tap the ribbon at the top", s.lastRun > 0 || s.services.values.any { it.lastSync > 0 }) { AppActions.pending.value = AppAction.Sync }
    return out
}

/** Whether Library should show Getting started: some step left, and not put away. */
internal fun showGettingStarted(s: Snapshot) = s.extras["gettingStarted.hidden"] != "1" && steps(s).any { !it.done }

/** The first steps, ticked off as they're done; put away for good with Hide. */
@Composable
internal fun GettingStartedCard(vm: AppViewModel, s: Snapshot) {
    val c = Cp.colors
    val list = steps(s)
    var things by remember { mutableStateOf(false) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Getting started", style = CpType.bodyStrong, color = c.text)
                    Quiet("${list.count { it.done }} of ${list.size} done")
                }
                Text("Hide", style = CpType.small, color = c.textMid, modifier = Modifier.clip(RoundedCornerShape(10.dp)).bouncyClickable(RoundedCornerShape(10.dp)) { vm.setExtra("gettingStarted.hidden", "1") }.padding(8.dp))
            }
            // A bar of the steps done.
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                list.forEachIndexed { i, st -> Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(if (st.done) c.inks[i % c.inks.size].ink else c.track)) }
            }
            for (st in list) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).bouncyClickable(RoundedCornerShape(10.dp), pressedScale = 0.98f, onClickLabel = st.title) { if (!st.done) st.go() }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(22.dp).clip(CircleShape).background(if (st.done) c.accent else c.track), contentAlignment = Alignment.Center) {
                        if (st.done) Text("✓", style = CpType.small, color = c.onAccent)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(st.title, style = CpType.body, color = if (st.done) c.faint else c.text, textDecoration = if (st.done) TextDecoration.LineThrough else null)
                        if (!st.done) Quiet(st.line)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("Things you can do with Readync", style = CpType.bodyStrong, color = c.accentText, modifier = Modifier.clip(RoundedCornerShape(10.dp)).bouncyClickable(RoundedCornerShape(10.dp)) { things = true }.padding(vertical = 8.dp))
        }
    }
    if (things) ThingsSheet({ vm.startSample() }) { things = false }
}

private class Thing(val title: String, val line: String, val go: ((android.content.Context) -> Unit)?)

private val THINGS = listOf(
    Thing("Check a book in a shop", "Scan its barcode: whether you own it, the cheapest price online, its ratings and series.") { AppActions.pending.value = AppAction.CheckBook },
    // The reading room is left out of the tips until it's finished (5 Dec): it's listed as coming next.
    Thing("Find the books in a post", "Share a TikTok, Instagram, Threads or X post (or a screenshot) to Readync, and the books it names are found.") { AppActions.pending.value = AppAction.Posts },
    Thing("Snap a page", "Photograph the page of a paper book: your place and the passage you marked are saved.") { AppActions.pending.value = AppAction.Snap },
    Thing("Make a quote card", "Any highlight as a card or a short video to share, coloured from its cover.") { AppActions.pending.value = AppAction.Highlights },
    Thing("Watch for the next in a series", "New books in your series and by authors you've finished, counted down.") { AppActions.pending.value = AppAction.Releases },
    Thing("Track a price", "Share a bookshop's page, or import a wishlist, and you're told when it drops.") { AppActions.pending.value = AppAction.Deals },
    Thing("Your year as a story", "Wrapped: your reading as an animated story, saved as a video or GIFs.") { AppActions.pending.value = AppAction.StatsTab },
    Thing("Ask who's who", "On a book's page, Remind me who… explains a character, without spoilers past your page.", null),
    Thing("Long-press the app icon", "Shortcuts to sync, add a book, snap a page or check a book in a shop.", null),
)

/** All the less obvious things, each with a way in. */
@Composable
internal fun ThingsSheet(onSample: (() -> Unit)? = null, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    // The welcome pages again, over everything (4 Dec): for a look at what Readync does, any time.
    var welcome by remember { mutableStateOf(false) }
    if (welcome) io.github.prithirajn.readync.ui.WelcomeReplay(onSample?.let { go -> { onClose(); go() } }) { welcome = false }
    PlainSheet("Things you can do", onClose) {
        // The sample library, to see everything with books in it (nothing of yours is touched).
        onSample?.let { go ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp), pressedScale = 0.98f, onClickLabel = "Open the sample library") { onClose(); go() }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Look around the sample library", style = CpType.bodyStrong, color = c.text)
                    Quiet("Twenty classics, read over the last months: every screen with books in it. Yours stays as it is, and nothing is sent.")
                }
                Text("Open", style = CpType.small, color = c.accentText, modifier = Modifier.padding(start = 8.dp))
            }
            RowDivider()
        }
        for (t in THINGS) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp), pressedScale = 0.98f, onClickLabel = t.title) { t.go?.let { onClose(); it(context) } }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = CpType.bodyStrong, color = c.text)
                    Quiet(t.line)
                }
                if (t.go != null) Text("Open", style = CpType.small, color = c.accentText, modifier = Modifier.padding(start = 8.dp))
            }
            RowDivider()
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp), pressedScale = 0.98f, onClickLabel = "See the welcome again") { welcome = true }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("See the welcome again", style = CpType.bodyStrong, color = c.text)
                Quiet("The three pages on what Readync does, as a new reader sees them.")
            }
            Text("Open", style = CpType.small, color = c.accentText, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** Once started: one of the things each day, with Show all and a way to stop them. */
@Composable
internal fun DidYouKnowCard(vm: AppViewModel, s: Snapshot) {
    if (s.extras["tips.hidden"] == "1") return
    val c = Cp.colors
    val context = LocalContext.current
    val day = java.time.LocalDate.now().toEpochDay()
    if (s.extras["tips.away"] == day.toString()) return
    val t = THINGS[(day % THINGS.size).toInt()]
    var all by remember { mutableStateOf(false) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("DID YOU KNOW?", style = CpType.chip, color = c.accentText, modifier = Modifier.weight(1f))
                Text("✕", style = CpType.body, color = c.faint, modifier = Modifier.clip(CircleShape).bouncyClickable(CircleShape, onClickLabel = "Not today") { vm.setExtra("tips.away", day.toString()) }.padding(6.dp))
            }
            Text(t.title, style = CpType.bodyStrong, color = c.text)
            Quiet(t.line)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (t.go != null) PillButton("Try it", { t.go.invoke(context) }, outlined = false)
                PillButton("All of them", { all = true })
            }
            Text("Stop these tips", style = CpType.small, color = c.faint, modifier = Modifier.padding(top = 10.dp).clip(RoundedCornerShape(8.dp)).bouncyClickable(RoundedCornerShape(8.dp)) { vm.setExtra("tips.hidden", "1") })
        }
    }
    if (all) ThingsSheet({ vm.startSample() }) { all = false }
}
