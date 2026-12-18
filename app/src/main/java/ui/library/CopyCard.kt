package io.github.prithirajn.readync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.source.BookCopies
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""[\[\]()]""")
private val RX_2 = Regex("\\s+")

/**
 * On a book's page: the app's own copy of it (for the lines around its quotes, exact audiobook
 * places, recaps), live. From your catalogs, an EPUB file you pick, or your CrossPoint. Being looked
 * for, downloading (how far), kept (from where, how big, when), or why it couldn't be had and when
 * it was last tried, with the button to try again or remove it. Shown once there's something to say
 * (a copy, a try, or a book you're reading with copies turned on).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CopyCard(vm: AppViewModel, book: Book, alwaysShow: Boolean = false) {
    if (book.isMangaOrComic) return
    val c = Cp.colors
    val context = LocalContext.current.applicationContext
    val copies by BookCopies.copies.collectAsState()
    val statuses by BookCopies.status.collectAsState()
    val busy by BookCopies.busy.collectAsState()
    val copy = copies[book.document]
    val live = statuses[book.document]
    val failed = if (copy == null && book.document !in busy) BookCopies.lastFailure(context, book.document) else null
    val reading = book.status == io.github.prithirajn.readync.data.ReadStatus.READING
    if (!alwaysShow && copy == null && live == null && failed == null && !(reading && BookCopies.auto(context))) return
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.useCopyFile(book.document, uri)
    }
    val st = vm.state.collectAsState().value
    val hasReader = st.account != null || st.extras[io.github.prithirajn.readync.sync.DeviceSends.HOST] != null
    /** The three places a copy can come from. */
    @Composable fun Sources(catalogLabel: String) {
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(catalogLabel, { vm.toggleBookCopy(book.document) })
            PillButton("Use an EPUB file", { pick.launch(arrayOf("application/epub+zip", "application/octet-stream")) })
            if (hasReader) PillButton("From your CrossPoint", { vm.copyFromReader(book.document) })
        }
    }

    VSpace(16)
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Copy of the book", style = CpType.bodyStrong, color = c.text)
            when {
                book.document in busy || live?.state == BookCopies.Status.LOOKING || live?.state == BookCopies.Status.DOWNLOADING -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = c.accent, strokeWidth = 2.dp)
                        HSpace(8)
                        val pct = live?.takeIf { it.total > 0 }?.let { " · ${(it.done * 100 / it.total).coerceIn(0, 100)}%" } ?: ""
                        Quiet(
                            when (live?.state) {
                                BookCopies.Status.DOWNLOADING -> "Downloading " + (live.message?.replaceFirstChar { it.lowercase() } ?: "") + pct
                                else -> live?.message ?: "Looking on your catalogs"
                            }
                        )
                    }
                }
                copy != null -> {
                    Quiet("Kept in the app · from ${serverName(copy.server)} · ${sizeOf(copy.size)} · ${ago(copy.at * 1000)}")
                    // How it was checked to be this book (title, author, length, your highlights in it).
                    copy.checked?.let { ch ->
                        if (ch.startsWith("⚠")) Quiet(ch + ". Remove it and look again, or keep it if you know it's right.", color = c.errorText)
                        else Quiet("✓ Checked: $ch", color = c.good)
                    }
                    Quiet("Used for the lines around your quotes and for exact places in its audiobook.", color = c.faint)
                    VSpace(10)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (copy.checked == null || copy.checked.startsWith("⚠")) PillButton("Check it's this book", { vm.recheckCopy(book.document) })
                        PillButton("Use another file", { pick.launch(arrayOf("application/epub+zip", "application/octet-stream")) })
                        if (hasReader && copy.server != BookCopies.FROM_READER) PillButton("From your CrossPoint", { vm.copyFromReader(book.document) })
                        PillButton("Remove the copy", { vm.toggleBookCopy(book.document) })
                    }
                }
                failed != null -> {
                    Quiet("Couldn't get one: ${failed.message ?: "not found"}" + (failed.at.takeIf { it > 0 }?.let { " · ${ago(it * 1000)}" } ?: ""), color = c.errorText)
                    if (reading && BookCopies.auto(context)) Quiet("Readync tries again by itself in a few days.", color = c.faint)
                    VSpace(10)
                    Sources("Try your catalogs again")
                }
                else -> {
                    Quiet("None yet. A sync looks for it on your catalogs (one book at a time), and on your CrossPoint when it has an audiobook; or give it one.")
                    VSpace(10)
                    Sources("Look on your catalogs")
                }
            }
        }
    }
}

private fun sizeOf(bytes: Long): String =
    if (bytes >= 1_000_000) String.format(java.util.Locale.US, "%.1f MB", bytes / 1_000_000.0) else "${(bytes / 1000).coerceAtLeast(1)} KB"

/**
 * A catalog's name to show: its own name without a link written into it (calibre's
 * "calibre Library [(http://…)](http://…/opds)"), else just the address's host.
 */
internal fun serverName(raw: String): String {
    val noLinks = raw.replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "$1").replace(Regex("""\(?https?://[^\s)]+\)?"""), "")
        .replace(RX_1, "").replace(RX_2, " ").trim()
    if (noLinks.isNotEmpty()) return noLinks
    return Regex("""https?://([^/:\s]+)""").find(raw)?.groupValues?.get(1) ?: raw
}
