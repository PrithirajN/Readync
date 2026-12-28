package io.github.prithirajn.readync.source

import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_STICKER = Regex("""\[(?:sticker|figurinha):\s*[^\]\n]+]""")
private val RX_BLANK_LINES = Regex("""\n{3,}""")

/**
 * Names for KOReader highlights marked with KOnnotation Suite (github.com/dd-bug/konnotation.koplugin,
 * a KOReader plugin). KOReader itself keeps only a highlight's style ("drawer") and colour; the
 * plugin gives each style a category ("felt") and each colour in it a label ("lol") through a
 * preset, a JSON file. Readync reads those files where KOReader keeps them, and the book's preset
 * from its sidecar, and names each highlight "felt › lol". Nothing of the plugin's is copied here:
 * only its files are read, as its documented format describes them.
 *
 * Presets live in koreader/plugins/konnotation.koplugin/presets/ (the four that come with it) and
 * koreader/konnotation/presets/ (yours; one with the same id wins). A book's preset is
 * "konnotation_preset" in its sidecar; with none, KOReader's "konnotation_default_preset".
 */
object KoLabels {
    const val KEY_BOOK = "konnotation_preset"
    const val KEY_DEFAULT = "konnotation_default_preset"

    /** Extras keys: the presets found (id -> the file's JSON) and the default preset's id. */
    const val EXTRA_PRESETS = "konnotation.presets"
    const val EXTRA_DEFAULT = "konnotation.default"

    /** KOReader's highlight styles, by a preset type's "slot" (1–4). */
    private val DRAWERS = listOf("lighten", "underscore", "strikeout", "invert")

    /** A preset's colour names as KOReader stores them (the rest are the same word). */
    private val COLOR_IDS = mapOf("lilac" to "purple", "pink" to "olive", "turquoise" to "cyan", "brown" to "kn_brown")

    /** One category of a preset: its name, how it's drawn ("wavy"…), its margin symbol ("star"…), and its tab order. */
    data class Type(val category: String, val mask: String?, val icon: String?, val tab: Int, val explanation: String?)

    /** One label: its name, its colour key in the preset ("lilac"…), and the short text that says what it means. */
    data class Label(val label: String, val colorKey: String, val support: String?)

    /**
     * One preset: (drawer, KOReader colour) -> (category, label), and each category's look and
     * each label's meaning, by drawer and by (drawer, colour).
     */
    data class Preset(
        val id: String,
        val names: Map<Pair<String, String>, Pair<String, String>>,
        val title: String? = null,
        val types: Map<String, Type> = emptyMap(),
        val labels: Map<Pair<String, String>, Label> = emptyMap(),
    )

    /** KOReader's colour name for a preset's colour key ("lilac" -> "purple"). */
    fun colorId(key: String) = COLOR_IDS[key] ?: key

    /** A preset's colour key for KOReader's colour name ("olive" -> "pink"), so the plugin's colours show as it shows them. */
    fun colorKey(id: String) = COLOR_IDS.entries.firstOrNull { it.value == id }?.key ?: id

    /** The drawer KOReader keeps for a preset's slot (1–4). */
    fun drawerOf(slot: Int) = DRAWERS.getOrNull(slot - 1)

    /** Reads one preset file. Null when it isn't one. [lang] picks the names' language ("en"…). */
    fun parse(json: String, lang: String = "en"): Preset? = runCatching {
        val o = JSONObject(json)
        val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
        val types = o.optJSONArray("types") ?: return null
        val names = HashMap<Pair<String, String>, Pair<String, String>>()
        val kinds = HashMap<String, Type>()
        val meanings = HashMap<Pair<String, String>, Label>()
        for (i in 0 until types.length()) {
            val t = types.optJSONObject(i) ?: continue
            if (!t.optBoolean("enabled", true)) continue
            val drawer = DRAWERS.getOrNull(t.optInt("slot", 0) - 1) ?: continue
            val category = text(t.opt("name"), lang) ?: continue
            val margin = t.optJSONObject("margin")
            kinds[drawer] = Type(
                category, t.optString("mask").takeIf { it.isNotBlank() },
                margin?.takeIf { it.optString("kind") == "icon" }?.optString("icon")?.takeIf { it.isNotBlank() },
                t.optInt("tab", i + 1), text(t.opt("explanation"), lang),
            )
            val labels = t.optJSONArray("labels") ?: continue
            for (j in 0 until labels.length()) {
                val l = labels.optJSONObject(j) ?: continue
                val key = l.optString("color").takeIf { it.isNotBlank() } ?: continue
                val label = text(l.opt("label"), lang) ?: continue
                names[drawer to (COLOR_IDS[key] ?: key)] = category to label
                meanings[drawer to (COLOR_IDS[key] ?: key)] = Label(label, key, text(l.opt("support"), lang))
            }
        }
        Preset(id, names, text(o.opt("name"), lang), kinds, meanings).takeIf { names.isNotEmpty() }
    }.getOrNull()

    /** A name in [lang], else English, else the first one given (or a plain string). */
    private fun text(v: Any?, lang: String): String? = when (v) {
        is String -> v
        is JSONObject -> v.optString(lang).ifBlank { v.optString("en") }.ifBlank { v.keys().asSequence().map { v.optString(it) }.firstOrNull { it.isNotBlank() }.orEmpty() }
        else -> null
    }?.trim()?.takeIf { it.isNotEmpty() }

    /** "felt › lol" for a highlight in a book using [preset] (or the default), when the preset names it. */
    fun tagOf(presets: Map<String, Preset>, preset: String?, default: String?, drawer: String?, color: String?): String? {
        if (drawer == null || color == null) return null
        val p = presets[preset ?: default ?: return null] ?: return null
        val (category, label) = p.names[drawer to color] ?: return null
        return "$category \u203A $label"
    }

    /** All the presets kept in extras (id -> file JSON), read. */
    fun fromExtras(extras: Map<String, String>): Map<String, Preset> {
        val raw = extras[EXTRA_PRESETS]?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyMap()
        return raw.keys().asSequence().mapNotNull { k -> parse(raw.optString(k))?.let { k to it } }.toMap()
    }

    /** Extras with newly found preset files ([files]: the plugin's first, then yours) and the default preset. */
    fun intoExtras(extras: Map<String, String>, files: List<String>, default: String?): Map<String, String> {
        val raw = extras[EXTRA_PRESETS]?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        for (f in files) parse(f)?.let { raw.put(it.id, f) }
        var out = extras + (EXTRA_PRESETS to raw.toString())
        if (default != null) out = out + (EXTRA_DEFAULT to default)
        return out
    }

    /** The default preset's id from KOReader's own settings (settings.reader.lua), when set. */
    fun defaultFrom(settingsLua: String): String? =
        (runCatching { KoSidecar.Lua.parse(settingsLua) }.getOrNull() as? Map<*, *>)?.get(KEY_DEFAULT) as? String

    /**
     * A label already saved on the highlight itself, if a future KOnnotation (or another plugin)
     * writes one: a "konnotation" table with "category" and "label", or plain "label".
     */
    fun savedLabel(a: JSONObject): String? {
        a.optJSONObject("konnotation")?.let { k ->
            val label = k.optString("label").trim()
            val category = k.optString("category").trim()
            if (label.isNotEmpty()) return if (category.isNotEmpty()) "$category \u203A $label" else label
        }
        return a.optString("label", "").trim().takeIf { it.isNotEmpty() && it.length <= 80 }
    }

    /** A note without KOnnotation's sticker mark; null when nothing is left. */
    fun withoutSticker(note: String?): String? {
        if (note == null) return null
        if (!note.contains('[')) return note
        return note.replace(RX_STICKER, "").replace(RX_BLANK_LINES, "\n\n").trim().takeIf { it.isNotEmpty() }
    }

    /** Where the preset files are, under KOReader's folder [koDir]. */
    fun presetDirs(koDir: String) = listOf("$koDir/plugins/konnotation.koplugin/presets", "$koDir/konnotation/presets")

    /** A preset file's path as found while walking a folder: inside a KOnnotation presets folder. */
    fun isPresetFile(path: String): Boolean = path.endsWith(".json", true) &&
        (path.contains("/konnotation.koplugin/presets/") || path.contains("/konnotation/presets/"))
}

/** How KOReader plugins' extras show and travel (Sync › KOReader › KOReader plugins); kept in extras. */
object KoPluginPrefs {
    const val LABELS = "koplug.labels"         // "full" (felt › lol), "label" (lol), "category" (felt), "off"
    const val STICKERS = "koplug.stickers"     // "0" hides them
    const val STICKER_SIZE = "koplug.stickerSize" // "s", "m" (default), "l"
    const val STICKER_CARDS = "koplug.stickerCards" // "0": not on share cards
    const val EXPORT_LABELS = "koplug.exportLabels" // "0": not in exports
    const val PENCIL = "koplug.pencil"         // "send": handwritten notes go out like highlights
    const val ALL_PACKS = "koplug.allPacks"    // "0": copy only the stickers notes use, not whole packs

    /** [tag] ("felt › lol") as you chose to see it; null to show none. Handwriting's own tag always shows. */
    fun shown(extras: Map<String, String>, tag: String?): String? {
        if (tag.isNullOrBlank()) return null
        if (!tag.contains('\u203A')) return tag
        return when (extras[LABELS]) {
            "off" -> null
            "label" -> tag.substringAfter('\u203A').trim()
            "category" -> tag.substringBefore('\u203A').trim()
            else -> tag
        }
    }

    fun stickers(extras: Map<String, String>) = extras[STICKERS] != "0"
    fun stickerCards(extras: Map<String, String>) = extras[STICKER_CARDS] != "0"
    fun exportLabels(extras: Map<String, String>) = extras[EXPORT_LABELS] != "0"
    fun allPacks(extras: Map<String, String>) = extras[ALL_PACKS] != "0"
    fun stickerDp(extras: Map<String, String>) = when (extras[STICKER_SIZE]) { "s" -> 40; "l" -> 96; else -> 64 }
}
