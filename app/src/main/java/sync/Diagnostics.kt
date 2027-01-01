package io.github.prithirajn.readync.sync

import android.content.Context
import android.os.Build
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.trackers.Session
import io.github.prithirajn.readync.trackers.Trackers
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A plain-text picture of how syncing stands, to share when something isn't going through: the
 * app and phone, each tracker's state, every book's link to each tracker (what's matched, last
 * sent, notes, dates sent), what's queued, the send history, the sync log, and for the trackers
 * asked about, what each one says right now for the books being read. Never any password,
 * cookie, token or key: only what you'd see on the screen.
 */
object Diagnostics {
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
    private fun t(sec: Long?) = sec?.takeIf { it > 0 }?.let { fmt.format(Instant.ofEpochSecond(if (it > 10_000_000_000L) it / 1000 else it)) } ?: "-"

    /** Blocking (reads [probe] trackers over the network, a few books each). */
    fun build(context: Context, store: Store, probe: Set<String> = setOf("storygraph", "seekquel")): String {
        val s = store.snapshot
        val out = StringBuilder()
        fun line(x: String = "") { out.append(x).append('\n') }
        // Gathering stops looking things up after this, so the file comes in seconds, not minutes.
        val deadline = System.currentTimeMillis() + 20_000
        val version = runCatching {
            val p = context.packageManager.getPackageInfo(context.packageName, 0)
            "${p.versionName} (${if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()})"
        }.getOrDefault("?")
        line("Readync diagnostics · $version · ${io.github.prithirajn.readync.Edition.name}")
        line("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
        line("Made: ${t(System.currentTimeMillis() / 1000)} · last sync ${t(s.lastRun / 1000)} · running ${s.running}")
        line("Auto-sync new books: ${if (s.settings.autoEnableNewBooks) "on" else "off (new books start with every tracker off)"}")
        line("CrossPoint server account: ${if (s.account != null) "yes" else "no"} · server's own connectors: ${s.serverLinked.sorted().joinToString().ifEmpty { "none" }} (checked ${t(s.serverLinkedAt / 1000)})")
        line()
        line("== Trackers")
        for ((id, v) in s.services.toSortedMap()) {
            line("$id: linked=${v.linked} enabled=${v.enabled} visibility=${v.visibility} needsReauth=${v.needsReauth} importReading=${v.importReading} highlights=${v.highlights} lastSync=${t(v.lastSync / 1000)} lastError=${v.lastError ?: "-"}")
        }
        line()
        line("== Books (${s.books.size})")
        for (b in s.books.values.sortedByDescending { it.timestamp }) {
            line("[${b.document}] ${b.title} — ${b.author ?: "?"} · ${b.status} ${Math.round(b.percentage * 1000) / 10.0}% · origin=${b.origin ?: "crosspoint"} held=${b.held} updated=${t(b.timestamp)} started=${t(b.startedAt)} finished=${t(b.finishedAt)} pages=${b.pagesRead ?: "-"}/${b.pageCount ?: "-"}")
            if (s.kosync != null && b.origin != null) line("    kosync id: ${s.kosyncIds[b.document]?.let { it.joinToString().ifEmpty { "its own" } } ?: "none"} · looked for ${t(s.extras["kosync.tried4.${b.document}"]?.toLongOrNull())}")
            for (l in s.links.values.filter { it.document == b.document }.sortedBy { it.service }) {
                line("    ${l.service}: id=${l.externalId ?: "none"} src=${l.source} confirmed=${l.confirmed} last=${l.lastPercent ?: "-"}% ${l.lastStatus ?: ""} updated=${t(l.updatedAt / 1000)} dates=${l.datesSent ?: "-"} review=${l.reviewSent?.take(12) ?: "-"} note=${l.note ?: "-"}")
            }
            for (p in s.pending.values.filter { it.document == b.document }) line("    queued for ${p.service}: since ${t(p.queuedAt / 1000)} tries=${p.tries} error=${p.lastError ?: "-"}")
            for ((k, ev) in s.sent.filterKeys { it.endsWith("|${b.document}") }) {
                line("    sent to ${k.substringBefore('|')}: " + ev.takeLast(6).joinToString(" ; ") { e -> "${t(e.at)} ${e.from ?: ""}→${e.to ?: ""}${e.other?.let { " $it" } ?: ""}${if (e.highlights > 0) " +${e.highlights}hl" else ""}" })
            }
        }
        line()
        // KOReader's side (11 Dec): where its plugin's files are read from and what was last seen there. No sign-ins.
        if (KoCalibreReceive.readerOn(s) || s.kosync != null || s.koSsh != null) {
            line("== KOReader")
            s.koHl?.let { a ->
                val host = runCatching { java.net.URI(a.server.trim()).host }.getOrNull() ?: "?"
                line("plugin storage: $host · folders ${s.koHlFolders.joinToString().ifEmpty { "none found" }} · read ok ${t(s.koHlOkAt / 1000)} · error ${s.koHlError ?: "-"} · looked through ${t(s.extras[SyncEngine.KOHL_LOOKED]?.toLongOrNull())}")
                val mods = s.koHlMods.filterKeys { !it.startsWith("local:") && !it.startsWith("ssh:") }
                line("files known: ${mods.size} (${mods.keys.count { it.endsWith(".progress.json", true) }} places) · books folder ${s.koDavBooks ?: "-"}")
                for ((path, mod) in mods.entries.sortedByDescending { e -> runCatching { java.time.ZonedDateTime.parse(e.value.substringBefore('|'), DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() }.getOrDefault(0L) }.take(12)) {
                    line("    $mod  $path -> ${s.koHlDocs[path]?.let { d -> s.books[d]?.title ?: d } ?: "-"}")
                }
            }
            s.koLocal?.let { line("folder on this phone: read ok ${t(s.koLocalOkAt / 1000)} · error ${s.koLocalError ?: "-"}") }
            s.kosync?.let { line("KOSync server: ${runCatching { java.net.URI(it.server.trim()).host }.getOrNull() ?: "?"} · ok ${t(s.kosyncOkAt / 1000)} · error ${s.kosyncError ?: "-"}") }
            line("KOSync IDs known for ${s.kosyncIds.size} books · last looked for ${t(s.extras["kosync.findAt"]?.toLongOrNull())}")
            line("read in KOReader: ${s.koreaderDocs.size} books · titles known ${s.koTitles.size}")
            line()
        }
        // Audiobooks (15 Dec): how listening time is turned into a place in the book, per matched audiobook. No sign-ins.
        val audioServices = listOf("audiobookshelf", "bookorbit", "jellyfin", "emby").filter { s.service(it).linked }
        if (audioServices.isNotEmpty()) {
            line("== Audiobooks")
            val A = io.github.prithirajn.readync.trackers.Anchors
            fun pc(x: Double) = "${Math.round(x * 1000) / 10.0}%"
            for (id in audioServices) {
                val session = Session(s.service(id).credential)
                val links = s.links.values.filter { it.service == id && it.externalId != null }
                    .mapNotNull { l -> s.books[l.document]?.let { b -> l to b } }
                    // Only books being listened to, or touched in the last two weeks: each one reads its whole
                    // book copy to line text up with audio, the slowest part of gathering (25 Dec).
                    .filter { (_, b) -> b.status == io.github.prithirajn.readync.data.ReadStatus.READING || System.currentTimeMillis() / 1000 - b.timestamp < 14 * 86_400L }
                    .sortedByDescending { it.second.timestamp }.take(4)
                for ((l, b) in links) {
                    if (System.currentTimeMillis() > deadline) { line("(the rest skipped: out of time)"); break }
                    line("${b.title} (${id}): here ${pc(b.percentage)} · last sent ${l.lastPercent ?: "-"}%")
                    A.of(session, l)?.let { line("    your point: text ${pc(it.text)} = audio ${pc(it.audio)}") }
                    val map = A.chapterMap(session, l.externalId)
                    line("    chapters matched: " + when {
                        map == null -> "not tried"
                        map.pairs.isEmpty() -> "none" + (if (map.none) " (no copy or no chapters to match)" else "")
                        else -> "${map.pairs.size}${if (map.manual) " (by you)" else ""}: " + map.pairs.joinToString(" ") { "${pc(it.text)}~${pc(it.audio)}" }
                    })
                    val heard = A.heard(session, l.externalId)
                    line("    places heard: ${heard.size}" + if (heard.isEmpty()) "" else ": " + heard.joinToString(" ") { "${pc(it.text)}~${pc(it.audio)}" })
                    val fit = A.fit(session, l)
                    line("    heard places that agree: ${fit.agree}/${fit.checked}${if (fit.otherEdition) " (looks like another edition: listening stopped)" else ""}")
                    val pts = A.points(session, l)
                    line("    points used: ${pts.size} · 25% of the audio reads as ${pc(A.audioToText(0.25, pts))} of the book's text (${pc(A.charsToReader(b.document, A.audioToText(0.25, pts)))} on the reader), 50% as ${pc(A.audioToText(0.5, pts))} (${pc(A.charsToReader(b.document, A.audioToText(0.5, pts)))})")
                    line("    here ${pc(b.percentage)} on the reader is ${pc(A.readerToChars(b.document, b.percentage))} of the book's text")
                    val copy = io.github.prithirajn.readync.source.BookCopies.get(context, b.document)
                    line("    copy of the book: " + (copy?.let { "${it.server} · ${it.size / 1024} KB · ${it.title} · ${it.checked ?: "unchecked"}" } ?: "none"))
                }
            }
            line()
        }
        line("== Held / jump / refusal marks")
        for ((k, v) in s.extras.filterKeys { it.startsWith("jump.") || it.startsWith("k:") || it.startsWith("metron.") || it.startsWith("feeds.") }) line("$k = ${v.take(80)}")
        line()
        // What the trackers asked about say right now, for the books being read (or touched in the last month).
        // Trackers and books looked up side by side, inside a time limit (25 Dec: one at a time,
        // gathering took minutes, mostly StoryGraph's pages for finished books that agreed anyway).
        val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
        try {
            val sections = probe.map { id -> pool.submit<String> { liveSection(id, s, pool, deadline) } }
            // Ahead of the books: a long report is sometimes cut off when it's pasted.
            val live = StringBuilder()
            for (f in sections) {
                val left = deadline + 5_000 - System.currentTimeMillis()
                live.append(runCatching { f.get(left.coerceAtLeast(1), java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrElse { "== Live\n(out of time)\n\n" })
            }
            out.indexOf("== Books").let { at -> if (at >= 0) out.insert(at, live) else out.append(live) }
        } finally { pool.shutdownNow() }
        line("== Sync log (newest first, ${s.log.size})")
        for (e in s.log.sortedByDescending { it.time }.take(600)) line("${t(e.time / 1000)} ${if (e.error) "!" else " "} ${e.service ?: "-"}: ${e.message}")
        return out.toString()
    }

    private fun liveSection(id: String, s: io.github.prithirajn.readync.data.Snapshot, pool: java.util.concurrent.ExecutorService, deadline: Long): String {
        val out = StringBuilder()
        fun line(x: String = "") { out.append(x).append('\n') }
        val tr = Trackers.byId(id) ?: return ""
        val svc = s.service(id)
        line("== Live from ${tr.name}")
        if (!svc.linked) { line("not linked"); line(); return out.toString() }
        val session = Session(svc.credential)
        val now = System.currentTimeMillis() / 1000
        val links = s.links.values.filter { it.service == id && it.externalId != null }
            .mapNotNull { l -> s.books[l.document]?.let { b -> l to b } }
            .filter { (_, b) -> b.status == io.github.prithirajn.readync.data.ReadStatus.READING || now - b.timestamp < 30 * 86_400L }
            .sortedByDescending { it.second.timestamp }.take(12)
        if (links.isEmpty()) line("no matched books being read")
        if (id == "storygraph") line("in-browser requests: ${io.github.prithirajn.readync.net.InBrowser.note()}")
        // Books that agree but whose dates or status wouldn't go: two are enough to see why.
        val stuck = links.map { it.first }.filter { it.note?.contains("Dates not set") == true || it.note?.contains("didn't say this book's status") == true }.take(2).map { it.document }.toSet()
        val rows = links.map { (l, b) ->
            pool.submit<String> {
                if (System.currentTimeMillis() > deadline) return@submit "${b.title}: (skipped: out of time)\n"
                val r = runCatching { tr.state(session, l) }
                val row = StringBuilder("${b.title}: here ${b.status} ${b.percent}% · there " + r.fold({ "${it.status} ${it.percent ?: "-"}%" }, { "ERROR ${it.javaClass.simpleName}: ${it.message?.take(200)}" }) + "\n")
                // What the tracker itself holds, only where it disagrees or failed (the details are slow to read).
                val st = r.getOrNull()
                val agrees = st != null && st.status == b.status && (st.status == io.github.prithirajn.readync.data.ReadStatus.FINISHED || st.percent == null || kotlin.math.abs(st.percent - b.percent) <= 1)
                if ((!agrees || (l.document in stuck)) && System.currentTimeMillis() < deadline) runCatching { tr.diagnose(session, l) }.getOrNull()?.let { row.append("    $it\n") }
                row.toString()
            }
        }
        for (f in rows) out.append(runCatching { f.get((deadline + 3_000 - System.currentTimeMillis()).coerceAtLeast(1), java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrElse { "(one book skipped: out of time)\n" })
        line()
        return out.toString()
    }
}
