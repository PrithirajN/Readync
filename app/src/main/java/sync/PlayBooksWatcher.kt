package io.github.prithirajn.readync.sync

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import io.github.prithirajn.readync.trackers.PlayBooksSeen
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The Play Books screen reader: an accessibility service Android only lets see the Play Books app
 * (packageNames in res/xml/playbooks_watcher.xml). While Play Books is open it reads the titles and
 * "N% complete" on its Home and Library screens and keeps them (PlayBooksSeen), then asks for a
 * sync. Nothing else on screen is kept, and nothing leaves the phone except through the sync.
 *
 * The one-time scan (asked for in Readync) opens Play Books' Library, lists In progress and then
 * Finished, then Not started books by scrolling to the end of each, and returns. Filters you had on
 * (only Audiobooks, only Downloaded…) are cleared for it, since they hide books, and put back after.
 */
class PlayBooksWatcher : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var lastRead = 0L
    private var lastSync = 0L
    private val readSoon = Runnable { readScreen() }

    override fun onServiceConnected() {
        instance = this
        on.value = true
        cleanUpMisreads()
    }

    /**
     * Once: the first scans (5.25.2–5.25.5) read Play Books' "Hidden" tab and some samples' authors
     * as books, and added "Hidden" as Want to read: what they saw is forgotten (the next scan reads
     * it again, properly) and that book goes.
     */
    private fun cleanUpMisreads() {
        val prefs = getSharedPreferences("playbooks_seen", MODE_PRIVATE)
        if (prefs.getBoolean("cleaned2", false)) return
        prefs.edit().remove("seen").putBoolean("cleaned1", true).putBoolean("cleaned2", true).apply()
        val store = (applicationContext as? io.github.prithirajn.readync.ReadyncApp)?.store ?: return
        // Also books named after an author in your Library ("A.C. Crispin", read off a row whose title had scrolled away).
        val authors = store.snapshot.books.values.mapNotNull { it.author }.flatMap { it.split(",", " and ") }.map { Matcher.normalizeText(it) }.filter { it.isNotBlank() }.toSet()
        for (b in store.snapshot.books.values.toList()) {
            val t = b.title ?: continue
            if (ManualBooks.isManual(b) && b.status == io.github.prithirajn.readync.data.ReadStatus.TO_READ &&
                (PlayBooksSeen.isJunk(t) || Matcher.normalizeText(t) in authors || t.split(",").first().let { Matcher.normalizeText(it) in authors })) {
                runCatching { ManualBooks.remove(store, b.document) }
            }
        }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        on.value = false
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != PlayBooksSeen.PACKAGE) return
        // Once the screen settles: Play Books sends many events while it draws.
        main.removeCallbacks(readSoon)
        main.postDelayed(readSoon, 700)
    }

    /** Reads what Play Books shows now; returns the titles on screen. */
    private fun readScreen(): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        if (root.packageName?.toString() != PlayBooksSeen.PACKAGE) return emptyList()
        lastRead = System.currentTimeMillis()
        val texts = ArrayList<PlayBooksSeen.Bit>()
        val r = android.graphics.Rect()
        var library = false
        var filter: String? = null
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40) return
            val id = n.viewIdResourceName.orEmpty()
            if (id.endsWith("/library_root")) library = true
            val desc = n.contentDescription?.toString().orEmpty()
            // "Finished, Progress filter": which books the list is showing.
            if (desc.endsWith(", Progress filter")) filter = desc.removeSuffix(", Progress filter").trim()
            // The open book's own text (a WebView in Play Books' reader): never read.
            if (n.className?.toString()?.endsWith("WebView") == true) return
            val text = n.text?.toString()?.trim().orEmpty()
            n.getBoundsInScreen(r)
            if (text.isNotEmpty()) texts += PlayBooksSeen.Bit(text, false, r.left, r.top, r.bottom)
            else if (desc.contains("download", ignoreCase = true) && n.childCount == 0) texts += PlayBooksSeen.Bit(desc, true, r.left, r.top, r.bottom)
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        val rows = PlayBooksSeen.parse(texts, library)
        if (scanning.value) rows.filter { it.sample }.forEach { scanSamples += it.title }
        val changed = PlayBooksSeen.keep(applicationContext, rows, filter)
        scanTitles.addAll(rows.map { it.title })
        if (changed > 0 && !scanning.value) askSync()
        return rows.map { it.title }
    }

    private fun askSync() {
        val now = System.currentTimeMillis()
        if (now - lastSync < 60_000) { main.postDelayed({ askSync() }, 60_000 - (now - lastSync)); return }
        lastSync = now
        // Books it saw come in through Google Books' library read: on, once the reader is in use.
        runCatching {
            val app = applicationContext as? io.github.prithirajn.readync.ReadyncApp
            app?.store?.updateService(io.github.prithirajn.readync.trackers.GoogleBooksTracker.id) { if (it.linked) it.copy(importReading = true) else it }
        }
        SyncWorker.runNow(applicationContext)
    }

    // ---- the one-time scan ----

    private val scanTitles = LinkedHashSet<String>()
    private val scanSamples = LinkedHashSet<String>()

    private fun node(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val queue = ArrayDeque<AccessibilityNodeInfo>(); queue += root
        var seen = 0
        while (queue.isNotEmpty() && seen < 3000) {
            val n = queue.removeFirst(); seen++
            if (match(n)) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue += it }
        }
        return null
    }

    private fun click(n: AccessibilityNodeInfo?): Boolean {
        var x = n
        while (x != null && !x.isClickable) x = x.parent
        return x?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    /**
     * The book list itself: the innermost tall scrollable (Play Books nests the list inside a
     * scrolling page and a pager; scrolling the outer ones doesn't move the list), not the filter row.
     */
    private fun scrollable(): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        val r = android.graphics.Rect()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40) return
            if (n.isScrollable && n.contentDescription?.toString() != "Library filters") {
                n.getBoundsInScreen(r)
                if (r.height() > 800 && r.width() > 300) best = n
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(rootInActiveWindow, 0)
        return best
    }

    private fun step(delay: Long, what: () -> Unit) = main.postDelayed({ runCatching(what).onFailure { finishScan("The scan stopped: ${it.message}") } }, delay)

    private fun startScan() {
        scanning.value = true
        scanTitles.clear(); scanSamples.clear(); scanReport.value = emptyList()
        scanStatus.value = "Opening Play Books…"
        val launch = packageManager.getLaunchIntentForPackage(PlayBooksSeen.PACKAGE)
        if (launch == null) { finishScan("Play Books isn't installed on this phone"); return }
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        step(2500) {
            val already = node { it.viewIdResourceName.orEmpty().endsWith("/library_root") } != null
            if (!already && !click(node { it.viewIdResourceName.orEmpty().endsWith("/bottom_library") || it.contentDescription?.toString() == "Library" })) {
                finishScan("Couldn't find Play Books' Library tab"); return@step
            }
            step(2000) {
                // Its Books tab (it can be on Shelves or Series).
                click(node { it.text?.toString() == "Books" })
                step(1200) { clearFilters {
                    useFilter("In progress") { scrollAll(0) { useFilter("Finished") { scrollAll(0) { useFilter("Not started") { scrollAll(0) {
                        scanStatus.value = "Putting Play Books back as it was…"
                        pick("Progress", hadOn["Progress"] ?: "All") { putBack(hadOn.filter { (k, v) -> k != "Progress" && !(k == VIEW && v == LIST) }.toList()) { finishScan(null) } }
                    } } } } } }
                } }
            }
        }
    }

    /** The filters you had on before the scan: the chip's name to what it was set to. */
    private val hadOn = LinkedHashMap<String, String>()

    /**
     * Notes the filters that are on ("Audiobooks, Format filter") along the whole row, then taps Play
     * Books' own Clear all (there only when one is on), and goes to the list view: a grid has no titles to read.
     */
    private fun clearFilters(then: () -> Unit) {
        hadOn.clear()
        scanStatus.value = "Looking at Play Books' filters…"
        toTop(0) { noteFilters(0) { clearAll(0) { putBack(if (hadOn[VIEW].let { it == null || it == LIST }) emptyList() else listOf(VIEW to LIST), then) } } }
    }

    private fun clearAll(round: Int, then: () -> Unit) {
        val all = node { it.text?.toString() == "Clear all" }
        if (all != null) { click(all); step(1800, then); return }
        if (round >= 4) { then(); return }
        node { it.contentDescription?.toString() == "Library filters" }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        step(450) { clearAll(round + 1, then) }
    }

    private fun noteFilters(round: Int, then: () -> Unit) {
        val row = node { it.contentDescription?.toString() == "Library filters" }
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 12) return
            PlayBooksSeen.filterOn(n.contentDescription?.toString().orEmpty())?.takeIf { it.first in CHIPS }?.let { (name, value) -> hadOn[name] = value }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(row, 0)
        // Along to the right, then back to the left: a chip past the edge isn't there to see.
        if (row == null || round >= 6) { then(); return }
        row.performAction(if (round < 3) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        step(450) { noteFilters(round + 1, then) }
    }

    private fun putBack(left: List<Pair<String, String>>, then: () -> Unit) {
        val (name, value) = left.firstOrNull() ?: run { then(); return }
        pick(name, value) { putBack(left.drop(1), then) }
    }

    private fun useFilter(name: String, then: () -> Unit) {
        scanStatus.value = "Reading $name books…"
        pick("Progress", name, then)
    }

    /** Sets one of the Library's filters ([chipName]: Progress, Format…) to [name]. */
    private fun pick(chipName: String, name: String, then: () -> Unit) {
        // Back to the top first, so the filter row is on screen (one scroll at a time: several at once are dropped).
        toTop(0) {
            findChip(chipName, 0) { chip ->
            if (!click(chip)) { finishScan("Couldn't find Play Books' $chipName filter"); return@findChip }
            step(1200) {
                if (!click(node { it.text?.toString() == name })) { finishScan("Couldn't pick $name in Play Books"); return@step }
                step(1800) { readScreen(); then() }
            }
            }
        }
    }

    private fun toTop(round: Int, then: () -> Unit) {
        val filters = node { it.contentDescription?.toString() == "Library filters" }
        if (filters != null || round >= 40) { step(400, then); return }
        val moved = scrollable()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true
        if (!moved && round > 2) { step(400, then); return }
        step(450) { toTop(round + 1, then) }
    }

    /**
     * One of Play Books' filter chips: the filter row scrolls sideways and the chip can sit past the
     * edge (when a Format chip is showing, say), where it isn't on screen to find: the row is
     * scrolled along until it shows, then back the other way.
     */
    private fun findChip(name: String, round: Int, then: (AccessibilityNodeInfo?) -> Unit) {
        val chip = node { val d = it.contentDescription?.toString().orEmpty(); d == name || d.endsWith(", $name filter") }
        if (chip != null || round >= 8) { then(chip); return }
        val row = node { it.contentDescription?.toString() == "Library filters" }
        val dir = if (round < 4) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        row?.performAction(dir)
        step(500) { findChip(name, round + 1, then) }
    }

    private val passTitles = LinkedHashSet<String>()
    private var stuck = 0

    /** Scrolls the list to its end, reading as it goes: stops when it won't move, or twice with nothing new. */
    private fun scrollAll(round: Int, then: () -> Unit) {
        if (round == 0) { passTitles.clear(); stuck = 0 }
        val before = passTitles.size
        passTitles.addAll(readScreen())
        val moved = scrollable()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true
        step(1000) {
            passTitles.addAll(readScreen())
            stuck = if (passTitles.size == before) stuck + 1 else 0
            if (!moved || round > 80 || stuck >= 2) then() else scrollAll(round + 1, then)
        }
    }

    private fun finishScan(problem: String?) {
        val list = PlayBooksSeen.all(applicationContext)
        // Not started ones come in as Want to read; samples stay out. Every book is listed with what happened to it.
        val report = ArrayList<Pair<String, String>>()
        val store = (applicationContext as? io.github.prithirajn.readync.ReadyncApp)?.store
        for (b in list.sortedBy { it.title.lowercase() }) {
            val here = store?.snapshot?.books?.values?.firstOrNull { it.title != null && (Matcher.bookKey(it.title) == Matcher.bookKey(b.title) || Matcher.sameBook(b.title, b.author, it.title, it.author)) }
            report += b.title to when (b.status) {
                "finished" -> if (here != null) "Read (already in Readync)" else "Read"
                "reading" -> (if (b.percent != null) "Reading, ${b.percent}%" else "Reading") + if (here != null) " (already in Readync)" else ""
                else -> if (here != null) "Not started (already in Readync)" else {
                    if (problem == null && store != null) runCatching {
                        val d = ManualBooks.add(store, ManualBooks.Pick(title = b.title, author = b.author, status = io.github.prithirajn.readync.data.ReadStatus.TO_READ, fraction = 0.0))
                        store.update { x -> x.books[d]?.let { bk -> x.copy(books = x.books + (d to bk.copy(status = io.github.prithirajn.readync.data.ReadStatus.TO_READ, startedAt = null))) } ?: x }
                    }
                    "Not started: added as Want to read"
                }
            }
        }
        for (t in scanSamples) if (list.none { Matcher.bookKey(it.title) == Matcher.bookKey(t) }) report += t to "Sample: left out"
        scanReport.value = report
        scanStatus.value = problem
            ?: "Found ${list.size} book${if (list.size == 1) "" else "s"}: ${list.count { it.status == "reading" }} reading, ${list.count { it.status == "finished" }} finished, ${list.count { it.status == "new" }} not started."
        scanning.value = false
        scanDone.value = problem == null
        askSync()
        // Back to Readync.
        runCatching {
            startActivity(Intent(applicationContext, io.github.prithirajn.readync.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    // ---- Sending your place to Play Books (only when you ask, one book at a time) ----
    //
    // Google gives apps no way to set a Play Books position, and the reader's slider is no good for
    // it (no exact value through the screen reader; short drags ignored; jumps can snap back:
    // tested 27 Dec). So Readync does what you'd do: opens the book, opens its chapters list, taps
    // the last chapter starting at or before your page, taps the page (a jump is only a preview
    // until then), turns pages until Play Books says it's on yours, and closes the book.

    /** One book to move: its title in Play Books and where it should be (percent of the book). */
    data class Send(val title: String, val percent: Int, val page: Int? = null)

    private val sends = ArrayDeque<Send>()

    private var sendDone = ArrayList<Pair<String, String>>()

    private fun go(delay: Long, what: () -> Unit) = main.postDelayed({ runCatching(what).onFailure { sendFailed("stopped: ${it.message}") } }, delay)

    private fun gesture(path: android.graphics.Path, ms: Long, then: (Boolean) -> Unit) {
        val g = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, ms)).build()
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: android.accessibilityservice.GestureDescription?) { main.post { then(true) } }
            override fun onCancelled(d: android.accessibilityservice.GestureDescription?) { main.post { then(false) } }
        }, null)
        if (!ok) main.post { then(false) }
    }

    private fun tap(x: Float, y: Float, then: (Boolean) -> Unit) = gesture(android.graphics.Path().apply { moveTo(x, y) }, 60, then)

    private fun id(name: String) = node { it.viewIdResourceName.orEmpty().endsWith("/$name") }
    private val pageOf = Regex("""page (\d+) of (\d+)""")
    private fun readerPage(): Pair<Int, Int>? = id("book_view")?.contentDescription?.let { pageOf.find(it)?.destructured }?.let { (a, b) -> a.toInt() to b.toInt() }
    private fun bounds(n: AccessibilityNodeInfo) = android.graphics.Rect().also { n.getBoundsInScreen(it) }

    private fun startSends(list: List<Send>) {
        sends.clear(); sends.addAll(list); sendDone = ArrayList()
        sending.value = true
        sendReport.value = emptyList()
        nextSend()
    }

    private fun nextSend() {
        val s = sends.removeFirstOrNull() ?: return finishSends()
        sendStatus.value = "Sending ${s.title} to Play Books…"
        val launch = packageManager.getLaunchIntentForPackage(PlayBooksSeen.PACKAGE) ?: return sendFailed("Play Books isn't installed")
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        go(2500) {
            // Out of a book left open, then to the Library.
            if (id("book_view") != null) { performGlobalAction(GLOBAL_ACTION_BACK) }
            else if (id("overall_time_remaining") != null) { click(node { it.contentDescription?.toString() == "Navigate up" }) }
            go(1200) {
                if (id("library_root") == null) click(node { it.viewIdResourceName.orEmpty().endsWith("/bottom_library") || it.contentDescription?.toString() == "Library" })
                go(1800) { toTop(0) { findRow(s, 0) } }
            }
        }
    }

    private fun findRow(s: Send, round: Int) {
        val key = Matcher.bookKey(s.title)
        // The audiobook already in the play bar: open the player from there (no download question).
        val bar = id("play_bar_content")?.takeIf { b -> b.contentDescription?.toString().orEmpty().let { Matcher.bookKey(it.removePrefix("Play bar, ").substringBefore(", by ")) == key } }
        if (bar != null && click(bar)) { go(2500) { waitReader(s, 0) }; return }
        val row = node { n -> n.text?.toString()?.let { Matcher.bookKey(it) == key } == true }
        if (row != null) { click(row); go(2500) { waitReader(s, 0) }; return }
        if (round > 30) return sendFailed("Couldn't find ${s.title} in Play Books' library")
        scrollable()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        go(800) { findRow(s, round + 1) }
    }

    private fun waitReader(s: Send, round: Int) {
        if (node { it.text?.toString() == "Download now" } != null) {
            click(node { it.text?.toString() == "Cancel" })
            return skip(s, "Play Books wants to download it over mobile data: open it once on Wi-Fi, then send again")
        }
        // An audiobook opens in the player instead.
        if (id("overall_time_remaining") != null) return audioStart(s, 0)
        val now = readerPage()
        if (now == null) { if (round > 12) return skip(s, "the book didn't open"); go(1500) { waitReader(s, round + 1) }; return }
        val (page, total) = now
        val target = (s.page ?: (s.percent / 100.0 * total).toInt()).coerceIn(1, total)
        if (page == target) return closeBook(s, "already at page $target of $total")
        // The chapters list (from the reader's controls): Play Books jumps exactly to a chapter's
        // first page, and from there it's a few page turns. (The slider is no good for this: it
        // ignores short drags and can snap back.)
        val view = id("book_view")?.let { bounds(it) } ?: return skip(s, "no page")
        tap(view.exactCenterX(), view.exactCenterY()) { ok ->
            if (!ok) return@tap sendFailed("Android didn't let Readync tap. Turn the Play Books screen reader off and on again (it needs to be allowed to tap now)")
            go(1200) {
                if (!click(id("toc_icon"))) return@go skip(s, "no chapters list")
                go(1500) { pickChapter(s, target, total, 0, null) }
            }
        }
    }

    private val chapterPage = Regex("""(?:currently on )?page (\d+)""")

    /** In the chapters list: the last chapter starting at or before the page (scrolling down to find it). */
    private fun pickChapter(s: Send, target: Int, total: Int, round: Int, best: Pair<Int, AccessibilityNodeInfo>?) {
        var pick = best
        var beyond = false
        node { n ->
            val t = n.text?.toString().orEmpty()
            chapterPage.matchEntire(t.trim())?.groupValues?.get(1)?.toIntOrNull()?.let { p ->
                if (p <= target && (pick == null || p >= pick!!.first)) pick = p to n
                if (p > target) beyond = true
            }
            false
        }
        val list = scrollable()
        if (!beyond && round < 20 && list?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true) {
            go(700) { pickChapter(s, target, total, round + 1, pick) }
            return
        }
        val chosen = pick ?: return skip(s, "no chapter before page $target")
        // The node may be from a screen that scrolled away: find it again by its text when needed.
        if (!click(chosen.second)) {
            val again = node { it.text?.toString()?.trim()?.let { t -> chapterPage.matchEntire(t)?.groupValues?.get(1)?.toIntOrNull() == chosen.first } == true }
            if (!click(again)) return skip(s, "couldn't open the chapter at page ${chosen.first}")
        }
        go(1800) {
            // A jump is only a preview until the page is tapped: tap it, then turn pages.
            val v = id("book_skim_view")?.let { bounds(it) } ?: id("book_view")?.let { bounds(it) } ?: return@go skip(s, "no page")
            tap(v.exactCenterX(), v.exactCenterY()) { go(1500) { turn(s, target, total, 0) } }
        }
    }

    /** Page turns (a tap near the right edge) until Play Books says it's on the page. */
    private fun turn(s: Send, target: Int, total: Int, round: Int) {
        val at = readerPage()?.first
        if (at == null) return closeBook(s, "moved to about page $target")
        if (at >= target || round >= 80) return closeBook(s, if (at == target) "now at page $at of $total" else "now at page $at of $total (aimed for $target)")
        val v = id("book_view")?.let { bounds(it) } ?: return closeBook(s, "now at page $at of $total")
        tap(v.right - 30f, v.exactCenterY()) { go(900) { turn(s, target, total, round + 1) } }
    }

    // ---- Audiobooks: the player shows "6% complete • 6 hrs 38 mins left"; chapters list with each
    // chapter's length; skip ±30 seconds buttons the screen reader can press. Picking a chapter starts
    // playback, so it's paused at once. (Tested on the vivo, 27 Dec.)

    private val audioLeft = Regex("""(\d+)% complete\s*•\s*(?:(\d+) hrs?)?\s*(?:(\d+) mins?)?\s*left""")

    /** Percent and minutes left, from the player. */
    private fun audioNow(): Pair<Int, Int>? {
        val t = id("overall_time_remaining")?.text?.toString() ?: return null
        val m = audioLeft.find(t) ?: return null
        val pct = m.groupValues[1].toInt()
        val left = (m.groupValues[2].toIntOrNull() ?: 0) * 60 + (m.groupValues[3].toIntOrNull() ?: 0)
        return pct to left
    }

    private fun pause() {
        node { it.contentDescription?.toString() == "Pause" }?.let { click(it) }
    }

    private fun audioStart(s: Send, round: Int) {
        // The player can sit on "Buffering" for a while before it shows the time left.
        val now = audioNow()
        if (now == null) { if (round >= 20) return audioClose(s, "not sent: the player didn't load"); go(1500) { audioStart(s, round + 1) }; return }
        audioExact(s, now, 0)
    }

    /**
     * With Notification access: one exact jump through Play Books' player, then check it on screen.
     * Play Books' player shows up to other apps only once it has played since Play Books started, so
     * when it hasn't, Readync presses play with the media volume at 0, jumps, pauses, and puts the
     * volume back (about a second, silent).
     */
    private fun audioExact(s: Send, now: Pair<Int, Int>, round: Int, quiet: Int? = null) {
        val (pct, left) = now
        val why = if (PlayBooksAudio.enabled(applicationContext)) PlayBooksAudio.seek(applicationContext, s.title, s.percent) else "off"
        val audio = getSystemService(android.media.AudioManager::class.java)
        fun loud() { if (quiet != null) runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, quiet, 0) } }
        if (why == null) {
            go(600) {
                PlayBooksAudio.pause(applicationContext); pause()
                go(900) {
                    loud()
                    val after = audioNow()
                    if (after != null && kotlin.math.abs(after.first - s.percent) <= 1) {
                        // Already played a moment (and so saved) when Readync woke the player; else save it now.
                        val done = { audioClose(s, "now at ${after.first}% (${after.second / 60} h ${after.second % 60} min left)") }
                        if (quiet != null) done() else audioCommit(done)
                    } else audioFallback(s, after ?: (pct to left))
                }
            }
            return
        }
        if (why == "no player" && quiet == null) {
            val play = node { it.contentDescription?.toString() == "Play" }
            val vol = runCatching { audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) }.getOrNull()
            if (play != null && vol != null && runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0) }.isSuccess) {
                click(play)
                go(400) { audioExact(s, now, 1, vol) }
                return
            }
        }
        // The player's session can take a moment to show up.
        if (why != "off" && why != "another book is open" && round < 10) { go(300) { audioExact(s, now, round + 1, quiet) }; return }
        if (quiet != null) { PlayBooksAudio.pause(applicationContext); pause(); go(700) { loud(); audioFallback(s, audioNow() ?: now) }; return }
        audioFallback(s, pct to left)
    }

    /** The chapter list and 30-second skips (no Notification access, or the jump didn't land). */
    private fun audioFallback(s: Send, now: Pair<Int, Int>) {
        val (pct, left) = now
        val total = if (pct in 1..94) Math.round(left / (1 - pct / 100.0)).toInt() else left
        val targetLeft = Math.round(total * (1 - s.percent / 100.0)).toInt()
        if (kotlin.math.abs(left - targetLeft) <= 1) return audioClose(s, "already at ${s.percent}%")
        if (!click(id("menu_audiobook_toc") ?: node { it.contentDescription?.toString() == "Table of contents" })) return audioSkip(s, targetLeft, total, 0)
        go(1500) { audioChapter(s, targetLeft, total, 0) }
    }

    private val chapterLen = Regex("""(?:(\d+) hrs?\s*)?(?:(\d+) mins?)?""")

    /** In the chapters list: chapters' lengths add up to where each starts; the last one starting before the spot. */
    private fun audioChapter(s: Send, targetLeft: Int, total: Int, round: Int) {
        // From the top of the list first (it opens scrolled to the playing chapter).
        val list = id("toc_list_view")
        if (round < 15 && list?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true) { go(400) { audioChapter(s, targetLeft, total, round + 1) }; return }
        audioRows(s, targetLeft, total, LinkedHashMap(), 0)
    }

    /** Reads chapter rows down the list (title → length; the playing one shows time left, so no length). */
    private fun audioRows(s: Send, targetLeft: Int, total: Int, rows: LinkedHashMap<String, Int?>, round: Int) {
        var last: String? = null
        node { n ->
            val idn = n.viewIdResourceName.orEmpty()
            if (idn.endsWith("/title")) last = n.text?.toString()
            if (idn.endsWith("/subtitle_1")) {
                val t = n.text?.toString().orEmpty().trim()
                val len = if (t.endsWith("left")) null else chapterLen.matchEntire(t)?.let { m -> (m.groupValues[1].toIntOrNull() ?: 0) * 60 + (m.groupValues[2].toIntOrNull() ?: 0) }
                last?.let { if (it !in rows) rows[it] = len }
            }
            false
        }
        val targetAt = total - targetLeft
        var at = 0; var pick: String? = null; var known = true
        for ((title, len) in rows) {
            if (at > targetAt) break
            pick = title
            if (len == null) { known = false; break }
            at += len
        }
        val past = known && at > targetAt
        if (!past && round < 12 && id("toc_list_view")?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true) {
            go(500) { audioRows(s, targetLeft, total, rows, round + 1) }; return
        }
        val row = pick?.let { p -> node { it.viewIdResourceName.orEmpty().endsWith("/title") && it.text?.toString() == p } }
        if (row != null && click(row)) {
            go(1500) {
                pause()
                go(600) {
                    click(node { it.contentDescription?.toString() == "Close table of contents" })
                    go(1200) { pause(); audioSkip(s, targetLeft, total, 0) }
                }
            }
        } else {
            click(node { it.contentDescription?.toString() == "Close table of contents" })
            go(1200) { audioSkip(s, targetLeft, total, 0) }
        }
    }

    /** Skips of 30 seconds until the minutes left match. */
    private fun audioSkip(s: Send, targetLeft: Int, total: Int, round: Int) {
        val (_, left) = audioNow() ?: return audioClose(s, "moved near ${s.percent}%")
        val diff = left - targetLeft
        if (kotlin.math.abs(diff) < 1 || round >= 25) return audioCommit { audioClose(s, audioNow()?.let { (p, l) -> "now at $p% (${l / 60} h ${l % 60} min left)" } ?: "moved") }
        val btn = if (diff > 0) id("forward") else id("rewind")
        val times = (kotlin.math.abs(diff) * 2).coerceIn(1, 40)
        fun press(i: Int) {
            if (i >= times) { go(1200) { audioSkip(s, targetLeft, total, round + 1) }; return }
            click(btn); go(250) { press(i + 1) }
        }
        press(0)
    }

    /**
     * Play Books keeps a place moved while paused only until it's closed (tested 27 Dec: after it was
     * stopped, the book was back where it had been); a moment of playing saves it. So: play for under
     * a second with the media volume at 0, pause, and put the volume back.
     */
    private fun audioCommit(then: () -> Unit) {
        val audio = getSystemService(android.media.AudioManager::class.java)
        val vol = runCatching { audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) }.getOrNull()
        val play = node { it.contentDescription?.toString() == "Play" }
        if (play == null || vol == null || runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0) }.isFailure) return then()
        click(play)
        go(800) {
            pause()
            go(600) { runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, vol, 0) }; then() }
        }
    }

    private fun audioClose(s: Send, what: String) {
        pause()
        sendDone += s.title to what
        go(600) {
            click(node { it.contentDescription?.toString() == "Navigate up" })
            go(2500) { readScreen(); nextSend() }
        }
    }

    private fun closeBook(s: Send, what: String) {
        sendDone += s.title to what
        val view = id("book_view")?.let { bounds(it) }
        fun exit() {
            val exitBtn = node { it.contentDescription?.toString() == "Exit book" }
            if (exitBtn != null) click(exitBtn) else performGlobalAction(GLOBAL_ACTION_BACK)
            // Back in the library, the screen reader notes the new percent as usual.
            go(2500) { readScreen(); nextSend() }
        }
        if (view != null && node { it.contentDescription?.toString() == "Exit book" } == null) tap(view.exactCenterX(), view.exactCenterY()) { go(1000) { exit() } } else exit()
    }

    private fun skip(s: Send, why: String) {
        sendDone += s.title to "not sent: $why"
        if (id("book_view") != null) performGlobalAction(GLOBAL_ACTION_BACK)
        go(1500) { nextSend() }
    }

    private fun sendFailed(why: String) {
        sends.clear()
        sendDone += "" to why
        finishSends()
    }

    private fun finishSends() {
        sendReport.value = sendDone.toList()
        sendStatus.value = null
        sending.value = false
        runCatching {
            startActivity(Intent(applicationContext, io.github.prithirajn.readync.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    companion object {
        private const val VIEW = "View"
        private const val LIST = "List view"
        /** The chips that hide or change what's listed (not its sort order). */
        private val CHIPS = setOf("Format", "Download status", "Progress", "Ownership", VIEW)


        @Volatile private var instance: PlayBooksWatcher? = null
        val on = MutableStateFlow(false)
        val scanning = MutableStateFlow(false)
        val scanStatus = MutableStateFlow<String?>(null)
        val scanDone = MutableStateFlow(false)
        /** Every book the scan saw, with what happened to it. */
        val scanReport = MutableStateFlow<List<Pair<String, String>>>(emptyList())

        val sending = MutableStateFlow(false)
        val sendStatus = MutableStateFlow<String?>(null)
        /** Each book sent, with what happened ("" title: the whole run stopped, with why). */
        val sendReport = MutableStateFlow<List<Pair<String, String>>>(emptyList())

        /** Moves these books in Play Books to where you are; false when the screen reader isn't running. */
        fun send(list: List<Send>): Boolean {
            val s = instance ?: return false
            if (sending.value || scanning.value) return true
            s.main.post { s.startSends(list) }
            return true
        }

        /** Starts the one-time scan; false when the screen reader isn't running. */
        fun scan(): Boolean {
            val s = instance ?: return false
            if (scanning.value) return true
            scanDone.value = false
            s.main.post { s.startScan() }
            return true
        }
    }
}
