package io.github.prithirajn.readync.ui

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.sync.Health
import io.github.prithirajn.readync.sync.AppUpdater
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.prithirajn.readync.trackers.DeviceLink
import io.github.prithirajn.readync.trackers.HighlightSupport
import io.github.prithirajn.readync.trackers.PrivacySupport
import io.github.prithirajn.readync.trackers.SignInKind
import io.github.prithirajn.readync.trackers.Tracker
import io.github.prithirajn.readync.trackers.Trackers
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

internal fun isBeta(t: Tracker) = t.beta

/** One line on how a linked tracker is doing, and whether it's bad news. */
internal fun summary(state: Snapshot, t: Tracker): Pair<String, Boolean> {
    val svc = state.service(t.id)
    val waiting = state.pending.values.count { it.service == t.id }
    val toMatch = io.github.prithirajn.readync.sync.Health.needsMatch(state, t.id)
    val review = toMatch.size
    val which = io.github.prithirajn.readync.sync.Health.titles(state, toMatch)
    return when {
        svc.needsReauth -> "Sign in again to keep syncing" to true
        !svc.enabled -> "Paused" to false
        svc.lastError != null -> "Last sync had a problem" to true
        waiting > 0 -> "$waiting waiting to sync" + (if (review > 0) " · match needed: $which" else "") to false
        review > 0 -> "Match needed: $which" to false
        svc.lastSync > 0 -> "Up to date · ${ago(svc.lastSync)}" to false
        t.libraryOnly -> "Reads the Play Books app on this phone" to false
        else -> "Linked as ${svc.account ?: "you"}" to false
    }
}

@Composable
internal fun TrackerName(t: Tracker) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(t.name, fontFamily = io.github.prithirajn.readync.ui.theme.DisplaySmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 17.sp, lineHeight = 21.sp, color = Cp.colors.text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (!isBookTracker(t)) DirectionTag(t)
        if (isBeta(t)) Chip("Beta")
    }
}

/** Book trackers (and Micro.blog's shelves) only take your reading; everything else is a reading app or server. */
// Where your reading is recorded (shelves, dates, stars, reviews), not where you read. Open Library,
// Literal and BookWyrm joined on 4 Dec: they had been listed under Sources. Google Books stays a source
// (it is Play Books, where you read, with its place both ways).
internal val BOOK_TRACKERS = setOf("hardcover", "fable", "pagebound", "storygraph", "goodreads", "seekquel", "librarything", "microblog", "openlibrary", "literal", "bookwyrm", "kitsu", "neodb", "popfeed", "understory", "oku",
    // Embertale only receives (progress, finishes, ratings, reading time): a tracker, not a source (25 Dec).
    "embertale")
internal fun isBookTracker(t: Tracker) = t.id in BOOK_TRACKERS

/** Which way a reading app goes: both ways, or only bringing your place in. */
@Composable
internal fun DirectionTag(t: Tracker) {
    val c = Cp.colors
    val (text, col) = when {
        t.writes && t.bringsPositions -> "\u21C4 Two-way" to c.accentText
        !t.writes -> "\u2190 Reads" to c.textMid
        else -> "\u2192 Sends" to c.textMid
    }
    Chip(text, color = col)
}

@Composable
internal fun LinkedRow(vm: AppViewModel, state: Snapshot, t: Tracker, onOpen: () -> Unit, onRelink: () -> Unit, onRemove: () -> Unit) {
    if (LocalHiGrid.current) { HiTrackerCard(vm, state, t, Modifier.fillMaxWidth().fillMaxHeight(), onOpen, onRelink); return }
    val c = Cp.colors
    val svc = state.service(t.id)
    val (line, bad) = summary(state, t)
    Row(
        Modifier
            .fillMaxWidth()
            .bouncyClickable(RectangleShape, pressedScale = 0.985f, onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val dim by androidx.compose.animation.core.animateFloatAsState(if (svc.enabled) 1f else 0.4f, Motion.medium(), label = "paused")
        val shake = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(svc.needsReauth) {
            if (svc.needsReauth) for (x in listOf(6f, -5f, 4f, -2f, 0f)) shake.animateTo(x, androidx.compose.animation.core.tween(55))
        }
        Box(Modifier.graphicsLayer { translationX = shake.value * density; rotationZ = shake.value * 0.8f }) { ServiceTile(t.name, 40.dp, muted = !svc.enabled) }
        HSpace(14)
        Column(Modifier.weight(1f)) {
            TrackerName(t)
            val tone by animateColorAsState(if (bad) c.errorText else c.quiet, Motion.medium(), label = "summary")
            AnimatedQuiet(line, color = tone, maxLines = 1)
        }
        // A light only when there's something to say: a paused tracker's switch says it already.
        Health.tracker(state, t.id, t.name)?.takeIf { it.level != Health.Level.OFF }?.let { h ->
            HealthLight(h) { vm.notify(h.title, h.detail, error = h.level == Health.Level.BAD) }
        }
        HSpace(4)
        if (svc.needsReauth) {
            PillButton("Sign in", onRelink)
        } else {
            // Sync on/off right in the row; everything else is in the tracker's sheet.
            CpToggle(svc.enabled, { vm.setEnabled(t, it) }, "Sync to ${t.name}")
            HSpace(6)
            LucideIcon(R.drawable.lucide_chevron_right, Modifier.size(16.dp), tint = c.faint)
        }
    }
}

@Composable
internal fun AvailableRow(t: Tracker, onServer: Boolean = false, onLink: () -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        ServiceTile(t.name)
        HSpace(12)
        Column(Modifier.weight(1f)) {
            TrackerName(t)
            Quiet(if (onServer) "On your CrossPoint server; link here for your other books" else t.hint ?: hints[t.id] ?: "", maxLines = 1)
        }
        PillButton("Link", onLink)
    }
}

/** Everything about one linked tracker: what's happening, its settings, and unlinking. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrackerSheet(vm: AppViewModel, state: Snapshot, t: Tracker, onClose: () -> Unit, onUnlink: () -> Unit) {
    var previewing by remember { mutableStateOf(false) }
    if (previewing) {
        if (t.id == io.github.prithirajn.readync.trackers.GoogleBooksTracker.id) GooglePicksSheet(vm, state, t) { previewing = false }
        else ImportPreviewSheet(vm, t) { previewing = false }
    }
    val c = Cp.colors
    val svc = state.service(t.id)
    val waiting = state.pending.values.count { it.service == t.id }
    val failed = state.pending.values.count { it.service == t.id && it.tries > 0 }
    val toMatch = io.github.prithirajn.readync.sync.Health.needsMatch(state, t.id)
    val review = toMatch.size
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ServiceTile(t.name, 44.dp)
                HSpace(12)
                Column(Modifier.weight(1f)) {
                    Text(t.name, style = CpType.section, color = c.text)
                    Quiet(if (t.libraryOnly) "Reads the Play Books app on this phone" else "Linked as ${svc.account ?: "you"}", maxLines = 1)
                }
                IconCircleButton(R.drawable.ic_ribbon_sync, "Sync ${t.name} now", { vm.syncTracker(t) }, busy = state.running)
            }

            // What's happening, only when there's something to say.
            val status = listOfNotNull(
                if (t.id in state.serverLinked) "Also linked on your CrossPoint server: it sends your CrossPoint books to ${t.name}, and Readync sends the rest (${if (io.github.prithirajn.readync.Edition.full) "Kindle, Libby, Audible, " else ""}KOReader, physical books), so nothing goes twice." else null,
                if (waiting > 0) "$waiting book${if (waiting == 1) "" else "s"} waiting to sync" + (if (failed > 0) ", $failed retrying" else "") else null,
                if (review > 0) "Match needed: ${io.github.prithirajn.readync.sync.Health.titles(state, toMatch)}. Nothing goes to ${t.name} until ${if (review == 1) "it's" else "they're"} confirmed." else null,
            )
            AnimatedVisibility(
                visible = status.isNotEmpty() || svc.lastError != null,
                enter = fadeIn(Motion.medium()) + expandVertically(Motion.medium()),
                exit = fadeOut(Motion.fast()) + shrinkVertically(Motion.medium()),
            ) {
                CpCard(Modifier.padding(top = 16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        svc.lastError?.let { Text(it, style = CpType.body, color = c.errorText) }
                        status.forEach { Quiet(it) }
                        // 20 Dec: StoryGraph's security check refuses updates sent in the background
                        // (HTTP 403); its page shown here passes it, and the pass serves the updates.
                        if (t.id == "storygraph" && svc.lastError?.contains("403") == true) {
                            val ctx = androidx.compose.ui.platform.LocalContext.current
                            VSpace(4)
                            Quiet("StoryGraph's security check is stopping updates. Open its page once to pass it.")
                            PillButton("Open StoryGraph", { io.github.prithirajn.readync.ui.InBrowserPage.open(ctx, "https://app.thestorygraph.com/", null) }, outlined = false)
                        }
                        if (t.id == "goodreads" && svc.lastError?.contains("bot check") == true) {
                            val ctx = androidx.compose.ui.platform.LocalContext.current
                            VSpace(4)
                            Quiet("Readync shows Goodreads' page for a moment so its check can pass. If you tapped Later, it isn't shown by itself for six hours.")
                            PillButton("Pass the check now", { io.github.prithirajn.readync.ui.InBrowserPage.open(ctx, "https://www.goodreads.com/", io.github.prithirajn.readync.trackers.Session(svc.credential).data.optString("userAgent").ifBlank { null }) }, outlined = false)
                        }
                        // 19 Dec: the matches were only confirmable from a source's page or one book at a time.
                        if (review > 0) {
                            VSpace(4)
                            PillButton("Check $review match${if (review == 1) "" else "es"}", { io.github.prithirajn.readync.ui.MatchReview.open.value = true }, outlined = false)
                        }
                    }
                }
            }

            // Google Books: progress only through the Play Books screen reader, and books put on shelves by hand.
            if (t.id == io.github.prithirajn.readync.trackers.GoogleBooksTracker.id) {
                VSpace(16)
                PlayBooksReaderRow(vm, t, state)
                // Without Google's sign-in the one-time scan sorts the books itself.
                if (!t.libraryOnly) {
                    VSpace(12)
                    BigButton("Choose shelves for your Play Books books", { previewing = true }, filled = false)
                }
            }
            // Without CrossPoint, what you read in this app is the point: offered first.
            if (state.account == null && t.readsLibrary && !svc.importReading && t.id != io.github.prithirajn.readync.trackers.GoogleBooksTracker.id) {
                VSpace(16)
                CpCard {
                    Column(Modifier.padding(16.dp)) {
                        Text("Bring in what you read in ${t.name}", style = CpType.bodyStrong, color = c.text)
                        Quiet("Your books there, with where you are and what you finished, come into your Library and go on to your trackers. You see the list first.")
                        VSpace(12)
                        BigButton("See what's there", { previewing = true })
                    }
                }
            }
            VSpace(16)
            CpCard {
                Option(if (t.writes) "Sync to ${t.name}" else "Read my place from ${t.name}", if (t.writes) null else t.privacyNote) {
                    CpToggle(svc.enabled, { vm.setEnabled(t, it) }, "Sync to ${t.name}")
                }
                if (t.writes) RowDivider()
                if (t.writes) Option("Who can see updates", t.privacyNote) {
                    if (t.privacy == PrivacySupport.PRIVATE_ONLY) {
                        // The tracker gives apps no say in who sees updates, so there's nothing to pick.
                        Text("Set in ${t.name}", style = CpType.body, color = c.quiet)
                    } else {
                        CpSelect(
                            value = svc.visibility,
                            options = Visibility.entries.toList(),
                            label = { it.label },
                            onChange = { vm.setVisibility(t, it) },
                        )
                    }
                }
                if (t.highlights != HighlightSupport.NONE) {
                    // Public-only trackers can't take highlights while updates are Only me.
                    val allowed = t.highlights != HighlightSupport.PUBLIC_POST || svc.visibility == Visibility.PUBLIC || t.highlightsIgnoreVisibility
                    RowDivider()
                    Option(
                        "Send highlights",
                        if (allowed) t.highlightsNote else "Needs Who can see updates set to Everyone. ${t.highlightsNote}",
                        enabled = allowed,
                    ) {
                        CpToggle(svc.highlights && allowed, { vm.setHighlights(t, it) }, "Send highlights to ${t.name}", enabled = allowed)
                    }
                    // Turned on, only newer highlights go by themselves: the earlier ones can be sent too.
                    val earlier = remember(svc.highlights, svc.highlightsSince, state.sentClippings, state.resend, state.links) { vm.earlierUnsent(t).size }
                    if (svc.highlights && allowed && earlier > 0) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Quiet("$earlier highlight${if (earlier == 1) " was" else "s were"} made before you turned this on, so ${if (earlier == 1) "it isn't" else "they aren't"} sent.", Modifier.weight(1f), color = c.faint)
                            HSpace(8)
                            PillButton("Send ${if (earlier == 1) "it" else "them"} too", { vm.sendEarlier(t) }, outlined = false)
                        }
                    }
                }
                // The less-used settings folded under More options (open when one of them is on), so a
                // tracker's page starts with just what most people change (4 Dec).
                if ((t.id == io.github.prithirajn.readync.trackers.SeekquelTracker.id || (t.id == io.github.prithirajn.readync.trackers.FableTracker.id && svc.highlights) || t.readsLibrary)) {
                    var more by remember(t.id) { mutableStateOf(svc.importReading) }
                    RowDivider()
                    Row(
                        Modifier.fillMaxWidth().clip(CpShapes.control).bouncyClickable(CpShapes.control, pressedScale = 0.99f, onClickLabel = if (more) "Hide more options" else "More options") { more = !more }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("More options", style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
                        Text(if (more) "Hide" else "Show", style = CpType.small, color = c.accentText)
                    }
                    androidx.compose.animation.AnimatedVisibility(more) {
                    Column {
                if (t.id == io.github.prithirajn.readync.trackers.SeekquelTracker.id) {
                    RowDivider()
                    SeekquelAccountOption(vm, svc.credential)
                }
                if (t.id == io.github.prithirajn.readync.trackers.EmbertaleTracker.id) {
                    RowDivider()
                    EmbertaleWebOption(vm, svc.credential)
                }
                if (t.id == io.github.prithirajn.readync.trackers.FableTracker.id && svc.highlights) {
                    RowDivider()
                    FableQuoteOption(vm, svc.credential)
                }
                if (t.readsLibrary) {
                    RowDivider()
                    Option(
                        "Send my ${t.name} reading to other trackers",
                        (if (state.account == null) "Books you read in ${t.name} show up in your Library" else "Books you read in ${t.name} that aren't on CrossPoint show up in your Library") +
                            " and sync to your other trackers. Past books (finished, paused, did not finish) come in too, and go out only when you pick them. You see the list first.",
                    ) {
                        // On: the preview first (what it would bring in, to untick any); off: they go.
                        CpToggle(svc.importReading, { on -> if (on) previewing = true else vm.setImportReading(t, false) }, "Send ${t.name} reading to other trackers")
                    }
                    if (svc.importReading) { RowDivider(); ImportSummary(vm, state, t) }
                }
                    }
                    }
                }
            }

            if (t.id == io.github.prithirajn.readync.trackers.CalibreTracker.id) { VSpace(16); CalibreColumnsCard(vm, state) }

            if (isBeta(t)) {
                VSpace(12)
                Quiet(
                    t.betaNote ?: if (t.signInKind == SignInKind.WEBVIEW) "Beta: ${t.name} has no public API, so the app works it like its website. It may break when the site changes."
                    else "Beta: uses ${t.name}'s new reading-app connection.",
                    Modifier.padding(horizontal = 4.dp),
                    color = c.faint,
                )
            }
            VSpace(24)
            BigButton("Remove ${t.name}", onUnlink, filled = false, danger = true)
        }
    }
}

/** A setting: label and control on one line, an optional note under the label. */
@Composable
internal fun Option(label: String, note: String?, enabled: Boolean = true, control: @Composable () -> Unit) {
    val c = Cp.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = CpType.label, color = if (enabled) c.text else c.faint)
            note?.let { Text(it, style = CpType.small, color = c.quiet, modifier = Modifier.padding(top = 2.dp)) }
        }
        control()
    }
}

/**
 * How highlights go to Fable: as quote cards (the passage on Fable's own card, your note as the
 * post's caption) or as text posts; and the cards' style.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun FableQuoteOption(vm: AppViewModel, credential: String?) {
    val c = Cp.colors
    val session = remember(credential) { io.github.prithirajn.readync.trackers.Session(credential) }
    val F = io.github.prithirajn.readync.trackers.FableTracker
    val style = F.highlightStyle(session)
    val theme = F.quoteTheme(session)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text("Send highlights as", style = CpType.label, color = c.text)
        Quiet(if (style == "quote") "Quote cards: the passage on Fable's own quote card, your note as its caption." else "Text posts: the passage in quotation marks, your note under it.", color = c.faint)
        VSpace(8)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, v) in listOf("Quote cards" to "quote", "Text posts" to "text")) {
                val on = style == v
                Box(
                    Modifier.clip(CpShapes.pill).background(if (on) c.accentTint else c.divider)
                        .bouncyClickable(CpShapes.pill, pressedScale = 0.94f, role = Role.RadioButton, onClickLabel = label) { vm.setFableHighlights(style = v) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) { Text(label, style = CpType.label, color = if (on) c.accentText else c.textMid) }
            }
        }
        if (style == "quote") {
            VSpace(12)
            Text("Card style", style = CpType.label, color = c.text)
            Quiet("Fable's six quote card looks; Mixed gives each highlight its own (the same one each time). Book photo sends the passage as a photo of it in a real-looking book, in the look you last set when sharing a highlight.", color = c.faint)
            VSpace(8)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, v) in listOf("Mixed" to "auto") + F.QUOTE_THEMES.mapIndexed { i, t -> "Style ${i + 1}" to t } + ("Book photo" to F.PAGE_STYLE)) {
                    val on = theme == v
                    Box(
                        Modifier.clip(CpShapes.pill).background(if (on) c.accentTint else c.divider)
                            .bouncyClickable(CpShapes.pill, pressedScale = 0.94f, role = Role.RadioButton, onClickLabel = label) { vm.setFableHighlights(theme = v) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) { Text(label, style = CpType.label, color = if (on) c.accentText else c.textMid) }
                }
            }
        }
    }
}

/**
 * Seekquel's account sign-in, beside its Reading API link: with it, books added to Seekquel from
 * here get their cover and full details (the Reading API alone can't set them).
 */
@Composable
internal fun SeekquelAccountOption(vm: AppViewModel, credential: String?) {
    val c = Cp.colors
    val signedIn = remember(credential) { io.github.prithirajn.readync.trackers.SeekquelTracker.accountEmail(credential) }
    var open by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Option(
        "Seekquel account",
        if (signedIn != null) "Signed in as $signedIn. Books added to Seekquel from here get their cover and details, and your one-liners come here."
        else "Sign in so books added to Seekquel get their cover, description and ISBNs, and your one-sentence verdicts come here. Uses email and password (set one in Seekquel if you use Google); only a sign-in token is kept.",
    ) {
        if (signedIn != null) PillButton("Sign out", { vm.seekquelAccountSignOut() })
        else if (!open) PillButton("Sign in", { open = true })
    }
    // The website, signed in like in a browser: where Seekquel shows a book's moods, tropes and warnings.
    val webOn = remember(credential) { io.github.prithirajn.readync.trackers.Session(credential).data.optBoolean("webSignedIn") }
    var web by remember { mutableStateOf(false) }
    Option(
        "Seekquel website",
        if (webOn) "Signed in. Each book's moods, tropes, pace and content warnings on Seekquel join Hardcover's and StoryGraph's."
        else "Sign in on seekquel.app, as in a browser, so each book's moods, tropes, pace and content warnings there are read too.",
    ) {
        if (webOn) PillButton("Sign out", { vm.seekquelWebSignedIn(false) })
        else PillButton("Sign in", { web = true })
    }
    if (web) SeekquelWebDialog(onDone = { web = false; vm.seekquelWebSignedIn(true) }, onClose = { web = false })
    if (signedIn == null && open) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            CpTextField(email, { email = it; error = null }, "Email", keyboard = KeyboardType.Email)
            VSpace(8)
            CpTextField(password, { password = it; error = null }, "Password", password = true)
            error?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(10)
            BigButton("Sign in to Seekquel", {
                busy = true; error = null
                vm.seekquelAccountSignIn(email, password) { e -> busy = false; if (e == null) { open = false; password = "" } else error = e }
            }, busy = busy, enabled = email.isNotBlank() && password.isNotEmpty())
        }
    }
}

/**
 * Embertale's website, signed in like in a browser (its cookies kept with the connection): what
 * lets Readync read your Embertale shelf back from its library export. The pairing code alone only sends.
 */
@Composable
internal fun EmbertaleWebOption(vm: AppViewModel, credential: String?) {
    val on = remember(credential) { io.github.prithirajn.readync.trackers.EmbertaleTracker.webSignedIn(credential) }
    var web by remember { mutableStateOf(false) }
    Option(
        "Embertale website",
        if (on) "Signed in. Your Embertale shelf (status, page, rating, dates, review) can come back here; turn on \"Send my Embertale reading to other trackers\" below."
        else "Sign in on embertale.app, as in a browser, so your Embertale shelf can be read back here. The pairing code alone only sends.",
    ) {
        if (on) PillButton("Sign out", { vm.embertaleWebCookies(null) })
        else PillButton("Sign in", { web = true })
    }
    if (web) EmbertaleWebDialog(onDone = { cookies -> web = false; vm.embertaleWebCookies(cookies) }, onClose = { web = false })
}

/** embertale.app's sign-in in a web view; Done once its session cookie is there. */
@Composable
internal fun EmbertaleWebDialog(onDone: (String) -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    var cookies by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to Embertale", style = CpType.bodyStrong, color = c.text)
                    Quiet(if (cookies != null) "Signed in. Tap Done." else "On embertale.app itself")
                }
                val got = cookies
                if (got != null) PillButton("Done", { onDone(got) }) else PillButton("Close", onClose)
            }
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                CookieManager.getInstance().flush()
                                val jar = CookieManager.getInstance().getCookie(io.github.prithirajn.readync.trackers.EmbertaleTracker.WEB).orEmpty()
                                if (jar.contains("session-token")) cookies = jar
                            }
                        }
                        loadUrl(io.github.prithirajn.readync.trackers.EmbertaleTracker.WEB + "/login")
                    }
                },
            )
        }
    }
}

/**
 * seekquel.app's sign-in in a web view; its sign-in stays in the app's browser (as Goodreads' does),
 * so the unseen browser can read book pages as you. Done once you're past the sign-in page.
 */
@Composable
internal fun SeekquelWebDialog(onDone: () -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    var signedIn by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to Seekquel", style = CpType.bodyStrong, color = c.text)
                    Quiet(if (signedIn) "Signed in. Tap Done." else "On seekquel.app itself")
                }
                if (signedIn) PillButton("Done", onDone) else PillButton("Close", onClose)
            }
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                // Past the sign-in pages, on seekquel.app: signed in.
                                val u = url.orEmpty()
                                if (u.contains("seekquel.app") && !u.contains("/auth/")) {
                                    CookieManager.getInstance().flush()
                                    signedIn = true
                                }
                            }
                        }
                        loadUrl("https://seekquel.app/auth/login")
                    }
                },
            )
        }
    }
}

/**
 * Highlighter's Trackers tab (21 Dec: "Sync page doesn't match the Highlighter style"): the linked
 * trackers as a two-up grid of cards instead of a printed list. Each card: the logo in its own
 * colours (dimmed, not greyed, while paused), the name, how it's doing, a marker stroke in the
 * tab's ink when it's on, and a small On/Paused pill to switch it. The last cell adds a tracker.
 */
@Composable
internal fun HiTrackerGrid(
    vm: AppViewModel, state: Snapshot, trackers: List<Tracker>,
    onOpen: (Tracker) -> Unit, onRelink: (Tracker) -> Unit, onAdd: (() -> Unit)?, addLabel: String,
    waiting: List<String> = emptyList(), onSignIn: (String) -> Unit = {},
) {
    // Trackers in use, the ones waiting for a sign-in (by id), and last the cell that adds one (null).
    val cells: List<Any?> = trackers + waiting + (if (onAdd != null) listOf(null) else emptyList())
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (pair in cells.chunked(2)) {
            Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (t in pair) {
                    when (t) {
                        is Tracker -> HiTrackerCard(vm, state, t, Modifier.weight(1f).fillMaxHeight(), { onOpen(t) }, { onRelink(t) })
                        is String -> HiWaitingCard(FirstRun.trackerName(t), Modifier.weight(1f).fillMaxHeight()) { onSignIn(t) }
                        else -> HiAddCell(addLabel, Modifier.weight(1f).fillMaxHeight().tourSpot("add-tracker")) { onAdd?.invoke() }
                    }
                }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

/** A tracker you said you use, not signed in to yet. */
@Composable
internal fun HiWaitingCard(name: String, modifier: Modifier, onSignIn: () -> Unit) {
    val c = Cp.colors
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
    Column(modifier.clip(shape).background(c.surface).bouncyClickable(shape, pressedScale = 0.97f, onClickLabel = "Sign in to $name", onClick = onSignIn).padding(14.dp)) {
        ServiceTile(name, 38.dp)
        VSpace(12)
        Text(name, style = CpType.bodyStrong, color = c.text, maxLines = 1)
        Quiet("Not signed in yet")
        VSpace(10)
        PillButton("Sign in", onSignIn, outlined = false)
    }
}

@Composable
internal fun HiTrackerCard(vm: AppViewModel, state: Snapshot, t: Tracker, modifier: Modifier, onOpen: () -> Unit, onRelink: () -> Unit) {
    val c = Cp.colors
    val svc = state.service(t.id)
    val (line, bad) = summary(state, t)
    val on = svc.enabled && !svc.needsReauth
    val stroke by animateColorAsState(if (bad || svc.needsReauth) c.errorText else if (on) c.accent else c.track, Motion.medium(), label = "hiStroke")
    val dim by androidx.compose.animation.core.animateFloatAsState(if (svc.enabled) 1f else 0.45f, Motion.medium(), label = "hiDim")
    Column(
        modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .background(c.surface)
            .bouncyClickable(androidx.compose.foundation.shape.RoundedCornerShape(16.dp), pressedScale = 0.97f, onClickLabel = "${t.name} settings", onClick = onOpen)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.graphicsLayer { alpha = dim }) { ServiceTile(t.name, 38.dp) }
            Box(Modifier.weight(1f))
            Health.tracker(state, t.id, t.name)?.takeIf { it.level != Health.Level.OFF }?.let { h ->
                HealthLight(h) { vm.notify(h.title, h.detail, error = h.level == Health.Level.BAD) }
            }
        }
        VSpace(12)
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The name marked like a line you highlighted: in the tab's marker when it's on, red when it wants you.
            Text(t.name, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).padding(start = 4.dp).hiMarker(stroke.copy(alpha = if (on || bad || svc.needsReauth) 0.45f else 0f)))
            if (t.beta) { HSpace(6); Text("Beta", style = CpType.small, color = c.quiet) }
        }
        VSpace(6)
        // "Paused" is already the pill's word: not said twice.
        if (!(line == "Paused" && !svc.enabled)) Text(line, style = CpType.small, color = if (bad) c.errorText else c.quiet, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1f))
        VSpace(12)
        if (svc.needsReauth) PillButton("Sign in", onRelink)
        else {
            // On / Paused as a small pill, in the tab's marker when on.
            val view = androidx.compose.ui.platform.LocalView.current
            Text(
                if (svc.enabled) "On" else "Paused",
                style = CpType.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                color = if (svc.enabled) c.onAccent else c.textMid,
                modifier = Modifier
                    .clip(CpShapes.pill)
                    .background(if (svc.enabled) c.accent else c.divider)
                    .clickable(role = androidx.compose.ui.semantics.Role.Switch, onClickLabel = if (svc.enabled) "Pause ${t.name}" else "Sync to ${t.name}") {
                        Haptics.tick(view); vm.setEnabled(t, !svc.enabled)
                    }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
internal fun HiAddCell(text: String, modifier: Modifier, onClick: () -> Unit) {
    val c = Cp.colors
    Column(
        modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .background(c.surface.copy(alpha = 0.5f))
            .bouncyClickable(androidx.compose.foundation.shape.RoundedCornerShape(16.dp), pressedScale = 0.97f, onClickLabel = text, onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(38.dp).clip(CpShapes.pill).background(c.accent.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
            LucideIcon(R.drawable.lucide_plus, Modifier.size(18.dp), c.accent)
        }
        VSpace(8)
        Text(text, style = CpType.label, color = c.textMid, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
