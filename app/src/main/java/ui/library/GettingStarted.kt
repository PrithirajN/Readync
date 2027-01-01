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

private class Step(val title: String, val line: String, val done: Boolean, val go: () -> Unit)

private fun steps(s: Snapshot): List<Step> = answeredSteps(s) ?: listOf(
    Step("Connect where you read", "Your CrossPoint account, KOReader, a reading app, or add a physical book", s.account != null || s.services.values.any { it.linked && it.id !in BOOK_TRACKERS } || s.books.isNotEmpty()) { AppActions.pending.value = AppAction.Services },
    Step("Link a book tracker", "Hardcover, Goodreads, StoryGraph, Fable, Pagebound or Seekquel", s.services.values.any { it.linked && it.id in BOOK_TRACKERS }) { AppActions.pending.value = AppAction.Services },
    Step("Sync for the first time", "Pull down on Library, or tap the ribbon at the top", s.lastRun > 0 || s.services.values.any { it.lastSync > 0 }) { AppActions.pending.value = AppAction.Sync },
    Step("Set this year's goal", "How many books you'd like to read, on Stats", s.settings.yearGoal > 0) { AppActions.pending.value = AppAction.StatsTab },
)

/**
 * The first steps from the first-run answers (13 Dec; 30 Dec: the same rows as the Nearly there page),
 * then the first sync. Null when there are no answers (an install from before), and the general steps
 * are used.
 */
private fun answeredSteps(s: Snapshot): List<Step>? {
    if (FirstRun.reads(s).isEmpty()) return null
    val out = setupSteps(s).mapTo(mutableListOf()) { st -> Step(st.title, st.line, st.done) { AppActions.pending.value = st.go } }
    if (FirstRun.picked(s).isEmpty() && FirstRun.shares(s).isEmpty()) out.add(0, Step("Link a book tracker", "Hardcover, Goodreads, StoryGraph… whichever you use", FirstRun.anyTracker(s)) { AppActions.pending.value = AppAction.Services })
    out += Step("Sync for the first time", "Pull down on Library, or tap the ribbon at the top", s.extras[FirstRun.FLOWING] != null || FirstRun.bookSynced(s)) { AppActions.pending.value = AppAction.Sync }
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
    if (things) ThingsSheet { things = false }
}

private class Thing(val title: String, val line: String, val go: ((android.content.Context) -> Unit)?)

private val THINGS = listOf(
    Thing("Check a book in a shop", "Scan its barcode: whether you own it, the cheapest price online, its ratings and series.") { AppActions.pending.value = AppAction.CheckBook },
    // The reading room is left out of the tips until it's finished (5 Dec): it's listed as coming next.
    Thing("Find the books in a post", "Share a TikTok, Instagram, Threads or X post (or a screenshot) to Readync, and the books it names are found.") { AppActions.pending.value = AppAction.Posts },
    Thing("Snap a page", "Photograph the page of a physical book: your place and the passage you marked are saved.") { AppActions.pending.value = AppAction.Snap },
    Thing("Make a quote card", "Any highlight as a card or a short video to share, coloured from its cover.") { AppActions.pending.value = AppAction.Highlights },
    Thing("Watch for the next in a series", "New books in your series and by authors you've finished, counted down.") { AppActions.pending.value = AppAction.Releases },
    Thing("Track a price", "Share a bookshop's page, or import a wishlist, and you're told when it drops.") { AppActions.pending.value = AppAction.Deals },
    Thing("Your year as a story", "Wrapped: your reading as an animated story, saved as a video or GIFs.") { AppActions.pending.value = AppAction.StatsTab },
    Thing("Your library in Notion or Obsidian", "A live bookshelf with covers, charts and a page per book, kept up to date as you read.") { AppActions.pending.value = AppAction.ServicePage("share") },
    Thing("Send books to your reader", "Books from this phone, a catalog or a web novel, sent to your e-reader or another phone.") { AppActions.pending.value = AppAction.ServicePage("devices") },
    Thing("Ask who's who", "On a book's page, Remind me who… explains a character, without spoilers past your page.", null),
    Thing("Long-press the app icon", "Shortcuts to sync, add a book, snap a page or check a book in a shop.", null),
)

/** All the less obvious things, each with a way in. */
@Composable
internal fun ThingsSheet(onLeave: () -> Unit = {}, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    // The welcome pages again, over everything (4 Dec): for a look at what Readync does, any time.
    var welcome by remember { mutableStateOf(false) }
    if (welcome) WelcomeReplay { welcome = false }
    PlainSheet("Things you can do", onClose) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp), pressedScale = 0.98f, onClickLabel = "Take the tour") { onClose(); onLeave(); Tour.start() }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Take the tour", style = CpType.bodyStrong, color = c.text)
                Quiet("Where everything is, in seven stops.")
            }
            Text("Start", style = CpType.small, color = c.accentText, modifier = Modifier.padding(start = 8.dp))
        }
        RowDivider()
        for (t in THINGS) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp), pressedScale = 0.98f, onClickLabel = t.title) { t.go?.let { onClose(); onLeave(); it(context) } }.padding(vertical = 10.dp),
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

/** What the tips card shows: a thing ([index] in THINGS; -1 is the Stats and Discover switches), and what putting it away is kept as. */
internal class Tip(val index: Int, val key: String)

/**
 * The tip for [today]. A new install (30 Dec) gets none until the tour is over and a book has gone
 * from where you read to a tracker; then Stats and Discover first, and the others one by one over two
 * weeks, and then no more. Installs from before keep one a day.
 */
internal fun tipFor(s: Snapshot, today: Long): Tip? {
    if (s.extras["tips.hidden"] == "1") return null
    if (s.extras[FirstRun.TOUR] == null) return Tip((today % THINGS.size).toInt(), today.toString()).takeIf { s.extras["tips.away"] != it.key }
    if (s.extras[FirstRun.TOUR] != "done") return null
    val i = FirstRun.drip(s, today, THINGS.size + 1) ?: return null
    return Tip(i - 1, "f$i").takeIf { s.extras["tips.away"] != it.key }
}

/** Once started: one of the things Readync does, with Show all and a way to stop them. */
@Composable
internal fun DidYouKnowCard(vm: AppViewModel, s: Snapshot, tip: Tip) {
    val c = Cp.colors
    val context = LocalContext.current
    val t = THINGS.getOrNull(tip.index)
    var all by remember { mutableStateOf(false) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (t == null) "YOUR FIRST BOOK SYNCED" else "DID YOU KNOW?", style = CpType.chip, color = c.accentText, modifier = Modifier.weight(1f))
                Text("✕", style = CpType.body, color = c.faint, modifier = Modifier.clip(CircleShape).bouncyClickable(CircleShape, onClickLabel = "Put away") { vm.setExtra("tips.away", tip.key) }.padding(6.dp))
            }
            if (t == null) {
                Text("Two more tabs, if you want them", style = CpType.bodyStrong, color = c.text)
                ThreadsSwitch("Stats", "Your goal, streaks, reading speed, and your year as a story", Tab.STATS in FirstRun.tabs(s)) { vm.setExtra(FirstRun.SHOW_STATS, if (it) "1" else null) }
                ThreadsSwitch("Discover", "New books in your series, price drops and book news", Tab.DISCOVER in FirstRun.tabs(s)) { vm.setExtra(FirstRun.SHOW_DISCOVER, if (it) "1" else null) }
                return@Column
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
    if (all) ThingsSheet { all = false }
}
