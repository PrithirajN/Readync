package io.github.prithirajn.readync.source

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.sync.PageReader
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("^(\\p{L}\\.){1,3}\\p{L}?$")
private val RX_2 = Regex("\\s+")
private val RX_3 = Regex("\\._[A-Z0-9_]+_\\.")

/**
 * Book posts often show several covers side by side ("my top six", a grid per genre). Reading the
 * whole picture at once runs the covers' words together and loses most of them, so here each cover
 * is found on its own (a grid of book-shaped blocks on a plain background), read on its own at a
 * good size, and looked up from its own words: its big lettering (the title) and the name on it.
 */
object CoverGrid {

    /** A cover's place in its picture, in pixels. */
    data class Cell(val x0: Int, val y0: Int, val x1: Int, val y1: Int)

    /**
     * The covers in a picture: book-shaped blocks (taller than wide) set apart by the plain
     * background, lined up as a grid. Found twice — by colour against the background, and by edges
     * (dark covers on a dark background) — and the columns and rows pooled, so a cover missed one way
     * still lands in its grid cell. Fewer than two: not a grid, nothing returned.
     */
    fun cells(bmp: Bitmap): List<Cell> {
        val w = 240
        val s = w.toFloat() / bmp.width
        val h = (bmp.height * s).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bmp, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== bmp) small.recycle()
        val found = detect(px, w, h, false) + detect(px, w, h, true)
        if (found.size < 2) return emptyList()
        val mw = median(found.map { it[2] - it[0] })
        val mh = median(found.map { it[3] - it[1] })
        val cols = cluster(found.map { Triple((it[0] + it[2]) / 2f, it[0], it[2]) }, mw * 0.5f)
        val rows = cluster(found.map { Triple((it[1] + it[3]) / 2f, it[1], it[3]) }, mh * 0.5f)
        if (cols.size * rows.size < 2) return emptyList()
        val out = ArrayList<Cell>()
        for ((y0, y1) in rows) for ((x0, x1) in cols)
            out += Cell((x0 / s).toInt(), (y0 / s).toInt(), (x1 / s).toInt().coerceAtMost(bmp.width), (y1 / s).toInt().coerceAtMost(bmp.height))
        return out.take(24)
    }

    private fun detect(px: IntArray, w: Int, h: Int, edges: Boolean): List<FloatArray> {
        fun r(c: Int) = (c shr 16) and 255
        fun g(c: Int) = (c shr 8) and 255
        fun b(c: Int) = c and 255
        // The background: the middle colour of the picture's edge.
        val border = ArrayList<Int>()
        for (x in 0 until w) { border += px[x]; border += px[(h - 1) * w + x] }
        for (y in 0 until h) { border += px[y * w]; border += px[y * w + w - 1] }
        val br = border.map { r(it) }.sorted()[border.size / 2]
        val bgc = border.map { g(it) }.sorted()[border.size / 2]
        val bb = border.map { b(it) }.sorted()[border.size / 2]
        val on = BooleanArray(w * h) { i ->
            val c = px[i]
            val d = kotlin.math.abs(r(c) - br) + kotlin.math.abs(g(c) - bgc) + kotlin.math.abs(b(c) - bb)
            if (!edges) d > 60 else {
                val x = i % w; val y = i / w
                val c2 = px[y * w + minOf(x + 1, w - 1)]; val c3 = px[minOf(y + 1, h - 1) * w + x]
                val gr = kotlin.math.abs(r(c) - r(c2)) + kotlin.math.abs(g(c) - g(c2)) + kotlin.math.abs(b(c) - b(c2)) +
                    kotlin.math.abs(r(c) - r(c3)) + kotlin.math.abs(g(c) - g(c3)) + kotlin.math.abs(b(c) - b(c3))
                d > 40 || gr > 40
            }
        }
        val out = ArrayList<FloatArray>()
        val rowProfile = (0 until h).map { y -> (0 until w).count { on[y * w + it] }.toFloat() / w }
        for ((y0, y1) in runs(rowProfile, 0.15f, (h * 0.06f).toInt())) {
            val colProfile = (0 until w).map { x -> (y0 until y1).count { on[it * w + x] }.toFloat() / (y1 - y0) }
            for ((x0, x1) in runs(colProfile, 0.3f, (w * 0.08f).toInt())) {
                val sub = (y0 until y1).map { y -> (x0 until x1).count { on[y * w + it] }.toFloat() / (x1 - x0) }
                for ((a, b) in runs(sub, 0.3f, (h * 0.04f).toInt())) {
                    val cw = x1 - x0; val ch = b - a
                    if (ch.toFloat() / cw in 1.15f..1.9f && cw >= w * 0.12f) out += floatArrayOf(x0.toFloat(), (y0 + a).toFloat(), x1.toFloat(), (y0 + b).toFloat())
                }
            }
        }
        return out
    }

    private fun runs(p: List<Float>, thr: Float, minLen: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var start = -1
        for (i in 0..p.size) {
            val v = if (i < p.size) p[i] else 0f
            if (v > thr && start < 0) start = i
            if (v <= thr && start >= 0) { if (i - start >= minLen) out += start to i; start = -1 }
        }
        return out
    }

    private fun median(a: List<Float>): Float = a.sorted()[a.size / 2]

    /** Blocks grouped by where their middles fall; each group's usual edges. */
    private fun cluster(v: List<Triple<Float, Float, Float>>, tol: Float): List<Pair<Float, Float>> {
        val groups = ArrayList<MutableList<Triple<Float, Float, Float>>>()
        for (t in v.sortedBy { it.first }) {
            val last = groups.lastOrNull()
            if (last != null && t.first - last.last().first <= tol) last += t else groups += mutableListOf(t)
        }
        return groups.map { g -> median(g.map { it.second }) to median(g.map { it.third }) }
    }

    /** One cover read: its lines of text (biggest first), and a small picture of it kept to show. */
    data class Read(val lines: List<PageReader.Line>, val file: String?, val big: String? = null)

    /**
     * Every cover in the pictures, each read on its own. A small copy of each is kept in [keep]
     * (when given), to show beside what it turned out to be. [onCover] hears each cover read
     * (count so far, and the covers found up to now).
     */
    suspend fun read(context: Context, urls: List<String>, keep: File? = null, onCover: (Int, Int) -> Unit = { _, _ -> }): List<Read> {
        val out = ArrayList<Read>()
        var found = 0
        for ((i, u) in urls.withIndex()) {
            val bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { Http.bytes(u, maxBytes = 8_000_000) }.getOrNull()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            } ?: continue
            val cells = runCatching { cells(bmp) }.getOrDefault(emptyList())
            found += cells.size
            android.util.Log.i("CoverGrid", "picture $i ${bmp.width}x${bmp.height}: ${cells.size} covers")
            for ((k, c) in cells.withIndex()) {
                // Kept in the app's outside cache so the last post's covers can be looked at.
                val f = File(context.externalCacheDir ?: context.cacheDir, "post-cover-$i-$k.jpg")
                val ok = runCatching {
                    val crop = Bitmap.createBitmap(bmp, c.x0, c.y0, (c.x1 - c.x0).coerceAtLeast(1), (c.y1 - c.y0).coerceAtLeast(1))
                    // Covers read best around 900 px wide (small lettering gets lost below that).
                    val k2 = (900f / crop.width).coerceIn(1f, 4f)
                    val big = Bitmap.createScaledBitmap(crop, (crop.width * k2).toInt(), (crop.height * k2).toInt(), true)
                    f.outputStream().use { big.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    if (big !== crop) big.recycle()
                    crop.recycle()
                }.isSuccess
                if (!ok) continue
                val lines = runCatching { io.github.prithirajn.readync.ui.PageScanner.read(context, android.net.Uri.fromFile(f)) }.getOrDefault(emptyList())
                android.util.Log.i("CoverGrid", "cover $i-$k: " + lines.joinToString(" | ") { it.text })
                val kept = lines.filter { it.text.trim().length >= 2 }
                onCover(out.size + 1, found)
                if (kept.isEmpty()) continue
                // A small copy to show (about 240 px wide).
                val shown = keep?.let { dir ->
                    runCatching {
                        dir.mkdirs()
                        val crop = Bitmap.createBitmap(bmp, c.x0, c.y0, (c.x1 - c.x0).coerceAtLeast(1), (c.y1 - c.y0).coerceAtLeast(1))
                        val k3 = (240f / crop.width).coerceAtMost(1f)
                        val small = Bitmap.createScaledBitmap(crop, (crop.width * k3).toInt().coerceAtLeast(1), (crop.height * k3).toInt().coerceAtLeast(1), true)
                        val f2 = File(dir, "$i-$k.jpg")
                        f2.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                        if (small !== crop) small.recycle(); crop.recycle()
                        f2.absolutePath
                    }.getOrNull()
                }
                // A larger copy for the on-device AI to read, if the words on it don't find the book.
                val big = keep?.let {
                    runCatching {
                        val dir = File(context.cacheDir, "post-ai").apply { mkdirs() }
                        val crop = Bitmap.createBitmap(bmp, c.x0, c.y0, (c.x1 - c.x0).coerceAtLeast(1), (c.y1 - c.y0).coerceAtLeast(1))
                        val k4 = (768f / crop.width).coerceIn(0.25f, 3f)
                        val sized = Bitmap.createScaledBitmap(crop, (crop.width * k4).toInt().coerceAtLeast(1), (crop.height * k4).toInt().coerceAtLeast(1), true)
                        val f3 = File(dir, "$i-$k.jpg")
                        f3.outputStream().use { sized.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                        if (sized !== crop) sized.recycle(); crop.recycle()
                        f3.absolutePath
                    }.getOrNull()
                }
                out += Read(kept.sortedByDescending { it.bottom - it.top }, shown, big)
            }
            bmp.recycle()
        }
        return out
    }

    private val WEAK = setOf("the", "and", "of", "a", "an", "in", "to", "for", "on", "at", "by", "with")
    private val BLURB = Regex("(?i)\\b(novel|bestsell|best-sell|author of|bestseller|times|winner|praise|stories|edition|copyright|isbn|award|international|book club|sunday)\\b")

    private fun tokens(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{Nd}]+")).filter { it.isNotEmpty() }

    internal fun edits(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 3
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    /** Is [word] among the cover's words, allowing a letter or two misread? */
    private fun seen(word: String, words: List<String>): Boolean = words.any { t ->
        t == word || (word.length >= 4 && (t.contains(word) || (t.length >= 4 && word.contains(t) && t.length >= word.length - 2))) ||
            (word.length >= 4 && (word.length >= 7 || t.firstOrNull() == word.first()) && edits(t, word) <= (if (word.length >= 8) 2 else 1))
    }

    /** How much of a catalogue title shows on the cover (its telling words), 0..1. */
    private fun titleShown(title: String, words: List<String>): Float {
        val want = tokens(Matcher.baseTitle(title)).filter { it !in WEAK && it.length >= 2 }
        if (want.isEmpty()) return 0f
        return want.count { seen(it, words) }.toFloat() / want.size
    }

    /** A line as read, with digits read for letters inside words put back (C00KE → COOKE). */
    private fun fixed(l: String) = java.text.Normalizer.normalize(l, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("(?<=\\p{L})0|0(?=\\p{L})"), "o").replace(Regex("(?<=\\p{L})1(?=\\p{L})"), "l").trim()

    /** A line's sound words (3+ letters, no stray signs), as a search would want them. */
    private fun sound(l: String) = l.split(Regex("\\s+")).map { it.trim(',', '.', ')', '(', '|', ':', ';', '!', '"', '\'') }
        .filter { w -> w.length >= 3 && w.all { it.isLetter() || it == '\'' } || RX_1.matches(w) }

    /**
     * Looks a cover up from its own words. Covers read patchily (styled lettering comes out as
     * "ROAL WITCH" or "Ma+ot ROa"), and catalogue searches want every word to match, so it asks
     * several small questions — title with name, the name alone (the author's books), the title
     * alone, each other clean line — and keeps the first answer whose title's telling words are on
     * the cover with the author's surname (or, for a long title, nearly all of it). Blocking.
     */
    fun lookUp(lines: List<PageReader.Line>): PostBooks.Found? {
        val texts = lines.map { fixed(it.text) }
        val clean = texts.filter { it.length >= 2 && !BLURB.containsMatchIn(it) }
        if (clean.isEmpty()) return null
        val words = tokens(texts.joinToString(" "))
        val big = sound(title(lines.mapIndexed { i, l -> l.copy(text = texts[i]) })).joinToString(" ")
        val name = clean.map { sound(it) }.firstOrNull { p -> p.size in 2..4 && p.joinToString(" ") != big }?.joinToString(" ")
        val others = clean.map { sound(it).joinToString(" ") }.filter { it.split(" ").size >= 2 && it != big && it != name }
        val tries = (listOfNotNull(
            listOfNotNull(big.ifBlank { null }, name).joinToString(" ").ifBlank { null },
            name,
            big.takeIf { it.length >= 4 },
        ) + big.split(" ").filter { it.length >= 4 }.take(2).mapNotNull { w -> name?.let { "$w ${it.split(" ").last()}" } } + listOfNotNull(
        ) + others.take(3) + pairs(clean)).map { it.replace(RX_2, " ").trim().take(100) }.filter { it.length >= 4 }.distinct().take(12)
        bigNow.set(big)
        val maxH = lines.maxOf { it.bottom - it.top }
        largeNow.set(lines.indices.filter { lines[it].bottom - lines[it].top >= maxH * 0.35f }.joinToString(" ") { texts[it] })
        for (q in tries) {
            val hit = goodreads(q, words) ?: google(q, words) ?: openLibrary(q, words)
            android.util.Log.i("CoverGrid", "look up \"$q\" -> ${hit?.let { it.title + " / " + it.author } ?: "nothing"}")
            if (hit != null) return hit
        }
        return null
    }

    /** Two of the cover's longest sound words at a time: still findable when every line is half misread. */
    private fun pairs(clean: List<String>): List<String> {
        val long = clean.flatMap { sound(it) }.filter { it.length >= 4 && it.lowercase() !in WEAK }.distinctBy { it.lowercase() }.sortedByDescending { it.length }.take(4)
        return (0 until long.size).flatMap { i -> (i + 1 until long.size).map { j -> long[i] + " " + long[j] } }.take(4)
    }

    /**
     * The on-device AI's reading of one cover (the picture at [file]) whose words didn't find the book:
     * styled lettering a text reader garbles, it reads like a person, helped by what the text reader
     * made of it ([words]) and by knowing the cover. Title and author, or null when it isn't sure.
     */
    fun aiRead(m: io.github.prithirajn.readync.ai.TextModel, file: String, words: String): Pair<String, String?>? {
        val prompt = """This picture is the front cover of one book, cut out of a social media post. Read the book's title and its author's name on it.
The lettering may be decorative, distressed or stylised; read it the way a person would.
A text reader made this of it (it may be wrong or incomplete): "${words.take(200)}"
If you recognise this exact cover and are sure, give the book's real title and author.
Answer with JSON only, no other words:
{"title":"…","author":"… or null","confidence":"high|medium|low"}
If it isn't a book cover, or you can't read the title: {"title":null}"""
        val reply = runCatching { m.look(file, prompt) }.getOrNull() ?: return null
        val o = runCatching { JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1)) }.getOrNull() ?: return null
        val title = o.optString("title").takeIf { !o.isNull("title") && it.isNotBlank() && it != "null" }?.trim('"', '“', '”', ' ') ?: return null
        if (o.optString("confidence").equals("low", true)) return null
        val author = o.optString("author").takeIf { !o.isNull("author") && it.isNotBlank() && it != "null" }?.trim()
        return title to author
    }

    /**
     * The catalogue's book for a title and author the AI read off a cover: kept only when its title is
     * the one read (its telling words, a letter or two either way) and, when an author was read, by them.
     * Blocking.
     */
    fun lookUpRead(title: String, author: String?): PostBooks.Found? {
        val want = tokens(title)
        val surname = author?.let { tokens(it).lastOrNull() }
        fun ok(t: String, authors: List<String>): Boolean {
            val telling = tokens(Matcher.baseTitle(t)).filter { it !in WEAK && it.length >= 2 }
            if (telling.isEmpty()) return false
            val shown = telling.count { seen(it, want) }.toFloat() / telling.size
            // And the other way: the title read is mostly in the catalogue's title (not a longer book's).
            val back = want.filter { it !in WEAK && it.length >= 2 }.let { w -> if (w.isEmpty()) 0f else w.count { seen(it, tokens(t)) }.toFloat() / w.size }
            val byThem = surname == null || authors.any { a -> tokens(a).any { it == surname || (surname.length >= 5 && edits(it, surname) <= 1) } }
            return shown >= 0.75f && back >= 0.6f && byThem
        }
        bigNow.set(title); largeNow.set(null)
        for (q in listOfNotNull(listOfNotNull(title, author).joinToString(" "), title.takeIf { author != null }).distinct()) {
            val hit = goodreads(q, want, ::ok) ?: google(q, want, ::ok) ?: openLibrary(q, want, ::ok)
            android.util.Log.i("CoverGrid", "AI read \"$q\" -> ${hit?.let { it.title + " / " + it.author } ?: "nothing"}")
            if (hit != null) return hit.copy(from = "cover")
        }
        // A letter or two misread in a short title ("Oblillette", "The Stitch Witchies"): the author's
        // books, one whose whole title is within a few letters of what was read.
        if (author != null && surname != null) {
            val read = Matcher.baseTitle(title).filter { it.isLetterOrDigit() }
            fun close(t: String, authors: List<String>): Boolean {
                val c = Matcher.baseTitle(t).filter { it.isLetterOrDigit() }
                return read.length >= 4 && c.isNotEmpty() && lev(c, read) <= maxOf(3, read.length / 4) &&
                    authors.any { a -> tokens(a).any { it == surname || (surname.length >= 5 && edits(it, surname) <= 1) } }
            }
            val hit = goodreads(author, want, ::close) ?: google("inauthor:\"$author\"", want, ::close)
            android.util.Log.i("CoverGrid", "AI read by \"$author\" -> ${hit?.let { it.title + " / " + it.author } ?: "nothing"}")
            if (hit != null) return hit.copy(from = "cover")
        }
        return null
    }

    /**
     * A title copied off a cover in its own script (by the AI): Goodreads' listings for it, the one whose
     * title is closest to it (and names the same volume, when the copy does), kept only when it's within
     * about a third of its letters. Names in [caption] help pick the author. Blocking.
     */
    fun lookUpCopied(title: String, author: String?, caption: String?): PostBooks.Found? {
        val read = title.filter { it.isLetterOrDigit() }
        if (read.length < 3) return null
        fun close(t: String, authors: List<String>): Boolean {
            val c = t.filter { it.isLetterOrDigit() }
            val main = t.substringBefore(" - ").substringBefore('|').filter { it.isLetterOrDigit() }
            return listOf(c, main).any { x -> x.isNotEmpty() && lev(x, read) <= maxOf(2, read.length / 3) } || (main.length >= 4 && read.contains(main))
        }
        val cap = (caption ?: "").lowercase()
        for (q in listOfNotNull(listOfNotNull(title, author).joinToString(" "), title).distinct()) {
            val r = runCatching {
                Http.request("GET", "https://www.goodreads.com/book/auto_complete?format=json&q=" + URLEncoder.encode(q, "UTF-8"),
                    mapOf("User-Agent" to DESKTOP, "Accept" to "application/json"), timeoutMs = 12_000)
            }.getOrNull()?.takeIf { it.ok } ?: continue
            val hits = runCatching { org.json.JSONArray(r.body) }.getOrNull() ?: continue
            val ok = (0 until hits.length()).mapNotNull { hits.optJSONObject(it) }.mapNotNull { h ->
                val t = PostBooks.unescape(h.optString("bookTitleBare").ifBlank { h.optString("title") })
                val a = PostBooks.unescape(h.optJSONObject("author")?.optString("name").orEmpty()).trim()
                if (t.isBlank() || !close(t, listOf(a))) null else Triple(t, a, h)
            }
            // Closest title first; an author named in the caption breaks a tie.
            val best = ok.minByOrNull { (t, a, _) -> lev(t.filter { it.isLetterOrDigit() }, read) * 10 - (if (a.isNotEmpty() && a.lowercase().split(' ').any { it.length >= 3 && it in cap }) 5 else 0) } ?: continue
            android.util.Log.i("CoverGrid", "AI copy \"$q\" -> ${best.first} / ${best.second}")
            val h = best.third
            val cover = h.optString("imageUrl").takeIf { it.startsWith("http") && !it.contains("nophoto") }?.replace(RX_3, ".")
            return PostBooks.Found(best.first, best.second.takeIf { it.isNotEmpty() && it != "Unknown Author" }, cover, null, h.optInt("numPages").takeIf { it > 0 }, "picture")
        }
        return null
    }

    /** Letters to change, add or drop to turn [a] into [b]. */
    private fun lev(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    private const val DESKTOP = Http.DESKTOP_UA

    /** Goodreads' search-box suggestions: up to 20 books for any words, new small-press ones included. */
    private fun goodreads(q: String, words: List<String>, ok: (String, List<String>) -> Boolean = { t, a -> accept(t, a, words) }): PostBooks.Found? {
        val bigWords = tokens(bigNow.get().orEmpty())
        val r = runCatching {
            Http.request("GET", "https://www.goodreads.com/book/auto_complete?format=json&q=" + URLEncoder.encode(q, "UTF-8"),
                mapOf("User-Agent" to DESKTOP, "Accept" to "application/json"), timeoutMs = 12_000)
        }.getOrNull()?.takeIf { it.ok } ?: return null
        val hits = runCatching { org.json.JSONArray(r.body) }.getOrNull() ?: return null
        val ok = ArrayList<PostBooks.Found>()
        for (i in 0 until hits.length()) {
            val h = hits.optJSONObject(i) ?: continue
            val title = PostBooks.unescape(h.optString("bookTitleBare").ifBlank { h.optString("title") }).ifBlank { continue }
            val author = PostBooks.unescape(h.optJSONObject("author")?.optString("name").orEmpty()).replace(RX_2, " ").trim()
            if (author.isBlank() || author == "Unknown Author" || title.contains(" by ", ignoreCase = true)) continue
            if (!ok(title, listOf(author))) continue
            val cover = h.optString("imageUrl").takeIf { it.startsWith("http") && !it.contains("nophoto") }
                ?.replace(RX_3, ".")
            ok += PostBooks.Found(title, author, cover, null, h.optInt("numPages").takeIf { it > 0 }, "cover")
        }
        // A cover also names the author's other books ("author of …"): the one in its big lettering wins.
        return ok.maxByOrNull { titleShown(it.title, bigWords) }
    }

    /** The cover being looked up's big lettering, for [goodreads] to weigh its answers by. */
    private val bigNow = ThreadLocal<String>()
    /** Its lettering down to a third of the biggest (title and author, not the small print). */
    private val largeNow = ThreadLocal<String>()

    /** A cover's biggest lettering, top to bottom: usually its title. */
    fun title(lines: List<PageReader.Line>): String {
        if (lines.isEmpty()) return ""
        val maxH = lines.maxOf { it.bottom - it.top }
        return lines.filter { it.bottom - it.top >= maxH * 0.55f && !BLURB.containsMatchIn(it.text) }.sortedBy { it.top }.joinToString(" ") { it.text.trim() }
    }

    private fun accept(title: String, authors: List<String>, words: List<String>): Boolean {
        val shown = titleShown(title, words)
        val telling = tokens(Matcher.baseTitle(title)).filter { it !in WEAK && it.length >= 2 }
        // The title must be in the cover's larger lettering, not a tagline or an "author of" line.
        val large = tokens(largeNow.get().orEmpty())
        if (large.isNotEmpty() && titleShown(title, large) < 0.5f) return false
        // The author's name on the cover: surname and first name (or its initials), so another writer with the same surname doesn't pass.
        val authorShown = authors.any { a ->
            val p = tokens(a)
            val last = p.lastOrNull() ?: return@any false
            val first = p.dropLast(1)
            last.length >= 3 && seen(last, words) && (first.isEmpty() ||
                (first.first().length >= 3 && seen(first.first(), words)) ||
                (first.all { it.length <= 2 } && first.all { f -> words.any { it == f || it == f.take(1) } }))
        }
        return when {
            telling.isEmpty() -> false
            telling.size == 1 -> shown >= 1f && authorShown
            // A short title can be any line's words ("Make a Deal" in a tagline): its author, or the big lettering, must agree.
            // (A half-read word — "DECER" for DECEPTION — counts when the author's full name is there too.)
            telling.size == 2 -> shown >= 1f && (authorShown || titleShown(title, tokens(bigNow.get().orEmpty())) >= 1f) ||
                authorShown && telling.all { w -> seen(w, words) || (w.length >= 6 && words.any { t -> t.length >= 4 && w.commonPrefixWith(t).length >= 4 }) }
            else -> shown >= 0.75f || (shown >= 0.5f && authorShown)
        }
    }

    private fun google(q: String, words: List<String>, ok: (String, List<String>) -> Boolean = { t, a -> accept(t, a, words) }): PostBooks.Found? {
        val j = runCatching {
            JSONObject(Http.request("GET", "https://www.googleapis.com/books/v1/volumes?maxResults=8&printType=books&q=" + URLEncoder.encode(q, "UTF-8"), timeoutMs = 12_000).body)
        }.onFailure { android.util.Log.i("CoverGrid", "google: $it") }.getOrNull() ?: return null
        val items = j.optJSONArray("items") ?: return null
        for (i in 0 until items.length()) {
            val v = items.optJSONObject(i)?.optJSONObject("volumeInfo") ?: continue
            val title = v.optString("title").ifBlank { continue }
            val authors = v.optJSONArray("authors")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            if (!ok(title, authors)) continue
            val isbn = v.optJSONArray("industryIdentifiers")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("type") == "ISBN_13" }?.optString("identifier")
            }
            val cover = v.optJSONObject("imageLinks")?.let { it.optString("thumbnail").ifBlank { it.optString("smallThumbnail") } }
                ?.ifBlank { null }?.replace("http://", "https://")?.replace("&edge=curl", "")
            return PostBooks.Found(title, authors.firstOrNull(), cover, isbn, v.optInt("pageCount").takeIf { it > 0 }, "cover")
        }
        return null
    }

    private fun openLibrary(q: String, words: List<String>, ok: (String, List<String>) -> Boolean = { t, a -> accept(t, a, words) }): PostBooks.Found? {
        val j = runCatching {
            JSONObject(Http.request("GET", "https://openlibrary.org/search.json?q=" + URLEncoder.encode(q, "UTF-8") + "&limit=8&fields=title,author_name,isbn,cover_i,number_of_pages_median", timeoutMs = 12_000).body)
        }.getOrNull() ?: return null
        val docs = j.optJSONArray("docs") ?: return null
        for (i in 0 until docs.length()) {
            val d = docs.optJSONObject(i) ?: continue
            val title = d.optString("title").ifBlank { continue }
            val authors = d.optJSONArray("author_name")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            if (!ok(title, authors)) continue
            val isbn = d.optJSONArray("isbn")?.let { a -> (0 until a.length()).map { a.optString(it) }.firstOrNull { it.length == 13 } }
            val cover = d.optInt("cover_i").takeIf { it > 0 }?.let { "https://covers.openlibrary.org/b/id/$it-L.jpg" }
            return PostBooks.Found(title, authors.firstOrNull(), cover, isbn, d.optInt("number_of_pages_median").takeIf { it > 0 }, "cover")
        }
        return null
    }
}
