package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages in other scripts: which language, its digits as numbers, and Chinese and Japanese without spaces. */
class PageLangTest {
    private fun book(title: String) = Book("b", title, "A", 0.0, io.github.prithirajn.readync.data.ReadStatus.READING, 0)

    @Test fun theTitleSaysWhichScriptUntilYouDo() {
        assertEquals("hin", PageLang.guess("गोदान")?.code)
        assertEquals("ben", PageLang.guess("পথের পাঁচালী")?.code)
        assertEquals("tam", PageLang.guess("பொன்னியின் செல்வன்")?.code)
        assertEquals("jpn", PageLang.guess("吾輩は猫である")?.code)
        assertEquals("chi_sim", PageLang.guess("红楼梦")?.code)
        assertNull(PageLang.guess("Les Misérables")); assertNull(PageLang.guess("1984")); assertNull(PageLang.guess(null))
        val b = book("Godan"); var s = Snapshot(books = mapOf("b" to b))
        assertNull(PageLang.of(s, b))
        s = PageLang.set(s, "b", "mar"); assertEquals("Marathi", PageLang.of(s, b)?.name)
        s = PageLang.set(s, "b", PageLang.LATIN); assertNull(PageLang.of(s, book("गोदान")))
    }

    @Test fun ownDigitsAreAPageNumber() {
        assertEquals("34", PageLang.digits("३४")); assertEquals("187", PageLang.digits("১৮৭")); assertEquals("p. ۲۵", "p. ۲۵"); assertEquals("25", PageLang.digits("۲۵"))
        val page = listOf(
            PageReader.Line("यह पृष्ठ का पाठ है और इसमें कई शब्द हैं", 0.2f, 0.24f),
            PageReader.Line("सन १९४८ में", 0.5f, 0.54f),
            PageReader.Line("३४", 0.95f, 0.97f),
        )
        assertEquals(34, PageReader.guess(page, 192, 30)?.page)
    }

    @Test fun noSpacesInChineseAndJapanese() {
        assertEquals("吾輩は猫である。名前はまだ無い。", PageLang.unspaced("吾輩 は 猫 である 。 名前 は まだ 無い 。"))
        assertEquals("그는 책을 읽었다", PageLang.unspaced("그는 책을 읽었다"))
        assertEquals("It was a bright", PageLang.unspaced("It was a bright"))
    }

    @Test fun everyLanguageHasItsFile() {
        assertEquals(PageLang.all.size, PageLang.all.map { it.code }.toSet().size)
        assertTrue(PageLang.all.all { it.sha256.length == 64 && it.bytes > 100_000 })
    }
}
