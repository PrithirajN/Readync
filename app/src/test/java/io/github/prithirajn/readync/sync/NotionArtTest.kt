package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.sync.NotionArt.Face
import io.github.prithirajn.readync.sync.NotionArt.Vol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** The Notion pictures, drawn as SVG (into build/notion-art) and checked: nothing outside its picture, titles inside their spines. */
class NotionArtTest {
    private class Svg(val w: Int, val h: Int) : NotionArt.Pen {
        val out = StringBuilder(); var clips = 0; val odd = ArrayList<String>(); var said = ArrayList<String>()
        private val names = mapOf(Face.POSTER to "riso_fraunces", Face.ROUND to "book_youngserif", Face.SQUARE to "book_tektur", Face.PLAIN to "inter")
        private fun ink(c: Int, line: Float, mix: Boolean = false, dash: Boolean = false): String {
            val rgb = "#%06X".format(c and 0xFFFFFF); val a = (c ushr 24) / 255f
            return (if (line > 0) "fill=\"none\" stroke=\"$rgb\" stroke-opacity=\"$a\" stroke-width=\"$line\"" else "fill=\"$rgb\" fill-opacity=\"$a\"") + (if (mix) " style=\"mix-blend-mode:multiply\"" else "") + if (dash) " stroke-dasharray=\"6 5\"" else ""
        }
        private fun ok(vararg v: Float) { if (v.any { it.isNaN() || it.isInfinite() }) odd += "not a number" }
        override fun rect(x: Float, y: Float, w: Float, h: Float, color: Int, line: Float, round: Float, dash: Boolean) { ok(x, y, w, h); if (w < 0 || h < 0) odd += "rect $w x $h"; out.append("<rect x=\"$x\" y=\"$y\" width=\"$w\" height=\"$h\" rx=\"$round\" ${ink(color, line, dash = dash)}/>") }
        override fun circle(x: Float, y: Float, r: Float, color: Int, line: Float, mix: Boolean) { ok(x, y, r); out.append("<circle cx=\"$x\" cy=\"$y\" r=\"$r\" ${ink(color, line, mix)}/>") }
        override fun trace(t: NotionArt.Trace, color: Int, line: Float, mix: Boolean) { out.append("<path d=\"${t.steps.joinToString("") { (k, v) -> ok(*v); k + v.joinToString(" ") }}\" ${ink(color, line, mix)}/>") }
        override fun text(t: String, x: Float, y: Float, size: Float, face: Face, color: Int, align: Int, down: Boolean) {
            ok(x, y, size); val len = width(t, size, face); said += t
            if (size <= 0) odd += "no size: $t"
            if (down) { if (y + len > h) odd += "$t runs off" } else { val a = when (align) { 1 -> x - len; 2 -> x - len / 2; else -> x }; if (a < -1 || a + len > w + 1 || y > h) odd += "$t runs off" }
            val at = if (down) "transform=\"translate($x,$y) rotate(90) translate(0,${size * .35f})\"" else "x=\"$x\" y=\"$y\" text-anchor=\"${listOf("start", "end", "middle")[align]}\""
            out.append("<text $at font-family=\"${face.name}\" font-weight=\"${if (face == Face.POSTER) 850 else 700}\" font-size=\"$size\" ${ink(color, 0f)}>${t.replace("&", "&amp;").replace("<", "&lt;")}</text>")
        }
        override fun width(t: String, size: Float, face: Face): Float = length(names.getValue(face), t) * size * if (face == Face.POSTER) 1.16f else 1.03f
        override fun inside(x: Float, y: Float, w: Float, h: Float, draw: () -> Unit) { val k = "c${clips++}"; out.append("<clipPath id=\"$k\"><rect x=\"$x\" y=\"$y\" width=\"$w\" height=\"$h\"/></clipPath><g clip-path=\"url(#$k)\">"); draw(); out.append("</g>") }
    }

    companion object {
        // Java's own fonts, which Android's library for tests doesn't list.
        private val fonts = HashMap<String, Any>()
        private val fontClass = Class.forName("java.awt.Font")
        private val space = Class.forName("java.awt.font.FontRenderContext").getConstructor(Class.forName("java.awt.geom.AffineTransform"), Boolean::class.java, Boolean::class.java).newInstance(null, true, true)
        fun length(font: String, t: String): Float {
            val f = fonts.getOrPut(font) { fontClass.getMethod("createFont", Int::class.java, File::class.java).invoke(null, 0, File("src/main/res/font/$font.ttf"))!!.let { fontClass.getMethod("deriveFont", Float::class.java).invoke(it, 100f)!! } }
            val b = fontClass.getMethod("getStringBounds", String::class.java, space.javaClass).invoke(f, t, space)!!
            return (Class.forName("java.awt.geom.RectangularShape").getMethod("getWidth").invoke(b) as Double).toFloat() / 100f
        }
    }

    private fun draw(name: String, p: NotionArt.Pic): Svg {
        val s = Svg(p.w, p.h); p.draw(s); assertEquals(name, emptyList<String>(), s.odd)
        File("build/notion-art").apply { mkdirs() }.resolve("$name.svg").writeText("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ${p.w} ${p.h}\">${s.out}</svg>")
        return s
    }

    // Old books, whose titles anyone may show: these are also the pictures in the app and the README.
    private val books = listOf(
        Vol("Moby-Dick", "Herman Melville", 635, true), Vol("Emma", "Jane Austen", 474, true), Vol("The Time Machine", "H. G. Wells", 118, true), Vol("Middlemarch", "George Eliot", 880, true),
        Vol("Frankenstein", "Mary Shelley", 280, false), Vol("Pride and Prejudice", "Jane Austen", 432, false), Vol("Dracula", "Bram Stoker", 418, false), Vol("Little Women", "Louisa May Alcott", 759, false),
        Vol("Treasure Island", "Robert Louis Stevenson", 311, false), Vol("Jane Eyre", "Charlotte Brontë", 532, false), Vol("The Secret Garden", "Frances Hodgson Burnett", 331, false), Vol("Walden", "Henry David Thoreau", 352, false),
        Vol("Around the World in Eighty Days", "Jules Verne", 252, false), Vol("Wuthering Heights", "Emily Brontë", 416, false), Vol("The Call of the Wild", "Jack London", 172, false), Vol("Persuasion", "Jane Austen", 249, false),
        Vol("Kim", "Rudyard Kipling", 366, false), Vol("Gitanjali", "Rabindranath Tagore", 104, false), Vol("The War of the Worlds", "H. G. Wells", 192, false), Vol("Anne of Green Gables", "L. M. Montgomery", 320, false), Vol("Great Expectations", "Charles Dickens", 544, false), Vol("Peter Pan", "J. M. Barrie", 207, false),
    )
    private val today = LocalDate.of(2026, 12, 29)

    @Test fun theTemplatesPictures() {
        draw("dashboard", NotionArt.night(books)); draw("shelf", NotionArt.sill(books)); draw("case", NotionArt.bookcase(books.filter { !it.reading }))
        draw("poster", NotionArt.poster(NotionArt.Numbers(14, listOf("W" to 38, "T" to 72, "F" to 20, "S" to 95, "S" to 54, "M" to 81, "T" to 52), 2026, 31, 40)))
        val days = (0L..364L).filter { (it * 37 % 11) > 2 }.associate { today.minusDays(it).toString() to (10 + it * 53 % 90).toInt() }
        draw("journal", NotionArt.patchwork(days, today)); draw("quote", NotionArt.quote("I am no bird; and no net ensnares me: I am a free human being with an independent will.", "Jane Eyre"))
        for (b in books) draw("cover-" + b.title.lowercase().replace(Regex("[^a-z]+"), "-"), NotionArt.cover(b.title, b.author))
    }

    @Test fun anyLibraryFits() {
        val odd = listOf(Vol("The Will of the Many -- James Islington -- The Hierarchy Trilogy, 1, 2023 -- Gallery Saga Press -- 80b664c8", null, 0, true), Vol("It", "S. K.", 5000, false), Vol("কঙ্গোয় টিনটিন", null, 60, true),
            Vol("Donaudampfschifffahrtselektrizitätenhauptbetriebswerkbauunterbeamtengesellschaft", "Some Very Long Author Name, Another Very Long Author Name, A Third", 300, false), Vol("[Deluxe]", "", 1, false))
        for ((n, l) in listOf("none" to emptyList(), "one" to odd.take(1), "odd" to odd, "many" to (1..400).map { Vol("Book number $it of the long shelf", "Writer $it", it * 7 % 900, it < 9) })) {
            draw("t-night-$n", NotionArt.night(l)); draw("t-sill-$n", NotionArt.sill(l)); draw("t-case-$n", NotionArt.bookcase(l)); l.take(5).forEachIndexed { i, b -> draw("t-cover-$n$i", NotionArt.cover(b.title, b.author)) }
        }
        for ((n, g) in listOf(0 to 0, 3 to 0, 7 to 5, 64 to 70, 120 to 365)) draw("t-poster-$n", NotionArt.poster(NotionArt.Numbers(n * 11, (1..7).map { "M" to if (n == 0) 0 else it * n * 9 }, 2026, n, g)))
        draw("t-quilt-none", NotionArt.patchwork(emptyMap(), today)); draw("t-quote-none", NotionArt.quote(null, null)); draw("t-quilt-few", NotionArt.patchwork(mapOf(today.minusDays(1).toString() to 621, today.minusDays(9).toString() to 40), today))
        for (b in listOf("Emma", "Kim", "Dracula", "Walden", "Persuasion", "Moby-Dick")) draw("t-quote-${b.lowercase()}", NotionArt.quote("The next line you highlight goes here, or here.", b))
        assertTrue(draw("t-quote-long", NotionArt.quote("A very long passage that goes on and on. ".repeat(40), "A Book")).said.any { it.endsWith("…") })
    }

    @Test fun theCharts() {
        val names = "Jan Feb Mar Apr May Jun Jul Aug Sept Oct Nov Dec".split(' '); val days = "Monday Tuesday Wednesday Thursday Friday Saturday Sunday".split(' ')
        fun all(n: String, k: Int) {
            draw("${n}months", NotionArt.months(names.mapIndexed { i, m -> m to (380 + i * 211 % 900) * k })); draw("${n}piles", NotionArt.piles(names.mapIndexed { i, m -> m to (1 + i * 5 % 7) * k }))
            draw("${n}ratings", NotionArt.ratings(listOf(9, 14, 6, 2, 0).map { it * k })); draw("${n}weekdays", NotionArt.weekdays(days.mapIndexed { i, d -> d to (210 + i * i * 37) * k }))
            draw("${n}writers", NotionArt.writers(listOf("Jane Austen" to 6 * k, "Jules Verne" to 4 * k, "Charles Dickens" to 3 * k, "H. G. Wells" to 3 * k, "Rabindranath Tagore" to 2 * k)))
            draw("${n}lengths", NotionArt.lengths(listOf("under 200" to 6 * k, "200–349" to 14 * k, "350–499" to 9 * k, "500 and up" to 2 * k)))
        }
        all("ch-", 1); all("t-none-", 0); all("t-many-", 97)
        draw("t-writers-no", NotionArt.writers(emptyList())); draw("t-writers-long", NotionArt.writers(listOf("Donaudampfschifffahrtselektrizitätenhauptbetriebswerk von und zu Unterbeamtengesellschaft" to 1)))
        val wide = days.map { it.repeat(3) to 1 }; draw("t-days-long", NotionArt.weekdays(wide)); draw("t-months-long", NotionArt.months((1..12).map { "сентябрь" to 123456 }))
    }

    /** Every picture the bookshelf page has, in each theme (build/notion-art/page-<theme>-<name>.svg). */
    @Test fun thePagesPictures() {
        val m = "Jan Feb Mar Apr May Jun Jul Aug Sept Oct Nov Dec".split(' ')
        val reads = listOf("Moby-Dick", "Emma", "The Time Machine", "Middlemarch"); val d = (1..29).map { "$it" }
        // The last week is the poster's.
        val lately = listOf(listOf(0, 0, 0, 38), listOf(0, 30, 0, 42), listOf(0, 0, 0, 20), listOf(42, 0, 0, 53), listOf(0, 0, 18, 36), listOf(35, 46, 0, 0), listOf(52, 0, 0, 0))
        val quilt = (0L..364L).filter { (it * 37 % 11) > 2 }.associate { today.minusDays(it).toString() to (10 + it * 53 % 90).toInt() }
        val half = (1..10).map { if (it % 2 == 0) "${it / 2}" else "${it / 2}.5" }
        fun pics() = with(NotionArt) { mapOf(
            "night" to night(books), "poster" to poster(NotionArt.Numbers(14, listOf("W" to 38, "T" to 72, "F" to 20, "S" to 95, "S" to 54, "M" to 81, "T" to 52), 2026, 31, 40)), "patchwork" to patchwork(quilt, today),
            "days" to columns("Pages this month", "1,493 pages, aiming for 50 a day", d, reads.indices.map { k -> d.indices.map { i -> if (i >= 22) lately[i - 22][k] else if (i * 10 + k in listOf(91, 63, 50, 30)) 0 else if ((i / 7) == k || (i * 7 + k) % 9 == 0) (if (i == 0) 11 else 12) + (i * 31 + k * 17) % 60 else 0 } }, reads, line = 50),
            "months" to months(m.mapIndexed { i, x -> x to 380 + i * 211 % 900 }), "piles" to piles(m.mapIndexed { i, x -> x to 1 + i * 5 % 7 }),
            "genres" to columns("Genres you read", "", listOf("Classics", "Gothic", "Romance", "Adventure", "Science fiction", "Satire", "Mystery", "Poetry", "History", "Travel"), listOf(listOf(18, 9, 8, 7, 5, 4, 3, 3, 2, 1)), ground = 5),
            "ratings" to columns("How you rate", "4.1 on average", half, (0..2).map { k -> half.indices.map { i -> if (i < 3) 0 else (i * (3 + k) * 7 + k) % (i + 4) } }, listOf("2026", "2025", "2024"), ground = 3),
            "average" to columns("Your average rating", "", m, listOf(listOf(42, 38, 45, 41, 39, 44, 47, 40, 36, 43, 45, 41)), ground = 2, tenths = true),
            "weekdays" to weekdays("Monday Tuesday Wednesday Thursday Friday Saturday Sunday".split(' ').mapIndexed { i, x -> x to 210 + i * i * 37 }),
            "years" to columns("Books by year", "", listOf("2022", "2023", "2024", "2025", "2026"), listOf(listOf(12, 24, 33, 29, 31)), wide = 900, ground = 1),
            "formats" to ring("Your library", "214", "books", listOf("Ebook" to 131, "Print" to 52, "Audiobook" to 31)),
            "authors" to count(147, "writers", 4), "finished" to count(129, "books finished", 0), "writers" to writers(listOf("Jane Austen" to 6, "Jules Verne" to 4, "Charles Dickens" to 3, "H. G. Wells" to 3, "Rabindranath Tagore" to 2)),
        ) }
        for (t in NotionArt.Theme.entries) for ((n, p) in pics()) with(NotionArt) { draw("page-${t.id}-$n", p.inked(t)) }
        with(NotionArt) { draw("t-c-none", columns("Nothing yet", "", m, listOf(m.map { 0 }))); draw("t-c-no", columns("Nothing yet", "", emptyList(), emptyList())); draw("t-r-none", ring("Your library", "0", "books", emptyList())); draw("t-r-one", ring("Your library", "3", "books", listOf("Ebook" to 3)))
            draw("t-c-long", columns("Genres", "", (1..20).map { "Magical realism and more $it" }, listOf((1..20).map { it * 900 }), (1..12).map { "A very long title of a book, number $it, that goes on" })); draw("t-n", count(1234567, "books finished in all your years of reading", 2)) }
    }

    @Test fun namesAndStamps() {
        assertEquals("The Will of the Many", NotionArt.name("The Will of the Many -- James Islington -- 2023")); assertEquals("Sons of Darkness", NotionArt.name("Sons of Darkness (The Raag of Rta, #1)")); assertEquals("[Deluxe]", NotionArt.name("[Deluxe]"))
        assertEquals(NotionArt.night(books).stamp, NotionArt.night(books.toList()).stamp); assertNotEquals(NotionArt.night(books).stamp, NotionArt.night(books.drop(1)).stamp)
    }
}
