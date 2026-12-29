package io.github.prithirajn.readync.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How things move in Readync's shared pictures and videos. One set of rules, so every quote video,
 * motion photo and moving card feels like the same hand made it:
 *
 * 1. **Two properties, never one.** Nothing only fades: it fades *and* moves (rises, settles, scales)
 *    — a fade alone reads as a glitch on a phone.
 * 2. **In slow, out quick.** Entrances decelerate ([decel]); exits accelerate ([accel]) and take two
 *    thirds of the time ([exit]). What arrives earns attention; what leaves gets out of the way.
 * 3. **Settle, don't stop.** Things with weight (a book, a card) land on a [spring] with a little
 *    overshoot; nothing stops dead except text, which must stay still to be read.
 * 4. **Cascade.** Groups come in one after another ([cascade]), each starting before the last has
 *    finished (overlap), the gaps closing as it goes so a long passage doesn't drag; the whole
 *    group is capped in time.
 * 5. **One hero at a time.** The passage starts moving only once its page has landed; the note and
 *    the title wait for the passage; the mark comes last.
 * 6. **Depth.** Far things move least: background 0.3, the book 0.6, the words 1 ([DEPTH_*]) — the
 *    slow camera drift and sway are scaled by depth, so the picture has layers.
 * 7. **Time to read.** Once it's all there, it holds for as long as it takes to read ([hold]), not a
 *    fixed beat.
 * 8. **Loops cleanly.** Everything leaves in reverse order and the camera comes back to where it
 *    started, so the last frame is the first: on Reels, Stories and in a motion photo it loops with
 *    no jump.
 * 9. **Curves, not lines.** The camera's drift and the ambient light move on sine curves that repeat
 *    over the whole video, never in straight lines, so they too are where they started at the end.
 */
internal object MotionRules {
    // Durations, in seconds.
    const val SHORT = 0.25f
    const val MEDIUM = 0.45f
    const val LONG = 0.7f
    const val XLONG = 1.0f

    // How much each layer moves with the camera.
    const val DEPTH_BACK = 0.3f
    const val DEPTH_BOOK = 0.6f
    const val DEPTH_WORDS = 1f

    /** A CSS-style cubic Bézier curve (x1, y1, x2, y2), solved for y at x. */
    class Bezier(private val x1: Float, private val y1: Float, private val x2: Float, private val y2: Float) {
        private fun at(a1: Float, a2: Float, t: Float): Float { val u = 1 - t; return 3 * u * u * t * a1 + 3 * u * t * t * a2 + t * t * t }
        private fun slope(a1: Float, a2: Float, t: Float): Float { val u = 1 - t; return 3 * u * u * a1 + 6 * u * t * (a2 - a1) + 3 * t * t * (1 - a2) }
        operator fun invoke(x: Float): Float {
            val xx = x.coerceIn(0f, 1f)
            if (xx == 0f || xx == 1f) return xx
            var t = xx
            repeat(8) {
                val d = slope(x1, x2, t)
                if (abs(d) < 1e-5f) return@repeat
                t = (t - (at(x1, x2, t) - xx) / d).coerceIn(0f, 1f)
            }
            return at(y1, y2, t)
        }
    }

    /** Entrances: quick to start, long gentle landing (Material's emphasized decelerate). */
    val decel = Bezier(0.05f, 0.7f, 0.1f, 1f)
    /** Exits: slow to start, then away. */
    val accel = Bezier(0.3f, 0f, 0.8f, 0.15f)
    /** Things that move from one place to another while staying on screen. */
    val standard = Bezier(0.2f, 0f, 0f, 1f)

    /**
     * A spring from 0 to 1 over normalised time 0–1 (it has settled by 1): [bounce] 0 is a smooth
     * landing, 0.3 a small overshoot (a book dropped on a table), 0.5 lively.
     */
    fun spring(t: Float, bounce: Float = 0.25f): Float {
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f
        val zeta = (1f - bounce).coerceIn(0.2f, 1f)
        val w = 9f // settles within t = 1 for these dampings
        return if (zeta >= 0.999f) {
            1f - (1f + w * t) * exp(-w * t)
        } else {
            val wd = w * sqrt(1 - zeta * zeta)
            1f - exp(-zeta * w * t) * (cos(wd * t) + zeta * w / wd * sin(wd * t))
        }
    }

    /** Progress 0–1 of something that starts at [start] and lasts [dur], at [t]. */
    fun phase(t: Float, start: Float, dur: Float): Float = if (dur <= 0f) (if (t >= start) 1f else 0f) else ((t - start) / dur).coerceIn(0f, 1f)

    /** An exit's length for an entrance of [enter] seconds (rule 2). */
    fun exit(enter: Float) = enter * 2f / 3f

    /**
     * When item [i] of [n] starts, cascading over at most [total] seconds: each item lasts [item] and
     * the next begins before it ends; the gaps shrink towards the end (ease-in spacing) so long runs
     * pick up pace.
     */
    fun cascade(i: Int, n: Int, total: Float, item: Float): Float {
        if (n <= 1) return 0f
        // Half even spacing, half ease-out: the gaps shrink as it goes.
        fun f(x: Float) = 0.5f * x + 0.5f * (1f - (1f - x) * (1f - x))
        // Every item starts before the one before it is 85% done (overlap), however few there are.
        val span = (total - item).coerceAtLeast(0f).coerceAtMost(0.85f * item / f(1f / (n - 1)))
        return span * f(i / (n - 1f))
    }

    /** Seconds to hold a finished passage of [words] words so it can be read (rule 7). */
    fun hold(words: Int): Float = (words / 3.3f).coerceIn(1.8f, 6f)

    /** A periodic drift over the whole video (rule 9): the same at the start and the end. */
    fun drift(t: Float, duration: Float, cycles: Int = 1, phase: Float = 0f): Float =
        sin((2 * PI * cycles * t / duration + phase).toFloat())

    /** 0 at the start and end of the video, 1 in the middle, smoothly (for the camera's push-in). */
    fun swell(t: Float, duration: Float): Float = (0.5f - 0.5f * cos((2 * PI * t / duration).toFloat()))
}
