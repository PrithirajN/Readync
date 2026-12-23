package io.github.prithirajn.readync.ui.theme

import android.app.Activity
import android.content.Context

/**
 * Which look the app is drawn in: Riso (the printed one, the default), Highlighter (ink navy by
 * night, clean white by day, marker yellow and pink; 21 Dec, from the library mock-ups) Read once
 * when the app starts, so the theme's colours, type and shapes can be plain lookups; changing it
 * redraws the open screen.
 */
object Look {
    enum class Kind(val label: String) { RISO("Riso"), HIGHLIGHTER("Highlighter") }

    @Volatile
    var current: Kind = Kind.RISO
        private set

    /** True when the Highlighter look is on. */
    val hi: Boolean get() = current == Kind.HIGHLIGHTER

    /** Any look but Riso: flat keys, plain pages, no misprinted inks. */
    val flat: Boolean get() = current != Kind.RISO

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("look", Context.MODE_PRIVATE)

    fun load(c: Context) {
        // Shelves (5.5.x, taken out in 5.6.0): whoever had it gets Highlighter, the nearest look.
        val saved = prefs(c).getString("look", null).let { if (it == "SHELVES") Kind.HIGHLIGHTER.name else it }
            ?: firstLook(c).also { prefs(c).edit().putString("look", it).apply() }
        current = runCatching { Kind.valueOf(saved) }.getOrDefault(Kind.RISO)
    }

    /**
     * No look chosen yet: a new install starts in Highlighter (22 Dec 2026, his call: "make this the
     * default theme for someone installing for the first time"); anyone updating keeps Riso, the look
     * they've had. Kept once worked out, so it never changes by itself.
     */
    private fun firstLook(c: Context): String {
        val fresh = runCatching {
            val p = c.packageManager.getPackageInfo(c.packageName, 0)
            // Never updated, and no library kept yet (an install over old data isn't new).
            p.firstInstallTime == p.lastUpdateTime && c.filesDir.listFiles()?.none { it.name.startsWith("tracker-sync.json") } != false
        }.getOrDefault(false)
        if (fresh) introSeen(c)
        return if (fresh) Kind.HIGHLIGHTER.name else Kind.RISO.name
    }

    /**
     * The one-time note offering the Highlighter look (5.6.0): shown once to anyone still on Riso,
     * after a new install's first steps or after updating. Never again once answered either way.
     */
    fun introDue(c: Context): Boolean = current == Kind.RISO && !prefs(c).getBoolean("hiIntroSeen", false)

    fun introSeen(c: Context) { prefs(c).edit().putBoolean("hiIntroSeen", true).apply() }

    /** Saves [k] and redraws [activity] in it. */
    fun set(activity: Activity, k: Kind) {
        if (k == current) return
        prefs(activity).edit().putString("look", k.name).apply()
        // Someone who picks Highlighter themselves needs no note about it.
        if (k != Kind.RISO) introSeen(activity)
        current = k
        activity.recreate()
    }
}
