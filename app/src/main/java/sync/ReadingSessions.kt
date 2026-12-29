package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.source.CrossPointClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * When you read, from the reading sessions your CrossPoint device measures (firmware 2.1's session
 * tracking, kept by crosspoint-sync and handed out as its session log). Only measured sessions
 * count: the log also has stand-ins for days known only as a total (one per book and day at noon),
 * which would say nothing about the hour. Kept as a small summary, not the sessions themselves.
 */
object ReadingSessions {

    /** The summary: minutes read in each hour of the day (local time), and a few figures. */
    data class Summary(
        val hours: List<Int>,
        val count: Int,
        val typicalMin: Int,
        val longestMin: Int,
        val longestDoc: String?,
        val longestAt: Long,
        val sinceDays: Int,
        val at: Long,
        /** Minutes read on each weekday, Monday first (empty from summaries saved before 4.74). */
        val weekdays: List<Int> = emptyList(),
    ) {
        /** The hour you read most in (0–23), or null with too little to say. */
        val peak: Int? get() = if (count < 5) null else hours.withIndex().maxByOrNull { it.value }?.index
        val totalMin: Int get() = hours.sum()
        /** The share of your reading time between 9 pm and 5 am. */
        val nightShare: Int get() = if (totalMin == 0) 0 else Math.round(((21..23) + (0..4)).sumOf { hours[it] } * 100.0 / totalMin).toInt()
    }

    const val KEY = "cp.sessions"
    private const val AT_KEY = "cp.sessionsAt"
    private const val DAYS = 180

    /** Worked out from [sessions] (measured ones) over the last [DAYS] days. */
    fun summarize(sessions: List<CrossPointClient.ReadingSession>, now: Long = System.currentTimeMillis() / 1000): Summary? {
        val recent = sessions.filter { it.secs >= 60 && it.start >= now - DAYS * 86_400L && it.start <= now }
        if (recent.isEmpty()) return null
        val hours = IntArray(24)
        val week = IntArray(7)
        for (s in recent) {
            week[io.github.prithirajn.readync.source.SessionLog.localDay(s).dayOfWeek.value - 1] += s.secs
            // Spread over the hours it ran through, in the time zone it was read in.
            var t = s.start + s.offsetMin * 60L
            var left = s.secs.toLong()
            while (left > 0) {
                val h = ((t / 3600) % 24).toInt().let { if (it < 0) it + 24 else it }
                val toNext = 3600 - Math.floorMod(t, 3600L)
                val part = minOf(left, toNext)
                hours[h] += part.toInt()
                t += part; left -= part
            }
        }
        val mins = recent.map { it.secs / 60 }.sorted()
        val longest = recent.maxByOrNull { it.secs }!!
        return Summary(
            hours = hours.map { Math.round(it / 60.0).toInt() },
            count = recent.size,
            typicalMin = mins[mins.size / 2],
            longestMin = longest.secs / 60,
            longestDoc = longest.document,
            longestAt = longest.start,
            sinceDays = DAYS,
            at = now,
            weekdays = week.map { Math.round(it / 60.0).toInt() },
        )
    }

    fun toJson(s: Summary): String = JSONObject()
        .put("hours", JSONArray(s.hours)).put("count", s.count).put("typical", s.typicalMin).put("longest", s.longestMin)
        .put("longestDoc", s.longestDoc ?: JSONObject.NULL).put("longestAt", s.longestAt).put("since", s.sinceDays).put("at", s.at)
        .put("weekdays", JSONArray(s.weekdays))
        .toString()

    fun fromJson(raw: String?): Summary? = runCatching {
        val o = JSONObject(raw ?: return null)
        val h = o.getJSONArray("hours")
        Summary(
            hours = (0 until 24).map { h.optInt(it) },
            count = o.optInt("count"), typicalMin = o.optInt("typical"), longestMin = o.optInt("longest"),
            longestDoc = o.optString("longestDoc").takeIf { it.isNotBlank() && it != "null" },
            longestAt = o.optLong("longestAt"), sinceDays = o.optInt("since", DAYS), at = o.optLong("at"),
            weekdays = o.optJSONArray("weekdays")?.let { w -> (0 until 7).map { w.optInt(it) } } ?: emptyList(),
        )
    }.getOrNull()

    /** Whether it's time to look again (hourly: the Stats tab's today and timeline draw from it). */
    fun due(extras: Map<String, String>, now: Long = System.currentTimeMillis() / 1000): Boolean =
        now - (extras[AT_KEY]?.toLongOrNull() ?: 0L) >= 3600

    fun stamp(now: Long = System.currentTimeMillis() / 1000) = AT_KEY to now.toString()
}
