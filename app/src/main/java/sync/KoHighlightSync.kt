package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.Pending
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.source.KoFile
import io.github.prithirajn.readync.source.KoPosition
import io.github.prithirajn.readync.source.MoonReaderClient
import io.github.prithirajn.readync.trackers.Trackers

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("(^|/)(wallabag|news)(/|$)")
private val RX_2 = Regex("\\.(x?html?|mht|mhtml)(\\.sdr)?$")
private val RX_3 = Regex("\\s+")

/**
 * KOReader highlights (from its sync plugins' files) put on the books they're from. A file named
 * by KOReader's document ID goes to the book with that ID (its own, a merged copy's, or a KOSync
 * document linked to it); one named after the book's file goes by title and author, then is
 * remembered. A highlight the book already has (the same passage from CrossPoint, say) isn't
 * added twice. Highlights edited in KOReader are updated, deleted ones go. A book that isn't here
 * but whose name is known is added with its highlights, held back from trackers until you turn it
 * on; files that can't be named are listed so you can see them.
 */
object KoHighlightSync {

    data class Result(val snapshot: Snapshot, val added: Int, val books: Int, val unmatched: List<String>, val unmatchedPaths: List<String> = emptyList(), val created: Int = 0,
        /** Files that brought something new (a highlight). */
        val changedPaths: List<String> = emptyList())

    /**
     * The IDs a file's book can have: KOReader's own (by content), and the one "Filename" matching
     * gives, from the book's exact file name when known.
     */
    internal fun idsOf(f: KoFile): List<String> =
        listOfNotNull(f.documentId, f.fileName?.let { KoPlacement.fileId(it) }).distinct()

    /** The book here that KOReader document [id] is: the book itself, a copy of it, or its KOSync document. Null when none. */
    fun bookFor(s: Snapshot, id: String): Book? {
        s.books[id]?.let { return it }
        s.books.values.firstOrNull { id in it.aliases }?.let { return it }
        s.koSameAs[id]?.let { d -> s.books[d]?.let { return it } }
        s.kosyncIds.entries.firstOrNull { id in it.value }?.let { e -> s.books[e.key]?.let { return it } }
        s.koHlDocs.entries.firstOrNull { it.key.contains(id) }?.let { e -> s.books[e.value]?.let { return it } }
        return null
    }

    /**
     * The book whose story a web novel's EPUB links to (the same story downloaded again, with new
     * chapters, is a new file to KOReader: a new ID, the same book).
     */
    internal fun byStory(s: Snapshot, ids: List<String>): Book? {
        val link = ids.firstNotNullOfOrNull { s.koStoryLinks[it]?.substringBefore('\t')?.takeIf { l -> l.isNotBlank() } } ?: return null
        val want = io.github.prithirajn.readync.source.WebNovels.canonical(link) ?: return null
        val doc = s.webNovels.entries.firstOrNull { io.github.prithirajn.readync.source.WebNovels.canonical(it.value.url) == want }?.key ?: return null
        return s.books[doc]
    }

    /** Whether a KOReader file's name is [b]'s: its title, and its author when the name has one. */
    internal fun isFor(fileName: String, b: Book): Boolean = b.title != null && MoonReaderClient.guesses(fileName).any { (t, a) ->
        if (a != null) Matcher.sameBookStrict(tidyTitle(t), a, b.title, b.author) else Matcher.sameBook(tidyTitle(t), null, b.title, null)
    }

    /** The book a file is for, or null. */
    internal fun match(s: Snapshot, f: KoFile): Book? {
        s.koHlDocs[f.path]?.let { d -> s.books[d]?.let { return it } }
        for (id in idsOf(f)) {
            s.books[id]?.let { return it }
            s.books.values.firstOrNull { id in it.aliases }?.let { return it }
            s.koSameAs[id]?.let { d -> s.books[d]?.let { return it } }
            s.kosyncIds.entries.firstOrNull { id in it.value }?.let { e -> s.books[e.key]?.let { return it } }
        }
        byStory(s, idsOf(f))?.let { return it }
        val name = f.bookName ?: idsOf(f).firstNotNullOfOrNull { titleOf(s, it) }?.let { (t, a) -> if (a != null) "$t - $a" else t } ?: return null
        // Also one merged into another book here: the merge keeps the old ID as that book's.
        bookFor(s, ORIGIN + ":" + Integer.toHexString(name.lowercase().hashCode()))?.let { return it }
        val books = s.books.values.filter { it.title != null }
        for ((title, author) in MoonReaderClient.guesses(name).map { (t, a) -> tidyTitle(t) to a }) {
            val hits = books.filter { Matcher.sameBook(title, author, it.title!!, it.author) }
            (hits.firstOrNull { it.origin == null } ?: hits.firstOrNull())?.let { return it }
        }
        return null
    }

    private fun textKey(t: String) = t.lowercase().filter { it.isLetterOrDigit() }.take(120)

    /**
     * A web article rather than a book: saved by KOReader's Wallabag plugin ("[w-id_123] Title",
     * its wallabag folder) or News downloader (its news folder), or a saved web page.
     */
    internal fun isArticle(f: KoFile): Boolean {
        val path = f.path.lowercase().replace('\\', '/')
        val names = listOfNotNull(f.fileName, f.bookName, f.title, path.substringAfterLast('/')).map { it.lowercase() }
        val name = names.first()
        return names.any { it.startsWith("[w-id_") } || RX_1.containsMatchIn(path.substringBeforeLast('/', "")) ||
            RX_2.containsMatchIn(name)
    }

    const val ORIGIN = "koreader"

    private val hex32 = Regex("[0-9a-f]{32}")

    /** "Seven Year Slip, The" -> "The Seven Year Slip". */
    internal fun tidyTitle(t: String): String {
        val m = Regex("""^(.*),\s*(The|A|An)$""", RegexOption.IGNORE_CASE).find(t.trim()) ?: return t.trim()
        return m.groupValues[2] + " " + m.groupValues[1].trim()
    }

    /** A KOReader book's title and author, known from its EPUB or sidecar here. */
    fun titleOf(s: Snapshot, documentId: String?): Pair<String, String?>? {
        val v = documentId?.let { s.koTitles[it] } ?: return null
        val title = v.substringBefore('\t').trim().takeIf { it.isNotEmpty() } ?: return null
        return title to v.substringAfter('\t', "").trim().takeIf { it.isNotEmpty() }
    }

    /** What to call a file that matched no book: its title when known, else null (only its ID is). */
    fun nameOf(s: Snapshot, documentIdOrName: String): String? =
        if (hex32.matches(documentIdOrName)) titleOf(s, documentIdOrName)?.first else documentIdOrName

    /** Books read in KOReader (positions from AnnotationSync) brought in, and titles given to books that have none. */
    data class Moved(val snapshot: Snapshot, val moved: Int, val added: Int, val unmatchedPaths: List<String>,
        /** Positions read but not taken, and why (for the sync log). */
        val notes: List<String> = emptyList(),
        /** Position files that moved a book on. */
        val changedPaths: List<String> = emptyList(),
        /** KOReader's exact place (XPointer) with its percentage, for each book a position moved on. */
        val places: Map<String, Pair<String, Double>> = emptyMap(),
        /** The KOReader file's own id (partial MD5) for each of [places]. */
        val placeFiles: Map<String, String> = emptyMap())

    /**
     * Where KOReader is in each book. A book already here (by document ID, a linked KOSync
     * document, or its file name) moves ahead when KOReader is further along and newer, and goes
     * to your trackers like any other change. One that isn't here is added when its title is known
     * (its EPUB or sidecar is in KOReader's folder on this device, or the file is named after the
     * book), following "Auto-sync new books". Books here without a title get KOReader's.
     */
    fun applyPositions(s: Snapshot, positions: List<KoPosition>, now: Long = System.currentTimeMillis()): Moved {
        val books = HashMap(s.books)
        val pending = HashMap(s.pending)
        val links = HashMap(s.links)
        val pagesOf = HashMap(s.koPages)
        var moved = 0
        var added = 0
        val unmatched = ArrayList<String>()
        val notes = ArrayList<String>()
        val changedPaths = ArrayList<String>()
        val places = HashMap<String, Pair<String, Double>>()
        val placeFiles = HashMap<String, String>()
        val sameAs = HashMap(s.koSameAs)
        /** KOReader's page count for the book, from where it is (page 592 at 98.2% -> 603). */
        fun learnPages(doc: String, p: KoPosition) {
            val page = p.page ?: return
            if (p.percentage < 0.05) return
            pagesOf[doc] = Math.round(page / p.percentage).toInt().coerceAtLeast(page)
        }
        fun queue(doc: String) {
            for (t in Trackers.all) {
                val svc = s.service(t.id)
                if (!svc.linked || !svc.enabled) continue
                val key = Link.key(t.id, doc)
                if (links[key]?.source == LinkSource.NONE) continue
                pending[key] = pending[key]?.copy(tries = 0) ?: Pending(t.id, doc, now)
            }
        }
        // Untitled books (a CrossPoint document with no title) named from KOReader's copy.
        for ((doc, b) in s.books) {
            if (b.title != null) continue
            titleOf(s, doc)?.let { (t, a) -> books[doc] = b.copy(title = tidyTitle(t), author = b.author ?: a) }
        }
        for (p in positions) {
            val asFile = KoFile(p.path, p.documentId, p.bookName, emptyList(), fileName = p.fileName)
            val b = match(s.copy(books = books), asFile)
            if (b != null) learnPages(b.document, p)
            if (b != null) for (id in idsOf(asFile)) if (id != b.document && id !in b.aliases && hex32.matches(id)) sameAs[id] = b.document
            if (b != null) {
                val differs = kotlin.math.abs(p.percentage - b.percentage) > 0.0005
                // Further on and dated only a little before (a device's clock a few hours off): taken too (11 Dec).
                val ahead = differs && (p.timestamp > b.timestamp || (p.percentage > b.percentage + 0.005 && p.timestamp > b.timestamp - CLOCK_SLACK_S))
                if (!ahead) {
                    if (kotlin.math.abs(p.percentage - b.percentage) > 0.005) notes += "${b.title ?: b.document}: KOReader's place (${pc(p.percentage)}, ${p.device ?: "a device"}, dated ${day(p.timestamp)}) is older than the one here (${pc(b.percentage)}, ${day(b.timestamp)}), so it was left"
                    continue
                }
                val done = p.percentage >= 0.995
                val nowFinished = done && b.status != ReadStatus.FINISHED
                // A web novel downloaded again with new chapters: further on, yet a lower percentage of a longer
                // book. Its page count grows to match, so the pages you've read never fall.
                // (A new ID for a book KOReader already had under another one, not a first look at it.)
                val hadCopy = hex32.matches(b.document) || b.document in s.koSameAs.values
                val newCopy = hadCopy && idsOf(asFile).any { it != b.document && it !in b.aliases && it !in s.koSameAs }
                val longer = newCopy && s.webNovels.containsKey(b.document) && p.percentage < b.percentage - 0.01 && p.percentage > 0.01
                p.xpointer?.let { places[b.document] = it to p.percentage; p.documentId?.let { id -> placeFiles[b.document] = id } }
                books[b.document] = b.copy(
                    percentage = p.percentage, timestamp = p.timestamp, currentPage = null,
                    pageCount = if (longer && b.pageCount != null) Math.round(b.pageCount * b.percentage / p.percentage).toInt() else b.pageCount,
                    status = when {
                        longer && b.status == ReadStatus.FINISHED -> ReadStatus.READING
                        nowFinished -> ReadStatus.FINISHED
                        b.status == null || b.status == ReadStatus.TO_READ || b.status == ReadStatus.PAUSED -> ReadStatus.READING
                        else -> b.status
                    },
                    finishedAt = if (nowFinished) p.timestamp else b.finishedAt,
                    startedAt = b.startedAt ?: p.timestamp,
                )
                moved++
                changedPaths += p.path
                if (!b.held) queue(b.document)
                continue
            }
            if (p.percentage <= 0.0) continue
            val ids = idsOf(asFile)
            val named = ids.firstNotNullOfOrNull { titleOf(s, it) }
                ?: p.bookName?.let { n -> MoonReaderClient.guesses(n).firstOrNull()?.let { (t, a) -> t to a } }
            if (named == null) { unmatched += p.path; notes += "KOReader: ${p.path.substringAfterLast('/')} (${pc(p.percentage)}) is for a book that isn't here and whose title isn't known; AnnotationSync's \u201CUse filename instead of hash\u201D names it"; continue }
            // Kept under the ID a reader would sync it by (content, else file name), so the same book from CrossPoint joins it.
            val doc = ids.firstOrNull() ?: (ORIGIN + ":" + Integer.toHexString(p.bookName!!.lowercase().hashCode()))
            if (BookEditor.mergedInto(books, doc) != null || s.removedBooks[doc]?.let { p.percentage <= it + 0.001 } == true) continue
            learnPages(doc, p)
            val done = p.percentage >= 0.995
            books[doc] = Book(
                document = doc,
                title = tidyTitle(named.first),
                author = named.second,
                percentage = p.percentage,
                status = if (done) ReadStatus.FINISHED else ReadStatus.READING,
                timestamp = p.timestamp,
                origin = ORIGIN,
                startedAt = p.timestamp,
                finishedAt = if (done) p.timestamp else null,
            )
            added++
            if (s.settings.autoEnableNewBooks) queue(doc)
            else for (t in Trackers.all) {
                val key = Link.key(t.id, doc)
                if (links[key] == null) links[key] = Link(t.id, doc, null, source = LinkSource.NONE, note = "Not synced")
            }
        }
        return Moved(s.copy(books = books, pending = pending, links = links, koPages = pagesOf, koSameAs = sameAs), moved, added, unmatched, notes, changedPaths, places, placeFiles)
    }

    /** How far a device's clock may be behind and its further-on place still be taken. */
    const val CLOCK_SLACK_S = 6 * 3600L
    private fun pc(p: Double) = "${Math.round(p * 1000) / 10.0}%"
    private fun day(sec: Long) = java.time.format.DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochSecond(sec))

    /** A note KOReader keeps on a bookmark (no passage): kept here, not sent to trackers as a quote. */
    fun isNote(id: String) = id.startsWith("ko:") && id.substringAfterLast(':').startsWith("n")

    /**
     * Where KOReader's page [pageno] is in the book (0–1), from how many pages KOReader lays it out
     * in ([pages]). Null when either isn't known.
     */
    internal fun placeOf(pageno: Int?, pages: Int?): Double? {
        if (pageno == null || pages == null || pages <= 0) return null
        return (pageno.toDouble() / pages).coerceIn(0.0, 1.0)
    }

    fun apply(s: Snapshot, files: List<KoFile>): Result {
        // KOnnotation's presets, to name highlights ("felt › lol").
        val presets = io.github.prithirajn.readync.source.KoLabels.fromExtras(s.extras)
        val defaultPreset = s.extras[io.github.prithirajn.readync.source.KoLabels.EXTRA_DEFAULT]
        val pencilText = s.extras
        // New handwritten notes are kept here (sent nowhere) until you mark one to send.
        val keepHere = HashSet<String>()
        val clips = ArrayList(s.koClips)
        val docs = HashMap(s.koHlDocs)
        val pagesOf = HashMap(s.koPages)
        val unmatched = ArrayList<String>()
        val unmatchedPaths = ArrayList<String>()
        // Books known only by their ID: a few of their highlights, to show them and guess the book from.
        val unnamed = HashMap<String, String>()
        val sameAs = HashMap(s.koSameAs)
        val changed = ArrayList<String>()
        var added = 0
        val touched = HashSet<String>()
        val books = HashMap(s.books)
        val marks = HashMap(s.koBookmarks)
        var created = 0
        for (f in files) {
            var b = match(s.copy(koHlDocs = docs, books = books), f)
            // A web article read in KOReader (its Wallabag or News downloader): not a book, so not made
            // into one, nor listed as unmatched. One you added here yourself still gets its highlights.
            if (b == null && isArticle(f)) continue
            // Not here, but named (from its EPUB, KOReader's file, the file's own name, or names you gave):
            // added with its highlights, held back from trackers until you turn it on (where you are isn't known).
            if (b == null && f.annotations.any { !it.bookmark }) {
                // A name for sure only: a known title, or the book's exact file name (not HighlightSync's altered one,
                // which may be a book here under another title; that waits to be matched).
                val named = idsOf(f).firstNotNullOfOrNull { titleOf(s, it) }
                    ?: f.fileName?.let { n -> MoonReaderClient.guesses(n).firstOrNull() }
                val doc = idsOf(f).firstOrNull() ?: f.fileName?.let { ORIGIN + ":" + Integer.toHexString(it.lowercase().hashCode()) }
                if (named != null && doc != null && BookEditor.mergedInto(books, doc) == null && !s.removedBooks.containsKey(doc)) {
                    val last = f.annotations.maxOfOrNull { it.updatedAt ?: it.createdAt }?.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000)
                    val first = f.annotations.minOfOrNull { it.createdAt }?.takeIf { it > 0 }
                    b = Book(
                        document = doc, title = tidyTitle(named.first), author = named.second,
                        percentage = 0.0, status = ReadStatus.PAUSED, timestamp = last,
                        origin = ORIGIN, startedAt = first, held = true, reviewAsked = true,
                    )
                    books[doc] = b
                    created++
                }
            }
            if (b == null) {
                if (f.annotations.isNotEmpty()) unmatched += (f.bookName ?: f.documentId ?: f.path.substringAfterLast('/'))
                val id = f.bookName ?: f.documentId
                if (id != null && hex32.matches(id) && titleOf(s, id) == null) {
                    val texts = f.annotations.filter { !it.bookmark }.map { it.text.trim().replace(RX_3, " ") }.filter { it.length >= 25 }
                    val picks = (texts.filter { it.length in 60..400 }.ifEmpty { texts }).sortedByDescending { it.length.coerceAtMost(220) }.take(6)
                    val n = f.annotations.count { !it.bookmark } + (unnamed[id]?.substringBefore('\u001F')?.toIntOrNull() ?: 0)
                    unnamed[id] = (listOf(n.toString()) + picks).joinToString("\u001F")
                }
                unmatchedPaths += f.path
                continue
            }
            docs[f.path] = b.document
            // The rating and review on KOReader's book status page (20 Dec, asked by a user): taken
            // only where the book has none here, so one given in Readync is never replaced. They go
            // to the trackers like any other.
            if ((f.rating != null && b.rating == null) || (f.review != null && b.review.isNullOrBlank())) {
                val nb = b.copy(rating = b.rating ?: f.rating, review = b.review?.takeIf { it.isNotBlank() } ?: f.review)
                books[b.document] = nb
                b = nb
            }
            // Its page bookmarks, as the file has them now (several files for one book: all of them).
            val others = docs.filter { it.value == b.document && it.key != f.path }.keys
            marks[b.document] = (f.bookmarks + (if (others.isEmpty()) emptyList() else (s.koBookmarks[b.document] ?: emptyList()))).distinctBy { it.page }
            // Another copy of a book here (a web novel downloaded again): its ID remembered, so its position finds the book too.
            for (id in idsOf(f)) if (id != b.document && id !in b.aliases && hex32.matches(id)) sameAs[id] = b.document
            f.pages?.let { pagesOf[b.document] = it }
            val pages = pagesOf[b.document]
            val prefix = "ko:" + Integer.toHexString(f.path.lowercase().hashCode()) + ":"
            val before = clips.filter { it.id.startsWith(prefix) }.associateBy { it.id }
            clips.removeAll { it.id.startsWith(prefix) }
            // Passages the book already has from elsewhere (CrossPoint, Moon+, paper…): not added again.
            val elsewhere = ((s.cpClips + s.paperClips + s.kindleClips + s.libbyClips + s.hooplaClips + s.everandClips + s.moonClips + s.historyClips)
                .filter { it.document == b.document } + clips.filter { it.document == b.document && !it.id.startsWith(prefix) })
                .map { textKey(it.text) }.toHashSet()
            for (a in f.annotations) {
                if (!a.bookmark && textKey(a.text) in elsewhere) continue
                val id = prefix + (if (a.bookmark) "n" else "") + Integer.toHexString(a.key.hashCode())
                val old = before[id]
                clips += Clipping(
                    id = id, document = b.document, text = a.text, note = a.note, chapter = a.chapter,
                    createdAt = a.createdAt.takeIf { it > 0 } ?: old?.createdAt ?: (System.currentTimeMillis() / 1000),
                    // Its own place in the book, from KOReader's page; the print page is worked out from it when sending.
                    spine = a.spine, percent = placeOf(a.pageno, pages) ?: old?.percent, page = old?.page,
                    tag = a.label ?: io.github.prithirajn.readync.source.KoLabels.tagOf(presets, f.labelPreset, defaultPreset, a.drawer, a.color),
                    sticker = a.sticker,
                    drawer = a.drawer, color = a.color,
                    // The plugin's look for its category, and its margin symbol, from the book's preset.
                    mask = a.drawer?.let { d -> presets[f.labelPreset ?: defaultPreset]?.types?.get(d)?.mask },
                    mark = a.drawer?.let { d -> presets[f.labelPreset ?: defaultPreset]?.types?.get(d)?.icon },
                )
                if (old == null) { added++; changed += f.path }
            }
            // Pencil's handwritten notes: each with its picture, its words once read off it, kept here (not sent) until you choose.
            for (n in f.pencil) {
                val id = io.github.prithirajn.readync.source.KoPencil.clipId(f.path, n.id)
                val old = before[id]
                val words = pencilText["pencil.text.$id"]?.takeIf { it.isNotBlank() }
                clips += Clipping(
                    id = id, document = b.document,
                    text = words ?: if (n.highlighter) "Marked by hand" else "Handwritten note",
                    note = null, chapter = old?.chapter,
                    createdAt = n.time.takeIf { it > 0 } ?: old?.createdAt ?: (System.currentTimeMillis() / 1000),
                    spine = n.spine, percent = placeOf(n.page, pages) ?: old?.percent, page = old?.page,
                    tag = "Handwritten",
                )
                if (old == null) { added++; changed += f.path }
                if (id !in s.clipChecked) keepHere += id
            }
            touched += b.document
        }
        return Result(s.copy(clipChecked = if (keepHere.isEmpty()) s.clipChecked else s.clipChecked + keepHere.associateWith { "skip" }, extras = if (keepHere.isEmpty()) s.extras else s.extras + keepHere.associate { "pencil.held.$it" to "auto" }, books = books, koClips = clips, koHlDocs = docs, koBookmarks = marks, koHlUnmatched = unmatched.distinct(), koPages = pagesOf, koUnnamed = unnamed, koSameAs = sameAs), added, touched.size, unmatched.distinct(), unmatchedPaths, created, changed.distinct())
    }
}
