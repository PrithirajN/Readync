package io.github.prithirajn.readync.source

import java.io.File

/**
 * KOReader's reading statistics database (settings/statistics.sqlite3, which its statistics
 * "Synchronize" also puts on cloud storage): per book, its file id (partial MD5), title and authors,
 * and per day (this phone's time zone) the pages turned, seconds spent and its page count then.
 */
object KoStats {
    @Volatile var tmpDir: File? = null

    data class Day(val pages: Int, val seconds: Long, val total: Int)
    data class Book(val md5: String?, val title: String, val authors: String?, val days: Map<String, Day>)

    private val SQLITE = "SQLite format 3".toByteArray()

    fun isDatabase(b: ByteArray) = b.size > 16 && b.copyOfRange(0, SQLITE.size).contentEquals(SQLITE)

    fun read(bytes: ByteArray): List<Book> {
        if (!isDatabase(bytes)) return emptyList()
        val dir = tmpDir ?: return emptyList()
        dir.mkdirs()
        val file = File(dir, "ko-stats-${System.nanoTime()}.sqlite3")
        file.writeBytes(bytes)
        try {
            val db = android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
            try {
                val perDay = HashMap<Long, MutableMap<String, Day>>()
                db.rawQuery(
                    """SELECT id_book, date(start_time, 'unixepoch', 'localtime') AS d, COUNT(DISTINCT page), SUM(duration), MAX(total_pages)
                       FROM page_stat_data WHERE start_time > 0 AND duration > 0 GROUP BY id_book, d""", null,
                ).use { c ->
                    while (c.moveToNext()) {
                        if (c.isNull(1)) continue
                        perDay.getOrPut(c.getLong(0)) { HashMap() }[c.getString(1)] =
                            Day(c.getInt(2), c.getLong(3), if (c.isNull(4)) 0 else c.getInt(4))
                    }
                }
                val out = ArrayList<Book>()
                val q = runCatching { db.rawQuery("SELECT id, title, authors, md5 FROM book", null) }.getOrNull()
                    ?: db.rawQuery("SELECT id, title, authors, NULL FROM book", null)
                q.use { c ->
                    while (c.moveToNext()) {
                        val title = if (c.isNull(1)) null else c.getString(1)
                        if (title.isNullOrBlank()) continue
                        out += Book(
                            md5 = if (c.isNull(3)) null else c.getString(3)?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{32}")) },
                            title = title, authors = if (c.isNull(2)) null else c.getString(2),
                            days = perDay[c.getLong(0)] ?: emptyMap(),
                        )
                    }
                }
                return out
            } finally {
                db.close()
            }
        } finally {
            file.delete()
        }
    }
}
