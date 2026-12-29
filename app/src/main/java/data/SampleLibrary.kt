package io.github.prithirajn.readync.data

import io.github.prithirajn.readync.source.Clipping
import java.time.LocalDate
import java.time.ZoneId

/**
 * A sample library to look around in before connecting anything (4 Dec), and for pictures of the
 * app without anyone's own books: classics out of copyright, read over the last months, with
 * reading days, highlights from their own pages, ratings, a series, a book set aside and a few
 * waiting. Made fresh each time, dated from today. Shown by [Store.startDemo], never saved.
 */
object SampleLibrary {
    private class B(
        val id: Int, val title: String, val author: String, val pages: Int, val year: Int, val genres: List<String>,
        val crowd: Double, val status: ReadStatus, val doneDaysAgo: Int = 0, val percent: Double = 0.0, val rating: Double? = null,
        val series: Pair<String, String>? = null, val moods: List<String> = emptyList(), val review: String? = null,
        val quotes: List<String> = emptyList(),
    )

    private val books = listOf(
        B(145, "Middlemarch", "George Eliot", 880, 1871, listOf("Classics", "Literary fiction"), 4.0, ReadStatus.READING, percent = 0.34,
            moods = listOf("reflective", "emotional"), quotes = listOf("What do we live for, if it is not to make life less difficult to each other?")),
        B(1184, "The Count of Monte Cristo", "Alexandre Dumas", 1276, 1844, listOf("Classics", "Adventure"), 4.3, ReadStatus.READING, percent = 0.61,
            moods = listOf("adventurous", "tense"), quotes = listOf("All human wisdom is contained in these two words, — ‘Wait and Hope.’")),
        B(2852, "The Hound of the Baskervilles", "Arthur Conan Doyle", 256, 1902, listOf("Mystery", "Classics"), 4.1, ReadStatus.READING, percent = 0.12,
            series = "Sherlock Holmes" to "5", moods = listOf("mysterious", "dark"), quotes = listOf("The world is full of obvious things which nobody by any chance ever observes.")),
        B(1342, "Pride and Prejudice", "Jane Austen", 432, 1813, listOf("Classics", "Romance"), 4.3, ReadStatus.FINISHED, doneDaysAgo = 6, rating = 4.5,
            moods = listOf("funny", "lighthearted"), review = "Sharper and funnier than I remembered. Elizabeth is still the best company in fiction.",
            quotes = listOf("It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife.", "I declare after all there is no enjoyment like reading!")),
        B(108, "The Return of Sherlock Holmes", "Arthur Conan Doyle", 400, 1905, listOf("Mystery", "Classics"), 4.3, ReadStatus.FINISHED, doneDaysAgo = 15, rating = 4.0,
            series = "Sherlock Holmes" to "6", moods = listOf("mysterious")),
        B(1260, "Jane Eyre", "Charlotte Brontë", 532, 1847, listOf("Classics", "Gothic"), 4.2, ReadStatus.FINISHED, doneDaysAgo = 31, rating = 5.0,
            moods = listOf("emotional", "dark"), review = "Every bit as fierce as its reputation.",
            quotes = listOf("I am no bird; and no net ensnares me: I am a free human being with an independent will.")),
        B(174, "The Picture of Dorian Gray", "Oscar Wilde", 272, 1890, listOf("Classics", "Gothic"), 4.1, ReadStatus.FINISHED, doneDaysAgo = 44, rating = 4.5,
            moods = listOf("dark", "reflective"), quotes = listOf("The only way to get rid of a temptation is to yield to it.")),
        B(345, "Dracula", "Bram Stoker", 488, 1897, listOf("Horror", "Gothic"), 4.0, ReadStatus.FINISHED, doneDaysAgo = 63, rating = 4.5,
            moods = listOf("dark", "tense"), quotes = listOf("We learn from failure, not from success!")),
        B(84, "Frankenstein", "Mary Shelley", 280, 1818, listOf("Science fiction", "Gothic"), 3.9, ReadStatus.FINISHED, doneDaysAgo = 80, rating = 4.0,
            moods = listOf("dark", "emotional"), quotes = listOf("Beware; for I am fearless, and therefore powerful.")),
        B(1661, "The Adventures of Sherlock Holmes", "Arthur Conan Doyle", 307, 1892, listOf("Mystery", "Classics"), 4.3, ReadStatus.FINISHED, doneDaysAgo = 97, rating = 4.0,
            series = "Sherlock Holmes" to "3", quotes = listOf("You see, but you do not observe.")),
        B(1400, "Great Expectations", "Charles Dickens", 544, 1861, listOf("Classics", "Literary fiction"), 3.8, ReadStatus.FINISHED, doneDaysAgo = 128, rating = 4.0,
            quotes = listOf("I have been bent and broken, but — I hope — into a better shape.")),
        B(35, "The Time Machine", "H. G. Wells", 118, 1895, listOf("Science fiction", "Classics"), 3.9, ReadStatus.FINISHED, doneDaysAgo = 150, rating = 3.5),
        B(768, "Wuthering Heights", "Emily Brontë", 416, 1847, listOf("Classics", "Gothic"), 3.9, ReadStatus.FINISHED, doneDaysAgo = 182, rating = 3.0,
            quotes = listOf("Whatever our souls are made of, his and mine are the same.")),
        B(120, "Treasure Island", "Robert Louis Stevenson", 292, 1883, listOf("Adventure", "Classics"), 3.8, ReadStatus.FINISHED, doneDaysAgo = 215, rating = 4.0),
        B(36, "The War of the Worlds", "H. G. Wells", 192, 1898, listOf("Science fiction", "Classics"), 3.8, ReadStatus.FINISHED, doneDaysAgo = 250, rating = 3.5),
        B(2701, "Moby-Dick", "Herman Melville", 720, 1851, listOf("Classics", "Adventure"), 3.5, ReadStatus.DNF, doneDaysAgo = 110, percent = 0.22),
        B(514, "Little Women", "Louisa May Alcott", 759, 1868, listOf("Classics"), 4.1, ReadStatus.TO_READ),
        B(98, "A Tale of Two Cities", "Charles Dickens", 489, 1859, listOf("Classics", "Historical fiction"), 3.9, ReadStatus.TO_READ),
        B(103, "Around the World in Eighty Days", "Jules Verne", 252, 1872, listOf("Adventure", "Classics"), 3.9, ReadStatus.TO_READ),
        B(164, "Twenty Thousand Leagues Under the Seas", "Jules Verne", 426, 1870, listOf("Science fiction", "Adventure"), 3.9, ReadStatus.TO_READ),
    )

    fun build(today: LocalDate = LocalDate.now()): Snapshot {
        val zone = ZoneId.systemDefault()
        fun sec(d: LocalDate, h: Int = 21) = d.atTime(h, 15).atZone(zone).toEpochSecond()
        val rnd = java.util.Random(42)
        val out = LinkedHashMap<String, Book>()
        val days = HashMap<String, Map<String, ReadDay>>()
        val facts = HashMap<String, BookFacts>()
        val clips = ArrayList<Clipping>()
        for (b in books) {
            val doc = "sample:${b.id}"
            val cover = "https://www.gutenberg.org/cache/epub/${b.id}/pg${b.id}.cover.medium.jpg"
            // Days read: back from the day it was finished (or from today), at about 30–55 pages a day.
            val per = HashMap<String, ReadDay>()
            val end = if (b.status == ReadStatus.READING) today else today.minusDays(b.doneDaysAgo.toLong())
            val total = when (b.status) { ReadStatus.FINISHED -> b.pages; ReadStatus.READING, ReadStatus.DNF -> (b.pages * b.percent).toInt(); else -> 0 }
            var left = total; var d = end; var startDay = end
            while (left > 0) {
                val p = (28 + rnd.nextInt(30)).coerceAtMost(left)
                // A few days off now and then, but none in the last three weeks: a streak to show.
                if (rnd.nextInt(7) != 0 || today.toEpochDay() - d.toEpochDay() < 22) {
                    per[d.toString()] = ReadDay(pages = p, minutes = (p * (1.5 + rnd.nextDouble() * 0.6)).toInt(), source = "sample")
                    left -= p
                }
                startDay = d; d = d.minusDays(1)
            }
            if (per.isNotEmpty()) days[doc] = per
            val finished = if (b.status == ReadStatus.FINISHED || b.status == ReadStatus.DNF) sec(end) else null
            val pct = when (b.status) { ReadStatus.FINISHED -> 1.0; ReadStatus.TO_READ -> 0.0; else -> b.percent }
            out[doc] = Book(
                document = doc, title = b.title, author = b.author, percentage = pct, status = b.status,
                timestamp = finished ?: if (b.status == ReadStatus.READING) sec(today, 8) else sec(today.minusDays((60 + b.id % 200).toLong()), 12),
                coverUrl = cover, pageCount = b.pages, pagesRead = (pct * b.pages).toInt(),
                finishedAt = finished, startedAt = if (total > 0) sec(startDay, 20) else null,
                currentPage = if (b.status == ReadStatus.READING) (pct * b.pages).toInt() else null,
                rating = b.rating, review = b.review, detailsFetched = true,
                description = "${b.title} by ${b.author}, first published in ${b.year}. A sample book: out of copyright, its cover from Project Gutenberg.",
            )
            facts[doc] = BookFacts(
                series = b.series?.first, seriesNumber = b.series?.second, rating = b.crowd, ratingsCount = 100_000 + b.id * 37,
                year = b.year, moods = b.moods, genres = b.genres, ratings = mapOf("Goodreads" to b.crowd), at = System.currentTimeMillis(),
            )
            // Highlights, marked on reading days through the book.
            val readDays = per.keys.sorted()
            b.quotes.forEachIndexed { i, q ->
                val day = readDays.getOrNull(((i + 1) * readDays.size / (b.quotes.size + 1)).coerceAtMost(readDays.lastIndex.coerceAtLeast(0)))?.let { LocalDate.parse(it) } ?: today
                clips += Clipping(id = "sample-${b.id}-$i", document = doc, text = q, note = null, chapter = null, createdAt = sec(day, 22), percent = (i + 1.0) / (b.quotes.size + 1))
            }
        }
        val linked = listOf("hardcover", "goodreads", "storygraph").associateWith { ServiceState(it, linked = true, account = "Sample reader", lastSync = System.currentTimeMillis() - 600_000) }
        return Snapshot(
            books = out, readingDays = days, facts = facts, paperClips = clips, services = linked,
            settings = SyncSettings(yearGoal = 24),
            extras = mapOf("noCrossPoint" to "1", "stamps.seen" to ""),
        )
    }
}
