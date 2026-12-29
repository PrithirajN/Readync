package io.github.prithirajn.readync

import io.github.prithirajn.readync.sync.pollMihonSend
import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import io.github.prithirajn.readync.sync.ShareLinks
import io.github.prithirajn.readync.ui.AppAction
import io.github.prithirajn.readync.ui.AppActions
import io.github.prithirajn.readync.ui.AppRoot
import io.github.prithirajn.readync.ui.theme.TrackerSyncTheme

class MainActivity : ComponentActivity() {
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        val activityStart = android.os.SystemClock.elapsedRealtime()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // For: a tracker needing you to sign in again, a failed sync, a book you finished.
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (savedInstanceState == null) handle(intent)
        // The on-device model loaded ahead (only with the app open, on phones with the memory for it),
        // once the app is up: loading gigabytes while it starts made the start slower.
        if (savedInstanceState == null) window.decorView.postDelayed({ io.github.prithirajn.readync.ai.LocalModel.warm(applicationContext) }, 6_000)
        // Debug builds: log how smoothly frames draw (tag FrameWatch).
        FrameWatch.start(this)
        setContent {
            TrackerSyncTheme {
                io.github.prithirajn.readync.ui.ProvideAppInsets {
                    AppRoot()
                    io.github.prithirajn.readync.ui.SiteCheck()
                }
            }
        }
        Startup.note("activity", android.os.SystemClock.elapsedRealtime() - activityStart)
        // The first frame on screen, for how long the start took.
        window.decorView.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
            var done = false
            override fun onDraw() {
                if (done) return
                done = true
                Startup.firstFrameDrawn()
                window.decorView.post { runCatching { window.decorView.viewTreeObserver.removeOnDrawListener(this) } }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        waitingForAnswer = false
        io.github.prithirajn.readync.ui.InBrowserPage.restore(this)
        io.github.prithirajn.readync.ai.LocalModel.onScreen = true
        // The recent-apps card wears the same icon colour as the app (not the one it was opened from).
        io.github.prithirajn.readync.ui.IconSwitcher.applyToTask(this)
        // Mihon on another device: what it sent is looked for as soon as you open the app.
        val app = application as ReadyncApp
        Thread({
            runCatching {
                val p = app.store.snapshot.mangaLinks.sendPair ?: return@runCatching
                if (System.currentTimeMillis() / 1000 - p.checkedAt < 45) return@runCatching
                val engine = io.github.prithirajn.readync.sync.SyncEngine(app.store)
                if (engine.pollMihonSend()) io.github.prithirajn.readync.sync.SyncWorker.runNow(app)
            }
        }, "mihon-send-open").start()
    }

    /** Set when you leave the app yourself (Home, Recents), not when it opens something on top of itself. */
    private var leftApp = false

    /**
     * Set while something the app opened for an answer is on top (Google sign-in, a file picker…).
     * Android calls onUserLeaveHint for those too, and switching the launcher entry then closed the
     * task with Google's consent screen in it ("Cancelled by user", vivo, 26 Dec).
     */
    private var waitingForAnswer = false

    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        waitingForAnswer = true
        @Suppress("DEPRECATION") super.startActivityForResult(intent, requestCode, options)
    }

    @Deprecated("Deprecated in Java")
    override fun startIntentSenderForResult(intent: android.content.IntentSender, requestCode: Int, fillInIntent: Intent?, flagsMask: Int, flagsValues: Int, extraFlags: Int, options: Bundle?) {
        waitingForAnswer = true
        @Suppress("DEPRECATION") super.startIntentSenderForResult(intent, requestCode, fillInIntent, flagsMask, flagsValues, extraFlags, options)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!waitingForAnswer) leftApp = true
    }

    override fun onStop() {
        super.onStop()
        io.github.prithirajn.readync.ai.LocalModel.onScreen = false
        // The icon's colour changes only once you've really left the app: Home, Recents or Back out of it
        // (onUserLeaveHint, finishing). Not when a picker or another app opens on top of it for a moment:
        // turning off the launcher entry that opened the task can close it, picker and all (vivo, 24 Dec).
        // Nor while the Play Books scan has Play Books on top: switching the icon closed Readync (26 Dec).
        val scanning = io.github.prithirajn.readync.sync.PlayBooksWatcher.scanning.value || io.github.prithirajn.readync.sync.PlayBooksWatcher.sending.value
        if (!isChangingConfigurations && !scanning && (leftApp || isFinishing)) io.github.prithirajn.readync.ui.IconSwitcher.apply(this)
        leftApp = false
        // Leaving the app: the last changes written out (off the screen's thread).
        val app = application as ReadyncApp
        Thread({ runCatching { app.store.flush() } }, "store-flush").start()
    }

    override fun onDestroy() {
        // Backed out of the app: the sample library goes with it. The process often lives on, and it would
        // have been there next time in place of your own books, with nothing syncing meanwhile (27 Dec).
        if (isFinishing) (application as ReadyncApp).store.let { if (it.demo != null) it.endDemo() }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** The pictures or videos shared in [intent]. */
    @Suppress("DEPRECATION")
    private fun media(intent: Intent): List<android.net.Uri>? {
        val list = if (intent.action == Intent.ACTION_SEND_MULTIPLE) intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM)
            else listOfNotNull(intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
        return list?.takeIf { it.isNotEmpty() }?.take(20)
    }

    /** Said straight away, over whatever is on screen, so a share is never silent. */
    private fun said(text: String) {
        runCatching { android.widget.Toast.makeText(this, text.replace("  ", " "), android.widget.Toast.LENGTH_LONG).show() }
    }

    /** Shortcuts, notifications and shared links all arrive here. */
    private fun handle(intent: Intent?) {
        // A Google sign-in coming back from the browser (Fable, Pagebound).
        if (intent?.action == Intent.ACTION_VIEW && io.github.prithirajn.readync.trackers.GoogleWebSignIn.isLink(intent.data)) {
            io.github.prithirajn.readync.trackers.GoogleWebSignIn.arrived(this, intent.data)?.let {
                AppActions.pending.value = AppAction.GoogleSignedIn(it.trackerId, it.result.refreshToken, it.result.email)
            }
            return
        }
        val action = when (intent?.action) {
            ACTION_RATE -> intent.getStringExtra(EXTRA_DOCUMENT)?.let { AppAction.Rate(it) }
            ACTION_OPEN_BOOK -> intent.getStringExtra(EXTRA_DOCUMENT)?.let { AppAction.OpenBook(it) }
            ACTION_OPEN_JOURNAL -> intent.getStringExtra(EXTRA_DOCUMENT)?.let { AppAction.OpenJournal(it) }
            ACTION_SERVICES -> AppAction.Services
            ACTION_ADD_BOOK -> AppAction.AddBook
            ACTION_CHECK_BOOK -> AppAction.CheckBook
            ACTION_SNAP -> AppAction.Snap
            ACTION_SYNC -> AppAction.Sync
            ACTION_RELEASES -> AppAction.Releases
            ACTION_RECAP -> AppAction.Recap
            ACTION_POSTS -> AppAction.Posts
            // A price notice: Deals, with its book (or Alerts) open.
            ACTION_DEALS -> { intent.getStringExtra(EXTRA_DOCUMENT)?.let { io.github.prithirajn.readync.ui.DealsGo.open.value = it }; AppAction.Deals }
            ACTION_X_POST -> { said(io.github.prithirajn.readync.sync.XQueue.open(this)); null }
            ACTION_SFF -> AppAction.Sff(intent.getStringExtra(EXTRA_STORY))
            // Screenshots or a screen recording of a book post: its books found on Catalogs › Posts.
            Intent.ACTION_SEND_MULTIPLE -> media(intent)?.let { io.github.prithirajn.readync.ui.PostShare.media.value = it; said("Looking for books in those pictures…"); AppAction.Posts }
            Intent.ACTION_SEND -> if (intent.type?.let { it.startsWith("image/") || it.startsWith("video/") } == true)
                media(intent)?.let { io.github.prithirajn.readync.ui.PostShare.media.value = it; AppAction.Posts }
            // The shared words (some apps send them only as a CharSequence, or only in the clip data).
            else (intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?: runCatching { intent.clipData?.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull())?.let { text ->
                // A TikTok, Instagram or YouTube post: its books found on Catalogs › Posts.
                val post = io.github.prithirajn.readync.source.PostBooks.linkIn(text)
                    ?.takeIf { io.github.prithirajn.readync.source.PostBooks.platformOf(it) != null }
                // A bookshop's page (Amazon.in, Flipkart, Bookswagon…): its price tracked, in the background.
                val shop = io.github.prithirajn.readync.source.PostBooks.linkIn(text)
                    ?.takeIf { io.github.prithirajn.readync.source.BookPrices.trackable(it) != null }
                // A story's page on AO3, Royal Road, Scribble Hub, Wattpad…: added as a book.
                val story = io.github.prithirajn.readync.source.PostBooks.linkIn(text)
                    ?.takeIf { io.github.prithirajn.readync.source.WebNovels.canonical(it) != null }
                when {
                    story != null -> { said("Adding that story…"); AppAction.AddStory(story) }
                    post != null -> {
                        io.github.prithirajn.readync.sync.ShareJobs.findPost(this, post)
                        said("Looking for books in that ${io.github.prithirajn.readync.source.PostBooks.platformOf(post) ?: ""} post… you'll get a notification")
                        io.github.prithirajn.readync.ui.PostShare.pending.value = post
                        AppAction.Posts
                    }
                    shop != null -> {
                        io.github.prithirajn.readync.sync.ShareJobs.trackPrice(this, shop)
                        said("Tracking that book's price… you'll get a notification")
                        AppAction.Deals
                    }
                    else -> ShareLinks.query(text)?.let { AppAction.AddFromShare(it) } ?: AppAction.AddBook
                }
            }
            else -> null
        }
        if (action != null) AppActions.pending.value = action
    }

    companion object {
        const val ACTION_RATE = "io.github.prithirajn.trackersync.RATE"
        const val ACTION_OPEN_BOOK = "io.github.prithirajn.trackersync.OPEN_BOOK"
        const val ACTION_OPEN_JOURNAL = "io.github.prithirajn.trackersync.OPEN_JOURNAL"
        const val ACTION_SERVICES = "io.github.prithirajn.trackersync.SERVICES"
        const val ACTION_ADD_BOOK = "io.github.prithirajn.trackersync.ADD_BOOK"
        const val ACTION_CHECK_BOOK = "io.github.prithirajn.trackersync.CHECK_BOOK"
        const val ACTION_SNAP = "io.github.prithirajn.trackersync.SNAP_PAGE"
        const val ACTION_SYNC = "io.github.prithirajn.trackersync.SYNC"
        const val ACTION_RELEASES = "io.github.prithirajn.trackersync.RELEASES"
        /** The Sunday recap notification: Stats with the week's recap open. */
        const val ACTION_RECAP = "io.github.prithirajn.trackersync.RECAP"
        const val ACTION_POSTS = "io.github.prithirajn.trackersync.POSTS"
        const val ACTION_DEALS = "io.github.prithirajn.trackersync.DEALS"
        /** The daily "Ready to post on X" notification: X opens with the oldest waiting post. */
        const val ACTION_X_POST = "io.github.prithirajn.trackersync.X_POST"
        const val EXTRA_DOCUMENT = "document"
        const val ACTION_SFF = "io.github.prithirajn.trackersync.SFF"
        const val EXTRA_STORY = "story"
    }
}
