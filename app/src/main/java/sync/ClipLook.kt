package io.github.prithirajn.readync.sync

import androidx.compose.ui.graphics.Color
import io.github.prithirajn.readync.source.Clipping
import org.json.JSONObject

/**
 * How a highlight is drawn: KOReader's style ("drawer") and colour, KOnnotation's look for its
 * category ("mask") and margin symbol ("mark"), its label and sticker. What the reader gave is on
 * the highlight; what you change here is kept in extras ("look.<id>": d, c, m, k, t, s) and wins.
 */
data class ClipLook(
    val drawer: String?, val color: String?, val mask: String?, val mark: String?,
    val tag: String?, val sticker: String?,
) {
    enum class Kind { NONE, FILL, UNDERLINE, STRIKE, INVERT, SIDEBAR, FRAME, OUTLINE, PATTERN }

    /** What to draw: the plugin's look when there is one, else KOReader's style. */
    fun kind(): Kind = when (mask) {
        "highlighter" -> Kind.FILL
        "underline", "thin", "thick", "double", "dashed", "dotted", "wavy", "waves", "zigzag" -> Kind.UNDERLINE
        "strike" -> Kind.STRIKE
        "invert" -> Kind.INVERT
        "sidebar" -> Kind.SIDEBAR
        "frame" -> Kind.FRAME
        "outline" -> Kind.OUTLINE
        "stripes", "stripes2", "dots", "diagonal", "grid", "crosshatch" -> Kind.PATTERN
        "none" -> Kind.NONE
        else -> when (drawer) {
            "lighten" -> Kind.FILL
            "underscore" -> Kind.UNDERLINE
            "strikeout" -> Kind.STRIKE
            "invert" -> Kind.INVERT
            null -> Kind.NONE
            else -> Kind.FILL
        }
    }

    companion object {
        fun key(id: String) = "look.$id"

        /** [clip]'s look, with your changes from [extras] over the reader's. */
        fun of(extras: Map<String, String>, clip: Clipping): ClipLook {
            val base = ClipLook(clip.drawer, clip.color, clip.mask, clip.mark, clip.tag, clip.sticker)
            val o = extras[key(clip.id)]?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return base
            fun pick(k: String, was: String?) = if (o.has(k)) o.optString(k).takeIf { it.isNotEmpty() } else was
            return ClipLook(pick("d", base.drawer), pick("c", base.color), pick("m", base.mask), pick("k", base.mark), pick("t", base.tag), pick("s", base.sticker))
        }

        /** Your changes as kept in extras: only what differs from the reader's; null when nothing does. */
        fun changes(clip: Clipping, look: ClipLook): String? {
            val o = JSONObject()
            fun put(k: String, now: String?, was: String?) { if (now != was) o.put(k, now ?: "") }
            put("d", look.drawer, clip.drawer); put("c", look.color, clip.color); put("m", look.mask, clip.mask)
            put("k", look.mark, clip.mark); put("t", look.tag, clip.tag); put("s", look.sticker, clip.sticker)
            return if (o.length() == 0) null else o.toString()
        }

        /** KOReader's highlight colours (and the plugin's brown and pink), as Readync draws them. */
        val COLORS = listOf("yellow", "orange", "red", "pink", "purple", "blue", "cyan", "green", "olive", "kn_brown", "gray")

        fun colorOf(name: String?, dark: Boolean): Color = when (name) {
            "red" -> Color(0xFFF07A7A)
            "orange" -> Color(0xFFF7AA5E)
            "yellow", null -> Color(0xFFF2D94E)
            "green" -> Color(0xFF7FD46E)
            "olive" -> Color(0xFFF59ACB)   // KOnnotation shows KOReader's olive as pink; plain KOReader users rarely pick olive
            "pink" -> Color(0xFFF59ACB)
            "cyan" -> Color(0xFF3FD9D0)
            "blue" -> Color(0xFF79AEF0)
            "purple" -> Color(0xFFB48CF5)
            "kn_brown" -> Color(0xFFCFAE8C)
            "gray" -> if (dark) Color(0xFF9A9A9A) else Color(0xFFB8B8B8)
            else -> Color(0xFFF2D94E)
        }

        fun colorName(name: String?): String = when (name) {
            "kn_brown" -> "brown"; "olive" -> "pink (olive)"; null -> "yellow"; else -> name
        }
    }
}
