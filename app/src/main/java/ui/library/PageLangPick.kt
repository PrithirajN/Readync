package io.github.prithirajn.readync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.PageLang
import io.github.prithirajn.readync.ui.theme.*

/** The language the book's pages are read in, and the list to change it. */
@Composable
internal fun PageLangRow(vm: AppViewModel, state: Snapshot, book: Book, /** Anything that changes once a photo is read, so the reader shows as fetched. */ read: Any? = null, onChanged: (PageLang.Lang?) -> Unit = {}) {
    val c = Cp.colors
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val now = remember(state.extras, book) { PageLang.of(state, book) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Quiet("Pages in " + (now?.name ?: "English or another Latin-alphabet language"), Modifier.weight(1f))
        PillButton("Change", { open = true })
    }
    val missing = remember(now, read) { now != null && !OpenReader.has(context, now) }
    if (now != null && missing) Quiet("The first photo fetches its reader (${now.size}, once). After that it works offline.", color = c.faint)
    if (open) FlowSheet("Pages in which language?", { open = false }) {
        Quiet("For reading photos of this book's pages. Everything is read on the phone.")
        VSpace(12)
        fun pick(l: PageLang.Lang?) { vm.setPageLang(book.document, l?.code ?: PageLang.LATIN); open = false; if (l != now) onChanged(l) }
        CpCard {
            Column {
                for (l in listOf<PageLang.Lang?>(null) + PageLang.all) {
                    if (l != null) RowDivider()
                    Row(
                        Modifier.fillMaxWidth().bouncyClickable(RectangleShape, pressedScale = 0.99f) { pick(l) }.padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(l?.name ?: "English, French, Spanish and others in the Latin alphabet", Modifier.weight(1f), style = CpType.body, color = if (l == now) c.accentText else c.text)
                        if (l != null) Quiet(if (OpenReader.has(context, l)) "ready" else l.size, color = c.faint)
                    }
                }
            }
        }
    }
}
