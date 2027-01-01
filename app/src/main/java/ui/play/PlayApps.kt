package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.sync.counted
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.finishDay
import io.github.prithirajn.readync.sync.HighlightPosition
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.sync.ReadingSessions
import io.github.prithirajn.readync.sync.Shelves
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Play: little apps made from your reading, after Shelf's micro-apps. Each has a cover screen, maybe
 * a step or two (a question, three cards to draw, a bracket to play, stars to give), and ends on a
 * picture to share or save, with the next apps after it. All of it is worked out from what Readync
 * already keeps; no other readers, no servers. The answers are playful, but the numbers under them
 * are yours and real.
 */
internal object Play {

    enum class Shelf(val label: String, val line: String) {
        DAILY("Every day", "Something new each day"),
        YOU("Who you are as a reader", "Types, matches and readings"),
        PILE("You and your pile", "Your to-read shelf, and what's next"),
        SCORES("Scores & roasts", "Gauges and a little teasing"),
        PACKS("Packs & collages", "Pictures of your reading life"),
        BACK("Looking back", "Then and now"),
        GAMES("Games", "Play with your books"),
    }

    /** What an app asks of you before its result. */
    enum class Step { NONE, VIBE, SCRATCH, DOORS, QUESTION_DRAW, CUP, RATE, PICK5, MOOD }

    /** [ink]: 0 red, 1 amber, 2 teal, 3 pink, 4 blue. */
    data class App(val id: String, val title: String, val line: String, val shelf: Shelf, val ink: Int, val step: Step = Step.NONE, val cover: String = title, val button: String = "Show me")

    val apps: List<App> = listOf(
        // Every day
        App("vibe", "Vibe check", "How did today's reading feel?", Shelf.DAILY, 3, Step.VIBE, "How did today's reading feel?", "Pick a feeling"),
        App("scratch", "Yesterday, scratched", "Scratch to see yesterday's reading", Shelf.DAILY, 1, Step.SCRATCH, "Scratch your card", "Scratch it"),
        App("doors", "Seven days", "A door a day: something new about you", Shelf.DAILY, 2, Step.DOORS, "Seven days, seven doors", "Open today's door"),
        App("forecast", "Reading forecast", "Today, by your own rhythm", Shelf.DAILY, 4, cover = "Your reading forecast"),
        App("line", "Line of the day", "One of your own highlights, for today", Shelf.DAILY, 3, cover = "Your line of the day"),
        App("battery", "Reading battery", "This week against your usual", Shelf.DAILY, 2, cover = "How charged is your reading?"),
        App("week", "My week", "Seven days of reading in one card", Shelf.DAILY, 1, cover = "Your week in reading"),
        // Who you are
        App("archetype", "Reader archetype", "The reader your tropes say you are", Shelf.YOU, 0, cover = "What kind of reader are you?", button = "Find out"),
        App("bf", "Book boyfriend type", "Your type, by what you finish", Shelf.YOU, 3, cover = "Who's your book boyfriend type?", button = "Find him"),
        App("love", "Reading love language", "How you show books you love them", Shelf.YOU, 0, cover = "What's your reading love language?", button = "Find out"),
        App("age", "Reading age", "How old your shelf reads", Shelf.YOU, 1, cover = "How old does your shelf read?", button = "Work it out"),
        App("soulmate", "Book soulmate", "The book from your past most like this one", Shelf.YOU, 3, cover = "Your book soulmate", button = "Match me"),
        App("era", "Current era", "What you're deep in right now", Shelf.YOU, 4, cover = "What era are you in?"),
        App("tarot", "Book tarot", "Three cards, drawn from your shelf", Shelf.YOU, 1, Step.QUESTION_DRAW, "Ask a question of your shelf", "Start"),
        // Your pile
        App("survival", "TBR survival", "Your odds against your to-read pile", Shelf.PILE, 0, cover = "Would you survive your TBR?", button = "Calculate"),
        App("relationship", "Me and my TBR", "The status of your relationship", Shelf.PILE, 3, cover = "What's your relationship status with your TBR?"),
        App("mood", "Next by mood", "Three from your pile, for how you feel", Shelf.PILE, 2, Step.MOOD, "What are you in the mood for?", "Pick a mood"),
        App("seasonal", "Read for the season", "Your pile, picked for this time of year", Shelf.PILE, 1, cover = "Your read for the season"),
        App("radar", "Release radar", "What's coming in your series", Shelf.PILE, 4, cover = "Your release radar"),
        App("future", "Your reading future", "Where your pace takes you", Shelf.PILE, 2, cover = "Your reading future", button = "Predict"),
        // Scores & roasts
        App("roast", "Roast my shelf", "Your numbers, teased", Shelf.SCORES, 0, cover = "Roast my shelf", button = "Roast me"),
        App("matrix", "Taste matrix", "Mainstream or niche, new or old", Shelf.SCORES, 3, cover = "Plot your taste", button = "Plot me"),
        App("mainstream", "How mainstream?", "Your books against everyone's", Shelf.SCORES, 3, cover = "How mainstream is your taste?", button = "Calculate"),
        App("pretentious", "How pretentious?", "Classics, prizes and doorstoppers", Shelf.SCORES, 4, cover = "How pretentious is your shelf?", button = "Judge me"),
        App("dayone", "Day-one reader", "How early you get to books", Shelf.SCORES, 2, cover = "Are you a day-one reader?"),
        App("money", "Book money", "Borrowed, watched, saved", Shelf.SCORES, 1, cover = "Your book money, wrapped"),
        // Packs
        App("coffee", "Your book as a coffee", "Size, roast and milk, by what you're reading", Shelf.PACKS, 1, cover = "Your book as a coffee order", button = "Order"),
        App("bag", "Reading bag", "A starter pack of your reading life", Shelf.PACKS, 3, cover = "What's in your reading bag?", button = "Unpack"),
        App("shelf", "On my shelf", "Reading, just finished, obsessed with", Shelf.PACKS, 2, cover = "What's on your shelf right now?"),
        App("nook", "Reading nook", "A room with your books on its shelves", Shelf.PACKS, 4, cover = "Your reading nook"),
        App("pinned", "Pinned five", "Your all-time five, by you", Shelf.PACKS, 0, Step.PICK5, "Your all-time five", "Pick them"),
        // Looking back
        App("thennow", "Then vs now", "A year ago against today", Shelf.BACK, 2, cover = "Has your taste changed?", button = "Compare"),
        // Games
        App("cup", "Book World Cup", "Your books, head to head", Shelf.GAMES, 0, Step.CUP, "Book World Cup", "Kick off"),
        App("rate", "Rate recent reads", "Stars for finished books, sent to your trackers", Shelf.GAMES, 1, Step.RATE, "Rate your recent reads", "Start rating"),
    )

    fun app(id: String) = apps.first { it.id == id }

    /** The next three after [a]: the rest of its shelf, then the next shelves. */
    fun upNext(a: App): List<App> = (apps.dropWhile { it.id != a.id }.drop(1) + apps).filter { it.id != a.id }.take(3)

    // ---- results ----

    enum class Look { ROWS, BIG, GAUGE, QUOTE, QUAD, TAROT, COVERS, PAIR, NOOK, LINES, BARS, VIBES }

    data class Row(val label: String, val value: String = "", val book: Book? = null, val frac: Float? = null, val ink: Int = -1)

    data class Result(
        val look: Look,
        val kicker: String,
        val headline: String,
        val sub: String? = null,
        val big: String? = null,
        val ink: Int = 1,
        val rows: List<Row> = emptyList(),
        val books: List<Book> = emptyList(),
        val quote: String? = null,
        val gauge: Float? = null,
        val ends: Pair<String, String>? = null,
        /** For QUAD: each (x, y) in 0–1 with its book; the last one with no book is you. */
        val points: List<Triple<Float, Float, Book?>> = emptyList(),
        /** For QUAD: left, right, top, bottom. */
        val axes: List<String> = emptyList(),
        /** For TAROT: (card, keywords, book, line). */
        val cards: List<Card> = emptyList(),
        val note: String? = null,
        val ranked: Boolean = false,
        /** Said under the picture, not on it: what the answer is missing (no moods, no highlights…). */
        val hint: String? = null,
    )

    data class Card(val name: String, val words: String, val book: Book, val line: String, val slot: String)

    /** What the steps gave: today's feeling, the question, picks, the cup's winner… */
    data class Input(val question: Int = 0, val draws: List<Int> = emptyList(), val mood: String? = null, val today: LocalDate = LocalDate.now())

    /**
     * An app's answer, or why there isn't one yet: [why] says what it needs, [have] of [want] how far
     * along you are, and [how] what fills it in (keep reading, link a site, wait for a sync).
     */
    class Out(val result: Result?, val why: String?, val have: Int? = null, val want: Int? = null, val how: String? = null)

    private fun ok(r: Result) = Out(r, null)
    private fun no(why: String, how: String? = null) = Out(null, why, how = how)
    private fun need(why: String, have: Int, want: Int, how: String) = Out(null, why, have.coerceAtMost(want), want, how)

    // What fills each kind of gap, said the same way everywhere.
    private const val KEEP = "Keep reading: every book you finish counts here."
    private const val DAYS = "Keep reading: each day you read (tracked by Readync) adds to this."
    private const val YEARS = "Each book's first year and ratings are looked up for you (Open Library and Google Books, and Hardcover, StoryGraph or Seekquel if you've linked them). They fill in over the next few syncs."
    private const val TAGS = "Genres are looked up for you (Open Library and Google Books) over the next few syncs. Tropes and moods only come from StoryGraph, Hardcover or Seekquel: link one under Sync."
    private const val MOODS = "Moods only come from StoryGraph, Hardcover or Seekquel: link one under Sync, and add books to your to-read shelf."

    // ---- shared pieces ----

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private fun day(sec: Long?): LocalDate? = sec?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() }
    private fun num(n: Int) = String.format(Locale.getDefault(), "%,d", n)
    private fun pct(f: Double) = "${(f * 100).roundToInt()}%"

    fun finished(s: Snapshot, days: Long = 3650, today: LocalDate = LocalDate.now()): List<Book> = s.books.values
        .filter { it.status == ReadStatus.FINISHED && !it.isMangaOrComic }
        .filter { b -> day(b.finishDay)?.let { !it.isBefore(today.minusDays(days)) } ?: (days >= 3650) }
        .sortedByDescending { it.finishDay ?: 0 }

    fun reading(s: Snapshot): List<Book> = s.books.values.filter { it.status == ReadStatus.READING && !it.isMangaOrComic }.sortedByDescending { it.timestamp }
    fun pile(s: Snapshot): List<Book> = s.books.values.filter { it.status == ReadStatus.TO_READ && !it.isMangaOrComic }.sortedByDescending { it.timestamp }
    private fun dnfs(s: Snapshot): List<Book> = s.books.values.filter { it.status == ReadStatus.DNF }

    private fun traits(s: Snapshot, b: Book): Set<String> = s.facts[b.document]?.let { f -> (f.genres + f.tropes + f.moods).map { it.trim().lowercase() } }.orEmpty().toSet()
    private fun has(s: Snapshot, b: Book, vararg words: String): Boolean = traits(s, b).any { t -> words.any { t.contains(it) } }

    /** Seeded by the day (and [salt]) so a daily answer stays the same all day. */
    private fun daySeed(today: LocalDate, salt: String) = (today.toEpochDay() * 31 + salt.hashCode()).let { abs(it) }

    // ---- daily: vibes kept one per day ----

    val VIBES = listOf("Cosy", "Gripped", "Wrecked", "Inspired", "Spooked", "Bored", "Swooning", "Didn't read")

    fun vibes(s: Snapshot): Map<LocalDate, String> = s.extras["play.vibes"].orEmpty().split(';').mapNotNull { p ->
        val (d, v) = p.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        runCatching { LocalDate.parse(d) }.getOrNull()?.let { it to v }
    }.toMap()

    /** The stored form with [v] for [d], the newest 90 days kept. */
    fun withVibe(s: Snapshot, d: LocalDate, v: String): String =
        (vibes(s) + (d to v)).entries.sortedByDescending { it.key }.take(90).joinToString(";") { "${it.key}=${it.value}" }

    fun pinned(s: Snapshot): List<Book> = s.extras["play.pinned"].orEmpty().split('\n').mapNotNull { s.books[it] }

    /** The door you're on: 1 on the day you first open one, up to 7. */
    fun door(s: Snapshot, today: LocalDate = LocalDate.now()): Int =
        s.extras["play.doors"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { (java.time.temporal.ChronoUnit.DAYS.between(it, today).toInt() + 1).coerceIn(1, 7) } ?: 1

    /** Behind each door, an app. */
    val DOORS = listOf("age", "archetype", "love", "survival", "line", "soulmate", "era")

    /**
     * What [a] needs that isn't there yet, said before you start (so a cup isn't played for nothing):
     * for most apps, why their result can't be made; for the ones with a step, what the step needs.
     */
    fun needs(s: Snapshot, a: App): String? = needOf(s, a)?.why

    /** [needs] with how far along you are and what fills it in. */
    fun needOf(whole: Snapshot, a: App): Out? = need(whole.counted(), whole, a)
    private fun need(s: Snapshot, whole: Snapshot, a: App): Out? = when (a.step) {
        Step.NONE -> run(whole, a.id).takeIf { it.result == null }
        Step.QUESTION_DRAW -> if (finished(s).isEmpty() || (reading(s).isEmpty() && finished(s).size < 2)) need("Needs 2 finished books (or one finished and one you're reading)", finished(s).size + reading(s).size.coerceAtMost(1), 2, KEEP) else null
        Step.MOOD -> if (pileMoods(s).isEmpty()) no("Needs books on your to-read shelf with moods", MOODS) else null
        Step.CUP -> cupField(s).size.let { n -> if (n < 4) need("Needs 4 finished books", n, 4, KEEP) else null }
        Step.PICK5 -> if (finished(s).isEmpty()) need("Needs a finished book", 0, 1, KEEP) else null
        Step.RATE -> if (finished(s).isEmpty()) need("Needs a finished book", 0, 1, KEEP) else null
        else -> null
    }

    // ---- the apps ----

    /** Drawn from the books your stats count; a line of the day and your five picks from all of them. */
    fun run(whole: Snapshot, id: String, input: Input = Input()): Out = runCatching {
        val s = whole.counted()
        when (id) {
            "vibe" -> vibe(s, input.today)
            "scratch" -> scratch(s, input.today)
            "doors" -> no("Open a door")
            "forecast" -> forecast(s, input.today)
            "line" -> line(whole, input.today)
            "battery" -> battery(s, input.today)
            "week" -> week(s, input.today)
            "archetype" -> archetype(s)
            "bf" -> bf(s)
            "love" -> love(s, input.today)
            "age" -> age(s, input.today)
            "soulmate" -> soulmate(s)
            "era" -> era(s, input.today)
            "tarot" -> tarot(s, input)
            "survival" -> survival(s, input.today)
            "relationship" -> relationship(s, input.today)
            "mood" -> mood(s, input.mood)
            "seasonal" -> seasonal(s, input.today)
            "radar" -> radar(s, input.today)
            "future" -> future(s, input.today)
            "roast" -> roast(s, input.today)
            "matrix" -> matrix(s, input.today)
            "mainstream" -> mainstream(s)
            "pretentious" -> pretentious(s)
            "dayone" -> dayOne(s)
            "money" -> money(s, input.today)
            "coffee" -> coffee(s)
            "bag" -> bag(s)
            "shelf" -> onShelf(s, input.today)
            "nook" -> nook(s, input.today)
            "pinned" -> pinnedFive(whole)
            "thennow" -> thenNow(s, input.today)
            "cup" -> cup(s, input.today)
            "rate" -> rated(s, input.today)
            else -> no("Not a quib")
        }
    }.getOrElse { no("Couldn't work it out") }

    private fun vibe(s: Snapshot, today: LocalDate): Out {
        val v = vibes(s)
        if (v.isEmpty()) return no("Pick today's feeling first")
        val monday = today.with(DayOfWeek.MONDAY)
        val week = (0..6).map { monday.plusDays(it.toLong()) }
        val month = v.filterKeys { it.year == today.year && it.month == today.month }.values.filter { it != "Didn't read" }
        val top = month.groupingBy { it }.eachCount().maxByOrNull { it.value }
        return ok(Result(Look.VIBES, "Vibe check · week of ${monday.dayOfMonth} ${monday.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}",
            v[today]?.let { "Today: $it" } ?: "This week's reading",
            sub = top?.let { "${today.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} so far: mostly ${it.key.lowercase()} (${it.value} days)" },
            rows = week.map { d -> Row(d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), v[d] ?: "", ink = v[d]?.let { VIBES.indexOf(it) % 5 } ?: -1) },
            ink = 3))
    }

    private fun scratch(s: Snapshot, today: LocalDate): Out {
        val y = today.minusDays(1)
        val key = y.toString()
        val pages = s.readingDays.values.sumOf { it[key]?.pages ?: 0 }
        val mins = s.readingDays.values.sumOf { it[key]?.minutes ?: 0 }
        val books = s.readingDays.filter { (_, m) -> (m[key]?.pages ?: 0) > 0 || (m[key]?.minutes ?: 0) > 0 }.keys.mapNotNull { s.books[it] }
        val clip = Highlights.all(s).filter { day(it.clip.createdAt) == y }.maxByOrNull { it.clip.text.length.coerceAtMost(220) }
        // No reading day ever kept: "a rest day" would be a guess, not yesterday.
        if (pages == 0 && mins == 0 && clip == null && Shelves.allDays(s).values.none { it > 0 })
            return no("Readync hasn't kept any reading days for you yet", DAYS)
        if (pages == 0 && mins == 0 && clip == null) return ok(Result(Look.BIG, "Yesterday · ${y.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}", "A rest day", big = "0", sub = "No pages yesterday. Today's a new page.", ink = 4))
        return ok(Result(Look.BIG, "Yesterday · ${y.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}", if (pages > 0) "pages read" else "minutes read",
            big = if (pages > 0) num(pages) else mins.toString(), ink = 1,
            rows = listOfNotNull(mins.takeIf { it > 0 && pages > 0 }?.let { Row("Time", "${it / 60}h ${it % 60}m") }) + books.take(3).map { Row(it.displayTitle, "${it.percent}%", it) },
            quote = clip?.clip?.text?.trim()?.take(240)))
    }

    private fun forecast(s: Snapshot, today: LocalDate): Out {
        val days = Shelves.allDays(s)
        val sameDay = days.filter { (k, v) -> v > 0 && runCatching { LocalDate.parse(k) }.getOrNull()?.let { it.dayOfWeek == today.dayOfWeek && it.isAfter(today.minusDays(120)) } == true }.values
        if (days.values.count { it > 0 } < 7) return need("Needs 7 days of reading", days.values.count { it > 0 }, 7, DAYS)
        val usual = if (sameDay.isNotEmpty()) sameDay.average().roundToInt() else days.values.filter { it > 0 }.average().roundToInt()
        val w = ReadingSessions.fromJson(s.extras[ReadingSessions.KEY])
        val hour = w?.peak
        val book = reading(s).firstOrNull()
        val left = book?.let { CardStats.minutesLeft(it, null) }
        val moods = book?.let { s.facts[it.document]?.moods }.orEmpty()
        val sky = listOf("Clear skies for a long sitting.", "A chapter-or-two kind of day.", "Expect a plot twist before bedtime.", "Good day to finish something.", "Your focus peaks late: save the big scene for then.", "A fine day for a short one.")
        val dn = today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
        return ok(Result(Look.BIG, "Reading forecast · $dn ${today.dayOfMonth}", "pages, if it's a usual $dn", big = "$usual", ink = 4,
            sub = sky[daySeed(today, "sky").toInt() % sky.size],
            rows = listOfNotNull(
                hour?.let { Row("Your hour", when (it) { 0 -> "midnight"; 12 -> "noon"; in 1..11 -> "$it am"; else -> "${it - 12} pm" }) },
                book?.let { Row(it.displayTitle, "${it.percent}% in", it) },
                moods.firstOrNull()?.let { Row("In the air", it.lowercase()) },
                left?.let { Row("To the end", "${it / 60}h ${it % 60}m") },
            )))
    }

    private fun line(s: Snapshot, today: LocalDate): Out {
        val all = Highlights.all(s).filter { it.clip.text.trim().length in 30..320 }
        if (all.isEmpty()) return no("Needs a highlight", "Highlight a line as you read (or bring in your Kindle, Kobo or KOReader highlights) and it shows up here.")
        val current = reading(s).map { it.document }.toSet()
        val pool = all.filter { it.clip.document in current }.ifEmpty { all }
        val pick = pool[(daySeed(today, "line") % pool.size).toInt()]
        val b = s.books[pick.clip.document]
        return ok(Result(Look.QUOTE, "Line of the day · ${today.dayOfMonth} ${today.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}", b?.displayTitle ?: "", sub = b?.author, quote = pick.clip.text.trim(), books = listOfNotNull(b), ink = 3))
    }

    private fun battery(s: Snapshot, today: LocalDate): Out {
        val days = Shelves.allDays(s)
        fun pages(from: LocalDate, n: Int) = (0 until n).sumOf { days[from.minusDays(it.toLong()).toString()] ?: 0 }
        val week = pages(today, 7)
        val usual = (1..8).map { pages(today.minusDays(7L * it), 7) }.filter { it > 0 }
        if (usual.size < 2) return need("Needs reading in 2 of the last 8 weeks", usual.size, 2, DAYS)
        val avg = usual.average()
        val level = (week / avg).toFloat().coerceIn(0f, 1.5f)
        val head = when { level >= 1.2f -> "Overcharged"; level >= 0.85f -> "Fully charged"; level >= 0.5f -> "Half charged"; level > 0.1f -> "Low battery"; else -> "Flat. Plug in a book." }
        return ok(Result(Look.GAUGE, "Reading battery · this week", head, big = "${(level * 100).roundToInt()}%", gauge = min(level, 1f), ends = "empty" to "full", ink = 2,
            sub = "$week pages in the last 7 days; you usually read ${avg.roundToInt()} a week"))
    }

    private fun week(s: Snapshot, today: LocalDate): Out {
        val days = Shelves.allDays(s)
        val ds = (6 downTo 0).map { today.minusDays(it.toLong()) }
        val pages = ds.map { days[it.toString()] ?: 0 }
        if (pages.sum() == 0) return no("No reading in the last 7 days", "Read a few pages today and your week starts here.")
        val mins = ds.sumOf { d -> s.readingDays.values.sumOf { it[d.toString()]?.minutes ?: 0 } }
        val books = s.readingDays.filter { (_, m) -> ds.any { (m[it.toString()]?.pages ?: 0) > 0 } }.keys.mapNotNull { s.books[it] }
        val clips = Highlights.all(s).filter { day(it.clip.createdAt)?.let { d -> d in ds } == true }
        val max = pages.max().coerceAtLeast(1)
        return ok(Result(Look.BARS, "My week · ${ds.first().dayOfMonth}–${ds.last().dayOfMonth} ${ds.last().month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}", "${num(pages.sum())} pages",
            sub = listOfNotNull(mins.takeIf { it > 0 }?.let { "${it / 60}h ${it % 60}m" }, "${books.size} book${if (books.size == 1) "" else "s"}", clips.size.takeIf { it > 0 }?.let { "$it highlights" }).joinToString(" · "),
            rows = ds.mapIndexed { i, d -> Row(d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), pages[i].toString(), frac = pages[i] / max.toFloat()) },
            quote = clips.maxByOrNull { it.clip.text.length.coerceAtMost(200) }?.clip?.text?.trim()?.take(200), books = books.take(4), ink = 1))
    }

    // ---- who you are ----

    private val ARCHETYPES = listOf(
        "The Morally Grey Defender" to listOf("morally grey", "anti-hero", "antihero", "villain"),
        "The Found Family Keeper" to listOf("found family"),
        "The Prophecy Believer" to listOf("chosen one", "prophecy"),
        "The Sparring Romantic" to listOf("enemies to lovers", "rival"),
        "The Patient Burner" to listOf("slow burn"),
        "The Heist Planner" to listOf("heist", "con artist", "caper"),
        "The Twist Hunter" to listOf("unreliable narrator", "twist", "whodunit"),
        "The Lamp-lit Scholar" to listOf("dark academia", "academy", "magic school", "school"),
        "The Loop Runner" to listOf("time loop", "time travel"),
        "The Grudge Keeper" to listOf("revenge", "vengeance"),
        "The Long Road Walker" to listOf("quest", "journey", "road trip"),
        "The Night Watcher" to listOf("horror", "haunted", "ghost", "gothic"),
        "The Star Mapper" to listOf("space opera", "science fiction", "sci-fi", "first contact"),
        "The Sentence Collector" to listOf("literary", "lyrical", "reflective"),
        "The Armchair Detective" to listOf("mystery", "detective", "crime"),
        "The World Walker" to listOf("epic fantasy", "high fantasy", "worldbuilding", "fantasy"),
        "The Hopeless Romantic" to listOf("romance", "romantic"),
    )

    private fun archetype(s: Snapshot): Out {
        val books = finished(s).take(40)
        if (books.size < 3) return need("Needs 3 finished books", books.size, 3, KEEP)
        val score = ARCHETYPES.map { (name, keys) -> Triple(name, keys, books.count { has(s, it, *keys.toTypedArray()) }) }.filter { it.third > 0 }.sortedByDescending { it.third }
        if (score.isEmpty()) return need("Needs 3 finished books with genres or tropes", books.count { traits(s, it).isNotEmpty() }, 3, TAGS)
        val top = score.first()
        val proof = books.filter { has(s, it, *top.second.toTypedArray()) }.take(4)
        return ok(Result(Look.COVERS, "Reader archetype", top.first, ink = 0,
            sub = "${top.third} of your last ${books.size} books" + (score.getOrNull(1)?.let { " · rising: ${it.first.removePrefix("The ")}" } ?: ""),
            books = proof))
    }

    private val BFS = listOf(
        "The morally grey one" to listOf("morally grey", "villain", "anti-hero", "antihero", "dark romance"),
        "The grump with a soft centre" to listOf("grumpy", "brooding", "grump"),
        "The cinnamon roll" to listOf("cinnamon roll", "sunshine", "wholesome", "cozy", "cosy"),
        "The rival you can't stand" to listOf("enemies to lovers", "rival"),
        "The sworn protector" to listOf("protector", "bodyguard", "knight", "guard"),
        "The one who's read everything" to listOf("academia", "scholar", "librarian", "bookish"),
        "The reluctant royal" to listOf("royal", "prince", "king", "court"),
        "The one with fangs (or wings)" to listOf("vampire", "fae", "demon", "monster", "dragon", "shifter"),
        "The one who'd lend you his copy" to listOf("romance", "love"),
    )

    private fun bf(s: Snapshot): Out {
        val books = finished(s).take(40)
        if (books.size < 3) return need("Needs 3 finished books", books.size, 3, KEEP)
        val scored = BFS.map { (n, k) -> Triple(n, k, books.count { has(s, it, *k.toTypedArray()) }) }.sortedByDescending { it.third }
        val top = scored.first().takeIf { it.third > 0 } ?: return no("None of your finished books has the tropes this reads yet", TAGS)
        return ok(Result(Look.COVERS, "Your book boyfriend type", top.first, ink = 3,
            sub = "Found in ${top.third} of your last ${books.size} books" + (scored.getOrNull(1)?.takeIf { it.third > 0 }?.let { " · runner-up: ${it.first.lowercase()}" } ?: ""),
            books = books.filter { has(s, it, *top.second.toTypedArray()) }.take(4)))
    }

    private fun love(s: Snapshot, today: LocalDate): Out {
        val year = finished(s, 365, today)
        if (year.size < 3) return need("Needs 3 books finished in the last year", year.size, 3, KEEP)
        val clips = Highlights.all(s).count { day(it.clip.createdAt)?.isAfter(today.minusDays(365)) == true }
        val days = s.readingDays.values.flatMap { it.values }.filter { (it.minutes ?: 0) > 0 }
        val sitting = ReadingSessions.fromJson(s.extras[ReadingSessions.KEY])?.typicalMin ?: days.map { it.minutes!! }.takeIf { it.isNotEmpty() }?.average()?.roundToInt() ?: 0
        val dnf = dnfs(s).count { day(it.finishDay ?: it.timestamp)?.isAfter(today.minusDays(365)) == true }
        val paper = year.count { it.origin == "logged" || it.origin == "manual" }
        val scores = listOf(
            "Words of affirmation" to (clips / (year.size * 8.0)).coerceIn(0.0, 1.0) to "you highlight $clips lines a year",
            "Quality time" to (sitting / 60.0).coerceIn(0.0, 1.0) to "your sittings run $sitting minutes",
            "Acts of service" to (year.size / (year.size + dnf + 0.0)).coerceIn(0.0, 1.0) to "you finish ${pct(year.size / (year.size + dnf + 0.0))} of what you start",
            "Receiving gifts" to (s.priceWatch.size / 15.0).coerceIn(0.0, 1.0) to "you watch prices on ${s.priceWatch.size} books",
            "Physical touch" to (paper / year.size.toDouble()).coerceIn(0.0, 1.0) to "$paper of your year's books were physical copies",
        ).sortedByDescending { it.first.second }
        // Signals with nothing behind them yet score 0 and can't win; said, so the answer isn't taken for more than it is.
        val missing = listOfNotNull("highlights".takeIf { clips == 0 }, "reading times".takeIf { sitting == 0 }, "price watches".takeIf { s.priceWatch.isEmpty() }, "physical books".takeIf { paper == 0 })
        return ok(Result(Look.BARS, "Reading love language", scores.first().first.first, sub = scores.first().second.replaceFirstChar { it.uppercase() }, ink = 0,
            rows = scores.map { Row(it.first.first, pct(it.first.second), frac = it.first.second.toFloat()) },
            hint = missing.takeIf { it.size >= 2 }?.let { "No ${it.joinToString(", ")} yet, so this leans on the rest. It sharpens as you read." }))
    }

    private fun age(s: Snapshot, today: LocalDate): Out {
        val books = finished(s, 730, today).ifEmpty { finished(s) }.take(60)
        val years = books.mapNotNull { s.facts[it.document]?.year }.sorted()
        if (years.size < 3) return if (books.size < 3) need("Needs 3 finished books", books.size, 3, KEEP)
            else need("Needs 3 finished books with a publication year", years.size, 3, YEARS)
        val median = years[years.size / 2]
        val ya = books.count { has(s, it, "young adult", "ya ", "teen") } / books.size.toDouble()
        val classics = years.count { it < 1950 } / years.size.toDouble()
        val avgPages = books.mapNotNull { it.pageCount }.takeIf { it.isNotEmpty() }?.average() ?: 350.0
        val a = (31 + (today.year - median) * 0.5 - ya * 18 + classics * 22 + (if (avgPages > 450) 4 else 0)).roundToInt().coerceIn(13, 90)
        return ok(Result(Look.BIG, "Reading age", "You read like a $a-year-old", big = "$a", ink = 1,
            rows = listOfNotNull(
                Row("Your books' middle year", "$median"),
                classics.takeIf { it > 0 }?.let { Row("Older than 1950", pct(it)) },
                ya.takeIf { it > 0 }?.let { Row("Young adult", pct(it)) },
                Row("Pages a book", "${avgPages.roundToInt()}"),
            )))
    }

    private fun soulmate(s: Snapshot): Out {
        val now = reading(s).firstOrNull() ?: finished(s).firstOrNull() ?: return need("Needs a book you're reading or have finished", 0, 1, KEEP)
        val t = traits(s, now)
        if (t.isEmpty()) return no("${now.displayTitle} has no genres or tropes yet", TAGS)
        val best = finished(s).filter { it.document != now.document }.map { b ->
            val o = traits(s, b)
            val j = if (o.isEmpty()) 0.0 else (t intersect o).size / (t union o).size.toDouble()
            Triple(b, j + if (b.author != null && b.author == now.author) 0.15 else 0.0, t intersect o)
        }.maxByOrNull { it.second }?.takeIf { it.second > 0.05 } ?: return no("Nothing you've finished is much like it yet", "Keep reading: the more books you finish, the likelier a match.")
        return ok(Result(Look.PAIR, "Book soulmate", "${QuoteCard.shortTitle(now.displayTitle)} × ${QuoteCard.shortTitle(best.first.displayTitle)}",
            big = "${(best.second.coerceAtMost(1.0) * 100).roundToInt()}%", sub = "a match, by what they share", ink = 3,
            books = listOf(now, best.first), rows = best.third.take(5).map { Row(it.replaceFirstChar { c -> c.uppercase() }) }))
    }

    private fun era(s: Snapshot, today: LocalDate): Out {
        val recent = finished(s, 120, today).take(8)
        if (recent.size < 3) return need("Needs 3 books finished in the last four months", recent.size, 3, KEEP)
        val g = recent.mapNotNull { StatsMore.genreOf(s, it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }
        val a = recent.mapNotNull { it.author }.groupingBy { it }.eachCount().maxByOrNull { it.value }
        val (name, books) = if (a != null && a.value >= 3) "${a.key} era" to recent.filter { it.author == a.key }
            else if (g != null && g.value >= 2) "${g.key.lowercase()} era" to recent.filter { StatsMore.genreOf(s, it) == g.key }
            else return no("No clear era yet: your last books are all different", "Read two of a kind, or three by one author, and your era shows.")
        val since = books.mapNotNull { day(it.finishDay) }.minOrNull()
        val before = finished(s, 365, today).drop(recent.size).take(8).mapNotNull { StatsMore.genreOf(s, it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        return ok(Result(Look.COVERS, "Current era", "My $name", ink = 4,
            sub = listOfNotNull(since?.let { "since ${it.dayOfMonth} ${it.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}" }, "${books.size} of my last ${recent.size} books", before?.takeIf { !name.startsWith(it.lowercase()) }?.let { "before: ${it.lowercase()}" }).joinToString(" · "),
            books = books.take(6)))
    }

    /** The major arcana: (name, keywords). */
    private val ARCANA = listOf(
        "The Fool" to "beginnings · leaps", "The Magician" to "craft · will", "The High Priestess" to "intuition · secrets",
        "The Empress" to "abundance · care", "The Emperor" to "order · rule", "The Hierophant" to "tradition · teaching",
        "The Lovers" to "choice · bonds", "The Chariot" to "drive · victory", "Strength" to "courage · patience",
        "The Hermit" to "solitude · search", "Wheel of Fortune" to "turns · chance", "Justice" to "truth · balance",
        "The Hanged Man" to "pause · new eyes", "Death" to "endings · change", "Temperance" to "blend · calm",
        "The Devil" to "pull · temptation", "The Tower" to "upheaval · reveal", "The Star" to "hope · renewal",
        "The Moon" to "dreams · doubt", "The Sun" to "joy · clarity", "Judgement" to "awakening · reckoning", "The World" to "completion · arrival",
    )
    val QUESTIONS = listOf("Who am I becoming as a reader?", "What should I read next?", "What should I let go of?", "What's my next great book?")

    private fun tarot(s: Snapshot, input: Input): Out {
        val past = finished(s).take(12)
        val present = reading(s).firstOrNull() ?: past.firstOrNull()
        // The future is on your pile; with none, a favourite to read again.
        val future = pile(s).take(20).ifEmpty { past.sortedByDescending { it.rating ?: 0.0 }.filter { it.document != present?.document }.take(3) }
        if (past.isEmpty() || present == null || future.isEmpty()) return need("Needs 2 finished books (or one finished and one you're reading)", past.size + reading(s).size.coerceAtMost(1), 2, KEEP)
        val draws = input.draws.ifEmpty { listOf(3, 11, 17) }
        fun card(i: Int) = ARCANA[abs(draws.getOrElse(i) { i * 7 } * 7 + i * 3 + input.today.dayOfYear) % ARCANA.size]
        val p = past[abs(draws.getOrElse(0) { 0 }) % past.size]; val f = future[abs(draws.getOrElse(2) { 0 } * 3) % future.size]
        val c = listOf(card(0), card(1), card(2))
        val lines = listOf(
            "Looking back, ${p.displayTitle} taught you about ${c[0].second.substringBefore(" ·")}.",
            "Right now, ${present.displayTitle} is asking for ${c[1].second.substringAfter("· ")}.",
            "Ahead, ${f.displayTitle} waits on your shelf with ${c[2].second.substringBefore(" ·")} in it.",
        )
        val answer = when (input.question) {
            1 -> "Read ${QuoteCard.shortTitle(f.displayTitle)} next."
            2 -> "Let go of what you're forcing; ${QuoteCard.shortTitle(present.displayTitle)} knows."
            3 -> "Your next great book is closer than your pile thinks."
            else -> "You're becoming a reader of ${c[2].second.substringBefore(" ·")}."
        }
        return ok(Result(Look.TAROT, QUESTIONS.getOrElse(input.question) { QUESTIONS[0] }, answer, ink = 1,
            cards = listOf(Card(c[0].first, c[0].second, p, lines[0], "PAST"), Card(c[1].first, c[1].second, present, lines[1], "PRESENT"), Card(c[2].first, c[2].second, f, lines[2], "FUTURE"))))
    }

    // ---- the pile ----

    /**
     * Pile books added since [from]. A book's time is its last change, not when you added it, so a
     * day that brought in a crowd at once (an import or a tracker's first sync) isn't counted as you
     * adding them: those days are left out.
     */
    private fun addedSince(tbr: List<Book>, from: LocalDate): Int {
        val byDay = tbr.mapNotNull { day(it.timestamp) }.filter { it.isAfter(from) }.groupingBy { it }.eachCount()
        return byDay.filterValues { it < IMPORT_DAY }.values.sum()
    }
    private const val IMPORT_DAY = 10

    private fun survival(s: Snapshot, today: LocalDate): Out {
        val tbr = pile(s)
        if (tbr.isEmpty()) return no("Your to-read shelf is empty. You've already survived.")
        val pace = finished(s, 365, today).size
        val added = addedSince(tbr, today.minusDays(365))
        val net = pace - added
        val odds = if (pace == 0) 0.0 else (pace / max(added.toDouble(), 1.0)).coerceAtMost(1.0) * if (net > 0) 1.0 else 0.6
        val years = if (pace > 0) tbr.size / pace.toDouble() else Double.POSITIVE_INFINITY
        return ok(Result(Look.BIG, "TBR survival", if (odds >= 0.99) "You'll make it" else "Your odds of surviving your TBR", big = "${(odds * 100).roundToInt()}%", ink = 0,
            rows = listOfNotNull(
                Row("On the pile", num(tbr.size)),
                Row("Finished in a year", "$pace"),
                Row("Added in a year (about)", "$added"),
                if (years.isFinite()) Row("Done at this pace", "${today.year + years.roundToInt()}") else null,
                tbr.lastOrNull()?.let { Row("Waiting longest", it.displayTitle, it) },
            )))
    }

    private fun relationship(s: Snapshot, today: LocalDate): Out {
        val tbr = pile(s)
        if (tbr.isEmpty()) return no("Your to-read shelf is empty", "Add books you want to read (Want to Read) and this has something to say.")
        val added = addedSince(tbr, today.minusDays(30))
        val started = reading(s).count { day(it.startedAt)?.isAfter(today.minusDays(30)) == true }
        val status = when {
            added == 0 && started == 0 -> "On a break"
            added > started * 3 -> "It's complicated"
            started > added -> "Committed"
            else -> "Talking"
        }
        return ok(Result(Look.BIG, "Relationship status: me and my TBR", status, big = num(tbr.size), sub = "books on the pile", ink = 3,
            rows = listOf(Row("Added this month", "$added"), Row("Started this month", "$started")) + tbr.takeLast(1).map { Row("Ghosted longest", it.displayTitle, it) }))
    }

    /** Moods on your pile, most common first, for the mood picker. */
    fun pileMoods(s: Snapshot): List<String> = pile(s).flatMap { s.facts[it.document]?.moods.orEmpty() }.map { it.trim().lowercase() }
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(10)

    private fun mood(s: Snapshot, mood: String?): Out {
        val m = mood ?: return no("Pick a mood")
        val picks = pile(s).filter { b -> s.facts[b.document]?.moods.orEmpty().any { it.trim().lowercase() == m } }.sortedBy { it.pageCount ?: 400 }.take(3)
        if (picks.isEmpty()) return no("Nothing on your pile is $m", MOODS)
        return ok(Result(Look.COVERS, "In the mood for: $m", "Read ${QuoteCard.shortTitle(picks.first().displayTitle)} next", ink = 2, books = picks,
            sub = picks.joinToString(" · ") { b -> b.pageCount?.let { "${QuoteCard.shortTitle(b.displayTitle)} ($it p)" } ?: QuoteCard.shortTitle(b.displayTitle) }))
    }

    private fun seasonal(s: Snapshot, today: LocalDate): Out {
        val (name, words) = when (today.monthValue) {
            10 -> "Halloween" to listOf("horror", "dark", "gothic", "haunted", "ghost", "spooky")
            11, 12, 1 -> "winter nights" to listOf("cozy", "cosy", "heartwarming", "hopeful", "whimsical", "winter", "christmas")
            2 -> "Valentine's" to listOf("romance", "romantic", "love")
            3, 4, 5 -> "spring" to listOf("hopeful", "lighthearted", "funny", "inspiring")
            6, 7, 8 -> "summer" to listOf("adventurous", "fast-paced", "beach", "funny", "lighthearted")
            else -> "autumn" to listOf("mysterious", "reflective", "atmospheric", "dark academia")
        }
        val picks = pile(s).filter { has(s, it, *words.toTypedArray()) }.take(3)
        if (picks.isEmpty()) return no("Nothing on your pile fits $name yet", MOODS)
        return ok(Result(Look.COVERS, "Read for the season", "For $name: ${QuoteCard.shortTitle(picks.first().displayTitle)}", ink = 1, books = picks,
            sub = "From your to-read shelf, by its moods"))
    }

    private fun radar(s: Snapshot, today: LocalDate): Out {
        val now = today.atStartOfDay(zone).toEpochSecond()
        val coming = s.releases.values.filter { it.kind in setOf("book", "volume", "author") && (it.date ?: 0) > now && it.key !in s.releasesHidden }.sortedBy { it.date }.take(6)
        if (coming.isEmpty()) return no("Nothing dated coming in your series yet", "New books in the series and by the authors you read are found as Readync syncs; they show here once they have a date.")
        return ok(Result(Look.ROWS, "Release radar", "${coming.size} coming for you", ink = 4,
            rows = coming.map { r -> Row(r.title + (r.number?.let { " (#$it)" } ?: ""), day(r.date)?.let { "${it.dayOfMonth} ${it.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}" + if (it.year != today.year) " ${it.year}" else "" } ?: "") }))
    }

    private fun future(s: Snapshot, today: LocalDate): Out {
        val pace = finished(s, 365, today).size
        if (pace < 2) return need("Needs 2 books finished in the last year", pace, 2, KEEP)
        val pages = finished(s, 365, today).mapNotNull { it.pageCount }.sum()
        val to2030 = pace * (2030 - today.year) + (pace * (1 - today.dayOfYear / 365.0)).roundToInt()
        val tbr = pile(s).size
        return ok(Result(Look.BIG, "Your reading future", "books by the end of 2030", big = num(to2030), ink = 2,
            rows = listOfNotNull(
                Row("At your pace", "$pace a year"),
                pages.takeIf { it > 0 }?.let { Row("Pages by 2030", num(it * (2030 - today.year + 1))) },
                tbr.takeIf { it > 0 }?.let { Row("Your pile, cleared", "${today.year + (it / pace.toDouble()).roundToInt()}") },
                pile(s).firstOrNull()?.let { Row("Up next, probably", it.displayTitle, it) },
            )))
    }

    // ---- scores & roasts ----

    private fun roast(s: Snapshot, today: LocalDate): Out {
        val fin = finished(s)
        if (fin.size < 3) return need("Needs 3 finished books to roast", fin.size, 3, KEEP)
        val lines = ArrayList<String>()
        val stars = fin.mapNotNull { it.rating?.takeIf { r -> r > 0 } }
        if (stars.size >= 5 && stars.average() >= 4.3) lines += "You've given ${String.format(Locale.getDefault(), "%.1f", stars.average())} stars on average. Has a book ever disappointed you, or do you just love everyone?"
        if (stars.size >= 5 && stars.average() <= 3.0) lines += "Average ${String.format(Locale.getDefault(), "%.1f", stars.average())} stars. Authors fear you."
        val d = dnfs(s)
        if (d.size >= 3) lines += "${d.size} books left behind, usually around ${d.map { it.percent }.sorted()[d.size / 2]}% in. Commitment issues, but make it literary."
        val tbr = pile(s).size
        val pace = finished(s, 365, today).size.coerceAtLeast(1)
        if (tbr >= 30) lines += "$tbr books on your TBR at $pace a year. That's ${tbr / pace} years of homework you set yourself."
        val reading = reading(s).size
        if (reading >= 4) lines += "$reading books on the go at once. That's not reading, that's juggling."
        val w = ReadingSessions.fromJson(s.extras[ReadingSessions.KEY])
        if (w != null && w.nightShare >= 40) lines += "${w.nightShare}% of your reading happens after 9 pm. Sleep is for people with shorter books."
        val top = fin.take(30).mapNotNull { it.author }.groupingBy { it }.eachCount().maxByOrNull { it.value }
        if (top != null && top.value >= 4) lines += "${top.value} books by ${top.key} lately. Does ${top.key.substringAfterLast(' ')} know?"
        val long = fin.mapNotNull { it.pageCount }.average()
        if (long > 480) lines += "${long.roundToInt()} pages a book on average. You don't read books, you read furniture."
        if (long < 260) lines += "${long.roundToInt()} pages a book on average. Novellas count. Probably."
        val series = fin.count { s.facts[it.document]?.series != null }
        if (series >= fin.size * 0.7 && fin.size >= 6) lines += "${pct(series / fin.size.toDouble())} of what you finish is in a series. Standalones are just books that didn't try hard enough."
        if (s.priceWatch.size >= 10) lines += "Watching prices on ${s.priceWatch.size} books. Your wishlist has a wishlist."
        if (lines.size < 2) lines += "Honestly, a very reasonable shelf. That's the roast."
        val pick = lines.shuffled(java.util.Random(daySeed(today, "roast"))).take(5)
        return ok(Result(Look.LINES, "Roast my shelf", "Your shelf, roasted", ink = 0, rows = pick.map { Row(it) }))
    }

    private fun matrix(s: Snapshot, today: LocalDate): Out {
        val books = finished(s, 730, today).ifEmpty { finished(s) }.take(40)
        val pts = books.mapNotNull { b ->
            val f = s.facts[b.document] ?: return@mapNotNull null
            val x = f.reach ?: return@mapNotNull null
            val y = f.year ?: return@mapNotNull null
            val yy = (1f - ((today.year - y).coerceIn(0, 60) / 60f))
            Triple(1f - x, 1f - yy, b) // left: mainstream, top: new
        }
        if (pts.size < 3) return if (books.size < 3) need("Needs 3 finished books", books.size, 3, KEEP)
            else need("Needs 3 finished books with a first year and ratings", pts.size, 3, YEARS)
        val you = Triple(pts.map { it.first }.average().toFloat(), pts.map { it.second }.average().toFloat(), null as Book?)
        val where = (if (you.first < 0.5f) "mainstream" else "niche") + " " + (if (you.second < 0.5f) "trend chaser" else "old soul")
        return ok(Result(Look.QUAD, "Taste matrix · ${pts.size} books", "A $where", ink = 3, points = pts + you, axes = listOf("Mainstream", "Niche", "Trend chaser", "Old soul")))
    }

    private fun mainstream(s: Snapshot): Out {
        val fin = finished(s).take(60)
        // Each book's reach on its own site's scale (Hardcover, Open Library and Google Books count differently).
        val reach = fin.mapNotNull { s.facts[it.document]?.reach }.sorted()
        if (reach.size < 3) return if (fin.size < 3) need("Needs 3 finished books", fin.size, 3, KEEP)
            else need("Needs 3 finished books with ratings", reach.size, 3, YEARS)
        val g = reach[reach.size / 2]
        val median = fin.mapNotNull { s.facts[it.document]?.ratingsCount }.sorted().let { it[it.size / 2] }
        val head = when { g > 0.8f -> "Main character of the bestseller list"; g > 0.6f -> "Mostly mainstream"; g > 0.4f -> "A healthy mix"; g > 0.25f -> "Off the beaten shelf"; else -> "Deep cuts only" }
        val nichest = fin.filter { s.facts[it.document]?.reach != null }.minByOrNull { s.facts[it.document]!!.reach!! }
        return ok(Result(Look.GAUGE, "How mainstream?", head, big = "${(g * 100).roundToInt()}%", gauge = g, ends = "niche" to "mainstream", ink = 3,
            sub = "Your books' middle has ${num(median)} ratings", rows = listOfNotNull(nichest?.let { Row("Your deepest cut", it.displayTitle, it) })))
    }

    private fun pretentious(s: Snapshot): Out {
        val books = finished(s).take(60)
        if (books.size < 3) return need("Needs 3 finished books", books.size, 3, KEEP)
        val classics = books.count { (s.facts[it.document]?.year ?: 3000) < 1950 }
        val literary = books.count { has(s, it, "literary", "classic", "philosophy", "poetry", "translated", "booker", "pulitzer", "nobel") }
        val big = books.count { (it.pageCount ?: 0) > 600 }
        val g = ((classics * 1.2 + literary + big * 0.6) / books.size).toFloat().coerceIn(0f, 1f)
        val head = when { g > 0.7f -> "Reads Proust on the train"; g > 0.45f -> "Owns a tote bag with a quote on it"; g > 0.25f -> "Pretentious on weekends"; else -> "Refreshingly unpretentious" }
        return ok(Result(Look.GAUGE, "How pretentious?", head, big = "${(g * 100).roundToInt()}%", gauge = g, ends = "airport" to "Proust", ink = 4,
            rows = listOf(Row("Older than 1950", "$classics"), Row("Literary or prize-ish", "$literary"), Row("Over 600 pages", "$big"))))
    }

    private fun dayOne(s: Snapshot): Out {
        val books = finished(s).take(80)
        val dated = books.mapNotNull { b -> val y = s.facts[b.document]?.year ?: return@mapNotNull null; val st = day(b.startedAt ?: b.finishDay) ?: return@mapNotNull null; Triple(b, y, st.year - y) }
        if (dated.size < 3) return if (books.size < 3) need("Needs 3 finished books", books.size, 3, KEEP)
            else need("Needs 3 finished books with a first year", dated.size, 3, YEARS)
        val same = dated.filter { it.third <= 0 }
        val share = same.size / dated.size.toDouble()
        return ok(Result(Look.BIG, "Day-one reader", when { share >= 0.5 -> "First in line"; share >= 0.2 -> "Keeps up"; else -> "Waits for the reviews" }, big = pct(share), ink = 2,
            sub = "of your books read the year they came out", books = same.map { it.first }.take(4),
            rows = dated.maxByOrNull { it.third }?.let { listOf(Row("Longest wait", "${it.third} years", it.first)) }.orEmpty()))
    }

    private fun money(s: Snapshot, today: LocalDate): Out {
        val loans = CardStats.loans(s, today.minusDays(365) to today)
        val watched = s.priceWatch.size
        if (loans.isEmpty() && watched == 0) return if (io.github.prithirajn.readync.Edition.full) no("Needs Libby loans or books with prices watched", "Link Libby under Sync, or follow a book's price on Deals.") else no("Needs books with prices watched", "Follow a book's price on Deals.")
        val drops = s.priceWatch.mapNotNull { (doc, w) -> val p = w.history.mapNotNull { it.price }.filter { it > 0 }; if (p.size >= 2) Triple(s.books[doc], p.max(), p.last()) else null }
        val best = drops.maxByOrNull { it.second - it.third }
        return ok(Result(Look.ROWS, "Book money · last 12 months", if (loans.isNotEmpty()) "${loans.size} borrowed free" else "$watched watched", ink = 1,
            rows = listOfNotNull(
                loans.takeIf { it.isNotEmpty() }?.let { Row("Borrowed from the library", "${it.size} books") },
                loans.mapNotNull { it.price }.takeIf { it.isNotEmpty() }?.let { Row("What they'd have cost", io.github.prithirajn.readync.data.Money.format(it.sum(), whole = true)) },
                Row("Prices you watch", "$watched books"),
                best?.takeIf { it.second > it.third }?.let { Row("Biggest drop: " + (it.first?.displayTitle ?: "a book"), "${io.github.prithirajn.readync.data.Money.format(it.second, s.priceWatch[it.first?.document]?.currency ?: io.github.prithirajn.readync.data.Regions.current.currency, whole = true)} → ${io.github.prithirajn.readync.data.Money.format(it.third, s.priceWatch[it.first?.document]?.currency ?: io.github.prithirajn.readync.data.Regions.current.currency, whole = true)}", it.first) },
            )))
    }

    // ---- packs ----

    private fun coffee(s: Snapshot): Out {
        val b = reading(s).firstOrNull() ?: finished(s).firstOrNull() ?: return need("Needs a book you're reading or have finished", 0, 1, "Start a book, or mark one you've read as finished.")
        val p = b.pageCount ?: 350
        val tagged = traits(s, b).isNotEmpty()
        val size = when { p < 220 -> "Short"; p < 380 -> "Tall"; p < 560 -> "Grande"; else -> "Venti" }
        val roast = when { has(s, b, "dark", "horror", "grimdark", "tense", "sad") -> "dark roast"; has(s, b, "light", "funny", "cozy", "cosy", "lighthearted") -> "light roast"; else -> "medium roast" }
        val milk = when { has(s, b, "romance", "romantic") -> "extra oat milk"; has(s, b, "emotional") -> "warm milk"; else -> "no milk" }
        val sugar = when { has(s, b, "funny", "hopeful", "cozy", "cosy", "whimsical") -> "two sugars"; has(s, b, "dark", "grimdark") -> "no sugar"; else -> "one sugar" }
        val shot = if (has(s, b, "fast-paced", "fast paced", "thriller")) ", extra shot" else ""
        return ok(Result(Look.PAIR, "My book as a coffee order", "$size $roast, $milk, $sugar$shot", books = listOf(b), ink = 1,
            rows = listOf(Row("Size", b.pageCount?.let { "$it pages" } ?: "pages unknown"), Row("Roast", s.facts[b.document]?.moods?.firstOrNull()?.lowercase() ?: "—")),
            hint = if (!tagged) "${b.displayTitle} has no moods yet, so this is the house blend. $MOODS" else null))
    }

    private fun bag(s: Snapshot): Out {
        val cur = reading(s).firstOrNull()
        val fin = finished(s).firstOrNull()
        if (cur == null && fin == null) return need("Needs a book you're reading or have finished", 0, 1, "Start a book, or mark one you've read as finished.")
        val device = when {
            s.books.values.any { it.origin == null && it.document.length == 32 } || s.extras.keys.any { it.startsWith("device.") } -> "a CrossPoint reader"
            s.books.values.any { it.origin == "kindle" } -> "a Kindle"
            s.books.values.any { it.origin == "audible" } -> "headphones (Audible)"
            else -> "a paperback"
        }
        val word = CardStats.hotspots(s, Highlights.all(s).takeLast(400))?.word
        val drink = if ((ReadingSessions.fromJson(s.extras[ReadingSessions.KEY])?.nightShare ?: 0) >= 40) "chamomile tea (it's late)" else "a coffee gone cold"
        return ok(Result(Look.ROWS, "What's in my reading bag", "The ${(cur ?: fin)?.let { StatsMore.genreOf(s, it)?.lowercase() } ?: "reader"} starter pack", ink = 3,
            rows = listOfNotNull(
                cur?.let { Row("The current read", it.displayTitle, it) },
                fin?.let { Row("The one I won't shut up about", it.displayTitle, it) },
                Row("To read it on", device),
                word?.let { Row("The word I underline most", "“$it”") },
                Row("To drink", drink),
                Row("Pile at home", "${pile(s).size} more"),
            )))
    }

    private fun onShelf(s: Snapshot, today: LocalDate): Out {
        val cur = reading(s).take(2)
        val fin = finished(s).take(3)
        if (cur.isEmpty() && fin.isEmpty()) return need("Needs a book you're reading or have finished", 0, 1, "Start a book, or mark one you've read as finished.")
        val obsession = finished(s, 90, today).mapNotNull { StatsMore.genreOf(s, it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val q = Highlights.all(s).filter { it.clip.text.length in 30..160 }.maxByOrNull { it.clip.createdAt }?.clip?.text
        return ok(Result(Look.ROWS, "On my shelf right now", cur.firstOrNull()?.let { "Reading ${QuoteCard.shortTitle(it.displayTitle)}" } ?: "Just finished ${QuoteCard.shortTitle(fin.first().displayTitle)}", ink = 2,
            rows = cur.map { Row("Reading", "${it.percent}%", it) } + fin.map { Row("Just finished", it.rating?.takeIf { r -> r > 0 }?.let { r -> "★".repeat(r.roundToInt()) } ?: "", it) },
            sub = obsession?.let { "Obsessed with: ${it.lowercase()}" }, quote = q))
    }

    private fun nook(s: Snapshot, today: LocalDate): Out {
        val books = finished(s, 365, today).ifEmpty { finished(s) }.take(30)
        if (books.size < 3) return need("Needs 3 finished books", books.size, 3, KEEP)
        return ok(Result(Look.NOOK, "My reading nook", "${books.size} books on the shelves", books = books, ink = 4))
    }

    private fun pinnedFive(s: Snapshot): Out {
        val p = pinned(s)
        if (p.isEmpty()) return no("Pick your five")
        return ok(Result(Look.COVERS, "All-time five", "My hall of fame", books = p, ranked = true, ink = 0, sub = "picked by me, not the stats"))
    }

    // ---- looking back ----

    private fun thenNow(s: Snapshot, today: LocalDate): Out {
        val now = finished(s, 365, today)
        val then = s.books.values.filter { it.status == ReadStatus.FINISHED && day(it.finishDay)?.let { d -> d.isBefore(today.minusDays(365)) && d.isAfter(today.minusDays(730)) } == true }
        if (now.size < 3 || then.size < 3) return need("Needs 3 finished books in each of the last two years (${then.size} last year, ${now.size} this year)", minOf(now.size, then.size), 3,
            "Keep reading: this compares the last twelve months with the twelve before. Books you finished before Readync count once they're in your library with their dates.")
        fun mix(l: List<Book>) = l.mapNotNull { StatsMore.genreOf(s, it) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(4).map { it.key to it.value / l.size.toFloat() }
        val a = mix(then); val b = mix(now)
        if (a.isEmpty() || b.isEmpty()) return no("Your books from these two years have no genres yet", TAGS)
        val changed = a.firstOrNull()?.first != b.firstOrNull()?.first
        return ok(Result(Look.BARS, "Then vs now", if (changed) "${a.firstOrNull()?.first ?: "?"} → ${b.firstOrNull()?.first ?: "?"}" else "Still ${b.firstOrNull()?.first?.lowercase() ?: "the same"}", ink = 2,
            sub = "${then.size} books a year ago, ${now.size} this year",
            // The last twelve months against the twelve before (not calendar years).
            rows = a.map { Row("Then: ${it.first}", pct(it.second.toDouble()), frac = it.second, ink = 4) } + b.map { Row("Now: ${it.first}", pct(it.second.toDouble()), frac = it.second, ink = 0) }))
    }

    // ---- games ----

    /** The cup's field: up to 8 of the year's finished books, the best-rated first. */
    fun cupField(s: Snapshot, today: LocalDate = LocalDate.now()): List<Book> =
        finished(s, 365, today).ifEmpty { finished(s) }.sortedByDescending { it.rating ?: 0.0 }.take(8).let { l -> if (l.size >= 8) l else l.take(if (l.size >= 4) 4 else 0) }

    private fun cup(s: Snapshot, today: LocalDate): Out {
        val raw = s.extras["play.cup"] ?: return no("Play the cup first")
        val docs = raw.split('\n')
        val champ = s.books[docs.first()] ?: return no("Play the cup again")
        val runner = docs.getOrNull(1)?.let { s.books[it] }
        return ok(Result(Look.PAIR, "Book World Cup ${today.year}", "${QuoteCard.shortTitle(champ.displayTitle)} wins", books = listOfNotNull(champ, runner), ink = 0,
            sub = runner?.let { "Beat ${QuoteCard.shortTitle(it.displayTitle)} in the final" },
            rows = docs.drop(2).mapNotNull { s.books[it] }.map { Row("Semi-finalist", it.displayTitle, it) }))
    }

    /** Finished books without stars, newest first: what Rate recent reads asks about. */
    fun unrated(s: Snapshot): List<Book> = finished(s).filter { (it.rating ?: 0.0) <= 0.0 }.take(20)

    private fun rated(s: Snapshot, today: LocalDate): Out {
        val r = finished(s, 120, today).filter { (it.rating ?: 0.0) > 0 }.take(9)
        if (r.isEmpty()) return no("Rate a few first")
        return ok(Result(Look.COVERS, "Recently rated", "My last ${r.size} reads, rated", books = r, ink = 1))
    }
}
