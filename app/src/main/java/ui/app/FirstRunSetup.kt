package io.github.prithirajn.readync.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.launch

// The rest of the first run (30 Dec): the Nearly there page after the two questions, asking about
// notifications once there's something to tell, and help while nothing has synced yet.

/** One thing to connect: a tracker you use, or a place you read. */
internal class SetupStep(val id: String, val title: String, val line: String, val button: String, val done: Boolean, val logo: String?, val icon: Int, val go: AppAction)

/** What your answers need, trackers first; ticked as each is connected. */
internal fun setupSteps(s: Snapshot): List<SetupStep> {
    val trackers = FirstRun.picked(s).map { id ->
        val name = FirstRun.trackerName(id)
        SetupStep(id, "Sign in to $name", "Your progress and ratings go here", "Sign in", FirstRun.trackerOn(s, id), name, 0, FirstRun.goToTracker(id))
    }
    val byId = FirstRun.readers.associateBy { it.id }
    val places = FirstRun.reads(s).mapNotNull { byId[it] }.map { r ->
        SetupStep(
            r.id,
            if (r.id == "paper") "Add the book you're reading" else "Connect ${r.short}",
            when (r.id) {
                "crosspoint" -> "Sign in with your CrossPoint Sync account"
                "koreader" -> "Nothing to install on the reader"
                "paper" -> "A photo of its cover or barcode"
                "mihon" -> "From its backups, on this phone or another"
                "kobo" -> "Your Kobo account, or the reader by cable"
                "other", "app", "audio" -> "Pick it from the list"
                else -> "Your place and your highlights come from here"
            },
            if (r.id == "paper") "Add" else "Connect", FirstRun.readerOn(s, r.id), r.logo, r.icon, FirstRun.goTo(r.id),
        )
    }
    val shares = FirstRun.shares(s).mapNotNull { id -> FirstRun.sharePlaces.firstOrNull { it.first == id } }.map { (id, name) ->
        SetupStep("share:$id", "Connect $name", "Where your highlights go", "Connect", FirstRun.shareOn(s, id), name, 0, FirstRun.goToShare(id))
    }
    return trackers + places + shares
}

/**
 * After the questions: only what the answers need, one row each. Each opens its own sheet over this
 * page and comes back to it with a tick. Leaving opens the Library, where the same list waits on the
 * Getting started card.
 */
@Composable
internal fun NearlyThere(state: Snapshot, onKoWhere: (String) -> Unit, onLeave: () -> Unit) {
    val c = Cp.colors
    val steps = setupSteps(state)
    val left = steps.count { !it.done }
    var askKo by remember { mutableStateOf(false) }
    BackHandler { onLeave() }
    Column(Modifier.fillMaxSize().background(c.page).statusBarsPadding().navigationBarsPadding()) {
        FirstRunBar("${steps.size - left} of ${steps.size}")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(8.dp))
            MarkedHeadline(if (left == 0) "All *set.*" else "Nearly *there.*", c.inks[2].ink, 34, Modifier.padding(horizontal = 4.dp))
            Spacer(Modifier.height(8.dp))
            Text(
                if (left == 0) "Everything you picked is connected." else "Connect what you picked. You can do some now and the rest later.",
                style = CpType.body, color = c.textMid, modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(18.dp))
            steps.forEachIndexed { i, st ->
                SetupRow(st, c.inks[i % c.inks.size].ink) {
                    if (st.id == "koreader") askKo = true else AppActions.pending.value = st.go
                }
                Spacer(Modifier.height(10.dp))
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            BigButton(if (left == 0) "Open my library" else "I'll do this later", onLeave, Modifier.fillMaxWidth(), filled = left == 0)
        }
    }
    // KOReader is set up differently on this phone and on a reader: asked here, so its page can show the one way that fits.
    if (askKo) PlainSheet("Where do you use KOReader?", { askKo = false }) {
        fun go(where: String) { askKo = false; onKoWhere(where); AppActions.pending.value = AppAction.ServicePage("kohl") }
        Spacer(Modifier.height(12.dp))
        BigButton("On this phone", { go("here") }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        BigButton("On an e-reader", { go("reader") }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SetupRow(st: SetupStep, ink: Color, onGo: () -> Unit) {
    val c = Cp.colors
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(c.surface).border(1.5.dp, if (st.done) ink else c.divider, shape)
            .then(if (st.done) Modifier else Modifier.bouncyClickable(shape, pressedScale = 0.98f, onClickLabel = st.title, onClick = onGo)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceMark(st.logo, st.icon, ink)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(st.title, style = CpType.bodyStrong, color = c.text, modifier = if (st.done) Modifier.hiMarker(ink.copy(alpha = if (c.isDark) 0.45f else 0.55f), key = st.done) else Modifier)
            Text(if (st.done) "Done" else st.line, style = CpType.small, color = c.textMid)
        }
        Spacer(Modifier.width(10.dp))
        if (st.done) Box(Modifier.size(26.dp).clip(CircleShape).background(ink), contentAlignment = Alignment.Center) { Text("\u2713", style = CpType.bodyStrong, color = c.onAccent) }
        else PillButton(st.button, onGo, outlined = false)
    }
}

/**
 * Notifications, asked once and only when there's something to tell: after the first tracker is
 * connected, not when the app first opens. Kept on the phone, not in the library, so a backup
 * brought to a new phone still asks there.
 */
@Composable
internal fun NotificationsAsk(state: Snapshot) {
    if (Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("welcome", Context.MODE_PRIVATE) }
    val on = FirstRun.anyTracker(state)
    var show by remember { mutableStateOf(false) }
    // Trackers connected before this version: it asked as the app opened, so there's nothing to ask again.
    remember { if (on && !prefs.contains("notify.asked")) prefs.edit().putBoolean("notify.asked", true).apply(); true }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(on) {
        if (!on || prefs.getBoolean("notify.asked", false)) return@LaunchedEffect
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return@LaunchedEffect
        // Once the sign-in's own sheet has gone.
        kotlinx.coroutines.delay(1200)
        show = true
    }
    fun done() { show = false; prefs.edit().putBoolean("notify.asked", true).apply() }
    if (show) PlainSheet("Want to know when a book is marked finished?", { done() }) {
        Spacer(Modifier.height(8.dp))
        Quiet("Readync can also tell you when a tracker needs you to sign in again. Nothing else unless you turn it on.")
        Spacer(Modifier.height(16.dp))
        BigButton("Yes, tell me", { done(); ask.launch(Manifest.permission.POST_NOTIFICATIONS) }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        BigButton("Not now", { done() }, Modifier.fillMaxWidth(), filled = false)
        Spacer(Modifier.height(8.dp))
    }
}

/** Where to write when something doesn't work. */
internal object Help {
    const val MAIL = "readync@proton.me"
    const val ISSUES = "https://github.com/PrithirajN/Readync/issues/new"
    private const val FILE = "readync-diagnostics.txt"

    /** The diagnostics file (how syncing stands and the log; never passwords or keys). */
    suspend fun file(context: Context): java.io.File = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val text = runCatching {
            val app = context.applicationContext as io.github.prithirajn.readync.ReadyncApp
            // Held as a background job if you leave while it gathers (25 Dec: closed for its CPU at 07:33).
            io.github.prithirajn.readync.sync.AppBusy.track(app, "Gathering diagnostics") { io.github.prithirajn.readync.sync.Diagnostics.build(context, app.store) }
        }.getOrElse { "Couldn't gather diagnostics: ${it.message}" }
        java.io.File(java.io.File(context.cacheDir, "shares").apply { mkdirs() }, FILE).apply { writeText(text) }
    }

    fun uri(context: Context, f: java.io.File): Uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".pages", f)

    /** A mail to Readync with the file attached, in your mail app; you send it. False when there's no mail app. */
    fun mail(context: Context, f: java.io.File): Boolean {
        val u = uri(context, f)
        // Mail apps only: the ones that take a mailto link (a plain share would offer everything).
        val apps = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")), 0).map { it.activityInfo.packageName }.distinct()
        val sends = apps.map { app ->
            Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(app)
                .putExtra(Intent.EXTRA_EMAIL, arrayOf(MAIL)).putExtra(Intent.EXTRA_SUBJECT, "Readync: my books aren't syncing")
                .putExtra(Intent.EXTRA_TEXT, "What happens:\n\n").putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.filter { it.resolveActivity(context.packageManager) != null }
        val go = when (sends.size) {
            0 -> return false
            1 -> sends[0]
            else -> Intent.createChooser(sends[0], "Send with").putExtra(Intent.EXTRA_INITIAL_INTENTS, sends.drop(1).toTypedArray())
        }
        return runCatching { context.startActivity(go) }.isSuccess
    }

    /** A copy in Downloads, to attach to an issue (a web page can't be handed a file). False where it couldn't be saved. */
    suspend fun toDownloads(context: Context, f: java.io.File): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 29) return@withContext false
        runCatching {
            val r = context.contentResolver
            val row = r.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, FILE); put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/plain")
            })!!
            r.openOutputStream(row)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        }.isSuccess
    }
}

/** Set up a while ago and no book has got through: asked now and then whether something's wrong, with ways to say so. */
@Composable
internal fun NothingSyncedCard(vm: AppViewModel, state: Snapshot, turn: Int) {
    val c = Cp.colors
    val context = LocalContext.current
    val scope = rememberSafeScope()
    var busy by remember { mutableStateOf(false) }
    val count = FirstRun.helpCount(state, turn)
    LaunchedEffect(turn) { vm.setExtra(FirstRun.HELP_SHOWN, "$turn,$count") }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("None of your books has synced yet", style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
                Text("\u2715", style = CpType.body, color = c.faint, modifier = Modifier.clip(CircleShape).bouncyClickable(CircleShape, onClickLabel = "Not now") { vm.setExtra(FirstRun.HELP_SEEN, turn.toString()) }.padding(6.dp))
            }
            Quiet("Facing an issue? Tell us what happens and send the log file along. An issue on GitHub is public, and the log names your books; a mail is private.")
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(if (busy) "Getting the log\u2026" else "Email us", {
                    if (!busy) { busy = true; scope.launch {
                        val f = Help.file(context); busy = false
                        if (!Help.mail(context, f)) vm.notify("No mail app here", "Write to ${Help.MAIL}, with the file from Sync \u203A Share diagnostics.")
                    } }
                }, outlined = false)
                PillButton("Open a GitHub issue", {
                    if (!busy) { busy = true; scope.launch {
                        val saved = Help.toDownloads(context, Help.file(context)); busy = false
                        if (saved) android.widget.Toast.makeText(context, "The log is in Downloads: readync-diagnostics. Attach it to the issue.", android.widget.Toast.LENGTH_LONG).show()
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Help.ISSUES + "?title=" + Uri.encode("My books aren't syncing")))) }
                    } }
                })
            }
            // Asked ten times is enough: from then on it can be stopped for good.
            if (count >= FirstRun.HELP_STOPPABLE) Text("Don't show again", style = CpType.small, color = c.textMid, modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(8.dp)).bouncyClickable(RoundedCornerShape(8.dp)) { vm.setExtra(FirstRun.HELP_OFF, "1") }.padding(vertical = 6.dp))
        }
    }
}
