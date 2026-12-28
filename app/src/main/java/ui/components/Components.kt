package io.github.prithirajn.readync.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

// Compose versions of the companion app's ui.jsx / Settings.jsx building blocks.

/** A slip of paper laid on the page: flat, its corners cut unevenly, the page's grain faintly through it. */
@Composable
fun CpCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = Cp.colors
    Column(
        modifier
            .fillMaxWidth()
            .clip(CpShapes.card)
            .background(c.surface.copy(alpha = if (c.isDark) 0.86f else 0.9f))
            .border(1.dp, c.hairline, CpShapes.card)
            // Rows appearing or disappearing inside a card resize it smoothly.
            .animateContentSize(Motion.medium()),
        content = content,
    )
}

/** divide-y divide-stone-100 between card rows */
@Composable
fun RowDivider() {
    // In a Highlighter grid of cards there's nothing to divide.
    if (LocalHiGrid.current) return
    HorizontalDivider(thickness = 1.dp, color = Cp.colors.divider)
}

/** A small-caps label above a block, printed in the section's ink. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier) {
    Text(text.replaceFirstChar { it.uppercaseChar() }, style = CpType.eyebrow, color = Cp.colors.accentText, modifier = modifier)
}

/**
 * A page's title, printed in three passes: two inks slide in from either side and settle just off
 * register behind the text, like a riso print. Once, when the page first appears.
 */
@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier) {
    RegisteredText(text, CpType.pageTitle, modifier)
}

@Composable
fun RegisteredText(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier, color: Color = Cp.colors.text, replay: Any? = Unit) {
    val c = Cp.colors
    // Highlighter and Shelves: a plain title, no second and third ink.
    if (io.github.prithirajn.readync.ui.theme.Look.flat) { Text(text, style = style, color = color, modifier = modifier); return }
    val on = LocalAnimationsOn.current
    // Prints itself in again whenever [replay] changes (each time its tab comes back on screen), but
    // not when its row was only scrolled away and back (what it last printed for is saved).
    val replayKey = replay.toString()
    var printedFor by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val t = remember { androidx.compose.animation.core.Animatable(if (on && printedFor != replayKey) 0f else 1f) }
    LaunchedEffect(replay) {
        if (printedFor == replayKey) { t.snapTo(1f); return@LaunchedEffect }
        printedFor = replayKey
        if (on && t.value >= 1f) t.snapTo(0f)
        t.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.7f, stiffness = 140f))
    }
    Box(modifier) {
        Text(text, style = style, color = c.accent, modifier = Modifier.graphicsLayer {
            val k = 1f - t.value
            translationX = -(1.5f + 10f * k) * density; translationY = -(1f + 6f * k) * density
            alpha = (if (c.isDark) 0.75f else 0.55f) * t.value.coerceIn(0f, 1f)
        })
        Text(text, style = style, color = c.signalLedge, modifier = Modifier.graphicsLayer {
            val k = 1f - t.value
            translationX = (1.5f + 11f * k) * density; translationY = (1f + 7f * k) * density
            alpha = (if (c.isDark) 0.7f else 0.5f) * t.value.coerceIn(0f, 1f)
        })
        FigureText(text, style, color)
    }
}

/**
 * Big figures in the display face, drawn once more as an outline over themselves: every stroke a
 * little heavier, the hairlines most of all (at these sizes, through the grain, a 4's thin diagonal
 * used to vanish and 43 read as 13). The outline is about 2.4% of the type size.
 */
@Composable
fun FigureText(text: String, style: androidx.compose.ui.text.TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    if (io.github.prithirajn.readync.ui.theme.Look.flat) { Text(text, style = style, color = color, maxLines = maxLines, modifier = modifier); return }
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { (if (style.fontSize.isSp) style.fontSize else 40.sp).toPx() }
    Box(modifier) {
        Text(text, style = style, color = color, maxLines = maxLines)
        Text(
            text, style = style.copy(drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = px * 0.024f, join = androidx.compose.ui.graphics.StrokeJoin.Round)),
            color = color, maxLines = maxLines,
        )
    }
}

/**
 * The top of every tab, the same everywhere: a small-caps line in the tab's ink, the tab's title
 * set big in Bodoni and printed into register, and its keys together on a little tray to the right.
 * Each time the tab comes back on screen the line slides in, the title prints itself again and the
 * keys pop up one after another.
 */
@Composable
fun TabHeader(eyebrow: String?, title: String, modifier: Modifier = Modifier, actions: (@Composable RowScope.() -> Unit)? = null) {
    val c = Cp.colors
    if (io.github.prithirajn.readync.ui.theme.Look.hi) { HiTabHeader(eyebrow, title, modifier, actions); return }
    val visible = LocalTabVisible.current
    val on = LocalAnimationsOn.current
    val slide = remember { androidx.compose.animation.core.Animatable(if (on) 0f else 1f) }
    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        if (on) slide.snapTo(0f)
        slide.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.75f, stiffness = 220f))
    }
    // Narrow (a big Display or Font size, a small phone): the buttons go under the title, so the
    // title keeps the whole width instead of breaking a word a line (14 Dec: "Go / od / aft / er…").
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
    val stack = actions != null && maxWidth < 400.dp
    @Composable fun titles(m: Modifier) = Column(m) {
            // A line over the title only where it says something (a count, a date), not a tagline on every tab.
            if (eyebrow != null) Text(eyebrow.replaceFirstChar { it.uppercaseChar() }, style = CpType.eyebrow, color = c.accentText, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer { translationX = (1f - slide.value) * -24.dp.toPx(); alpha = slide.value.coerceIn(0f, 1f) })
            RegisteredText(title, CpType.pageTitle, Modifier.padding(top = 2.dp), replay = visible)
        }
    if (stack) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp)) {
        titles(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
            Row(
                Modifier
                    .graphicsLayer { val k = slide.value.coerceIn(0f, 1.1f); scaleX = 0.7f + 0.3f * k; scaleY = 0.7f + 0.3f * k; alpha = slide.value.coerceIn(0f, 1f) }
                    .clip(CpShapes.pill)
                    .background(c.surface.copy(alpha = if (c.isDark) 0.55f else 0.7f))
                    .border(1.dp, c.hairline, CpShapes.pill)
                    .padding(horizontal = 5.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions!!,
            )
        }
    } else
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp), verticalAlignment = Alignment.Bottom) {
        titles(Modifier.weight(1f))
        if (actions != null) {
            Row(
                Modifier
                    .padding(bottom = 4.dp)
                    .graphicsLayer { val k = slide.value.coerceIn(0f, 1.1f); scaleX = 0.7f + 0.3f * k; scaleY = 0.7f + 0.3f * k; alpha = slide.value.coerceIn(0f, 1f) }
                    .clip(CpShapes.pill)
                    .background(c.surface.copy(alpha = if (c.isDark) 0.55f else 0.7f))
                    .border(1.dp, c.hairline, CpShapes.pill)
                    .padding(horizontal = 5.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
    }
}

/**
 * One line of text that comes down in size until it fits the width it has (to [minSize] at least),
 * instead of being cut ("Trac…", "LIBRAR"): tab names at large Font and Display sizes.
 */
@Composable
fun FitText(text: String, style: androidx.compose.ui.text.TextStyle, color: Color, modifier: Modifier = Modifier, minSize: Float = 8f, align: Alignment = Alignment.Center) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier, contentAlignment = align) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val d = androidx.compose.ui.platform.LocalDensity.current
        val room = constraints.maxWidth
        val fitted = remember(text, style, room, d.density, d.fontScale) {
            var st = style
            var guard = 0
            while (guard++ < 20 && room > 0 && measurer.measure(text, st, maxLines = 1, softWrap = false).size.width > room && st.fontSize.value > minSize) {
                st = st.copy(fontSize = (st.fontSize.value * 0.92f).sp, letterSpacing = if (st.letterSpacing.isSp) (st.letterSpacing.value * 0.9f).sp else st.letterSpacing)
            }
            st
        }
        Text(text, style = fitted, color = color, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/**
 * The Highlighter look's tab top: a quiet line (a count, a date) with the tab's buttons beside it,
 * and the tab's name handwritten over a stroke of its marker colour.
 */
@Composable
private fun HiTabHeader(eyebrow: String?, title: String, modifier: Modifier, actions: (@Composable RowScope.() -> Unit)?) {
    val c = Cp.colors
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 22.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                eyebrow?.replaceFirstChar { it.uppercaseChar() } ?: "", style = CpType.small.copy(fontSize = 13.sp), color = c.quiet,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (actions != null) Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        // The title is there from the start; the marker is drawn across it as the tab comes into view.
        HiMarkedTitle(title, c.accent, Modifier.padding(start = 4.dp, top = 2.dp))
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    // Highlighter: marked as you arrive.
    if (io.github.prithirajn.readync.ui.theme.Look.hi) Text(text, style = CpType.section, color = Cp.colors.text, modifier = modifier.padding(top = 32.dp).hiMarker(Cp.colors.accent.copy(alpha = 0.35f)))
    else Text(text, style = CpType.section, color = Cp.colors.text, modifier = modifier.padding(top = 32.dp))
}

@Composable
fun LucideIcon(res: Int, modifier: Modifier = Modifier.size(16.dp), tint: Color = Cp.colors.quiet) {
    Icon(painterResource(res), contentDescription = null, modifier = modifier, tint = tint)
}

/** A book's progress: a bar of ink growing to the place, in the colour of its cover when [coverUrl] is given. */
@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier, fillIn: Boolean = false, coverUrl: String? = null) {
    SegmentBar(fraction, modifier, height = 6.dp, on = if (coverUrl != null) rememberBookInk(coverUrl) else Cp.colors.wall)
}

/**
 * A hardware slide switch: a recessed track, and a knob that slides across with a click. When
 * it's on, the knob is the signal orange and glows (with a brief flare as it turns on).
 */
@Composable
fun CpToggle(checked: Boolean, onChange: (Boolean) -> Unit, label: String, enabled: Boolean = true) {
    val c = Cp.colors
    val view = androidx.compose.ui.platform.LocalView.current
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    // Held down, the knob stretches toward where it's about to go, like a drop of something.
    val stretch by animateDpAsState(if (pressed && enabled) 6.dp else 0.dp, androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 800f), label = "knobStretch")
    // Off: an empty outline with a small hollow-looking knob at rest on the left. On: the track
    // inks in the section's colour over its second ink, and the knob grows dark and solid.
    val on by animateFloatAsState(if (checked) 1f else 0f, Motion.bouncy(), label = "toggle")
    val track by animateColorAsState(if (checked) c.accent else c.accent.copy(alpha = 0f), Motion.medium(), label = "track")
    val knobColor by animateColorAsState(if (checked) c.onAccent else c.quiet, Motion.medium(), label = "knob")
    // Switched on, a ring of ink pops out from the knob and fades.
    val flare = remember { androidx.compose.animation.core.Animatable(if (checked) 1f else 0f) }
    LaunchedEffect(checked) {
        if (checked) { flare.snapTo(2.2f); flare.animateTo(1f, tween(650)) } else flare.animateTo(0f, tween(200))
    }
    Box(
        Modifier
            .size(width = 50.dp, height = 30.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .drawBehind {
                val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2f)
                if (on > 0.01f) drawRoundRect(c.signalLedge.copy(alpha = on.coerceIn(0f, 1f)), topLeft = androidx.compose.ui.geometry.Offset(2.dp.toPx(), 2.5.dp.toPx()), size = size, cornerRadius = r)
            }
            .clip(CpShapes.pill)
            .clickable(source, indication = null, enabled = enabled, role = Role.Switch, onClickLabel = label) {
                Haptics.toggle(view, !checked)
                onChange(!checked)
            }
            .background(track)
            .drawBehind {
                val a = (1f - on).coerceIn(0f, 1f)
                if (a > 0.01f) drawRoundRect(c.textMid.copy(alpha = 0.5f * a), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val knobSize = 14.dp + 8.dp * on.coerceIn(0f, 1.1f)
        Box(
            Modifier
                .offset(x = 5.dp + (50.dp - 10.dp - 22.dp) * on + (if (checked) -stretch else 0.dp) + (22.dp - knobSize) / 2)
                .size(width = knobSize + stretch, height = knobSize)
                .drawBehind {
                    val f = flare.value
                    if (f > 1.01f) drawCircle(c.accent.copy(alpha = ((f - 1f) / 1.2f).coerceIn(0f, 1f)), radius = size.minDimension * (0.5f + 0.5f * (2.2f - f)), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                }
                .clip(CpShapes.pill)
                .background(knobColor)
        )
    }
}

/** A big key: the signal orange when [filled], a light key otherwise (red writing for [danger]). */
@Composable
fun BigButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    danger: Boolean = false,
    busy: Boolean = false,
    enabled: Boolean = true,
    /** Overrides [filled] and [danger]: the dark ink key, say. */
    look: KeyKind? = null,
) {
    val kind = when {
        look != null -> look
        filled && !danger -> KeyKind.SIGNAL
        danger -> KeyKind.DANGER
        else -> KeyKind.PLAIN
    }
    val fg = keyText(kind)
    // Highlighter: every text button is a pill, big ones 48 high (small ones 40), the same type.
    val hi = io.github.prithirajn.readync.ui.theme.Look.hi
    Key(onClick, modifier.fillMaxWidth().height(if (hi) 48.dp else 52.dp), kind = kind, shape = if (hi) CpShapes.pill else CpShapes.control, enabled = enabled && !busy, label = text) {
        Crossfade(busy, animationSpec = Motion.fast(), label = "busy") { working ->
            if (working) {
                CircularProgressIndicator(Modifier.size(18.dp), color = fg, strokeWidth = 2.dp)
            } else {
                Text(text, style = CpType.bodyStrong, color = fg)
            }
        }
    }
}

/** A small key: a light one, the orange signal key when not [outlined], or red writing for [danger]. */
@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, danger: Boolean = false, outlined: Boolean = true) {
    val kind = when {
        danger -> KeyKind.DANGER
        !outlined -> KeyKind.SIGNAL
        else -> KeyKind.PLAIN
    }
    Key(onClick, modifier.height(if (io.github.prithirajn.readync.ui.theme.Look.hi) 40.dp else 38.dp), kind = kind, shape = CpShapes.pill, ledge = 2.dp, label = text) {
        Text(
            text,
            style = CpType.bodyStrong,
            color = keyText(kind),
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 15.dp),
        )
    }
}

/** A small round key with an icon (sync now, settings, matches): sinks with a click. */
@Composable
fun IconCircleButton(res: Int, label: String, onClick: () -> Unit, busy: Boolean = false, tint: Color = Cp.colors.textMid) {
    // An icon alone says nothing to a screen reader, and little to someone new: its name is read out,
    // and a long press shows it.
    val toasts = LocalToasts.current
    Key(
        onClick,
        Modifier.size(width = if (io.github.prithirajn.readync.ui.theme.Look.hi) 40.dp else 38.dp, height = 40.dp).semantics { contentDescription = label },
        shape = CircleShape, ledge = 2.dp, enabled = !busy, label = label,
        onLongClick = toasts?.let { vm -> { vm.notify(label) } },
    ) {
        // The sync ribbon moves its arrows while busy; any other icon turns.
        if (res == io.github.prithirajn.readync.R.drawable.ic_ribbon_sync) SyncRibbon(18.dp, if (busy) Cp.colors.accent else tint, moving = busy)
        else if (busy) SpinningIcon(res, 16.dp, Cp.colors.accent)
        else LucideIcon(res, Modifier.size(17.dp), tint)
    }
}

/** Small rounded-full stone-100 chip (e.g. "Beta"). */
@Composable
fun Chip(text: String, color: Color = Cp.colors.quiet, background: Color = Cp.colors.divider) {
    Text(
        text,
        style = CpType.chip,
        color = color,
        modifier = Modifier
            .clip(CpShapes.pill)
            .background(background)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** A label/control row inside a card: px-4 py-3 text-sm font-medium. */
@Composable
fun SettingRow(label: String, modifier: Modifier = Modifier, control: @Composable RowScope.() -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = CpType.label, color = Cp.colors.text, modifier = Modifier.weight(1f))
        control()
    }
}

/** The companion app's select: h-9 rounded-lg stone-50 field with a ring, as a dropdown. */
@Composable
fun <T> CpSelect(
    value: T,
    options: List<T>,
    label: (T) -> String,
    onChange: (T) -> Unit,
    enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    val c = Cp.colors
    val view = androidx.compose.ui.platform.LocalView.current
    val flip by androidx.compose.animation.core.animateFloatAsState(if (open) 90f else -90f, Motion.bouncy(), label = "selectFlip")
    Box {
        Key({ open = true }, Modifier.height(40.dp), shape = CpShapes.field, ledge = 2.dp, enabled = enabled) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                androidx.compose.animation.AnimatedContent(label(value), transitionSpec = {
                    (androidx.compose.animation.slideInVertically { it / 2 } + androidx.compose.animation.fadeIn()) togetherWith (androidx.compose.animation.slideOutVertically { -it / 2 } + androidx.compose.animation.fadeOut())
                }, label = "selectValue") { t -> Text(t, style = CpType.body, color = if (enabled) c.text else c.faint) }
                LucideIcon(io.github.prithirajn.readync.R.drawable.lucide_chevron_left, Modifier.size(14.dp).rotate(flip), if (open) c.accentText else c.quiet)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.surface, shape = CpShapes.card) {
            for (o in options) {
                val chosen = o == value
                DropdownMenuItem(
                    text = { Text(label(o), style = if (chosen) CpType.bodyStrong else CpType.body, color = if (chosen) c.accentText else c.text) },
                    leadingIcon = { Led(chosen, size = 6.dp) },
                    onClick = { Haptics.tick(view); open = false; onChange(o) },
                )
            }
        }
    }
}

/** A labelled text field in the companion app's style: rounded-2xl surface with a ring. */
@Composable
fun CpTextField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    placeholder: String = "",
    password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    mono: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    readOnly: Boolean = false,
    fieldModifier: Modifier = Modifier,
) {
    val c = Cp.colors
    val focus = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by focus.collectIsFocusedAsState()
    val ring by animateColorAsState(if (focused) c.accent else c.hairline, Motion.medium(), label = "fieldRing")
    val glow by androidx.compose.animation.core.animateFloatAsState(if (focused) 1f else 0f, Motion.springy(), label = "fieldGlow")
    val labelColor by animateColorAsState(if (focused) c.accentText else c.textMid, Motion.medium(), label = "fieldLabel")
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = CpType.label, color = labelColor)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(50.dp)
                // A soft orange glow grows around the well while you type in it.
                .drawBehind {
                    if (glow > 0f) drawRoundRect(c.accent.copy(alpha = 0.22f * glow), topLeft = androidx.compose.ui.geometry.Offset(-4.dp.toPx() * glow, -4.dp.toPx() * glow),
                        size = androidx.compose.ui.geometry.Size(size.width + 8.dp.toPx() * glow, size.height + 8.dp.toPx() * glow), cornerRadius = androidx.compose.ui.geometry.CornerRadius(20.dp.toPx()))
                }
                .clip(CpShapes.control)
                .background(c.field)
                // Set into the surface: a shade along the top inside edge.
                .drawBehind { drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = if (c.isDark) 0.3f else 0.06f), Color.Transparent), endY = 6.dp.toPx())) }
                .border(if (focused) 1.5.dp else 1.dp, ring, CpShapes.control)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            val style: TextStyle = CpType.body.copy(
                color = c.text,
                fontFamily = if (mono) androidx.compose.ui.text.font.FontFamily.Monospace else CpType.body.fontFamily,
            )
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(placeholder, style = style.copy(color = c.faint))
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = style,
                cursorBrush = SolidColor(c.accent),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (password) KeyboardType.Password else keyboard,
                    autoCorrectEnabled = false,
                ),
                interactionSource = focus,
                readOnly = readOnly,
                modifier = fieldModifier.fillMaxWidth().padding(end = if (trailing != null) 40.dp else 0.dp),
            )
            trailing?.let { Box(Modifier.align(Alignment.CenterEnd)) { it() } }
        }
    }
}

/** A service's colour, the same every time (its badge, its light). */
fun serviceColor(name: String): Color = when (name.lowercase().substringBefore(' ')) {
    "hardcover" -> Color(0xFF5B4BE0)
    "goodreads" -> Color(0xFF5A4632)
    "storygraph" -> Color(0xFF1F8A8A)
    "fable" -> Color(0xFF9BC53D)
    "pagebound" -> Color(0xFFE0703B)
    "seekquel" -> Color(0xFF9A3D2A)
    "librarything" -> Color(0xFF8B5E34)
    "readwise" -> Color(0xFFC9A227)
    "notion" -> Color(0xFF6E6E6B)
    "obsidian" -> Color(0xFF7C3AED)
    "bookfusion" -> Color(0xFF2E6FD8)
    "audiobookshelf" -> Color(0xFFB38A2E)
    "jellyfin" -> Color(0xFF8E5BE0)
    "emby" -> Color(0xFF52B54B)
    "bookorbit" -> Color(0xFF3A3A3A)
    "spotify" -> Color(0xFF1DB954)
    "readest" -> Color(0xFFD9822B)
    "embertale" -> Color(0xFFD4264A)
    "literal" -> Color(0xFF7A7A7A)
    "bookwyrm" -> Color(0xFF3D7CC9)
    "openlibrary", "open" -> Color(0xFF0376B8)
    "kavita" -> Color(0xFF4AC694)
    "komga" -> Color(0xFF005ED3)
    "booklore" -> Color(0xFF2F8F83)
    "calibre-web", "calibreweb" -> Color(0xFF8A5A2B)
    "kitsu" -> Color(0xFFF75239)
    "stump" -> Color(0xFFC0563B)
    "storyteller" -> Color(0xFFE0663A)
    "kobo" -> Color(0xFF0E5FA8)
    "pocketbook" -> Color(0xFFE2001A)
    "plex" -> Color(0xFFE5A00D)
    "storytel" -> Color(0xFFFF5C28)
    "googlebooks" -> Color(0xFF4285F4)
    "micro.blog" -> Color(0xFF3B7DD8)
    "kindle" -> Color(0xFF1F7FA6)
    "libby" -> Color(0xFFB0285A)
    "audible" -> Color(0xFFE88A12)
    "hoopla" -> Color(0xFF1B8FD1)
    "everand" -> Color(0xFF1E7B85)
    "mihon" -> Color(0xFF3D6FD8)
    "anilist" -> Color(0xFF0B8FD9)
    "myanimelist" -> Color(0xFF2E51A2)
    "mangaupdates" -> Color(0xFFD9542B)
    "mangadex" -> Color(0xFFFF6740)
    // ARC and web novel sites, each its own source (25 Dec).
    "netgalley" -> Color(0xFF6BA539)
    "edelweiss+", "edelweiss" -> Color(0xFF2E7D9A)
    "booksirens" -> Color(0xFF6A3FA0)
    "booksprout" -> Color(0xFF3FA66B)
    "royal" -> Color(0xFF2C5C8A)
    "scribble" -> Color(0xFF3A6FD0)
    "ao3" -> Color(0xFF990000)
    "wattpad" -> Color(0xFFFF500A)
    "novel" -> Color(0xFF2D7DD2)
    else -> {
        val h = (name.hashCode() and 0x7fffffff) % 360
        Color.hsl(h.toFloat(), 0.45f, 0.45f)
    }
}

/**
 * A service's badge, printed like a stamp: a block of its own colour with lopsided corners and its
 * initial in black Bodoni.
 */
@Composable
fun ServiceTile(name: String, size: Dp = 36.dp, muted: Boolean = false) {
    val c = Cp.colors
    // The service's own app icon, when it has one here: faded to grey while paused.
    serviceLogo(name)?.let { res ->
        val fade by androidx.compose.animation.core.animateFloatAsState(if (muted) 1f else 0f, Motion.medium(), label = "logoFade")
        val matrix = androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(1f - fade) }
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(res), contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(matrix),
            alpha = 1f - 0.5f * fade,
            // On the dark page a dark logo faded to grey all but vanished (Hardcover, Fable): a pale card behind it there.
            modifier = Modifier.size(size).clip(serviceTileShape(size)).then(if (c.isDark) Modifier.background(Color(0xFFD9D2C7).copy(alpha = 0.55f * fade)) else Modifier),
        )
        return
    }
    // A paused service's stamp is printed faded into the paper (solid, so nothing shows through).
    val col by animateColorAsState(if (muted) androidx.compose.ui.graphics.lerp(serviceColor(name), c.track, 0.7f) else serviceColor(name), Motion.medium(), label = "tile")
    val ink by animateColorAsState(if (muted) c.quiet else Color.White, Motion.medium(), label = "tileInk")
    val shape = serviceTileShape(size)
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .background(col),
        contentAlignment = Alignment.Center,
    ) {
        val mark = TILE_MARKS[name.lowercase()] ?: name.take(1).uppercase()
        Text(
            mark,
            fontFamily = io.github.prithirajn.readync.ui.theme.Display, fontWeight = androidx.compose.ui.text.font.FontWeight.Black,
            fontSize = (size.value * (if (mark.length >= 3) 0.34f else if (mark.length == 2) 0.42f else 0.58f)).sp, lineHeight = (size.value * 0.6f).sp, color = ink,
        )
    }
}

/** Sites known by their initials, for their tile when there's no icon here (one letter would mix up NetGalley and Novel Updates). */
private val TILE_MARKS = mapOf(
    "netgalley" to "NG", "edelweiss+" to "E+", "booksirens" to "BS", "booksprout" to "Bs",
    "royal road" to "RR", "scribble hub" to "SH", "ao3" to "AO3", "wattpad" to "W", "novel updates" to "NU",
)

/**
 * A list printed on the page instead of boxed in a card: a firm rule above, fine rules between
 * its rows (the rows' own dividers) and a light rule to close it.
 */
@Composable
fun RisoList(modifier: Modifier = Modifier, gridInHi: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val c = Cp.colors
    // Highlighter, where asked: the rows as a grid of cards (Sources, matching Trackers).
    if (gridInHi && io.github.prithirajn.readync.ui.theme.Look.hi) {
        Column(modifier.fillMaxWidth()) { HiGridList(this, content) }
        return
    }
    val hi = io.github.prithirajn.readync.ui.theme.Look.flat
    // Highlighter: the list sits in a soft card (its rows' own fine dividers inside), like the
    // rest of its pages, instead of rules printed across the page.
    if (io.github.prithirajn.readync.ui.theme.Look.hi) {
        Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Cp.colors.surface).animateContentSize(Motion.medium())) { content() }
        return
    }
    Column(modifier.fillMaxWidth().animateContentSize(Motion.medium())) {
        // Highlighter: only fine rules, no firm printed rule.
        Box(Modifier.fillMaxWidth().height(if (hi) 1.dp else 1.5.dp).background(if (hi) c.divider else c.text.copy(alpha = 0.55f)))
        content()
        Box(Modifier.fillMaxWidth().height(1.dp).background(if (hi) c.divider else c.text.copy(alpha = 0.18f)))
    }
}

@Composable
fun Quiet(text: String, modifier: Modifier = Modifier, color: Color = Cp.colors.quiet, maxLines: Int = Int.MAX_VALUE) {
    Text(text, style = CpType.small, color = color, modifier = modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
fun VSpace(h: Int) = Spacer(Modifier.height(h.dp))

@Composable
fun HSpace(w: Int) = Spacer(Modifier.width(w.dp))

/** A service tile's cut: so a ring drawn around one (stacked tiles) follows its corners. */
internal fun serviceTileShape(size: androidx.compose.ui.unit.Dp) =
    RoundedCornerShape(topStart = size * 0.36f, topEnd = size * 0.14f, bottomEnd = size * 0.36f, bottomStart = size * 0.14f)

/** Keeps a word with an apostrophe in it (Cookbook's, Anarchist’s) on one line: a word joiner after the apostrophe. */
fun String.wholeWords(): String = replace(Regex("([’'])(?=\\p{L})"), "$1\u2060")

/** The app icon for a service, by its name as shown ("Google Books", "Moon+ Reader", "KOSync server"…), or null. */
fun serviceLogo(name: String): Int? {
    val key = name.lowercase().let { n ->
        when {
            "kindle" in n -> "kindle"
            "kosync" in n || "koreader" in n -> "koreader"
            "moon" in n -> "moonreader"
            "readwise reader" in n -> "readwisereader"
            "readwise books" in n -> "readwisebooks"
            "readwise" in n -> "readwise"
            "crosspoint" in n -> "crosspoint"
            "manga & comics" in n -> "mihon"
            "grimmory" in n || "booklore" in n -> "grimmory"
            "calibre" in n -> "calibreweb"
            "pocketbook" in n -> "pocketbook"
            "kobo" in n -> "kobo"
            else -> n.filter { it.isLetterOrDigit() }
        }
    }
    // A pro edition's own network (Instagram): its mark comes with it, not from the shared code.
    return LOGOS[key] ?: ProPosts.networks.firstOrNull { it.id == key }?.logo
}

// Each service's own app icon (from its app store listing or project), in res/drawable-nodpi.
private val LOGOS = mapOf(
    // ARC and web novel sites: each site's own icon from its website (25 Dec). AO3 and Wattpad drawn from Simple Icons' vector marks (CC0); Scribble Hub keeps its initials (only a 16px icon).
    "netgalley" to io.github.prithirajn.readync.R.drawable.svc_netgalley,
    "ao3" to io.github.prithirajn.readync.R.drawable.svc_ao3,
    "bookfunnel" to io.github.prithirajn.readync.R.drawable.svc_bookfunnel,
    "edelweiss" to io.github.prithirajn.readync.R.drawable.svc_edelweiss,
    "booksirens" to io.github.prithirajn.readync.R.drawable.svc_booksirens,
    "booksprout" to io.github.prithirajn.readync.R.drawable.svc_booksprout,
    "royalroad" to io.github.prithirajn.readync.R.drawable.svc_royalroad,
    "wattpad" to io.github.prithirajn.readync.R.drawable.svc_wattpad,
    "novelupdates" to io.github.prithirajn.readync.R.drawable.svc_novelupdates,
    "anilist" to io.github.prithirajn.readync.R.drawable.svc_anilist,
    "ankidroid" to io.github.prithirajn.readync.R.drawable.svc_ankidroid,
    "discord" to io.github.prithirajn.readync.R.drawable.svc_discord,
    "emby" to io.github.prithirajn.readync.R.drawable.svc_emby,
    "googledocs" to io.github.prithirajn.readync.R.drawable.svc_googledocs,
    "logseq" to io.github.prithirajn.readync.R.drawable.svc_logseq,
    "mem" to io.github.prithirajn.readync.R.drawable.svc_mem,
    "readwisereader" to io.github.prithirajn.readync.R.drawable.svc_readwisereader,
    "readwisebooks" to io.github.prithirajn.readync.R.drawable.svc_readwisebooks,
    "storyteller" to io.github.prithirajn.readync.R.drawable.svc_storyteller,
    "reflect" to io.github.prithirajn.readync.R.drawable.svc_reflect,
    "roam" to io.github.prithirajn.readync.R.drawable.svc_roam,
    "screvi" to io.github.prithirajn.readync.R.drawable.svc_screvi,
    "tana" to io.github.prithirajn.readync.R.drawable.svc_tana,
    "telegram" to io.github.prithirajn.readync.R.drawable.svc_telegram,
    "webhook" to io.github.prithirajn.readync.R.drawable.svc_webhook,
    "zotero" to io.github.prithirajn.readync.R.drawable.svc_zotero,
    "audible" to io.github.prithirajn.readync.R.drawable.svc_audible,
    "audiobookshelf" to io.github.prithirajn.readync.R.drawable.svc_audiobookshelf,
    "bluesky" to io.github.prithirajn.readync.R.drawable.svc_bluesky,
    "bookfusion" to io.github.prithirajn.readync.R.drawable.svc_bookfusion,
    "bookorbit" to io.github.prithirajn.readync.R.drawable.svc_bookorbit,
    "bookwyrm" to io.github.prithirajn.readync.R.drawable.svc_bookwyrm,
    "calibreweb" to io.github.prithirajn.readync.R.drawable.svc_calibreweb,
    "crosspoint" to io.github.prithirajn.readync.R.drawable.svc_crosspoint,
    "everand" to io.github.prithirajn.readync.R.drawable.svc_everand,
    "fable" to io.github.prithirajn.readync.R.drawable.svc_fable,
    "goodreads" to io.github.prithirajn.readync.R.drawable.svc_goodreads,
    "googlebooks" to io.github.prithirajn.readync.R.drawable.svc_googlebooks,
    "grimmory" to io.github.prithirajn.readync.R.drawable.svc_grimmory,
    "hardcover" to io.github.prithirajn.readync.R.drawable.svc_hardcover,
    "hoopla" to io.github.prithirajn.readync.R.drawable.svc_hoopla,
    "jellyfin" to io.github.prithirajn.readync.R.drawable.svc_jellyfin,
    "kavita" to io.github.prithirajn.readync.R.drawable.svc_kavita,
    "kindle" to io.github.prithirajn.readync.R.drawable.svc_kindle,
    "kitsu" to io.github.prithirajn.readync.R.drawable.svc_kitsu,
    "kobo" to io.github.prithirajn.readync.R.drawable.svc_kobo,
    "komga" to io.github.prithirajn.readync.R.drawable.svc_komga,
    "koreader" to io.github.prithirajn.readync.R.drawable.svc_koreader,
    "libby" to io.github.prithirajn.readync.R.drawable.svc_libby,
    "librera" to io.github.prithirajn.readync.R.drawable.svc_librera,
    "librarything" to io.github.prithirajn.readync.R.drawable.svc_librarything,
    "literal" to io.github.prithirajn.readync.R.drawable.svc_literal,
    "mangadex" to io.github.prithirajn.readync.R.drawable.svc_mangadex,
    "mangaupdates" to io.github.prithirajn.readync.R.drawable.svc_mangaupdates,
    "microblog" to io.github.prithirajn.readync.R.drawable.svc_microblog,
    "neodb" to io.github.prithirajn.readync.R.drawable.svc_neodb,
    "popfeed" to io.github.prithirajn.readync.R.drawable.svc_popfeed,
    "understory" to io.github.prithirajn.readync.R.drawable.svc_understory,
    "oku" to io.github.prithirajn.readync.R.drawable.svc_oku,
    "mastodon" to io.github.prithirajn.readync.R.drawable.svc_mastodon,
    "mihon" to io.github.prithirajn.readync.R.drawable.svc_mihon,
    "moonreader" to io.github.prithirajn.readync.R.drawable.svc_moonreader,
    "myanimelist" to io.github.prithirajn.readync.R.drawable.svc_myanimelist,
    "notion" to io.github.prithirajn.readync.R.drawable.svc_notion,
    "obsidian" to io.github.prithirajn.readync.R.drawable.svc_obsidian,
    "openlibrary" to io.github.prithirajn.readync.R.drawable.svc_openlibrary,
    "pagebound" to io.github.prithirajn.readync.R.drawable.svc_pagebound,
    "plex" to io.github.prithirajn.readync.R.drawable.svc_plex,
    "pocketbook" to io.github.prithirajn.readync.R.drawable.svc_pocketbook,
    "readest" to io.github.prithirajn.readync.R.drawable.svc_readest,
    "embertale" to io.github.prithirajn.readync.R.drawable.svc_embertale,
    "readwise" to io.github.prithirajn.readync.R.drawable.svc_readwise,
    "seekquel" to io.github.prithirajn.readync.R.drawable.svc_seekquel,
    "spotify" to io.github.prithirajn.readync.R.drawable.svc_spotify,
    "storytel" to io.github.prithirajn.readync.R.drawable.svc_storytel,
    "storygraph" to io.github.prithirajn.readync.R.drawable.svc_storygraph,
    // The posting and highlight places on Sync › Sharing: their marks (Simple Icons, CC0) on their colours.
    "stump" to io.github.prithirajn.readync.R.drawable.svc_stump,
    "threads" to io.github.prithirajn.readync.R.drawable.svc_threads,
    "x" to io.github.prithirajn.readync.R.drawable.svc_x,
)
