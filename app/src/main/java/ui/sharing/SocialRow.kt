package io.github.prithirajn.readync.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * "Post to…" (22 Dec, his ask: a collapsible button that opens to every social we support): one
 * outlined button under Share; opened, a tile for each network, its own icon and name. Each hands the
 * picture to that app (the words copied too); without the app, its web page with the words where it
 * has one. Threads, X, Bluesky and Mastodon in every edition; pro adds its own (Instagram).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SocialRow(context: Context, bmp: Bitmap?, text: String, xText: String = text, onSaid: (String) -> Unit) {
    val c = Cp.colors
    var open by remember { mutableStateOf(false) }
    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, label = "socialOpen")
    Key({ open = !open }, Modifier.fillMaxWidth().padding(top = 0.dp), kind = KeyKind.PLAIN, shape = io.github.prithirajn.readync.ui.theme.CpShapes.pill, label = "Post to a social app") {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Post to\u2026", style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
            Text(SOCIALS.joinToString(" \u00B7 ") { it.first } + ProPosts.networks.joinToString("") { " \u00B7 " + it.name }, style = CpType.small, color = c.faint, maxLines = 1)
            androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
            Icon(painterResource(R.drawable.lucide_chevron_right), null, tint = c.textMid, modifier = Modifier.rotate(90f + turn))
        }
    }
    AnimatedVisibility(open) {
        FlowRow(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((name, _) in SOCIALS) SocialTile(name) { bmp?.let { onSaid(post(context, name, it, if (name == "X") xText else text)) } }
            for (n in ProPosts.networks) SocialTile(n.name) {
                bmp?.let { b ->
                    val ok = runCatching { ProPosts.sharePicture(context, n.id, QuoteCard.cacheUri(context, b), text) }.getOrDefault(false)
                    onSaid(if (ok) "Opened in ${n.name} with the picture; the words are copied too." else "${n.name} isn't installed here.")
                }
            }
        }
    }
}

private val SOCIALS = listOf("Threads" to "com.instagram.barcelona", "X" to "com.twitter.android", "Bluesky" to "xyz.blueskyweb.app", "Mastodon" to "org.joinmastodon.android")

@Composable
private fun SocialTile(name: String, onClick: () -> Unit) {
    val c = Cp.colors
    Column(
        Modifier.width(68.dp).bouncyClickable(androidx.compose.foundation.shape.RoundedCornerShape(12.dp), onClickLabel = "Post to $name") { onClick() }.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ServiceTile(name, size = 44.dp)
        Text(name, style = CpType.small, color = c.textMid, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}

/** The picture into that app; its web page with the words when the app isn't there. What happened, to say. */
private fun post(context: Context, name: String, bmp: Bitmap, text: String): String = when (name) {
    "Threads" -> when (runCatching { QuoteCard.postToThreads(context, bmp, text.take(500)) }.getOrNull()) {
        "app" -> "Opened in Threads with the picture. The words are copied too, if you need to paste them."
        "web" -> "Threads isn't installed, so it opened in the browser with the words (save the picture to add it there)."
        else -> "Couldn't open Threads."
    }
    "X" -> XPost.said(runCatching { XPost.pictures(context, listOf(bmp), text) }.getOrNull())
    else -> {
        val pkg = SOCIALS.first { it.first == name }.second
        runCatching { (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(ClipData.newPlainText("Quote", text)) }
        val uri = QuoteCard.cacheUri(context, bmp)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"; setPackage(pkg)
            putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_TEXT, text)
            clipData = ClipData.newRawUri("Quote", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        when {
            runCatching { context.startActivity(send) }.isSuccess -> "Opened in $name with the picture. The words are copied too."
            name == "Bluesky" && runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://bsky.app/intent/compose?text=" + java.net.URLEncoder.encode(text.take(300), "UTF-8"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess -> "Bluesky isn't installed, so it opened in the browser with the words (save the picture to add it there)."
            // Mastodon has many apps: any that takes a picture.
            name == "Mastodon" && runCatching {
                context.startActivity(Intent.createChooser(send.apply { setPackage(null) }, "Post to Mastodon with…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess -> "Pick your Mastodon app; the words are copied too."
            else -> "$name isn't installed here."
        }
    }
}
