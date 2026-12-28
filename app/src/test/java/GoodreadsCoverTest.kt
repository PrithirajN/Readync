import io.github.prithirajn.readync.source.GoodreadsCover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoodreadsCoverTest {
    private fun hit(t: String, a: String, img: String, n: Int) = """{"bookTitleBare":"$t","title":"$t","author":{"name":"$a"},"imageUrl":"https://i/$img","ratingsCount":$n}"""

    @Test fun titlesAsGoodreadsHasThem() {
        assertEquals("Mistborn The Final Empire", GoodreadsCover.clean("Mistborn #01 The Final Empire"))
        assertEquals("The Tea Shop Witch", GoodreadsCover.clean("The Tea Shop Witch - FREE Audiobook"))
        assertEquals("The Krishna Key", GoodreadsCover.clean("The Krishna Key"))
        assertEquals("Audiobook", GoodreadsCover.clean("Audiobook"))
    }

    @Test fun theSameBookOnly() {
        val m = "[" + hit("Mistborn: The Well of Ascension", "Brandon Sanderson", "2._SX50_.jpg", 9_000_000) + "," +
            hit("Mistborn: The Final Empire", "Brandon Sanderson", "1._SY75_.jpg", 1119411) + "," +
            hit("Brandon Sanderson Mistborn 3 Books Collection Pack Set", "Brandon Sanderson", "3.jpg", 64089) + "]"
        assertEquals("https://i/1.jpg", GoodreadsCover.pick(m, "Mistborn #01 The Final Empire", "Brandon Sanderson"))
        assertEquals("https://i/1.jpg", GoodreadsCover.pick(m, "Mistborn: The Final Empire", "Brandon Sanderson"))
        assertNull(GoodreadsCover.pick(m, "Mistborn: The Hero of Ages", "Brandon Sanderson"))
        // Another author's book of that name, and Goodreads' empty picture.
        assertNull(GoodreadsCover.pick("[" + hit("Origin", "Jennifer L. Armentrout", "4.jpg", 10) + "]", "Origin", "Dan Brown"))
        assertNull(GoodreadsCover.pick("[" + hit("The Krishna Key", "Ashwin Sanghi", "nophoto/book/1.png", 10) + "]", "The Krishna Key", "Ashwin Sanghi"))
    }

    @Test fun aSubtitleOnOneSide() {
        assertEquals("https://i/5.jpg", GoodreadsCover.pick("[" + hit("The Akasha Awakening: A Vedic Tech-Thriller", "Ayan Cross", "5._SX50_.jpg", 0) + "]", "The Akasha Awakening", "Ayan Cross"))
        assertEquals("https://i/6.jpg", GoodreadsCover.pick("[" + hit("Sons of Darkness (The Raag of Rta, #1)", "Gourav Mohanty", "6._SY75_.jpg", 1669) + "]", "Sons of Darkness", "Gourav Mohanty"))
    }

    /** Asks the real site; only with LIVE=1. */
    @Test fun live() {
        org.junit.Assume.assumeTrue(System.getenv("LIVE") == "1")
        for ((t, a) in listOf("The Krishna Key" to "Ashwin Sanghi", "Mistborn #01 The Final Empire" to "Brandon Sanderson", "The Tea Shop Witch - FREE Audiobook" to "Thora Bluestone",
            "Sons of Darkness" to "Gourav Mohanty", "The Akasha Awakening" to "Ayan Cross", "A Quest of Heroes" to "Morgan Rice", "Origin" to "Dan Brown", "Shadow World (StarBridge #3)" to "A.C. Crispin", "Eternity Reborn 1" to "Luis Miguel Mejia"))
            println("LIVE $t -> ${GoodreadsCover.find(t, a)}")
    }
}
