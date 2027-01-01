package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.trackers.Trackers
import org.junit.Test

/** Every service name the app shows beside a tile gets its own icon (and the list printed for a contact sheet). */
class LogoAuditTest {
    @Test fun printAll() {
        val ids = io.github.prithirajn.readync.R.drawable::class.java.fields.associate { it.getInt(null) to it.name }
        val names = Trackers.all.map { it.name } + listOf(
            "CrossPoint", "Kindle", "Amazon Kindle", "Libby", "Audible", "hoopla", "Everand", "Mihon", "Manga & comics", "AniList", "MyAnimeList",
            "MangaUpdates", "MangaDex", "KOReader", "KOSync server", "Moon+ Reader", "Librera", "Readwise", "Notion", "Obsidian",
            "Bluesky", "Mastodon", "X", "Threads", "Micro.blog",
        ) + listOfNotNull(
            // Its icon is only in the edition that posts there.
            "Instagram".takeIf { "svc_instagram" in ids.values },
        ) + io.github.prithirajn.readync.sync.MoreExports.places.map { it.name }
        for (n in names.distinct()) println("LOGO|$n|${serviceLogo(n)?.let { ids[it] } ?: "-"}")
        // Every service shown with a tile has its own icon now (13 Dec).
        val missing = names.distinct().filter { serviceLogo(it) == null }
        org.junit.Assert.assertEquals(emptyList<String>(), missing)
        org.junit.Assert.assertEquals("svc_readwisereader", ids[serviceLogo("Readwise Reader")])
        org.junit.Assert.assertEquals("svc_readwise", ids[serviceLogo("Readwise")])
    }
}
