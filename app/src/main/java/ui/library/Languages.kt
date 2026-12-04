package io.github.prithirajn.readync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.source.Translations
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * On a book's page: the other languages it's out in (Indian languages first). Tap one for that
 * edition's title, and its price in the shops; a gift for someone who reads in Bengali, say.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LanguagesCard(vm: AppViewModel, book: Book) {
    val title = book.title ?: return
    val c = Cp.colors
    var out by remember(book.document) { mutableStateOf<Translations.Out?>(null) }
    LaunchedEffect(book.document) { out = withContext(Dispatchers.IO) { runCatching { Translations.languages(io.github.prithirajn.readync.sync.Matcher.plainTitle(title), book.author) }.getOrNull() } }
    val o = out ?: return
    val others = o.languages.filter { it != "eng" }
    if (others.isEmpty()) return
    var picked by remember(book.document) { mutableStateOf<String?>(null) }
    var ed by remember(picked) { mutableStateOf<Translations.Edition?>(null) }
    var price by remember(picked) { mutableStateOf<String?>(null) }
    LaunchedEffect(picked) {
        val p = picked ?: return@LaunchedEffect
        ed = withContext(Dispatchers.IO) { runCatching { Translations.edition(o.work, p) }.getOrNull() }
        ed?.let { e -> vm.priceQuote(e.title, book.author, e.isbn, null) { q -> price = quoteLine(q) } }
    }
    VSpace(14)
    CpCard {
        Column(Modifier.padding(14.dp)) {
            Text("In other languages", style = CpType.bodyStrong, color = c.text)
            Quiet("Out in ${others.size} more language${if (others.size == 1) "" else "s"}. Tap one for that edition.", color = c.faint)
            VSpace(8)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (l in others.take(16)) PillButton(Translations.name(l), { picked = l }, outlined = picked != l)
            }
            picked?.let { p ->
                VSpace(8)
                val e = ed
                if (e == null) Quiet("Looking for the ${Translations.name(p)} edition…", color = c.faint)
                else {
                    Text(e.title, style = CpType.body, color = c.text)
                    Quiet(listOfNotNull(e.publisher, e.isbn?.let { "ISBN $it" }, price ?: "checking the shops…").joinToString(" · "))
                }
            }
            VSpace(4)
            Quiet("From Open Library.", color = c.faint)
        }
    }
}
