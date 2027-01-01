package io.github.prithirajn.readync.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import io.github.prithirajn.readync.R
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
 * The simpler start (13 Dec, after a reader called the app "do everything but read"; redone 30 Dec):
 * for a new install, two questions (where you read, which trackers you use), a page with only what
 * those need, a short tour, and the rest once a book has really gone from one to the other. The
 * Library, Highlights and Sync tabs to begin with; Discover and Stats wait in Sync › More features.
 * Installs from before keep everything as it was.
 */
internal object FirstRun {
    /** A new install's simpler layout is on. */
    const val SIMPLE = "simple"
    const val ASKED = "firstRun.asked"
    const val READS = "firstRun.reads"
    /** The trackers picked, comma-joined ("none": not using one yet). */
    const val TRACKER = "firstRun.tracker"
    /** Where your highlights should go, comma-joined (Notion, X, …): asked under the trackers. */
    const val SHARES = "firstRun.shares"
    /** "1" while the Nearly there page is up. */
    const val SETUP = "firstRun.setup"
    /** The app tour: "wait" on a new install, "done" once seen or skipped; nothing on older installs. */
    const val TOUR = "firstRun.tour"
    /** The day (epoch days) a book first went from a source to a tracker: the other features start then. */
    const val FLOWING = "firstRun.flowing"
    /** The day the setup was left, for asking now and then whether something is wrong while nothing has synced. */
    const val SINCE = "firstRun.since"
    /** The last of those turns put away; how many were shown ("turn,count"); and "1" once told not to ask again. */
    const val HELP_SEEN = "firstRun.helpSeen"
    const val HELP_SHOWN = "firstRun.helpShown"
    const val HELP_OFF = "firstRun.helpOff"
    /** From this showing on, the card can be stopped for good. */
    const val HELP_STOPPABLE = 10
    const val SHOW_DISCOVER = "tab.discover"
    const val SHOW_STATS = "tab.stats"

    /** How long the other features are spread over, once a book has synced. */
    const val DRIP_DAYS = 14

    /**
     * A place you read: its name, a word on it, and its mark ([logo]: the name its app icon goes by,
     * else [icon]). [short]: how it's named in a sentence.
     */
    class Reader(val id: String, val name: String, val line: String, val full: Boolean = false, val logo: String? = null, val icon: Int = 0, val short: String = name)

    val readers = listOf(
        Reader("kobo", "Kobo", "E-readers and app", logo = "Kobo"),
        Reader("koreader", "KOReader", "On any device", logo = "KOReader"),
        Reader("kindle", "Kindle", "App or e-reader", full = true, logo = "Kindle"),
        Reader("app", "A reading app", "Moon+, Librera, Readest…", icon = R.drawable.lucide_book_open, short = "your reading app"),
        Reader("audio", "Audiobooks", if (io.github.prithirajn.readync.Edition.full) "Audiobookshelf, Libby…" else "Audiobookshelf, Spotify…", icon = R.drawable.lucide_headphones, short = "your audiobooks"),
        Reader("paper", "Physical books", "Your phone's camera helps", icon = R.drawable.lucide_camera),
        Reader("mihon", "Mihon", "Manga and comics", logo = "Mihon"),
        Reader("pocketbook", "PocketBook", "E-readers", logo = "PocketBook"),
        Reader("crosspoint", "Xteink e-readers", "Through CrossPoint", logo = "CrossPoint", short = "your Xteink"),
        Reader("other", "Something else", "See the full list next", icon = R.drawable.lucide_plus, short = "where you read"),
    )

    /** The trackers people use. */
    val trackers = listOf(
        "goodreads" to "Goodreads", "storygraph" to "StoryGraph", "hardcover" to "Hardcover", "fable" to "Fable",
        "pagebound" to "Pagebound", "seekquel" to "Seekquel", "literal" to "Literal", "bookwyrm" to "BookWyrm",
        "openlibrary" to "Open Library", "librarything" to "LibraryThing", "googlebooks" to "Google Books", "neodb" to "NeoDB", "popfeed" to "Popfeed", "understory" to "Understory", "oku" to "Oku",
        // The public versions send nothing to Google Books: it's a place you read, under Sources.
    ).filter { it.first != "googlebooks" || io.github.prithirajn.readync.Edition.full }

    /** For manga, asked only of who reads in Mihon. */
    val mangaTrackers = listOf("anilist" to "AniList", "myanimelist" to "MyAnimeList", "kitsu" to "Kitsu")

    /** The first ones shown; the rest wait under Show more. */
    const val MAIN_TRACKERS = 6

    fun simple(s: Snapshot) = s.extras[SIMPLE] == "1"
    fun reads(s: Snapshot): List<String> = s.extras[READS]?.split(',')?.filter { it.isNotBlank() }.orEmpty()
    /** Every tracker picked, in the order they were. */
    fun picked(s: Snapshot): List<String> = s.extras[TRACKER]?.split(',')?.filter { it.isNotBlank() && it != "none" }.orEmpty()
    fun shares(s: Snapshot): List<String> = s.extras[SHARES]?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    /** Where highlights can go besides a tracker: notes first, then the social networks this version has. */
    val sharePlaces: List<Pair<String, String>> get() = listOf("notion" to "Notion", "obsidian" to "Obsidian", "readwise" to "Readwise") + SocialNets.all().map { it.id to it.name }.sortedBy { if (it.first == "x") 0 else 1 }

    fun shareOn(s: Snapshot, id: String) = when (id) {
        "notion" -> s.notionToken != null
        "obsidian" -> s.obsidianFolder != null
        "readwise" -> s.readwiseToken != null
        else -> SocialNets.connected(s, id)
    }

    /** Something of yours has gone to one of them. */
    private fun shared(s: Snapshot, id: String) = shareOn(s, id) && when (id) {
        "notion" -> s.notionPages.isNotEmpty() || s.notionDone.isNotEmpty()
        "obsidian" -> io.github.prithirajn.readync.sync.ObsidianShelf.notes(s) > 0
        "readwise" -> s.readwiseDone.isNotEmpty()
        else -> s.threadsPostLog.isNotEmpty()
    }

    fun trackerName(id: String) = (trackers + mangaTrackers).firstOrNull { it.first == id }?.second ?: id

    /** Whether a tracker is signed in to (AniList and MyAnimeList are kept apart from the rest). */
    fun trackerOn(s: Snapshot, id: String) = when (id) { "anilist" -> s.anilist != null; "myanimelist" -> s.mal != null; else -> s.service(id).linked }
    fun anyTracker(s: Snapshot) = s.anilist != null || s.mal != null || s.services.values.any { it.linked && it.id in BOOK_TRACKERS }

    private val AUDIO = setOf("audiobookshelf", "spotify", "storytel", "jellyfin", "emby", "plex")

    /** Something your books come from is connected (not counting ones you added yourself). */
    fun anySource(s: Snapshot) = s.account != null || s.kosync != null || s.moon != null || s.kindle != null || s.libby != null || s.audible != null ||
        s.hoopla != null || s.everand != null || s.mihon != null || s.mangaLinks.sendPair != null || clippingsIn(s) || koReaderOn(s) || s.koLocal != null || s.koHl != null ||
        io.github.prithirajn.readync.source.Librera.folder(s) != null || io.github.prithirajn.readync.source.KoboFile.on(s) ||
        io.github.prithirajn.readync.source.BookFunnel.on(s) || io.github.prithirajn.readync.source.Arcs.linked(s).isNotEmpty() ||
        s.services.values.any { it.linked && it.id !in BOOK_TRACKERS }

    /** Whether a place you said you read is connected. */
    fun readerOn(s: Snapshot, id: String): Boolean = when (id) {
        "crosspoint" -> s.account != null
        "kindle" -> s.kindle != null || clippingsIn(s)
        "kobo" -> s.service("kobo").linked || io.github.prithirajn.readync.source.KoboFile.on(s)
        "pocketbook" -> s.service("pocketbook").linked
        "mihon" -> s.mihon != null || s.mangaLinks.sendPair != null
        "koreader" -> koReaderOn(s) || s.koLocal != null || s.koHl != null || s.kosync != null
        "paper" -> s.books.values.any { io.github.prithirajn.readync.sync.ManualBooks.isManual(it) }
        "audio" -> s.audible != null || s.libby != null || s.hoopla != null || s.everand != null || s.services.values.any { it.linked && it.id in AUDIO }
        "app" -> s.moon != null || io.github.prithirajn.readync.source.Librera.folder(s) != null || s.kosync != null ||
            s.services.values.any { it.linked && it.id !in BOOK_TRACKERS && it.id !in AUDIO && it.id != "kobo" && it.id != "pocketbook" }
        else -> anySource(s)
    }

    /** A book has gone from somewhere you read to a tracker you use: the main thing works. */
    fun bookSynced(s: Snapshot): Boolean {
        if (!anySource(s) && s.books.isEmpty()) return false
        val picked = picked(s)
        if (picked.isEmpty() && shares(s).any { shared(s, it) }) return true
        // The ones picked at the start, unless you ended up with others.
        val ids = picked.filter { trackerOn(s, it) }.ifEmpty { s.services.values.filter { it.linked && it.id in BOOK_TRACKERS }.map { it.id } }.toSet()
        return s.sent.any { (k, v) -> v.isNotEmpty() && k.substringBefore('|') in ids && k.substringAfter('|') in s.books }
    }

    /**
     * Which of [count] features to show [today]: one at a time, spread evenly over [DRIP_DAYS] from the
     * day the first book synced; null before that and after the last.
     */
    fun drip(s: Snapshot, today: Long, count: Int): Int? {
        val from = s.extras[FLOWING]?.toLongOrNull() ?: return null
        val day = today - from
        if (day !in 0 until DRIP_DAYS || count <= 0) return null
        return (day * count / DRIP_DAYS).toInt()
    }

    /**
     * Whether to ask if something's wrong: no book has got through yet, and it's one of the days for it
     * after setting up (1, 2, 4, 6, 8, 11, 14, 17, 21 and 25 days on, then weekly). Gives the turn it is, so putting the
     * card away lasts until the next; null when there's nothing to ask.
     */
    fun helpTurn(s: Snapshot, today: Long): Int? {
        if (s.extras[FLOWING] != null || s.extras[HELP_OFF] == "1") return null
        val age = (today - (s.extras[SINCE]?.toLongOrNull() ?: return null)).toInt()
        val turn = if (age > 25) 25 + (age - 25) / 7 * 7 else listOf(25, 21, 17, 14, 11, 8, 6, 4, 2, 1).firstOrNull { age >= it } ?: return null
        return turn.takeIf { (s.extras[HELP_SEEN]?.toIntOrNull() ?: 0) < it }
    }

    /** How often the card has been shown, this [turn] counted. */
    fun helpCount(s: Snapshot, turn: Int): Int {
        val (last, n) = s.extras[HELP_SHOWN]?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: listOf(0, 0)
        return if (last == turn) n else n + 1
    }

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
        "crosspoint" -> AppAction.ServicePage("crosspoint")
        "koreader" -> AppAction.ServicePage("kohl")
        "kindle" -> AppAction.ServicePage("kindle")
        "kobo" -> AppAction.ServicePage("link:kobo")
        "pocketbook" -> AppAction.ServicePage("link:pocketbook")
        "mihon" -> AppAction.ServicePage("mihon")
        "paper" -> AppAction.AddBook
        else -> AppAction.ServicePage("add-source")
    }

    fun goToShare(id: String): AppAction = AppAction.ServicePage(if (id in setOf("notion", "obsidian", "readwise")) id else "social:$id")

    /** Where signing in to a tracker is. */
    fun goToTracker(id: String): AppAction = if (id == "anilist" || id == "myanimelist") AppAction.ServicePage("mihon") else AppAction.ServicePage("link:$id")
}

/** A headline in the app's own hand: plain words, and the ones between asterisks under a stroke of marker. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarkedHeadline(text: String, ink: Color, size: Int = 36, modifier: Modifier = Modifier) {
    val c = Cp.colors
    val style = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = (size * 1.16f).sp)
    // Read out as one sentence, not word by word.
    Column(modifier.clearAndSetSemantics { contentDescription = text.replace("*", "").replace('\n', ' '); heading() }) {
        for (line in text.split('\n')) {
            // Each run of plain words can wrap; a marked run keeps its stroke whole.
            FlowRow {
                line.split('*').forEachIndexed { i, run ->
                    if (run.isEmpty()) return@forEachIndexed
                    if (i % 2 == 1) Text(run, style = style, color = c.text, modifier = Modifier.hiMarker(ink.copy(alpha = if (c.isDark) 0.5f else 0.6f), key = text))
                    else run.split(' ').filter { it.isNotEmpty() }.let { words -> words.forEach { Text("$it ", style = style, color = c.text) } }
                }
            }
        }
    }
}

/**
 * The two questions, after the welcome: where you read, and which trackers you use (as many as you
 * like of each), with where your highlights should go under those, for who only wants to share them. Every choice is a card with the app's own icon. [onDone] gets the answers.
 */
@Composable
internal fun SetupQuestions(onBack: () -> Unit, onDone: (reads: List<String>, trackers: List<String>, shares: List<String>) -> Unit) {
    val c = Cp.colors
    var step by rememberSaveable { mutableStateOf(0) }
    var readsKept by rememberSaveable { mutableStateOf("") }
    var pickedKept by rememberSaveable { mutableStateOf("") }
    var more by rememberSaveable { mutableStateOf(false) }
    var sharesKept by rememberSaveable { mutableStateOf("") }
    val shares = sharesKept.split(',').filter { it.isNotEmpty() }
    val reads = readsKept.split(',').filter { it.isNotEmpty() }
    val picked = pickedKept.split(',').filter { it.isNotEmpty() }
    val readers = FirstRun.readers.filter { !it.full || io.github.prithirajn.readync.Edition.full }
    fun flip(l: List<String>, id: String) = (if (id in l) l - id else l + id).joinToString(",")
    val back = { if (step == 1) step = 0 else onBack() }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().background(c.page).statusBarsPadding().navigationBarsPadding()) {
        FirstRunBar("${step + 1} of 2")
        // Each question from its own top.
        val scrolls = listOf(rememberScrollState(), rememberScrollState())
        Column(Modifier.weight(1f).verticalScroll(scrolls[step]).padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(8.dp))
            androidx.compose.runtime.key(step) {
                MarkedHeadline(if (step == 0) "Where do\n*you read?*" else "Which tracker\n*do you use?*", c.inks[if (step == 0) 0 else 3].ink, 34, Modifier.padding(horizontal = 4.dp))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (step == 0) "Pick all that apply. Readync only shows you what these need."
                else "Pick every one you use. Readync keeps them all in step.",
                style = CpType.body, color = c.textMid, modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(18.dp))
            if (step == 0) TileGrid(readers) { r, m ->
                ChoiceTile(r.name, r.line, r.id in reads, c.inks[readers.indexOf(r) % c.inks.size].ink, r.logo, r.icon, m) { readsKept = flip(reads, r.id) }
            } else {
                val all = FirstRun.trackers
                val list = all.take(FirstRun.MAIN_TRACKERS) + (if ("mihon" in reads) FirstRun.mangaTrackers else emptyList()) +
                    // One picked under Show more stays in sight.
                    all.drop(FirstRun.MAIN_TRACKERS).filter { more || it.first in picked }
                TileGrid(list) { (id, name), m -> ChoiceTile(name, null, id in picked, c.inks[list.indexOfFirst { it.first == id } % c.inks.size].ink, name, 0, m) { pickedKept = flip(picked, id) } }
                if (!more) Text(
                    "Show more trackers", style = CpType.bodyStrong, color = c.accentText, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp)) { more = true }.padding(vertical = 12.dp),
                )
                // For who keeps no tracker, or wants both: their highlights sent somewhere.
                Spacer(Modifier.height(20.dp))
                Text("Simply want to share your thoughts through highlights?", style = CpType.section, color = c.text, modifier = Modifier.padding(horizontal = 4.dp))
                Spacer(Modifier.height(4.dp))
                Text("Pick where they should go, with or without a tracker.", style = CpType.body, color = c.textMid, modifier = Modifier.padding(horizontal = 4.dp))
                Spacer(Modifier.height(12.dp))
                val places = FirstRun.sharePlaces
                TileGrid(places) { (id, name), m -> ChoiceTile(name, null, id in shares, c.inks[places.indexOfFirst { it.first == id } % c.inks.size].ink, name, 0, m) { sharesKept = flip(shares, id) } }
            }
            Spacer(Modifier.height(16.dp))
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            val ready = if (step == 0) reads.isNotEmpty() else picked.isNotEmpty() || shares.isNotEmpty()
            BigButton(if (step == 0) "Next" else "Next: sign in", {
                if (!ready) return@BigButton
                if (step == 0) step = 1 else onDone(reads, picked, shares)
            }, Modifier.fillMaxWidth(), enabled = ready)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                QuietLink("Back", back)
                if (step == 1) { Spacer(Modifier.width(16.dp)); QuietLink("I don't use one yet") { onDone(reads, emptyList(), shares) } }
            }
        }
    }
}

/** The name at the top of every first-run page, with a word on the right. */
@Composable
internal fun FirstRunBar(right: String) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Readync", style = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 22.sp), color = c.text, modifier = Modifier.weight(1f))
        Text(right, style = CpType.small, color = c.textMid)
    }
}

/** A plain word to tap, under a page's main button. */
@Composable
internal fun QuietLink(text: String, onClick: () -> Unit) = Text(
    text, style = CpType.bodyStrong, color = Cp.colors.textMid, textAlign = TextAlign.Center,
    modifier = Modifier.clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp), onClickLabel = text, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
)

/** Cards two to a row, each row as tall as its taller one. */
@Composable
private fun <T> TileGrid(items: List<T>, tile: @Composable (T, Modifier) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (pair in items.chunked(2)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (i in pair) tile(i, Modifier.weight(1f).fillMaxHeight())
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** One choice: its icon, its name (marked once picked), a word on it, and a tick. */
@Composable
private fun ChoiceTile(title: String, line: String?, on: Boolean, ink: Color, logo: String?, icon: Int, modifier: Modifier, onClick: () -> Unit) {
    val c = Cp.colors
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.clip(shape).background(c.surface).border(2.dp, if (on) ink else c.divider, shape)
            .semantics { selected = on }
            .bouncyClickable(shape, pressedScale = 0.97f, role = Role.Checkbox, onClickLabel = title, onClick = onClick)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            PlaceMark(logo, icon, ink)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(22.dp).clip(CircleShape).background(if (on) ink else c.page).border(1.5.dp, if (on) ink else c.divider, CircleShape),
                contentAlignment = Alignment.Center,
            ) { if (on) Text("✓", style = CpType.small, color = c.onAccent) }
        }
        Spacer(Modifier.height(10.dp))
        Text(title, style = CpType.bodyStrong, color = c.text, modifier = if (on) Modifier.hiMarker(ink.copy(alpha = if (c.isDark) 0.45f else 0.55f), key = on) else Modifier)
        if (line != null) Text(line, style = CpType.small, color = c.textMid)
    }
}

/** An app's own icon, or a drawn one on a square of its ink. */
@Composable
internal fun PlaceMark(logo: String?, icon: Int, ink: Color) {
    if (logo != null) ServiceTile(logo, 38.dp)
    else Box(Modifier.size(38.dp).clip(serviceTileShape(38.dp)).background(ink), contentAlignment = Alignment.Center) { LucideIcon(icon, Modifier.size(20.dp), Cp.colors.onAccent) }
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


