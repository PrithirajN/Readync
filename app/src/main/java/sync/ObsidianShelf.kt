package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.reviewText
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.finishDay
import io.github.prithirajn.readync.source.CrossPointClient.ReadingSession
import org.json.JSONObject
import io.github.prithirajn.readync.sync.NotionArt.Theme

/** The folder in your vault, with one level of folders inside it. */
interface NoteFolder {
    /** The files directly in it (or in its folder [sub]); an exception when it can't be opened. */
    fun names(sub: String? = null): Set<String>
    fun read(name: String): String?
    fun write(name: String, bytes: ByteArray, sub: String? = null): Boolean
}

/**
 * Your books in Obsidian: a note per book, and, when you want it, a live bookshelf over them.
 *
 * The bookshelf is one page, [PAGE], with the same information as the one in Notion (both from [ShelfData]):
 * a note for every book in your library, three bases whose views are the page's tabs, and pictures
 * drawn again in place. The page is written once and is yours after that: move, restyle or delete anything.
 * Only the lines between Readync's own markers are written again. What you delete isn't made again.
 */
object ObsidianShelf {
    private const val KEY = "obsidian.shelf"
    /** Book -> its note's name, kept once given (a title that changes later doesn't make a second note). */
    private const val NAMES = "obsidian.names"
    const val PAGE = "My Bookshelf.md"
    const val PICTURES = "Readync pictures"
    private const val LOG_DAYS = 60L
    private const val NOTE_DAYS = 365L
    private const val GONE = "-"
    /** No new note is started after this long, so a sync isn't held up; the rest goes on the next ones. */
    internal var longestMs = 75_000L

    private fun json(s: Snapshot, key: String): JSONObject = s.extras[key]?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    internal fun theme(s: Snapshot): Theme? = Theme.of(json(s, KEY).optString("theme"))
    fun on(s: Snapshot): Boolean = s.obsidianFolder != null && theme(s) != null

    /** Notes in the vault. */
    fun notes(s: Snapshot): Int = s.obsidianHashes.count { it.value != GONE }
    /** Books with a note so far (or whose note you deleted), and the books there are. */
    fun progress(s: Snapshot): Pair<Int, Int> { val all = ShelfData.books(s); return all.count { it.document in s.obsidianHashes } to all.size }

    /** The page's name in the vault, as you may have renamed it. */
    fun pageName(s: Snapshot): String = json(s, KEY).optString("page", PAGE).removeSuffix(".md")

    /** Turns it on, or gives it another look. A page you deleted is made again. */
    internal fun choose(store: Store, t: Theme) = store.update { s -> s.copy(extras = s.extras + (KEY to json(s, KEY).put("theme", t.id).also { it.remove("made"); it.remove("gone") }.toString())) }

    /** Off: the page and notes stay in your vault, and only books with highlights are kept up to date. */
    fun stop(store: Store) = store.update { it.copy(extras = it.extras - KEY) }
    fun forget(s: Snapshot): Snapshot = s.copy(extras = s.extras - KEY - NAMES)
    /** Another folder: nothing is remembered about what was in the last one; the look you picked stays picked. */
    fun moved(s: Snapshot): Snapshot = s.copy(
        obsidianHashes = emptyMap(),
        extras = s.extras - NAMES - KEY + (theme(s)?.let { mapOf(KEY to JSONObject().put("theme", it.id).toString()) } ?: emptyMap()),
    )

    // ---- a book's note ----

    /** What only you fill in: added to a note once, unticked, for the views that go by them. */
    internal val yours = listOf("up_next", "this_month", "read_again", "early_copy", "from_a_library")

    /** What a note's properties hold when the bookshelf is on, over the ones every note has. */
    internal fun properties(s: Snapshot, b: Book, sessions: List<ReadingSession>): List<Pair<String, String?>> {
        fun day(sec: Long?) = sec?.takeIf { it > 0 }?.let { ShelfData.day(it).toString() }
        fun some(l: List<String>) = l.takeIf { it.isNotEmpty() }?.joinToString(", ", "[", "]") { Exports.yaml(it) }
        val done = b.status == ReadStatus.FINISHED; val waiting = b.status == ReadStatus.TO_READ
        val series = ShelfData.series(s, b); val genres = ShelfData.genres(s, b); val f = s.facts[b.document]; val feel = ShelfData.feel(s, b)
        return listOf(
            "series" to series?.let { Exports.yaml(it.first) }, "series_number" to series?.second?.let { if (it % 1.0 == 0.0) "${it.toInt()}" else "$it" },
            "genre" to genres.firstOrNull()?.let { Exports.yaml(it) }, "genres" to some(genres),
            "bar" to if (waiting) null else Exports.yaml(ShelfData.bar(b.shownPercent)),
            "stars" to b.rating?.takeIf { it > 0 }?.let { Exports.yaml(ShelfData.stars(it)) },
            "started" to day(b.startedAt), "finished" to if (done) day(b.finishDay) else null, "last_read" to if (waiting) null else day(b.timestamp),
            "release" to ShelfData.release(s, b)?.toString(), "published" to f?.year?.takeIf { it in 1..2200 }?.toString(),
            "pages" to b.pageCount?.takeIf { it > 0 }?.toString(), "format" to ShelfData.format(b), "owned" to b.owned.toString(), "favourite" to b.favorite.toString(), "shelves" to some(b.shelves), "isbn" to b.isbn?.let { Exports.yaml(it) },
            "time_read" to ShelfData.time(s, b, sessions)?.let { Exports.yaml(it) }, "readers_rating" to feel.rating?.toString(), "pace" to feel.pace?.let { Exports.yaml(it) }, "moods" to some(feel.moods), "tropes" to some(feel.tropes), "content_warnings" to some(feel.warnings),
            "reviewed" to if (done) ((b.rating ?: 0.0) > 0 || !b.reviewText.isNullOrBlank()).toString() else null,
            "readync_id" to Exports.yaml(id(b.document)),
        )
    }
    private fun id(document: String) = document.hashCode().let { "%08x".format(it) } + "%x".format(document.length)

    /** Obsidian's boxes by the colour they have in its own theme. */
    private fun box(colour: String) = when (colour) { "Yellow" -> "question"; "Orange" -> "warning"; "Red" -> "danger"; "Pink", "Purple" -> "example"; "Blue" -> "info"; "Green" -> "success"; else -> "quote" }
    private fun quoted(c: io.github.prithirajn.readync.source.Clipping, book: String? = null): String {
        val under = listOfNotNull(book, ShelfData.where(c).ifEmpty { null }, c.createdAt.takeIf { it > 0 }?.let { "added " + ShelfData.day(it) }).joinToString(" · ")
        return (listOf("> [!${box(ShelfData.colour(c))}] ${ShelfData.colour(c)}") + c.text.trim().lines().map { "> $it" } + (c.note?.trim()?.takeIf { it.isNotEmpty() }?.let { listOf(">") + it.lines().map { l -> "> **$l**" } } ?: emptyList()) + (if (under.isEmpty()) emptyList() else listOf(">", "> *$under*"))).joinToString("\n")
    }

    /** Readync's part of a book's note: what's on a book's page in Notion, in the same order. */
    internal fun body(s: Snapshot, b: Book, items: List<Highlights.Item>, cover: String?, sessions: List<ReadingSession>): String = buildString {
        val series = ShelfData.series(s, b)
        appendLine("## ${ShelfData.title(b)}"); appendLine()
        cover?.let { c -> appendLine(if (c.startsWith("[[")) "!" + c.removeSuffix("]]") + "|160]]" else "![cover|160](<$c>)"); appendLine() }
        appendLine(listOfNotNull(b.author?.let { "🖋️ $it" }, series?.let { (n, k) -> "✨ $n" + (k?.let { " #" + if (it % 1.0 == 0.0) "${it.toInt()}" else "$it" } ?: "") }, "📖 ${b.status?.label ?: "Reading"}" + (if (b.status == ReadStatus.TO_READ) "" else " " + ShelfData.bar(b.shownPercent)),
            b.rating?.takeIf { it > 0 }?.let { ShelfData.stars(it) }, "📝 ${ShelfData.plural(items.size, "highlight")}", ShelfData.time(s, b, sessions)?.let { "⏱️ $it" }).joinToString(" · "))
        val feel = ShelfData.feel(s, b)
        listOfNotNull(feel.rating?.let { "**Readers' rating:** $it" }, feel.pace?.let { "**Pace:** $it" }, feel.moods.takeIf { it.isNotEmpty() }?.let { "**Moods:** " + it.joinToString(", ") }, feel.tropes.takeIf { it.isNotEmpty() }?.let { "**Tropes:** " + it.joinToString(", ") },
            feel.warnings.takeIf { it.isNotEmpty() }?.let { "**Content warnings:** " + it.joinToString(", ") }).forEach { appendLine(); appendLine(it) }
        b.description?.trim()?.takeIf { it.isNotEmpty() }?.let { appendLine(); appendLine("### Summary"); appendLine(); appendLine(it.replace(Regex("(?m)^(#+ )"), "\\\\$1")) }
        b.reviewText?.let { appendLine(); appendLine("### Review"); appendLine(); appendLine(it) }
        ShelfData.history(s).filter { it.book.document == b.document }.takeIf { it.isNotEmpty() }?.let { l ->
            appendLine(); appendLine("### Reading history"); appendLine(); appendLine("| Status | Started | Finished | Progress | Rating |\n|:--|:--|:--|:--|:--|")
            l.forEach { h -> appendLine("| ${b.status?.label} | ${h.started ?: ""} | ${h.finished ?: ""} | ${ShelfData.bar(b.shownPercent)} | ${b.rating?.takeIf { it > 0 }?.let(ShelfData::stars) ?: ""} |") }
        }
        // The other books' days aren't worked out for this one's note.
        ShelfData.log(s.copy(books = mapOf(b.document to b), readingDays = s.readingDays.filterKeys { it == b.document || it in b.aliases }, journal = s.journal.filterKeys { it == b.document }), sessions.filter { it.document == b.document || it.document in b.aliases }, java.time.LocalDate.now(), NOTE_DAYS).takeIf { it.isNotEmpty() }?.let { l ->
            appendLine(); appendLine("### Reading log"); appendLine(); appendLine("| Date | Time | Pages | From | To | Minutes | Note |\n|:--|:--|--:|--:|--:|--:|:--|")
            l.forEach { e -> appendLine("| ${e.date} | ${e.time ?: ""} | ${e.pages?.takeIf { it > 0 } ?: ""} | ${e.from ?: ""} | ${e.to ?: ""} | ${e.minutes ?: ""} | ${cell(e.note.orEmpty())} |") }
        }
        if (items.isNotEmpty()) { appendLine(); appendLine("### Highlights"); for (i in items) { appendLine(); appendLine(quoted(i.clip)) } }
    }

    // ---- the bases: each is one of the page's boxes, its views the tabs ----

    internal class View0(val name: String, val filter: String?, val sort: String?, val show: List<String>, val cards: Boolean = true, val group: String? = null, val up: Boolean = false, val more: String = "")
    private val card = listOf("formula.book", "author", "bar")
    private fun st(s: ReadStatus) = "status == \"${s.label}\""

    internal val bases: Map<String, List<View0>> = linkedMapOf(
        "Readync reading.base" to listOf(
            View0("Currently reading", st(ReadStatus.READING), "last_read", listOf("formula.book", "author", "series", "bar", "genre")),
            View0("To review", "reviewed == false", "finished", listOf("formula.book", "author", "finished")),
            View0("Reading history", "status != \"${ReadStatus.TO_READ.label}\"", "last_read", listOf("formula.book", "status", "started", "finished", "bar", "stars"), cards = false),
        ),
        "Readync shelves.base" to listOf(
            View0("Out this week", "release >= today() - \"7d\" && release <= today() + \"7d\"", "release", listOf("formula.book", "author", "release"), up = true),
            View0("This month", "this_month == true", "title", card, up = true), View0("Paused", st(ReadStatus.PAUSED), "last_read", card),
            View0("Up next", "up_next == true", "title", listOf("formula.book", "author", "pages"), up = true), View0("To read", st(ReadStatus.TO_READ), "title", listOf("formula.book", "author", "pages"), up = true),
            View0("Read again", "read_again == true", "finished", listOf("formula.book", "author", "stars")),
        ),
        "Readync library.base" to listOf(
            View0("All books", null, "last_read", listOf("formula.book", "author", "status", "stars")), View0("Owned", "owned == true", "title", card, up = true),
            View0("Authors", null, "title", listOf("formula.book", "series", "status", "bar", "stars"), cards = false, group = "author", up = true), View0("Series", "!series.isEmpty()", "series_number", listOf("formula.book", "series_number", "author", "status", "bar"), cards = false, group = "series", up = true),
            View0("Genres", "!genre.isEmpty()", "title", listOf("formula.book", "author", "genres", "status", "stars"), cards = false, group = "genre", up = true), View0("Finished", st(ReadStatus.FINISHED), "finished", listOf("formula.book", "stars", "finished")),
            View0("Favourites", "favourite == true", "title", listOf("formula.book", "author", "stars"), up = true), View0("Did not finish", st(ReadStatus.DNF), "last_read", card), View0("Early copies", "early_copy == true", "title", card, up = true),
            View0("From a library", "from_a_library == true", "title", card, up = true), View0("By year published", null, "title", listOf("formula.book", "author", "status"), cards = false, group = "published"),
            View0("Table", null, "last_read", listOf("formula.book", "author", "series", "status", "bar", "stars", "started", "finished", "pages", "format", "highlights"), cards = false, more = "    summaries:\n      pages: Sum\n      highlights: Sum\n"),
        ),
    )

    /** A base file: see Obsidian's "Bases syntax". */
    internal fun base(views: List<View0>): String = buildString {
        append("filters:\n  and:\n    - 'file.hasTag(\"readync\")'\n")
        append("formulas:\n  book: 'file.asLink(title)'\n")
        append("properties:\n")
        for ((k, v) in listOf("formula.book" to "Book", "note.author" to "Author", "note.series" to "Series", "note.series_number" to "Number", "note.genre" to "Genre", "note.genres" to "Genres", "note.status" to "Status", "note.bar" to "Progress", "note.stars" to "Stars", "note.started" to "Started",
            "note.finished" to "Finished", "note.last_read" to "Last read", "note.release" to "Comes out", "note.published" to "Published", "note.pages" to "Pages", "note.format" to "Format", "note.highlights" to "Highlights")) append("  $k:\n    displayName: $v\n")
        append("views:\n")
        for (v in views) {
            append("  - type: ${if (v.cards) "cards" else "table"}\n    name: \"${v.name}\"\n")
            v.group?.let { append("    groupBy:\n      property: note.$it\n      direction: ${if (it == "published") "DESC" else "ASC"}\n") }
            v.filter?.let { f -> append("    filters:\n      and:\n"); f.split(" && ").forEach { append("        - '$it'\n") } }
            append("    order:\n"); v.show.forEach { append("      - $it\n") }
            v.sort?.let { append("    sort:\n      - property: $it\n        direction: ${if (v.up) "ASC" else "DESC"}\n") }
            if (v.cards) append("    image: note.cover\n    imageFit: contain\n    imageAspectRatio: 1.5\n    cardSize: 200\n")
            append(v.more)
        }
    }

    // ---- the page ----

    // Empty spans: Obsidian shows nothing for them, where a comment is there to see while you can edit. A table needs an empty line above it.
    private fun from(key: String) = "<span id=\"readync-$key\"></span>"
    private fun till(key: String) = "<span id=\"readync-$key-end\"></span>"
    private fun live(key: String, x: Map<String, String>) = "${from(key)}\n\n${x.getValue(key).trim()}\n\n${till(key)}"
    private fun pic(key: String, wide: Int = 0) = "![[${file(key)}${if (wide > 0) "|$wide" else ""}]]"
    private fun file(key: String) = "readync-$key.png"
    // Side by side where there's room, one under the other on a phone.
    private fun two(a: String, b: String) = pic(a, 335) + " " + pic(b, 335)

    internal fun page(x: Map<String, String>): String = listOf(
        pic("banner"), live("stats", x), pic("poster"),
        "## Reading", "![[Readync reading.base]]",
        "## Reading log", live("log", x),
        "## Pages and books", pic("days"), pic("months"), pic("piles"), pic("genres"), pic("patchwork"),
        "## Yearly goals", live("goals", x),
        "## Recent highlights", live("highlights", x),
        "## Challenges", "Yours to fill in: a list, a table, whatever you like.",
        "## Ratings", pic("ratings"), pic("average"),
        "## Shelves", "Tick *up_next*, *this_month* or *read_again* in a book's properties and it shows here.", "![[Readync shelves.base]]",
        "## Library", "![[Readync library.base]]",
        "## Your library in pictures", pic("years", 335) + " " + pic("formats", 335), two("authors", "finished"), two("writers", "weekdays"),
        "## Notes", "Anything you like goes here. Readync leaves it alone.",
        live("updated", x),
    ).joinToString("\n\n") + "\n"

    /** [old] with the lines Readync keeps as they are now; a part whose markers you took out is left out. The same text when nothing but the time would change. */
    internal fun refreshed(old: String, x: Map<String, String>, drew: Boolean): String {
        var t = x.keys.fold(old) { o, k -> o.replace("<!-- readync:$k:start -->", from(k)).replace("<!-- readync:$k:end -->", till(k)) }
        val was = t
        for ((k, v) in x) {
            if (k == "updated" && !drew && t == was) continue
            val a = t.indexOf(from(k)); val b = t.indexOf(till(k), maxOf(a, 0))
            if (a < 0 || b < 0) continue
            t = t.substring(0, a) + from(k) + "\n\n" + v.trim() + "\n\n" + t.substring(b)
        }
        return t
    }

    private fun cell(t: String) = t.trim().replace("\\", "\\\\").replace("|", "\\|").replace("<", "&lt;").replace(Regex("\\s*\\n+\\s*"), "<br>")

    /** The words on the page. [link]: a book's note, to link its name to. */
    internal fun texts(s: Snapshot, sessions: List<ReadingSession>, link: (Book) -> String?, now: Long = System.currentTimeMillis()): Map<String, String> {
        val x = ShelfData.stats(s, now)
        fun linked(b: Book, table: Boolean) = link(b)?.let { "[[" + it + (if (table) "\\|" else "|") + ShelfData.title(b).replace("|", " ").replace("]", ")").replace("[", "(") + "]]" } ?: cell(b.displayTitle)
        val log = ShelfData.log(s, sessions, ShelfData.day(now / 1000), LOG_DAYS)
        fun of(k: Int, goal: Int?) = if (goal == null || goal <= 0) "" else "<br>" + ShelfData.bar((k * 100L / goal).coerceAtMost(100).toInt()) + " of ${ShelfData.n(goal)}"
        // A table needs an empty line after it, or the marker under it becomes a row.
        return linkedMapOf(
            "stats" to "| 📖 | 🗓️ | 📅 | 🔥 |\n|:-:|:-:|:-:|:-:|\n| **${x.today}** | **${x.week}** | **${x.month}** | **${x.streak}** |\n\n${x.reading} · ${x.finished} · ${x.toRead}\n",
            "log" to (if (log.isEmpty()) "*The days you read will be listed here.*\n" else "| Date | Time | Book | Pages | From | To | Minutes | Note |\n|:--|:--|:--|--:|--:|--:|--:|:--|\n" + log.joinToString("\n") { e ->
                "| ${e.date} | ${e.time ?: ""} | ${linked(e.book, true)} | ${e.pages?.takeIf { it > 0 } ?: ""} | ${e.from ?: ""} | ${e.to ?: ""} | ${e.minutes ?: ""} | ${cell(e.note.orEmpty())} |"
            } + "\n"),
            "goals" to "| Year | Books | Pages | Achievements |\n|:--|:--|:--|:--|\n" + ShelfData.years(s, now).joinToString("\n") { y ->
                "| **${y.year}** | ${ShelfData.plural(y.books, "book")}${of(y.books, y.goal)} | ${ShelfData.plural(y.pages, "page")} | " + ShelfData.badges.filter { (if (it.pages) y.pages else y.books) >= it.needed }.joinToString("<br>") { "${it.icon} ${it.name}" } + " |"
            } + "\n",
            "highlights" to Exports.books(s).flatMap { (b, i) -> i.map { b to it.clip } }.sortedByDescending { it.second.createdAt }.take(9).joinToString("\n\n") { (b, c) -> quoted(c, linked(b, false)) }.ifEmpty { "*Your latest highlights will show here.*" } + "\n",
            "updated" to "*Kept up to date by Readync. Last change ${java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale.getDefault()))}. This page is yours to change: move or delete any part, and write wherever you like. Readync only renews its own lists.*",
        )
    }

    /** What goes in a note's `cover`: the address of the book's cover, or the picture put in the vault for it. */
    private fun cover(v: NoteFolder, b: Book, there: MutableSet<String>): String? {
        val key = NotionShelf.coverOf(b)
        if (key.startsWith("https://")) return key
        val base = "cover-" + "%08x".format(key.hashCode())
        there.firstOrNull { it.startsWith("$base.") }?.let { return "[[$it]]" }
        val own = if (key.startsWith("file:")) runCatching { io.github.prithirajn.readync.net.Http.bytes(key) }.getOrNull() else null
        val kind = own?.let(NotionShelf::kind)?.replace("jpeg", "jpg")
        val (bytes, name) = if (own != null && kind != null) own to "$base.$kind" else (NotionShelf.painter?.invoke(NotionArt.cover(b.displayTitle, b.author)) ?: return null) to "$base.png"
        if (!v.write(name, bytes, PICTURES)) return null
        there += name
        return "[[$name]]"
    }

    // ---- all of it ----

    private val turn = java.util.concurrent.locks.ReentrantLock()

    fun push(store: Store, sessions: () -> List<ReadingSession>) {
        // "Send now" during a sync: one at a time, or a note would be made twice.
        if (!turn.tryLock()) return
        try { run(store, sessions) } finally { turn.unlock() }
    }

    private fun run(store: Store, sessions: () -> List<ReadingSession>) {
        val s = store.snapshot
        val v = (Exports.openVault ?: throw Exports.ExportException("Folder access isn't available"))(s.obsidianFolder ?: return)
        val full = on(s); val look = s.takeIf { full }; val started = System.nanoTime(); val sat = if (full) sessions() else emptyList()
        val files = runCatching { v.names() }.getOrElse { throw Exports.ExportException("Couldn't open that folder in your vault; pick it again.") }.toMutableSet()
        val there = files.mapTo(HashSet()) { it.lowercase() }
        val marks = Exports.books(s).associate { (b, i) -> b.document to i }
        val names = json(s, NAMES); val hashes = LinkedHashMap(s.obsidianHashes)
        // A note already made keeps its name; two books of one title get one each.
        val books = (Exports.books(s).map { it.first } + if (full) ShelfData.books(s) else emptyList()).distinctBy { it.document }.sortedBy { it.document !in hashes }
        val taken = HashSet<String>(listOf(PAGE.lowercase(), json(s, KEY).optString("page", PAGE).lowercase()) + names.keys().asSequence().map { names.getString(it).lowercase() })
        for (b in books) if (!names.has(b.document)) {
            val plain = Exports.noteName(b); val stem = plain.removeSuffix(".md")
            val by = b.author?.let { Exports.safeName(it).take(40) }?.takeIf { it.isNotBlank() }
            val name = (sequenceOf(plain) + listOfNotNull(by?.let { "$stem ($it).md" }) + generateSequence(2) { it + 1 }.map { "$stem $it.md" }).first { it.lowercase() !in taken }
            taken += name.lowercase(); names.put(b.document, name)
        }
        var strays: Map<String, String>? = null
        val covers by lazy { runCatching { v.names(PICTURES) }.getOrDefault(emptySet()).toMutableSet() }
        try {
            for (b in books) {
                val had = hashes[b.document]
                if (full && had == GONE) continue
                if ((System.nanoTime() - started) / 1_000_000 > longestMs) break
                val items = marks[b.document].orEmpty()
                var name = names.getString(b.document)
                val cover = if (full) cover(v, b, covers) else null
                val plain = Exports.note(b, items, null, look, cover, sat)
                // Without the bookshelf, as it was before there was one: the notes already there aren't all written again.
                val hash = Integer.toHexString((if (full) plain else Exports.noteBody(b, items) + Exports.noteName(b)).hashCode())
                if (had == hash) continue
                if (full && had != null && name.lowercase() !in there) {
                    // Renamed in Obsidian? Its id is still in it.
                    val known = names.keys().asSequence().map { names.getString(it).lowercase() }.toSet()
                    val all = strays ?: files.filter { it.endsWith(".md", true) && it.lowercase() !in known }.take(100).mapNotNull { f -> v.read(f)?.let { t -> Regex("(?m)^readync_id: *[\"']?(\\w+)").find(t)?.let { m -> m.groupValues[1] to f } } }.toMap().also { strays = it }
                    val now = all[id(b.document)]
                    if (now == null) { hashes[b.document] = GONE; continue }
                    name = now; names.put(b.document, now)
                }
                val old = if (name.lowercase() in there) v.read(name) ?: throw Exports.ExportException("Couldn't read “$name” in that folder.") else null
                if (!v.write(name, Exports.note(b, items, old, look, cover, sat).toByteArray())) throw Exports.ExportException("Couldn't write “$name” in that folder; pick it again.")
                there += name.lowercase(); hashes[b.document] = hash
            }
        } finally {
            store.update { x -> if (x.obsidianFolder != s.obsidianFolder) x else x.copy(obsidianHashes = hashes, extras = x.extras + (NAMES to names.toString())) }
        }
        if (full) pages(store, v, files, there, names, sat)
    }

    private fun pages(store: Store, v: NoteFolder, files: Set<String>, there: MutableSet<String>, names: JSONObject, sessions: List<ReadingSession>) {
        val s = store.snapshot; val o = json(s, KEY); val before = o.toString(); val look = theme(s) ?: return
        fun put(name: String, bytes: ByteArray, sub: String? = null) { if (!v.write(name, bytes, sub)) throw Exports.ExportException("Couldn't write “$name” in that folder; pick it again.") }
        var name0 = o.optString("page", PAGE)
        if (name0.lowercase() !in there && !o.has("gone")) {
            // Renamed in Obsidian? Readync's parts are still in it.
            val notes = names.keys().asSequence().map { names.getString(it).lowercase() }.toSet()
            name0 = files.filter { it.endsWith(".md", true) && it.lowercase() !in notes }.take(100).firstOrNull { f -> v.read(f)?.let { t -> from("updated") in t || from("stats") in t } == true }
                ?: PAGE.also { if (o.has("made")) o.put("gone", true) }
            if (name0 == PAGE) o.remove("page") else o.put("page", name0)
        }
        val page0 = name0; val had0 = page0.lowercase() in there; val again = !o.has("made")
        // The bases: made with the page, and again only while they're as Readync left them.
        val marks = o.optJSONObject("bases") ?: JSONObject().also { o.put("bases", it) }
        for ((name, views) in bases) {
            val text = base(views); val mark = Integer.toHexString(text.hashCode()); val was = marks.optString(name)
            val now = if (name.lowercase() in there) v.read(name) else null
            if (now == null && (was.isEmpty() || again && !had0) || now != null && was != mark && Integer.toHexString(now.hashCode()) == was) put(name, text.toByteArray())
            marks.put(name, mark)
        }
        val x = texts(s, sessions, { b -> names.optString(b.document).removeSuffix(".md").takeIf { it.isNotEmpty() && s.obsidianHashes[b.document].let { h -> h != null && h != GONE } } })
        val old = if (had0) v.read(page0) else null
        val text = when {
            // A note of your own by that name: the bookshelf goes under it.
            old != null -> if (again && from("updated") !in old && from("stats") !in old) old.trimEnd() + "\n\n" + page(x) else old
            !again -> null // You deleted the page.
            else -> page(x)
        }
        o.put("made", true)
        // Drawn while the page shows it, or while its file is still there (you may have put it on a page of your own).
        val had = o.optJSONObject("pics") ?: JSONObject().also { o.put("pics", it) }
        val drawn = runCatching { v.names(PICTURES) }.getOrDefault(emptySet())
        var drew = false
        for ((k, pic) in ShelfData.pictures(s, sessions, look) + ("banner" to ShelfData.shelf(s, look))) {
            val here = file(k) in drawn
            if (!here && (text == null || file(k) !in text) || here && had.optString(k) == pic.stamp) continue
            put(file(k), NotionShelf.painter?.invoke(pic) ?: continue, PICTURES)
            had.put(k, pic.stamp); drew = true
        }
        if (text != null) refreshed(text, x, drew).let { if (it != old) put(page0, it.toByteArray()) }
        if (o.toString() != before) store.update { if (KEY in it.extras) it.copy(extras = it.extras + (KEY to o.put("theme", theme(it)?.id ?: look.id).toString())) else it }
    }
}
