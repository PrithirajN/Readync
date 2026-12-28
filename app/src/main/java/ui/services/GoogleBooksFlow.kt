package io.github.prithirajn.readync.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.Edition
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.sync.PlayBooksWatcher
import io.github.prithirajn.readync.trackers.GoogleBooksTracker
import io.github.prithirajn.readync.trackers.PlayBooksSeen
import io.github.prithirajn.readync.trackers.Tracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/*
 * Google Books. The public versions have no Google sign-in (5.28.2): the Play Books version reads the
 * Play Books app (PlayBooksSetupSheet), the main one says how to get it (PlayBooksVersionSheet). In the
 * full app, since Google switched reading positions off for apps (26 Dec): first what it can and
 * can't do (read to the end and ticked before signing in), then your Play Books library to put on
 * shelves by hand, and the Play Books screen reader (PlayBooksWatcher) for progress on its own.
 */

@Composable
private fun Bullets(items: List<String>) {
    val c = Cp.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in items) Row {
            Text("•", style = CpType.body, color = c.quiet)
            HSpace(8)
            Text(i, style = CpType.body, color = c.textMid)
        }
    }
}

@Composable
private fun Heading(text: String) {
    VSpace(18)
    Text(text, style = CpType.bodyStrong, color = Cp.colors.text)
    VSpace(8)
}

/** Before Google's sign-in: what Google Books can and can't do here. Continue waits until it's read and ticked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoogleBooksIntroSheet(onContinue: () -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    val scroll = rememberScrollState()
    var ticked by remember { mutableStateOf(false) }
    val atEnd = scroll.maxValue == 0 || scroll.value >= scroll.maxValue - 24
    var readToEnd by remember { mutableStateOf(false) }
    if (atEnd && !readToEnd) readToEnd = true
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Google Books in Readync", style = CpType.section, color = c.text)
            VSpace(4)
            Text("Google giveth, and Google taketh away.", style = CpType.body, color = c.quiet)
            VSpace(12)
            Text("Google lets other apps see only a corner of Play Books. Here's what made it through.", style = CpType.body, color = c.textMid)
            Heading("What Readync can do")
            Bullets(listOf(
                "See every book in your Play Books library, bought and uploaded, with title, author and cover.",
                "Bring in your Play Books highlights and notes, and pass them on to your other trackers. Google kept this one. We're as surprised as you.",
                "Keep Google's shelves (To read, Reading now, Have read) in step with your reading. They still exist, at books.google.com › My library. The Play Books app just stopped showing them, so you probably forgot they were there.",
            ))
            Heading("What Google switched off for everyone")
            Bullets(listOf(
                "How far you are in a book, in both directions. Ask Google today and it replies, word for word, \"Operation is not implemented, or supported, or enabled.\" It used to be.",
                "Which books you're reading or have finished in Play Books. Your progress is there in Play Books; Google just won't share it.",
                "The shelves you make in the Play Books app. Google never offered those to other apps.",
            ))
            VSpace(14)
            Text("So after you sign in, you'll see your whole library and pick a shelf for each book yourself. It's the old-fashioned way, courtesy of Google.", style = CpType.body, color = c.textMid)
            Heading("Want progress anyway?")
            Text("Google won't hand it over, but your phone can see it: the Play Books app shows \"7% complete\" right under each book. Readync can read that from the screen while you have Play Books open, using Android's screen-reading permission, limited to Play Books only. For audiobooks, Readync can also follow Play Books' player to the second. Both are optional, and you can set them up after signing in.", style = CpType.body, color = c.textMid)
            VSpace(10)
            Bullets(listOf(
                "Play Books has to be installed on this phone, the same one as Readync, signed in to the same Google account. Readync can only see what the Play Books app on this phone shows.",
                "Reading on another phone, a tablet or the web comes through the next time you open Play Books here.",
            ))
            Heading("Heads-up: Google's scary screen")
            Text("When you sign in, Google will show \"Google hasn't verified this app\". That's because Readync is a one-person app that hasn't been through Google's long review, not because anything is wrong. You sign in on Google's own page, and Readync never sees your password.", style = CpType.body, color = c.textMid)
            VSpace(12)
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(io.github.prithirajn.readync.R.drawable.google_unverified),
                contentDescription = "Google's screen: Google hasn't verified this app, with the link Go to Readync (unsafe) inside the red box",
                modifier = Modifier.fillMaxWidth(0.8f).align(Alignment.CenterHorizontally).clip(CpShapes.card),
            )
            VSpace(12)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "Don't tap Back to safety: that cancels the sign-in.",
                    "Tap the small link Go to Readync (unsafe) inside the red box.",
                    "On the next page, Google asks to let Readync \"Manage your books\": allow it.",
                ).forEachIndexed { i, t -> Row { Text("${i + 1}.", style = CpType.body, color = c.quiet); HSpace(8); Text(t, style = CpType.body, color = c.textMid) } }
            }
            VSpace(16)
            Row(
                Modifier.fillMaxWidth().clickable(enabled = readToEnd) { ticked = !ticked }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = ticked, onCheckedChange = { ticked = it }, enabled = readToEnd,
                    colors = CheckboxDefaults.colors(checkedColor = c.accent, uncheckedColor = c.quiet),
                )
                HSpace(4)
                Text("Got it: Play Books progress only syncs if I set up the screen reader.", style = CpType.body, color = if (readToEnd) c.text else c.faint)
            }
            VSpace(14)
            BigButton("Continue to Google sign-in", onContinue, enabled = readToEnd && ticked)
            VSpace(8)
            BigButton("Not now", onClose, filled = false)
        }
    }
}

private val shelfChoices = listOf(null, ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED)
private fun shelfName(s: ReadStatus?) = when (s) {
    ReadStatus.TO_READ -> "Want to read"
    ReadStatus.READING -> "Reading"
    ReadStatus.FINISHED -> "Read"
    else -> "Leave out"
}

/** Your Play Books library after signing in: a shelf for each book, and the screen reader. */
@Composable
fun GooglePicksSheet(vm: AppViewModel, state: Snapshot, t: Tracker, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var list by remember { mutableStateOf<List<GoogleBooksTracker.PlayBook>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val picks = remember { mutableStateMapOf<String, ReadStatus?>() }
    val highlights = remember { mutableStateMapOf<String, Int>() }
    val covers = remember { mutableStateMapOf<String, String>() }
    var reader by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val r = withContext(Dispatchers.IO) { runCatching { GoogleBooksTracker.playLibrary() } }
        r.onFailure { error = it.message ?: "Couldn't read your Play Books library" }
        r.onSuccess { l ->
            val known = PlayBooksSeen.picks(context)
            for (b in l) {
                val seen = PlayBooksSeen.find(context, b.title, b.author)?.let { PlayBooksSeen.status(it) }
                picks[b.id] = if (b.sample) null else seen ?: known[b.id] ?: b.googleShelf
            }
            list = l
            vm.dropPlayBooksPlaceholders(l.filter { it.uploaded }.map { it.id }.toSet())
            withContext(Dispatchers.IO) {
                // Covers for uploads (Google only shows them to you): the copy already in Readync, else Open Library's.
                for (b in l.filter { it.coverUrl == null }) {
                    val here = state.books.values.firstOrNull { it.title != null && Matcher.sameBook(b.title, b.author, it.title, it.author) }?.coverUrl
                        ?.takeIf { !("books.google" in it && "id=${b.id}" in it) }
                    (here ?: runCatching { io.github.prithirajn.readync.source.BookInfo.openLibrary(b.title, b.author, b.isbn)?.coverUrl }.getOrNull())?.let { covers[b.id] = it }
                }
                for (b in l.filter { !it.sample }.take(40)) highlights[b.id] = GoogleBooksTracker.highlightCount(b.id)
            }
        }
    }
    if (reader) PlayBooksReaderSheet(vm, t) { reader = false }
    SettingsSheet("Your Play Books library", onClose = onClose) {
        val l = list
        when {
            error != null -> { Quiet(error!!, color = c.errorText); VSpace(12); BigButton("Close", onClose, filled = false) }
            l == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp); HSpace(10); Quiet("Reading your Play Books library…")
            }
            else -> {
                Quiet("${l.size} book${if (l.size == 1) "" else "s"}. Choose a shelf for each one. Only books on Want to read, Reading or Read come into Readync.")
                VSpace(14)
                CpCard {
                    Column(Modifier.padding(16.dp)) {
                        Text("Sync progress automatically", style = CpType.bodyStrong, color = c.text)
                        Quiet(if (PlayBooksSeen.enabled(context)) "On: Readync reads your progress from the Play Books app and sorts these books for you."
                            else "Let Readync read your progress from the Play Books app, and sort these books for you.")
                        VSpace(12)
                        BigButton(if (PlayBooksSeen.enabled(context)) "Screen reader settings" else "Set up", { reader = true }, filled = false)
                    }
                }
                VSpace(14)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Quiet("Set all to", Modifier.weight(1f))
                    CpSelect(null as ReadStatus?, shelfChoices, { if (it == null) "Leave out" else shelfName(it) }, { v -> for (b in l) if (!b.sample) picks[b.id] = v })
                }
                VSpace(10)
                RisoList {
                    l.forEachIndexed { i, b ->
                        if (i > 0) RowDivider()
                        val here = remember(state.books) { state.books.values.any { it.title != null && Matcher.sameBook(b.title, b.author, it.title, it.author) } }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            BookCover(b.coverUrl ?: covers[b.id], b.title, 32.dp, 48.dp)
                            HSpace(10)
                            Column(Modifier.weight(1f)) {
                                Text(b.title, style = CpType.body, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Quiet(listOfNotNull(
                                    b.author,
                                    "Sample".takeIf { b.sample },
                                    "Already in Readync".takeIf { here },
                                    highlights[b.id]?.takeIf { it > 0 }?.let { "✎ $it highlight${if (it == 1) "" else "s"}" },
                                ).joinToString(" · "), maxLines = 2)
                            }
                            HSpace(8)
                            CpSelect(picks[b.id], shelfChoices, ::shelfName, { v -> picks[b.id] = v })
                        }
                    }
                }
                val taking = l.count { picks[it.id] != null }
                VSpace(16)
                BigButton(if (taking == 0) "Bring in none" else "Bring in $taking book${if (taking == 1) "" else "s"}", {
                    vm.bringInPlayBooks(t, l, picks.toMap()); onClose()
                })
            }
        }
    }
}

/** Setting up the Play Books screen reader: what it does, the exact steps, then the one-time scan. */
@Composable
fun PlayBooksReaderSheet(vm: AppViewModel, t: Tracker, onClose: () -> Unit) {
    if (!Edition.playBooks) { PlayBooksVersionSheet(onClose); return }
    val c = Cp.colors
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(PlayBooksSeen.enabled(context)) }
    val scanning by PlayBooksWatcher.scanning.collectAsState()
    val status by PlayBooksWatcher.scanStatus.collectAsState()
    val done by PlayBooksWatcher.scanDone.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            val now = PlayBooksSeen.enabled(context)
            if (now && !enabled) { PlayBooksSeen.setWanted(context, true); vm.startImport(t, emptySet()) }
            enabled = now
            delay(1000)
        }
    }
    SettingsSheet(if (enabled) "Screen reader is on" else "Sync progress from the Play Books app", onClose = onClose) {
        if (!enabled) {
            Text("Readync reads your progress from the Play Books app's screen while you have it open, then updates your books and your other trackers.", style = CpType.body, color = c.textMid)
            Heading("What it reads")
            Bullets(listOf(
                "In your library: each book's title and how far you are (like \"7% complete\").",
                "Books you've finished, which it marks read.",
            ))
            Heading("What it can do when you ask")
            Bullets(listOf(
                "Send to Play Books: open a book in Play Books and move it to your page, or to your spot in an audiobook, by tapping like you would. Only when you tap Send, never on its own.",
            ))
            Heading("What it never does")
            Bullets(listOf(
                "Read any app except Play Books. Android doesn't let it.",
                "Keep or send what's on your screen. It only keeps titles and progress, on this phone.",
            ))
            Heading("What to know")
            Bullets(listOf(
                "Play Books has to be on this phone, the same one as Readync. It updates only when you open Play Books here; reading on the web or another device shows up the next time you open the app on this phone.",
                "It sees the books on your screen. Your current books are at the top, and older ones are picked up as you scroll past. Once it's on, you can also run a one-time scan.",
                "Play Books shows a finished book only under its Finished filter, so finished books are picked up by the scan, or when you look at that filter yourself.",
                "If Google changes how the Play Books app looks, this may stop until Readync is updated.",
            ))
            Heading("How to turn it on")
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "Tap Open settings below. Android's Accessibility settings open.",
                    "Tap Downloaded apps (on some phones it's Installed apps or Installed services), then Readync: Play Books progress.",
                    "Switch it on. Android warns that Readync could see and control your screen. That's Android's standard warning for every app like this; Readync only works in Play Books.",
                    "If the switch is greyed out or says Restricted setting: open Readync's App info (button below), tap ⋮ at the top right, choose Allow restricted settings, then repeat steps 1–3. Android asks this of apps installed from outside the Play Store.",
                    "Come back to Readync. This screen will show On.",
                ).forEachIndexed { i, s ->
                    Row { Text("${i + 1}.", style = CpType.body, color = c.quiet); HSpace(8); Text(s, style = CpType.body, color = c.textMid) }
                }
            }
            VSpace(10)
            Quiet("You can switch it off any time in the same place.")
            VSpace(16)
            BigButton("Open settings", { runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } })
            VSpace(8)
            BigButton("Open App info", {
                runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, filled = false)
            VSpace(8)
            BigButton("Not now", onClose, filled = false)
        } else if (done && !scanning) {
            Text("Scan done", style = CpType.bodyStrong, color = c.text)
            VSpace(6)
            Quiet((status ?: "") + " Reading and finished books are coming into Readync; not started ones were added as Want to read; samples stay out.")
            val report by PlayBooksWatcher.scanReport.collectAsState()
            if (report.isNotEmpty()) {
                VSpace(12)
                RisoList {
                    report.forEachIndexed { i, (title, what) ->
                        if (i > 0) RowDivider()
                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(title, style = CpType.body, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Quiet(what)
                        }
                    }
                }
            }
            VSpace(16)
            BigButton("Done", onClose)
        } else {
            Text("Readync will now pick up your progress whenever you open Play Books.", style = CpType.body, color = c.textMid)
            VSpace(10)
            Text("To catch your whole library now, Readync can open Play Books and scroll through your library once, about 20 seconds. Please don't touch the screen while it scrolls. It only happens when you tap this.", style = CpType.body, color = c.textMid)
            status?.takeIf { scanning || !done }?.let { VSpace(10); Quiet(it, color = if (scanning) c.accentText else c.errorText) }
            VSpace(16)
            BigButton(if (scanning) "Scanning…" else "Scan my library now", { PlayBooksWatcher.scan() }, busy = scanning)
            VSpace(8)
            BigButton("Later", onClose, filled = false)
        }
    }
}

/** In the Play Books version: what it reads and what it can't, then the screen reader. No Google sign-in. */
@Composable
internal fun PlayBooksSetupSheet(vm: AppViewModel, onLinked: () -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    SettingsSheet("Google Play Books", onClose = onClose) {
        Text("Readync reads your books from the Play Books app on this phone. There's no Google sign-in.", style = CpType.body, color = c.textMid)
        Heading("What comes in")
        Bullets(listOf(
            "Your ebooks and audiobooks, with how far you are in each and which ones you've finished.",
            "Audiobooks to the second, if you also turn on Notification access.",
            "Send to Play Books: when you're further on elsewhere, Readync can move the book there to your page.",
        ))
        Heading("What to know")
        Bullets(listOf(
            "Play Books has to be on this phone, signed in to your account. Reading on another device comes in the next time you open Play Books here.",
            "Keep your Play Books library in List view: its grid views don't show how far you are.",
            "Highlights and notes you make in Play Books don't come in.",
            "Play Books has to be in English for now: Readync looks for its English words, like \"7% complete\".",
        ))
        VSpace(10)
        Quiet("Next: turn on the screen reader, then scan your library once.")
        VSpace(16)
        BigButton("Set up", { vm.linkPlayBooks { onLinked(); onClose() } })
        VSpace(8)
        BigButton("Not now", onClose, filled = false)
    }
}

@Composable
private fun Steps(items: List<String>) {
    val c = Cp.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, t -> Row { Text("${i + 1}.", style = CpType.body, color = c.quiet); HSpace(8); Text(t, style = CpType.body, color = c.textMid) } }
    }
}

/** In the main download, for whoever adds Google Books: it's only in the Play Books version, and how to get that through Obtainium. */
@Composable
internal fun PlayBooksVersionSheet(onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    SettingsSheet("Google Books needs the Play Books version", onClose = onClose) {
        Text("This copy of Readync can't get any books from Google Books or Play Books. The Play Books version can, and it installs only through Obtainium, a free app that installs apps from GitHub.", style = CpType.body, color = c.textMid)
        Heading("1. Get the Play Books version")
        Steps(listOf(
            "Tap Get Obtainium below. On its page, open Assets, download app-release.apk and install it. Skip this if you have it.",
            "Come back here and tap Set up in Obtainium, then Continue. If Obtainium says it will overwrite its Readync entry, that's right.",
            "In Obtainium, tap the download button beside Readync. The first time, Android asks whether Obtainium may install apps: turn on Allow from this source and go back.",
        ))
        VSpace(8)
        Quiet("It installs over this copy, so don't uninstall this one: your books, settings and sign-ins stay.")
        VSpace(14)
        BigButton("Set up in Obtainium", { openObtainiumLink(context, io.github.prithirajn.readync.sync.AppUpdater.playBooksLink()) })
        VSpace(8)
        BigButton("Get Obtainium", { openLink(context, io.github.prithirajn.readync.sync.AppUpdater.OBTAINIUM_DOWNLOAD) }, filled = false)
        Heading("2. Turn it on")
        Steps(listOf(
            "Open Readync again, go to Sync › Sources › Add a source and tap Add next to Google Books.",
            "Turn on the screen reader. Readync shows each step.",
            "Tap Scan my library now, and don't touch the phone for about 20 seconds.",
            "For audiobooks to the second, also turn on Exact audiobook progress.",
        ))
        Heading("Why it's separate")
        Text("Google doesn't tell other apps how far you are, so Readync reads it from the Play Books app on your phone. That takes a screen reader that sees only Play Books, and Notification access for audiobooks. In some countries Google blocks apps with those permissions when they're downloaded in a browser. Both stay off until you turn them on.", style = CpType.body, color = c.textMid)
        VSpace(16)
        BigButton("Close", onClose, filled = false)
    }
}

/** Once, for whoever had signed in to Google Books in the main download before 5.28.2. */
@Composable
internal fun PlayBooksMovedNotice(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val move = io.github.prithirajn.readync.sync.PlayBooksMove
    var how by remember { mutableStateOf(false) }
    if (how) PlayBooksVersionSheet { how = false }
    if (Edition.playBooks || state.extras[move.MOVED] == null || state.extras[move.TOLD] != null) return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { vm.playBooksMovedRead() },
        containerColor = c.surface,
        title = { Text("Google Books has moved", style = CpType.bodyStrong, color = c.text) },
        text = {
            Text("This version of Readync no longer signs in to Google, so it can't update your Google Books any more. The books already here stay. To carry on, get the Play Books version through Obtainium: it installs over this one and keeps everything.", style = CpType.small, color = c.textMid)
        },
        confirmButton = { androidx.compose.material3.TextButton({ vm.playBooksMovedRead(); how = true }) { Text("Show me how", color = c.accentText) } },
        dismissButton = { androidx.compose.material3.TextButton({ vm.playBooksMovedRead() }) { Text("Not now", color = c.textMid) } },
    )
}

/** On Google Books' page: the screen reader's state, and a nudge when Android turned it off. */
@Composable
fun PlayBooksReaderRow(vm: AppViewModel, t: Tracker, state: Snapshot) {
    if (!Edition.playBooks) return
    val c = Cp.colors
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(PlayBooksSeen.enabled(context)) }
    LaunchedEffect(open) { enabled = PlayBooksSeen.enabled(context) }
    if (open) PlayBooksReaderSheet(vm, t) { open = false; enabled = PlayBooksSeen.enabled(context) }
    val off = !enabled && PlayBooksSeen.wanted(context)
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text(if (off) "Play Books screen reader is off" else "Progress from the Play Books app", style = CpType.bodyStrong, color = c.text)
            Quiet(when {
                off -> "Android turned it off, so Play Books progress isn't syncing."
                enabled -> "On: picks up your progress whenever you open Play Books."
                else -> "Google doesn't give apps your Play Books progress. Readync can read it from the Play Books app's screen instead."
            })
            VSpace(12)
            BigButton(when { off -> "Turn it back on"; enabled -> "Settings and scan"; else -> "Set up" }, { open = true }, filled = enabled && !off)
            if (enabled) PlayBooksBehind(state)
            PlayBooksAudioRow()
        }
    }
}

/** In the Play Books card: exact audiobook progress (Notification access), its state, and turning it on. */
@Composable
private fun PlayBooksAudioRow() {
    val c = Cp.colors
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(io.github.prithirajn.readync.sync.PlayBooksAudio.enabled(context)) }
    LaunchedEffect(open) { while (true) { enabled = io.github.prithirajn.readync.sync.PlayBooksAudio.enabled(context); delay(1500) } }
    if (open) PlayBooksAudioSheet { open = false }
    val off = !enabled && io.github.prithirajn.readync.sync.PlayBooksAudio.wanted(context)
    VSpace(16)
    RowDivider()
    VSpace(12)
    Text(if (off) "Exact audiobook progress is off" else "Exact audiobook progress", style = CpType.bodyStrong, color = c.text)
    Quiet(when {
        off -> "Android turned off Notification access for Readync, so audiobooks are back to the screen reader's percent."
        enabled -> "On: follows Play Books' audiobook player to the second while it's open, and jumps straight to your spot when you send."
        else -> "Optional, for audiobooks: follow Play Books' player to the second, and jump straight to your spot when you send."
    })
    VSpace(10)
    BigButton(when { off -> "Turn on again"; enabled -> "How it works"; else -> "Turn on" }, { open = true }, filled = false)
}

/** Before Android's Notification access screen: what it does and doesn't, and how. Continue waits until it's read and ticked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayBooksAudioSheet(onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    val scroll = rememberScrollState()
    var ticked by remember { mutableStateOf(false) }
    val atEnd = scroll.maxValue == 0 || scroll.value >= scroll.maxValue - 24
    var readToEnd by remember { mutableStateOf(false) }
    if (atEnd && !readToEnd) readToEnd = true
    var enabled by remember { mutableStateOf(io.github.prithirajn.readync.sync.PlayBooksAudio.enabled(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = io.github.prithirajn.readync.sync.PlayBooksAudio.enabled(context)
            if (now) io.github.prithirajn.readync.sync.PlayBooksAudio.setWanted(context, true)
            enabled = now
            delay(1000)
        }
    }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text(if (enabled) "Exact audiobook progress is on" else "Exact audiobook progress", style = CpType.section, color = c.text)
            VSpace(12)
            Text("Play Books tells Android exactly where you are in an audiobook, down to the second. That's how your lock screen shows it. With Notification access, Readync can see it too.", style = CpType.body, color = c.textMid)
            Heading("What it does")
            Bullets(listOf(
                "While a Play Books audiobook is open in the player, Readync notes how far in you are and updates the book in your Library.",
                "When you send your place to Play Books, it jumps straight there instead of skipping 30 seconds at a time.",
            ))
            Heading("What it doesn't do")
            Bullets(listOf(
                "It only looks at Play Books' player.",
                "It doesn't read, keep or send your notifications. Android calls the switch \"Notification access\", and it would let an app see them, so here it is plainly: Readync ignores them.",
                "Nothing leaves your phone except the progress you already sync to your trackers.",
            ))
            Heading("What it can't do")
            Bullets(listOf(
                "Play Books has to be on this phone, the same one as Readync. Listening on another phone, a speaker or the web comes through only once Play Books here catches up and you open the audiobook.",
                "Play Books only shares this while its player is open. The rest of the time, the screen reader's library scan still does the work.",
                "Sending still needs the screen reader, to open the audiobook in Play Books.",
                "Ebooks don't have this; they keep using the screen reader.",
            ))
            if (!enabled) {
                Heading("How to turn it on")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "Tap Continue. Android opens Notification access.",
                        "Find Readync: Play Books audiobook progress and turn it on. Android warns that Readync could read your notifications; that's its standard warning for every app like this.",
                        "If the switch is greyed out or says Restricted setting: open Readync's App info (button below), tap ⋮ at the top right, choose Allow restricted settings, then try again. It's the same as for the screen reader.",
                        "Come back here. This screen will say On.",
                    ).forEachIndexed { i, t -> Row { Text("${i + 1}.", style = CpType.body, color = c.quiet); HSpace(8); Text(t, style = CpType.body, color = c.textMid) } }
                }
                VSpace(10)
                Quiet("You can turn it off in the same place any time.")
                VSpace(16)
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = readToEnd) { ticked = !ticked }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = ticked, onCheckedChange = { ticked = it }, enabled = readToEnd,
                        colors = CheckboxDefaults.colors(checkedColor = c.accent, uncheckedColor = c.quiet),
                    )
                    HSpace(4)
                    Text("I've read what this can and can't do", style = CpType.body, color = if (readToEnd) c.text else c.faint)
                }
                VSpace(14)
                BigButton("Continue", {
                    io.github.prithirajn.readync.sync.PlayBooksAudio.setWanted(context, true)
                    val me = io.github.prithirajn.readync.sync.PlayBooksAudio.component(context)
                    val direct = if (android.os.Build.VERSION.SDK_INT >= 30)
                        Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me.flattenToString()) else null
                    val opened = direct?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess } == true
                    if (!opened) runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, enabled = readToEnd && ticked)
                VSpace(8)
                BigButton("Open App info", {
                    runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, filled = false)
                VSpace(8)
                BigButton("Not now", onClose, filled = false)
            } else {
                VSpace(16)
                Quiet("To turn it off: Android's Settings › Notification access › Readync: Play Books audiobook progress.")
                VSpace(12)
                BigButton("Open Notification access", { runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, filled = false)
                VSpace(8)
                BigButton("Done", onClose)
            }
        }
    }
}

/**
 * Books where you're further on than Play Books (as the screen reader last saw it), each with a
 * button that moves Play Books to your place: Readync opens the book there and drags its slider.
 */
@Composable
private fun PlayBooksBehind(state: Snapshot) {
    val c = Cp.colors
    val context = LocalContext.current
    val sending by PlayBooksWatcher.sending.collectAsState()
    val status by PlayBooksWatcher.sendStatus.collectAsState()
    val report by PlayBooksWatcher.sendReport.collectAsState()
    val behind = remember(state.books, sending) {
        // Not started in Play Books counts too (at 0%): you may have started it elsewhere.
        PlayBooksSeen.all(context).filter { it.status == "reading" || it.status == "new" }.map { if (it.percent == null) it.copy(percent = 0) else it }.mapNotNull { seen ->
            val b = state.books.values.firstOrNull { it.title != null && (Matcher.bookKey(it.title) == Matcher.bookKey(seen.title) || Matcher.sameBook(seen.title, seen.author, it.title, it.author)) }
                ?: return@mapNotNull null
            val mine = Math.round(b.percentage * 100).toInt()
            if (b.status != ReadStatus.READING || mine <= seen.percent!! + 1) null else Triple(seen, mine, b)
        }.sortedBy { it.first.title.lowercase() }
    }
    VSpace(16)
    RowDivider()
    VSpace(12)
    Text("Send to Play Books", style = CpType.bodyStrong, color = c.text)
    Quiet(
        if (behind.isEmpty()) "Play Books is up to date with where you are (as of the last time you opened it)."
        else "You're further on than Play Books in ${behind.size} book${if (behind.size == 1) "" else "s"}. Readync can open each one in Play Books and move it to your page: about 10 seconds a book, with Play Books on screen. Please don't touch the phone while it does."
    )
    status?.let { VSpace(8); Quiet(it, color = c.accentText) }
    for ((seen, mine, _) in behind) {
        VSpace(10)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(seen.title, style = CpType.body, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Quiet("Play Books ${seen.percent}% · you're at $mine%")
            }
            HSpace(8)
            PillButton(if (sending) "…" else "Send", { if (!sending) PlayBooksWatcher.send(listOf(PlayBooksWatcher.Send(seen.title, mine))) })
        }
    }
    if (behind.size > 1) {
        VSpace(12)
        BigButton(if (sending) "Sending…" else "Send all ${behind.size}", { PlayBooksWatcher.send(behind.map { (seen, mine, _) -> PlayBooksWatcher.Send(seen.title, mine) }) }, busy = sending, filled = false)
    }
    if (report.isNotEmpty() && !sending) {
        VSpace(12)
        for ((title, what) in report) Quiet(if (title.isEmpty()) what else "$title: $what", color = if (title.isEmpty() || what.startsWith("not sent")) c.errorText else c.quiet)
    }
}
