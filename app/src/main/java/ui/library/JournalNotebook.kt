package io.github.prithirajn.readync.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.JournalEntry
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.Journal
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil

/**
 * The book's journal as a notebook lying open on its page (18 Dec, his ask: "appealing to write,
 * like a real journal… a unique experience"). Ruled paper with a red margin and a stitched spine;
 * what you wrote in handwriting on the lines, oldest first, the page you were on pencilled in the
 * margin; each day headed in your hand; a feeling pressed on as a rubber stamp (with a stamp's
 * thump); the next empty lines are where you write, with a scratch of the pen under your thumb as
 * each word ends; and a line you keep is written out onto the page, letter by letter, as the ink
 * goes down.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JournalNotebook(vm: AppViewModel, state: Snapshot, book: Book, startWriting: Boolean = false) {
    val c = Cp.colors
    val view = LocalView.current
    val ink = NotebookInk.of(c.isDark)
    val hand = remember { FontFamily(Font(R.font.caveat)) }
    val density = LocalDensity.current
    val lineSp = 30.sp
    val linePx = with(density) { lineSp.toPx() }
    val written = remember(state.journal, book.document) { Journal.entries(state, book.document).sortedBy { it.at } }
    var showAll by remember(book.document) { mutableStateOf(false) }
    var editing by remember { mutableStateOf<JournalEntry?>(null) }
    var picture by remember { mutableStateOf(false) }
    var fresh by remember { mutableStateOf<String?>(null) }  // the entry just kept: written out onto the page
    val handStyle = TextStyle(
        fontFamily = hand, fontSize = 23.sp, lineHeight = lineSp, color = ink.ink,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
    val pencil = handStyle.copy(fontSize = 17.sp, color = ink.pencil)

    // Every block is a whole number of lines tall, so what's written sits on the ruled lines.
    fun Modifier.onRules() = layout { m, cs ->
        val p = m.measure(cs)
        val h = (ceil(p.height / linePx).toInt().coerceAtLeast(1) * linePx).toInt()
        layout(p.width, h) { p.place(0, 0) }
    }

    Column(Modifier.fillMaxWidth()) {
        VSpace(14)
        Box(
            Modifier.fillMaxWidth()
                .graphicsLayer { shadowElevation = 6f; shape = RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp, topStart = 3.dp, bottomStart = 3.dp); clip = true }
                .background(ink.paper)
                .drawBehind {
                    // Ruled lines, a little below each line's middle where the letters stand.
                    val top = 18.dp.toPx()
                    var y = top + linePx * 0.78f
                    while (y < size.height - 6.dp.toPx()) { drawLine(ink.rule, Offset(30.dp.toPx(), y), Offset(size.width, y), 1.dp.toPx()); y += linePx }
                    // The red margin (two thin lines, as on school paper).
                    val mx = 74.dp.toPx()
                    drawLine(ink.margin, Offset(mx, 0f), Offset(mx, size.height), 1.4.dp.toPx())
                    drawLine(ink.margin, Offset(mx + 4.dp.toPx(), 0f), Offset(mx + 4.dp.toPx(), size.height), 0.8.dp.toPx())
                    // The spine: a darker band, its stitches, and the shadow where the page curves in.
                    drawRect(ink.spine, size = Size(22.dp.toPx(), size.height))
                    var sy = 14.dp.toPx()
                    while (sy < size.height - 10.dp.toPx()) {
                        drawLine(ink.stitch, Offset(11.dp.toPx(), sy), Offset(11.dp.toPx(), sy + 9.dp.toPx()), 1.5.dp.toPx())
                        sy += 20.dp.toPx()
                    }
                    drawRect(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Black.copy(alpha = if (c.isDark) 0.35f else 0.16f), Color.Transparent), startX = 22.dp.toPx(), endX = 46.dp.toPx()),
                        topLeft = Offset(22.dp.toPx(), 0f), size = Size(24.dp.toPx(), size.height),
                    )
                },
        ) {
            Column(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp)) {
                // The page's head: the book, and how many days you've written in it.
                Row(Modifier.fillMaxWidth().onRules().padding(start = 86.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Notes on ${book.displayTitle}", style = handStyle.copy(fontSize = 25.sp, fontWeight = FontWeight.Bold), maxLines = 1, modifier = Modifier.weight(1f))
                    val days = written.map { Instant.ofEpochSecond(it.at).atZone(ZoneId.systemDefault()).toLocalDate() }.distinct().size
                    if (days > 0) Text(if (days == 1) "1 day" else "$days days", style = pencil)
                }
                // Earlier pages folded away when there are many.
                val shown = if (showAll || written.size <= 6) written else written.takeLast(5)
                if (shown.size < written.size) {
                    Row(Modifier.fillMaxWidth().onRules().clickable { showAll = true }.padding(start = 86.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("\u2190 ${written.size - shown.size} earlier ${if (written.size - shown.size == 1) "line" else "lines"} (turn back)", style = pencil)
                    }
                }
                var lastDay: LocalDate? = null
                for (e in shown) {
                    val day = Instant.ofEpochSecond(e.at).atZone(ZoneId.systemDefault()).toLocalDate()
                    if (day != lastDay) {
                        lastDay = day
                        DayHeading(day, handStyle, ink, Modifier.onRules())
                    }
                    Entry(e, handStyle, pencil, ink, fresh == e.id, Modifier.onRules()) { editing = e }
                }

                // The empty lines where you write next.
                Writing(vm, book, handStyle, pencil, ink, startWriting, Modifier.onRules(), onKept = { id -> fresh = id; Haptics.thud(view, 0.45f) })
            }
        }
        VSpace(12)
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton("Journal page", { picture = true })
            HSpace(12)
            Quiet("This book's page as a picture, to keep or share.", Modifier.weight(1f), color = c.faint, maxLines = 2)
        }
        VSpace(12)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ask after I read", style = CpType.bodyStrong, color = c.text)
                Quiet("A notification when a reading session ends: tap a feeling or write a line right there.", color = c.faint)
            }
            HSpace(12)
            CpToggle(Journal.asks(state), { Journal.setAsks(vm.store, it) }, "Ask after I read")
        }
    }
    editing?.let { e -> JournalEditSheet(vm, book, e) { editing = null } }
    if (picture) JournalSheet(state, book) { picture = false }
}

/** The paper's colours: a ruled notebook by day, a dark one (pale ink on plum paper) by night. */
internal data class NotebookInk(
    val paper: Color, val rule: Color, val margin: Color, val spine: Color, val stitch: Color,
    val ink: Color, val pencil: Color, val stamp: Color,
) {
    companion object {
        fun of(dark: Boolean) = if (dark) NotebookInk(
            paper = Color(0xFF241920), rule = Color(0x24E9DCC8), margin = Color(0x66E46A5C), spine = Color(0xFF170F14), stitch = Color(0x55E9DCC8),
            ink = Color(0xFFEFE4D2), pencil = Color(0xFF9C8E84), stamp = Color(0xFFF07A5F),
        ) else NotebookInk(
            paper = Color(0xFFF6F0E1), rule = Color(0x403F6EA6), margin = Color(0x88D0473B), spine = Color(0xFF2E3A55), stitch = Color(0x99F6F0E1),
            ink = Color(0xFF1D2B5E), pencil = Color(0xFF857B6E), stamp = Color(0xFFC63D2F),
        )
    }
}

/** A day's heading, written in the margin's lines and underlined by hand. */
@Composable
private fun DayHeading(day: LocalDate, hand: TextStyle, ink: NotebookInk, mod: Modifier) {
    val today = LocalDate.now()
    val label = when (day) {
        today -> "Today, " + day.format(DateTimeFormatter.ofPattern("EEEE d MMMM"))
        today.minusDays(1) -> "Yesterday"
        else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "EEEE d MMMM" else "d MMMM yyyy"))
    }
    Box(mod.fillMaxWidth().padding(start = 86.dp, end = 14.dp)) {
        Text(
            label, style = hand.copy(fontSize = 20.sp, color = ink.stamp),
            modifier = Modifier.drawBehind {
                // A wobbly underline, as a pen draws it.
                val y = size.height * 0.82f
                val p = Path().apply {
                    moveTo(0f, y)
                    var x = 0f; var up = true
                    while (x < size.width) { val nx = (x + 18.dp.toPx()).coerceAtMost(size.width); quadraticBezierTo((x + nx) / 2, y + (if (up) -2.5f else 2.5f).dp.toPx(), nx, y); x = nx; up = !up }
                }
                drawPath(p, ink.stamp.copy(alpha = 0.7f), style = Stroke(1.3.dp.toPx()))
            },
        )
    }
}

/** One thing written: its page in pencil in the margin, a stamped feeling, the words in ink. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Entry(e: JournalEntry, hand: TextStyle, pencil: TextStyle, ink: NotebookInk, writeOut: Boolean, mod: Modifier, onTap: () -> Unit) {
    Row(
        mod.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) { onTap() }.padding(end = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // The margin: page (or percent) and time, pencilled, slightly askew.
        Column(Modifier.width(80.dp).padding(start = 26.dp, end = 4.dp)) {
            val where = e.page?.let { "p.$it" } ?: e.percent?.let { "${Math.round(it * 100)}%" }
            where?.let { Text(it, style = pencil, maxLines = 1, modifier = Modifier.rotate(-6f)) }
        }
        Column(Modifier.weight(1f).padding(start = 6.dp)) {
            e.preset?.let { p -> Stamp(p, ink, tilt(e.id), filled = true) }
            if (e.text.isNotBlank()) {
                // Kept just now: written out onto the page, a letter at a time.
                var shown by remember(e.id) { mutableStateOf(if (writeOut) 0 else e.text.length) }
                LaunchedEffect(e.id, writeOut) {
                    if (writeOut && shown < e.text.length) {
                        val step = (900L / e.text.length.coerceAtLeast(1)).coerceIn(8L, 38L)
                        while (shown < e.text.length) { delay(step); shown++ }
                    }
                }
                Text(e.text.take(shown), style = hand)
            }
            if (e.from == "notification") Text("after reading", style = pencil)
        }
    }
}

/** A feeling pressed on like a rubber stamp: a rough-edged box of ink, a little crooked. */
@Composable
private fun Stamp(text: String, ink: NotebookInk, angle: Float, filled: Boolean, onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier.padding(vertical = 3.dp)
            .rotate(angle)
            .then(if (onClick != null) Modifier.clickable(remember { MutableInteractionSource() }, null) { onClick() } else Modifier)
            .border(if (filled) 2.dp else 1.dp, ink.stamp.copy(alpha = if (filled) 0.95f else 0.4f), shape)
            .background(if (filled) ink.stamp.copy(alpha = 0.1f) else Color.Transparent, shape)
            .padding(horizontal = 8.dp, vertical = 1.dp),
    ) {
        Text(
            text.uppercase(), style = CpType.label.copy(letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold),
            color = ink.stamp.copy(alpha = if (filled) 1f else 0.5f), maxLines = 1,
        )
    }
}

/** A stamp's lean, the same each time for the same entry. */
private fun tilt(seed: String): Float = ((abs(seed.hashCode()) % 9) - 4) * 0.9f

/**
 * The next empty lines: write in ink (a scratch of the pen as each word ends), press a feeling on
 * as a stamp, and keep it. The place you're at is already pencilled in the margin.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Writing(vm: AppViewModel, book: Book, hand: TextStyle, pencil: TextStyle, ink: NotebookInk, startWriting: Boolean, mod: Modifier, onKept: (String) -> Unit) {
    val view = LocalView.current
    var text by remember(book.document) { mutableStateOf("") }
    var preset by remember(book.document) { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(startWriting) { if (startWriting) runCatching { delay(350); focus.requestFocus() } }
    val where = if (book.status == ReadStatus.FINISHED) "the end"
        else book.currentPage?.let { "p.$it" } ?: book.pageCount?.let { n -> "p.${Math.round(book.shownPercentage * n).toInt().coerceIn(1, n)}" } ?: "${book.shownPercent}%"
    // A stamp pressed comes down with a little bounce.
    val press = remember { Animatable(1f) }
    LaunchedEffect(preset) { if (preset != null) { press.snapTo(1.25f); press.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)) } }

    Column(mod.fillMaxWidth().animateContentSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 14.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.width(80.dp).padding(start = 26.dp, end = 4.dp)) {
                Text(where, style = pencil, maxLines = 1, modifier = Modifier.rotate(-6f))
            }
            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                preset?.let { p -> Box(Modifier.graphicsLayer { scaleX = press.value; scaleY = press.value }) { Stamp(p, ink, tilt(p), filled = true) { preset = null } } }
                Box {
                    if (text.isEmpty()) Text("How's it going? A thought, a guess at what happens next\u2026", style = hand.copy(color = ink.pencil.copy(alpha = 0.7f)))
                    BasicTextField(
                        value = text,
                        onValueChange = { v ->
                            // The pen lifting off at the end of a word.
                            if (v.length > text.length && (v.last() == ' ' || v.last() == '\n' || v.last() == '.')) Haptics.texture(view, 0.35f)
                            text = v
                        },
                        textStyle = hand,
                        cursorBrush = SolidColor(ink.ink),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        minLines = 2,
                    )
                }
            }
        }
        // The stamp pad: a feeling to press on.
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 86.dp, end = 14.dp, top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (p in Journal.PRESETS) {
                if (p == preset) continue
                Stamp(p, ink, tilt(p), filled = false) { preset = p; Haptics.stamp(view) }
            }
        }
        // Keep it: written onto the page.
        val ready = text.isNotBlank() || preset != null
        Row(Modifier.fillMaxWidth().padding(start = 86.dp, end = 14.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (ready) "Keep it on the page \u2192" else "Write, or press a stamp",
                style = hand.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold, color = if (ready) ink.stamp else ink.pencil),
                modifier = Modifier.clickable(enabled = ready) {
                    val e = Journal.add(vm.store, book.document, text.trim(), preset)
                    text = ""; preset = null
                    e?.let { onKept(it.id) }
                }.padding(vertical = 2.dp),
            )
        }
    }
}
