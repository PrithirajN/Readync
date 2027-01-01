package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.ImportedQuote
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/**
 * A Kindle's "My Clippings.txt" (30 Dec): every highlight and note made on that Kindle, sideloaded and
 * sent books included, whatever language the Kindle is set to. A note is put on the highlight it was
 * written on; a highlight made longer afterwards (the Kindle keeps both) counts once.
 */
object KindleClippings {
    private enum class Kind { HIGHLIGHT, NOTE, BOOKMARK }
    private class Raw(val title: String, val author: String?, val kind: Kind, val page: Int?, val from: Int?, val to: Int?, val at: Long?, val text: String)

    private val SEPARATOR = Regex("(?m)^={8,}\\s*$")
    private val NOTE = Regex("\\b(note|nota|notiz|notitie|notat|anteckning|notatka)\\b|заметка|メモ|笔记|筆記|नोट|메모", RegexOption.IGNORE_CASE)
    private val HIGHLIGHT = Regex("highlight|markierung|surlignement|subrayado|evidenziazione|destaque|markering|выделенн|ハイライト|标注|標註|हाइलाइट|하이라이트", RegexOption.IGNORE_CASE)
    private val BOOKMARK = Regex("bookmark|lesezeichen|signet|marcador|segnalibro|bladwijzer|закладка|ブックマーク|书签|書籤|बुकमार्क|북마크", RegexOption.IGNORE_CASE)
    private val PAGE = Regex("\\b(?:page|seite|página|pagina|sida|side)\\s+(?:n[°º]\\s*)?(\\d+)|стр\\S*\\s+(\\d+)|(\\d+)\\s*(?:ページ|页|頁|페이지)|第\\s*(\\d+)\\s*(?:页|頁)", RegexOption.IGNORE_CASE)
    private val SPAN = Regex("(\\d+)\\s*[-–]\\s*(\\d+)|(\\d+)")
    private val TIME = Regex("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val AUTHOR = Regex("^(.+?)\\s*\\(((?:[^()]|\\([^()]*\\))+)\\)\\s*$")
    /** What a Kindle writes in place of a passage once a book's copying limit is reached. */
    private val LIMIT = Regex("^\\s*<.{10,120}>\\s*$")

    private val months: Map<String, Int> by lazy {
        val m = HashMap<String, Int>()
        for (l in listOf("en", "de", "fr", "es", "it", "pt", "nl", "sv", "pl", "ru", "hi", "tr").map { Locale(it) }) for (style in listOf(java.time.format.TextStyle.FULL, java.time.format.TextStyle.FULL_STANDALONE, java.time.format.TextStyle.SHORT))
            for (x in java.time.Month.entries) m.putIfAbsent(x.getDisplayName(style, l).lowercase().trim('.'), x.value)
        m
    }

    /** Whether [text] is a clippings file. */
    fun looksLike(text: String): Boolean {
        val head = text.take(20_000)
        return SEPARATOR.containsMatchIn(head) && head.lineSequence().take(400).any { it.trimStart('\uFEFF', ' ').startsWith("- ") && it.any(Char::isDigit) }
    }

    /** The day and time on a clipping's second line, in the Kindle's own language. */
    internal fun date(s: String, zone: ZoneId): Long? {
        Regex("(\\d{4})\\s*[年년]\\s*(\\d{1,2})\\s*[月월]\\s*(\\d{1,2})").find(s)?.let { m -> return at(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), s, zone) }
        val year = Regex("\\b((?:19|20)\\d{2})\\b").find(s)?.groupValues?.get(1)?.toInt() ?: return null
        val month = Regex("[\\p{L}\\p{M}]+").findAll(s).firstNotNullOfOrNull { months[it.value.lowercase()]?.takeIf { _ -> it.value.length > 2 } } ?: return null
        val day = Regex("(?<![\\d:])(\\d{1,2})(?![\\d:])").find(TIME.replace(s, " "))?.groupValues?.get(1)?.toInt() ?: return null
        return at(year, month, day, s, zone)
    }

    private fun at(y: Int, m: Int, d: Int, s: String, zone: ZoneId): Long? = runCatching {
        val t = TIME.find(s)?.groupValues
        var h = t?.get(1)?.toInt() ?: 12
        val pm = Regex("\\bp\\.?\\s?m\\b|下午|午後|오후", RegexOption.IGNORE_CASE).containsMatchIn(s)
        val am = Regex("\\ba\\.?\\s?m\\b|上午|午前|오전", RegexOption.IGNORE_CASE).containsMatchIn(s)
        if (pm && h < 12) h += 12 else if (am && h == 12) h = 0
        LocalDateTime.of(y, m, d, h, t?.get(2)?.toInt() ?: 0, t?.get(3)?.toIntOrNull() ?: 0).atZone(zone).toEpochSecond()
    }.getOrNull()

    private fun raw(block: String, zone: ZoneId): Raw? {
        val lines = block.trim('\r', '\n', '\uFEFF', ' ').lines()
        if (lines.size < 2) return null
        val head = lines[0].trim('\uFEFF', '\r', ' ')
        val meta = lines[1].trim()
        if (head.isEmpty() || !meta.startsWith("-")) return null
        val text = lines.drop(2).joinToString("\n").trim()
        val parts = meta.removePrefix("-").split('|').map { it.trim() }
        val what = parts.first()
        // "Your Note", "Votre note", "La note…": bookmark first, then highlight, since some languages say "note" in both.
        val kind = when { BOOKMARK.containsMatchIn(what) -> Kind.BOOKMARK; HIGHLIGHT.containsMatchIn(what) -> Kind.HIGHLIGHT; NOTE.containsMatchIn(what) -> Kind.NOTE; else -> Kind.HIGHLIGHT }
        val dated = parts.last().takeIf { parts.size > 1 }
        val where = if (dated != null) parts.dropLast(1) else parts
        val page = where.firstNotNullOfOrNull { p -> PAGE.find(p)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull() }
        // The place is the numbers left once the page is out of the way ("Location 1230-34": to 1234).
        val span = where.asReversed().firstNotNullOfOrNull { p -> SPAN.findAll(PAGE.replace(p, " ")).lastOrNull() }?.groupValues
        val from = span?.let { it[1].ifEmpty { it[3] }.toIntOrNull() }
        val to = span?.get(2)?.takeIf { it.isNotEmpty() }?.let { e -> val a = span[1]; (if (e.length < a.length) a.dropLast(e.length) + e else e).toIntOrNull() } ?: from
        val m = AUTHOR.find(head)
        return Raw((m?.groupValues?.get(1) ?: head).trim(), m?.groupValues?.get(2)?.trim()?.takeIf { it.isNotEmpty() }, kind, page, from, to, dated?.let { date(it, zone) }, text)
    }

    /** Each book in the file with its highlights, for [HistoryImport.plan]. */
    fun read(text: String, zone: ZoneId = ZoneId.systemDefault()): List<HistoryImport.Entry> {
        val byBook = LinkedHashMap<Pair<String, String?>, ArrayList<Raw>>()
        for (b in text.split(SEPARATOR)) raw(b, zone)?.let { byBook.getOrPut(it.title to it.author) { ArrayList() } += it }
        return byBook.mapNotNull { (k, all) ->
            val marks = ArrayList<Raw>()
            for (h in all) {
                if (h.kind != Kind.HIGHLIGHT || h.text.isBlank() || LIMIT.matches(h.text)) continue
                // Made longer or shorter afterwards: the later one replaces the one it grew from.
                val i = marks.indexOfFirst { o -> touches(o, h) && (h.text.startsWith(o.text) || o.text.startsWith(h.text) || h.text.endsWith(o.text) || o.text.endsWith(h.text)) }
                if (i >= 0) marks[i] = h else marks += h
            }
            val notes = HashMap<Raw, String>(); val alone = ArrayList<Raw>()
            for (n in all) {
                if (n.kind != Kind.NOTE || n.text.isBlank()) continue
                // The Kindle files a note at the end of the passage it's on.
                val on = marks.filter { m -> if (n.from != null && m.from != null) n.from in m.from..(m.to ?: m.from) else n.page != null && n.page == m.page }
                    .minByOrNull { m -> kotlin.math.abs((m.to ?: 0) - (n.from ?: 0)) }
                if (on == null) alone += n else notes[on] = listOfNotNull(notes[on], n.text).distinct().joinToString("\n")
            }
            val quotes = marks.map { ImportedQuote(it.text, notes[it], it.at, it.page) } + alone.map { ImportedQuote(it.text, null, it.at, it.page) }
            if (quotes.isEmpty()) return@mapNotNull null
            HistoryImport.Entry(title = k.first, author = k.second?.split(';')?.joinToString(", ") { a -> Matcher.naturalAuthor(a.trim()) ?: a.trim() },
                updatedAt = all.mapNotNull { it.at }.maxOrNull(), quotes = quotes.sortedBy { it.createdAt ?: 0L })
        }
    }

    private fun touches(a: Raw, b: Raw): Boolean =
        if (a.from != null && b.from != null) a.from <= (b.to ?: b.from) && b.from <= (a.to ?: a.from) else a.page != null && a.page == b.page
}
