package io.github.prithirajn.readync.ui

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * What's behind a moving quote, taken from the book: the cover's own colours (a main one, an accent,
 * a dark and a light) and a theme from its genres, which decides the book's [World] (embers and crystals
 * over mountains for fantasy, stars and a planet for science fiction, mist and dead trees for horror,
 * ruins and ash for dystopias, a city in the rain for thrillers, petals for romance, a forest of
 * falling leaves for nature writing, floating shapes and dust otherwise).
 */
object Ambience {

    /** The cover's colours: [main] covers most of it, [accent] is its liveliest other colour. */
    data class Palette(val main: Int, val accent: Int, val dark: Int, val light: Int)

    enum class Theme(val label: String) {
        EMBERS("Crystals and embers"), STARS("Space"), MIST("Haunted"), ASH("Ruins"), RAIN("City in the rain"), PETALS("Petals"), LEAVES("Forest"), DUST("Floating shapes"), NONE("Nothing")
    }

    private val KEYS: List<Pair<Theme, List<String>>> = listOf(
        Theme.MIST to listOf("horror", "gothic", "ghost", "eldritch", "occult", "supernatural", "creepy", "haunt", "vampire", "void"),
        Theme.ASH to listOf("dystopia", "post-apocalyptic", "apocalyptic", "apocalypse", "war", "grimdark", "chronos"),
        Theme.STARS to listOf("science fiction", "sci-fi", "scifi", "space", "cyberpunk", "first contact", "hard sf", "astronomy", "physics", "orbit"),
        Theme.EMBERS to listOf("fantasy", "magic", "dragon", "myth", "sword", "fairy", "litrpg", "progression", "cultivation", "citadel", "spire"),
        Theme.RAIN to listOf("thriller", "mystery", "crime", "noir", "detective", "suspense", "espionage"),
        Theme.PETALS to listOf("romance", "love", "poetry", "romantic"),
        Theme.LEAVES to listOf("nature", "nature writing", "environment", "gardening", "travel", "cozy", "pastoral"),
    )

    /** The theme for a book from its genres or kinds (first match in the order above), dust when nothing fits. */
    fun themeFor(genres: Collection<String>): Theme {
        val g = genres.map { it.lowercase() }
        for ((theme, keys) in KEYS) if (g.any { s -> keys.any { k -> s.contains(k) } }) return theme
        return Theme.DUST
    }

    // ---- the cover's colours ----

    /** The palette of a cover, from a small copy of it. */
    fun palette(cover: Bitmap): Palette {
        val small = Bitmap.createScaledBitmap(cover, 24, 36, true)
        val px = IntArray(small.width * small.height)
        small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
        if (small !== cover) small.recycle()
        return palette(px)
    }

    /** A palette for a book with no cover, from the one colour it has. */
    fun palette(seed: Int): Palette {
        val acc = hueShift(seed, 40f)
        return Palette(seed, acc, mix(seed, Color.BLACK, 0.7f), mix(seed, Color.WHITE, 0.75f))
    }

    /**
     * Colours binned by hue (12 bins) and lightness, counted; the biggest bin is the main colour,
     * the accent is the most colourful of the rest that's a real part of the cover (3% or more) and
     * not the same hue. Greys count towards the main colour but never become the accent.
     */
    fun palette(pixels: IntArray): Palette {
        val n = IntArray(12 * 3 + 3); val rr = LongArray(n.size); val gg = LongArray(n.size); val bb = LongArray(n.size)
        val hsv = FloatArray(3)
        for (p in pixels) {
            toHsv(p, hsv)
            val lv = if (hsv[2] < 0.35f) 0 else if (hsv[2] < 0.7f) 1 else 2
            val bin = if (hsv[1] < 0.18f) 36 + lv else (hsv[0] / 30f).toInt().coerceIn(0, 11) * 3 + lv
            n[bin]++; rr[bin] += (p shr 16 and 0xFF).toLong(); gg[bin] += (p shr 8 and 0xFF).toLong(); bb[bin] += (p and 0xFF).toLong()
        }
        fun avg(i: Int) = (0xFF shl 24) or ((rr[i] / n[i]).toInt() shl 16) or ((gg[i] / n[i]).toInt() shl 8) or (bb[i] / n[i]).toInt()
        val total = pixels.size.coerceAtLeast(1)
        val order = n.indices.filter { n[it] > 0 }.sortedByDescending { n[it] }
        if (order.isEmpty()) return palette(FALLBACK)
        // The main colour: the biggest coloured bin if it's at least half the size of the biggest
        // (so a cover that's mostly black with a red title still reads as red), else the biggest.
        val firstColoured = order.firstOrNull { it < 36 }
        val mainBin = if (firstColoured != null && n[firstColoured] * 2 >= n[order[0]]) firstColoured else order[0]
        var main = lively(avg(mainBin), 1.1f)
        val mainHue = hue(main)
        // A small patch counts if it's vivid (a red skull, gold lettering on a dark cover): that's
        // what the eye goes to, so it's what the scene is lit with.
        val accentBin = order.filter { it < 36 && it != mainBin && (mainBin >= 36 || hueGap(hue(avg(it)), mainHue) >= 35f) &&
            (n[it] * 100 >= total * 3 || (n[it] * 1000 >= total * 8 && sat(avg(it)) >= 0.5f && hsv(avg(it))[2] >= 0.45f)) }
            .maxByOrNull { sat(avg(it)) * hsv(avg(it))[2] * (0.6f + n[it].toFloat() / total) }
        val accent = accentBin?.let { lively(avg(it), 1.2f) } ?: if (mainBin >= 36) FALLBACK else hueShift(main, 40f)
        // A grey cover takes its accent as the main colour of the scene, so the air isn't grey.
        if (mainBin >= 36 && accentBin != null) main = mix(main, accent, 0.45f)
        val darkest = n.indices.filter { n[it] > 0 }.minByOrNull { lum(avg(it)) }!!
        val lightest = n.indices.filter { n[it] > 0 }.maxByOrNull { lum(avg(it)) }!!
        return Palette(main, accent, mix(avg(darkest), Color.BLACK, 0.35f), mix(avg(lightest), Color.WHITE, 0.3f))
    }

    // ---- colour helpers (plain ints, so they're testable off the device's Bitmap) ----

    internal fun wrap(v: Float, m: Float): Float = ((v % m) + m) % m
    fun alpha(c: Int, a: Int): Int = (c and 0xFFFFFF) or (a.coerceIn(0, 255) shl 24)
    fun mix(a: Int, b: Int, k: Float): Int {
        fun ch(s: Int) = ((a shr s and 0xFF) * (1 - k) + (b shr s and 0xFF) * k).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    private const val FALLBACK = 0xFF6C8CFF.toInt()
    private fun hsv(c: Int) = FloatArray(3).also { toHsv(c, it) }
    fun toHsv(c: Int, out: FloatArray) {
        val r = (c shr 16 and 0xFF) / 255f; val g = (c shr 8 and 0xFF) / 255f; val b = (c and 0xFF) / 255f
        val mx = maxOf(r, g, b); val mn = minOf(r, g, b); val d = mx - mn
        out[0] = when { d == 0f -> 0f; mx == r -> 60f * (((g - b) / d) % 6f); mx == g -> 60f * ((b - r) / d + 2f); else -> 60f * ((r - g) / d + 4f) }.let { if (it < 0f) it + 360f else it }
        out[1] = if (mx == 0f) 0f else d / mx; out[2] = mx
    }
    fun fromHsv(v: FloatArray): Int {
        val h = ((v[0] % 360f) + 360f) % 360f; val c = v[2] * v[1]; val x = c * (1 - abs((h / 60f) % 2f - 1)); val m = v[2] - c
        val (r, g, b) = when ((h / 60f).toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
        fun q(f: Float) = ((f + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (q(r) shl 16) or (q(g) shl 8) or q(b)
    }
    private fun hue(c: Int) = hsv(c)[0]
    private fun sat(c: Int) = hsv(c)[1]
    private fun lum(c: Int) = 0.299f * (c shr 16 and 0xFF) + 0.587f * (c shr 8 and 0xFF) + 0.114f * (c and 0xFF)
    private fun hueGap(a: Float, b: Float) = abs(a - b).let { if (it > 180f) 360f - it else it }
    private fun hueShift(c: Int, by: Float) = hsv(c).let { it[0] = (it[0] + by) % 360f; fromHsv(it) }
    private fun lively(c: Int, k: Float) = hsv(c).let { it[1] = (it[1] * k).coerceAtMost(1f); fromHsv(it) }
}
