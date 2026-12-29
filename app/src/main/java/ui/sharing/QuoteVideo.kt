package io.github.prithirajn.readync.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import io.github.prithirajn.readync.R
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""\S+""")
private val RX_2 = Regex("""\s+""")

/**
 * A passage as a short video for Reels, Stories or Threads. How it moves (typed out, word by word,
 * line by line, swept with a highlighter, a few words at a time, or a slow fade), where it sits (on
 * a page under its cover, straight on the scene, or as a subtitle over the cover), what's behind it,
 * the type, the pace and what else shows are all choices; the same scene draws the live preview in
 * the studio and every frame of the video. Encoded on the phone as an MP4 (H.264), 30 frames a second.
 */
object QuoteVideo {
    const val FPS = 30
    const val W = 1080

    enum class Motion(val label: String, val line: String) {
        TYPE("Typewriter", "Typed out letter by letter, with a cursor"),
        WORDS("Word by word", "Each word floats up in turn"),
        LINES("Line by line", "Lines rise in one after another"),
        HIGHLIGHT("Highlighter", "A marker sweeps across as if you're reading"),
        KINETIC("Kinetic", "A few big words at a time, then the whole passage"),
        FADE("Slow fade", "The passage drifts up, quietly"),
    }

    enum class Layout(val label: String) { CARD("Page"), OPEN("Scene"), SUBTITLE("Subtitle") }
    enum class Backdrop(val label: String) { SKETCH("Sketchbook"), WORLD("The book's world"), BLUR("Blurred cover"), COVER("The cover"), COLOUR("Cover colour"), NIGHT("Night"), PAPER("Paper") }
    enum class Face(val label: String, val res: Int, val scale: Float) {
        LORA("Lora", R.font.lora, 1f), PLEX("Plex Serif", R.font.book_plex, 0.95f), CRIMSON("Crimson", R.font.book_crimson, 1.08f),
        INSTRUMENT("Instrument", R.font.book_instrument, 1.12f), INTER("Inter", R.font.inter, 0.92f),
        PIXEL("Pixel", R.font.book_pixelify, 0.95f), HAND("Hand", R.font.caveat, 1.25f),
    }
    enum class Pace(val label: String, val k: Float) { SLOW("Slow", 0.7f), NORMAL("Normal", 1f), FAST("Fast", 1.5f) }
    enum class Shape(val label: String, val h: Int) { STORY("Story", 1920), POST("Post", 1350), SQUARE("Square", 1080) }

    data class Spec(
        val motion: Motion = Motion.TYPE,
        val layout: Layout = Layout.CARD,
        val backdrop: Backdrop = Backdrop.SKETCH,
        val face: Face = Face.LORA,
        val pace: Pace = Pace.NORMAL,
        val shape: Shape = Shape.STORY,
        val cover: Boolean = true,
        val note: Boolean = true,
        val title: Boolean = true,
        val zoom: Boolean = true,
        val mark: Boolean = true,
        /** What drifts in the air; null takes it from the book's genres. */
        val air: Ambience.Theme? = null,
    )

    // ---- the last choices, kept for next time ----

    private fun prefs(context: Context) = context.getSharedPreferences("video", Context.MODE_PRIVATE)

    fun saved(context: Context): Spec = runCatching {
        val p = prefs(context)
        val d = Spec()
        Spec(
            motion = runCatching { Motion.valueOf(p.getString("motion", d.motion.name)!!) }.getOrDefault(d.motion),
            layout = runCatching { Layout.valueOf(p.getString("layout", d.layout.name)!!) }.getOrDefault(d.layout),
            // The sketchbook arrived in 4.79: shown once even if another backdrop was kept.
            backdrop = if (!p.getBoolean("sketchSeen", false)) Backdrop.SKETCH else runCatching { Backdrop.valueOf(p.getString("backdrop", d.backdrop.name)!!) }.getOrDefault(d.backdrop),
            face = runCatching { Face.valueOf(p.getString("face", d.face.name)!!) }.getOrDefault(d.face),
            pace = runCatching { Pace.valueOf(p.getString("pace", d.pace.name)!!) }.getOrDefault(d.pace),
            shape = runCatching { Shape.valueOf(p.getString("shape", d.shape.name)!!) }.getOrDefault(d.shape),
            cover = p.getBoolean("cover", true), note = p.getBoolean("note", true), title = p.getBoolean("title", true),
            zoom = p.getBoolean("zoom", true), mark = p.getBoolean("mark", true),
            air = p.getString("air", null)?.let { a -> Ambience.Theme.entries.firstOrNull { it.name == a } },
        )
    }.getOrDefault(Spec())

    fun save(context: Context, s: Spec) {
        prefs(context).edit().putString("motion", s.motion.name).putString("layout", s.layout.name).putString("backdrop", s.backdrop.name)
            .putString("face", s.face.name).putString("pace", s.pace.name).putString("shape", s.shape.name)
            .putBoolean("cover", s.cover).putBoolean("note", s.note).putBoolean("title", s.title).putBoolean("zoom", s.zoom).putBoolean("mark", s.mark).putString("air", s.air?.name ?: "AUTO").putBoolean("worldSeen", true).putBoolean("sketchSeen", true).apply()
    }

    class Input(val text: String, val note: String?, val title: String, val author: String?, val where: String?, val cover: Bitmap?,
        /** The book's genres and kinds, for the theme of what drifts behind the words. */
        val genres: List<String> = emptyList(),
        /** The app's spot inks and whether its paper is dark, for the sketchbook. */
        val inks: List<Int> = Sketch.DARK_INKS,
        val dark: Boolean = true)

    /** Anything that can be drawn frame by frame as a video: its size, its length, and the frame at any moment. */
    interface Frames {
        val w: Int
        val h: Int
        val duration: Float
        fun draw(cv: Canvas, t: Float)
    }

    // ---- the scene: everything worked out once, then drawn at any moment ----

    class Scene(context: Context, private val x: Input, private val s: Spec) : Frames {
        override val w = W
        override val h = s.shape.h
        private val f = Ink.faces(context)
        /** The cover's colours, which everything behind the words is made of. */
        val pal: Ambience.Palette = x.cover?.let { Ambience.palette(it) } ?: Ambience.palette(Ink.SIGNAL)
        /** What drifts in the air: your choice, or the book's (by its genres). */
        val theme: Ambience.Theme = s.air ?: Ambience.themeFor(x.genres)
        private val worldSeed = (x.title.lowercase().hashCode().toLong() shl 16) xor (x.author ?: "").hashCode().toLong()
        private val tint = pal.main
        private val face: Typeface = runCatching { ResourcesCompat.getFont(context, s.face.res) }.getOrNull() ?: f.lora
        private val backdrop = if (x.cover == null && (s.backdrop == Backdrop.BLUR || s.backdrop == Backdrop.COVER)) Backdrop.COLOUR else s.backdrop
        private val onPaper = s.layout == Layout.CARD || backdrop == Backdrop.PAPER || (backdrop == Backdrop.SKETCH && !x.dark)
        private val ink = if (onPaper) 0xFF221F1C.toInt() else Ink.TEXT
        private val noteInk = if (onPaper) Ink.shade(tint, 0.55f) else Ink.lighten(tint, 0.55f)
        private val markInk = if (onPaper) Ink.alpha(pal.accent, 110) else Ink.alpha(Ink.lighten(pal.accent, 0.2f), 140)
        private val showCover = s.cover && x.cover != null && s.layout != Layout.SUBTITLE || (s.cover && x.cover == null && s.layout == Layout.CARD)
        private val words = if (s.face == Face.HAND) x.text.trim() else io.github.prithirajn.readync.trackers.quoted(x.text.trim())
        private val note = x.note?.takeIf { s.note && it.isNotBlank() }?.trim()

        private val back: Bitmap by lazy { background() }
        private val coverH = if (h >= 1900) 520f else if (h >= 1300) 380f else 300f
        private val coverTop = if (h >= 1900) 230f else 100f
        private val pad = 60
        private val bookSprite: Bitmap? = if (!showCover) null else {
            val ch = if (s.layout == Layout.OPEN) coverH * 0.7f else coverH
            val cw = ch * 2f / 3f
            Bitmap.createBitmap((cw + pad * 2).toInt(), (ch + pad * 2).toInt(), Bitmap.Config.ARGB_8888).also {
                Ink.drawBook(Canvas(it), x.cover, RectF(pad.toFloat(), pad.toFloat(), pad + cw, pad + ch), tint, f, x.title)
            }
        }
        private val coverCenterY = when (s.layout) {
            Layout.CARD -> coverTop + coverH / 2
            else -> coverTop + coverH * 0.35f
        }
        /** Where the words go, and the page under them for the card. */
        private val card: RectF? = if (s.layout == Layout.CARD) RectF(80f, (if (showCover) coverTop + coverH + 80f else 160f), w - 80f, h - (if (h >= 1900) 260f else 150f)) else null
        private val textBox: RectF = when (s.layout) {
            Layout.CARD -> RectF(card!!.left + 70f, card.top + 80f, card.right - 70f, card.bottom - 170f)
            Layout.OPEN -> RectF(100f, if (showCover) coverTop + coverH * 0.7f + 110f else h * 0.2f, w - 100f, h - (if (h >= 1900) 330f else 200f))
            Layout.SUBTITLE -> RectF(90f, h * 0.56f, w - 90f, h - (if (h >= 1900) 300f else 170f))
        }
        private val cardSprite: Bitmap? = card?.let { c ->
            Bitmap.createBitmap((c.width() + pad * 2).toInt(), (c.height() + pad * 2).toInt(), Bitmap.Config.ARGB_8888).also {
                Canvas(it).drawRoundRect(RectF(pad.toFloat(), pad.toFloat(), pad + c.width(), pad + c.height()), 36f, 36f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (backdrop == Backdrop.PAPER) 0xFFFBF8F2.toInt() else 0xFFF3EFE7.toInt(); setShadowLayer(40f, 0f, 18f, 0x88000000.toInt())
                })
            }
        }
        private val np = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.caveat; textSize = 58f; color = noteInk }
        private val nl: StaticLayout? = note?.let { Ink.layout(it, np, textBox.width().toInt(), 1.05f, 3) }
        private val qp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; color = ink }
        private val start = when (s.layout) { Layout.CARD -> 64f; Layout.OPEN -> 74f; Layout.SUBTITLE -> 58f } * s.face.scale
        private val ql: StaticLayout = Ink.fit(words, qp, textBox.width().toInt(), (textBox.height() - (nl?.height ?: 0) - 40f).toInt().coerceAtLeast(200), start, 30f, if (s.face == Face.HAND) 1.15f else 1.34f)
        private val wordSpans: List<IntRange> = RX_1.findAll(ql.text).map { it.range }.toList()
        private val chunks: List<String> = run {
            val out = ArrayList<String>(); var cur = StringBuilder()
            for (wd in words.split(RX_2).filter { it.isNotBlank() }) {
                if (cur.isNotEmpty() && (cur.length + wd.length > 16 || cur.count { it == ' ' } >= 2)) { out += cur.toString(); cur = StringBuilder() }
                if (cur.isNotEmpty()) cur.append(' ')
                cur.append(wd)
            }
            if (cur.isNotEmpty()) out += cur.toString()
            out
        }

        // The timeline, in seconds (see MotionRules for why things move as they do).
        private val M = MotionRules
        /** The page (or, without one, the cover) has landed: the passage may start (rule 5). */
        private val tIn = 0.95f
        private val wordCount = wordSpans.size.coerceAtLeast(1)
        private val reveal: Float = (when (s.motion) {
            Motion.TYPE -> words.length / 28f
            Motion.WORDS -> wordCount * 0.16f + M.MEDIUM
            Motion.LINES -> ql.lineCount * 0.42f + M.LONG
            Motion.HIGHLIGHT -> ql.lineCount * 0.6f
            Motion.KINETIC -> chunks.size * 0.62f + M.LONG
            Motion.FADE -> 2.2f
        } / s.pace.k).coerceIn(1.4f, 11f)
        private val r0 = tIn + 0.15f
        private val tTyped = r0 + reveal
        private val tNote = tTyped + (if (nl != null) 1.2f else 0f)
        private val tTitle = tNote + 0.15f
        /** Everything is there: held long enough to read it (rule 7). */
        private val tHold = tTitle + M.LONG + M.hold(wordCount) / s.pace.k.coerceAtLeast(0.7f)
        /** Everything leaves in reverse order (rule 8): mark and title, the words, the page, the book. */
        private val outFor = M.exit(M.LONG)
        private val tOut = tHold
        override val duration: Float = tOut + 0.36f + outFor + 0.3f
        /** The frame for a still (a photo, or a motion photo's cover picture): all there, just settled. */
        val keyTime: Float get() = (tTitle + M.LONG + 0.4f).coerceAtMost(tOut - 0.05f)

        /** How far the exit of a layer leaving [delay] seconds into the outro has got, 0–1, accelerating. */
        private fun out(t: Float, delay: Float): Float = M.accel(M.phase(t, tOut + delay, outFor))

        /**
         * The book's world (sky, land, fog and light for the world backdrop) and what floats in it
         * (3D things and the air), on every backdrop; solid things kept from behind words on the scene.
         */
        private val scrim = Paint().apply {
            shader = LinearGradient(0f, textBox.top - 260f, 0f, h.toFloat(), intArrayOf(0x00000000, 0x8C000000.toInt(), 0xB3000000.toInt()), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        }
        private val world by lazy {
            World(theme, pal, w, h, worldSeed, full = backdrop == Backdrop.WORLD, onLight = backdrop == Backdrop.PAPER,
                avoid = if (s.layout == Layout.CARD) null else RectF(textBox).apply { inset(-60f, -60f) })
        }
        /** The sketchbook: doodles kept off the words, the book and the mark, and only over the page's edges. */
        private val sketch by lazy {
            val keep = ArrayList<RectF>()
            keep += RectF(textBox).apply { inset(-30f, -30f) }
            bookSprite?.let { b -> val bw = b.width - pad * 2f; val bh = b.height - pad * 2f; keep += RectF(w / 2f - bw / 2 - 40f, coverCenterY - bh / 2 - 40f, w / 2f + bw / 2 + 40f, coverCenterY + bh / 2 + 40f) }
            keep += RectF(w / 2f - 220f, h - 150f, w / 2f + 220f, h.toFloat())
            Sketch(theme, x.inks, pal.accent, x.dark, w, h, worldSeed, keep, card)
        }

        private fun background(): Bitmap {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            val full = RectF(0f, 0f, w.toFloat(), h.toFloat())
            fun shade(top: Int, mid: Int, bottom: Int) = cv.drawRect(full, Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(top, mid, bottom), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            })
            when (backdrop) {
                Backdrop.SKETCH -> sketch.paintPaper(cv)
                Backdrop.WORLD -> world.paintSky(cv)
                Backdrop.BLUR -> { val soft = Ink.softBlur(x.cover!!); Ink.drawCover(cv, soft, full); soft.recycle(); shade(0x73000000, 0x99000000.toInt(), 0xD9000000.toInt()) }
                Backdrop.COVER -> { Ink.drawCover(cv, x.cover!!, full); shade(0x40000000, 0x80000000.toInt(), 0xF0000000.toInt()) }
                Backdrop.COLOUR -> {
                    // The cover's main colour to its dark, with a glow of its accent coming up from below.
                    cv.drawRect(full, Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Ink.shade(pal.main, 0.55f), Ambience.mix(pal.dark, Ink.shade(pal.main, 0.18f), 0.5f), Shader.TileMode.CLAMP) })
                    cv.drawCircle(w * 0.2f, h * 0.15f, w * 1.0f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = RadialGradient(w * 0.2f, h * 0.15f, w * 1.0f, Ink.alpha(Ink.lighten(pal.main, 0.25f), 150), Ink.alpha(pal.main, 0), Shader.TileMode.CLAMP)
                    })
                    cv.drawCircle(w * 0.85f, h * 0.95f, w * 0.8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = RadialGradient(w * 0.85f, h * 0.95f, w * 0.8f, Ink.alpha(pal.accent, 90), Ink.alpha(pal.accent, 0), Shader.TileMode.CLAMP)
                    })
                }
                Backdrop.NIGHT -> {
                    // Dark, lit by the cover's two colours.
                    Ink.wallpaper(cv, w, h, pal.main, 0.15f)
                    cv.drawCircle(w * 0.9f, h * 0.4f, w * 0.85f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = RadialGradient(w * 0.9f, h * 0.4f, w * 0.85f, Ink.alpha(pal.accent, 100), Ink.alpha(pal.accent, 0), Shader.TileMode.CLAMP)
                    })
                }
                Backdrop.PAPER -> {
                    // Paper with a wash of the cover's light colour, so it's this book's paper.
                    cv.drawColor(Ambience.mix(0xFFEDE6D8.toInt(), pal.light, 0.22f))
                    // A faint grain, so it reads as paper rather than a flat colour.
                    val rnd = java.util.Random(7); val dot = Paint()
                    repeat(9000) { dot.color = if (rnd.nextBoolean()) 0x10000000 else 0x14FFFFFF; val px = rnd.nextFloat() * w; val py = rnd.nextFloat() * h; cv.drawRect(px, py, px + 2f, py + 2f, dot) }
                    cv.drawRect(full, Paint().apply { shader = RadialGradient(w / 2f, h / 2f, h * 0.8f, intArrayOf(0x00000000, 0x00000000, 0x33000000), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP) })
                }
            }
            return bmp
        }

        private fun inked(alpha: Float) = TextPaint(qp).apply { this.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt() }
        private fun lineText(line: Int) = ql.text.subSequence(ql.getLineStart(line), ql.getLineEnd(line)).toString().trimEnd('\n')

        /** The book's place at [t]: dropped in on a spring, swaying with the camera, lifted away at the end. */
        private fun bookAt(t: Float, b: Bitmap, sway: Float): Triple<Float, Float, Float> {
            val k = M.spring(M.phase(t, 0.12f, M.LONG + 0.25f), bounce = 0.3f)
            val o = out(t, 0.36f)
            val y = coverCenterY - (1 - k) * (coverCenterY + b.height) - o * (coverCenterY + b.height * 0.8f) + sway * 14f * M.DEPTH_BOOK
            val rot = (1 - k) * -16f - 2f + sway * 1.2f - o * 8f
            return Triple(w / 2f + sway * 10f * M.DEPTH_BOOK, y, rot)
        }

        /** The frame at [t] seconds, drawn in the video's own size (scale the canvas for a smaller preview). */
        override fun draw(cv: Canvas, t: Float) {
            cv.drawColor(0xFF000000.toInt())
            val sway = M.drift(t, duration)
            // The camera: a slow push in and back, and a gentle sway, less for far things (rule 6).
            val z = if (s.zoom) 1f + 0.07f * M.swell(t, duration) else 1f
            cv.save(); cv.scale(z, z, w / 2f, h / 2f); cv.translate(sway * 18f * M.DEPTH_BACK, M.drift(t, duration, phase = 1.3f) * 12f * M.DEPTH_BACK)
            cv.drawBitmap(back, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            cv.restore()
            // Ambient light, drifting.
            if (backdrop == Backdrop.SKETCH) sketch.draw(cv, t, duration, inEnd = tIn + 1.1f, outStart = tOut + 0.3f, outFor = outFor)
            else world.draw(cv, t, duration, sway, M.drift(t, duration, phase = 1.3f), if (s.zoom) M.swell(t, duration) else 0f,
                alpha = if (backdrop == Backdrop.WORLD) 1f else 0.85f)
            // Words straight on the world get a soft shade behind them, so they read on a bright sky.
            if (backdrop == Backdrop.WORLD && s.layout != Layout.CARD) cv.drawRect(0f, textBox.top - 260f, w.toFloat(), h.toFloat(), scrim)
            // The book drops in and settles (with a trace of motion blur while it falls fast), and is lifted away at the end.
            bookSprite?.let { b ->
                val fall = M.phase(t, 0.12f, M.LONG + 0.25f)
                if (fall > 0f && fall < 0.35f) for ((i, back) in listOf(2f / FPS, 1f / FPS).withIndex()) {
                    val (gx, gy, gr) = bookAt(t - back, b, sway)
                    cv.save(); cv.translate(gx, gy); cv.rotate(gr)
                    cv.drawBitmap(b, -b.width / 2f, -b.height / 2f, Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = if (i == 0) 40 else 80 })
                    cv.restore()
                }
                val (bx, by, br) = bookAt(t, b, sway)
                val o = out(t, 0.36f)
                cv.save(); cv.translate(bx, by); cv.rotate(br)
                cv.drawBitmap(b, -b.width / 2f, -b.height / 2f, Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (255 * (1f - o)).toInt() })
                cv.restore()
            }
            // The page rises and settles, a breath after the book (rules 1 and 3); it goes before the book.
            val pk = M.spring(M.phase(t, 0.38f, M.LONG), bounce = 0.12f)
            val po = out(t, 0.24f)
            cv.save()
            if (card != null && cardSprite != null) {
                if (pk <= 0f || po >= 1f) { cv.restore(); drawMark(cv, t); return }
                val lift = (1 - pk) * 140f - po * 90f + sway * 6f
                val sc = 0.965f + 0.035f * pk
                cv.translate(0f, lift); cv.scale(sc, sc, w / 2f, card.centerY())
                cv.drawBitmap(cardSprite, card.left - pad, card.top - pad, Paint().apply { alpha = (255 * M.decel(pk.coerceAtMost(1f)) * (1f - po)).toInt() })
                if (backdrop == Backdrop.SKETCH) sketch.drawTape(cv, card, M.decel(pk.coerceAtMost(1f)) * (1f - po))
            } else cv.translate(sway * 8f * M.DEPTH_WORDS, 0f)
            // The words leave together, rising and quickening, before the page (rule 2).
            val wo = out(t, 0.12f)
            if (wo > 0f) { cv.translate(0f, -46f * wo) }
            val wa = 1f - wo
            val left = textBox.left
            val top = textBox.top
            val p = M.phase(t, r0, reveal)
            when (s.motion) {
                Motion.TYPE -> {
                    val exact = p * ql.text.length
                    val shown = exact.toInt()
                    for (line in 0 until ql.lineCount) {
                        val st = ql.getLineStart(line); val en = ql.getLineEnd(line)
                        if (st >= shown) break
                        val upto = min(en, shown)
                        val txt = ql.text.subSequence(st, upto).toString().trimEnd('\n')
                        // The last few letters ink in rather than pop (rule 1).
                        val settled = (upto - 3).coerceAtLeast(st)
                        val solid = ql.text.subSequence(st, settled).toString()
                        cv.drawText(solid, left + ql.getLineLeft(line), top + ql.getLineBaseline(line), inked(wa))
                        for (ci in settled until upto) {
                            val ch = ql.text[ci]; if (ch == '\n') continue
                            val age = ((exact - ci) / 3f).coerceIn(0f, 1f)
                            cv.drawText(ch.toString(), left + ql.getPrimaryHorizontal(ci), top + ql.getLineBaseline(line) + (1 - M.decel(age)) * 10f, inked(wa * (0.35f + 0.65f * age)))
                        }
                        if (txt.isEmpty()) continue
                    }
                    val blink = t < tTyped + 0.2f || ((t * 2).toInt() % 2 == 0)
                    if (t > tIn && blink && t < tOut) {
                        val at = shown.coerceIn(0, ql.text.length)
                        val line = ql.getLineForOffset(at)
                        val cx = left + ql.getPrimaryHorizontal(at)
                        cv.drawRoundRect(cx + 4f, top + ql.getLineTop(line) + 10f, cx + 10f, top + ql.getLineBottom(line) - 8f, 3f, 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (onPaper) Ink.alpha(tint, 220) else Ink.lighten(tint, 0.3f) })
                    }
                }
                Motion.WORDS -> {
                    // Each word springs up into place, a cascade that quickens (rule 4).
                    wordSpans.forEachIndexed { i, rg ->
                        val st = r0 + M.cascade(i, wordSpans.size, reveal, M.MEDIUM)
                        val ph = M.phase(t, st, M.MEDIUM + 0.15f)
                        if (ph <= 0f) return@forEachIndexed
                        val k = M.spring(ph, bounce = 0.2f)
                        val line = ql.getLineForOffset(rg.first)
                        val word = ql.text.subSequence(rg.first, rg.last + 1).toString()
                        val wx = left + ql.getPrimaryHorizontal(rg.first)
                        val wy = top + ql.getLineBaseline(line)
                        val sc = 0.9f + 0.1f * k
                        cv.save(); cv.scale(sc, sc, wx + qp.measureText(word) / 2f, wy)
                        cv.drawText(word, wx, wy + (1 - k) * 30f, inked(wa * M.decel((ph * 2f).coerceAtMost(1f))))
                        cv.restore()
                    }
                }
                Motion.LINES -> {
                    // Each line rises out of its own slot (a mask reveal), one after another.
                    for (line in 0 until ql.lineCount) {
                        val st = r0 + M.cascade(line, ql.lineCount, reveal, M.LONG)
                        val k = M.decel(M.phase(t, st, M.LONG))
                        if (k <= 0f) continue
                        val lt = top + ql.getLineTop(line); val lb = top + ql.getLineBottom(line)
                        cv.save(); cv.clipRect(left - 40f, lt - 6f, textBox.right + 40f, lb + 14f)
                        cv.drawText(lineText(line), left + ql.getLineLeft(line), top + ql.getLineBaseline(line) + (1 - k) * (lb - lt), inked(wa * (0.2f + 0.8f * k)))
                        cv.restore()
                    }
                }
                Motion.HIGHLIGHT -> {
                    val step = reveal / ql.lineCount.coerceAtLeast(1)
                    val textIn = M.decel(M.phase(t, tIn - 0.4f, M.LONG))
                    for (line in 0 until ql.lineCount) {
                        // The marker sweeps each line at reading pace, landing with a slight overshoot.
                        val lp = M.spring(M.phase(t, r0 + line * step, step * 1.15f), bounce = 0.15f)
                        val l0 = left + ql.getLineLeft(line); val l1 = left + ql.getLineRight(line)
                        val lt = top + ql.getLineTop(line) + 8f; val lb = top + ql.getLineBottom(line) - 4f
                        val right = l0 - 8f + (l1 - l0 + 16f) * lp
                        if (lp > 0f) cv.drawRoundRect(RectF(l0 - 8f, lt, right, lb), 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ink.alpha(markInk, ((markInk ushr 24) * wa).toInt()) })
                        val txt = lineText(line)
                        cv.drawText(txt, l0, top + ql.getLineBaseline(line) + (1 - textIn) * 18f, inked(wa * 0.4f * textIn))
                        if (lp > 0f) {
                            cv.save(); cv.clipRect(l0 - 8f, lt - 20f, right, lb + 20f)
                            cv.drawText(txt, l0, top + ql.getLineBaseline(line) + (1 - textIn) * 18f, inked(wa * textIn))
                            cv.restore()
                        }
                    }
                }
                Motion.KINETIC -> {
                    val words2 = reveal - M.LONG
                    val tt = t - r0
                    if (tt in 0f..words2) {
                        val per = words2 / chunks.size.coerceAtLeast(1)
                        val i = (tt / per).toInt().coerceIn(0, chunks.lastIndex)
                        val local = (tt - i * per) / per
                        // In on a spring from a little too big; out quickly upwards, overlapping the next (rules 2 and 3).
                        val kin = M.spring((local / 0.55f).coerceAtMost(1f), bounce = 0.3f)
                        val kout = if (i < chunks.lastIndex) M.accel(((local - 0.78f) / 0.22f).coerceIn(0f, 1f)) else 0f
                        val chunk = chunks[i]
                        val loud = chunk.split(' ').any { it.count(Char::isLetter) >= 7 }
                        val big = TextPaint(qp).apply {
                            textSize = (if (loud) 168f else 146f) * s.face.scale
                            if (loud) color = if (onPaper) Ink.shade(tint, 0.7f) else Ink.lighten(tint, 0.45f)
                            alpha = (255 * M.decel((local / 0.3f).coerceAtMost(1f)) * (1f - kout)).toInt()
                            textAlign = Paint.Align.CENTER
                        }
                        val wdt = big.measureText(chunk)
                        if (wdt > textBox.width()) big.textSize *= textBox.width() / wdt
                        val sc = 1.16f - 0.16f * kin
                        cv.save(); cv.translate(0f, -40f * kout); cv.scale(sc, sc, w / 2f, textBox.centerY())
                        cv.drawText(chunk, w / 2f, textBox.centerY() + big.textSize * 0.35f, big)
                        cv.restore()
                    } else if (tt > words2) {
                        // Then the whole passage, line by line out of its slots.
                        for (line in 0 until ql.lineCount) {
                            val k = M.decel(M.phase(t, r0 + words2 + line * 0.06f, M.LONG))
                            if (k <= 0f) continue
                            val lt = top + ql.getLineTop(line); val lb = top + ql.getLineBottom(line)
                            cv.save(); cv.clipRect(left - 40f, lt - 6f, textBox.right + 40f, lb + 14f)
                            cv.drawText(lineText(line), left + ql.getLineLeft(line), top + ql.getLineBaseline(line) + (1 - k) * (lb - lt), inked(wa * k))
                            cv.restore()
                        }
                    }
                }
                Motion.FADE -> {
                    // Line by line, slowly, drifting up into place.
                    for (line in 0 until ql.lineCount) {
                        val k = M.decel(M.phase(t, r0 + M.cascade(line, ql.lineCount, reveal * 0.6f, M.XLONG), M.XLONG + 0.4f))
                        if (k <= 0f) continue
                        cv.drawText(lineText(line), left + ql.getLineLeft(line), top + ql.getLineBaseline(line) + (1 - k) * 44f, inked(wa * k))
                    }
                }
            }
            // Your note, written in from left to right under the passage.
            if (nl != null && t > tTyped) {
                val nk = M.standard(M.phase(t, tTyped, tNote - tTyped))
                val ny = top + ql.height + 40f
                val saved = cv.saveLayerAlpha(left - 10f, ny - 10f, textBox.right + 20f, ny + nl.height + 20f, (255 * wa).toInt())
                cv.clipRect(left, ny, left + textBox.width() * nk + 20f, ny + nl.height + 10f)
                Ink.text(cv, nl, left, ny)
                cv.restoreToCount(saved)
            }
            // The book's title and where the passage is: the rule draws out, then the words rise in; first to leave.
            if (s.title) {
                val tk = M.decel(M.phase(t, tTitle, M.LONG))
                val to = out(t, 0f)
                val tka = tk * (1f - to)
                if (tka > 0f) {
                    val by = when (s.layout) { Layout.CARD -> card!!.bottom - 70f; else -> textBox.bottom + 90f } - to * 20f + (1 - tk) * 16f
                    val dim = if (onPaper) 0xFF8A8176.toInt() else Ink.DIM
                    val rule = 60f * M.decel(M.phase(t, tTitle - 0.1f, M.MEDIUM))
                    cv.drawRect(left, by - 70f, left + rule, by - 65f, Paint().apply { color = Ink.alpha(if (onPaper) tint else Ink.lighten(tint, 0.3f), (255 * tka).toInt()) })
                    Ink.line(cv, QuoteCard.shortTitle(x.title) + (x.author?.let { " · $it" } ?: ""), left, by - 18f, f.interBold, 32f, Ink.alpha(ink, (255 * tka).toInt()), textBox.width())
                    x.where?.let { Ink.line(cv, it.uppercase(), left, by + 24f, f.mono, 22f, Ink.alpha(dim, (255 * tka).toInt()), textBox.width(), spacing = 0.12f) }
                }
            }
            cv.restore()
            drawMark(cv, t)
        }

        /** The mark: last in, first out. */
        private fun drawMark(cv: Canvas, t: Float) {
            if (!s.mark) return
            val a = M.decel(M.phase(t, tTitle + 0.35f, M.MEDIUM)) * (1f - out(t, 0f))
            if (a <= 0f) return
            val saved = cv.saveLayerAlpha(0f, 0f, w.toFloat(), h.toFloat(), (255 * a).toInt())
            cv.translate(0f, (1 - a) * 12f)
            Ink.mark(cv, f, w / 2f, h - 60f)
            cv.restoreToCount(saved)
        }

        fun recycle() { back.recycle(); bookSprite?.recycle(); cardSprite?.recycle() }
    }

    /** Encodes [scene] into an MP4 in the cache and returns it. [progress] gets 0–1 as frames are made. Blocking. */
    fun encode(context: Context, scene: Frames, progress: (Float) -> Unit = {}): File {
        val frames = (scene.duration * FPS).toInt()
        val out = File(File(context.cacheDir, "shares").apply { mkdirs() }, "quote-${System.currentTimeMillis()}.mp4")
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, scene.w, scene.h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var written = 0L
        val info = MediaCodec.BufferInfo()
        fun drain(end: Boolean) {
            while (true) {
                val i = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    i == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end) return
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                    i >= 0 -> {
                        val buf = codec.getOutputBuffer(i)
                        if (buf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && track >= 0) {
                            // Frames as made, a 30th of a second apart, whatever the clock said.
                            info.presentationTimeUs = written * 1_000_000L / FPS
                            written++
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        codec.releaseOutputBuffer(i, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                    }
                }
            }
        }
        try {
            for (n in 0 until frames) {
                val cv = surface.lockHardwareCanvas()
                try { scene.draw(cv, n.toFloat() / FPS) } finally { surface.unlockCanvasAndPost(cv) }
                drain(false)
                progress((n + 1f) / frames)
            }
            codec.signalEndOfInputStream()
            drain(true)
        } finally {
            runCatching { codec.stop() }; runCatching { codec.release() }; runCatching { surface.release() }
            runCatching { if (track >= 0) muxer.stop() }; runCatching { muxer.release() }
        }
        return out
    }

    // ---- handing it on ----

    fun share(context: Context, file: File, text: String) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".pages", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, text)
            clipData = android.content.ClipData.newRawUri("Quote", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share video").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    /** Into Movies/Readync. False on Android 9 and older (where that needs a permission). */
    fun save(context: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/" + io.github.prithirajn.readync.Edition.name)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val cr = context.contentResolver
        val uri = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        cr.openOutputStream(uri)?.use { o -> file.inputStream().use { it.copyTo(o) } } ?: return false
        cr.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        return true
    }
}

/**
 * The video, playing on a loop so you can watch it before saving or sending it. Tap to pause and
 * play again.
 */
@androidx.compose.runtime.Composable
fun VideoPreview(file: File, aspect: Float, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
    var playing by androidx.compose.runtime.remember(file) { androidx.compose.runtime.mutableStateOf(true) }
    var player by androidx.compose.runtime.remember(file) { androidx.compose.runtime.mutableStateOf<android.widget.VideoView?>(null) }
    androidx.compose.foundation.layout.Box(
        modifier
            .aspectRatio(aspect)
            .clip(RoundedCornerShape(18.dp))
            .background(androidx.compose.ui.graphics.Color.Black)
            .bouncyClickable(RoundedCornerShape(18.dp), pressedScale = 0.98f, onClickLabel = if (playing) "Pause" else "Play") {
                player?.let { v -> if (v.isPlaying) { v.pause(); playing = false } else { v.start(); playing = true } }
            },
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        androidx.compose.ui.viewinterop.AndroidView(
            factory = { ctx ->
                android.widget.VideoView(ctx).apply {
                    setVideoPath(file.path)
                    setOnPreparedListener { mp -> mp.isLooping = true; mp.setVolume(0f, 0f); start() }
                    player = this
                }
            },
            modifier = androidx.compose.ui.Modifier.matchParentSize(),
            onRelease = { it.stopPlayback() },
        )
        if (!playing) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.size(64.dp).clip(androidx.compose.foundation.shape.CircleShape).background(androidx.compose.ui.graphics.Color(0x99000000)),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) { androidx.compose.material3.Text("▶", style = io.github.prithirajn.readync.ui.theme.CpType.section, color = androidx.compose.ui.graphics.Color.White) }
        }
    }
}
