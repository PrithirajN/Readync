package io.github.prithirajn.readync.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import io.github.prithirajn.readync.ui.theme.Display

/**
 * The simpler start (13 Dec, after a reader called the app "do everything but read"): for a new
 * install, two questions (where you read, which tracker you use), then only what those need. The
 * Library, Highlights and Sync tabs to begin with; Discover and Stats wait in Sync › More features.
 * Installs from before keep everything as it was.
 */
internal object FirstRun {
    /** A new install's simpler layout is on. */
    const val SIMPLE = "simple"
    const val ASKED = "firstRun.asked"
    const val READS = "firstRun.reads"
    const val TRACKER = "firstRun.tracker"
    const val SHOW_DISCOVER = "tab.discover"
    const val SHOW_STATS = "tab.stats"

    /** A place you read: its name, a word on it, and where setting it up starts. */
    class Reader(val id: String, val name: String, val line: String, val full: Boolean = false)

    val readers = listOf(
        Reader("crosspoint", "CrossPoint", "The e-reader, with its own sync"),
        Reader("koreader", "KOReader", "On a Kobo, PocketBook, Kindle or phone"),
        Reader("kindle", "Kindle", "Amazon's app or e-reader", full = true),
        Reader("kobo", "Kobo", "Kobo's e-readers and app"),
        Reader("pocketbook", "PocketBook", "PocketBook's e-readers"),
        Reader("app", "A reading app", "Moon+ Reader, Librera, Readest…"),
        Reader("mihon", "Mihon", "Manga and comics"),
        Reader("audio", "Audiobooks", if (io.github.prithirajn.readync.Edition.full) "Audiobookshelf, Libby, Spotify…" else "Audiobookshelf, Spotify, Storytel…"),
        Reader("paper", "Paper books", "A photo of the page you're on"),
    )

    /** The trackers people use: one is the usual. */
    val trackers = listOf(
        "goodreads" to "Goodreads", "storygraph" to "StoryGraph", "hardcover" to "Hardcover", "fable" to "Fable",
        "pagebound" to "Pagebound", "seekquel" to "Seekquel", "literal" to "Literal", "bookwyrm" to "BookWyrm",
        "openlibrary" to "Open Library", "librarything" to "LibraryThing", "googlebooks" to "Google Books", "neodb" to "NeoDB", "popfeed" to "Popfeed", "understory" to "Understory", "oku" to "Oku",
        // The public versions send nothing to Google Books: it's a place you read, under Sources.
    ).filter { it.first != "googlebooks" || io.github.prithirajn.readync.Edition.full }

    fun simple(s: Snapshot) = s.extras[SIMPLE] == "1"
    fun reads(s: Snapshot): List<String> = s.extras[READS]?.split(',')?.filter { it.isNotBlank() }.orEmpty()
    fun tracker(s: Snapshot): String? = s.extras[TRACKER]?.takeIf { it.isNotBlank() && it != "none" }

    /** The tabs at the bottom: all five, or (the simpler layout) the three plus any switched on. */
    fun tabs(s: Snapshot): List<Tab> = if (!simple(s)) Tab.entries.toList() else Tab.entries.filter {
        when (it) {
            Tab.DISCOVER -> s.extras[SHOW_DISCOVER] == "1"
            Tab.STATS -> s.extras[SHOW_STATS] == "1"
            else -> true
        }
    }

    /** Where setting up a place you read starts: a Sync page, a tracker's sign-in, or adding a book. */
    fun goTo(reader: String): AppAction = when (reader) {
        "koreader" -> AppAction.ServicePage("kohl")
        "kindle" -> AppAction.ServicePage("kindle")
        "kobo" -> AppAction.ServicePage("link:kobo")
        "pocketbook" -> AppAction.ServicePage("link:pocketbook")
        "mihon" -> AppAction.ServicePage("mihon")
        "paper" -> AppAction.AddBook
        else -> AppAction.ServicePage("add-source")
    }
}

/**
 * The two questions, after the welcome. Where you read (one or more) and which tracker you use
 * (one; "Not yet" is fine). [onDone] gets the answers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SetupQuestions(onDone: (reads: List<String>, tracker: String?) -> Unit) {
    val c = Cp.colors
    var step by remember { mutableStateOf(0) }
    var reads by remember { mutableStateOf(listOf<String>()) }
    var tracker by remember { mutableStateOf<String?>(null) }
    val readers = FirstRun.readers.filter { !it.full || io.github.prithirajn.readync.Edition.full }
    Column(Modifier.fillMaxSize().background(c.page).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Readync", style = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 22.sp), color = c.text, modifier = Modifier.weight(1f))
            Text("${step + 1} of 2", style = CpType.small, color = c.textMid)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            Spacer(Modifier.height(12.dp))
            Text(if (step == 0) "Where do you read?" else "Which tracker do you use?", style = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 38.sp), color = c.text)
            Spacer(Modifier.height(8.dp))
            Text(
                if (step == 0) "Pick all that apply. Readync only shows you what these need."
                else "The one you'd like kept up to date. Most people use one; you can add more later.",
                style = CpType.body, color = c.textMid,
            )
            Spacer(Modifier.height(20.dp))
            if (step == 0) {
                for (r in readers) {
                    val on = r.id in reads
                    ChoiceRow(r.name, r.line, on, multi = true) { reads = if (on) reads - r.id else reads + r.id }
                }
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((id, name) in FirstRun.trackers) ChoicePill(name, tracker == id) { tracker = id }
                    ChoicePill("Not yet", tracker == "none") { tracker = "none" }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            val ready = if (step == 0) reads.isNotEmpty() else tracker != null
            BigButton(if (step == 0) "Next" else "Done", {
                if (!ready) return@BigButton
                if (step == 0) step = 1 else onDone(reads, tracker)
            }, Modifier.fillMaxWidth(), enabled = ready)
            if (step == 1) Text(
                "Back", style = CpType.bodyStrong, color = c.textMid,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp)) { step = 0 }.padding(vertical = 12.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ChoiceRow(title: String, line: String, on: Boolean, multi: Boolean, onClick: () -> Unit) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp))
            .background(if (on) c.accent.copy(alpha = 0.12f) else c.surface)
            .border(1.5.dp, if (on) c.accent else c.divider, RoundedCornerShape(16.dp))
            .bouncyClickable(RoundedCornerShape(16.dp), pressedScale = 0.98f, onClickLabel = title, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = CpType.bodyStrong, color = c.text)
            Text(line, style = CpType.small, color = c.textMid)
        }
        Box(
            Modifier.size(22.dp).clip(if (multi) RoundedCornerShape(6.dp) else CircleShape)
                .background(if (on) c.accent else c.page).border(1.5.dp, if (on) c.accent else c.divider, if (multi) RoundedCornerShape(6.dp) else CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (on) Text("✓", style = CpType.small, color = c.onAccent) }
    }
}

@Composable
private fun ChoicePill(label: String, on: Boolean, onClick: () -> Unit) {
    val c = Cp.colors
    Text(
        label, style = CpType.bodyStrong, color = if (on) c.onAccent else c.text,
        modifier = Modifier.clip(RoundedCornerShape(22.dp)).background(if (on) c.accent else c.surface)
            .border(1.5.dp, if (on) c.accent else c.divider, RoundedCornerShape(22.dp))
            .bouncyClickable(RoundedCornerShape(22.dp), onClickLabel = label, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/**
 * What Readync does, in one moving picture for the welcome: a page turned on the e-reader, and a
 * moment later the tracker shows it; then the book finished, and it's marked Read there too.
 * About six seconds, on a loop. Nothing here is real or sent.
 */
@Composable
internal fun HowItWorksDemo(modifier: Modifier = Modifier) {
    val c = Cp.colors
    val t by rememberInfiniteTransition(label = "demo").animateFloat(0f, 1f, infiniteRepeatable(tween(6400, easing = LinearEasing), RepeatMode.Restart), label = "t")
    // 0–0.45: reading up to 47%; 0.45–0.55: synced; 0.55–0.85: reading to the end; 0.85–1: finished.
    val reader = when {
        t < 0.42f -> 0.12f + (t / 0.42f) * 0.35f
        t < 0.55f -> 0.47f
        t < 0.85f -> 0.47f + ((t - 0.55f) / 0.30f) * 0.53f
        else -> 1f
    }
    val tracker = when {
        t < 0.47f -> 0.12f
        t < 0.88f -> 0.47f
        else -> 1f
    }
    val finished = t >= 0.88f
    val pulse = (t in 0.45f..0.52f) || (t in 0.86f..0.93f)
    Row(modifier.fillMaxWidth().height(190.dp), verticalAlignment = Alignment.CenterVertically) {
        // The e-reader.
        Column(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(c.inks[0].ink.copy(alpha = 0.16f)).padding(10.dp),
        ) {
            Column(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.White).padding(10.dp)) {
                repeat(7) { i -> Box(Modifier.padding(vertical = 3.dp).fillMaxWidth(if (i % 3 == 2) 0.6f else 0.95f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFFBDB3A8))) }
            }
            Spacer(Modifier.height(6.dp))
            Text("Your e-reader · ${(reader * 100).toInt()}%", style = CpType.small, color = c.text)
        }
        // The hand-off.
        Box(Modifier.width(34.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(if (pulse) 14.dp else 8.dp).clip(CircleShape).background(if (pulse) c.accent else c.divider))
        }
        // Your tracker.
        Column(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(c.surface).border(1.5.dp, if (pulse) c.accent else c.divider, RoundedCornerShape(18.dp)).padding(12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Your tracker", style = CpType.small, color = c.textMid)
            Spacer(Modifier.height(6.dp))
            Text(if (finished) "Read ✓" else "Currently reading", style = CpType.bodyStrong, color = c.text)
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(c.track)) {
                Box(Modifier.fillMaxWidth(tracker).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(c.accent))
            }
            Spacer(Modifier.height(6.dp))
            Text(if (finished) "Finished today" else "${(tracker * 100).toInt()}%", style = CpType.small, color = c.textMid)
        }
    }
}


