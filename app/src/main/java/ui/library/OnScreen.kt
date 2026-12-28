package io.github.prithirajn.readync.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * Read before you watch: when SFF news says this book (or its series) is becoming a film or a
 * series, its page says so, with the story to open. Not read yet: finish it first. Read: the
 * story's there for comparing.
 */
@Composable
internal fun OnScreenCard(state: Snapshot, book: Book, bare: Boolean = false) {
    val c = Cp.colors
    val item = remember(state.sffItems, book.document) { onScreenItem(state, book) } ?: return
    val read = book.status == ReadStatus.FINISHED
    val inner: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().clickable { AppActions.pending.value = AppAction.Sff(item.id) }.padding(14.dp)) {
            Text(if (read) "On screen: you've read it" else "On screen: read it before you watch", style = CpType.bodyStrong, color = c.accentText)
            Text(item.aiHeadline ?: item.title, style = CpType.body, color = c.text, maxLines = if (bare) 2 else 3, overflow = TextOverflow.Ellipsis)
            Quiet(item.source.substringBefore(" ·") + " ›", color = c.faint)
        }
    }
    if (bare) { RowDivider(); inner() } else { VSpace(14); CpCard { inner() } }
}

/** The newest SFF news item saying this book (or its series) is going to the screen, if any. */
internal fun onScreenItem(state: Snapshot, book: Book): io.github.prithirajn.readync.data.SffFeedItem? {
    val series = state.facts[book.document]?.series
    return run {
        val names = listOfNotNull(book.title?.let { Matcher.baseTitle(it) }, series?.let { Matcher.baseTitle(it) })
            .filter { it.length >= 6 || it.split(' ').size >= 2 }
        if (names.isEmpty()) null else state.sffItems.filter { i ->
            val text = (i.aiHeadline ?: i.title) + " " + (i.summary ?: "").take(500)
            (io.github.prithirajn.readync.sync.SffFeed.SCREEN_TITLE.containsMatchIn(text) || i.tags.any { it.equals("Film & TV", true) || it.equals("Adaptation", true) }) &&
                names.any { n -> Matcher.baseTitle(text).contains(n) }
        }.maxByOrNull { it.publishedAt }
    }
}
