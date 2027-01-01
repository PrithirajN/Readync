package io.github.prithirajn.readync.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.PageContext
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A book photo from a photo of the page: photograph your e-reader (or paper page), or pick a
 * screenshot; the text is read on the phone and the marked passage (shaded, tinted or underlined)
 * found in it. Adjust it by tapping its first and last word, then it's kept as a highlight (or
 * joined to the one you already have) and opens in the studio with the real page around it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PhotoQuoteSheet(vm: AppViewModel, state: Snapshot, book: Book, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var reading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var scan by remember { mutableStateOf<PageScanner.Scan?>(null) }
    var range by remember { mutableStateOf<IntRange?>(null) }
    var tapStart by remember { mutableStateOf<Int?>(null) }
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Uri?>(null) }
    var studio by remember { mutableStateOf<BookShot.Content?>(null) }
    var studioPage by remember { mutableStateOf<String?>(null) }
    var file by remember { mutableStateOf<Pair<java.io.File, Uri>?>(null) }

    val take = io.github.prithirajn.readync.ui.rememberPhotoTaker { ok -> if (ok) pending = file?.second }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) pending = uri }

    LaunchedEffect(pending) {
        val uri = pending ?: return@LaunchedEffect
        reading = true; error = null
        val s = runCatching { withContext(Dispatchers.IO) { PageScanner.scan(context, uri) } }
        reading = false
        pending = null
        file?.first?.let { runCatching { it.delete() } }
        s.onFailure { error = it.message ?: "Couldn't read that picture." }
        s.onSuccess { sc ->
            if (sc.words.isEmpty()) { error = "No text found on that picture."; return@onSuccess }
            scan = sc
            val m = PageContext.marked(sc.words)
            range = m
            text = m?.let { PageContext.textOf(sc.words, it) }.orEmpty()
            if (m == null) error = "Couldn't spot a highlight on it. Tap the first and last word of your passage."
        }
    }

    // The highlight you already have for this passage, if there is one (so it isn't added twice).
    val existing = remember(text, state.cpClips, state.paperClips, state.kindleClips, state.libbyClips) {
        if (text.length < 8) null
        else io.github.prithirajn.readync.sync.Highlights.forBook(state, book.document).map { it.clip }.firstOrNull { cl ->
            val a = cl.text.lowercase().filter { it.isLetterOrDigit() }
            val b = text.lowercase().filter { it.isLetterOrDigit() }
            a.isNotEmpty() && b.isNotEmpty() && (a.contains(b) || b.contains(a) || (PageContext.find(text, cl.text)?.score ?: 0.0) >= 0.85)
        }
    }

    GuardedSheet(
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Book photo from a page", style = CpType.section, color = c.text)
            VSpace(6)
            Quiet("Photograph your e-reader's screen (or a paper page) with your passage highlighted, or choose a photo or screenshot from your gallery. It's read on your phone and the highlighted words found.")
            VSpace(14)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BigButton(if (reading) "Reading the page…" else if (scan == null) "Photograph the page" else "Another photo", {
                    val p = PageScanner.newPhoto(context)
                    file = p
                    runCatching { take.launch(p.second) }.onFailure { error = "No camera app found. Choose one from your gallery instead." }
                }, Modifier.weight(1f), busy = reading, filled = scan == null)
                BigButton("From gallery", { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.weight(1f), filled = false, enabled = !reading)
            }
            error?.let { VSpace(8); Text(it, style = CpType.small, color = c.textMid) }

            val sc = scan
            if (sc != null) {
                VSpace(16)
                Text("The page", style = CpType.label, color = c.text)
                Quiet(if (tapStart != null) "Now tap the last word." else "Your passage is marked. To change it, tap its first word, then its last.", color = c.faint)
                VSpace(8)
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(14.dp)).background(c.surface)
                        .border(1.dp, c.divider, RoundedCornerShape(14.dp)).verticalScroll(rememberScrollState()).padding(12.dp),
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        sc.words.forEachIndexed { i, w ->
                            val inside = range?.contains(i) == true
                            val start = tapStart == i
                            Text(
                                w.text,
                                style = CpType.body,
                                color = if (inside || start) c.accentText else c.textMid,
                                modifier = Modifier.clip(RoundedCornerShape(4.dp))
                                    .background(if (inside || start) c.accentTint else c.surface)
                                    .bouncyClickable(RoundedCornerShape(4.dp), pressedScale = 0.92f, onClickLabel = w.text) {
                                        val s0 = tapStart
                                        if (s0 == null) { tapStart = i; range = i..i }
                                        else {
                                            val r = minOf(s0, i)..maxOf(s0, i)
                                            range = r; tapStart = null
                                            text = PageContext.textOf(sc.words, r)
                                        }
                                    }
                                    .padding(horizontal = 3.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                VSpace(12)
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, label = { Text("Your passage") },
                    modifier = Modifier.fillMaxWidth(), minLines = 2,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.divider, focusedTextColor = c.text, unfocusedTextColor = c.text),
                )
                if (existing == null) {
                    VSpace(8)
                    OutlinedTextField(
                        value = note, onValueChange = { note = it }, label = { Text("Your note (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.divider, focusedTextColor = c.text, unfocusedTextColor = c.text),
                    )
                }
                VSpace(14)
                Quiet(
                    if (existing != null) "You already have this highlight; the page goes with it, so its book photos show the real page."
                    else "It's kept as a highlight on ${book.displayTitle} and goes to your trackers like the others.",
                    color = c.faint,
                )
                VSpace(8)
                val pageText = sc.text
                val pageNo = remember(sc) { io.github.prithirajn.readync.sync.PageReader.guess(sc.lines, book.pageCount, null)?.page }
                fun content(t: String, n: String?) = BookShot.Content(
                    text = t, author = book.author, title = book.displayTitle, chapter = null, page = pageNo,
                    others = emptyList(), note = n, sectors = BookShot.sectorsFor(state, book),
                    pageCount = book.pageCount, at = pageNo?.let { p -> book.pageCount?.takeIf { it > 0 }?.let { p.toFloat() / it } },
                )
                BigButton(if (existing != null) "Make the book photo" else "Save and make the book photo", {
                    val t = text.trim()
                    if (t.isEmpty()) { error = "Pick or type the passage first."; return@BigButton }
                    if (existing != null) {
                        vm.setClipPage(existing.id, pageText)
                        studioPage = pageText
                        studio = content(existing.text, existing.note)
                    } else {
                        vm.addPaperHighlight(book.document, t, note.ifBlank { null }, pageText) { err ->
                            if (err != null) error = err
                            else { studioPage = pageText; studio = content(t, note.trim().ifBlank { null }) }
                        }
                    }
                }, enabled = text.isNotBlank())
                VSpace(8)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    PillButton("Just the photo, don't save it", {
                        if (text.isNotBlank()) { studioPage = pageText; studio = content(text.trim(), note.trim().ifBlank { null }) }
                    })
                }
            }
        }
    }

    studio?.let { base ->
        BookStudio(
            base = base,
            pageText = studioPage,
            onPageText = { studioPage = it },
            plain = io.github.prithirajn.readync.trackers.quoted(base.text) + "\n\n— " + book.displayTitle + (book.author?.let { ", $it" } ?: ""),
            onClose = { studio = null; onClose() },
        )
    }
}
