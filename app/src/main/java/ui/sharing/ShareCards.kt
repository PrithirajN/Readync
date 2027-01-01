package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.sync.counted
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.BookFacts
import io.github.prithirajn.readync.data.PositionPoint
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.HighlightPosition
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.sync.ReadingSessions
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Share cards: single pictures made from your reading, in the app's riso look (spot inks on the
 * dark plum page by night, or on warm paper), as a story, a 4:5 post or a square. Some are about a
 * stretch of time (a month or a year: a till receipt, a tier list, trope bingo, when in the day you
 * read…), some about one book (a boarding pass, its library card of days read, its heartbeat…).
 * The numbers come from [CardStats] and the Stats tab's own rules, so a card says what Stats says.
 */
internal object ShareCards {

    enum class Size(val label: String, val w: Int, val h: Int) {
        STORY("Story", 1080, 1920), POST("4:5", 1080, 1350), SQUARE("Square", 1080, 1080),
    }

    /** Every card. [book] ones are made on a book's page; the rest for a month or a year. */
    /** How the cards for a stretch of time are sorted in the list. */
    enum class Group(val label: String) { STORY("Stories"), WRAP("Wrap-ups"), BEST("Favourites"), CHART("By month and genre"), FUN("Just for fun"), MORE("Classics") }

    enum class Kind(val label: String, val line: String, val book: Boolean = false, val group: Group = Group.MORE) {
        // ---- a stretch of time ----
        RECEIPT("Reading receipt", "The stretch as a till slip: books, pages, hours"),
        CALENDAR("Month calendar", "Covers on the days you finished, dots on days you read"),
        COLLAGE("Cover collage", "Everything you finished, with your stars"),
        STREAK("Streak", "Days in a row, and the days you read"),
        GOAL("Yearly goal", "How far along your goal you are"),
        MOODS("Mood map", "The moods and genres of what you read"),
        TIERS("Tier list", "Your books sorted S to D by your stars"),
        BINGO("Trope bingo", "Filled in by the tropes of what you finished"),
        ATOZ("A to Z", "A book for each letter you've covered"),
        TOWER("Book tower", "What you finished, stacked, and as tall as what"),
        FINGERPRINT("Reading fingerprint", "When in the day you read, from your CrossPoint"),
        CROWD("You vs the world", "Your stars against other readers'"),
        DNF("DNF graveyard", "Where the books you stopped were left"),
        SPEED("Speedometer", "Pages an hour, by genre"),
        HOTSPOTS("Highlight hotspots", "Where in books you mark, and your word"),
        LIBRARY("Library card", "What the library lent you, and saved you"),
        CHAPTERS_ALL("Web novel chapters", "Chapters read in the stories you follow"),
        // ---- 31 Dec: what happened, not how much (StoryCards) ----
        ALMOST("The one I almost quit", "The book you left the longest, and what happened when you came back", group = Group.STORY),
        NIGHT("The night it got me", "The one sitting you couldn't stop", group = Group.STORY),
        QUIZ("Two truths and a lie", "Friends guess which thing about your reading isn't true", group = Group.STORY),
        GUESS("Guess the book", "One line you marked, and a cover down to a few squares", group = Group.STORY),
        POEM("A poem by my books", "The lines you marked, blacked out until a poem is left", group = Group.STORY),
        NOVEL("If it were a novel", "Everything you read, as one book with one blurb", group = Group.STORY),
        CHAIN("It started with this one", "The thread that runs from one book to the next", group = Group.STORY),
        RACE("Raced and crawled", "One book's cover, stretched by the time each part took you", group = Group.STORY),
        SEALED("Sealed until next year", "Guesses about your next year; Readync marks them when it's over", group = Group.STORY),
        // ---- 31 Dec: thirty more, each its own picture (WrapCards) ----
        MOSAIC("Cover mosaic", "Every cover by colour, with your numbers set among them", group = Group.WRAP),
        BENTO("Bento box", "Your whole stretch in tidy tiles", group = Group.WRAP),
        NEWSPAPER("Front page", "Your reading made the headlines", group = Group.WRAP),
        MAGAZINE("Magazine cover", "Your favourite on the cover, your reading as the cover lines", group = Group.WRAP),
        FILM("Contact sheet", "What you finished as frames on a roll of film", group = Group.WRAP),
        VERSUS("Then and now", "This stretch against the one before, papered with their books", group = Group.WRAP),
        PODIUM("Podium", "Your three best, on the steps", group = Group.BEST),
        POLAROIDS("Superlatives", "The longest, the quickest, the oldest, as snapshots", group = Group.BEST),
        FESTIVAL("The people I read", "Your authors, each with their books", group = Group.BEST),
        VINYL("Top ten", "Your best, in order", group = Group.BEST),
        PERSONA("Reader type", "Four letters for how you read, on the books that say so", group = Group.BEST),
        SWATCHES("Paint chips", "The colours of your covers", group = Group.BEST),
        SKYLINE("Stacks", "A pile of covers for every month", group = Group.CHART),
        STREAM("Shelf by shelf", "Your genres, each a row of its books", group = Group.CHART),
        RAYS("Wheel", "Every cover in a ring, in the order you finished them", group = Group.CHART),
        TIMEMACHINE("Time machine", "The years your books were first published", group = Group.CHART),
        ELEMENTS("Periodic table", "Your books as elements, coloured by genre", group = Group.FUN),
        BOARD("Board game", "The books you finished, square by square", group = Group.FUN),
        // ---- one book ----
        NOW("Currently reading", "The cover, how far, and what's left", true),
        PLAYING("Now playing", "A music player, with your real time left", true),
        SESSION("Reading session", "Your last sitting with it", true),
        BOARDING("Boarding pass", "Start to finish as a flight", true),
        DUE("Library date card", "Each day you read it, stamped", true),
        BARCODE("Book barcode", "Where your time went, and where you marked", true),
        TRADING("Trading card", "The book as a collectible, with your stats", true),
        HEARTBEAT("Book heartbeat", "Your pace through it, as an ECG", true),
        REPORT("Book report", "A finished book in numbers", true),
        FEELINGS("Feelings", "Your stars and how it made you feel", true),
        CHAPTERS("Chapters this week", "How far you got in this story", true),
    }

    // ---- the look ----

    class Look(val dark: Boolean) {
        val bg = if (dark) 0xFF140A0F.toInt() else 0xFFF2F1E6.toInt()
        val fg = if (dark) 0xFFF5EAD8.toInt() else 0xFF1E1A16.toInt()
        val dim = if (dark) 0xFFB9A595.toInt() else 0xFF6E665C.toInt()
        val faint = if (dark) 0xFF2E1D25.toInt() else 0xFFE0DDCF.toInt()
        val dots = if (dark) 0x14FFFFFF else 0x14000000
        /** Red, amber, teal, pink, blue: the app's five spot inks. */
        val inks: IntArray = if (dark) intArrayOf(0xFFFF4152.toInt(), 0xFFFFB511.toInt(), 0xFF19C2B2.toInt(), 0xFFFF6FB5.toInt(), 0xFF7D96FF.toInt())
            else intArrayOf(0xFFE8323F.toInt(), 0xFFF5A800.toInt(), 0xFF12A493.toInt(), 0xFFF2559D.toInt(), 0xFF5B73F2.toInt())
        val onInk = 0xFF14080B.toInt()
        val red get() = inks[0]
        val amber get() = inks[1]
        val teal get() = inks[2]
        val pink get() = inks[3]
        val blue get() = inks[4]
        /** Paper for things printed on paper (a receipt, a ticket, a library card). */
        val slip = if (dark) 0xFFF3ECDF.toInt() else 0xFFFFFFFF.toInt()
        val slipInk = 0xFF1A1414.toInt()
    }

    /** One card being drawn: the canvas, a cursor down the page, and the pieces every card uses. */
    class Pad(val context: Context, val look: Look, val size: Size, reuse: Bitmap? = null, private val covers: MutableMap<String, Bitmap?> = HashMap()) {
        val w = size.w
        val h = size.h
        /** [reuse]: a bitmap of this size to draw over (frames of an animation), else a new one. */
        val bmp: Bitmap = reuse?.takeIf { it.width == size.w && it.height == size.h && it.isMutable } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val f = Ink.faces(context)
        val m = 84f
        val tall = size == Size.STORY
        val sq = size == Size.SQUARE
        var y = if (tall) 170f else 92f
        /** Where the card's content ends (the mark sits below). */
        val bottom get() = h - (if (tall) 150f else 96f)

        init {
            cv.drawColor(look.bg)
            val p = paint(look.dots)
            var yy = 11f
            while (yy < h) { var xx = 11f; while (xx < w) { cv.drawCircle(xx, yy, 1.8f, p); xx += 22f }; yy += 22f }
        }

        fun paint(c: Int, stroke: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c
            if (stroke > 0) { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        }

        fun tp(face: Typeface, size: Float, c: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = size; color = c }

        /** Small capitals at the top, in amber. */
        fun kicker(t: String, color: Int = look.amber) {
            Ink.line(cv, t.uppercase(), m, y + 26f, f.mono, if (sq) 26f else 28f, color, w - 2 * m, spacing = 0.14f)
            y += if (sq) 52f else 62f
        }

        /** A heading, shrunk to fit [lines] lines. */
        fun title(t: String, start: Float = if (sq) 76f else 92f, lines: Int = 2, color: Int = look.fg, face: Typeface = f.loraBold, x: Float = m, width: Float = w - 2 * m, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL) {
            val l = Ink.fit(t, tp(face, start, color), width.toInt(), (start * 1.18f * lines).toInt(), start, start * 0.55f, 1.08f, align)
            Ink.text(cv, l, x, y); y += l.height + 14f
        }

        /** A line or two of plain words. */
        fun words(t: String, size: Float = if (sq) 30f else 34f, color: Int = look.dim, lines: Int = 3, face: Typeface = f.inter, x: Float = m, width: Float = w - 2 * m, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL) {
            val l = Ink.layout(t, tp(face, size, color), width.toInt(), 1.22f, lines, align)
            Ink.text(cv, l, x, y); y += l.height + 12f
        }

        /** A big number, tight like a poster's. */
        fun big(t: String, size: Float = if (sq) 150f else 190f, color: Int = look.fg) {
            Ink.bigNumber(cv, t, m - 6f, y + size * 0.78f, size, w - 2 * m, color, f.interBold)
            y += size * 0.9f
        }

        /** Words at the foot, above the mark; returns where they start (the content above stops there). */
        fun foot(t: String?, size: Float = if (sq) 28f else 32f, color: Int = look.dim): Float {
            if (t.isNullOrBlank()) return bottom
            val l = Ink.layout(t, tp(f.inter, size, color), (w - 2 * m).toInt(), 1.22f, 3)
            val top = bottom - l.height
            Ink.text(cv, l, m, top)
            return top - 26f
        }

        /** The box left for a card's picture, from the cursor down to [until]. */
        fun box(until: Float = bottom): RectF = RectF(m, y, w - m, max(y + 40f, until))

        /** The mark's colours where a card has its own background; null for the look's. */
        var markInk: Int? = null

        /** A small copy, for cards with many covers. */
        fun small(b: Book): Bitmap? = covers.getOrPut(b.document + "@s") { covers[b.document] ?: b.coverUrl?.let { runCatching { CoverCache.load(context, it, 300) }.getOrNull() } }

        /** Fetches many covers side by side before they're drawn one by one. */
        fun warm(books: List<Book>) {
            val need = books.filter { it.coverUrl != null && CoverCache.cached(it.coverUrl) == null }
            if (need.size < 3) return
            val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
            try { need.map { b -> pool.submit { runCatching { CoverCache.load(context, b.coverUrl!!, 300) } } }.forEach { runCatching { it.get(20, java.util.concurrent.TimeUnit.SECONDS) } } }
            finally { pool.shutdownNow() }
        }

        fun cover(b: Book): Bitmap? = covers.getOrPut(b.document) { b.coverUrl?.let { runCatching { CoverCache.load(context, it, 700) }.getOrNull() } }

        /** A book's cover filling [r] (cropped), or a block of ink with its title when there's no cover. */
        fun book(b: Book, r: RectF, radius: Float = 10f, ink: Int = look.inks[abs(b.document.hashCode()) % 5], small: Boolean = false) {
            val c = if (small) small(b) else cover(b)
            if (c != null) Ink.drawCover(cv, c, r, radius)
            else {
                cv.drawRoundRect(r, radius, radius, paint(ink))
                if (r.width() > 60f) {
                    // No word broken across two lines.
                    val t = QuoteCard.shortTitle(b.displayTitle); val word = tp(f.loraBold, 100f, 0).let { q -> t.split(' ').maxOf { q.measureText(it) } } / 100f
                    val ts = min(r.width() * 0.16f, r.width() * 0.8f / max(word, 0.01f)).coerceAtLeast(8f)
                    val l = Ink.fit(t, tp(f.loraBold, ts, look.onInk), (r.width() * 0.84f).toInt(), (r.height() * 0.8f).toInt(), ts, min(10f, ts), 1.05f, Layout.Alignment.ALIGN_CENTER)
                    Ink.text(cv, l, r.left + r.width() * 0.08f, r.top + r.height() * 0.1f)
                }
            }
        }

        /** Riso's two-ink look: a shape printed in [ink], with a second pass in [off] a little out of register. */
        fun riso(r: RectF, ink: Int, off: Int, radius: Float = 12f) {
            cv.drawRoundRect(RectF(r.left + 7f, r.top + 7f, r.right + 7f, r.bottom + 7f), radius, radius, paint(Ink.alpha(off, 150)))
            cv.drawRoundRect(r, radius, radius, paint(ink))
        }

        /** Just the stars, with a half where there is one: "★★★★½". */
        fun stars(r: Double): String = Math.round(r * 2).toInt().coerceIn(0, 10).let { "★".repeat(it / 2) + if (it % 2 == 1) "½" else "" }

        fun done(): Bitmap { mark(); return bmp }

        fun mark() {
            val t = "MADE WITH " + io.github.prithirajn.readync.Edition.name.uppercase()
            val p = tp(f.mono, 22f, markInk ?: look.dim).apply { letterSpacing = 0.12f }
            val tw = p.measureText(t)
            val yy = h - (if (tall) 70f else 44f)
            val left = (w - tw - 26f) / 2
            cv.drawCircle(left + 7f, yy - 8f, 7f, paint(markInk ?: look.red))
            cv.drawText(t, left + 26f, yy, p)
        }
    }

    // ---- what a card is drawn from ----

    /** The stretches a card can be about. */
    enum class Span(val label: String, val period: Wrapped.Period? = null) {
        WEEK("This week"), THIS_MONTH("This month", Wrapped.Period.THIS_MONTH), LAST_MONTH("Last month", Wrapped.Period.LAST_MONTH),
        MONTHS3("3 months"), THIS_YEAR("This year", Wrapped.Period.THIS_YEAR), LAST_YEAR("Last year", Wrapped.Period.LAST_YEAR), ALL("All time");
        companion object { fun of(p: Wrapped.Period) = entries.first { it.period == p } }
    }

    /** A stretch of time and what happened in it. */
    class Stretch(val whole: Snapshot, val span: Span, today: LocalDate = LocalDate.now()) {
        constructor(whole: Snapshot, period: Wrapped.Period, today: LocalDate = LocalDate.now()) : this(whole, Span.of(period), today)

        /** Without the books left out of your stats; [whole] is for days in a row. */
        val s: Snapshot = whole.counted()
        val range = CardStats.range(span, whole, today)
        val month = span == Span.THIS_MONTH || span == Span.LAST_MONTH
        val year = span == Span.THIS_YEAR || span == Span.LAST_YEAR
        /** What the stretch is called in a sentence: "the book of the week". */
        val noun: String = when (span) { Span.WEEK -> "the week"; Span.THIS_MONTH, Span.LAST_MONTH -> "the month"; Span.MONTHS3 -> "three months"; Span.THIS_YEAR, Span.LAST_YEAR -> "the year"; Span.ALL -> "all time" }
        val label: String = when (span) {
            Span.THIS_MONTH, Span.LAST_MONTH -> range.first.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + range.first.year
            Span.THIS_YEAR, Span.LAST_YEAR -> range.first.year.toString()
            Span.WEEK -> (if (range.first.month == range.second.month) range.first.dayOfMonth.toString() else shortDate(range.first)) + "–" + shortDate(range.second)
            Span.MONTHS3 -> range.first.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + "–" + range.second.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " " + range.second.year
            Span.ALL -> "All time"
        }
        val d: Wrapped.Data by lazy { span.period?.let { Wrapped.data(whole, it, today) } ?: Wrapped.between(whole, range.first, range.second, label) }
        val finished: List<Book> by lazy { CardStats.finished(s, range) }
        /** A reason as it reads for this stretch: "this week", "across all your reading". */
        fun say(why: String): String = when (span) {
            Span.ALL -> why.replace("in $label", "across all your reading").replace(label, "all your reading")
            Span.WEEK -> why.replace("in $label", "this week").replace(label, "this week")
            else -> why
        }

        val clips: List<Highlights.Item> by lazy {
            Highlights.all(s).filter { it.clip.createdAt > 0 && Instant.ofEpochSecond(it.clip.createdAt).atZone(ZoneId.systemDefault()).toLocalDate().let { d -> !d.isBefore(range.first) && !d.isAfter(range.second) } }
        }
    }

    /** One book and what's known of your reading of it. */
    class OfBook(val s: Snapshot, val b: Book) {
        val rd: BookRecap.Data by lazy { BookRecap.data(s, b) }
        val pts: List<PositionPoint> get() = s.positions[b.document].orEmpty()
        val facts: BookFacts? get() = s.facts[b.document]
        val pages: Int? get() = b.pageCount?.takeIf { it > 0 }
        val marks: List<Double> by lazy {
            Highlights.forBook(s, b.document).mapNotNull { it.clip.percent ?: HighlightPosition.estimate(it.clip, pts) }.filter { it in 0.0..1.0 }
        }
    }

    /** Extra choices a few cards take: how you felt (Feelings), and a book's usual price (Library card). */
    class Options(val feelings: Map<String, Int> = emptyMap(), val bookPrice: Double = 0.0, val currency: String = "",
        /** A story card's second picture (the answer), which of its many it is, and the letter you sealed. */
        val page: Int = 0, val seed: Int = 0, val sealed: StoryStats.Sealed? = null)

    /** The picture, or why it can't be made. */
    class Made(val bmp: Bitmap?, val why: String?)

    fun make(context: Context, kind: Kind, look: Look, size: Size, stretch: Stretch?, book: OfBook?, opt: Options = Options()): Made = runCatching {
        val pad = Pad(context, look, size)
        val why: String? = if (kind.book) {
            val ob = book ?: return Made(null, "Open a book to make this")
            when (kind) {
                Kind.NOW -> now(pad, ob)
                Kind.PLAYING -> playing(pad, ob)
                Kind.SESSION -> session(pad, ob)
                Kind.BOARDING -> boarding(pad, ob)
                Kind.DUE -> due(pad, ob)
                Kind.BARCODE -> barcode(pad, ob)
                Kind.TRADING -> trading(pad, ob)
                Kind.HEARTBEAT -> heartbeat(pad, ob)
                Kind.REPORT -> report(pad, ob)
                Kind.FEELINGS -> feelings(pad, ob, opt.feelings)
                Kind.CHAPTERS -> chapters(pad, ob)
                else -> "Not a book card"
            }
        } else {
            val st = stretch ?: return Made(null, "Pick a month or a year")
            when (kind) {
                Kind.RECEIPT -> receipt(pad, st)
                Kind.CALENDAR -> calendar(pad, st)
                Kind.COLLAGE -> collage(pad, st)
                Kind.STREAK -> streak(pad, st)
                Kind.GOAL -> goal(pad, st)
                Kind.MOODS -> moods(pad, st)
                Kind.TIERS -> tiers(pad, st)
                Kind.BINGO -> bingo(pad, st)
                Kind.ATOZ -> aToZ(pad, st)
                Kind.TOWER -> tower(pad, st)
                Kind.FINGERPRINT -> fingerprint(pad, st)
                Kind.CROWD -> crowd(pad, st)
                Kind.DNF -> dnf(pad, st)
                Kind.SPEED -> speed(pad, st)
                Kind.HOTSPOTS -> hotspots(pad, st)
                Kind.LIBRARY -> library(pad, st, opt)
                Kind.CHAPTERS_ALL -> chaptersAll(pad, st)
                else -> if (kind.group == Group.STORY) StoryCards.draw(pad, kind, st, opt) else WrapCards.draw(pad, kind, st)
            }
        }
        if (why != null) Made(null, stretch?.say(why) ?: why) else Made(pad.done(), null)
    }.getOrElse { Made(null, "Couldn't draw it") }

    private fun num(n: Int) = String.format(Locale.getDefault(), "%,d", n)
    private fun one(v: Double) = String.format(Locale.getDefault(), "%.1f", v)
    private fun hours(min: Int) = if (min < 60) "${min}m" else "${min / 60}h ${"%02d".format(min % 60)}m"
    private fun day(sec: Long?) = sec?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).toLocalDate() }
    private fun shortDate(d: LocalDate) = "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}"
    private fun hourName(h: Int) = when (h) { 0 -> "midnight"; 12 -> "noon"; in 1..11 -> "$h am"; else -> "${h - 12} pm" }

    // =====================================================================
    // A stretch of time
    // =====================================================================

    private fun receipt(p: Pad, st: Stretch): String? {
        val d = st.d
        if (d.finished.isEmpty() && d.pages == 0) return "Nothing read in ${st.label} yet"
        val l = p.look
        val sw = p.w * (if (p.sq) 0.74f else 0.8f)
        val x0 = (p.w - sw) / 2; val x1 = x0 + sw
        val lineH = if (p.sq) 38f else 44f
        val mono = p.tp(p.f.mono, if (p.sq) 26f else 30f, l.slipInk)
        val fixed = 12 // header, rules, totals, barcode, thanks
        val room = ((p.bottom - p.y - 60f) / lineH).toInt() - fixed
        val books = d.finished.take(room.coerceAtLeast(1))
        val more = d.finished.size - books.size
        val rows = fixed + books.size + (if (more > 0) 1 else 0)
        val top = p.y + 10f
        val bot = min(p.bottom, top + rows * lineH + 60f)
        // The slip, its bottom edge torn.
        val path = Path().apply {
            moveTo(x0, top); lineTo(x1, top); lineTo(x1, bot)
            var x = x1; var up = true
            while (x > x0) { x -= 18f; lineTo(max(x, x0), if (up) bot - 14f else bot); up = !up }
            close()
        }
        p.cv.drawPath(Path(path).apply { offset(8f, 10f) }, p.paint(0x40000000))
        p.cv.drawPath(path, p.paint(l.slip))
        var y = top + 50f
        fun center(t: String, bold: Boolean = false) {
            val tp = TextPaint(mono).apply { textAlign = Paint.Align.CENTER; if (bold) typeface = Typeface.create(p.f.mono, Typeface.BOLD) }
            p.cv.drawText(t, p.w / 2f, y, tp); y += lineH
        }
        fun row(a: String, b: String, bold: Boolean = false) {
            val tp = TextPaint(mono).apply { if (bold) typeface = Typeface.create(p.f.mono, Typeface.BOLD) }
            val bw = tp.measureText(b)
            p.cv.drawText(android.text.TextUtils.ellipsize(a, tp, sw - 80f - bw - 20f, android.text.TextUtils.TruncateAt.END).toString(), x0 + 40f, y, tp)
            p.cv.drawText(b, x1 - 40f - bw, y, tp); y += lineH
        }
        fun rule() { p.cv.drawLine(x0 + 30f, y - lineH * 0.45f, x1 - 30f, y - lineH * 0.45f, p.paint(l.slipInk, 2f).apply { pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f) }); y += lineH * 0.4f }
        center(io.github.prithirajn.readync.Edition.name.uppercase() + " BOOKSHOP", bold = true)
        center(st.label.uppercase() + " · #" + "%04d".format(abs(st.label.hashCode()) % 10000))
        rule()
        for (b in books) row(QuoteCard.shortTitle(b.displayTitle), b.pageCount?.let { "${num(it)}p" } ?: "—")
        if (more > 0) row("+ $more more", "")
        rule()
        row("DAYS READ", d.readingDays.toString())
        if (d.minutes > 0) row("TIME", hours(d.minutes))
        if (d.highlights > 0) row("HIGHLIGHTS", d.highlights.toString())
        row("BOOKS", d.finished.size.toString())
        row("TOTAL", num(d.pages) + "p", bold = true)
        rule()
        // A barcode made from the numbers.
        val bw = sw * 0.6f; var bx = (p.w - bw) / 2; val seed = (d.pages * 31 + d.finished.size * 7 + d.minutes)
        var k = 0
        while (bx < (p.w + bw) / 2) { val t = 2f + ((seed shr (k % 16)) and 3) * 2f; if (k % 2 == 0) p.cv.drawRect(bx, y - lineH * 0.7f, bx + t, y + lineH * 0.6f, p.paint(l.slipInk)); bx += t + 3f; k++ }
        y += lineH * 1.2f
        center("THANK YOU FOR READING")
        return null
    }

    private fun calendar(p: Pad, st: Stretch): String? {
        if (!st.month) return "Pick a month for this one"
        val ym = YearMonth.from(st.range.first)
        val all = io.github.prithirajn.readync.sync.Shelves.allDays(st.s)
        val finishedOn = st.finished.groupBy { day(it.finishedAt ?: it.timestamp) }
        val read = (1..ym.lengthOfMonth()).count { (all[ym.atDay(it).toString()] ?: 0) > 0 }
        if (read == 0 && st.finished.isEmpty()) return "Nothing read in ${st.label} yet"
        val l = p.look
        p.kicker("My reading month")
        p.title(ym.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + ym.year, lines = 1)
        val footTop = p.foot("$read reading days · ${st.finished.size} finished" + (st.d.pages.takeIf { it > 0 }?.let { " · ${num(it)} pages" } ?: ""))
        val box = p.box(footTop)
        val first = ym.atDay(1).dayOfWeek.value - 1
        val rows = (first + ym.lengthOfMonth() + 6) / 7
        val gap = 10f
        val cw = (box.width() - gap * 6) / 7
        val headH = 44f
        val ch = min(cw * 1.5f, (box.height() - headH - gap * (rows - 1)) / rows)
        val dn = p.tp(p.f.mono, 22f, l.dim).apply { textAlign = Paint.Align.CENTER }
        DayOfWeek.values().forEachIndexed { i, dw -> p.cv.drawText(dw.getDisplayName(TextStyle.NARROW, Locale.getDefault()), box.left + i * (cw + gap) + cw / 2, box.top + 26f, dn) }
        val max = (1..ym.lengthOfMonth()).maxOf { all[ym.atDay(it).toString()] ?: 0 }.coerceAtLeast(1)
        for (dd in 1..ym.lengthOfMonth()) {
            val i = first + dd - 1
            val r = RectF(box.left + (i % 7) * (cw + gap), box.top + headH + (i / 7) * (ch + gap), 0f, 0f).apply { right = left + cw; bottom = top + ch }
            val date = ym.atDay(dd)
            val done = finishedOn[date]
            val pages = all[date.toString()] ?: 0
            when {
                done != null -> { p.book(done.first(), r, 8f); if (done.size > 1) p.cv.drawText("+${done.size - 1}", r.right - 8f, r.bottom - 10f, p.tp(p.f.interBold, 24f, l.fg).apply { textAlign = Paint.Align.RIGHT }) }
                pages > 0 -> {
                    p.cv.drawRoundRect(r, 8f, 8f, p.paint(l.faint))
                    val rad = (cw * 0.12f) + (cw * 0.26f) * (pages / max.toFloat())
                    p.cv.drawCircle(r.centerX(), r.centerY() + 6f, rad, p.paint(l.inks[(dd % 3) + 2]))
                }
                else -> p.cv.drawRoundRect(r, 8f, 8f, p.paint(l.faint, 2f))
            }
            if (done == null) p.cv.drawText(dd.toString(), r.left + 10f, r.top + 28f, p.tp(p.f.mono, 22f, if (pages > 0) l.fg else l.dim))
        }
        return null
    }

    private fun collage(p: Pad, st: Stretch): String? {
        val books = st.finished
        if (books.isEmpty()) return "No finished books in ${st.label} yet"
        val l = p.look
        p.kicker("${st.label} · ${books.size} finished")
        p.title(if (st.year) "My year in covers" else "What I read", lines = 1)
        val box = p.box()
        // Columns so the covers (2:3 plus a line for stars) fill the box best.
        var best = 1; var bestW = 0f
        for (cols in 1..8) {
            val rowsN = (books.size + cols - 1) / cols
            val cw = min((box.width() - (cols - 1) * 16f) / cols, ((box.height() - (rowsN - 1) * 16f) / rowsN - 40f) / 1.5f)
            if (cw > bestW) { bestW = cw; best = cols }
        }
        val cols = best; val cw = bestW; val chh = cw * 1.5f
        val rowsN = (books.size + cols - 1) / cols
        val starSize = (cw * 0.16f).coerceIn(16f, 34f)
        books.forEachIndexed { i, b ->
            val row = i / cols; val col = i % cols
            val inRow = if (row == rowsN - 1) books.size - row * cols else cols
            val left = box.left + (box.width() - (inRow * cw + (inRow - 1) * 16f)) / 2 + col * (cw + 16f)
            val top = box.top + row * (chh + 40f + 16f)
            val r = RectF(left, top, left + cw, top + chh)
            p.book(b, r, 8f)
            b.rating?.takeIf { it > 0 }?.let { rt -> p.cv.drawText(p.stars(rt), r.centerX(), r.bottom + starSize + 6f, p.tp(p.f.interBold, starSize, l.amber).apply { textAlign = Paint.Align.CENTER }) }
        }
        return null
    }

    private fun streak(p: Pad, st: Stretch): String? {
        if (st.span == Span.ALL) return "Pick a month or a year for this one"
        val (best, now) = CardStats.streaks(st.whole, st.range)
        if (best == 0 && now == 0) return "No reading days in ${st.label} yet"
        val l = p.look
        val current = st.range.second == LocalDate.now() && now > 0
        p.kicker(if (current) "Reading streak" else "Longest streak · ${st.label}")
        p.big(if (current) now.toString() else best.toString(), color = l.amber)
        p.title(if ((if (current) now else best) == 1) "day of reading" else "days in a row", start = if (p.sq) 56f else 66f, lines = 1, face = p.f.lora)
        val footTop = p.foot(if (current && best > now) "Longest in ${st.label}: $best days" else "${st.d.readingDays} reading days in ${st.label}")
        val box = p.box(footTop)
        box.top += 20f
        // The stretch's days as squares, a column a week.
        val all = io.github.prithirajn.readync.sync.Shelves.allDays(st.s)
        val days = generateSequence(st.range.first) { it.plusDays(1) }.takeWhile { !it.isAfter(st.range.second) }.toList()
        val lead = st.range.first.dayOfWeek.value - 1
        val weeks = (lead + days.size + 6) / 7
        val gap = if (weeks > 20) 4f else 10f
        val cell = min((box.width() - gap * (weeks - 1)) / weeks, (box.height() - gap * 6) / 7)
        val gw = weeks * cell + (weeks - 1) * gap
        val x0 = box.left + (box.width() - gw) / 2
        // The run going on now, marked in the brightest ink.
        val runDays = if (current) (0 until now).map { LocalDate.now().minusDays(it.toLong()).let { d -> if ((all[LocalDate.now().toString()] ?: 0) > 0) d else d.minusDays(1) } }.toSet() else emptySet()
        days.forEachIndexed { i, dd ->
            val k = lead + i
            val r = RectF(x0 + (k / 7) * (cell + gap), box.top + (k % 7) * (cell + gap), 0f, 0f).apply { right = left + cell; bottom = top + cell }
            val pages = all[dd.toString()] ?: 0
            p.cv.drawRoundRect(r, cell * 0.2f, cell * 0.2f, p.paint(when { dd in runDays -> l.amber; pages > 0 -> l.teal; else -> l.faint }))
        }
        return null
    }

    private fun goal(p: Pad, st: Stretch): String? {
        val goal = st.s.settings.yearGoal
        if (goal <= 0) return "Set a yearly goal on the Stats tab first"
        if (!st.year && !st.month) return "Pick a month or a year for this one"
        val year = st.range.first.year
        val yr = CardStats.finished(st.s, LocalDate.of(year, 1, 1) to LocalDate.of(year, 12, 31))
        val l = p.look
        val today = LocalDate.now()
        val frac = if (year < today.year) 1.0 else today.dayOfYear / today.lengthOfYear().toDouble()
        val ahead = yr.size - Math.round(goal * frac).toInt()
        p.kicker("$year reading goal")
        val footTop = p.foot(when {
            yr.size >= goal -> "Goal reached" + if (yr.size > goal) ", and ${yr.size - goal} more" else ""
            year < today.year -> "${goal - yr.size} short of $goal"
            ahead > 0 -> "$ahead ahead of pace · ${goal - yr.size} to go"
            ahead < 0 -> "${-ahead} behind pace · ${goal - yr.size} to go"
            else -> "Right on pace · ${goal - yr.size} to go"
        })
        // Covers along the bottom, newest last.
        val strip = if (yr.isNotEmpty()) min(200f, (footTop - p.y) * 0.24f) else 0f
        val ringBox = RectF(p.m, p.y, p.w - p.m, footTop - strip - (if (strip > 0) 30f else 0f))
        val r = min(ringBox.width(), ringBox.height()) / 2 - 30f
        val cx = ringBox.centerX(); val cy = ringBox.centerY()
        p.cv.drawCircle(cx, cy, r, p.paint(l.faint, r * 0.16f))
        val sweep = (360f * min(1.0, yr.size / goal.toDouble())).toFloat()
        val ring = RectF(cx - r, cy - r, cx + r, cy + r)
        p.cv.drawArc(RectF(ring).apply { offset(6f, 6f) }, -90f, sweep, false, p.paint(Ink.alpha(l.pink, 160), r * 0.16f))
        p.cv.drawArc(ring, -90f, sweep, false, p.paint(l.amber, r * 0.16f))
        Ink.bigNumber(p.cv, yr.size.toString(), cx - p.tp(p.f.interBold, r * 0.62f, 0).measureText(yr.size.toString()) / 2, cy + r * 0.18f, r * 0.62f, r * 1.4f, l.fg, p.f.interBold)
        p.cv.drawText("of $goal books", cx, cy + r * 0.42f, p.tp(p.f.inter, r * 0.13f, l.dim).apply { textAlign = Paint.Align.CENTER })
        if (strip > 0) {
            val cw = strip / 1.5f
            val n = min(yr.size, ((p.w - 2 * p.m + 10f) / (cw + 10f)).toInt())
            val show = yr.takeLast(n)
            val x0 = (p.w - (n * cw + (n - 1) * 10f)) / 2
            show.forEachIndexed { i, b -> p.book(b, RectF(x0 + i * (cw + 10f), footTop - strip, x0 + i * (cw + 10f) + cw, footTop), 6f) }
        }
        return null
    }

    private fun moods(p: Pad, st: Stretch): String? {
        val d = st.d
        val items = (d.moods.map { it.first to it.second } + d.genres.take(4).map { it.first to it.second }).distinctBy { it.first.lowercase() }
        if (items.size < 2) return "The books you finished in ${st.label} have no moods yet"
        val l = p.look
        p.kicker("Mood map · ${st.label}")
        p.title(d.moods.firstOrNull()?.first?.let { "Mostly ${it.lowercase()}" } ?: "What I read", lines = 2)
        val footTop = p.foot(d.pace?.let { "Pace: ${it.lowercase()}" + " · ${num(d.finished.size)} ${if (d.finished.size == 1) "book" else "books"}" } ?: "${d.finished.size} ${if (d.finished.size == 1) "book" else "books"}")
        val box = p.box(footTop)
        // Bubbles, biggest first, placed on a spiral so they pack without overlapping.
        val maxC = items.maxOf { it.second }.toFloat()
        val base = min(box.width(), box.height()) * 0.2f
        val placed = ArrayList<Triple<Float, Float, Float>>()
        items.sortedByDescending { it.second }.forEachIndexed { i, (name, n) ->
            var r = base * (0.55f + 0.45f * n / maxC) * (if (i < d.moods.size) 1f else 0.82f)
            var a = 0.0; var dist = 0f; var x = box.centerX(); var y = box.centerY()
            var found = false
            while (!found) {
                x = box.centerX() + (dist * cos(a)).toFloat(); y = box.centerY() + (dist * sin(a)).toFloat() * (box.height() / box.width()).coerceIn(0.6f, 1.6f)
                val inside = x - r >= box.left && x + r <= box.right && y - r >= box.top && y + r <= box.bottom
                if (inside && placed.none { (px, py, pr) -> Math.hypot((px - x).toDouble(), (py - y).toDouble()) < pr + r + 12 }) { found = true; break }
                a += 0.35; dist += 4f
                // No room at this size: a little smaller, from the middle again.
                if (dist >= box.width()) { r *= 0.8f; a = 0.0; dist = 0f; if (r < 12f) break }
            }
            if (!found) return@forEachIndexed
            placed += Triple(x, y, r)
            val ink = l.inks[(i + 1) % 5]
            p.cv.drawCircle(x + 6f, y + 6f, r, p.paint(Ink.alpha(l.inks[(i + 3) % 5], 140)))
            p.cv.drawCircle(x, y, r, p.paint(ink))
            val tl = Ink.fit(name, p.tp(p.f.interBold, r * 0.3f, l.onInk), (r * 1.6f).toInt(), (r * 1.1f).toInt(), r * 0.3f, 14f, 1.05f, Layout.Alignment.ALIGN_CENTER)
            Ink.text(p.cv, tl, x - r * 0.8f, y - tl.height / 2f)
        }
        return null
    }

    private fun tiers(p: Pad, st: Stretch): String? {
        val tiers = CardStats.tiers(st.finished)
        if (tiers.sumOf { it.second.size } < 3) return "Rate at least 3 books finished in ${st.label}"
        val l = p.look
        p.kicker("${st.label} tier list")
        p.title("Ranked by my stars", start = if (p.sq) 64f else 76f, lines = 1)
        val box = p.box()
        val gap = 12f
        val rowH = min(if (p.tall) 260f else 200f, (box.height() - gap * (tiers.size - 1)) / tiers.size)
        val label = rowH * 0.62f
        val inkOf = mapOf("S" to l.red, "A" to l.amber, "B" to l.teal, "C" to l.blue, "D" to l.pink)
        tiers.forEachIndexed { i, (t, books) ->
            val top = box.top + i * (rowH + gap)
            val lr = RectF(box.left, top, box.left + label, top + rowH)
            p.cv.drawRoundRect(lr, 10f, 10f, p.paint(inkOf[t]!!))
            p.cv.drawText(t, lr.centerX(), lr.centerY() + label * 0.2f, p.tp(p.f.interBold, label * 0.55f, l.onInk).apply { textAlign = Paint.Align.CENTER })
            p.cv.drawRoundRect(RectF(lr.right + 8f, top, box.right, top + rowH), 10f, 10f, p.paint(l.faint))
            val cw = (rowH - 16f) / 1.5f
            val fit = ((box.right - lr.right - 24f) / (cw + 8f)).toInt()
            books.take(fit).forEachIndexed { k, b -> p.book(b, RectF(lr.right + 16f + k * (cw + 8f), top + 8f, lr.right + 16f + k * (cw + 8f) + cw, top + rowH - 8f), 6f) }
            if (books.size > fit) p.cv.drawText("+${books.size - fit + 1}", box.right - 14f, top + rowH - 14f, p.tp(p.f.interBold, 28f, l.fg).apply { textAlign = Paint.Align.RIGHT })
        }
        return null
    }

    private fun bingo(p: Pad, st: Stretch): String? {
        val bg = CardStats.bingo(st.s, st.finished)
        if (bg.hit.isEmpty()) return "None of the books finished in ${st.label} have tropes yet"
        val l = p.look
        p.kicker("Trope bingo · ${st.label}")
        p.title(if (bg.lines > 0) "BINGO ×${bg.lines}" else "${bg.hit.size} of 16", lines = 1, color = if (bg.lines > 0) l.pink else l.fg)
        val footTop = p.foot("Filled from the tropes of the ${st.finished.size} books I finished")
        val box = p.box(footTop)
        val gap = 12f
        val side = min(box.width(), box.height())
        val cell = (side - gap * 3) / 4
        val x0 = box.centerX() - side / 2; val y0 = box.top + (box.height() - side) / 2
        bg.squares.forEachIndexed { i, t ->
            val r = RectF(x0 + (i % 4) * (cell + gap), y0 + (i / 4) * (cell + gap), 0f, 0f).apply { right = left + cell; bottom = top + cell }
            val on = i in bg.hit
            if (on) p.riso(r, l.pink, l.blue, 14f) else p.cv.drawRoundRect(r, 14f, 14f, p.paint(l.faint))
            val tl = Ink.fit(t, p.tp(if (on) p.f.interBold else p.f.inter, cell * 0.15f, if (on) l.onInk else l.dim), (cell * 0.86f).toInt(), (cell * 0.84f).toInt(), cell * 0.15f, 14f, 1.08f, Layout.Alignment.ALIGN_CENTER)
            Ink.text(p.cv, tl, r.left + cell * 0.07f, r.centerY() - tl.height / 2f)
        }
        return null
    }

    private fun aToZ(p: Pad, st: Stretch): String? {
        val az = CardStats.aToZ(st.finished)
        if (az.isEmpty()) return "No finished books in ${st.label} yet"
        val l = p.look
        p.kicker("A to Z · ${st.label}")
        p.title("${az.size} of 26 letters", lines = 1)
        val box = p.box()
        val cols = if (p.tall) 5 else 7
        val rows = (26 + cols - 1) / cols
        val gap = 10f
        val cw = min((box.width() - gap * (cols - 1)) / cols, ((box.height() - gap * (rows - 1)) / rows) / 1.4f)
        val chh = cw * 1.4f
        val x0 = box.centerX() - (cols * cw + (cols - 1) * gap) / 2
        ('A'..'Z').forEachIndexed { i, ch ->
            val r = RectF(x0 + (i % cols) * (cw + gap), box.top + (i / cols) * (chh + gap), 0f, 0f).apply { right = left + cw; bottom = top + chh }
            val b = az[ch]
            if (b != null) {
                p.book(b, r, 8f)
                val badge = RectF(r.left + 6f, r.top + 6f, r.left + 6f + cw * 0.34f, r.top + 6f + cw * 0.34f)
                p.cv.drawRoundRect(badge, 6f, 6f, p.paint(l.amber))
                p.cv.drawText(ch.toString(), badge.centerX(), badge.centerY() + cw * 0.09f, p.tp(p.f.interBold, cw * 0.24f, l.onInk).apply { textAlign = Paint.Align.CENTER })
            } else {
                p.cv.drawRoundRect(r, 8f, 8f, p.paint(l.faint, 2.5f))
                p.cv.drawText(ch.toString(), r.centerX(), r.centerY() + cw * 0.16f, p.tp(p.f.loraBold, cw * 0.46f, l.faint).apply { textAlign = Paint.Align.CENTER })
            }
        }
        return null
    }

    private fun tower(p: Pad, st: Stretch): String? {
        val books = st.finished.filter { (it.pageCount ?: 0) > 0 }
        if (books.isEmpty()) return "No finished books with page counts in ${st.label}"
        val pages = books.sumOf { it.pageCount!! }
        val cm = CardStats.towerCm(pages)
        val l = p.look
        p.kicker("Book tower · ${st.label}")
        p.big(if (cm >= 100) "${one(cm / 100)} m" else "${Math.round(cm)} cm", color = l.amber)
        p.words("${num(pages)} pages, stacked: about as tall as ${CardStats.asTallAs(cm)}", size = if (p.sq) 34f else 40f, color = l.fg)
        val box = p.box()
        // Slabs from the floor up, thickness by pages, each a little off-centre like a real pile.
        val total = pages.toFloat()
        val unit = min(box.height() / total, 0.5f)
        var y = box.bottom
        val maxW = box.width() * 0.72f
        p.cv.drawLine(box.left, box.bottom + 4f, box.right, box.bottom + 4f, p.paint(l.dim, 3f))
        books.forEachIndexed { i, b ->
            val t = max(8f, b.pageCount!! * unit)
            val bw = maxW * (0.7f + ((abs(b.document.hashCode()) % 30) / 100f))
            val off = ((abs(b.document.hashCode() / 7) % 60) - 30).toFloat()
            val r = RectF(box.centerX() - bw / 2 + off, y - t, box.centerX() + bw / 2 + off, y - 2f)
            val ink = p.cover(b)?.let { Ink.coverColor(it) } ?: l.inks[i % 5]
            p.cv.drawRoundRect(r, 4f, 4f, p.paint(ink))
            p.cv.drawRect(r.right - 10f, r.top + 2f, r.right - 4f, r.bottom - 2f, p.paint(l.slip))
            if (t >= 34f) Ink.line(p.cv, QuoteCard.shortTitle(b.displayTitle), r.left + 16f, r.centerY() + min(t, 40f) * 0.3f, p.f.interBold, min(t * 0.6f, 30f), if (Ink.luminance(ink) > 0.55) l.onInk else 0xFFFFFFFF.toInt(), r.width() - 40f)
            y -= t
        }
        return null
    }

    private fun fingerprint(p: Pad, st: Stretch): String? {
        val w = ReadingSessions.fromJson(st.s.extras[ReadingSessions.KEY])
        if (w == null || w.count < 5 || w.totalMin == 0) return "Needs reading sessions from your CrossPoint (firmware 2.1 or later)"
        val l = p.look
        val peak = w.peak ?: 0
        p.kicker("My reading fingerprint")
        p.title(if (w.nightShare >= 40) "${w.nightShare}% after 9 pm" else "Mostly around ${hourName(peak)}", lines = 2)
        val footTop = p.foot("From ${num(w.count)} sessions on my CrossPoint, the last six months · usually ${w.typicalMin} min a sitting")
        val box = p.box(footTop)
        val cx = box.centerX(); val cy = box.centerY()
        val outer = min(box.width(), box.height()) / 2 - 20f
        val inner = outer * 0.34f
        val max = w.hours.max().coerceAtLeast(1).toFloat()
        p.cv.drawCircle(cx, cy, inner, p.paint(l.faint, 3f))
        for (hh in 0 until 24) {
            val v = w.hours[hh] / max
            val a = Math.toRadians(hh * 15.0 - 90)
            val r1 = inner + 14f + (outer - inner - 14f) * max(v, 0.04f)
            val ink = when { v > 0.66f -> l.pink; v > 0.3f -> l.amber; else -> l.teal }
            p.cv.drawLine(cx + (inner + 14f) * cos(a).toFloat(), cy + (inner + 14f) * sin(a).toFloat(), cx + r1 * cos(a).toFloat(), cy + r1 * sin(a).toFloat(), p.paint(ink, outer * 0.075f))
        }
        val lab = p.tp(p.f.mono, outer * 0.08f, l.dim).apply { textAlign = Paint.Align.CENTER }
        for ((hh, t) in listOf(0 to "0", 6 to "6", 12 to "12", 18 to "18")) {
            val a = Math.toRadians(hh * 15.0 - 90); val rr = inner - outer * 0.1f
            p.cv.drawText(t, cx + rr * cos(a).toFloat(), cy + rr * sin(a).toFloat() + outer * 0.03f, lab)
        }
        p.cv.drawText(if (peak >= 21 || peak <= 4) "NIGHT OWL" else if (peak in 5..9) "EARLY BIRD" else "DAY READER", cx, cy + outer * 0.03f, p.tp(p.f.interBold, outer * 0.075f, l.fg).apply { textAlign = Paint.Align.CENTER; letterSpacing = 0.1f })
        return null
    }

    private fun crowd(p: Pad, st: Stretch): String? {
        val pts = CardStats.crowd(st.s, st.finished)
        if (pts.size < 3) return "Needs 3 books finished in ${st.label} with your stars and other readers'"
        val l = p.look
        val diff = pts.map { it.second - it.third }.average()
        p.kicker("Me vs the world · ${st.label}")
        p.big((if (diff >= 0) "+" else "−") + one(abs(diff)) + "★", color = if (diff >= 0) l.pink else l.blue)
        p.words(when { abs(diff) < 0.15 -> "My stars match other readers' almost exactly"; diff > 0 -> "I rate higher than other readers, on average"; else -> "I'm a tougher critic than other readers" }, color = l.fg)
        val footTop = p.foot("Pink: my stars · blue: other readers' (Goodreads, else Hardcover or StoryGraph)")
        val box = p.box(footTop)
        box.top += 16f
        val rows = pts.sortedByDescending { abs(it.second - it.third) }
        val rowH = if (p.tall) 120f else 96f
        val fit = (box.height() / rowH).toInt().coerceAtLeast(1)
        rows.take(fit).forEachIndexed { i, (b, mine, theirs) ->
            val top = box.top + i * rowH
            Ink.line(p.cv, b.displayTitle, box.left, top + 34f, p.f.inter, 32f, l.dim, box.width())
            val ty = top + 66f
            p.cv.drawRoundRect(RectF(box.left, ty - 10f, box.right, ty + 10f), 10f, 10f, p.paint(l.faint))
            fun x(v: Double) = box.left + 14f + (box.width() - 28f) * (v / 5.0).toFloat()
            p.cv.drawLine(x(theirs), ty, x(mine), ty, p.paint(Ink.alpha(l.fg, 90), 6f))
            p.cv.drawCircle(x(theirs), ty, 16f, p.paint(l.blue))
            p.cv.drawCircle(x(mine), ty, 16f, p.paint(l.pink))
        }
        return null
    }

    private fun dnf(p: Pad, st: Stretch): String? {
        val set = CardStats.dnfs(st.s, st.range)
        if (set.isEmpty()) return "No books set aside in ${st.label}"
        val l = p.look
        val median = set.map { it.percent }.sorted()[set.size / 2]
        p.kicker("DNF graveyard · ${st.label}")
        p.title("Where books went to rest", lines = 2)
        val footTop = p.foot("${set.size} set aside · I usually stop around $median% in")
        val box = p.box(footTop)
        val n = min(set.size, if (p.tall) 6 else 7)
        val show = set.takeLast(n)
        val gap = 22f
        val sw = (box.width() - gap * (n - 1)) / n
        val ground = box.bottom - 30f
        p.cv.drawRect(box.left - 40f, ground, box.right + 40f, ground + 30f, p.paint(l.faint))
        show.forEachIndexed { i, b ->
            val th = (box.height() - 140f) * (0.3f + 0.7f * b.percent / 100f)
            val r = RectF(box.left + i * (sw + gap), ground - th, box.left + i * (sw + gap) + sw, ground + 6f)
            val path = Path().apply { addRoundRect(r, floatArrayOf(sw / 2, sw / 2, sw / 2, sw / 2, 0f, 0f, 0f, 0f), Path.Direction.CW) }
            p.cv.drawPath(Path(path).apply { offset(6f, 6f) }, p.paint(Ink.alpha(l.blue, 120)))
            p.cv.drawPath(path, p.paint(if (l.dark) 0xFF4A3A42.toInt() else 0xFFB9B2A4.toInt()))
            p.cv.drawText("${b.percent}%", r.centerX(), r.top - 16f, p.tp(p.f.interBold, sw * 0.24f, l.amber).apply { textAlign = Paint.Align.CENTER })
            p.cv.drawText("RIP", r.centerX(), r.top + sw * 0.48f, p.tp(p.f.loraBold, sw * 0.2f, l.fg).apply { textAlign = Paint.Align.CENTER })
            // The title down the stone.
            p.cv.save(); p.cv.translate(r.centerX() + sw * 0.1f, r.bottom - 26f); p.cv.rotate(-90f)
            Ink.line(p.cv, QuoteCard.shortTitle(b.displayTitle), 0f, 0f, p.f.inter, min(sw * 0.22f, 34f), l.fg, th - sw * 0.75f)
            p.cv.restore()
        }
        return null
    }

    private fun speed(p: Pad, st: Stretch): String? {
        val sp = CardStats.speed(st.s, st.range) ?: return "Needs an hour of timed reading in ${st.label}"
        val l = p.look
        p.kicker("Speedometer · ${st.label}")
        // A dial: the needle at your overall pace.
        val dialR = if (p.sq) 200f else 260f
        val cx = p.w / 2f; val cy = p.y + dialR + 10f
        val arc = RectF(cx - dialR, cy - dialR, cx + dialR, cy + dialR)
        p.cv.drawArc(arc, 180f, 180f, false, p.paint(l.faint, 34f))
        val frac = (sp.first / 100f).coerceIn(0f, 1f)
        p.cv.drawArc(arc, 180f, 180f * frac, false, p.paint(l.amber, 34f))
        val a = Math.toRadians(180.0 + 180.0 * frac)
        p.cv.drawLine(cx, cy, cx + (dialR - 40f) * cos(a).toFloat(), cy + (dialR - 40f) * sin(a).toFloat(), p.paint(l.red, 12f))
        p.cv.drawCircle(cx, cy, 20f, p.paint(l.fg))
        p.y = cy + 30f
        p.title("${sp.first} pages an hour", lines = 1, align = Layout.Alignment.ALIGN_CENTER)
        val gs = sp.second
        val footTop = p.foot(if (gs.size >= 2 && gs.last().second > 0) "${gs.first().first} ${one(gs.first().second / gs.last().second.toDouble())}× as fast as ${gs.last().first}" else null)
        val box = p.box(footTop)
        if (gs.isEmpty()) return null
        val rowH = min(96f, box.height() / gs.size)
        val max = gs.maxOf { it.second }.coerceAtLeast(1)
        gs.forEachIndexed { i, (g, v) ->
            val top = box.top + i * rowH
            Ink.line(p.cv, g, box.left, top + 34f, p.f.inter, 32f, l.dim, box.width() * 0.6f)
            Ink.line(p.cv, "$v p/h", box.right, top + 34f, p.f.interBold, 32f, l.fg, 200f, Paint.Align.RIGHT)
            val bar = RectF(box.left, top + 48f, box.right, top + 66f)
            p.cv.drawRoundRect(bar, 9f, 9f, p.paint(l.faint))
            p.cv.drawRoundRect(RectF(bar.left, bar.top, bar.left + bar.width() * v / max, bar.bottom), 9f, 9f, p.paint(l.inks[i % 5]))
        }
        return null
    }

    private fun hotspots(p: Pad, st: Stretch): String? {
        val hs = CardStats.hotspots(st.s, st.clips) ?: return "Needs 5 highlights from ${st.label} whose place in the book is known"
        val l = p.look
        p.kicker("Where I underline · ${st.label}")
        p.title("${hs.lastFifth}% of my highlights land in the last fifth", lines = 3, start = if (p.sq) 62f else 76f)
        val footTop = p.foot(listOfNotNull("${hs.total} highlights", hs.word?.let { "my most-marked word: “$it”" }).joinToString(" · "))
        val box = p.box(footTop - 40f)
        val n = hs.bins.size
        val max = hs.bins.max().coerceAtLeast(1)
        val gap = 6f
        val bw = (box.width() - gap * (n - 1)) / n
        hs.bins.forEachIndexed { i, v ->
            val bh = (box.height() - 20f) * (v / max.toFloat()).coerceAtLeast(0.02f)
            val r = RectF(box.left + i * (bw + gap), box.bottom - bh, box.left + i * (bw + gap) + bw, box.bottom)
            p.cv.drawRoundRect(r, 6f, 6f, p.paint(if (i >= n * 4 / 5) l.pink else Ink.alpha(l.pink, 110)))
        }
        val lab = p.tp(p.f.mono, 24f, l.dim)
        p.cv.drawText("FIRST PAGE", box.left, box.bottom + 36f, lab)
        p.cv.drawText("LAST PAGE", box.right - lab.measureText("LAST PAGE"), box.bottom + 36f, lab)
        return null
    }

    private fun library(p: Pad, st: Stretch, opt: Options): String? {
        val loans = CardStats.loans(st.s, st.range)
        if (loans.isEmpty()) return "No Libby loans in ${st.label}"
        val l = p.look
        val priced = loans.map { it.price ?: opt.bookPrice }
        val saved = priced.sum()
        val finished = loans.count { it.finished != null }
        val kept = loans.mapNotNull { ln -> if (ln.borrowed != null && ln.finished != null) CardStats.daysBetween(ln.borrowed, ln.finished) + 1 else null }
        p.kicker("The library · ${st.label}")
        if (saved > 0) {
            p.big(opt.currency + num(Math.round(saved).toInt()), color = l.amber)
            p.words("saved by borrowing ${loans.size} book${if (loans.size == 1) "" else "s"} instead of buying them", color = l.fg)
        } else {
            p.big(loans.size.toString(), color = l.amber)
            p.words("book${if (loans.size == 1) "" else "s"} borrowed from the library", color = l.fg)
        }
        val footTop = p.foot(listOfNotNull("$finished finished", kept.takeIf { it.isNotEmpty() }?.let { "kept ${Math.round(it.average())} days on average" }, if (loans.any { it.price == null } && opt.bookPrice > 0) "prices estimated where not watched" else null).joinToString(" · "))
        // A library card: manila, ruled, each loan stamped.
        val box = p.box(footTop)
        box.top += 20f
        p.cv.drawRoundRect(RectF(box).apply { offset(8f, 10f) }, 10f, 10f, p.paint(0x40000000))
        p.cv.drawRoundRect(box, 10f, 10f, p.paint(0xFFE9DCC0.toInt()))
        val ink = 0xFF3A2A1A.toInt()
        p.cv.drawText("BORROWER'S CARD", box.centerX(), box.top + 56f, p.tp(p.f.mono, 30f, ink).apply { textAlign = Paint.Align.CENTER; letterSpacing = 0.12f })
        val rowH = 58f
        val fit = ((box.height() - 100f) / rowH).toInt()
        loans.take(fit).forEachIndexed { i, ln ->
            val y = box.top + 100f + i * rowH
            p.cv.drawLine(box.left + 24f, y + 16f, box.right - 24f, y + 16f, p.paint(Ink.alpha(ink, 60), 2f))
            Ink.line(p.cv, QuoteCard.shortTitle(ln.book.displayTitle), box.left + 30f, y, p.f.inter, 30f, ink, box.width() * 0.58f)
            val stamp = (ln.finished ?: ln.borrowed)?.let { shortDate(it).uppercase() } ?: "—"
            p.cv.save(); p.cv.rotate(if (i % 2 == 0) -3f else 2f, box.right - 120f, y - 10f)
            Ink.line(p.cv, stamp, box.right - 30f, y, p.f.mono, 30f, if (ln.finished != null) 0xFF5B2A8C.toInt() else 0xFFB22A1E.toInt(), 220f, Paint.Align.RIGHT)
            p.cv.restore()
        }
        return null
    }

    private fun chaptersAll(p: Pad, st: Stretch): String? {
        val rows = st.s.webNovels.keys.mapNotNull { doc -> st.s.books[doc]?.let { b -> CardStats.chapters(st.s, doc, st.range)?.let { b to it } } }
            .sortedByDescending { it.second.second - it.second.first }
        if (rows.isEmpty()) return "No web novel chapters read in ${st.label}"
        val l = p.look
        val total = rows.sumOf { it.second.second - it.second.first }
        p.kicker("Web novels · ${st.label}")
        p.big(num(total), color = l.teal)
        p.words("chapters read across ${rows.size} stor${if (rows.size == 1) "y" else "ies"}", color = l.fg)
        val box = p.box()
        box.top += 20f
        val rowH = if (p.tall) 150f else 120f
        rows.take((box.height() / rowH).toInt().coerceAtLeast(1)).forEachIndexed { i, (b, ch) ->
            val top = box.top + i * rowH
            Ink.line(p.cv, b.displayTitle, box.left, top + 36f, p.f.loraBold, 36f, l.fg, box.width())
            Ink.line(p.cv, "Ch ${ch.first} → ${ch.second}", box.left, top + 80f, p.f.mono, 30f, l.amber, box.width())
            val tot = st.s.webNovels[b.document]?.chapters ?: ch.second
            val bar = RectF(box.left, top + 96f, box.right, top + 108f)
            p.cv.drawRoundRect(bar, 6f, 6f, p.paint(l.faint))
            p.cv.drawRoundRect(RectF(bar.left + bar.width() * ch.first / tot, bar.top, bar.left + bar.width() * ch.second / tot, bar.bottom), 6f, 6f, p.paint(l.teal))
        }
        return null
    }

    // =====================================================================
    // One book
    // =====================================================================

    private fun coverHero(p: Pad, b: Book, height: Float, rotate: Float = 0f) {
        val ch = height; val cw = ch / 1.5f
        val r = RectF(p.w / 2f - cw / 2, p.y, p.w / 2f + cw / 2, p.y + ch)
        p.cv.save(); p.cv.rotate(rotate, r.centerX(), r.centerY())
        p.cv.drawRoundRect(RectF(r).apply { offset(12f, 16f) }, 14f, 14f, p.paint(0x50000000))
        p.book(b, r, 14f)
        p.cv.restore()
        p.y = r.bottom + 44f
    }

    private fun now(p: Pad, ob: OfBook): String? {
        val b = ob.b
        if (b.status == ReadStatus.FINISHED) return "Finished: try the book report"
        val l = p.look
        p.kicker("Currently reading")
        coverHero(p, b, (p.bottom - p.y) * (if (p.sq) 0.46f else 0.5f), -2f)
        p.title(b.displayTitle, lines = 2, align = Layout.Alignment.ALIGN_CENTER)
        b.author?.let { p.words(it, align = Layout.Alignment.ALIGN_CENTER) }
        p.y += 10f
        val bar = RectF(p.m, p.y, p.w - p.m, p.y + 26f)
        p.cv.drawRoundRect(bar, 13f, 13f, p.paint(l.faint))
        p.cv.drawRoundRect(RectF(bar.left, bar.top, bar.left + bar.width() * b.percentage.toFloat().coerceIn(0.02f, 1f), bar.bottom), 13f, 13f, p.paint(l.amber))
        p.y = bar.bottom + 20f
        val left = CardStats.minutesLeft(b, ob.rd.pace)
        p.words(listOfNotNull("${b.percent}%", ob.pages?.let { pg -> "page ${num(Math.round(pg * b.percentage).toInt())} of ${num(pg)}" }, left?.let { "about ${hours(it)} left" }).joinToString(" · "), color = l.fg, align = Layout.Alignment.ALIGN_CENTER)
        return null
    }

    private fun playing(p: Pad, ob: OfBook): String? {
        val b = ob.b
        val l = p.look
        p.kicker("Now reading")
        val side = min(p.w - 2 * p.m - 60f, (p.bottom - p.y) * (if (p.sq) 0.5f else 0.56f))
        val r = RectF(p.w / 2f - side / 2, p.y + 10f, p.w / 2f + side / 2, p.y + 10f + side)
        p.cv.drawRoundRect(RectF(r).apply { offset(0f, 18f) }, 24f, 24f, p.paint(0x55000000))
        p.cover(b)?.let { Ink.drawCover(p.cv, Ink.softBlur(it), r, 24f); val inner = RectF(r).apply { inset(side * 0.17f, side * 0.0f) }; Ink.drawCover(p.cv, it, inner, 8f) } ?: p.book(b, r, 24f)
        p.y = r.bottom + 50f
        p.title(b.displayTitle, lines = 1, start = if (p.sq) 54f else 62f, face = p.f.interBold)
        p.words(listOfNotNull(b.author, b.place).joinToString(" · ").ifBlank { " " }, size = if (p.sq) 30f else 36f)
        p.y += 18f
        val bar = RectF(p.m, p.y, p.w - p.m, p.y + 10f)
        p.cv.drawRoundRect(bar, 5f, 5f, p.paint(Ink.alpha(l.fg, 50)))
        val fx = bar.left + bar.width() * b.percentage.toFloat().coerceIn(0f, 1f)
        p.cv.drawRoundRect(RectF(bar.left, bar.top, fx, bar.bottom), 5f, 5f, p.paint(l.fg))
        p.cv.drawCircle(fx, bar.centerY(), 16f, p.paint(l.fg))
        val left = CardStats.minutesLeft(b, ob.rd.pace)
        val small = p.tp(p.f.mono, 28f, l.dim)
        p.cv.drawText(if (ob.rd.minutes > 0) hours(ob.rd.minutes) else "${b.percent}%", bar.left, bar.bottom + 46f, small)
        val rt = left?.let { "-" + hours(it) } ?: "${100 - b.percent}% to go"
        p.cv.drawText(rt, bar.right - small.measureText(rt), bar.bottom + 46f, small)
        // Back, pause, forward.
        val cy = bar.bottom + (if (p.sq) 120f else 150f); val cx = p.w / 2f; val s = if (p.sq) 34f else 42f
        val ink = p.paint(l.fg)
        fun back(x: Float, dir: Int) { val path = Path(); path.moveTo(x + dir * s, cy - s); path.lineTo(x, cy); path.lineTo(x + dir * s, cy + s); path.close(); p.cv.drawPath(path, ink); p.cv.drawRect(x - dir * 6f - 4f, cy - s, x - dir * 6f + 4f, cy + s, ink) }
        back(cx - s * 4.2f, 1); back(cx + s * 4.2f, -1)
        p.cv.drawCircle(cx, cy, s * 1.7f, ink)
        p.cv.drawRect(cx - s * 0.55f, cy - s * 0.7f, cx - s * 0.15f, cy + s * 0.7f, p.paint(l.bg))
        p.cv.drawRect(cx + s * 0.15f, cy - s * 0.7f, cx + s * 0.55f, cy + s * 0.7f, p.paint(l.bg))
        return null
    }

    private fun session(p: Pad, ob: OfBook): String? {
        val (d, pages, mins) = CardStats.lastSession(ob.s, ob.b) ?: return "No reading days logged for this book yet"
        val l = p.look
        p.kicker("Reading session · " + d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + shortDate(d))
        val coverH = (p.bottom - p.y) * (if (p.sq) 0.34f else 0.4f)
        val cr = RectF(p.m, p.y + 10f, p.m + coverH / 1.5f, p.y + 10f + coverH)
        p.book(ob.b, cr, 12f)
        val tx = cr.right + 40f; val tw = p.w - p.m - tx
        p.y = cr.top
        p.title(ob.b.displayTitle, lines = 3, start = if (p.sq) 50f else 60f, x = tx, width = tw)
        ob.b.author?.let { p.words(it, x = tx, width = tw) }
        p.y = max(cr.bottom, p.y) + 50f
        val stats = listOfNotNull(
            pages.takeIf { it > 0 }?.let { num(it) to "pages" },
            mins.takeIf { it > 0 }?.let { hours(it) to "reading" },
            if (pages > 0 && mins >= 5) Math.round(pages * 60.0 / mins).toString() to "pages an hour" else null,
            "${ob.b.percent}%" to "of the book",
        )
        val box = p.box()
        val cols = 2; val rows = (stats.size + 1) / 2
        val cw = (box.width() - 24f) / cols; val chh = min(240f, (box.height() - 24f * (rows - 1)) / rows)
        stats.forEachIndexed { i, (v, label) ->
            val r = RectF(box.left + (i % cols) * (cw + 24f), box.top + (i / cols) * (chh + 24f), 0f, 0f).apply { right = left + cw; bottom = top + chh }
            p.riso(r, l.inks[(i + 1) % 5], l.inks[(i + 3) % 5], 18f)
            Ink.bigNumber(p.cv, v, r.left + 26f, r.top + chh * 0.55f, chh * 0.4f, cw - 52f, l.onInk, p.f.interBold)
            p.cv.drawText(label, r.left + 28f, r.bottom - 28f, p.tp(p.f.inter, min(32f, chh * 0.14f), l.onInk))
        }
        return null
    }

    private fun boarding(p: Pad, ob: OfBook): String? {
        val b = ob.b
        val start = day(b.startedAt) ?: ob.rd.start ?: return "Needs a start date for this book"
        val end = if (b.status == ReadStatus.FINISHED) (ob.rd.finish ?: day(b.finishedAt)) else null
        val l = p.look
        val ink = l.slipInk
        p.kicker(if (end != null) "Landed" else "In flight")
        val coverH = if (p.tall) (p.bottom - p.y) * 0.3f else 0f
        if (coverH > 0) coverHero(p, b, coverH, 3f)
        val t = RectF(p.m, p.y, p.w - p.m, p.bottom)
        val notchY = t.top + t.height() * 0.68f
        val path = Path().apply {
            addRoundRect(t, 26f, 26f, Path.Direction.CW)
            op(Path().apply { addCircle(t.left, notchY, 28f, Path.Direction.CW); addCircle(t.right, notchY, 28f, Path.Direction.CW) }, Path.Op.DIFFERENCE)
        }
        p.cv.drawPath(Path(path).apply { offset(8f, 12f) }, p.paint(0x50000000))
        p.cv.drawPath(path, p.paint(l.slip))
        val pad = 46f
        var y = t.top + 70f
        p.cv.drawText("BOARDING PASS", t.left + pad, y, p.tp(p.f.mono, 30f, l.red).apply { letterSpacing = 0.14f })
        val code = (b.author?.split(' ')?.lastOrNull()?.take(2) ?: "RD").uppercase() + (abs(b.document.hashCode()) % 900 + 100)
        p.cv.drawText(code, t.right - pad, y, p.tp(p.f.mono, 30f, ink).apply { textAlign = Paint.Align.RIGHT })
        y += 40f
        val big = min(120f, (notchY - y) * 0.36f)
        val fromCode = "P1"
        val toCode = "P" + num(if (end != null) (ob.pages ?: 0) else Math.round((ob.pages ?: 100) * b.percentage).toInt())
        y += big
        p.cv.drawText(fromCode, t.left + pad, y, p.tp(p.f.interBold, big, ink))
        p.cv.drawText(toCode, t.right - pad, y, p.tp(p.f.interBold, big, ink).apply { textAlign = Paint.Align.RIGHT })
        val planeY = y - big * 0.38f
        val mid = t.centerX()
        p.cv.drawLine(t.left + pad + p.tp(p.f.interBold, big, 0).measureText(fromCode) + 30f, planeY, t.right - pad - p.tp(p.f.interBold, big, 0).measureText(toCode) - 30f, planeY, p.paint(Ink.alpha(ink, 90), 3f).apply { pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f) })
        p.cv.drawText("✈", mid, planeY + 18f, p.tp(p.f.inter, 54f, l.red).apply { textAlign = Paint.Align.CENTER })
        y += 46f
        val small = p.tp(p.f.inter, 28f, Ink.alpha(ink, 170))
        p.cv.drawText(shortDate(start), t.left + pad, y, small)
        p.cv.drawText(end?.let { shortDate(it) } ?: "now · ${b.percent}%", t.right - pad, y, TextPaint(small).apply { textAlign = Paint.Align.RIGHT })
        y += 60f
        val rows = listOf(
            "FLIGHT" to b.displayTitle,
            "DURATION" to (if (ob.rd.minutes > 0) hours(ob.rd.minutes) else ob.rd.days?.let { "$it days" } ?: "—"),
            "SEAT" to "${b.percent}%",
            "CLASS" to (StatsMore.genreOf(ob.s, b) ?: "Reader"),
        )
        val lab = p.tp(p.f.mono, 24f, Ink.alpha(ink, 150)).apply { letterSpacing = 0.1f }
        val colW = (t.width() - 2 * pad) / 2
        rows.forEachIndexed { i, (k, v) ->
            if (y + 60f > notchY - 10f) return@forEachIndexed
            val x = if (i == 0) t.left + pad else t.left + pad + ((i - 1) % 2) * colW
            if (i == 0) {
                p.cv.drawText(k, x, y, lab); Ink.line(p.cv, v, x, y + 44f, p.f.loraBold, 38f, ink, t.width() - 2 * pad); y += 100f
            } else {
                p.cv.drawText(k, x, y, lab); Ink.line(p.cv, v, x, y + 40f, p.f.interBold, 32f, ink, colW - 20f)
                if (i % 2 == 0) y += 90f
            }
        }
        // The stub: a dashed tear line and a barcode.
        p.cv.drawLine(t.left + 40f, notchY, t.right - 40f, notchY, p.paint(Ink.alpha(ink, 90), 3f).apply { pathEffect = DashPathEffect(floatArrayOf(14f, 12f), 0f) })
        val bt = notchY + 40f; val bb = t.bottom - 40f
        var x = t.left + pad; var k = 0; val seed = b.document.hashCode()
        while (x < t.right - pad && bb > bt) { val w = 3f + ((seed shr (k % 24)) and 3) * 3f; if (k % 2 == 0) p.cv.drawRect(x, bt, x + w, bb, p.paint(ink)); x += w + 4f; k++ }
        return null
    }

    private fun due(p: Pad, ob: OfBook): String? {
        val days = CardStats.daysRead(ob.s, ob.b)
        if (days.isEmpty()) return "No reading days logged for this book yet"
        val manila = 0xFFE9DCC0.toInt(); val ink = 0xFF3A2A1A.toInt()
        val card = RectF(p.m, p.y, p.w - p.m, p.bottom)
        p.cv.drawRoundRect(RectF(card).apply { offset(8f, 12f) }, 8f, 8f, p.paint(0x50000000))
        p.cv.drawRoundRect(card, 8f, 8f, p.paint(manila))
        var y = card.top + 80f
        p.cv.drawText("DATE DUE", card.centerX(), y, p.tp(p.f.loraBold, 52f, ink).apply { textAlign = Paint.Align.CENTER; letterSpacing = 0.12f })
        y += 30f
        p.cv.drawLine(card.left + 30f, y, card.right - 30f, y, p.paint(ink, 3f))
        y += 56f
        val tl = Ink.layout(ob.b.displayTitle, p.tp(p.f.loraItalic, 40f, ink), (card.width() - 80f).toInt(), 1.1f, 2, Layout.Alignment.ALIGN_CENTER)
        Ink.text(p.cv, tl, card.left + 40f, y - 34f); y += tl.height + 20f
        p.cv.drawLine(card.centerX(), y, card.centerX(), card.bottom - 40f, p.paint(Ink.alpha(ink, 60), 2f))
        val rowH = 62f
        val perCol = ((card.bottom - 50f - y) / rowH).toInt().coerceAtLeast(1)
        val fit = perCol * 2
        val show = if (days.size > fit) days.take(fit - 1) else days
        val stampP = arrayOf(0xFF5B2A8C.toInt(), 0xFFB22A1E.toInt(), 0xFF1F4E8C.toInt())
        show.forEachIndexed { i, d ->
            val col = i / perCol; val row = i % perCol
            val cx = if (col == 0) card.left + card.width() / 4 else card.left + card.width() * 3 / 4
            val yy = y + row * rowH + 44f
            p.cv.drawLine(if (col == 0) card.left + 30f else card.centerX() + 20f, yy + 14f, if (col == 0) card.centerX() - 20f else card.right - 30f, yy + 14f, p.paint(Ink.alpha(ink, 40), 2f))
            p.cv.save(); p.cv.rotate(((abs(d.hashCode()) % 9) - 4).toFloat(), cx, yy)
            val t = (d.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " " + "%02d".format(d.dayOfMonth) + " " + d.year % 100).uppercase()
            p.cv.drawText(t, cx, yy, p.tp(p.f.mono, 34f, Ink.alpha(stampP[i % 3], 220)).apply { textAlign = Paint.Align.CENTER; letterSpacing = 0.06f })
            p.cv.restore()
        }
        if (days.size > show.size) p.cv.drawText("+${days.size - show.size} more", card.left + card.width() * 3 / 4, y + (perCol - 1) * rowH + 44f, p.tp(p.f.mono, 30f, ink).apply { textAlign = Paint.Align.CENTER })
        return null
    }

    private fun barcode(p: Pad, ob: OfBook): String? {
        val bins = CardStats.timeAlong(ob.pts, 48)
        if (bins.sum() < 20 * 60) return "Needs more reading of this book on CrossPoint or KOReader, to see where the time went"
        val l = p.look
        val marks = ob.marks.map { (it * bins.size).toInt().coerceIn(0, bins.size - 1) }.toSet()
        p.kicker("Book barcode")
        p.title(ob.b.displayTitle, lines = 2)
        val peak = bins.indices.maxByOrNull { bins[it] }!!
        val footTop = p.foot("Bar height: time I spent there · pink: where I highlighted · lingered longest at ${Math.round((peak + 0.5) * 100.0 / bins.size)}%")
        val box = p.box(footTop - 50f)
        box.top += 20f
        val max = bins.max().toFloat().coerceAtLeast(1f)
        val gap = 4f
        val bw = (box.width() - gap * (bins.size - 1)) / bins.size
        bins.forEachIndexed { i, v ->
            val bh = box.height() * max(0.04f, v / max)
            p.cv.drawRect(box.left + i * (bw + gap), box.bottom - bh, box.left + i * (bw + gap) + bw, box.bottom, p.paint(if (i in marks) l.pink else l.fg))
        }
        val lab = p.tp(p.f.mono, 26f, l.dim)
        p.cv.drawText("START", box.left, box.bottom + 38f, lab)
        p.cv.drawText("END", box.right - lab.measureText("END"), box.bottom + 38f, lab)
        return null
    }

    private fun trading(p: Pad, ob: OfBook): String? {
        val b = ob.b
        val l = p.look
        val frame = p.cover(b)?.let { Ink.coverColor(it) }?.let { c -> if (Ink.luminance(c) < 0.25) Ink.lighten(c, 0.45f) else c } ?: l.amber
        val card = RectF(p.m, p.y - (if (p.tall) 20f else 0f), p.w - p.m, p.bottom)
        if (p.tall) { val extra = card.height() - card.width() * 1.4f; if (extra > 0) { card.top += extra / 2; card.bottom -= extra / 2 } }
        p.cv.drawRoundRect(RectF(card).apply { offset(10f, 14f) }, 30f, 30f, p.paint(0x60000000))
        p.cv.drawRoundRect(card, 30f, 30f, p.paint(frame))
        val inner = RectF(card).apply { inset(22f, 22f) }
        p.cv.drawRoundRect(inner, 18f, 18f, p.paint(l.slip))
        val ink = l.slipInk
        var y = inner.top + 60f
        val hp = (ob.pages ?: 0).takeIf { it > 0 }?.let { "$it HP" } ?: ""
        val hpP = p.tp(p.f.interBold, 40f, l.red)
        p.cv.drawText(hp, inner.right - 26f - hpP.measureText(hp), y, hpP)
        Ink.line(p.cv, QuoteCard.shortTitle(b.displayTitle), inner.left + 26f, y, p.f.loraBold, 44f, ink, inner.width() - 80f - hpP.measureText(hp))
        y += 24f
        val art = RectF(inner.left + 26f, y, inner.right - 26f, y + inner.height() * 0.42f)
        p.book(b, art, 8f)
        p.cv.drawRoundRect(art, 8f, 8f, p.paint(frame, 6f))
        y = art.bottom + 46f
        val type = listOfNotNull(StatsMore.genreOf(ob.s, b)?.uppercase(), ob.facts?.pace?.uppercase()).joinToString(" · ").ifBlank { "BOOK" }
        Ink.line(p.cv, type, inner.left + 26f, y, p.f.mono, 26f, Ink.shade(frame, 0.6f), inner.width() - 52f, spacing = 0.08f)
        y += 30f
        val moves = listOfNotNull(
            ob.rd.pace?.let { "Pace" to "${Math.round(it)} p/h" },
            ob.rd.readingDays.takeIf { it > 0 }?.let { "Reading days" to it.toString() },
            ob.marks.size.takeIf { it > 0 }?.let { "Quote strike" to it.toString() } ?: ob.rd.highlights.takeIf { it > 0 }?.let { "Quote strike" to it.toString() },
            ob.rd.days?.let { "Days to finish" to it.toString() }.takeIf { b.status == ReadStatus.FINISHED },
            b.rating?.takeIf { it > 0 }?.let { "My rating" to p.stars(it) },
        ).take(4)
        val mh = min(66f, (inner.bottom - 150f - y) / max(1, moves.size))
        for ((k, v) in moves) {
            y += mh
            p.cv.drawText(k, inner.left + 26f, y, p.tp(p.f.interBold, min(34f, mh * 0.55f), ink))
            p.cv.drawText(v, inner.right - 26f, y, p.tp(p.f.interBold, min(34f, mh * 0.55f), ink).apply { textAlign = Paint.Align.RIGHT })
            p.cv.drawLine(inner.left + 26f, y + 14f, inner.right - 26f, y + 14f, p.paint(Ink.alpha(ink, 40), 2f))
        }
        val flavour = ob.rd.passage?.clip?.text?.trim()?.let { if (it.length > 110) it.take(108).substringBeforeLast(' ') + "…" else it }
        if (flavour != null) {
            val fl = Ink.layout("“$flavour”", p.tp(p.f.loraItalic, 28f, Ink.alpha(ink, 200)), (inner.width() - 52f).toInt(), 1.15f, 2)
            Ink.text(p.cv, fl, inner.left + 26f, inner.bottom - 40f - fl.height)
        }
        // Rarity: a star per star you gave.
        val rar = (b.rating ?: 0.0).let { Math.round(it).toInt() }.coerceIn(0, 5)
        if (rar > 0) p.cv.drawText("★".repeat(rar), inner.right - 26f, inner.bottom - 14f, p.tp(p.f.inter, 26f, frame).apply { textAlign = Paint.Align.RIGHT })
        return null
    }

    private fun heartbeat(p: Pad, ob: OfBook): String? {
        val pages = ob.pages ?: return "Needs the book's page count"
        val beats = CardStats.heartbeat(ob.pts, pages)
        if (beats.size < 4) return "Needs a few sittings of this book on CrossPoint or KOReader"
        val l = p.look
        p.kicker("Book heartbeat")
        p.title(ob.b.displayTitle, lines = 2)
        val peak = beats.maxByOrNull { it.second }!!
        val calm = beats.minByOrNull { it.second }!!
        val footTop = p.foot("Fastest: ${Math.round(peak.second)} pages an hour at ${Math.round(peak.first * 100)}% · slowest around ${Math.round(calm.first * 100)}%")
        val box = p.box(footTop - 40f)
        box.top += 20f
        // ECG paper: a fine grid in red.
        val grid = p.paint(Ink.alpha(l.red, 40), 1.5f)
        var gx = box.left; while (gx <= box.right) { p.cv.drawLine(gx, box.top, gx, box.bottom, grid); gx += 40f }
        var gy = box.top; while (gy <= box.bottom) { p.cv.drawLine(box.left, gy, box.right, gy, grid); gy += 40f }
        val max = beats.maxOf { it.second }.coerceAtLeast(1.0)
        val base = box.bottom - box.height() * 0.15f
        val path = Path()
        path.moveTo(box.left, base)
        // Each step a beat: a quick rise to its pace, a dip below the line, back to the line.
        for ((pos, v) in beats) {
            val x = box.left + box.width() * pos.toFloat()
            val top = base - (box.height() * 0.78f) * (v / max).toFloat()
            path.lineTo(x - 10f, base); path.lineTo(x - 4f, top); path.lineTo(x + 3f, base + 24f); path.lineTo(x + 9f, base)
        }
        path.lineTo(box.right, base)
        p.cv.drawPath(path, p.paint(Ink.alpha(l.red, 90), 12f))
        p.cv.drawPath(path, p.paint(l.red, 5f))
        val px = box.left + box.width() * peak.first.toFloat()
        p.cv.drawCircle(px, base - box.height() * 0.78f, 12f, p.paint(l.amber))
        return null
    }

    private fun report(p: Pad, ob: OfBook): String? {
        val b = ob.b
        if (b.status != ReadStatus.FINISHED) return "For finished books"
        val rd = ob.rd
        val l = p.look
        p.kicker("Book report")
        val coverH = (p.bottom - p.y) * (if (p.sq) 0.36f else 0.32f)
        val cr = RectF(p.m, p.y + 6f, p.m + coverH / 1.5f, p.y + 6f + coverH)
        p.book(b, cr, 12f)
        val tx = cr.right + 40f; val tw = p.w - p.m - tx
        p.y = cr.top
        p.title(b.displayTitle, lines = 3, start = if (p.sq) 48f else 58f, x = tx, width = tw)
        b.author?.let { p.words(it, x = tx, width = tw) }
        rd.rating?.let { p.words(p.stars(it), size = 44f, color = l.amber, x = tx, width = tw, face = p.f.interBold) }
        p.y = max(cr.bottom, p.y) + 40f
        val cells = listOfNotNull(
            rd.days?.let { "$it" to if (it == 1) "day" else "days" },
            rd.pages?.let { num(it) to "pages" },
            rd.minutes.takeIf { it > 0 }?.let { hours(it) to "reading" },
            rd.perDay?.let { "$it" to "pages a day" },
            rd.highlights.takeIf { it > 0 }?.let { "$it" to "highlights" },
            rd.longestRun.takeIf { it > 1 }?.let { "$it" to "days in a row" },
        ).take(6)
        val passage = rd.passage?.clip?.text?.trim()
        val footTop = if (passage != null && !p.sq) {
            val pl = Ink.layout("“$passage”", p.tp(p.f.loraItalic, 34f, l.fg), (p.w - 2 * p.m).toInt(), 1.2f, if (p.tall) 5 else 3)
            Ink.text(p.cv, pl, p.m, p.bottom - pl.height); p.bottom - pl.height - 30f
        } else p.bottom
        val box = p.box(footTop)
        val cols = 3; val rows = (cells.size + 2) / 3
        if (rows == 0) return null
        val cw = (box.width() - 2 * 18f) / cols; val chh = min(200f, (box.height() - 18f * (rows - 1)) / rows)
        cells.forEachIndexed { i, (v, k) ->
            val r = RectF(box.left + (i % cols) * (cw + 18f), box.top + (i / cols) * (chh + 18f), 0f, 0f).apply { right = left + cw; bottom = top + chh }
            p.cv.drawRoundRect(r, 14f, 14f, p.paint(l.faint))
            Ink.bigNumber(p.cv, v, r.left + 20f, r.top + chh * 0.56f, chh * 0.38f, cw - 40f, l.inks[i % 5], p.f.interBold)
            p.cv.drawText(k, r.left + 22f, r.bottom - 22f, p.tp(p.f.inter, min(28f, chh * 0.15f), l.dim))
        }
        return null
    }

    /** The feelings offered first on the Feelings card: the book's moods, then some common ones. */
    fun feelingsFor(facts: BookFacts?): List<String> =
        ((facts?.moods.orEmpty().map { it.trim().replaceFirstChar { c -> c.uppercase() } }) + listOf("Heartbroken", "Tense", "Hopeful", "Amused", "Angry", "Awed"))
            .distinctBy { it.lowercase() }.take(8)

    private fun feelings(p: Pad, ob: OfBook, chosen: Map<String, Int>): String? {
        val b = ob.b
        val l = p.look
        val list = chosen.filterValues { it > 0 }.ifEmpty { feelingsFor(ob.facts).take(4).associateWith { 3 } }
        p.kicker("How it made me feel")
        val coverH = (p.bottom - p.y) * (if (p.sq) 0.3f else 0.3f)
        val cr = RectF(p.m, p.y + 6f, p.m + coverH / 1.5f, p.y + 6f + coverH)
        p.book(b, cr, 12f)
        val tx = cr.right + 40f; val tw = p.w - p.m - tx
        p.y = cr.top
        p.title(b.displayTitle, lines = 3, start = if (p.sq) 48f else 58f, x = tx, width = tw)
        b.rating?.takeIf { it > 0 }?.let { p.words(p.stars(it), size = 48f, color = l.amber, x = tx, width = tw, face = p.f.interBold) }
        p.y = max(cr.bottom, p.y) + 50f
        val box = p.box()
        val rowH = min(140f, box.height() / list.size)
        list.entries.forEachIndexed { i, (name, lv) ->
            val top = box.top + i * rowH
            Ink.line(p.cv, name, box.left, top + rowH * 0.42f, p.f.loraBold, min(44f, rowH * 0.34f), l.fg, box.width() * 0.42f)
            val dot = min(rowH * 0.36f, (box.width() * 0.55f) / 5 - 12f)
            for (k in 0 until 5) {
                val cx = box.right - (4 - k) * (dot + 14f) - dot / 2
                val cy = top + rowH * 0.3f
                if (k < lv) { p.cv.drawCircle(cx + 4f, cy + 4f, dot / 2, p.paint(Ink.alpha(l.inks[(i + 3) % 5], 140))); p.cv.drawCircle(cx, cy, dot / 2, p.paint(l.inks[(i + 1) % 5])) }
                else p.cv.drawCircle(cx, cy, dot / 2 - 2f, p.paint(l.faint, 4f))
            }
        }
        return null
    }

    private fun chapters(p: Pad, ob: OfBook): String? {
        val wn = ob.s.webNovels[ob.b.document] ?: return "For web novels"
        val total = wn.chapters ?: return "The story's chapter count isn't known yet"
        val week = LocalDate.now().minusDays(6) to LocalDate.now()
        val ch = CardStats.chapters(ob.s, ob.b.document, week) ?: return "No chapters of it read in the last 7 days"
        val l = p.look
        p.kicker("This week · ${wn.site}")
        p.big("Ch ${ch.first} → ${ch.second}", color = l.teal)
        p.words("${ch.second - ch.first} chapters of", color = l.fg)
        p.title(ob.b.displayTitle, lines = 2)
        val footTop = p.foot(listOfNotNull(wn.status, "$total chapters so far", wn.words?.let { "${num(it)} words" }).joinToString(" · "))
        val box = p.box(footTop)
        val coverH = min(box.height() - 80f, (box.width() / 2) * 1.5f)
        if (coverH > 120f) p.book(ob.b, RectF(box.centerX() - coverH / 3, box.top + 10f, box.centerX() + coverH / 3, box.top + 10f + coverH), 12f)
        val bar = RectF(box.left, box.bottom - 30f, box.right, box.bottom - 10f)
        p.cv.drawRoundRect(bar, 10f, 10f, p.paint(l.faint))
        p.cv.drawRoundRect(RectF(bar.left, bar.top, bar.left + bar.width() * ch.second / total, bar.bottom), 10f, 10f, p.paint(l.teal))
        return null
    }

    /** The kinds that make sense for [b] (a web novel's chapter card only for web novels, the report only once finished…). */
    fun bookKinds(s: Snapshot, b: Book): List<Kind> = Kind.entries.filter { it.book }.filter { k ->
        when (k) {
            Kind.NOW -> b.status != ReadStatus.FINISHED
            Kind.REPORT -> b.status == ReadStatus.FINISHED
            Kind.CHAPTERS -> b.document in s.webNovels
            else -> true
        }
    }
}
