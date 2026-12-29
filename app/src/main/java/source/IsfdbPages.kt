package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.IsfdbAward
import io.github.prithirajn.readync.util.Html
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * Reads ISFDB's answers (15 Dec): the publication its web API gives for an ISBN (XML), the
 * publication's page (to find the book's title record) and the title's page (series, number,
 * awards). Written from ISFDB's documentation and the pages' usual layout, not from a live copy,
 * so every part looks for more than one way of writing the same thing and gives up quietly
 * rather than guess: a page laid out some other way gives no series or awards, never wrong ones.
 */
object IsfdbPages {

    /** One publication from getpub.cgi: its record number (for pl.cgi), title and authors. */
    data class Pub(val record: String, val title: String?, val authors: List<String>)

    /** What a title page says: its series and number there, and the awards it was up for. */
    data class TitlePage(val series: String?, val seriesNumber: String?, val awards: List<IsfdbAward>)

    private val PUBLICATION = Regex("(?is)<Publication>(.*?)</Publication>")
    private val RECORD = Regex("(?is)<Record>\\s*(\\d+)\\s*</Record>")
    private val TITLE = Regex("(?is)<Title>(.*?)</Title>")
    private val AUTHOR = Regex("(?is)<Author>(.*?)</Author>")
    private val CDATA = Regex("(?s)<!\\[CDATA\\[(.*?)]]>")

    private fun xmlText(s: String): String = Html.decode(CDATA.replace(s) { it.groupValues[1] }).replace(Regex("\\s+"), " ").trim()

    /** The publications getpub.cgi lists for an ISBN, in its order (none when it has no record). */
    fun pubs(xml: String): List<Pub> = PUBLICATION.findAll(xml).mapNotNull { m ->
        val p = m.groupValues[1]
        val record = RECORD.find(p)?.groupValues?.get(1) ?: return@mapNotNull null
        Pub(record, TITLE.find(p)?.groupValues?.get(1)?.let(::xmlText)?.takeIf { it.isNotBlank() },
            AUTHOR.findAll(p).map { xmlText(it.groupValues[1]) }.filter { it.isNotBlank() }.toList())
    }.toList()

    private val TITLE_LINK = Regex("(?is)<a\\b[^>]*href=[\"']?[^\"'>]*title\\.cgi\\?(\\d+)[^>]*>(.*?)</a>")

    /** Letters and digits only, lower case: "The Expanse: Book 1" and "the expanse book 1" are the same. */
    internal fun norm(s: String?): String = s.orEmpty().lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /**
     * The book's own title record on a publication page: the title link whose name is the
     * publication's, else one whose name holds it (or the other way), else the first title link.
     */
    fun titleId(pubHtml: String, title: String?): String? {
        val all = TITLE_LINK.findAll(pubHtml).map { Link(it.groupValues[1], norm(Html.text(it.groupValues[2])), item(pubHtml, it.range)) }.toList()
        if (all.isEmpty()) return null
        // The cover is often named after the book ("Cover: The Way of Kings • Michael Whelan"),
        // and so are maps and interior art; the book's own record is the text in the contents.
        val text = all.filter { !it.cover && !it.art }
        val t = norm(title)
        if (t.isNotEmpty()) {
            text.firstOrNull { it.name == t }?.let { return it.id }
            text.firstOrNull { it.name.isNotEmpty() && (it.name.contains(t) || t.contains(it.name)) }?.let { return it.id }
        }
        return (all.firstOrNull { !it.cover } ?: all.first()).id
    }

    private class Link(val id: String, val name: String, item: String) {
        val cover = COVER_ITEM.containsMatchIn(item)
        val art = ART_ITEM.containsMatchIn(item)
    }

    private val COVER_ITEM = Regex("(?i)<b>\\s*Cover\\s*:")
    private val ART_ITEM = Regex("(?i)\\b(cover|interior)\\s+art(work)?\\b")

    /** The list item a link sits in: from the "<li" before it to the next one. */
    private fun item(html: String, at: IntRange): String {
        val start = html.lastIndexOf("<li", at.first, ignoreCase = true).coerceAtLeast(0)
        val end = html.indexOf("<li", at.last, ignoreCase = true).let { if (it < 0) minOf(html.length, at.last + 2_000) else it }
        return html.substring(start, end)
    }

    private val SERIES_IN_BRACKETS = Regex("\\[\\s*([^\\[\\]•]+?)\\s*•\\s*([0-9]+(?:\\.[0-9]+)?)\\s*]")

    /**
     * The series a publication page's contents give the title, "[The Expanse • 1]" after its name:
     * a second way to the series when the title page doesn't say it in the usual words.
     */
    fun seriesOnPub(pubHtml: String, titleId: String): Pair<String, String>? {
        val at = Regex("title\\.cgi\\?$titleId\\b").find(pubHtml)?.range?.first ?: return null
        val end = Regex("(?i)</li>|<li\\b|<br\\s*/?>").find(pubHtml, at)?.range?.first ?: minOf(pubHtml.length, at + 2_000)
        val line = Html.text(pubHtml.substring(at, end).let { s -> s.substring(s.indexOf('>').coerceAtLeast(0)) })
        val m = SERIES_IN_BRACKETS.find(line) ?: return null
        return m.groupValues[1].trim() to m.groupValues[2]
    }

    private val BREAKS = Regex("(?i)<(br|li|/li|tr|/tr|p|/p|div|/div|h[1-6]|/h[1-6]|ul|/ul|table|/table)\\b[^>]*>")

    /** A page as lines of visible text, one for each list item, row or heading. */
    internal fun lines(html: String): List<String> = BREAKS.replace(html.replace(Regex("(?is)<(script|style)\\b.*?</\\1>"), " "), "\n")
        .split('\n').map { Html.text(it) }.filter { it.isNotBlank() }

    private val SERIES = Regex("(?i)^series\\s*:\\s*(.+)$")
    private val SERIES_NUMBER = Regex("(?i)^series\\s*(?:number|#|no\\.?)\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)\\b")

    /** Series, its number and the awards on a title page. */
    fun titlePage(html: String): TitlePage {
        val ls = lines(html)
        // "Series: The Expanse" (not "Pub. Series:", which is the publisher's own line of books).
        val series = ls.firstNotNullOfOrNull { SERIES.find(it)?.groupValues?.get(1) }
            ?.substringBefore(" • ")?.trim()?.trimEnd('.', ',')?.takeIf { it.isNotBlank() && it.length <= 150 }
        val number = ls.firstNotNullOfOrNull { SERIES_NUMBER.find(it)?.groupValues?.get(1) }?.takeIf { series != null }
        return TitlePage(series, number, awards(html))
    }

    private val AWARDS_HEADING = Regex("(?i)>\\s*Awards\\s*:?\\s*</(h[1-6]|b|strong|span|div|th|td|caption|p)>")
    private val SECTION_END = Regex("(?i)<h[1-6]\\b|class=[\"']?ContentBox")
    private val ROW = Regex("(?i)<tr\\b|<li\\b")
    private val CELL = Regex("(?i)<t[dh]\\b[^>]*>")
    private val LINK = Regex("(?is)<a\\b([^>]*)>(.*?)</a>")
    private val YEAR = Regex("^(1[89]\\d\\d|20\\d\\d)$")
    private val YEAR_ANYWHERE = Regex("\\b(1[89]\\d\\d|20\\d\\d)\\b")

    /** The awards a title page lists under its "Awards" heading (none when there's no such heading). */
    fun awards(html: String): List<IsfdbAward> {
        val head = AWARDS_HEADING.find(html) ?: return emptyList()
        val from = head.range.last + 1
        val to = SECTION_END.find(html, from)?.range?.first ?: minOf(html.length, from + 40_000)
        val section = TOOLTIP.replace(html.substring(from, to), " ")
        if (AWARD_YEAR_LINK.containsMatchIn(section)) return isfdbTable(section)
        val starts = ROW.findAll(section).map { it.range.first }.toList()
        if (starts.isEmpty()) return emptyList()
        return starts.mapIndexedNotNull { i, s -> row(section.substring(s, starts.getOrNull(i + 1) ?: section.length)) }.distinct()
    }

    /** The hover notes on a page ("Translated by …", a table of voting passes): never part of a row. */
    private val TOOLTIP = Regex("(?is)<sup\\b[^>]*>.*?</sup>|<span\\s+class=[\"']?tooltiptext[^>]*>.*?</span>")
    private val AWARD_YEAR_LINK = Regex("(?is)<a\\b[^>]*ay\\.cgi[^>]*>\\s*(1[89]\\d\\d|20\\d\\d)\\s+(.*?)</a>")
    private val PLACE_LINK = Regex("(?is)<a\\b[^>]*award_details\\.cgi[^>]*>(.*?)</a>")
    private val CATEGORY_LINK = Regex("(?is)<a\\b[^>]*award_category[^>]*>(.*?)</a>")

    /**
     * ISFDB's own awards table, one row an award: the place ("Win", "Nomination", "3"),
     * the year and award ("2011 Hugo") and the category ("Best Novel").
     */
    private fun isfdbTable(section: String): List<IsfdbAward> =
        section.split(Regex("(?i)<tr\\b")).mapNotNull { row ->
            val ay = AWARD_YEAR_LINK.find(row) ?: return@mapNotNull null
            val award = Html.text(ay.groupValues[2]).trim().takeIf { it.isNotBlank() && it.length <= 120 } ?: return@mapNotNull null
            val place = PLACE_LINK.find(row)?.groupValues?.get(1)?.let { Html.text(it).trim() }
            val category = CATEGORY_LINK.find(row)?.groupValues?.get(1)?.let { Html.text(it).trim() }?.takeIf { it.isNotBlank() && it.length <= 120 }
            IsfdbAward(ay.groupValues[1].toInt(), award, category, place?.let { result(it) })
        }.distinct()

    /** One award from a row: by its links where they say what they are, else by what each cell looks like. */
    private fun row(chunk: String): IsfdbAward? {
        val links = LINK.findAll(chunk).map { it.groupValues[1] to Html.text(it.groupValues[2]) }.filter { it.second.isNotBlank() }.toList()
        val cells = if (CELL.containsMatchIn(chunk)) {
            CELL.split(chunk).drop(1).map { Html.text(it) }
        } else {
            // A list item: each link is a cell, and so is each bit of plain text between them ("(Nominee)").
            LINK.split(chunk).map { Html.text(it) }.flatMap { it.split(Regex("[()\\[\\]]")) }.let { plain ->
                links.map { it.second } + plain
            }
        }.map { it.trim().trim(':', '-', '–', '—', '·', '•', ',').trim() }.filter { it.isNotBlank() }
        if (cells.isEmpty()) return null
        if (cells.any { it.equals("award", true) || it.equals("category", true) }) return null // a heading row

        val year = cells.firstNotNullOfOrNull { YEAR.find(it)?.groupValues?.get(1)?.toInt() }
            ?: YEAR_ANYWHERE.find(cells.joinToString(" "))?.groupValues?.get(1)?.toInt()
        val result = cells.firstNotNullOfOrNull { result(it) }
        val byHref = { pattern: Regex -> links.firstOrNull { pattern.containsMatchIn(it.first) }?.second?.takeIf { YEAR.find(it) == null && result(it) == null } }
        var award = byHref(Regex("(?i)award_?type|ae\\.cgi|awardtype"))
        var category = byHref(Regex("(?i)award_?category|award_cat"))
        val rest = cells.filter { c -> YEAR.find(c) == null && result(c) == null && c != award && c != category }
            .filter { c -> c.any { it.isLetter() } }
        if (award == null) award = rest.firstOrNull()
        if (category == null) category = rest.firstOrNull { it != award }
        award ?: return null
        if (award.length > 120) return null
        return IsfdbAward(year, award, category?.takeIf { it.length <= 120 }, result)
    }

    private val PLACE = Regex("^(\\d{1,2})(?:st|nd|rd|th)?(?:\\s*place)?$", RegexOption.IGNORE_CASE)

    /** A cell that says how it did, in plain words; null when the cell is something else. */
    internal fun result(cell: String): String? {
        val c = cell.trim().lowercase()
        return when {
            c in setOf("win", "winner", "won", "1st", "1st place", "first place") -> IsfdbAward.WON
            c.contains("below cutoff") || c.contains("preliminary") -> "Longlisted"
            PLACE.matches(c) -> PLACE.find(c)!!.groupValues[1].toInt().let { n ->
                when {
                    n <= 1 -> IsfdbAward.WON
                    n >= 20 -> "Nominee"
                    else -> "${ordinal(n)} place"
                }
            }
            c.contains("nominat") || c.contains("nominee") || c.contains("shortlist") || c.contains("short list") || c.contains("finalist") -> "Nominee"
            c == "hm" || Regex("honou?rable mention").containsMatchIn(c) -> "Honourable mention"
            c.contains("longlist") || c.contains("long list") -> "Longlisted"
            c.contains("runner") -> "Runner-up"
            c.contains("withdrawn") || c.contains("declined") || c == "no award" -> cell.trim().replaceFirstChar { it.uppercase() }
            else -> null
        }
    }

    private fun ordinal(n: Int): String = n.toString() + when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }

    /** "978-0-316-12908-4" → "9780316129084"; null when it isn't an ISBN-10 or ISBN-13. */
    internal fun cleanIsbn(isbn: String): String? = isbn.uppercase().filter { it.isDigit() || it == 'X' }.takeIf { it.length == 10 || it.length == 13 }

    /** The ISBN-10 of a 978 ISBN-13 (ISFDB keeps older books under their ISBN-10). */
    internal fun isbn10(isbn13: String): String? {
        if (isbn13.length != 13 || !isbn13.startsWith("978") || !isbn13.all { it.isDigit() }) return null
        val core = isbn13.substring(3, 12)
        val sum = core.mapIndexed { i, ch -> (10 - i) * (ch - '0') }.sum()
        val check = (11 - sum % 11) % 11
        return core + if (check == 10) "X" else check.toString()
    }

    /** ISFDB's pages have been Latin-1 for years; read as UTF-8 when they are that instead. */
    fun decode(bytes: ByteArray): String = runCatching {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrElse { String(bytes, Charsets.ISO_8859_1) }
}
