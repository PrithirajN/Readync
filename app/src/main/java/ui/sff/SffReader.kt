package io.github.prithirajn.readync.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.SffFeedItem
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.SffArticleReader
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.sync.SffArtifactAi
import io.github.prithirajn.readync.sync.SffRadar
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Full-Screen Native In-App Article, Thread & Video Reader Sheet (Artifact style):
 * - Multi-source perspective switcher at the top when stories are clubbed together
 * - 1-tap On-Device AI 3-Bullet Summary & Anti-Clickbait Headline Rewriter
 * - Clean native Markdown typography for articles, blockquotes, headings, and lists
 * - Full Reddit / Bluesky / Mastodon discussion threads & nested replies with spoiler tags
 * - Inline YouTube / BookTube player & optional "Original Web View" toggle so you never leave Tracker Sync
 * - Automatic dwell-time tracking to train your personal feed algorithm
 */
internal val SFF_REACTIONS = listOf("❤️", "🔥", "🤯", "😂", "😢")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SffArticleReaderSheet(
    vm: AppViewModel,
    state: Snapshot,
    cluster: SffArtifactAi.SffStoryCluster,
    initialPerspectiveIndex: Int,
    libraryBaseTitles: Map<String, io.github.prithirajn.readync.data.Book>,
    onSelectTag: (String) -> Unit,
    onClose: (Int) -> Unit,
    /** Stories to read next, shown after the article (each opens in place of this one). */
    next: List<io.github.prithirajn.readync.sync.SffFeed.Story> = emptyList(),
    onOpenNext: (io.github.prithirajn.readync.sync.SffFeed.Story) -> Unit = {},
) {
    val c = Cp.colors
    val openedAtMs = remember { System.currentTimeMillis() }
    var perspectiveIndex by rememberSaveable { mutableIntStateOf(initialPerspectiveIndex.coerceIn(0, cluster.perspectives.lastIndex)) }
    val currentItem = cluster.perspectives.getOrElse(perspectiveIndex) { cluster.lead }

    var article by remember(currentItem.id) { mutableStateOf<SffArticleReader.ReadableArticle?>(null) }
    var loadingArticle by remember(currentItem.id) { mutableStateOf(true) }
    var bullets by remember(cluster.id) { mutableStateOf(cluster.lead.aiBullets) }
    var bulletsFromLlm by remember(cluster.id) { mutableStateOf(false) }
    var summarizing by remember(cluster.id) { mutableStateOf(false) }
    var headlineOverride by remember(currentItem.id) { mutableStateOf(currentItem.aiHeadline) }
    var rewritingTitle by remember(currentItem.id) { mutableStateOf(false) }
    // Answers from Explain, Compare sources and Spoiler check, shown in a panel under the bar.
    var aiInsightTitle by remember(cluster.id) { mutableStateOf<String?>(null) }
    var aiInsightBody by remember(cluster.id) { mutableStateOf<String?>(null) }
    var runningExtraAi by remember(cluster.id) { mutableStateOf(false) }
    /** False: the clean reader; true: the story's own web page inside the reader. */
    var liveWebViewMode by remember(currentItem.id) { mutableStateOf(false) }
    /** The page the web view shows: the story's own page, or a link tapped inside the reader. */
    var pageUrl by remember(currentItem.id) { mutableStateOf(currentItem.url) }
    /** The reader's text size (Aa): a few steps, kept while the app is open. */
    var fontStep by rememberSaveable { mutableIntStateOf(readerFontStep) }
    val fontScale = READER_FONT_STEPS[fontStep.coerceIn(0, READER_FONT_STEPS.lastIndex)]
    var aiMenu by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(currentItem.id) {
        loadingArticle = true
        vm.loadSffArticle(currentItem) { loaded ->
            article = loaded
            loadingArticle = false
        }
    }
    // The lead picture, checked first: a blank placeholder (a white box) isn't put across the top.
    val heroUrl = article?.heroImageUrl ?: currentItem.coverUrl
    val heroPic = rememberPicture(if (article?.youtubeVideoId != null) null else heroUrl)

    fun finishAndClose() {
        val dwellSec = ((System.currentTimeMillis() - openedAtMs) / 1000L).toInt().coerceIn(1, 1800)
        onClose(dwellSec)
    }

    val bodyForAi = article?.bodyMarkdown?.takeIf { it.isNotBlank() } ?: currentItem.fullContent ?: currentItem.summary.orEmpty()
    fun runAi(title: String, call: ((String, Boolean) -> Unit) -> Unit) {
        if (runningExtraAi) return
        runningExtraAi = true
        call { text, fromLlm ->
            aiInsightTitle = if (fromLlm) "On-device AI · $title" else title
            aiInsightBody = text
            runningExtraAi = false
        }
    }
    fun summarize() {
        if (summarizing) return
        summarizing = true
        vm.summarizeSffCluster(cluster, bodyForAi) { res, fromLlm -> bullets = res; bulletsFromLlm = fromLlm; summarizing = false }
    }
    val isSaved = state.sffSky.saved.any { it.id == currentItem.id }
    val existing = libraryBaseTitles[Matcher.baseTitle(currentItem.title)]
    val bookish = currentItem.category == "DISCOVERY" || currentItem.category == "SERIES_HORIZON"
    val shareUrl = article?.originalUrl ?: currentItem.url
    val publisher = currentItem.source.substringBefore(" ·")

    // A full screen of its own, not a sheet: nothing around the article takes a swipe, so it
    // scrolls with one finger. Close or the back button closes it.
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { finishAndClose() },
        properties = FullScreen,
    ) {
        // The dialog's window exactly the screen, and the page kept clear of what lies past its edges:
        // some phones (the OnePlus 12) start a full-screen dialog below the status bar at the
        // display's full height, so its bottom ran off the screen (3 Dec). See FullScreen.kt.
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            // 1. One bar for everything (8 Dec): close, the outlet and how long it takes, then save,
            //    the AI, text size, the web page and share. More/less like this sit at the article's end.
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconCircleButton(R.drawable.lucide_x, "Close", { finishAndClose() }, tint = c.text)
                HSpace(8)
                Box(Modifier.size(26.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(c.accent), contentAlignment = Alignment.Center) {
                    Text(publisher.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "•", style = CpType.label.copy(fontSize = 12.sp), color = c.onAccent)
                }
                HSpace(8)
                Column(Modifier.weight(1f)) {
                    Text(publisher, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Quiet(
                        when {
                            liveWebViewMode -> "Web page"
                            article != null -> "${article!!.readingTimeMinutes} min read" + (if (article!!.comments.isNotEmpty()) " · ${article!!.comments.size} replies" else "")
                            else -> "Opening…"
                        },
                        maxLines = 1,
                    )
                }
                ReaderKey(R.drawable.lucide_bookmark, if (isSaved) "Saved" else "Save for later", on = isSaved) { vm.sffSave(currentItem) }
                Box {
                    ReaderKey(R.drawable.lucide_sparkles, "On-device AI", on = aiMenu || summarizing || rewritingTitle || runningExtraAi) { aiMenu = true }
                    androidx.compose.material3.DropdownMenu(aiMenu, { aiMenu = false }) {
                        @Composable fun pick(text: String, act: () -> Unit) = androidx.compose.material3.DropdownMenuItem(text = { Text(text, style = CpType.body, color = c.text) }, onClick = { aiMenu = false; act() })
                        pick(if (bullets.isNotEmpty()) "Sum it up again" else "Sum it up") { summarize() }
                        pick(if (headlineOverride != null) "Original headline" else "Say what it's about (headline)") {
                            if (headlineOverride != null) headlineOverride = null
                            else if (!rewritingTitle) {
                                rewritingTitle = true
                                vm.rewriteSffClickbait(currentItem, bodyForAi) { newTitle, _ -> headlineOverride = newTitle; rewritingTitle = false }
                            }
                        }
                        pick("Explain the background") { runAi("Background") { done -> vm.explainSffContext(cluster, bodyForAi, done) } }
                        if (cluster.perspectives.size >= 2) pick("Compare the ${cluster.perspectives.size} outlets") { runAi("How the outlets compare") { done -> vm.compareSffPerspectives(cluster, bodyForAi, done) } }
                        pick("Check for spoilers") { runAi("Spoiler check") { done -> vm.checkSffSpoilers(cluster, bodyForAi, done) } }
                    }
                }
                if (!liveWebViewMode) {
                    Box(
                        Modifier.padding(horizontal = 2.dp).size(38.dp).clip(CircleShape).background(c.divider)
                            .bouncyClickable(CircleShape, pressedScale = 0.9f, onClickLabel = "Text size") {
                                fontStep = (fontStep + 1) % READER_FONT_STEPS.size; readerFontStep = fontStep
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text("Aa", style = CpType.label.copy(fontSize = (11 + fontStep * 2).sp), color = c.text) }
                }
                if (!currentItem.url.isNullOrBlank()) {
                    ReaderKey(if (liveWebViewMode) R.drawable.lucide_book_open else R.drawable.lucide_globe, if (liveWebViewMode) "Back to the reader" else "The web page", on = liveWebViewMode) {
                        if (!liveWebViewMode) pageUrl = currentItem.url
                        liveWebViewMode = !liveWebViewMode
                    }
                }
                if (!shareUrl.isNullOrBlank()) {
                    ReaderKey(R.drawable.lucide_upload, "Share") {
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(android.content.Intent.EXTRA_SUBJECT, headlineOverride ?: currentItem.title)
                            .putExtra(android.content.Intent.EXTRA_TEXT, "${headlineOverride ?: currentItem.title}\n$shareUrl")
                        runCatching { context.startActivity(android.content.Intent.createChooser(send, "Share story")) }
                    }
                }
            }

            // 2. When several outlets carry the story: which one you're reading.
            if (cluster.perspectives.size > 1) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${cluster.perspectives.size} outlets", style = CpType.small, color = c.faint)
                    HSpace(2)
                    cluster.perspectives.forEachIndexed { idx, p ->
                        val on = idx == perspectiveIndex
                        Box(
                            Modifier.clip(CpShapes.pill).background(if (on) c.text else c.divider)
                                .bouncyClickable(CpShapes.pill, pressedScale = 0.94f, onClickLabel = p.source) { perspectiveIndex = idx; liveWebViewMode = false }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            // The same outlet often has several pieces here: named by their headline then, not three alike chips.
                            val outlet = p.source.substringBefore(" ·")
                            val twice = cluster.perspectives.count { it.source.substringBefore(" ·") == outlet } > 1
                            val label = if (twice) p.title.take(28).let { if (p.title.length > 28) it.trimEnd() + "…" else it } else outlet
                            Text(label, style = CpType.small, color = if (on) c.page else c.textMid, maxLines = 1)
                        }
                    }
                }
            }

            // 3. A book: in your library, or onto Want to read.
            if (existing != null || bookish) {
                Row(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp)) {
                    if (existing != null) PillButton("In your library · open it", { finishAndClose(); AppActions.pending.value = AppAction.OpenBook(existing.document) })
                    else PillButton("+ Want to read", { vm.shelfSffItem(currentItem) }, outlined = false)
                }
            }

            // 4. The AI at work, and what it said.
            if (summarizing || rewritingTitle || runningExtraAi) {
                Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) {
                    AiThinking(
                        when {
                            summarizing -> "Summing it up on this phone…"
                            rewritingTitle -> "Rewriting the title on this phone…"
                            else -> "Thinking it over on this phone…"
                        }
                    )
                }
            }
            aiInsightBody?.let { insight ->
                Column(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp).clip(CpShapes.control)
                        .background(c.accentTint.copy(alpha = 0.55f)).heightIn(max = 180.dp).verticalScroll(rememberScrollState()).padding(12.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(aiInsightTitle ?: "On-device AI", style = CpType.bodyStrong, color = c.accentText, modifier = Modifier.weight(1f))
                        Box(Modifier.bouncyClickable(CpShapes.pill, pressedScale = 0.92f) { aiInsightBody = null }) { Quiet("Dismiss") }
                    }
                    VSpace(4)
                    Text(insight, style = CpType.small, color = c.text)
                }
            }
            RowDivider()

            // 5. The web page, the reader, the reader still opening, or (no text found) the story's card.
            val readerArticle = article
            when {
                liveWebViewMode && !pageUrl.isNullOrBlank() -> InAppArticleWebView(url = pageUrl!!, modifier = Modifier.fillMaxWidth().weight(1f), blockAds = true)
                loadingArticle || (readerArticle != null && readerArticle.bodyHtml.isNotBlank() && heroPic == Picture.Loading) ->
                    ReaderOpening(currentItem.copy(aiHeadline = headlineOverride), heroUrl, Modifier.fillMaxWidth().weight(1f))
                readerArticle != null && readerArticle.bodyHtml.isNotBlank() -> {
                    val nextLinks = next.mapIndexed { i, s ->
                        val sec = s.sectors.firstOrNull()
                        SffArticleReader.Next(
                            i, sec?.let { genreName(it) } ?: "News", (sec?.let { sectorColor(it) } ?: c.quiet).hex(),
                            s.lead.aiHeadline ?: s.lead.title, s.lead.source, s.lead.coverUrl,
                        )
                    }
                    val doc = SffArticleReader.buildArtifactReaderDocument(
                        article = readerArticle,
                        item = currentItem.copy(aiHeadline = headlineOverride),
                        aiBullets = bullets,
                        bgHex = c.page.hex(),
                        surfaceHex = c.surface.hex(),
                        textHex = c.text.hex(),
                        textMidHex = c.textMid.hex(),
                        quietHex = c.quiet.hex(),
                        accentHex = c.accentText.hex(),
                        accentTintHex = c.accentTint.hex(),
                        borderHex = c.hairline.hex(),
                        aiBulletsFromModel = bulletsFromLlm,
                        fontScale = fontScale,
                        // The topic tags only (not "Trending Across 5 Sources" and the like), a few at most.
                        tags = cluster.canonicalTags.filterNot { it.startsWith("Trending") || it.startsWith("Most ") }.take(4),
                        others = cluster.perspectives.mapIndexedNotNull { idx, p ->
                            if (idx == perspectiveIndex) null else SffArticleReader.Others(idx, p.source, p.title, p.summary)
                        },
                        showHero = heroPic != Picture.None,
                        next = nextLinks,
                    )
                    ArtifactReaderWebView(
                        html = doc,
                        baseUrl = readerArticle.originalUrl ?: currentItem.url,
                        background = c.page,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onOpenLink = { link ->
                            when {
                                link.startsWith("readync://perspective/") -> link.substringAfterLast('/').toIntOrNull()?.let { perspectiveIndex = it; liveWebViewMode = false }
                                link.startsWith("readync://next/") -> link.substringAfterLast('/').toIntOrNull()?.let { next.getOrNull(it) }?.let { s -> finishAndClose(); onOpenNext(s) }
                                link.startsWith("readync://tag/") -> onSelectTag(java.net.URLDecoder.decode(link.substringAfter("readync://tag/"), "UTF-8"))
                                link == "readync://more" -> vm.sffFeedback(cluster, true)
                                link == "readync://less" -> { vm.sffFeedback(cluster, false); finishAndClose() }
                                else -> { pageUrl = link; liveWebViewMode = true }
                            }
                        },
                    )
                }
                else -> ReaderFallback(
                    vm, cluster, currentItem, readerArticle, headlineOverride, bullets, bulletsFromLlm, summarizing, heroUrl,
                    onSummarize = { summarize() },
                    onWebPage = { pageUrl = currentItem.url; liveWebViewMode = true },
                    onTag = onSelectTag,
                    onPerspective = { perspectiveIndex = it; liveWebViewMode = false },
                    perspectiveIndex = perspectiveIndex,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }
}

/** A round key in the reader's bar: an icon, lit when it's on. */
@Composable
private fun ReaderKey(icon: Int, label: String, on: Boolean = false, onClick: () -> Unit) {
    val c = Cp.colors
    Box(
        Modifier.padding(horizontal = 2.dp).size(38.dp).clip(CircleShape).background(if (on) c.accentTint else c.divider)
            .bouncyClickable(CircleShape, pressedScale = 0.9f, onClickLabel = label) { onClick() },
        contentAlignment = Alignment.Center,
    ) { LucideIcon(icon, Modifier.size(17.dp), if (on) c.accentText else c.text) }
}

/** While the article is fetched: its picture, outlet, headline and summary straight away, then soft lines where the text will go. */
@Composable
private fun ReaderOpening(item: SffFeedItem, heroUrl: String?, modifier: Modifier) {
    val c = Cp.colors
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "opening")
    val alpha by pulse.animateFloat(0.35f, 0.75f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(800), androidx.compose.animation.core.RepeatMode.Reverse), label = "a")
    Column(modifier.verticalScroll(rememberScrollState())) {
        if (!heroUrl.isNullOrBlank()) {
            val pic = rememberPicture(heroUrl)
            if (pic != Picture.None) StoryImage(heroUrl, Modifier.fillMaxWidth().height(220.dp), picture = pic)
        }
        Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
            Text(item.source.substringBefore(" ·"), style = CpType.label, color = c.accentText)
            VSpace(10)
            Text(item.aiHeadline ?: item.title, fontFamily = io.github.prithirajn.readync.ui.theme.Lora, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp, color = c.text)
            item.summary?.takeIf { it.isNotBlank() }?.let { VSpace(12); Text(it, style = CpType.body, color = c.textMid, maxLines = 4, overflow = TextOverflow.Ellipsis) }
            VSpace(22)
            for (w in listOf(1f, 0.94f, 0.98f, 0.7f, 0f, 1f, 0.9f, 0.96f, 0.6f)) {
                if (w == 0f) { VSpace(14); continue }
                Box(Modifier.fillMaxWidth(w).height(14.dp).clip(CpShapes.pill).background(c.divider.copy(alpha = alpha)))
                VSpace(10)
            }
            VSpace(8)
            Quiet("Getting the article without its ads…", color = c.faint)
        }
    }
}

/** No text could be taken from the page: the story's own card, its summary, the key points, and the way to the web page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderFallback(
    vm: AppViewModel,
    cluster: SffArtifactAi.SffStoryCluster,
    item: SffFeedItem,
    article: SffArticleReader.ReadableArticle?,
    headlineOverride: String?,
    bullets: List<String>,
    bulletsFromLlm: Boolean,
    summarizing: Boolean,
    heroUrl: String?,
    onSummarize: () -> Unit,
    onWebPage: () -> Unit,
    onTag: (String) -> Unit,
    onPerspective: (Int) -> Unit,
    perspectiveIndex: Int,
    modifier: Modifier,
) {
    val c = Cp.colors
    Column(modifier.verticalScroll(rememberScrollState())) {
        // A video plays here; a book shows its cover and details; other stories their picture.
        article?.youtubeVideoId?.let { vid ->
            Box(Modifier.fillMaxWidth().height(220.dp)) { InAppArticleWebView(url = "https://www.youtube.com/embed/$vid?playsinline=1", modifier = Modifier.fillMaxSize()) }
        }
        val pic = rememberPicture(if (article?.youtubeVideoId != null || item.category == "DISCOVERY" || item.category == "SERIES_HORIZON") null else heroUrl)
        if (pic is Picture.Ready) StoryImage(heroUrl, Modifier.fillMaxWidth().height(220.dp), picture = pic)
        Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
            Text(item.source.substringBefore(" ·"), style = CpType.label, color = c.accentText)
            VSpace(10)
            Text(headlineOverride ?: article?.title ?: item.title, fontFamily = io.github.prithirajn.readync.ui.theme.Lora, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 27.sp, lineHeight = 33.sp, color = c.text)
            if (headlineOverride != null) { VSpace(4); Quiet("Original headline: “${item.title}”", color = c.faint) }
            VSpace(6)
            Quiet(article?.byline ?: item.subtitle ?: item.source)
            if ((item.category == "DISCOVERY" || item.category == "SERIES_HORIZON") && !heroUrl.isNullOrBlank()) {
                VSpace(16)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BookCover(heroUrl, item.title, 76.dp, 114.dp)
                    HSpace(14)
                    Column(Modifier.weight(1f)) {
                        item.series?.let { s -> Text(s + (item.seriesNumber?.let { " · Book $it" } ?: ""), style = CpType.bodyStrong, color = c.accentText) }
                        item.author?.let { Quiet("By $it") }
                        item.rating?.let { r -> Quiet(String.format(Locale.US, "Rated %.1f ★", r) + (item.pages?.let { " · $it pages" } ?: "")) }
                    }
                }
            }
            if (bullets.isNotEmpty() || summarizing) {
                VSpace(18)
                Column(Modifier.fillMaxWidth().clip(CpShapes.control).background(c.surface).border(1.dp, c.hairline, CpShapes.control).padding(14.dp)) {
                    Text(if (bulletsFromLlm) "In brief · on-device AI" else "In brief", style = CpType.label, color = c.accentText)
                    if (summarizing) { VSpace(6); AiThinking("Summing it up on this phone…") }
                    for (b in bullets) Text("• $b", style = CpType.body, color = c.text, modifier = Modifier.padding(top = 6.dp))
                }
            }
            VSpace(18)
            val bodyMd = article?.bodyMarkdown?.takeIf { it.isNotBlank() } ?: item.summary ?: ""
            if (bodyMd.isNotBlank()) MarkdownText(bodyMd)
            VSpace(18)
            Quiet("Only part of this story could be shown here.", color = c.faint)
            VSpace(10)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!item.url.isNullOrBlank()) PillButton("Read it on the web page", onWebPage, outlined = false)
                if (bullets.isEmpty() && !summarizing) PillButton("Sum it up", onSummarize)
            }
            // Replies (Reddit, Bluesky, Mastodon).
            val comments = article?.comments.orEmpty()
            if (comments.isNotEmpty()) {
                VSpace(26)
                Text("Discussion · ${comments.size}", style = CpType.section, color = c.text)
                VSpace(6)
                for (cm in comments) {
                    Column(Modifier.fillMaxWidth().padding(start = (cm.depth * 14).dp, top = 8.dp).clip(CpShapes.control).background(c.surface).border(1.dp, c.hairline, CpShapes.control).padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(cm.author, style = CpType.label, color = c.accentText)
                            cm.score?.let { sc -> HSpace(8); Quiet(sc) }
                        }
                        VSpace(4)
                        MarkdownText(cm.body)
                    }
                }
            }
            // The same story elsewhere.
            if (cluster.perspectives.size > 1) {
                VSpace(26)
                Text("The same story elsewhere", style = CpType.section, color = c.text)
                VSpace(8)
                cluster.perspectives.forEachIndexed { idx, p ->
                    if (idx != perspectiveIndex) {
                        CpCard(Modifier.padding(bottom = 8.dp).bouncyClickable(CpShapes.card, pressedScale = 0.99f) { onPerspective(idx) }) {
                            Column(Modifier.padding(12.dp)) {
                                Text(p.source.substringBefore(" ·"), style = CpType.label, color = c.accentText)
                                VSpace(2)
                                Text(p.title, style = CpType.bodyStrong, color = c.text)
                                p.summary?.let { VSpace(4); Quiet(it, maxLines = 2) }
                            }
                        }
                    }
                }
            }
            if (cluster.canonicalTags.isNotEmpty()) {
                VSpace(18)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (t in cluster.canonicalTags.filterNot { it.startsWith("Trending") || it.startsWith("Most ") }.take(6)) {
                        Box(Modifier.bouncyClickable(CpShapes.pill, pressedScale = 0.94f) { onTag(t) }) { Chip(t, color = c.accentText, background = c.accentTint) }
                    }
                }
            }
            VSpace(40)
        }
    }
}

/**
 * Embedded In-App WebView for "Page View" and inline BookTube videos: keeps navigation strictly
 * inside Tracker Sync (`shouldOverrideUrlLoading` returns false) so external apps never launch.
 */
/** A WebView in a sheet keeps its own scrolling and zooming: the views around it don't take the touch. */
@SuppressLint("ClickableViewAccessibility")
private fun keepGestures(w: WebView) {
    w.isNestedScrollingEnabled = true
    w.setOnTouchListener { v, e ->
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN || e.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
            v.parent?.requestDisallowInterceptTouchEvent(true)
        }
        false
    }
}

private fun Color.hex(): String = String.format("#%06X", 0xFFFFFF and toArgb())

/**
 * The ad-free reader page ([html], from [SffArticleReader.buildArtifactReaderDocument]). Links
 * tapped in it open in Page View ([onOpenLink]) rather than replacing the article.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ArtifactReaderWebView(html: String, baseUrl: String?, background: Color, modifier: Modifier = Modifier, onOpenLink: (String) -> Unit) {
    var webView: WebView? by remember { mutableStateOf(null) }
    var shown by remember { mutableStateOf<String?>(null) }
    var shownBase by remember { mutableStateOf<String?>("-") }
    val openLink by androidx.compose.runtime.rememberUpdatedState(onOpenLink)
    DisposableEffect(Unit) {
        onDispose {
            webView?.stopLoading()
            webView?.destroy()
        }
    }
    AndroidView(
        onRelease = { Webs.release(it) },
        modifier = modifier,
        factory = { ctx ->
            Webs.make(ctx).apply {
                webView = this
                keepGestures(this)
                setBackgroundColor(background.toArgb())
                settings.javaScriptEnabled = true // tap-to-reveal spoilers and the video player
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = true
                settings.allowFileAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val target = request?.url?.toString() ?: return true
                        if (request.isForMainFrame == true && (target.startsWith("http://") || target.startsWith("https://") || target.startsWith("readync://"))) openLink(target)
                        return true
                    }
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                        if (request == null) return null
                        // The app's own fonts for the page (Lora to read in, Inter for the small print).
                        SffArticleReader.fontFor(request.url.toString())?.let { id ->
                            return runCatching {
                                WebResourceResponse("font/ttf", null, ctx.resources.openRawResource(id)).apply {
                                    responseHeaders = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "max-age=31536000")
                                }
                            }.getOrNull()
                        }
                        return if (SffArticleReader.shouldBlockRequest(request)) SffArticleReader.emptyAdResponse() else null
                    }
                }
            }
        },
        update = { view ->
            if (shown != html) {
                // A new article opens at its top (a reused web view kept the last one's place, so
                // stories opened at their end, 9 Dec); the same one redrawn (text size) keeps its place.
                val fresh = shownBase != baseUrl
                shown = html
                shownBase = baseUrl
                view.setBackgroundColor(background.toArgb())
                val keepY = if (fresh) 0 else view.scrollY
                view.loadDataWithBaseURL(baseUrl ?: "https://trackersync.invalid/", html, "text/html", "utf-8", null)
                if (keepY > 0) view.postDelayed({ runCatching { view.scrollTo(0, keepY) } }, 300)
            }
        },
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InAppArticleWebView(url: String, modifier: Modifier = Modifier, blockAds: Boolean = false) {
    var webView: WebView? by remember { mutableStateOf(null) }
    // Dark like the app when the app is dark: the page darkened by the WebView itself (pages with their
    // own dark look use it), on a dark background so it doesn't flash white while loading.
    val dark = io.github.prithirajn.readync.ui.theme.Cp.colors.isDark
    val pageBg = io.github.prithirajn.readync.ui.theme.Cp.colors.page
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(Unit) { io.github.prithirajn.readync.source.AdBlockList.warm(appContext) }
    DisposableEffect(Unit) {
        onDispose {
            webView?.stopLoading()
            webView?.destroy()
        }
    }
    AndroidView(
        onRelease = { Webs.release(it) },
        modifier = modifier,
        factory = { ctx ->
            // A dark theme for the WebView's own context, which is what tells it to darken pages.
            val themed = if (dark) android.view.ContextThemeWrapper(ctx, android.R.style.Theme_DeviceDefault_NoActionBar) else ctx
            Webs.make(themed).apply {
                webView = this
                keepGestures(this)
                setBackgroundColor(pageBg.toArgb())
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.ALGORITHMIC_DARKENING)) {
                    androidx.webkit.WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, dark)
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val target = request?.url?.toString() ?: return false
                        // Stay inside the in-app WebView for all http/https links
                        return !target.startsWith("http://") && !target.startsWith("https://")
                    }
                    // Page View without the ads, trackers and pop-ups; cookie and newsletter boxes hidden.
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                        if (blockAds && request != null && SffArticleReader.shouldBlockRequest(request)) SffArticleReader.emptyAdResponse() else null
                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (blockAds && view != null) SffArticleReader.injectCleanPageScript(view)
                        // Older WebViews that can't darken a page: it asks for the site's own dark look,
                        // and a light page is turned dark (pictures and videos kept as they are).
                        if (dark && view != null && !androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.ALGORITHMIC_DARKENING)) {
                            view.evaluateJavascript(SffArticleReader.DARK_PAGE_JS, null)
                        }
                    }
                }
                loadUrl(url)
            }
        },
        update = { view ->
            if (view.url != url) view.loadUrl(url)
        },
    )
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SocialFollowCard(
    vm: AppViewModel,
    followed: List<String>,
) {
    val c = Cp.colors
    val platforms = listOf(
        "x" to "X (Twitter)",
        "insta" to "Instagram",
        "bsky" to "Bluesky",
        "mastodon" to "Mastodon Tag",
        "threads" to "Threads",
        "yt" to "YouTube ID",
    )
    var selectedPlatform by rememberSaveable { mutableStateOf("x") }
    var handleInput by rememberSaveable { mutableStateOf("") }

    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        CpCard {
            Column(Modifier.padding(16.dp)) {
                Text("Follow SFF Accounts & Tags", style = CpType.bodyStrong, color = c.text)
                Quiet("Built-in streams pull from Tor, Orbit, Del Rey, Dragonsteel, Brandon Sanderson, John Scalzi, Martha Wells, #BookSky, wandering.shop & BookTube. Add any extra handle or tag below.")
                VSpace(10)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((id, label) in platforms) {
                        val on = selectedPlatform == id
                        Box(Modifier.bouncyClickable(CpShapes.pill, pressedScale = 0.94f) { selectedPlatform = id }) {
                            Chip(
                                label,
                                color = if (on) c.accentText else c.quiet,
                                background = if (on) c.accentTint else c.divider,
                            )
                        }
                    }
                }
                VSpace(10)
                CpTextField(
                    value = handleInput,
                    onChange = { handleInput = it },
                    label = when (selectedPlatform) {
                        "x" -> "X / Twitter handle"
                        "insta" -> "Instagram username"
                        "bsky" -> "Bluesky handle or #hashtag"
                        "mastodon" -> "Mastodon hashtag (on wandering.shop)"
                        "threads" -> "Threads username"
                        else -> "YouTube Channel ID (UC…)"
                    },
                    placeholder = when (selectedPlatform) {
                        "x" -> "@BrandSanderson or @Gollancz"
                        "insta" -> "@thebrokenbinding or @illumicrate"
                        "bsky" -> "adriantchaikovsky.bsky.social or #BookSky"
                        "mastodon" -> "sff or progressionfantasy"
                        "threads" -> "@torbooks"
                        else -> "UC3g-w83Cb5pEAu5UmRrge-A"
                    },
                )
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PillButton(
                        text = "+ Follow on ${platforms.first { it.first == selectedPlatform }.second}",
                        onClick = {
                            val clean = handleInput.trim().removePrefix("@")
                            if (clean.isNotEmpty()) {
                                vm.addSffSocial("$selectedPlatform:$clean")
                                handleInput = ""
                            }
                        },
                        outlined = false,
                    )
                }
                if (followed.isNotEmpty()) {
                    VSpace(12)
                    Text("Your custom followed handles (tap to unfollow)", style = CpType.small, color = c.quiet)
                    VSpace(6)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (h in followed) {
                            Box(Modifier.bouncyClickable(CpShapes.pill, pressedScale = 0.94f) { vm.removeSffSocial(h) }) {
                                Chip("$h ✕", color = c.accentText, background = c.accentTint)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Text sizes for the reader's Aa, and the one last chosen (while the app is open). */
private val READER_FONT_STEPS = listOf(0.9f, 1f, 1.12f, 1.25f)
private var readerFontStep = 1

