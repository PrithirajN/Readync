package io.github.prithirajn.readync.ui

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

/**
 * Threads: your account (a token from your own Meta app), and new highlights posted there by
 * themselves, each as a picture in a look picked at random.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ThreadsCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    var token by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var showHow by remember { mutableStateOf(state.threadsToken == null) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (state.threadsToken == null) {
                Text("Connect your Threads", style = CpType.bodyStrong, color = c.text)
                Quiet("Threads lets an app post for you through Meta's Threads API, with a token from a Meta app of your own (free, a few minutes to set up). Only your posts go through it; nothing else is read.")
            } else {
                Text("@${state.threadsUser ?: "you"}", style = CpType.bodyStrong, color = c.text)
                Quiet("Connected" + (state.threadsTokenAt.takeIf { it > 0 }?.let { " · token renewed ${ago(it * 1000)}, renewed again by itself each month" } ?: ""), color = c.faint)
            }
            if (showHow) {
                VSpace(10)
                Text("Getting a token", style = CpType.label, color = c.text)
                Quiet(
                    "1. On developers.facebook.com, create an app and pick the \u201CAccess the Threads API\u201D use case.\n" +
                        "2. In the app, under App roles \u203A Roles, add your Threads account as a Threads Tester. Accept the invitation in Threads: Settings \u203A Account \u203A Website permissions \u203A Invites.\n" +
                        "3. In the use case, add the threads_basic and threads_content_publish permissions. Then on its Settings tab, scroll to the bottom and tap Generate access token (it starts with TH).\n" +
                        "4. Paste the token here. If it lasts only an hour, paste the app's Threads secret too and it's made into one that lasts 60 days.",
                    color = c.faint,
                )
            }
            if (state.threadsToken == null || showHow) {
                VSpace(10)
                CpTextField(token, { token = it; msg = null }, "Access token", password = true)
                VSpace(6)
                CpTextField(secret, { secret = it; msg = null }, "Threads app secret (optional)", password = true)
                VSpace(8)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(if (busy) "Checking…" else "Connect", {
                        if (!busy && token.isNotBlank()) { busy = true; vm.connectThreads(token, secret.ifBlank { null }) { e -> busy = false; msg = e; if (e == null) { token = ""; secret = ""; showHow = false } } }
                    }, outlined = false)
                    if (state.threadsToken != null) PillButton("Cancel", { showHow = false })
                }
            }
            if (state.threadsToken != null && !showHow) {
                val waiting = remember(state) { ThreadsAuto.waiting(state).size }
                val today = state.threadsPostLog.count { it > System.currentTimeMillis() / 1000 - 86_400 }
                VSpace(14)
                // How it's going, at a glance.
                Screen(Modifier.fillMaxWidth()) {
                    Row {
                        for ((label, n, hot) in listOf(
                            Triple("Posted", state.threadsPosted.size, false),
                            Triple("Today", today, false),
                            Triple("Waiting", waiting, waiting > 0),
                        )) Column(Modifier.weight(1f)) {
                            DeviceLabel(label, color = c.screenDim)
                            RollingNumber(n, CpType.screenSmall.copy(fontSize = 26.sp, lineHeight = 28.sp), if (hot) c.accent else c.screenText)
                        }
                    }
                }
                // Why what's waiting hasn't gone up yet, and when it will.
                ThreadsAuto.nextNote(state)?.let { VSpace(8); Text(it, style = CpType.small, color = c.quiet) }
                state.threadsError?.let { VSpace(8); Text(it, style = CpType.small, color = c.errorText) }

                ThreadsSection("Posting")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Posts a day", style = CpType.body, color = c.text)
                        Text("Never in your quiet hours", style = CpType.small, color = c.quiet)
                    }
                    Stepper(state.threadsPerDay, onMinus = { vm.setThreadsOptions(perDay = state.threadsPerDay - 1) }, onPlus = { vm.setThreadsOptions(perDay = state.threadsPerDay + 1) })
                }
                ThreadsSwitch("One post per reading session", "Highlights from one sitting go up together, a card each", state.threadsPerSession) { vm.setThreadsOptions(perSession = it) }
                Text("Turn posting on for a book from its page (Post to Threads). Only highlights made after that go up.", style = CpType.small, color = c.faint, modifier = Modifier.padding(top = 4.dp))

                VSpace(6)
                RowDivider()
                // How the cards look, folded away like the other finer choices (4 Dec).
                MoreOptions("On the card", summary = listOfNotNull(if (state.threadsAnyLook) "Any look" else "Book card", "your note".takeIf { state.threadsWithNote }, "notes alone".takeIf { state.threadsNotes }).joinToString(", ")) {
                    Segmented(listOf(false, true), state.threadsAnyLook, { if (it) "Any look" else "Book card" }, { vm.setThreadsOptions(anyLook = it) })
                    Text(
                        if (state.threadsAnyLook) "The Book card and the other looks, mixed at random." else "The book's cover with your passage, in one of 15 layouts.",
                        style = CpType.small, color = c.quiet, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                    )
                    ThreadsSwitch("Show my note", "With its passage, on the card or as the post's words", state.threadsWithNote) { vm.setThreadsOptions(withNote = it) }
                    ThreadsSwitch("Post notes without a passage", "A note on a bookmark goes up as a handwritten card", state.threadsNotes) { vm.setThreadsOptions(notes = it) }
                    // Your edition only: a line under each post pointing people to Readync's public repo.
                    if (io.github.prithirajn.readync.Edition.full) {
                        ThreadsSwitch("Add \u201CBuilt with Readync\u201D", "A line with the link to Readync on GitHub under each post, worded a few ways", ThreadsAuto.credit(state)) { vm.setThreadsCredit(it) }
                    }
                    VSpace(6)
                }
                RowDivider()
                // The finer choices, folded away until wanted.
                MoreOptions("Topic tag", summary = when (state.threadsTopic) { "genre" -> "By the book's genre"; "" -> "None"; else -> state.threadsTopic }) {
                    Text("Threads shows one topic with each post, so people following it find yours.", style = CpType.small, color = c.quiet)
                    VSpace(8)
                    var customTopic by remember { mutableStateOf(state.threadsTopic.takeIf { it != "genre" && it != "Books" && it != "BookThreads" }.orEmpty()) }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, value) in listOf("By genre" to "genre", "Books" to "Books", "BookThreads" to "BookThreads", "None" to "")) {
                            PillButton(label, { vm.setThreadsOptions(topic = value) }, outlined = state.threadsTopic != value)
                        }
                    }
                    VSpace(10)
                    CpTextField(customTopic, { customTopic = it.take(50) }, "Or your own", placeholder = "e.g. Dungeon Crawler Carl",
                        trailing = { if (customTopic.isNotBlank()) PillButton("Use", { vm.setThreadsOptions(topic = customTopic.trim()) }, outlined = state.threadsTopic != customTopic.trim()) })
                    VSpace(6)
                    Text(if (state.threadsTopic == "genre") "LitRPG, Fantasy, Science Fiction, Horror or Web Novels from what the book is; Books otherwise." else if (state.threadsTopic.isEmpty()) "No topic." else "Every post: ${state.threadsTopic}.", style = CpType.small, color = c.faint)
                    VSpace(6)
                }
                RowDivider()
                val aiOn = remember { vm.aiReady() }
                MoreOptions("On-device AI", summary = if (!aiOn) "Add a model to use it" else listOfNotNull("spoilers hidden".takeIf { state.threadsAi }, "opening lines".takeIf { state.threadsAiCaptions }).joinToString(", ").ifEmpty { "Off" }.replaceFirstChar { it.uppercase() }) {
                    if (!aiOn) Text("Add a model under Settings \u203A On-device AI. It runs on your phone; nothing is sent anywhere.", style = CpType.small, color = c.quiet, modifier = Modifier.padding(bottom = 8.dp))
                    else {
                        ThreadsSwitch("Hide spoilers, pick topics", "Spoilers go behind tap-to-reveal; other genres get a fitting topic", state.threadsAi) { vm.setThreadsOptions(ai = it) }
                        ThreadsSwitch("Write an opening line", "A short line in your voice when a highlight has no note", state.threadsAiCaptions) { vm.setThreadsOptions(aiCaptions = it) }
                    }
                }
                RowDivider()

                msg?.let { VSpace(8); Quiet(it, color = c.faint) }
                VSpace(14)
                BigButton(if (busy) "Posting\u2026" else "Post my newest now", { if (!busy) { busy = true; msg = null; vm.postNewestToThreads { m -> busy = false; msg = m } } }, busy = busy)
                VSpace(8)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigButton("New token", { showHow = true }, Modifier.weight(1f), filled = false)
                    BigButton("Disconnect", { vm.disconnectThreads() }, Modifier.weight(1f), filled = false, danger = true)
                }
                VSpace(10)
                Text("Pictures go up briefly on a public file host (Litterbox, Uguu, tmpfiles.org, qu.ax or x0.at) for Threads to copy.", style = CpType.small, color = c.faint)
            } else msg?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
        }
    }
}


/** The way into the Add sheet: one dashed row, instead of every unlinked service listed. */
@Composable
internal fun AddServiceRow(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (LocalHiGrid.current) { HiAddCell(text, modifier.fillMaxWidth().fillMaxHeight(), onClick); return }
    val c = Cp.colors
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val turn by androidx.compose.animation.core.animateFloatAsState(if (pressed) 90f else 0f, Motion.bouncy(), label = "plusTurn")
    val edge by animateColorAsState(if (pressed) c.accent else c.track, Motion.fast(), label = "addEdge")
    val hiLook = io.github.prithirajn.readync.ui.theme.Look.hi
    Row(
        modifier.fillMaxWidth()
            .clip(CpShapes.card)
            // An empty slot waiting for a service: a dashed outline (Highlighter: a faint card).
            .then(if (hiLook) Modifier.background(c.surface.copy(alpha = 0.5f)) else Modifier.drawBehind {
                drawShape(CpShapes.card, edge, stroke = 1.5.dp.toPx(), dash = floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
            })
            .pressRow(source, text, onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(if (hiLook) c.accent.copy(alpha = 0.22f) else c.accent), contentAlignment = Alignment.Center) {
            LucideIcon(R.drawable.lucide_plus, Modifier.size(16.dp).graphicsLayer { rotationZ = turn }, if (hiLook) c.accent else c.onAccent)
        }
        HSpace(12)
        Text(text, style = CpType.bodyStrong, color = c.text)
    }
}

/** One place highlights can go as text: its badge, how it's doing, and a light when it's on. */
@Composable
internal fun ExportRow(state: Snapshot, key: String, name: String, on: Boolean, summary: String, onClick: () -> Unit) {
    val c = Cp.colors
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val err = state.exportErrors[key]
    Row(
        Modifier.fillMaxWidth().pressRow(source, name, onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.graphicsLayer { alpha = if (on) 1f else 0.8f }) { ServiceTile(name) }
        HSpace(12)
        Column(Modifier.weight(1f)) {
            Text(name, style = CpType.bodyStrong, color = c.text)
            Text(
                err?.let { "Needs a look · $it" } ?: if (on) summary + (state.exportOkAt[key]?.let { " · ${ago(it * 1000)}" } ?: "") else summary,
                style = CpType.small, color = if (err != null) c.errorText else c.quiet, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        if (on) { Led(err == null, color = if (err != null) c.error else Color(0xFF4ADE80), size = 7.dp); HSpace(10) }
        else { Chip("Set up"); HSpace(6) }
        LucideIcon(R.drawable.lucide_chevron_right, Modifier.size(16.dp), c.faint)
    }
}

/** A heading inside the Threads settings: a small label with a rule. */
@Composable
internal fun ThreadsSection(title: String) {
    val c = Cp.colors
    VSpace(22)
    Row(verticalAlignment = Alignment.CenterVertically) {
        DeviceLabel(title, color = c.quiet)
        Box(Modifier.padding(start = 10.dp).weight(1f).height(1.dp).background(c.divider))
    }
    VSpace(10)
}

/** One switch: a title, one short line under it, the switch beside it; the whole row flips it. */
@Composable
internal fun ThreadsSwitch(title: String, line: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = Cp.colors
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().clip(CpShapes.control).pressRow(source, title, { onChange(!checked) }).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) {
            Text(title, style = CpType.body, color = c.text)
            line?.let { Text(it, style = CpType.small, color = c.quiet) }
        }
        CpToggle(checked, onChange, title)
    }
}

/** − n + : two small keys with the number rolling between them. */
@Composable
internal fun Stepper(value: Int, onMinus: () -> Unit, onPlus: () -> Unit) {
    val c = Cp.colors
    Row(
        Modifier.clip(CpShapes.pill).background(c.field).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Key(onMinus, Modifier.size(34.dp, 36.dp), shape = CircleShape, ledge = 2.dp, label = "Fewer") { Text("\u2212", style = CpType.bodyStrong, color = c.text) }
        Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) {
            RollingNumber(value, CpType.screenSmall.copy(fontSize = 20.sp, lineHeight = 22.sp), c.accentText, countUp = false)
        }
        Key(onPlus, Modifier.size(34.dp, 36.dp), shape = CircleShape, ledge = 2.dp, label = "More") { Text("+", style = CpType.bodyStrong, color = c.text) }
    }
}

/**
 * Check highlights before sending: off for most, who let them go out by themselves. On, new
 * highlights wait to be marked fine, a spoiler or not to send, and what a spoiler does on the
 * trackers with no spoiler setting is chosen here.
 */
@Composable
internal fun CheckHighlightsCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    var checking by remember { mutableStateOf(false) }
    val waiting = remember(state.checkHighlights, state.clipChecked, state.sentClippings, state.cpClips, state.paperClips, state.kindleClips, state.koClips) {
        io.github.prithirajn.readync.sync.SpoilerCheck.waiting(state).size
    }
    CpCard {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).animateContentSize()) {
            ThreadsSwitch(
                "Check highlights before sending",
                if (state.checkHighlights) "New highlights wait until you mark them fine, a spoiler or not to send." else "Off: highlights go out by themselves.",
                state.checkHighlights,
            ) { vm.setCheckHighlights(it) }
            if (state.checkHighlights) {
                VSpace(6)
                Text("Spoilers on Goodreads and Micro.blog", style = CpType.label, color = c.text)
                Quiet("They post publicly and have no spoiler setting. Fable and Pagebound hide a spoiler behind their own tap; private journals take it as it is.", color = c.faint)
                VSpace(8)
                Segmented(listOf("hold", "warn"), state.spoilerPublic, { if (it == "hold") "Hold back" else "Send with a warning" }, { vm.setSpoilerPublic(it) }, Modifier.fillMaxWidth())
                VSpace(12)
                if (waiting > 0) BigButton("Check $waiting highlight${if (waiting == 1) "" else "s"}", { checking = true }, look = KeyKind.INK)
                else Quiet("Nothing waiting. New highlights show up here, on the book's Highlights tab and at the top of your library.", color = c.faint)
                VSpace(10)
            }
        }
    }
    if (checking) HighlightCheckSheet(vm, state) { checking = false }
}
