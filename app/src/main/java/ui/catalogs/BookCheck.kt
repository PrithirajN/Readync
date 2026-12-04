package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.bookLike
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * "Do I have this?": a book you're looking at (a barcode scanned in a shop, a book in a post) checked
 * against your own library and the shops, in one place. Used by the add sheet's scanner and by the
 * details of a book found in a post.
 */
internal object BookCheck {
    /** The same book in your library: by ISBN, else by title and author. */
    fun inLibrary(s: Snapshot, title: String, author: String?, isbn: String?): Book? = s.bookLike(title, author, isbn)

    /** Where it stands for you, in a few words: "Finished in March 2025", "Reading, 40%", "On Want to Read". */
    fun standing(b: Book): String = when (b.status) {
        ReadStatus.FINISHED -> "You've read it" + (b.finishedAt?.let { " (finished " + java.time.format.DateTimeFormatter.ofPattern("MMM yyyy").format(localDay(it)) + ")" } ?: "")
        ReadStatus.READING -> "You're reading it, ${b.percent}%"
        ReadStatus.PAUSED -> "Paused at ${b.percent}%"
        ReadStatus.DNF -> "You set it aside at ${b.percent}%"
        ReadStatus.TO_READ, null -> "On your Want to Read"
    }
}

/**
 * The check itself: whether it's yours (and in what form, or lent to someone), and the cheapest
 * price in the shops right now. [shop] says it's being looked at in a shop, so the price is
 * put against what's printed on the cover.
 */
@Composable
internal fun BookCheckCard(vm: AppViewModel, state: Snapshot, title: String, author: String?, isbn: String?, printed: Double? = null) {
    val c = Cp.colors
    val context = LocalContext.current
    val have = remember(state.books, title, author, isbn) { BookCheck.inLibrary(state, title, author, isbn) }
    var quote by remember(title, isbn) { mutableStateOf<io.github.prithirajn.readync.source.BookPrices.Quote?>(null) }
    var quoting by remember(title, isbn) { mutableStateOf(true) }
    LaunchedEffect(title, isbn) { vm.priceQuote(title, author, isbn, null) { q -> quote = q; quoting = false } }
    CpCard {
        Column(Modifier.padding(14.dp)) {
            if (have != null) {
                val owned = CollectionHooks.ownedLabel(state, have)
                val lent = remember(have.document) { io.github.prithirajn.readync.data.Lending.all(context)[have.document] }
                Text(if (owned != null) "You own it: $owned" else "It's in your library", style = CpType.bodyStrong, color = c.accentText)
                Quiet(BookCheck.standing(have) + (lent?.let { " · lent to ${it.to}" } ?: ""))
            } else {
                Text("Not in your library", style = CpType.bodyStrong, color = c.text)
                Quiet("Not on any of your shelves or trackers.", color = c.faint)
            }
            VSpace(10)
            val q = quote
            when {
                quoting -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = c.faint, strokeWidth = 2.dp)
                    HSpace(8)
                    Quiet("Checking the shops…", color = c.faint)
                }
                q?.now != null -> {
                    val now = q.now
                    Text("Cheapest online ₹${fmtPrice(now)}" + (q.nowAt?.let { " at $it" } ?: ""), style = CpType.bodyStrong, color = c.text)
                    val vs = printed ?: q.mrp
                    if (vs != null && vs > now) Quiet("₹${fmtPrice(vs - now)} less than the ${if (printed != null) "price on the cover" else "list price"} (₹${fmtPrice(vs)}).")
                    else if (vs != null) Quiet("About the ${if (printed != null) "cover" else "list"} price (₹${fmtPrice(vs)}).", color = c.faint)
                }
                q?.mrp != null -> Quiet("List price ₹${fmtPrice(q.mrp)}" + (q.mrpAt?.let { " at $it" } ?: "") + "; not in stock online.")
                else -> Quiet("No shop has it in stock online right now.", color = c.faint)
            }
        }
    }
}
