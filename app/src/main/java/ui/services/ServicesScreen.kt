package io.github.prithirajn.readync.ui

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
import io.github.prithirajn.readync.Edition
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


internal val hints = mapOf(
    "hardcover" to "API token from hardcover.app",
    "seekquel" to "Approve a code in the Seekquel app",
    "fable" to "Email and password",
    "pagebound" to "Email and password",
    "storygraph" to "Sign in on StoryGraph's own page",
    "goodreads" to "Sign in on Goodreads' own page",
)

@Composable
fun ServicesScreen(vm: AppViewModel, state: Snapshot) {
    var signingIn by remember { mutableStateOf<Tracker?>(null) }
    var googleIntroRead by remember { mutableStateOf(false) }
    var pickingPlayBooks by remember { mutableStateOf<Tracker?>(null) }
    var settingUpReader by remember { mutableStateOf<Tracker?>(null) }
    // StoryGraph: its email-and-password sign-in, instead of the web one.
    var byPassword by remember { mutableStateOf(false) }
    var unlinking by remember { mutableStateOf<Tracker?>(null) }
    var settings by remember { mutableStateOf<Tracker?>(null) }
    var signingOut by remember { mutableStateOf(false) }
    var addingKosync by remember { mutableStateOf(false) }
    var removingKosync by remember { mutableStateOf(false) }
    var addingMoon by remember { mutableStateOf(false) }
    var removingMoon by remember { mutableStateOf(false) }
    var moonGuide by remember { mutableStateOf(false) }
    var addingKoHl by remember { mutableStateOf(false) }
    var removingKoHl by remember { mutableStateOf(false) }
    var linkingKindle by remember { mutableStateOf(false) }
    var removingKindle by remember { mutableStateOf(false) }
    var linkingLibby by remember { mutableStateOf(false) }
    var linkingAudible by remember { mutableStateOf(false) }
    var removingMihon by remember { mutableStateOf(false) }
    var linkingMu by remember { mutableStateOf(false) }
    var removingMu by remember { mutableStateOf(false) }
    var linkingAl by remember { mutableStateOf(false) }
    var removingAl by remember { mutableStateOf(false) }
    var removingAudible by remember { mutableStateOf(false) }
    var linkingHoopla by remember { mutableStateOf(false) }
    var removingHoopla by remember { mutableStateOf(false) }
    var linkingEverand by remember { mutableStateOf(false) }
    var removingEverand by remember { mutableStateOf(false) }
    var removingLibby by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf<String?>(null) }
    var readingLog by remember { mutableStateOf(false) }
    var appSettings by remember { mutableStateOf(false) }
    var things by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    // Which kind the Add sheet is for: book trackers, or reading apps and servers.
    var addingApps by remember { mutableStateOf(false) }
    var addingSource by remember { mutableStateOf(false) }
    var servicesTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    var showLog by remember { mutableStateOf(false) }
    // Opened from elsewhere (the KOReader card on Reading, a book's page).
    val pendingAction by AppActions.pending.collectAsState()
    LaunchedEffect(pendingAction) {
        (pendingAction as? AppAction.ServicePage)?.let {
            // "share" and "devices" are tabs of this page, "log" a sheet on it; the rest are its screens.
            when (it.page) { "share" -> servicesTab = 2; "devices" -> servicesTab = 3; "log" -> showLog = true; "add-source" -> { servicesTab = 1; addingSource = true }
                else -> if (it.page.startsWith("link:")) Trackers.byId(it.page.removePrefix("link:"))?.let { t -> signingIn = t } else page = it.page }
            AppActions.pending.value = null
        }
    }
    val c = Cp.colors
    val tourPart by Tour.part.collectAsState()
    val linked = Trackers.all.filter { state.service(it.id).linked }
    val more = Trackers.all.filter { !state.service(it.id).linked }
    val linkedTrackers = linked.filter { isBookTracker(it) }
    val linkedApps = linked.filter { !isBookTracker(it) }
    val moreTrackers = more.filter { isBookTracker(it) }
    val moreApps = more.filter { !isBookTracker(it) }
    val context = LocalContext.current
    val appVersion = remember(context) { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "" }

    val pageScroll = rememberScrollState()
    // The tour's stops on this page.
    LaunchedEffect(tourPart) { tourPart?.let { servicesTab = it; pageScroll.scrollTo(0) } }
    // Pull past the top to sync now.
    val pullSync = rememberPullToAct { if (!state.running) vm.syncNow() }
    PullFrame(pullSync, state.running, "Pull to sync", "Let go to sync", "Syncing…") { pm ->
        Column(
            pm
                .fillMaxSize()
                .fadeTopEdge(pageScroll.value > 0)
                .verticalScroll(pageScroll)
                .padding(bottom = 32.dp + TabBarSpace)
        ) {
            TabHeader(null, "Sync") {
                // The app's own settings (sync, AI, backup, updates) behind the gear.
                IconCircleButton(R.drawable.lucide_settings, "Settings", { appSettings = true })
            }
            VSpace(12)
            Column(Modifier.padding(horizontal = 16.dp)) {
                // Readync on another phone too, and that one sends: said here, with a way to take over.
                PostingDeviceCard(vm, state)
                // A glance before anything else, for the tab you're on: how many are on, how many want
                // you, a light each, and when it last did something (and, under Share & export, what posts next).
                fun trackerLight(t: Tracker): Pair<String, Int> {
                    val svc = state.service(t.id)
                    val wants = svc.needsReauth || svc.lastError != null || summary(state, t).second
                    return t.name to when { !svc.enabled -> 0; wants -> 2; else -> 1 }
                }
                fun level(h: Health.Status) = when (h.level) { Health.Level.OFF -> 0; Health.Level.GOOD -> 1; else -> 2 }
                val full = io.github.prithirajn.readync.Edition.full
                val otherSender = io.github.prithirajn.readync.sync.PhoneLink.otherSends(androidx.compose.ui.platform.LocalContext.current, state)
                val (onLabel, lights, lastLine) = when (servicesTab) {
                    0, 3 -> Triple(
                        "Trackers on",
                        linkedTrackers.map { trackerLight(it) },
                        // On the phone that doesn't send, "0 on · synced 17d ago" read as broken: say who does.
                        otherSender?.let { "${it.name} sends to them" }
                            ?: linkedTrackers.maxOfOrNull { state.service(it.id).lastSync }?.takeIf { it > 0 }?.let { "Synced ${ago(it)}" } ?: "Not synced yet",
                    )
                    1 -> Triple(
                        "Apps on",
                        listOfNotNull(
                            Health.source(state)?.let { "CrossPoint" to level(it) },
                            Health.kindle(state)?.takeIf { full }?.let { "Kindle" to level(it) },
                            Health.libby(state)?.takeIf { full }?.let { "Libby" to level(it) },
                            Health.audible(state)?.takeIf { full }?.let { "Audible" to level(it) },
                            Health.hoopla(state)?.let { "hoopla" to level(it) },
                            Health.koSsh(state)?.let { "KOReader" to level(it) } ?: ("KOReader" to 1).takeIf { io.github.prithirajn.readync.sync.KoCalibreReceive.received(state) },
                            Health.everand(state)?.let { "Everand" to level(it) },
                            (Health.mihon(state) ?: Health.anilist(state))?.let { "Manga" to level(it) },
                            Health.kosync(state)?.let { "KOSync" to level(it) },
                            Health.moon(state)?.let { "Moon+" to level(it) },
                        ) + linkedApps.map { trackerLight(it) },
                        (listOf(state.sourceOkAt, state.kosyncOkAt, state.moonOkAt, state.hooplaOkAt, state.everandOkAt) +
                            (if (full) listOf(state.kindleOkAt, state.libbyOkAt, state.audibleOkAt) else emptyList()) +
                            linkedApps.map { state.service(it.id).lastSync }).max().takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Not checked yet",
                    )
                    else -> Triple(
                        "Connected",
                        SocialNets.all().filter { SocialNets.connected(state, it.id) }.map { it.name to 1 } +
                            listOfNotNull(
                                ("Readwise" to 1).takeIf { state.readwiseToken != null },
                                ("Notion" to 1).takeIf { state.notionToken != null },
                                ("Obsidian" to 1).takeIf { state.obsidianFolder != null },
                            ),
                        if (!io.github.prithirajn.readync.sync.PostingDevice.isThis(androidx.compose.ui.platform.LocalContext.current, state)) "Posting from your other phone"
                        else state.threadsPostLog.maxOrNull()?.let { "Posted ${ago(it * 1000)}" } ?: "Nothing posted yet",
                    )
                }
                run {
                    // The next 3 posts across your social networks (worked out off the main thread, again as things change).
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    var nextPosts by remember { mutableStateOf<List<UpcomingPosts.Upcoming>>(emptyList()) }
                    var openPost by remember { mutableStateOf<UpcomingPosts.Upcoming?>(null) }
                    LaunchedEffect(state.threadsPostLog, state.threadsBooks, state.threadsSeen, state.extras, state.books.size, state.threadsToken) {
                        nextPosts = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            runCatching { UpcomingPosts.next(ctx, state) }.getOrDefault(emptyList())
                        }
                    }
                    openPost?.let { u -> UpcomingPostSheet(vm, state, u) { openPost = null } }
                    if (io.github.prithirajn.readync.ui.theme.Look.hi) HiSyncStatus(
                        lights, onLabel.lowercase(), lastLine, state.running && servicesTab != 2,
                        Modifier.padding(bottom = 14.dp).animateContentSize(),
                        next = if (servicesTab == 2) nextPosts else emptyList(), onOpenPost = { openPost = it }, page = servicesTab,
                    ) else ServicesMasthead(
                        lights,
                        label = onLabel.lowercase(),
                        lastLine = lastLine,
                        running = state.running && servicesTab != 2,
                        next = if (servicesTab == 2) nextPosts else emptyList(),
                        modifier = Modifier.padding(bottom = 18.dp).animateContentSize(),
                        onOpenPost = { openPost = it },
                    )
                }
                Box(Modifier.tourSpot("parts")) { PageTabs(listOf("Trackers", "Sources", "Sharing", "Devices"), servicesTab) { servicesTab = it } }
                // The tab's page slides in from the side you moved toward.
                androidx.compose.animation.AnimatedContent(
                    servicesTab,
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 420f)) { it / 5 * dir } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)))
                            .togetherWith(androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(180)) { -it / 6 * dir } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)))
                            .using(androidx.compose.animation.SizeTransform(clip = false))
                    },
                    label = "servicesTab",
                ) { tab -> Column(Modifier.fillMaxWidth()) {
                when (tab) {
                    0 -> {
                    if (io.github.prithirajn.readync.ui.theme.Look.hi) {
                        // Highlighter: the trackers as a grid of cards, the last cell adding one.
                        VSpace(16)
                        // The ones you said you use, not signed in to yet: here to be, until Getting started is put away.
                        val waiting = if (state.extras["gettingStarted.hidden"] == "1") emptyList() else FirstRun.picked(state).filter { !FirstRun.trackerOn(state, it) }
                        HiTrackerGrid(
                            vm, state, linkedTrackers,
                            onOpen = { settings = it }, onRelink = { signingIn = it },
                            onAdd = if (moreTrackers.isNotEmpty()) { { addingApps = false; adding = true } } else null,
                            addLabel = if (linkedTrackers.isEmpty() && waiting.isEmpty()) "Link a book tracker" else "Add a tracker",
                            waiting = waiting, onSignIn = { AppActions.pending.value = FirstRun.goToTracker(it) },
                        )
                    } else if (linkedTrackers.isNotEmpty()) {
                        VSpace(16)
                        RisoList {
                            linkedTrackers.forEachIndexed { i, t ->
                                if (i > 0) RowDivider()
                                Box(Modifier.riseIn(i + 1)) { LinkedRow(vm, state, t, onOpen = { settings = t }, onRelink = { signingIn = t }, onRemove = { unlinking = t }) }
                            }
                        }
                    }
                        // Everything not linked yet waits in the Add sheet instead of a long list here.
                        if (moreTrackers.isNotEmpty() && !io.github.prithirajn.readync.ui.theme.Look.hi) {
                            VSpace(12)
                            AddServiceRow(if (linkedTrackers.isEmpty()) "Link a book tracker" else "Add a book tracker", Modifier.tourSpot("add-tracker")) { addingApps = false; adding = true }
                        }
                        // Before highlights go out: off unless you want to look at each one first (for spoilers).
                        if (linkedTrackers.isNotEmpty()) {
                            VSpace(16)
                            DeviceLabel("Before highlights go out", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
                            CheckHighlightsCard(vm, state)
                        }
                    }
                    1 -> {
                    val unsetSources = buildList {
                        val full = io.github.prithirajn.readync.Edition.full
                        if (full && state.kindle == null) add(Triple("kindle", "Amazon Kindle", "Your Kindle reading progress and highlights"))
                        if (!clippingsIn(state)) add(Triple("clippings", "Kindle clippings file", "Highlights and notes from a Kindle's My Clippings.txt, sideloaded books too"))
                        if (full && state.libby == null) add(Triple("libby", "Libby", "Library loans, or a Reading Journey export"))
                        if (full && state.audible == null) add(Triple("audible", "Audible", "Audiobook listening progress"))
                        if (state.hoopla == null) add(Triple("hoopla", "hoopla", "Borrowed ebooks and audiobooks"))
                        if (state.everand == null) add(Triple("everand", "Everand", "Ebooks and audiobooks"))
                        if (!io.github.prithirajn.readync.source.BookFunnel.on(state)) add(Triple("bookfunnel", "BookFunnel", "Your BookFunnel library: reader magnets, review copies, bonus stories"))
                        if (!(state.mihon != null || state.anilist != null || state.mal != null || state.mangaLinks.sendPair != null)) add(Triple("mihon", "Manga & comics", "Mihon on any device, AniList, MyAnimeList"))
                        if (state.kosync == null) add(Triple("kosync", "KOSync server", "KOReader's progress sync"))
                        // KOReader itself, with or without a KOSync server or CrossPoint: its setup used to open only
                        // from those two pages, so someone with neither couldn't find it (28 Dec).
                        if (!koReaderOn(state)) add(Triple("kohl", "KOReader", "Highlights, notes, where you are and reading time, with nothing to install"))
                        if (state.moon == null) add(Triple("moon", "Moon+ Reader", "Its WebDAV sync"))
                        if (io.github.prithirajn.readync.source.Librera.folder(state) == null) add(Triple("librera", "Librera", "Its sync folder"))
                        if (!io.github.prithirajn.readync.source.KoboFile.on(state)) add(Triple("kobofile", "Kobo e-reader", "Every book on it, sideloaded ones too, with highlights"))
                        // Each ARC site and each web novel site on its own (25 Dec).
                        val arcOn = io.github.prithirajn.readync.source.Arcs.linked(state).toSet()
                        for (a in io.github.prithirajn.readync.source.Arcs.Site.entries) if (a !in arcOn) add(Triple("arc:${a.key}", a.title, arcNote(a)))
                        for (w in io.github.prithirajn.readync.source.WebFollows.Site.values()) if (!io.github.prithirajn.readync.sync.WebSiteSync.on(state, w.key)) add(Triple("web:${w.key}", w.title, webNote(w)))
                    }
                    // One way to add anything you read in: sources and reading apps alike, grouped, each with tags.
                    val choices = sourceChoices(unsetSources, moreApps, onPage = { addingSource = false; page = it }, onApp = { addingSource = false; signingIn = it })
                    // Everything else as one short list of rows, each opening its own sheet, so the page
                    // stays a glance instead of a long scroll. Highlighter: a grid of cards, as Trackers.
                    VSpace(16)
                    // Your connections by kind, under the same headings as Add a source (25 Dec); a heading
                    // shows only once something is in it.
                    val rows = ArrayList<Pair<Int, @Composable () -> Unit>>()
                    rows += 0 to @Composable {
                        NavRow(
                            R.drawable.lucide_library_big, "CrossPoint", tile = "CrossPoint", tags = if (state.account == null) emptyList() else listOf("\u21C4 Two-way"),
                            summary = if (state.account == null) "Not signed in · for a CrossPoint reader" else listOfNotNull(state.account.username, state.sourceOkAt.takeIf { it > 0 }?.let { "reached ${ago(it)}" }).joinToString(" · ").ifEmpty { null },
                            trailing = { if (state.account != null) Health.source(state)?.let { h -> HealthLight(h) { vm.checkCrossPoint() } } },
                        ) { page = "crosspoint" }
                    }

                        // A Kindle's clippings file, once one has been brought in: here for the next one.
                        if (clippingsIn(state)) rows += 0 to @Composable {
                            val n = state.historyClips.count { it.id.startsWith(CLIPPINGS_ID) }
                            NavRow(R.drawable.lucide_book_open, "Kindle clippings file", tile = "Kindle", tags = listOf("\u2190 Brings in", "Highlights"),
                                summary = "$n highlight${if (n == 1) "" else "s"}") { page = "clippings" }
                        }
                        // Only the sources you've set up are listed; the rest wait under "Add a source".
                        val full = io.github.prithirajn.readync.Edition.full
                        if (full && state.kindle != null) { rows += 2 to @Composable {
                            NavRow(
                                R.drawable.lucide_book_open, "Amazon Kindle", tile = "Kindle", tags = listOf("\u2190 Brings in"),
                                summary = when {
                                    state.kindleError != null -> "Needs you to sign in again"
                                    else -> state.kindleOkAt.takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Linked"
                                },
                                summaryWarn = state.kindleError != null,
                                trailing = { Health.kindle(state)?.let { h -> HealthLight(h) { vm.checkKindle() } } },
                            ) { page = "kindle" }
                        }
                        }
                        if (full && state.libby != null) { rows += 2 to @Composable {
                            NavRow(
                                R.drawable.lucide_library_big, "Libby", tile = "Libby", tags = listOf("\u2190 Brings in"),
                                summary = when {
                                    state.libbyError != null -> "Needs you to link again"
                                    else -> state.libbyOkAt.takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Linked"
                                },
                                summaryWarn = state.libbyError != null,
                                trailing = { Health.libby(state)?.let { h -> HealthLight(h) { vm.checkLibby() } } },
                            ) { page = "libby" }
                        }
                        }
                        if (full && state.audible != null) { rows += 2 to @Composable {
                            NavRow(
                                R.drawable.lucide_headphones, "Audible", tile = "Audible", tags = listOf("\u2190 Brings in"),
                                summary = when {
                                    state.audibleError != null -> "Needs you to sign in again"
                                    else -> state.audibleOkAt.takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Linked"
                                },
                                summaryWarn = state.audibleError != null,
                                trailing = { Health.audible(state)?.let { h -> HealthLight(h) { vm.checkAudible() } } },
                            ) { page = "audible" }
                        }
                        }
                        if (state.hoopla != null) { rows += 2 to @Composable {
                            NavRow(
                                R.drawable.lucide_library_big, "hoopla", tile = "hoopla", tags = listOf("\u2190 Brings in"),
                                summary = when {
                                    state.hooplaError != null -> "Needs you to sign in again"
                                    else -> state.hooplaOkAt.takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Linked"
                                },
                                summaryWarn = state.hooplaError != null,
                                trailing = { Health.hoopla(state)?.let { h -> HealthLight(h) { vm.checkHoopla() } } },
                            ) { page = "hoopla" }
                        }
                        }
                        if (state.everand != null) { rows += 2 to @Composable {
                            NavRow(
                                R.drawable.lucide_headphones, "Everand", tile = "Everand", tags = listOf("\u2190 Brings in"),
                                summary = when {
                                    state.everandError != null -> "Needs you to sign in again"
                                    else -> state.everandOkAt.takeIf { it > 0 }?.let { "Checked ${ago(it)}" } ?: "Linked"
                                },
                                summaryWarn = state.everandError != null,
                                trailing = { Health.everand(state)?.let { h -> HealthLight(h) { vm.checkEverand() } } },
                            ) { page = "everand" }
                        }
                        }
                        val mangaOn = state.mihon != null || state.anilist != null || state.mal != null || state.mangaLinks.sendPair != null
                        if (mangaOn) { rows += 3 to @Composable {
                            NavRow(
                                R.drawable.lucide_book_open, "Manga & comics", tile = if (state.mihon == null && state.mangaLinks.sendPair == null && state.anilist != null) "AniList" else "Mihon", tags = listOf("\u21C4 Two-way"),
                                summary = when {
                                    state.mihonError != null || state.anilistError != null -> "Needs attention"
                                    else -> listOfNotNull(
                                        state.mihon?.let { "Mihon here" },
                                        state.mangaLinks.sendPair?.let { p -> p.from ?: "another device" },
                                        state.anilist?.let { "AniList" },
                                        state.mal?.let { "MyAnimeList" },
                                    ).joinToString(" + ")
                                },
                                summaryWarn = (state.mihon != null && state.mihonError != null) || (state.anilist != null && state.anilistError != null),
                                trailing = {
                                    (Health.mihon(state)?.takeIf { it.level == Health.Level.BAD } ?: Health.anilist(state)?.takeIf { it.level == Health.Level.BAD } ?: Health.mihon(state) ?: Health.anilist(state))
                                        ?.let { h -> HealthLight(h) { vm.checkMihon() } }
                                },
                            ) { page = "mihon" }
                        }
                        }
                        state.kosync?.let { k -> rows += 0 to @Composable {
                            NavRow(
                                R.drawable.lucide_server, "KOSync server", tile = "KOReader", tags = listOf("\u21C4 Two-way"), summary = k.username + " · " + k.server.substringAfter("://"),
                                trailing = { Health.kosync(state)?.let { h -> HealthLight(h) { vm.checkKosync() } } },
                            ) { page = "kosync" }
                        }
                        }
                        if (koReaderOn(state)) { rows += 0 to @Composable {
                            NavRow(
                                R.drawable.lucide_book_open, "KOReader", tile = "KOReader", tags = listOf("\u2190 Brings in", "Highlights"),
                                summary = "${state.koClips.size} highlight${if (state.koClips.size == 1) "" else "s"}",
                                trailing = { (Health.koLocal(state) ?: Health.koHl(state) ?: Health.koSsh(state))?.let { h -> HealthLight(h) { page = "kohl" } } },
                            ) { page = "kohl" }
                        }
                        }
                        state.moon?.let { m -> rows += 0 to @Composable {
                            NavRow(
                                R.drawable.lucide_moon, "Moon+ Reader", tile = "Moon+ Reader", tags = listOf("\u2190 Brings in"), summary = m.username + " · " + m.server.substringAfter("://").substringBefore('/'),
                                trailing = { Health.moon(state)?.let { h -> HealthLight(h) { vm.checkMoon() } } },
                            ) { page = "moon" }
                        }
                        }
                        io.github.prithirajn.readync.source.Librera.folder(state)?.let { rows += 0 to @Composable {
                            NavRow(
                                R.drawable.lucide_book_open, "Librera", tile = "Librera", tags = listOf("\u2190 Brings in"),
                                summary = io.github.prithirajn.readync.source.Librera.error(state) ?: "Its sync folder",
                            ) { page = "librera" }
                        }
                        }
                        io.github.prithirajn.readync.source.KoboFile.on(state).takeIf { it }?.let { rows += 0 to @Composable {
                            NavRow(
                                R.drawable.lucide_book_open, "Kobo e-reader", tile = "Kobo", tags = listOf("\u2190 Brings in", "Highlights"),
                                summary = io.github.prithirajn.readync.source.KoboFile.error(state) ?: listOfNotNull(
                                    io.github.prithirajn.readync.source.KoboFile.folder(state)?.let { "By cable or folder" },
                                    io.github.prithirajn.readync.source.KoboFile.ssh(state)?.let { "Wi-Fi " + it.host },
                                ).joinToString(" · "),
                            ) { page = "kobofile" }
                        }
                        }
                        // BookFunnel, once read (25 Dec).
                        val BF = io.github.prithirajn.readync.source.BookFunnel
                        if (BF.on(state)) rows += 2 to @Composable {
                            val out = state.extras[BF.OUT] != null
                            val n = BF.all(state).size
                            NavRow(
                                R.drawable.lucide_book_open, "BookFunnel", tile = "BookFunnel", tags = listOf("\u2190 Brings in"),
                                summary = if (out) "Needs you to sign in again" else "$n book${if (n == 1) "" else "s"}" + (state.extras[BF.AT]?.toLongOrNull()?.let { " \u00B7 read ${ago(it * 1000)}" } ?: ""),
                                summaryWarn = out,
                            ) { page = "bookfunnel" }
                        }
                        // Each ARC site you've signed in to, on its own.
                        val A = io.github.prithirajn.readync.source.Arcs
                        val dueAll = A.dueSoon(state, days = 7)
                        for (site in A.linked(state)) rows += 4 to @Composable {
                            val out = state.extras[A.outKey(site)] != null
                            val due = dueAll.count { it.second.site == site }
                            val count = A.all(state).count { it.value.site == site }
                            NavRow(
                                R.drawable.lucide_bookmark, site.title, tile = site.title, tags = listOf("\u2190 Brings in", "Beta"),
                                summary = when {
                                    out -> "Needs you to sign in again"
                                    else -> "$count ARC${if (count == 1) "" else "s"}" + if (due > 0) " \u00B7 $due due soon" else ""
                                },
                                summaryWarn = out || due > 0,
                            ) { page = "arc:${site.key}" }
                        }
                        // Each web novel site kept in step, on its own.
                        val ws = io.github.prithirajn.readync.sync.WebSiteSync
                        for (w in io.github.prithirajn.readync.source.WebFollows.Site.values()) if (ws.on(state, w.key)) rows += 5 to @Composable {
                            val out = state.extras[ws.outKey(w.key)] != null
                            NavRow(
                                R.drawable.lucide_book_open, w.title, tile = w.title, tags = listOf(if (w == io.github.prithirajn.readync.source.WebFollows.Site.NOVEL_UPDATES) "\u2190 Brings in" else "\u21C4 Two-way"),
                                summary = if (out) "Needs you to sign in again" else state.extras[ws.atKey(w.key)]?.toLongOrNull()?.let { t -> "Checked ${ago(if (t < 10_000_000_000L) t * 1000 else t)}" } ?: "In step every few hours",
                                summaryWarn = out,
                            ) { page = "web:${w.key}" }
                        }
                        // Reading apps and servers linked here, each under its kind.
                        linkedApps.forEachIndexed { i, t ->
                            rows += groupOf(t.id) to @Composable { Box(Modifier.riseIn(i + 1)) { LinkedRow(vm, state, t, onOpen = { settings = t }, onRelink = { signingIn = t }, onRemove = { unlinking = t }) } }
                        }
                    val firstGroup = rows.minOfOrNull { it.first }
                    for ((g, title) in GROUPS.withIndex()) {
                        val list = rows.filter { it.first == g }
                        if (list.isEmpty()) continue
                        VSpace(if (g == firstGroup) 12 else 18)
                        DeviceLabel(title, color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
                        RisoList(gridInHi = true) {
                            list.forEachIndexed { i, r -> if (i > 0) RowDivider(); r.second() }
                        }
                    }
                    // Highlighter: adding one is a card of its own after the groups.
                    if (io.github.prithirajn.readync.ui.theme.Look.hi && choices.isNotEmpty()) {
                        VSpace(18)
                        RisoList(gridInHi = true) { AddServiceRow("Add a source", Modifier.tourSpot("add-source")) { addingSource = true } }
                    }
                    if (choices.isNotEmpty() && !io.github.prithirajn.readync.ui.theme.Look.hi) {
                        VSpace(12)
                        AddServiceRow("Add a source", Modifier.tourSpot("add-source")) { addingSource = true }
                    }
                    if (addingSource) AddSourceSheet(choices, onClose = { addingSource = false })
                    }
                    // The sync log (moved here from Activity): what each tracker and source did, and what went wrong.
                    // Send to CrossPoint, all in one place (8 Dec, his call: where the log was).
                    3 -> { VSpace(12); DevicesPage(vm, state) }
                    else -> {
                        VSpace(16)
                        // Social networks, as connectors: the connected ones, each with its own page; the rest under "Add".
                        DeviceLabel("Social media", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
                        SocialsList(vm, state) { id -> page = "social:$id" }
                        // Each place your highlights can go as text, with its own page of options.
                        VSpace(14)
                        DeviceLabel("Highlights as text", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
                        RisoList {
                            ExportRow(state, "readwise", "Readwise", state.readwiseToken != null,
                                if (state.readwiseToken != null) "${state.readwiseDone.size} sent" else "Daily review, and Readwise's own exports") { page = "readwise" }
                            RowDivider()
                            ExportRow(state, "notion", "Notion", state.notionToken != null,
                                if (state.notionToken != null) "${state.notionPages.size} book page${if (state.notionPages.size == 1) "" else "s"} · ${state.notionDone.size} highlights" else "A page per book, or a live bookshelf") { page = "notion" }
                            RowDivider()
                            ExportRow(state, "obsidian", "Obsidian", state.obsidianFolder != null,
                                if (state.obsidianFolder != null) io.github.prithirajn.readync.sync.ObsidianShelf.notes(state).let { "$it book note${if (it == 1) "" else "s"} in your vault" } else "A note per book, or a live bookshelf in your vault") { page = "obsidian" }
                        }
                        // Your own copy of everything: backups, moving phones, and history from other apps.
                        VSpace(14)
                        DeviceLabel("Your data", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
                        RisoList {
                            NavRow(R.drawable.lucide_download, "Backup & import", "Back up, move to a new phone, or bring in history from Goodreads, StoryGraph, Hardcover or KOReader") { page = "backup" }
                            RowDivider()
                            // Moved here from Activity › Your library, beside the app's other copies of your data.
                            NavRow(R.drawable.lucide_list_checks, "Reading log", "Every book as a spreadsheet (Excel or CSV): dates, rating, review, pages, series, genres, highlights") { readingLog = true }
                        }
                        if (readingLog) ExportSheet(state) { readingLog = false }
                    }
                }
                } }
                // The simpler layout's extras, switched on here (13 Dec).
                if (FirstRun.simple(state)) { VSpace(20); MoreFeaturesCard(vm, state) }
                // Under every tab: the log and the diagnostics file, for when something doesn't go through.
                // Not on a new install with nothing connected: there's nothing to have gone wrong yet.
                if (!FirstRun.simple(state) || FirstRun.anyTracker(state) || FirstRun.anySource(state)) {
                    VSpace(20)
                    DiagnosticsRow(onLog = { showLog = true })
                }
                if (showLog) SyncLogSheet(state) { showLog = false }
            }
        }
    }

    if (things) ThingsSheet({ appSettings = false }) { things = false }
    if (appSettings) {
        SettingsSheet("Settings", onClose = { appSettings = false }) {
            RisoList {

                val s0 = state.settings
                val every = s0.intervalMinutes.let { m -> if (m < 60) "every $m min" else if (m == 60) "every hour" else "every ${m / 60} hours" }
                NavRow(
                    R.drawable.lucide_settings, "Sync settings",
                    "Syncs $every" + (if (s0.wifiOnly) " on Wi-Fi" else "") + (if (s0.quietFrom >= 0) " · quiet at night" else ""),
                ) { appSettings = false; page = "sync" }
                RowDivider()
                val model = remember(state.settings) { vm.aiModel() }
                NavRow(
                    R.drawable.lucide_sparkles, "On-device AI",
                    model?.first?.substringBeforeLast('.')?.let { "$it · on this phone" } ?: "Off · add a model to try it",
                ) { appSettings = false; page = "ai" }
                RowDivider()
                NavRow(R.drawable.lucide_lightbulb, "Things you can do", "The tour again, and what else Readync does") { things = true }
                RowDivider()
                NavRow(R.drawable.lucide_hash, "Storage", "What the app keeps on this phone, and clearing it") { appSettings = false; page = "storage" }
                RowDivider()
                NavRow(R.drawable.lucide_refresh_cw, "App update", if (appVersion.isNotEmpty()) "Version $appVersion" else null) { appSettings = false; page = "update" }
            }
            VSpace(24)
            Text(
                "${io.github.prithirajn.readync.Edition.name} $appVersion · Fonts: Fraunces, Literata, Lora, Inter, Caveat, IBM Plex Sans, Kalam, Anton, Shrikhand (OFL) · Icons: Lucide (ISC) · Pages in other scripts read by Tesseract (Apache 2.0) · Requests based on ShelfSync (MIT)",
                style = CpType.small,
                color = c.faint,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            // Optional, no strings attached: everything works the same either way.
            VSpace(10)
            val links = androidx.compose.ui.platform.LocalUriHandler.current
            PillButton("\u2615 Buy me a coffee", { runCatching { links.openUri("https://buymeacoffee.com/prithi") } })

        }
    }
    if (adding) {
        SettingsSheet(if (addingApps) "Add a reading app or server" else "Add a book tracker", onClose = { adding = false }) {
            val group = if (addingApps) moreApps else moreTrackers
            if (addingApps) {
                Quiet("Two-way ones take your progress and send their own place back. Ones that read only bring your place in.", Modifier.padding(start = 4.dp, bottom = 10.dp), color = c.faint)
            }
            RisoList {
                group.forEachIndexed { i, t ->
                    if (i > 0) RowDivider()
                    AvailableRow(t, onServer = t.id in state.serverLinked, onLink = { adding = false; signingIn = t })
                }
            }
            VSpace(14)
        }
    }

    page?.let { p ->
        val socialPages = SocialNets.all().map { "social:${it.id}" }
        val arcPages = io.github.prithirajn.readync.source.Arcs.Site.entries.map { "arc:${it.key}" }
        val webPages = io.github.prithirajn.readync.source.WebFollows.Site.values().map { "web:${it.key}" }
        SettingsSheet(
            when (p) {
                "crosspoint" -> "CrossPoint account"; "kindle" -> "Amazon Kindle"; "clippings" -> "Kindle clippings file"; "libby" -> "Libby"; "audible" -> "Audible"; "hoopla" -> "hoopla"; "everand" -> "Everand"; "mihon" -> "Manga & comics"; "kosync" -> "KOSync server"; "moon" -> "Moon+ Reader"; "librera" -> "Librera"; "kobofile" -> "Kobo e-reader"; "kohl" -> "KOReader highlights & bookmarks"; "arcs" -> "ARC reviews"; "bookfunnel" -> "BookFunnel"; "webfollows" -> "Web novels you follow"
                else -> if (p.startsWith("arc:")) io.github.prithirajn.readync.source.Arcs.Site.of(p.removePrefix("arc:"))?.title ?: "ARC reviews"
                    else if (p.startsWith("web:")) webSite(p.removePrefix("web:"))?.title ?: "Web novels" else null
            } ?: when (p) {
                "sync" -> "Sync settings"; "ai" -> "On-device AI"; "backup" -> "Backup & import"; "threads" -> "Threads"; "socials" -> "Post elsewhere"; in socialPages -> SocialNets.title(p.removePrefix("social:")); "exports" -> "Export highlights"; "readwise" -> "Readwise"; "notion" -> "Notion"; "obsidian" -> "Obsidian"; "storage" -> "Storage"; else -> "App update"
            },
            onClose = { page = null },
        ) {
            when (p) {
                "crosspoint" -> if (state.account == null) CpCard {
                    // Used without CrossPoint so far: signing in is the one thing to do here.
                    Column(Modifier.padding(16.dp)) {
                        Quiet("Have a CrossPoint reader (Xteink and others)? Sign in with its CrossPoint Sync account and its books join the ones from your other apps; a book on both is kept once.")
                        VSpace(12)
                        BigButton("Sign in with CrossPoint", { page = null; vm.wantCrossPoint() })
                    }
                } else CpCard {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        ServiceTile(state.account.username ?: "?", 40.dp)
                        HSpace(12)
                        Column(Modifier.weight(1f)) {
                            Text(state.account.username ?: "", style = CpType.bodyStrong, color = c.text)
                            Quiet(state.account.server?.removePrefix("https://") ?: "", maxLines = 1)
                            val since = state.sourceOkAt.takeIf { it > 0 }?.let { "Last reached ${ago(it)}" }
                            since?.let { AnimatedQuiet(it, color = c.faint, maxLines = 1) }
                        }
                        Health.source(state)?.let { h -> HealthLight(h) { vm.checkCrossPoint() } }
                    }
                    RowDivider()
                    KoHlHint(state, "Reading in KOReader too? Your position comes through sync, but its highlights, notes and bookmarks don't. They can come from KOReader's own files instead, and your CrossPoint ones can go to KOReader.") { page = "kohl" }
                    RowDivider()
                    Box(Modifier.padding(16.dp)) { BigButton("Sign out", { page = null; signingOut = true }, filled = false, danger = true) }
                }
                "kindle" -> KindleCard(vm, state, onLink = { linkingKindle = true }, onRemove = { page = null; removingKindle = true })
                "clippings" -> ClippingsCard(vm)
                "mihon" -> MihonCard(vm, state, onRemove = { removingMihon = true }, onLinkMu = { linkingMu = true }, onRemoveMu = { removingMu = true }, onLinkAl = { linkingAl = true }, onRemoveAl = { removingAl = true })
                "audible" -> AudibleCard(vm, state, onLink = { linkingAudible = true }, onRemove = { page = null; removingAudible = true })
                "libby" -> LibbyCard(vm, state, onLink = { linkingLibby = true }, onRemove = { page = null; removingLibby = true })
                "hoopla" -> HooplaCard(vm, state, onLink = { linkingHoopla = true }, onRemove = { page = null; removingHoopla = true })
                "everand" -> EverandCard(vm, state, onLink = { linkingEverand = true }, onRemove = { page = null; removingEverand = true })
                "kosync" -> Column {
                    KosyncCard(vm, state, onAdd = { addingKosync = true }, onRemove = { page = null; removingKosync = true })
                    if (state.kosync != null) {
                        VSpace(12)
                        CpCard { KoHlHint(state, "KOSync carries only your reading position, so KOReader's highlights, notes and bookmarks don't come with it. They can come from KOReader's own files instead.") { page = "kohl" } }
                    }
                }
                "kohl" -> KoHlCard(vm, state, onAdd = { addingKoHl = true }, onRemove = { page = null; removingKoHl = true })
                "threads", "social:threads" -> ThreadsCard(vm, state)
                in socialPages -> SocialPage(vm, state, p.removePrefix("social:"))
                "exports" -> ExportsCard(vm, state)
                "readwise", "notion", "obsidian" -> ExportPage(vm, state, p)
                "librera" -> LibreraCard(vm, state, onRemoved = { page = null })
                "kobofile" -> KoboFileCard(vm, state, onRemoved = { page = null })
                "moon" -> MoonCard(vm, state, onAdd = { addingMoon = true }, onGuide = { moonGuide = true }, onRemove = { page = null; removingMoon = true })
                "sync" -> SyncSettingsCard(vm, state)
                "ai" -> OnDeviceAiCard(vm, state)
                "backup" -> { AutoBackupCard(vm); VSpace(16); BackupCard(vm); VSpace(16); HistoryImportCard(vm) }
                "arcs" -> ArcSitesCard(vm, state)
                "bookfunnel" -> BookFunnelCard(vm, state)
                "webfollows" -> WebFollowsCard(vm)
                // One site at a time (25 Dec): its sign-in, its books, and what's due there.
                in arcPages -> ArcSitesCard(vm, state, only = io.github.prithirajn.readync.source.Arcs.Site.of(p.removePrefix("arc:")))
                in webPages -> WebFollowsCard(vm, only = webSite(p.removePrefix("web:")))
                "storage" -> StorageCard(vm, onAi = { page = "ai" })
                else -> AppUpdateCard(vm, state, appVersion)
            }
        }
    }

    // Only while still linked: unlinking from inside the sheet closes it.
    settings?.takeIf { state.service(it.id).linked }?.let { t ->
        TrackerSheet(vm, state, t, onClose = { settings = null }, onUnlink = { settings = null; unlinking = t })
    }
    signingIn?.let { t ->
        when (t.signInKind) {
            SignInKind.PASSWORD -> PasswordSheet(vm, t) { signingIn = null }
            SignInKind.WEBVIEW -> if (byPassword) PasswordSheet(vm, t) { signingIn = null; byPassword = false }
                else WebSignIn(vm, t, onPassword = if (t.passwordToo) ({ byPassword = true }) else null) { signingIn = null }
            SignInKind.TOKEN -> TokenSheet(vm, t) { signingIn = null }
            SignInKind.DEVICE_CODE -> PairSheet(vm, t) { signingIn = null }
            SignInKind.SERVER -> ServerSignInSheet(vm, t) { signingIn = null }
            SignInKind.OAUTH -> OAuthSignInSheet(vm, t) { signingIn = null }
            // Google Books: what it can and can't do first (Google switched progress off), then
            // Google's sheet, then your Play Books library to put on shelves.
            // The public versions have no Google sign-in (5.28.2): the Play Books version reads the Play
            // Books app; the main one says how to get that version.
            SignInKind.GOOGLE -> if (t.libraryOnly) {
                if (Edition.playBooks) PlayBooksSetupSheet(vm, onLinked = { settingUpReader = t }) { signingIn = null }
                else PlayBooksVersionSheet { signingIn = null }
            } else if (!googleIntroRead) GoogleBooksIntroSheet(onContinue = { googleIntroRead = true }, onClose = { signingIn = null })
                else GoogleSignInSheet(vm, t, onLinked = { pickingPlayBooks = t }) { signingIn = null; googleIntroRead = false }
            SignInKind.EMAIL_CODE -> EmailCodeSheet(vm, t) { signingIn = null }
        }
    }
    settingUpReader?.let { t -> PlayBooksReaderSheet(vm, t) { settingUpReader = null } }
    pickingPlayBooks?.let { t -> GooglePicksSheet(vm, state, t) { pickingPlayBooks = null } }
    unlinking?.let { t ->
        ConfirmSheet(
            title = "Remove ${t.name}?",
            body = "It comes off your list, with its book matches and any queued syncs. Nothing is changed on ${t.name}; you can link it again from Add.",
            action = "Remove",
            onConfirm = { vm.unlinkTracker(t) },
            onClose = { unlinking = null },
        )
    }
    if (linkingKindle) KindleSignInSheet(vm) { linkingKindle = false }
    if (removingKindle) {
        ConfirmSheet(
            title = "Disconnect Amazon Kindle?",
            body = "${io.github.prithirajn.readync.Edition.name} stops checking Kindle reading progress and highlights. Your books remain in your library.",
            action = "Disconnect",
            onConfirm = { vm.removeKindle() },
            onClose = { removingKindle = false },
        )
    }
    if (linkingAudible) AudibleSignInSheet(vm) { linkingAudible = false }
    if (removingMihon) {
        ConfirmSheet(
            title = "Disconnect Mihon?",
            body = "${io.github.prithirajn.readync.Edition.name} stops reading its backups. Your volumes remain in your library.",
            action = "Disconnect",
            onConfirm = { vm.removeMihon() },
            onClose = { removingMihon = false },
        )
    }
    if (linkingMu) MangaUpdatesSheet(vm) { linkingMu = false }
    if (linkingAl) AniListSheet(vm, state) { linkingAl = false }
    if (removingAl) {
        ConfirmSheet(
            title = "Disconnect AniList?",
            body = "Your AniList list stops being read here, and chapters stop going there. Nothing is changed on AniList; your volumes remain in your library.",
            action = "Disconnect",
            onConfirm = { vm.removeAniList() },
            onClose = { removingAl = false },
        )
    }
    if (removingMu) {
        ConfirmSheet(
            title = "Disconnect MangaUpdates?",
            body = "Chapters stop going to MangaUpdates. Nothing is changed there.",
            action = "Disconnect",
            onConfirm = { vm.removeMangaUpdates() },
            onClose = { removingMu = false },
        )
    }
    if (removingAudible) {
        ConfirmSheet(
            title = "Disconnect Audible?",
            body = "${io.github.prithirajn.readync.Edition.name} stops reading your Audible progress and removes itself from your Audible devices. Your books remain in your library.",
            action = "Disconnect",
            onConfirm = { vm.removeAudible() },
            onClose = { removingAudible = false },
        )
    }
    if (linkingLibby) LibbySignInSheet(vm) { linkingLibby = false }
    if (linkingHoopla) HooplaSignInSheet(vm) { linkingHoopla = false }
    if (linkingEverand) EverandWebDialog(vm) { linkingEverand = false }
    if (removingEverand) {
        ConfirmSheet(
            title = "Disconnect Everand?",
            body = "${io.github.prithirajn.readync.Edition.name} stops reading your Everand titles, and the highlights it brought from Everand are removed. Your books remain in your library.",
            action = "Disconnect",
            onConfirm = { vm.removeEverand() },
            onClose = { removingEverand = false },
        )
    }
    if (removingHoopla) {
        ConfirmSheet(
            title = "Disconnect hoopla?",
            body = "${io.github.prithirajn.readync.Edition.name} stops reading your hoopla borrows, and the highlights it brought from hoopla are removed. Your books remain in your library.",
            action = "Disconnect",
            onConfirm = { vm.removeHoopla() },
            onClose = { removingHoopla = false },
        )
    }
    if (removingLibby) {
        ConfirmSheet(
            title = "Disconnect Libby?",
            body = "${io.github.prithirajn.readync.Edition.name} stops checking your Libby loans. Your books and highlights remain in your library.",
            action = "Disconnect",
            onConfirm = { vm.removeLibby() },
            onClose = { removingLibby = false },
        )
    }
    if (addingKosync) KosyncSheet(vm) { addingKosync = false }
    if (addingMoon) MoonSheet(vm, onGuide = { moonGuide = true }) { addingMoon = false }
    if (moonGuide) MoonGuideSheet { moonGuide = false }
    if (addingKoHl) KoHlSheet(vm, state) { addingKoHl = false }
    if (removingKoHl) {
        ConfirmSheet(
            title = "Remove KOReader highlights?",
            body = "${io.github.prithirajn.readync.Edition.name} stops reading the plugin's files. Highlights already brought in stay, and nothing changes in KOReader, on Koofr or on your trackers.",
            action = "Remove",
            onConfirm = { vm.removeKoHighlights() },
            onClose = { removingKoHl = false },
        )
    }
    if (removingMoon) {
        ConfirmSheet(
            title = "Remove Moon+ Reader?",
            body = "${io.github.prithirajn.readync.Edition.name} stops reading its sync files. Books already brought in stay, and nothing changes in Moon+ Reader, on Koofr or on your trackers.",
            action = "Remove",
            onConfirm = { vm.removeMoon() },
            onClose = { removingMoon = false },
        )
    }
    if (removingKosync) {
        ConfirmSheet(
            title = "Remove the KOSync server?",
            body = "${io.github.prithirajn.readync.Edition.name} stops checking it. Nothing changes on the server or on your trackers.",
            action = "Remove",
            onConfirm = { vm.removeKosync() },
            onClose = { removingKosync = false },
        )
    }
    if (signingOut) {
        ConfirmSheet(
            title = "Sign out?",
            body = "${io.github.prithirajn.readync.Edition.name} forgets your CrossPoint account, every linked tracker and all book matches on this phone.",
            action = "Sign out",
            onConfirm = { vm.signOut() },
            onClose = { signingOut = false },
        )
    }
}

/** A settings page as a sheet over Services: its title, then its card(s). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSheet(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    val c = Cp.colors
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
                .animateContentSize(androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 260f))
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
        ) {
            Text(title, style = CpType.section, color = c.text, modifier = Modifier.riseIn(0))
            VSpace(14)
            Column(Modifier.riseIn(1)) { content() }
        }
    }
}

/**
 * More features (13 Dec): a new install starts with Library, Highlights and Sync; the other tabs
 * are switched on here, each with a line on what it's for, or everything at once.
 */
@Composable
internal fun MoreFeaturesCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    DeviceLabel("More features", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
    RisoList {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            ThreadsSwitch("Stats", "Your goal, streaks, reading speed, when you'll finish, and your year as a story", state.extras[FirstRun.SHOW_STATS] == "1") { vm.setExtra(FirstRun.SHOW_STATS, if (it) "1" else null) }
            ThreadsSwitch("Discover", "New books in your series, price drops, catalogs and book news", state.extras[FirstRun.SHOW_DISCOVER] == "1") { vm.setExtra(FirstRun.SHOW_DISCOVER, if (it) "1" else null) }
            Text(
                "Show everything", style = CpType.bodyStrong, color = c.accentText,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).bouncyClickable(RoundedCornerShape(10.dp), onClickLabel = "Show every tab") { vm.setExtra(FirstRun.SIMPLE, null) }.padding(vertical = 10.dp),
            )
        }
    }
}


/** Any web-novel site kept in step (Royal Road, Novel Updates, …): then it's listed under Sources, not under Add. */
/** A web novel site by its key ("royalroad", "ao3", …). */
internal fun webSite(key: String) = io.github.prithirajn.readync.source.WebFollows.Site.values().firstOrNull { it.key == key }

/** What each ARC site brings, for Add a source. */
internal fun arcNote(s: io.github.prithirajn.readync.source.Arcs.Site) = when (s) {
    io.github.prithirajn.readync.source.Arcs.Site.NETGALLEY -> "Your approved ARCs, with archive dates and feedback sent"
    else -> "Your review copies, with when each review is due"
}

/** What each web novel site does here, for Add a source. */
internal fun webNote(w: io.github.prithirajn.readync.source.WebFollows.Site) = when (w) {
    io.github.prithirajn.readync.source.WebFollows.Site.ROYAL_ROAD -> "Your follows, your place, chapters marked read there"
    io.github.prithirajn.readync.source.WebFollows.Site.NOVEL_UPDATES -> "Your reading list and the chapter you're on"
    io.github.prithirajn.readync.source.WebFollows.Site.SCRIBBLE_HUB -> "Your reading list, your place, chapters marked read there"
    io.github.prithirajn.readync.source.WebFollows.Site.AO3 -> "Works in your history; kudos when you finish, if you like"
    io.github.prithirajn.readync.source.WebFollows.Site.WATTPAD -> "Your library and your place in each story"
}

internal fun webFollowsOn(state: io.github.prithirajn.readync.data.Snapshot): Boolean =
    io.github.prithirajn.readync.source.WebFollows.Site.values().any { io.github.prithirajn.readync.sync.WebSiteSync.on(state, it.key) }
