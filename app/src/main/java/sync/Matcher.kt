package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.trackers.RemoteBook
import java.text.Normalizer

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("[^\\p{L}]+")
private val RX_2 = Regex("\\s+")
private val RX_3 = Regex("""\([^()]*,\s*#\s*\d+(?:\.\d+)?\)""")

/**
 * Title/author matching, ported from crosspoint-sync's src/connectors/matching.ts so a book
 * matches here the same way it does on the server.
 */
object Matcher {
    private val spaces = Regex("\\s+")
    private val subtitle = Regex("\\s*[:—-]\\s.*$")
    private val seriesSuffix = Regex("\\s*\\((?:[^)]*\\b(?:book|vol|volume|part|no)\\b[^)]*)\\)\\s*$", RegexOption.IGNORE_CASE)

    /**
     * Fold diacritics, lowercase, drop punctuation, collapse whitespace. Done by hand, a character
     * at a time, not with regular expressions: it runs thousands of times a minute (the News
     * clustering compares every pair of headlines), and Android's regex engine crashed the whole
     * app in native code under that load (a null pointer in ICU's matcher, 12 Nov). Same result as
     * the old `\p{M}` / `[^\p{L}\p{N}\s]` / `\s+` version.
     */
    fun normalizeText(s: String): String {
        val d = Normalizer.normalize(s, Normalizer.Form.NFKD)
        val out = StringBuilder(d.length)
        var gap = false
        var i = 0
        while (i < d.length) {
            val cp = d.codePointAt(i)
            i += Character.charCount(cp)
            if (isMark(cp)) continue
            if (!isWordChar(cp)) { gap = true; continue }
            if (gap && out.isNotEmpty()) out.append(' ')
            gap = false
            if (cp < 128) out.append(Character.toLowerCase(cp.toChar()))
            else {
                // Lowercasing can itself add a mark (İ → i + dot); the old version turned that into a space.
                val low = String(Character.toChars(cp)).lowercase()
                var j = 0
                while (j < low.length) {
                    val c2 = low.codePointAt(j); j += Character.charCount(c2)
                    if (isWordChar(c2) && !isMark(c2)) { if (gap && out.isNotEmpty()) out.append(' '); gap = false; out.appendCodePoint(c2) } else gap = true
                }
            }
        }
        return out.toString()
    }

    private fun isMark(cp: Int): Boolean = when (Character.getType(cp)) {
        Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt() -> true
        else -> false
    }

    private fun isWordChar(cp: Int): Boolean = Character.isLetter(cp) || when (Character.getType(cp)) {
        Character.DECIMAL_DIGIT_NUMBER.toInt(), Character.LETTER_NUMBER.toInt(), Character.OTHER_NUMBER.toInt() -> true
        else -> false
    }

    private val volumeLabel = Regex("(?i)\\b(?:volume|vol\\.?|v\\.|book|tome|part|no\\.)\\s*(?=\\d)")

    /**
     * The base title with its volume word made one: "Witch Hat Atelier, Volume 1" and "Witch Hat
     * Atelier, Vol. 1" (one library listing the same book twice) both "witch hat atelier vol 1".
     */
    fun bookKey(title: String): String = baseTitle(volumeLabel.replace(title, "vol "))

    /** The first separator in a title: a colon, or a spaced hyphen, en or em dash. */
    private val separator = Regex("""\s*:\s|\s+[-–—]\s+|\s*—\s""")

    /** A part before the separator that only gives a place in a series ("241", "Book One", "Vol. 3"); four digits stay a title ("1984"). */
    private val seriesPosition = Regex("""^(?:(?:book|vol|volume|part|no|band|folge|tome)\s*)?\d{1,3}$|^(?:book|vol|volume|part)\s+(?:one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)$""")

    /**
     * The ways to read a title: whole, and either side of its first separator. "Foundryside: A Novel"
     * is a title and a subtitle, but "241 - Die drei Fragezeichen" and "Game Changers 6: The Long
     * Game" have the real title after it; both sides are kept and scored (crosspoint-sync e6ffe0a).
     */
    internal data class TitleParts(val full: String, val before: String, val after: String)

    internal fun titleParts(title: String): TitleParts {
        val full = seriesSuffix.replace(title, "").trim()
        val m = separator.find(full) ?: return TitleParts(full, full, "")
        return TitleParts(full, seriesSuffix.replace(full.substring(0, m.range.first), "").trim(), seriesSuffix.replace(full.substring(m.range.last + 1), "").trim())
    }

    /** The part that names the book: after a bare series position, else before the separator. */
    private fun mainTitle(p: TitleParts): String =
        if (p.after.isNotEmpty() && seriesPosition.matches(normalizeText(p.before))) p.after else p.before

    /**
     * The title without a subtitle or "(Series, Book 2)": "Foundryside: A Novel" is "Foundryside";
     * a bare series position isn't a title, so "241 - Die drei Fragezeichen" is "Die drei Fragezeichen".
     */
    fun coreTitle(title: String): String = mainTitle(titleParts(title))

    /**
     * How alike two titles are, the best of their readings: the main titles, one's part after the
     * separator against the other's main title, and the whole titles when one has no separator.
     * Subtitles are never compared with each other (two books sharing only ": A Novel" aren't alike).
     */
    internal fun titleSimilarity(a: String, b: String): Double {
        val pa = titleParts(a); val pb = titleParts(b)
        val ma = mainTitle(pa); val mb = mainTitle(pb)
        val subA = if (ma == pa.before) pa.after else ""
        val subB = if (mb == pb.before) pb.after else ""
        val pairs = arrayListOf(ma to mb, subA to mb, ma to subB)
        if (pa.after.isEmpty() || pb.after.isEmpty()) pairs += pa.full to pb.full
        var best = 0.0
        for ((x, y) in pairs) {
            val nx = normalizeText(x); val ny = normalizeText(y)
            if (nx.isNotEmpty() && ny.isNotEmpty()) best = maxOf(best, overlap(nx, ny))
        }
        return best
    }

    private val bracketed = Regex("\\s*[\\[(][^\\])]*[\\])]")

    /** The title as written, without [tags] or (asides): "The Doomsday Reaver [LitRPG, …]" -> "The Doomsday Reaver". */
    fun plainTitle(title: String): String = bracketed.replace(title, " ").replace(spaces, " ").trim().ifEmpty { title.trim() }

    /** The title without any [tags] or (asides) and without a subtitle: "The Doomsday Reaver". */
    fun baseTitle(title: String): String = normalizeText(subtitle.replace(bracketed.replace(title, " "), ""))

    private val volumeWords = Regex(
        "(?i)(?:\\bvol(?:ume)?\\.?|\\bv\\.|\\bbook|\\btome|\\bpart|\\bissue|\\bno\\.|#)\\s*(\\d{1,4}(?:\\.\\d)?)\\b",
    )

    /**
     * The volume or book number in a title: "One Piece, Vol. 3" -> "3", "Attack on Titan: Volume
     * 12" -> "12", "Dungeon Crawler Carl Book 4" -> "4", "Saga #54" -> "54". Null when there's none.
     */
    fun volume(title: String): String? =
        volumeWords.findAll(title).lastOrNull()?.groupValues?.get(1)?.trimStart('0')?.ifEmpty { "0" }

    /** The share of a title's letters in the Latin alphabet (1 for "The Way of Kings", 0 for "王たちの道"). */
    fun latinShare(title: String): Double {
        val letters = title.filter { it.isLetter() }
        if (letters.isEmpty()) return 1.0
        return letters.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }.toDouble() / letters.length
    }

    private val englishWords = setOf("the", "of", "and", "a", "an", "in", "to", "with", "for", "from", "on", "my", "your", "book", "volume", "part")
    private val otherWords = setOf(
        "el", "la", "los", "las", "del", "y", "una", "uno", "der", "das", "und", "ein", "eine", "des", "dem", "les",
        "du", "et", "une", "il", "gli", "della", "di", "os", "da", "um", "het", "een", "och",
        "tomo", "band", "libro", "livre", "deel", "parte",
    )

    /** Words that point to a language: (English ones, other European ones). */
    private fun languageWords(title: String): Pair<Int, Int> {
        val words = title.lowercase().split(RX_1).filter { it.isNotEmpty() }
        return words.count { it in englishWords } to words.count { it in otherWords && it !in englishWords }
    }

    /**
     * Whether [title] reads as another language than [reference] (a book of the same series you
     * read): another alphabet ("王たちの道" after "The Way of Kings"), or Spanish, German, French,
     * Italian or Portuguese words where yours has English ones ("El nombre del viento"). Only said
     * when it's clear; an unclear title is kept.
     */
    fun otherLanguage(title: String, reference: String?): Boolean {
        val ref = reference?.takeIf { it.isNotBlank() } ?: return false
        if (latinShare(ref) >= 0.8 && latinShare(title) < 0.5) return true
        if (latinShare(ref) < 0.5) return false
        val (refEn, refOther) = languageWords(ref)
        val (en, other) = languageWords(title)
        return refOther == 0 && en == 0 && other >= 1 && (refEn >= 1 || other >= 2)
    }

    /** Two titles with different volume numbers are different books, however alike the rest is. */
    fun differentVolumes(a: String, b: String): Boolean {
        val va = volume(a) ?: return false
        val vb = volume(b) ?: return false
        return va != vb
    }

    /**
     * Whether two listings are the same book, however differently titled: a web novel as
     * "Title [LitRPG, tagline]" on one side and "Title: tagline" on the other. Same base title,
     * and the same author when both have one.
     */
    fun sameBook(titleA: String, authorA: String?, titleB: String, authorB: String?): Boolean {
        val a = bookKey(titleA)
        val b = bookKey(titleB)
        if (a.isEmpty() || b.isEmpty() || a != b) return false
        // Volume 3 of a manga isn't volume 1, though their titles match once trimmed.
        if (differentVolumes(titleA, titleB)) return false
        val wa = authorA?.let { normalizeAuthor(it) }.orEmpty()
        val wb = authorB?.let { normalizeAuthor(it) }.orEmpty()
        return wa.isEmpty() || wb.isEmpty() || overlap(wa, wb) >= 0.5
    }

    /**
     * "Bahadur, Bhoot" (how Kindle and library catalogs list authors) as "Bhoot Bahadur", the way
     * trackers' searches expect it. Anything else (several authors, "Jr.") is left as it is.
     */
    fun naturalAuthor(author: String?): String? {
        val t = author?.trim()?.trimEnd(':', ';', ',')?.trim() ?: return null
        val parts = t.split(',')
        if (parts.size != 2) return t.ifEmpty { null }
        val last = parts[0].trim()
        val first = parts[1].trim()
        fun words(x: String) = x.split(RX_2).filter { it.isNotEmpty() }.size
        if (last.isEmpty() || first.isEmpty() || words(last) > 3 || words(first) > 3) return t
        if (first.trimEnd('.').lowercase() in setOf("jr", "sr", "ii", "iii", "iv", "phd", "md")) return t
        return "$first $last"
    }

    /** "Last, First" -> "first last"; otherwise just normalized. */
    fun normalizeAuthor(author: String): String {
        val t = author.trim()
        val comma = t.indexOf(',')
        if (comma > 0 && comma == t.lastIndexOf(',')) {
            return normalizeText(t.substring(comma + 1).trim() + " " + t.substring(0, comma).trim())
        }
        return normalizeText(t)
    }

    /** Jaccard overlap of the two strings' word sets. */
    internal fun overlap(a: String, b: String): Double {
        val sa = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val sb = b.split(' ').filter { it.isNotEmpty() }.toSet()
        if (sa.isEmpty() || sb.isEmpty()) return 0.0
        val inter = sa.count { it in sb }
        return inter.toDouble() / (sa.size + sb.size - inter)
    }

    private val volumeWord = Regex("""(?i)\b(?:vol(?:ume)?\.?\s*\d|tpb|trade paperback|omnibus|compendium|deluxe|collection|book\s+\d)""")
    private val issueMark = Regex("""(?i)(?:#\s*\d|\bissue\s+\d|\(single\s+issues?\))""")

    /** A collected volume's title ("Saga, Vol. 9", "… Volume 2", "… TPB"). */
    fun isVolumeTitle(title: String): Boolean = volumeWord.containsMatchIn(title)

    /**
     * A single comic issue's listing ("Saga #54", "Saga Issue 54", a "(Single Issues)" series),
     * or one too short to be a volume: some trackers list single issues next to the volumes.
     */
    fun isSingleIssue(title: String, pages: Int? = null): Boolean {
        // "(Dungeon Crawler Carl, #4)" is a novel's place in its series, not an issue.
        val t = title.replace(RX_3, "")
        return (issueMark.containsMatchIn(t) && !volumeWord.containsMatchIn(t)) || (pages != null && pages in 1..60)
    }

    private val mangaVolume = Regex("""(?i),\s*vol\.\s*\d+(?:\.\d+)?\s*$""")

    fun score(wantTitle: String, wantAuthor: String?, cand: RemoteBook): Double {
        // A manga or comic volume ("Saga, Vol. 9") is never matched to a single issue, however alike the titles.
        if (mangaVolume.containsMatchIn(wantTitle) && isSingleIssue(cand.title, cand.pages)) return 0.0
        var titleScore = titleSimilarity(wantTitle, cand.title)
        // Volumes: a different number is a different book (scored low); the same number, where
        // the rest of the title is close, is the one.
        if (differentVolumes(wantTitle, cand.title)) titleScore *= 0.3
        else if (volume(wantTitle) != null && volume(wantTitle) == volume(cand.title)) titleScore = minOf(1.0, titleScore + 0.15)
        val wa = wantAuthor?.let { normalizeAuthor(it) } ?: ""
        val ca = cand.author?.let { normalizeAuthor(it) } ?: ""
        if (wa.isEmpty() || ca.isEmpty()) return titleScore * 0.85
        return titleScore * 0.7 + overlap(wa, ca) * 0.3
    }

    data class Decision(val best: RemoteBook?, val score: Double, val accepted: Boolean)

    /**
     * Auto-accept only a clear winner: score >= [threshold] and ahead of the runner-up by
     * [margin], unless the runner-up is the same book (another edition).
     */
    fun decide(
        wantTitle: String,
        wantAuthor: String?,
        candidates: List<RemoteBook>,
        threshold: Double = 0.6,
        margin: Double = 0.15,
    ): Decision {
        if (candidates.isEmpty()) return Decision(null, 0.0, false)
        // Ties (editions with the same title and author) go to the more-rated one, as on the
        // server; after that the tracker's own ranking, since the sort is stable.
        val scored = candidates.map { it to score(wantTitle, wantAuthor, it) }
            .sortedWith(compareByDescending<Pair<RemoteBook, Double>> { it.second }.thenByDescending { it.first.popularity ?: 0 })
        val (best, bestScore) = scored[0]
        if (bestScore < threshold) return Decision(best, bestScore, false)
        val runner = scored.getOrNull(1) ?: return Decision(best, bestScore, true)
        val sameBook = normalizeText(coreTitle(best.title)) == normalizeText(coreTitle(runner.first.title)) &&
            normalizeAuthor(best.author ?: "") == normalizeAuthor(runner.first.author ?: "") &&
            !differentVolumes(best.title, runner.first.title)
        if (sameBook) return Decision(best, bestScore, true)
        return Decision(best, bestScore, bestScore - runner.second >= margin)
    }
}
