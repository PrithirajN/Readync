package io.github.prithirajn.readync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.data.SffFeedItem
import io.github.prithirajn.readync.data.SffRead
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.SffSources
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import io.github.prithirajn.readync.ui.theme.Lora

/**
 * Saved: a line of how you read (saved, read this week, minutes), the stories you kept for later
 * (each can go), what you've read lately by day, then the news settings: big-news alerts, where
 * the news comes from (and the outlets you've hidden), and the social accounts you follow.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SffSaved(
    vm: AppViewModel,
    state: Snapshot,
    onOpenRead: (SffRead) -> Unit,
    onOpenItem: (SffFeedItem) -> Unit,
) {
    val c = Cp.colors
    val sky = state.sffSky
    val history = sky.history.filter { it.seconds >= 10 }
    val nowSec = System.currentTimeMillis() / 1000
    val week = history.filter { nowSec - it.at < 7 * 86400 }
    Column(Modifier.padding(bottom = 12.dp)) {
        // How you read the news.
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("${sky.saved.size}", "saved", Modifier.weight(1f))
            StatTile("${week.size}", "read this week", Modifier.weight(1f))
            StatTile("${week.sumOf { it.seconds } / 60}", "minutes reading", Modifier.weight(1f))
        }

        SectionHead("Saved for later", note = sky.saved.size.takeIf { it > 0 }?.toString())
        if (sky.saved.isEmpty()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                CpCard {
                    Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(c.accentTint), contentAlignment = Alignment.Center) {
                            LucideIcon(io.github.prithirajn.readync.R.drawable.lucide_bookmark, Modifier.size(18.dp), c.accentText)
                        }
                        HSpace(14)
                        Column(Modifier.weight(1f)) {
                            Text("Nothing saved yet", style = CpType.bodyStrong, color = c.text)
                            Quiet("Tap the bookmark in the reader, or Save in a story's ⋯ menu, and it waits here.")
                        }
                    }
                }
            }
        } else {
            for (item in sky.saved.take(40)) {
                ItemRow(
                    item.aiHeadline ?: item.title,
                    listOfNotNull(item.source.substringBefore(" ·"), item.publishedAt.takeIf { it > 0 }?.let { ago(it * 1000) }).joinToString("  ·  "),
                    item.coverUrl,
                    onRemove = { vm.sffSave(item) },
                ) { onOpenItem(item) }
            }
        }

        if (history.isNotEmpty()) {
            SectionHead("Read lately", note = "${history.size}")
            val today = java.time.LocalDate.now()
            var lastDay: String? = null
            for (h in history.take(24)) {
                val d = java.time.Instant.ofEpochSecond(h.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                val day = when { d == today -> "Today"; d == today.minusDays(1) -> "Yesterday"; d.isAfter(today.minusDays(7)) -> "This week"; else -> "Earlier" }
                if (day != lastDay) {
                    lastDay = day
                    Text(day.uppercase(), style = CpType.small.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp), color = c.faint, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp))
                }
                ItemRow(h.title, "${h.source.substringBefore(" ·")}  ·  ${(h.seconds / 60).coerceAtLeast(1)} min read", h.coverUrl) { onOpenRead(h) }
            }
        }

        SectionHead("News settings")
        Column(Modifier.padding(horizontal = 16.dp)) {
            CpCard {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    LucideIcon(io.github.prithirajn.readync.R.drawable.lucide_bell, Modifier.size(18.dp), c.accentText)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text("Big news about your series and authors", style = CpType.bodyStrong, color = c.text)
                        Quiet("Three a day at most, never spoilers.", color = c.faint)
                    }
                    CpToggle(sky.bigNews, { vm.sffAlerts(bigNews = it) }, "Big news alerts")
                }
            }
            VSpace(10)
            Sources(vm, state)
            VSpace(10)
            SocialFollowCard(vm = vm, followed = state.settings.sffSocials)
        }
    }
}

/** A number and what it counts, on a small card. */
@Composable
private fun StatTile(value: String, label: String, modifier: Modifier) {
    val c = Cp.colors
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(c.surface).padding(horizontal = 12.dp, vertical = 12.dp)) {
        Text(value, fontFamily = Lora, fontWeight = FontWeight.Bold, fontSize = 24.sp, color = c.text)
        Text(label, style = CpType.small, color = c.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A story you kept or read: headline and where it's from on the left, its picture on the right, and (saved ones) a way to let it go. */
@Composable
private fun ItemRow(title: String, sub: String, cover: String?, onRemove: (() -> Unit)? = null, onTap: () -> Unit) {
    val c = Cp.colors
    val pic = if (cover.isNullOrBlank()) Picture.None else rememberPicture(cover)
    Column(
        Modifier.fillMaxWidth().bouncyClickable(RoundedCornerShape(0.dp), pressedScale = 0.99f, onClickLabel = "Read") { onTap() }.padding(start = 16.dp, end = 10.dp),
    ) {
        Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontFamily = Lora, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 21.sp, color = c.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                VSpace(4)
                Text(sub, style = CpType.small, color = c.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (pic != Picture.None) {
                HSpace(12)
                StoryImage(cover, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)), picture = pic)
            }
            if (onRemove != null) {
                HSpace(4)
                Box(Modifier.size(36.dp).clip(CircleShape).bouncyClickable(CircleShape, pressedScale = 0.9f, onClickLabel = "Remove from Saved") { onRemove() }, contentAlignment = Alignment.Center) {
                    LucideIcon(io.github.prithirajn.readync.R.drawable.lucide_x, Modifier.size(15.dp), c.quiet)
                }
            } else HSpace(6)
        }
        Box(Modifier.padding(end = 6.dp).fillMaxWidth().height(1.dp).background(c.divider))
    }
}

/** Where the news comes from, how each source is doing, and the ones you've hidden. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Sources(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    var open by remember { mutableStateOf(false) }
    val sky = state.sffSky
    val names = SffSources.newsFeeds.map { it.name } + SffSources.subreddits.map { "r/${it.first}" }
    val ok = names.count { (sky.health[it]?.okAt ?: 0L) > 0 && (sky.health[it]?.okAt ?: 0L) >= (sky.health[it]?.failAt ?: 0L) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sources", style = CpType.bodyStrong, color = c.text)
                    Quiet("$ok of ${names.size} outlets answering, plus your social accounts, BookTube and your own series.")
                }
                PillButton(if (open) "Hide" else "Show", { open = !open })
            }
            if (sky.blockedSources.isNotEmpty()) {
                VSpace(10)
                Text("Hidden (tap to show again)", style = CpType.small, color = c.quiet)
                VSpace(6)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (b in sky.blockedSources) {
                        Box(Modifier.bouncyClickable(CpShapes.pill, pressedScale = 0.94f, onClickLabel = "Show $b") { vm.sffBlockSource(b) }) { Chip("$b ✕", color = c.accentText, background = c.accentTint) }
                    }
                }
            }
            if (open) {
                VSpace(10)
                for (n in names) {
                    val h = sky.health[n]
                    val status = when {
                        h == null -> "not tried yet"
                        h.okAt >= h.failAt && h.okAt > 0 -> "${h.items} stories · ${ago(h.okAt * 1000)}"
                        else -> "not answering (${ago(h.failAt * 1000)})"
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (h != null && h.okAt >= h.failAt && h.okAt > 0) c.good else if (h == null) c.faint else c.warn))
                        HSpace(8)
                        Text(n, style = CpType.small, color = if (n in sky.blockedSources) c.faint else c.text, modifier = Modifier.weight(1f))
                        Text(status, style = CpType.small, color = c.quiet)
                    }
                }
            }
        }
    }
}
