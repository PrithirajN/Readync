package io.github.prithirajn.readync.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * After a book (or well into it): more around it. The author talking about it, podcasts and readers'
 * discussions (opened in your browser or apps), and the food in it, from the app's copy with the
 * on-device model, with a recipe search for each dish.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GoDeeperCard(vm: AppViewModel, book: Book, aiReady: Boolean) {
    if (book.status != ReadStatus.FINISHED && book.percent < 50) return
    val c = Cp.colors
    val context = LocalContext.current
    val q = listOfNotNull(book.displayTitle, book.author).joinToString(" ")
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    var foods by remember(book.document) { mutableStateOf<String?>(null) }
    var busy by remember(book.document) { mutableStateOf(false) }
    var err by remember(book.document) { mutableStateOf<String?>(null) }
    val hasCopy = remember(book.document) { io.github.prithirajn.readync.source.BookCopies.has(context, book.document) }
    VSpace(14)
    CpCard {
        Column(Modifier.padding(14.dp)) {
            Text("Go deeper", style = CpType.bodyStrong, color = c.text)
            Quiet(if (book.status == ReadStatus.FINISHED) "The author on it, podcasts and readers talking about it." else "Careful past here: discussions can give away what's ahead.", color = c.faint)
            VSpace(8)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Author interviews", { open("https://www.youtube.com/results?search_query=" + Uri.encode("$q author interview")) })
                PillButton("Podcasts", { open("https://open.spotify.com/search/" + Uri.encode("$q") + "/podcasts") })
                PillButton("Readers' discussions", { open("https://www.reddit.com/search/?q=" + Uri.encode(q)) })
                if (aiReady && hasCopy) PillButton(if (busy) "Finding the food…" else "Food from the book", {
                    if (!busy) { busy = true; err = null; vm.aiFoods(book.document) { r, e -> busy = false; foods = r; err = e } }
                })
            }
            err?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
            foods?.let { list ->
                VSpace(10)
                Text("Food from the book", style = CpType.small, color = c.quiet)
                for (line in list.lines().map { it.trim().trimStart('-', '*', '•', ' ') }.filter { it.isNotBlank() }) {
                    val dish = line.substringBefore(':').trim()
                    VSpace(6)
                    Text(line, style = CpType.body, color = c.text)
                    Text("Find a recipe ›", style = CpType.small, color = c.accentText,
                        modifier = Modifier.padding(top = 2.dp).bouncyClickable(androidx.compose.foundation.shape.RoundedCornerShape(6.dp)) { open("https://www.google.com/search?q=" + Uri.encode("$dish recipe")) })
                }
                VSpace(4)
                Quiet("Read from your copy, up to where you are.", color = c.faint)
            }
        }
    }
}
