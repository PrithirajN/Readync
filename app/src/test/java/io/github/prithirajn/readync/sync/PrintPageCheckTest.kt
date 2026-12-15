package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.source.SeriesGuide
import io.github.prithirajn.readync.trackers.GoodreadsTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrintPageCheckTest {
    @Test fun aCountFarFromTheOthersIsReplaced() {
        // Children of Blood and Bone: 873 from the reader's lookup; 531, 544 and 600 elsewhere.
        assertEquals(544, PrintPageCheck.better(873, listOf(531, 544, 600)))
        assertEquals(544, PrintPageCheck.better(873, listOf(531, 544)))
    }

    @Test fun keptWhenCloseOrNotAgreed() {
        assertNull(PrintPageCheck.better(560, listOf(531, 600)))
        assertNull(PrintPageCheck.better(873, listOf(531)))
        assertNull(PrintPageCheck.better(873, listOf(300, 900)))
    }

    @Test fun aYearAloneIsAPastBooksDay() {
        val today = java.time.LocalDate.of(2026, 12, 15)
        assertEquals(java.time.LocalDate.of(2024, 1, 1), GoodreadsTracker.yearOnly("2024", today))
        assertNull(GoodreadsTracker.yearOnly("2026", today))
        assertNull(GoodreadsTracker.yearOnly("May 2024", today))
    }

    @Test fun hardcoverFillsWhatGoodreadsLeavesOut() {
        val gr = listOf(SeriesGuide.Entry(1.0, "Children of Blood and Bone", null, null), SeriesGuide.Entry(2.0, "Children of Virtue and Vengeance", null, null))
        val hc = listOf(
            SeriesGuide.Entry(1.0, "Children of Blood and Bone", null, 1520000000),
            SeriesGuide.Entry(2.0, "Children of Virtue and Vengeance", null, 1575000000),
            SeriesGuide.Entry(3.0, "Children of Anguish and Anarchy", null, 1722000000),
        )
        val m = SeriesGuide.merged(gr, hc)
        assertEquals(listOf(1.0, 2.0, 3.0), m.map { it.position })
        assertEquals(listOf(1520000000L, 1575000000L, 1722000000L), m.map { it.date })
        assertEquals("3 books so far; the last in 2024, nothing announced yet", SeriesGuide.standing(SeriesGuide.Guide("Legacy of Orïsha", m, "Goodreads", 0), 1797336000).line)
    }
}

class ShortOpenTest {
    @Test fun aMomentsOpenIsNotASitting() {
        val t0 = java.time.LocalDate.of(2026, 12, 14).atTime(21, 0).atZone(java.time.ZoneId.systemDefault()).toEpochSecond()
        val s = listOf(
            io.github.prithirajn.readync.source.CrossPointClient.ReadingSession("d", t0, 55 * 60, 330, 0, 600),
            io.github.prithirajn.readync.source.CrossPointClient.ReadingSession("d", t0 + 7200, 50, 330, 600, 600),
        )
        val t = ReadingLog.bookTime(s, setOf("d"), 544, 0.06, false, null, java.time.LocalDate.of(2026, 12, 15))!!
        assertEquals(1, t.sessions)
        assertEquals(55 * 60 + 50L, t.seconds)
    }
}

class HardcoverPagesTest {
    @Test fun openLibrarysHardcoverCount() {
        val json = """{"entries":[
          {"title":"Children of Blood and Bone","physical_format":"Hardcover","number_of_pages":531,"languages":[{"key":"/languages/eng"}]},
          {"title":"Children of Blood and Bone","physical_format":"Hardcover","number_of_pages":531},
          {"title":"Children of Blood and Bone","physical_format":"Paperback","number_of_pages":600},
          {"title":"Children of Blood and Bone Sneak Peek","physical_format":"Hardcover","number_of_pages":40},
          {"title":"Hijos de sangre y hueso","physical_format":"Hardcover","number_of_pages":640,"languages":[{"key":"/languages/spa"}]},
          {"title":"Children of Blood and Bone","physical_format":"Large print hardcover","number_of_pages":873}
        ]}"""
        assertEquals(531, PrintPages.openLibraryHardcover(json))
        assertNull(PrintPages.openLibraryHardcover("""{"entries":[{"physical_format":"Paperback","number_of_pages":600}]}"""))
    }
}

class GoodreadsHardcoverTest {
    @Test fun firstEnglishHardcoverOnTheEditionsList() {
        val html = """
            <div class="editionData"><div class="dataRow"><a class="bookTitle" href="/book/show/1">Hijos de sangre y hueso</a></div>
              <div class="dataRow">Hardcover, 624 pages</div>
              <div class="moreDetails"><div class="dataRow"><div class="dataTitle">Edition language:</div><div class="dataValue">Spanish</div></div></div></div>
            <div class="editionData"><div class="dataRow"><a class="bookTitle" href="/book/show/2">Children of Blood and Bone Sneak Peek</a></div>
              <div class="dataRow">Hardcover, 40 pages</div></div>
            <div class="editionData"><div class="dataRow"><a class="bookTitle" href="/book/show/34728667">Children of Blood and Bone</a></div>
              <div class="dataRow">Published March 6th 2018 by Henry Holt</div>
              <div class="dataRow">Hardcover, 531 pages</div>
              <div class="moreDetails"><div class="dataRow"><div class="dataTitle">Edition language:</div><div class="dataValue">English</div></div></div></div>"""
        assertEquals(531, io.github.prithirajn.readync.trackers.GoodreadsTracker.parseHardcoverPages(html))
    }
}
