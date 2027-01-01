package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.finishDay
import io.github.prithirajn.readync.source.CrossPointClient.ReadingSession
import io.github.prithirajn.readync.sync.NotionArt.Theme
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/**
 * What the live bookshelf shows, worked out from your books once and shown the same way in Notion
 * ([NotionShelf]) and Obsidian ([ObsidianShelf]): the numbers, the days, the read-throughs, the years and the pictures.
 */
object ShelfData {
    internal fun day(sec: Long): LocalDate = java.time.Instant.ofEpochSecond(sec).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    internal fun bar(percent: Int): String = (percent.coerceIn(0, 100) / 10).let { "▰".repeat(it) + "▱".repeat(10 - it) + " ${percent.coerceIn(0, 100)}%" }
    internal fun stars(r: Double): String = "★".repeat(r.toInt()) + if (r - r.toInt() >= 0.25) "½" else ""
    internal fun n(x: Int): String = String.format(Locale.US, "%,d", x)
    internal fun plural(k: Int, one: String) = "${n(k)} $one" + if (k == 1) "" else "s"

    /** Every book in your library, the ones you're reading first, then the latest finished. */
    internal fun books(s: Snapshot): List<Book> = s.books.values.filter { !it.title.isNullOrBlank() && it.status != null }
        .sortedWith(compareBy<Book> { when (it.status) { ReadStatus.READING -> 0; ReadStatus.FINISHED -> 1; ReadStatus.PAUSED -> 2; ReadStatus.TO_READ -> 3; else -> 4 } }.thenByDescending { it.finishDay ?: it.timestamp }.thenBy { it.document })

    internal fun status(b: Book): String = when (b.status) { ReadStatus.TO_READ -> "To read"; ReadStatus.FINISHED -> "Finished"; ReadStatus.PAUSED -> "Paused"; ReadStatus.DNF -> "Did not finish"; else -> "Reading" }
    internal fun format(b: Book): String? = when (b.format) { "physical" -> "Print"; "ebook" -> "Ebook"; "audiobook" -> "Audiobook"; else -> null }
    /** Its own name, without the series, writer or file details some titles come with: those have their own places. */
    internal fun title(b: Book): String = NotionArt.plain(b.displayTitle)

    /** The series a book is in, and its number there. */
    internal fun series(s: Snapshot, b: Book): Pair<String, Double?>? {
        val f = s.facts[b.document]
        f?.series?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
            val at = f.seriesNumber?.toDoubleOrNull()
            // A book on its own that a site lists as a series of the same name isn't one.
            if (at == null && name.equals(title(b), true) && s.facts.count { (d, x) -> d in s.books && x.series?.trim().equals(name, true) } < 2) return null
            return name to at
        }
        val line = QuoteCardText.seriesOf(b.displayTitle) ?: return null
        val name = line.substringBeforeLast(" · Book ", "").trim().ifEmpty { return null }
        return name to line.substringAfterLast("Book ").trim().toDoubleOrNull()
    }
    internal fun genres(s: Snapshot, b: Book): List<String> = s.facts[b.document]?.genres.orEmpty().map(::genre).filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(4)
    /** As it's written: no picture in front, and names that aren't plain words in their own capitals. */
    internal fun genre(g: String): String = g.replace(",", " ").dropWhile { !it.isLetterOrDigit() }.replace(Regex("\\s+"), " ").trim().take(90)
        .split(' ').joinToString(" ") { w -> spelled[w.lowercase()] ?: w }
    private val spelled = listOf("LGBTQIA+", "LGBTQ+", "LGBTQ", "LGBT", "LitRPG", "GameLit", "YA", "BL", "GL", "BIPOC").associateBy { it.lowercase() }

    /** Its writers: "Ann Leckie, Yoon Ha Lee" is two, "Tolkien, J. R. R." one, J. R. R. Tolkien. */
    internal fun authors(b: Book): List<String> {
        val a = b.author?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val parts = a.split(Regex("\\s*[;&]\\s*| and ")).flatMap { p -> p.split(Regex("\\s*,\\s*")).let { c -> if (c.size > 1 && c.all { ' ' in it.trim() }) c else listOf(p) } }
        return parts.map { it.trim().trim(',').let(::straight) }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(5)
    }

    /** "Bahadur, Bhoot" the way it's said; "Sammy Davis, Jr." as it is. */
    private fun straight(a: String): String {
        val p = a.split(','); if (p.size != 2) return a
        val (last, first) = p.map { it.trim() }
        return if (last.isEmpty() || first.isEmpty() || first.trimEnd('.').lowercase() in setOf("jr", "sr", "ii", "iii", "iv", "phd", "md", "m.d", "ph.d", "esq")) a else "$first $last"
    }

    /** When a book you're waiting for comes out, if Readync's release calendar has it. */
    internal fun release(s: Snapshot, b: Book): LocalDate? {
        if (b.status != ReadStatus.TO_READ || s.releases.isEmpty()) return null
        val t = Matcher.baseTitle(b.displayTitle).ifEmpty { return null }
        return s.releases.values.filter { it.date != null && Matcher.baseTitle(it.title) == t }.minByOrNull { it.date!! }?.date?.let(::day)
    }

    internal fun finishedIn(books: List<Book>, year: Int) = books.count { it.status == ReadStatus.FINISHED && it.finishDay?.let { d -> day(d).year == year } == true }

    /** Pages by day, with today's as they are now. */
    internal fun pages(s: Snapshot, now: Long): Map<LocalDate, Int> {
        val today = day(now / 1000)
        val all = Shelves.allDays(s).entries.mapNotNull { (d, p) -> runCatching { LocalDate.parse(d) }.getOrNull()?.takeIf { !it.isAfter(today) }?.let { it to p } }.toMap()
        return all + (today to maxOf(runCatching { Shelves.todayPages(s, now) }.getOrNull() ?: 0, all[today] ?: 0))
    }

    /** Days in a row, every book counted. */
    private fun streak(whole: Snapshot, now: Long) = Shelves.streak(whole, runCatching { Shelves.todayPages(whole, now) }.getOrNull(), now)

    /** The numbers in the page's first box. */
    internal class Stats(val today: String, val week: String, val month: String, val streak: String, val reading: String, val finished: String, val toRead: String)
    internal fun stats(whole: Snapshot, now: Long = System.currentTimeMillis()): Stats {
        val s = whole.counted()
        val p = pages(s, now); val today = day(now / 1000); val live = p[today] ?: 0; val b = books(s)
        fun count(st: ReadStatus) = n(b.count { it.status == st })
        return Stats("${plural(live, "page")} today", "${plural((0L..6L).sumOf { p[today.minusDays(it)] ?: 0 }, "page")} this week", "${plural(Shelves.pagesThisMonth(s, live, now), "page")} this month",
            "${plural(streak(whole, now), "day")} in a row", "📖 Reading: ${count(ReadStatus.READING)}", "⭐ Finished: ${count(ReadStatus.FINISHED)}", "📭 To read: ${count(ReadStatus.TO_READ)}")
    }

    /** A time you sat down with a book ([at], [zone]: when), or a day you read it where only the day is known. */
    internal class Entry(val book: Book, val date: LocalDate, val pages: Int?, val from: Int?, val to: Int?, val minutes: Int?, val note: String?, val at: Long? = null, val offsetMin: Int = 0) {
        /** The day's first is known by the day alone: what was a row for the whole day becomes the first sitting once those are known. */
        fun id(first: Boolean) = "$date|${book.document}" + if (first || at == null) "" else "|$at"
        private val zone get() = java.time.ZoneOffset.ofTotalSeconds(offsetMin.coerceIn(-1080, 1080) * 60)
        val time: String? get() = at?.let { java.time.Instant.ofEpochSecond(it).atOffset(zone).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) }
        val whenIso: String get() = at?.let { java.time.Instant.ofEpochSecond(it).atOffset(zone).format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME) } ?: date.toString()
    }

    /** The log, newest first: a line for each sitting where your reader measured them, a line for the day everywhere else. Your notes of a day go on its last line. */
    internal fun log(s: Snapshot, sessions: List<ReadingSession>, today: LocalDate, back: Long): List<Entry> {
        val first = today.minusDays(back)
        val notes = Journal.all(s).filter { it.second.at > 0 }.groupBy { (b, j) -> b.document to day(j.at) }.mapValues { (_, l) -> l.sortedBy { it.second.at }.joinToString("\n") { it.second.shown } }
        val byDoc = HashMap<String, String>().also { m -> for (b in s.books.values) { m[b.document] = b.document; b.aliases.forEach { m.putIfAbsent(it, b.document) } } }
        // A book opened for a moment isn't a sitting.
        val sat = sessions.filter { it.secs >= ReadingLog.MIN_SITTING_SECS && it.document in byDoc }.groupBy { byDoc.getValue(it.document) to io.github.prithirajn.readync.source.SessionLog.localDay(it) }
        val totals = Shelves.allDays(s)
        /** [pages] over the sittings [l], by how long each was. */
        fun share(pages: Int, l: List<ReadingSession>): Map<ReadingSession, Int> {
            val all = l.sumOf { it.secs.toLong() }.coerceAtLeast(1); var secs = 0L; var given = 0
            return l.associateWith { x -> secs += x.secs; val upTo = Math.round(pages.toDouble() * secs / all).toInt(); (upTo - given).also { given = upTo } }
        }
        val read = ReadingLog.timeline(s.books.values, s.readingDays, sessions).filter { !it.date.isBefore(first) && !it.date.isAfter(today) }.flatMap { d ->
            // The day's pages that no book is known for go to the sittings without any.
            val bare = d.entries.filter { it.pages == null }.flatMap { sat[it.document to d.date].orEmpty() }.filter { it.toBp <= 0 }
            val spare = share(maxOf(0, (totals[d.date.toString()] ?: 0) - d.entries.sumOf { it.pages ?: 0 }).takeIf { d.entries.none { e -> e.pages == null && sat[e.document to d.date].orEmpty().any { it.toBp > 0 } } } ?: 0, bare)
            d.entries.flatMap { e ->
                val b = s.books[e.document] ?: return@flatMap emptyList()
                if ((e.pages ?: 0) <= 0 && (e.minutes ?: 0) <= 0) return@flatMap emptyList()
                val count = b.pageCount?.takeIf { it > 0 }; val note = notes[b.document to d.date]
                val mine = sat[b.document to d.date].orEmpty().sortedBy { it.start }
                val each = e.pages?.let { share(it, mine) } ?: spare
                if (mine.isNotEmpty()) return@flatMap mine.mapIndexed { i, x ->
                    fun page(bp: Int) = count?.takeIf { x.toBp > 0 }?.let { Math.round(bp / 10_000.0 * it).toInt() }
                    val from = page(x.fromBp); val to = page(x.toBp)
                    // Where it wasn't measured page by page, the day's pages are shared by time.
                    Entry(b, d.date, if (from != null && to != null) maxOf(0, to - from) else each[x]?.takeIf { it > 0 }, from, to, Math.round(x.secs / 60.0).toInt(), note.takeIf { i == mine.lastIndex }, x.start, x.offsetMin)
                }.reversed()
                fun page(pct: Int?) = pct?.let { p -> count?.let { Math.round(p / 100.0 * it).toInt() } }
                val to = page(e.toPct); val from = page(e.fromPct) ?: to?.let { t -> e.pages?.let { maxOf(0, t - it) } }
                listOf(Entry(b, d.date, e.pages ?: if (to != null && from != null && to > from) to - from else null, from, to, e.minutes, note))
            }
        }
        val had = read.map { it.book.document to it.date }.toSet()
        // A day you only wrote about it.
        val wrote = notes.keys.filter { it !in had && !it.second.isBefore(first) && !it.second.isAfter(today) }.mapNotNull { k -> s.books[k.first]?.let { Entry(it, k.second, null, null, null, null, notes[k]) } }
        return (read + wrote).sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.at ?: 0L })
    }
    /** Each line of [log] with what its row is known by. */
    internal fun rows(log: List<Entry>): List<Pair<String, Entry>> {
        val firsts = log.filter { it.at != null }.groupBy { it.book.document to it.date }.mapValues { (_, l) -> l.minOf { it.at!! } }
        return log.map { it.id(it.at == firsts[it.book.document to it.date]) to it }
    }

    /** "6 h 20 min in 14 sittings"; without the sittings where only days are known. */
    internal fun time(s: Snapshot, b: Book, sessions: List<ReadingSession>): String? {
        val t = ReadingLog.bookTime(sessions, setOf(b.document) + b.aliases, b.pageCount, b.percentage, b.status == ReadStatus.FINISHED, s.readingDays[b.document]) ?: return null
        val m = (t.seconds / 60).toInt(); if (m < 1) return null
        return (if (t.estimated) "about " else "") + (if (m < 60) "$m min" else "${n(m / 60)} h" + if (m % 60 > 0) " ${m % 60} min" else "") + if (t.sessions > 0) " in ${plural(t.sessions, "sitting")}" else " over ${plural(t.daysRead, "day")}"
    }

    /** What other readers say a book is like. */
    internal class Feel(val rating: Double?, val pace: String?, val moods: List<String>, val tropes: List<String>, val warnings: List<String>)
    internal fun feel(s: Snapshot, b: Book): Feel {
        val f = s.facts[b.document]
        fun tidy(l: List<String>, most: Int) = l.map { it.trim().replace(",", " ").take(90).replaceFirstChar { c -> c.uppercase() } }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(most)
        return Feel(f?.rating?.takeIf { it > 0 }?.let { Math.round(it * 100) / 100.0 }, f?.pace?.replace(Regex("(?i)-?\\s*paced$"), "")?.trim()?.takeIf { it.isNotEmpty() }?.replaceFirstChar { it.uppercase() }, tidy(f?.moods.orEmpty(), 8), tidy(f?.tropes.orEmpty(), 8), tidy(f?.graphic.orEmpty() + f?.warnings.orEmpty(), 15))
    }

    /** A time through a book. A reread is one of its own, so the last one stays as it was. */
    internal class Through(val id: String, val book: Book, val started: LocalDate?, val finished: LocalDate?, val year: Int?)
    internal fun history(s: Snapshot): List<Through> = books(s).filter { it.status != ReadStatus.TO_READ }.map { b ->
        val end = b.finishDay?.takeIf { b.status == ReadStatus.FINISHED }?.let(::day)
        Through(b.document + "#" + (s.rereads[b.document] ?: 0L), b, b.startedAt?.takeIf { it > 0 }?.let(::day), end, end?.year)
    }

    /** A year of reading; [goal] is known for this one only. */
    internal class Year(val year: Int, val books: Int, val pages: Int, val goal: Int?)
    internal fun years(whole: Snapshot, now: Long = System.currentTimeMillis()): List<Year> {
        val s = whole.counted()
        val b = books(s); val p = pages(s, now); val this0 = day(now / 1000).year
        val done = b.filter { it.status == ReadStatus.FINISHED }.mapNotNull { x -> x.finishDay?.let { day(it).year to (x.pageCount ?: 0) } }.groupBy({ it.first }, { it.second })
        val days = p.entries.groupBy({ it.key.year }, { it.value }).mapValues { it.value.sum() }.filterValues { it > 0 }
        // Before Readync counted days, the pages of the books you finished are the nearest there is.
        return (done.keys + days.keys + this0).filter { it in 1950..this0 }.sortedDescending().take(12).map { y -> Year(y, done[y]?.size ?: 0, maxOf(days[y] ?: 0, done[y]?.sum() ?: 0), s.settings.yearGoal.takeIf { y == this0 && it > 0 }) }
    }

    /** The colours highlights are filed under, as the tables have them. */
    internal fun colour(c: io.github.prithirajn.readync.source.Clipping): String = if (KoHighlightSync.isNote(c.id)) "Gray" else when (c.color?.lowercase()) {
        "orange", "kn_brown", "brown" -> "Orange"; "red" -> "Red"; "pink", "olive" -> "Pink"; "purple", "lilac", "lavender" -> "Purple"; "blue", "cyan", "turquoise" -> "Blue"; "green" -> "Green"; "gray", "grey" -> "Gray"; else -> "Yellow"
    }
    internal fun where(c: io.github.prithirajn.readync.source.Clipping): String = listOfNotNull(Exports.chapterName(c), HighlightPosition.label(c)).joinToString(" · ")

    // ---- the pictures ----

    /** The page's pictures by name. A chart with nothing to show says so in itself. */
    internal fun pictures(whole: Snapshot, sessions: List<ReadingSession>, theme: Theme, now: Long = System.currentTimeMillis()): Map<String, NotionArt.Pic> {
        val s = whole.counted()
        val here = Locale.getDefault(); val today = day(now / 1000); val books = books(s); val p = pages(s, now); val live = p[today] ?: 0
        val done = books.filter { it.status == ReadStatus.FINISHED }
        val year = (11L downTo 0L).map { YearMonth.from(today).minusMonths(it) }
        fun short(m: YearMonth) = m.month.getDisplayName(TextStyle.SHORT, here)
        val byMonth = p.entries.groupBy({ YearMonth.from(it.key) }, { it.value }).mapValues { it.value.sum() }
        val ended = done.mapNotNull { x -> x.finishDay?.let { day(it) to x } }
        val endedIn = ended.groupBy { YearMonth.from(it.first) }

        // This month, day by day, each day's pages in its books' colours; what no book is known for is a part of its own.
        val days = (1..YearMonth.from(today).lengthOfMonth()).map { today.withDayOfMonth(it) }
        val log = log(s, sessions, today, today.dayOfMonth - 1L).filter { (it.pages ?: 0) > 0 }
        val most = log.groupBy { it.book.document }.mapValues { (_, l) -> l.sumOf { it.pages!! } }.entries.sortedByDescending { it.value }.take(7).map { it.key }
        fun on(d: LocalDate, doc: String) = log.filter { it.date == d && it.book.document == doc }.sumOf { it.pages!! }
        val parts = most.map { doc -> days.map { d -> on(d, doc) } }
        val rest = days.indices.map { i -> maxOf(0, (p[days[i]] ?: 0) - parts.sumOf { it[i] }) }
        val split = parts + if (rest.any { it > 0 }) listOf(rest) else emptyList()
        val key = most.map { title(s.books.getValue(it)) } + if (rest.any { it > 0 } && most.isNotEmpty()) listOf("Other reading") else emptyList()
        val month = days.sumOf { p[it] ?: 0 }

        val rated = books.filter { (it.rating ?: 0.0) > 0 }
        val years3 = ended.map { it.first.year }.distinct().sortedDescending().take(3)
        val half = (1..10).toList()
        fun step(r: Double) = Math.round(r * 2).toInt().coerceIn(1, 10)
        val byYear = years3.map { y -> half.map { h -> ended.count { (d, b) -> d.year == y && b.rating?.let { it > 0 && step(it) == h } == true } } }
        val other = half.map { h -> rated.count { step(it.rating!!) == h } }.mapIndexed { i, v -> maxOf(0, v - byYear.sumOf { it[i] }) }
        val rateBars = byYear + if (other.any { it > 0 }) listOf(other) else emptyList()
        val average = if (rated.isEmpty()) "" else String.format(Locale.US, "%.1f on average", rated.sumOf { it.rating!! } / rated.size)

        val genres = books.filter { it.status != ReadStatus.TO_READ }.flatMap { genres(s, it) }.groupingBy { it }.eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }).take(10)
        // Mostly unknown formats say nothing: then it's how far you are with them.
        val formats = (if (books.count { format(it) != null } * 2 >= books.size) books.groupingBy { format(it) ?: "Not known" } else books.groupingBy { status(it) }).eachCount().toList().sortedByDescending { it.second }
        val perYear = ended.groupingBy { it.first.year }.eachCount().toSortedMap().toList().takeLast(6)
        val writers = done.flatMap { authors(it) }.groupingBy { it }.eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
        val recent = p.filterKeys { it.isAfter(today.minusYears(1)) }
        val pics = linkedMapOf(
            "poster" to NotionArt.poster(NotionArt.Numbers(streak(whole, now), (6L downTo 0L).map { today.minusDays(it) }.map { it.dayOfWeek.getDisplayName(TextStyle.NARROW, here) to (p[it] ?: 0) }, today.year, finishedIn(books, today.year), s.settings.yearGoal)),
            "days" to NotionArt.columns("Pages this month", plural(month, "page"), days.map { "${it.dayOfMonth}" }, split.ifEmpty { listOf(days.map { 0 }) }, if (split.size > 1) key else emptyList()),
            "months" to NotionArt.months(year.map { short(it) to (byMonth[it] ?: 0) }),
            "piles" to NotionArt.piles(year.map { short(it) to (endedIn[it]?.size ?: 0) }),
            "genres" to NotionArt.columns("Genres you read", "", genres.map { it.first }, listOf(genres.map { it.second }), ground = 5),
            "patchwork" to NotionArt.patchwork(p.mapKeys { it.key.toString() }, today),
            "ratings" to NotionArt.columns("How you rate", average, half.map { if (it % 2 == 0) "${it / 2}" else "${it / 2}.5" }, rateBars.ifEmpty { listOf(half.map { 0 }) }, if (rateBars.size > 1) years3.map { "$it" } + (if (rateBars.size > years3.size) listOf("Earlier") else emptyList()) else emptyList(), ground = 3),
            "average" to NotionArt.columns("Your average rating", "", year.map(::short), listOf(year.map { m -> endedIn[m].orEmpty().mapNotNull { (_, b) -> b.rating?.takeIf { it > 0 } }.let { r -> if (r.isEmpty()) 0 else Math.round(r.average() * 10).toInt() } }), ground = 2, tenths = true),
            "years" to NotionArt.columns("Books by year", "", perYear.map { "${it.first}" }, listOf(perYear.map { it.second }), wide = 900, ground = 1),
            "formats" to NotionArt.ring("Your library", n(books.size), if (books.size == 1) "book" else "books", formats),
            "authors" to NotionArt.count(books.flatMap { authors(it) }.map { it.lowercase() }.distinct().size, "writers", 4),
            "finished" to NotionArt.count(done.size, if (done.size == 1) "book finished" else "books finished", 0),
            "writers" to NotionArt.writers(writers.take(5)),
            "weekdays" to NotionArt.weekdays(java.time.DayOfWeek.entries.map { d -> d.getDisplayName(TextStyle.FULL_STANDALONE, here) to recent.filterKeys { it.dayOfWeek == d }.values.sum() }),
        )
        return with(NotionArt) { pics.mapValues { it.value.inked(theme) } }
    }

    /** The banner drawn from your own books, for Obsidian (Notion has its own). */
    internal fun shelf(s: Snapshot, theme: Theme): NotionArt.Pic = with(NotionArt) {
        night(books(s).filter { it.status != ReadStatus.DNF }.map { b -> NotionArt.Vol(b.displayTitle, b.author, b.pageCount?.takeIf { it > 0 } ?: 320, b.status == ReadStatus.READING) }).inked(theme)
    }

    /** What an achievement needs, and its badge in the template. */
    internal class Badge(val name: String, val icon: String, val pages: Boolean, val needed: Int)
    internal val badges = listOf(
        Badge("First pages", "🌱", true, 50), Badge("Just one more chapter", "🕯️", true, 500), Badge("Rolling along", "🚲", true, 1000), Badge("Off the map", "🧭", true, 2500), Badge("Above the clouds", "⛰️", true, 5000),
        Badge("Deep water", "🌊", true, 10000), Badge("Another orbit", "🪐", true, 20000), Badge("Lost in the stars", "🌌", true, 30000),
        Badge("One down", "📗", false, 1), Badge("A handful", "🖐️", false, 5), Badge("A basketful", "🧺", false, 10), Badge("Top shelf", "🪜", false, 25), Badge("Your own library", "🏛️", false, 50), Badge("Hoarding dragon", "🐉", false, 100),
    )
}
