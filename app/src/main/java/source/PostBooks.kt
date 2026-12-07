package io.github.prithirajn.readync.source

import android.content.Context
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.sync.Matcher
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("instagram\\.com/(?:[^/?#]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)")
private val RX_2 = Regex("tiktok\\.com/.*?/(?:video|photo)/(\\d+)")
private val RX_3 = Regex("(?:youtube\\.com/(?:watch\\?(?:.*&)?v=|shorts/|live/)|youtu\\.be/)([A-Za-z0-9_-]{6,})")
private val RX_4 = Regex("threads\\.(?:net|com)/@[^/]+/post/([A-Za-z0-9_-]+)")
private val RX_5 = Regex("(?:x|twitter)\\.com/[^/]+/status/(\\d+)")
private val RX_6 = Regex("class=\"Caption\"|EmbeddedMediaImage")
private val RX_7 = Regex("\\s*View all \\d+ comments\\s*$")
private val RX_8 = Regex("threads\\.(?:com|net)/share/")
private val RX_9 = Regex("(?s)^[\\d,.KkMm]+ likes?.*?-\\s*([^ ]+) on [^:]+:\\s*[\"“](.*?)(?:[\"”]\\.?)?\\s*$")
private val RX_10 = Regex("threads\\.(?:com|net)/(@[^/?#]+)/post/([A-Za-z0-9_-]+)")
private val RX_11 = Regex("""https://[^"'\s]*/t51\.[0-9]+-15/[^"'\s]+""")
private val RX_12 = Regex("\"display_url\"\\s*:\\s*\"(https://[^\"\\\\\\s]+)\"")
private val RX_13 = Regex("<img[^>]*EmbeddedMediaImage[^>]*>")
private val RX_14 = Regex("src=\"([^\"]+)\"")
private val RX_15 = Regex("^[\\s\\d.)\\-–—•*]+")
private val RX_16 = Regex("\\s+[—–-]\\s+|\\s+by\\s+")
private val RX_17 = Regex("^[\\s\\d.)\\-–—•*#📚📖✨🔥⭐️❤️]+")
private val RX_18 = Regex("[\\s:;,.!?\\-–—]+$")
private val RX_19 = Regex("""["“]?([A-Z0-9][^"“”\n]{2,80}?)["”]?\s+(?:by|-|–|—)\s+(@?[\p{L}0-9_][\p{L}0-9_.'\- ]{1,40}?)(?=$|[,.!?;:)(\n]|\s{2}|\s[#@])""")
private val RX_20 = Regex("@[A-Za-z0-9_.]+")
private val RX_21 = Regex("""["“]([^"“”]{3,80})["”]""")
private val RX_22 = Regex("""^\s*(?:\d{1,2}[.)]|[-•*📚📖✨⭐️])\s*(.{3,80})$""")
private val RX_23 = Regex("^[A-Z0-9]")
private val RX_24 = Regex("^[A-Za-z0-9]")
private val RX_25 = Regex("#([A-Za-z][A-Za-z0-9]{4,40})")
private val RX_26 = Regex("([a-z])([A-Z])")
private val RX_27 = Regex("\\s+")
private val RX_28 = Regex("[\\s.]+")
private val RX_29 = Regex("#[A-Za-z0-9_]+")
private val RX_30 = Regex("#([A-Z][a-z]+(?:[A-Z][a-z]+){1,3})\\b")
private val RX_31 = Regex("""([A-Z0-9][^.!?\n—–:;]{2,70}?)\s+meets\s+([A-Z0-9][^.!?\n,—–:;]{2,60})""")
private val RX_32 = Regex("""(?i)\b(?:author|writer|creator)s?\s+of\s+([^.!?\n—–:;"“”]{3,60})""")
private val RX_33 = Regex("""(?i)(?:fans of|readers of|if you (?:liked|loved|enjoyed)|perfect for|reminiscent of|in the vein of|comp(?:ed|s)? to)\s+([^.!?\n—–:;]{3,80})""")
private val RX_34 = Regex(",\\s*|\\s+and\\s+|\\s+or\\s+|\\s*&\\s*")
private val RX_35 = Regex("(?i)\\b(box(ed)? set|books set|collection|\\d+ books)\\b")
private val RX_36 = Regex("\\._[A-Z0-9_]+_\\.")
private val RX_37 = Regex("[^\\p{L}\\p{Nd}]+")
private val RX_38 = Regex("[^\\p{L}\\p{Nd}]")
private val RX_39 = Regex("[^\\p{L}]+")

/**
 * The books in a TikTok, Instagram or YouTube post: its caption read (through the platform's
 * public oEmbed, else the page's own tags), the words on its picture read on the phone, the names
 * picked out (by the on-device AI when it's set up, else from the way book posts are written:
 * "Title by Author", numbered lists, quoted titles, the picture's lines, hashtags), and each one
 * checked against Google Books, so only real books come back.
 */
object PostBooks {

    class PostException(message: String) : Exception(message)

    data class Post(
        val url: String,
        val platform: String,
        val creator: String?,
        val caption: String?,
        val thumbnail: String?,
    )

    data class Found(
        val title: String,
        val author: String?,
        val cover: String?,
        val isbn: String?,
        val pages: Int?,
        /** Where it was named: "caption", "picture", "hashtag". */
        val from: String,
    ) {
        fun toJson(): JSONObject = JSONObject().put("t", title).put("a", author ?: JSONObject.NULL).put("c", cover ?: JSONObject.NULL)
            .put("i", isbn ?: JSONObject.NULL).put("p", pages ?: JSONObject.NULL).put("f", from)

        companion object {
            fun from(o: JSONObject) = Found(
                o.optString("t"), if (o.isNull("a")) null else o.optString("a"), if (o.isNull("c")) null else o.optString("c"),
                if (o.isNull("i")) null else o.optString("i"), if (o.isNull("p")) null else o.optInt("p"), o.optString("f", "caption"),
            )
        }
    }

    /** One post looked at: where, whose, when, and the books found in it. */
    /** One cover cut out of a post's pictures: its kept picture, its big lettering, and the book it turned out to be (if any). */
    data class Slot(val file: String, val words: String, val title: String?) {
        fun toJson(): JSONObject = JSONObject().put("f", file).put("w", words).put("t", title ?: JSONObject.NULL)
        companion object {
            fun from(o: JSONObject) = Slot(o.optString("f"), o.optString("w"), if (o.isNull("t")) null else o.optString("t").ifBlank { null })
        }
    }

    data class Trap(val post: Post, val books: List<Found>, val at: Long, val seen: List<String> = emptyList(), val covers: List<Slot> = emptyList(), val note: String? = null) {
        fun toJson(): JSONObject = JSONObject().put("url", post.url).put("platform", post.platform)
            .put("covers", JSONArray().also { a -> covers.forEach { a.put(it.toJson()) } })
            .put("creator", post.creator ?: JSONObject.NULL).put("caption", post.caption ?: JSONObject.NULL)
            .put("thumb", post.thumbnail ?: JSONObject.NULL).put("at", at)
            .put("books", JSONArray().also { a -> books.forEach { a.put(it.toJson()) } })
            .put("seen", JSONArray(seen))
            .put("note", note ?: JSONObject.NULL)

        companion object {
            fun from(o: JSONObject) = Trap(
                Post(
                    o.optString("url"), o.optString("platform"),
                    if (o.isNull("creator")) null else o.optString("creator"),
                    if (o.isNull("caption")) null else o.optString("caption"),
                    if (o.isNull("thumb")) null else o.optString("thumb"),
                ),
                o.optJSONArray("books")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Found::from) } }.orEmpty(),
                o.optLong("at"),
                o.optJSONArray("seen")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } } }.orEmpty(),
                o.optJSONArray("covers")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Slot::from) } }.orEmpty(),
                if (o.isNull("note")) null else o.optString("note").ifBlank { null },
            )
        }
    }

    // ---- what's been looked at (kept on the phone) ----

    private const val PREFS = "post-books"

    fun saved(context: Context): List<Trap> = runCatching {
        val a = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("traps", "[]"))
        // The same post shared twice (each share's link carries its own tracking bits) is kept once, the newest.
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Trap::from) }.sortedByDescending { it.at }.distinctBy { keyOf(it.post.url) }
    }.getOrDefault(emptyList())

    /**
     * One post however its link was shared: "?igsh=…", "?utm_source=…", /reel/ or /p/, a trailing
     * slash, www or m. aside. Instagram, TikTok, YouTube and Threads by the post's own id.
     */
    fun keyOf(url: String): String {
        val u = url.trim()
        RX_1.find(u)?.let { return "ig:" + it.groupValues[1] }
        RX_2.find(u)?.let { return "tt:" + it.groupValues[1] }
        RX_3.find(u)?.let { return "yt:" + it.groupValues[1] }
        RX_4.find(u)?.let { return "th:" + it.groupValues[1] }
        RX_5.find(u)?.let { return "x:" + it.groupValues[1] }
        return u.substringBefore('#').substringBefore('?').trimEnd('/').lowercase()
            .replace("://www.", "://").replace("://m.", "://")
    }

    fun save(context: Context, traps: List<Trap>) {
        val a = JSONArray().also { arr -> traps.take(60).forEach { arr.put(it.toJson()) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("traps", a.toString()).apply()
    }

    // ---- reading the post ----

    fun platformOf(url: String): String? {
        val u = url.lowercase()
        return when {
            "tiktok.com" in u -> "TikTok"
            "instagram.com" in u || "instagr.am" in u -> "Instagram"
            "youtube.com" in u || "youtu.be" in u -> "YouTube"
            "threads.net" in u || "threads.com" in u -> "Threads"
            "x.com/" in u || "twitter.com/" in u -> "X"
            "pinterest." in u || "pin.it" in u -> "Pinterest"
            "reddit.com/" in u || "redd.it/" in u -> "Reddit"
            else -> null
        }
    }

    /** The first link in shared text (a TikTok or Instagram share comes with words around it). */
    fun linkIn(text: String): String? = Regex("https?://\\S+").find(text)?.value?.trimEnd('.', ',', ')', '"')

    /** What an Instagram post's embed showed once drawn: caption, who posted it, every picture. */
    data class IgEmbed(val caption: String?, val user: String?, val pictures: List<String>)
    private val igSeen = java.util.concurrent.ConcurrentHashMap<String, IgEmbed>()

    private fun igCode(url: String): String? =
        RX_1.find(url)?.groupValues?.get(1)

    /**
     * Instagram's embed page (the one sites use to show a post) is now drawn by its own script, and
     * the post page itself shows a sign-in wall to anyone not signed in, so a plain fetch finds no
     * caption and no pictures. The embed is opened in the unseen browser instead, and once drawn the
     * caption is read and the carousel stepped through with its own Next arrow (it only loads the
     * pictures near the one shown), keeping each picture at its biggest size. Blocking.
     */
    fun instagramEmbed(context: Context, url: String): IgEmbed? {
        val code = igCode(url) ?: return null
        igSeen[code]?.let { return it }
        val js = """
            (function(){
              if (window.__rd !== undefined) return;
              window.__rd = null;
              var seen = [];
              function best(i){
                var s = i.currentSrc || i.src || '';
                if (i.srcset) {
                  var top = 0;
                  i.srcset.split(',').forEach(function(p){ p = p.trim().split(' '); var w = parseInt(p[1]) || 0; if (w > top) { top = w; s = p[0]; } });
                }
                return s;
              }
              function grab(){
                document.querySelectorAll('img').forEach(function(i){
                  var s = best(i);
                  if (/\/t51\.[0-9]+-15\//.test(s) && seen.indexOf(s) < 0) seen.push(s);
                });
              }
              grab();
              var k = 0;
              function step(){
                var n = document.querySelector('[aria-label="Next"]');
                if (n && k < 20) { k++; n.click(); setTimeout(function(){ grab(); step(); }, 900); return; }
                var c = document.querySelector('.Caption');
                var u = document.querySelector('.CaptionUsername') || document.querySelector('.UsernameText');
                window.__rd = JSON.stringify({ cap: c ? c.innerText : null, user: u ? u.innerText : null, imgs: seen });
              }
              setTimeout(step, 600);
            })();
        """.trimIndent()
        val raw = io.github.prithirajn.readync.ui.PageBrowser.runScript(context, "https://www.instagram.com/p/$code/embed/captioned/",
            RX_6, js) ?: return null
        val j = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val user = j.optString("user").trim().ifBlank { null }
        // The caption box starts with the poster's name; the words follow it.
        val cap = j.optString("cap").ifBlank { null }?.let { c ->
            val t = c.trim()
            (if (user != null && t.startsWith(user)) t.removePrefix(user) else t).trim()
                .replace(RX_7, "").trim().ifBlank { null }
        }
        val imgs = j.optJSONArray("imgs")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            .distinctBy { it.substringBefore('?').substringAfterLast('/') }
        val e = IgEmbed(cap, user, imgs)
        if (cap != null || imgs.isNotEmpty()) igSeen[code] = e
        return e
    }

    /** Reads a post: its caption, who posted it, its picture. Blocking. */
    fun read(context: Context, link: String): Post {
        // Short links (vm.tiktok.com, instagr.am…) followed to the post. Threads' share links
        // (threads.com/share/…) redirect only for an ordinary browser, so they're followed as one.
        val url = if (RX_8.containsMatchIn(link)) {
            runCatching { Http.request("GET", link, mapOf("User-Agent" to Http.PLAIN_UA, "Accept" to "text/html"), followRedirects = false, timeoutMs = 15_000).header("location") }
                .getOrNull()?.takeIf { it.startsWith("http") }?.substringBefore('?') ?: link
        } else runCatching { Http.request("GET", link, mapOf("Accept" to "text/html"), timeoutMs = 15_000).url }.getOrNull()?.ifBlank { null } ?: link
        val platform = platformOf(url) ?: platformOf(link) ?: "Web"
        if (platform == "Instagram") {
            runCatching { instagramEmbed(context, url) ?: instagramEmbed(context, link) }.getOrNull()?.let { e ->
                if (e.caption != null || e.pictures.isNotEmpty())
                    return Post(url, platform, e.user, e.caption, e.pictures.firstOrNull())
            }
        }
        // Reddit: the whole post from its own JSON (the page's description stops after a line or two,
        // and a release list runs to dozens of books).
        if (platform == "Reddit") runCatching { redditPost(url) }.getOrNull()?.let { return it }
        // The platform's public oEmbed first: the caption without signing in.
        val oembed = when (platform) {
            "TikTok" -> "https://www.tiktok.com/oembed?url=" + URLEncoder.encode(url.substringBefore('?'), "UTF-8")
            "YouTube" -> "https://www.youtube.com/oembed?format=json&url=" + URLEncoder.encode(url, "UTF-8")
            else -> null
        }
        var caption: String? = null
        var creator: String? = null
        var thumb: String? = null
        oembed?.let { o ->
            runCatching { JSONObject(Http.request("GET", o, mapOf("Accept" to "application/json"), timeoutMs = 15_000).body) }.getOrNull()?.let { j ->
                caption = j.optString("title").ifBlank { null }
                creator = j.optString("author_name").ifBlank { null }
                thumb = j.optString("thumbnail_url").ifBlank { null }
            }
        }
        // Then the page itself (its description and picture tags), through the unseen browser if a plain fetch is turned away.
        if (caption == null || thumb == null) {
            // Threads and X give their page's tags to a plain browser name, not to the app's own.
            val ua = if (platform == "Threads" || platform == "X") mapOf("User-Agent" to Http.PLAIN_UA) else emptyMap()
            val html = runCatching { Http.request("GET", url, ua + mapOf("Accept" to "text/html", "Accept-Language" to "en-IN,en;q=0.9"), timeoutMs = 15_000).body }.getOrNull()
                ?.takeIf { meta(it, "og:description") != null || meta(it, "description") != null }
                ?: runCatching { io.github.prithirajn.readync.ui.PageBrowser.fetch(context, url) }.getOrNull()
            if (html != null) {
                val desc = meta(html, "og:description") ?: meta(html, "description") ?: meta(html, "twitter:description")
                // Instagram's: "123 likes, 4 comments - name on Date: "caption"".
                val ig = desc?.let { RX_9.find(it) }
                if (caption == null) caption = ig?.groupValues?.get(2)?.removeSuffix("...")?.removeSuffix("…") ?: desc ?: meta(html, "og:title")
                if (creator == null) creator = ig?.groupValues?.get(1) ?: meta(html, "og:site_name")?.takeIf { platform == "Web" }
                if (thumb == null) thumb = meta(html, "og:image") ?: meta(html, "twitter:image")
            }
        }
        if (caption == null && thumb == null) throw PostException("Couldn't read that post (it may be private, or the site turned the app away)")
        return Post(url, platform, creator, caption?.let { android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim() }, thumb)
    }

    /** A Reddit post (title and text, its list's tables and links turned into "Title by Author" lines), or null. */
    private fun redditPost(url: String): Post? {
        val clean = url.substringBefore('?').substringBefore('#').trimEnd('/')
        if ("/comments/" !in clean) return null
        val r = Http.request("GET", "$clean.json?raw_json=1&limit=1", mapOf("Accept" to "application/json", "User-Agent" to "Readync/4 (Android; books in a post)"), timeoutMs = 15_000)
        if (!r.ok) return null
        val d = JSONArray(r.body).optJSONObject(0)?.optJSONObject("data")?.optJSONArray("children")?.optJSONObject(0)?.optJSONObject("data") ?: return null
        val title = d.optString("title").trim()
        val body = redditList(d.optString("selftext"))
        val thumb = d.optJSONObject("preview")?.optJSONArray("images")?.optJSONObject(0)?.optJSONObject("source")?.optString("url")?.ifBlank { null }
            ?: d.optString("url_overridden_by_dest").takeIf { RX_IMAGE_URL.containsMatchIn(it) }
        val who = d.optString("author").takeIf { it.isNotBlank() && it != "[deleted]" }?.let { "u/$it" }
        val sub = d.optString("subreddit").ifBlank { null }?.let { "r/$it" }
        return Post(clean, "Reddit", listOfNotNull(who, sub).joinToString(" · ").ifBlank { null }, listOf(title, body).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { null }, thumb)
    }

    private val RX_IMAGE_URL = Regex("""(?i)\.(?:jpe?g|png|webp)(?:\?|$)""")
    private val MD_LINK = Regex("""\[([^\]]+)]\([^)]*\)""")

    /**
     * A Reddit post's markdown as lines the finder reads: a table's rows as "Title by Author" (by its
     * header's Title/Book and Author columns), links as their words, bold and headings plain.
     */
    fun redditList(md: String): String {
        val out = ArrayList<String>()
        var titleCol = -1; var authorCol = -1; var inTable = false
        fun cells(l: String) = l.trim().trim('|').split('|').map { MD_LINK.replace(it, "$1").replace("**", "").replace("*", "").trim() }
        for (raw in md.lines()) {
            val l = raw.trim()
            if (l.startsWith("|") || (l.count { it == '|' } >= 2 && !l.startsWith("http"))) {
                val cs = cells(l)
                if (cs.all { it.matches(Regex("^:?-+:?$")) || it.isEmpty() }) continue
                if (!inTable) {
                    inTable = true
                    titleCol = cs.indexOfFirst { it.contains("title", true) || it.equals("book", true) || it.contains("book name", true) }
                    authorCol = cs.indexOfFirst { it.contains("author", true) || it.contains("writer", true) }
                    if (titleCol >= 0) continue
                }
                val t = cs.getOrNull(if (titleCol >= 0) titleCol else 0)?.takeIf { it.length >= 2 } ?: continue
                val a = cs.getOrNull(authorCol)?.takeIf { authorCol >= 0 && it.length >= 2 }
                out += if (a != null) "$t by $a" else t
                continue
            }
            inTable = false; titleCol = -1; authorCol = -1
            val plain = MD_LINK.replace(l, "$1").replace("**", "").replace(Regex("^#+\\s*"), "").replace(Regex("^[-*+]\\s+"), "").trim()
            if (plain.isNotEmpty() && !plain.startsWith("http")) out += plain
        }
        return out.joinToString("\n")
    }

    private fun meta(html: String, prop: String): String? =
        (Regex("""<meta[^>]+(?:property|name)=["']${Regex.escape(prop)}["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']${Regex.escape(prop)}["']""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1))
            // Addresses in a page's tags carry "&amp;": a picture's signed address doesn't load with it.
            ?.replace("&amp;", "&")?.replace("&#38;", "&")?.replace("&#x2F;", "/")
            // And words in them, entities ("you&#x27;re", "&#064;torbooks", "&quot;").
            ?.let { v -> android.text.Html.fromHtml(v, android.text.Html.FROM_HTML_MODE_LEGACY).toString().takeIf { prop.endsWith("image") .not() } ?: v }

    /**
     * The post's pictures, best first: every picture of an Instagram post (a carousel's too, at full
     * size) where its embed page gives them, then the preview the link shows. Blocking.
     */
    fun pictures(post: Post): List<String> {
        val out = ArrayList<String>()
        if (post.platform == "Instagram") {
            igCode(post.url)?.let { igSeen[it] }?.let { out += it.pictures }
            if (out.isEmpty()) RX_1.find(post.url)?.groupValues?.get(1)?.let { code ->
                runCatching {
                    Http.request("GET", "https://www.instagram.com/p/$code/embed/captioned/", mapOf("Accept" to "text/html", "Accept-Language" to "en-IN,en;q=0.9"), timeoutMs = 15_000).body
                }.getOrNull()?.let { out += instagramPictures(it) }
            }
        }
        if (post.platform == "Threads") {
            // Threads' embed page carries every picture of a post (its page only the first).
            RX_10.find(post.url)?.let { m ->
                runCatching {
                    Http.request("GET", "https://www.threads.com/${m.groupValues[1]}/post/${m.groupValues[2]}/embed", mapOf("User-Agent" to Http.PLAIN_UA, "Accept" to "text/html"), timeoutMs = 15_000).body
                }.getOrNull()?.let { html ->
                    RX_11.findAll(html.replace("&amp;", "&")).map { it.value }
                        .distinctBy { it.substringBefore('?').substringAfterLast('/') }.forEach { out += it }
                }
            }
        }
        post.thumbnail?.let { out += it }
        // The same picture at two sizes has the same file name.
        return out.distinctBy { it.substringBefore('?').substringAfterLast('/') }.take(12)
    }

    /** The pictures an Instagram embed page carries: the carousel's full-size ones, else the one shown. */
    internal fun instagramPictures(html: String): List<String> {
        var t = html
        repeat(3) {
            t = t.replace("\\\\/", "/").replace("\\/", "/").replace("\\\\u0026", "&").replace("\\u0026", "&").replace("\\\"", "\"")
        }
        t = t.replace("&amp;", "&")
        val urls = ArrayList<String>()
        RX_12.findAll(t).forEach { urls += it.groupValues[1] }
        RX_13.findAll(t).forEach { m ->
            val tag = m.value
            val best = Regex("srcset=\"([^\"]+)\"").find(tag)?.groupValues?.get(1)?.split(',')?.map { it.trim() }
                ?.maxByOrNull { it.substringAfterLast(' ').removeSuffix("w").toIntOrNull() ?: 0 }?.substringBefore(' ')
            (best ?: RX_14.find(tag)?.groupValues?.get(1))?.let { urls += it }
        }
        return urls.filter { it.startsWith("https://") }
    }

    /**
     * The words on the post's pictures (a cover or a stack of books often names them), read on the
     * phone. Small pictures are enlarged first (the reader misses small letters), and each picture's
     * biggest lettering, put together top to bottom (a cover's title over two or three lines), comes first.
     */
    suspend fun pictureText(context: Context, urls: List<String>): List<String> {
        val out = ArrayList<String>()
        for ((i, u) in urls.withIndex()) {
            val f = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val bytes = runCatching { Http.bytes(u, maxBytes = 8_000_000) }.getOrNull() ?: return@withContext null
                File(context.cacheDir, "post-pic-$i.jpg").also { sharpened(it, bytes) }
            } ?: continue
            val lines = runCatching { io.github.prithirajn.readync.ui.PageScanner.read(context, android.net.Uri.fromFile(f)) }.getOrDefault(emptyList())
            f.delete()
            biggestLettering(lines)?.let { out += it }
            out += lines.map { it.text.trim() }.filter { it.length >= 3 }
        }
        return out.distinct()
    }

    /** Writes [bytes] to [f], enlarged up to three times when the picture is under 1000 pixels wide. */
    private fun sharpened(f: File, bytes: ByteArray) {
        val bmp = runCatching { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        if (bmp == null || bmp.width >= 1000) { f.writeBytes(bytes); bmp?.recycle(); return }
        val k = minOf(3f, 1400f / bmp.width)
        val big = runCatching { android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true) }.getOrNull()
        if (big == null) { f.writeBytes(bytes); bmp.recycle(); return }
        f.outputStream().use { big.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }
        if (big !== bmp) big.recycle()
        bmp.recycle()
    }

    /** A picture's tallest lines (within a third of the tallest), top to bottom, as one: usually a cover's title. */
    internal fun biggestLettering(lines: List<io.github.prithirajn.readync.sync.PageReader.Line>): String? {
        val words = lines.filter { it.text.trim().length >= 2 }
        if (words.size < 2) return null
        val max = words.maxOf { it.bottom - it.top }
        val tall = words.filter { it.bottom - it.top >= max * 0.7f }.sortedBy { it.top }
        if (tall.size !in 2..5) return null
        return tall.joinToString(" ") { it.text.trim() }.takeIf { it.split(' ').size in 2..10 }
    }

    /**
     * The books the on-device model sees in pictures (a cover with no readable title, a shelf), when
     * it can see pictures (Gemma 4): its "Title — Author" guesses, each still checked like the rest.
     */
    suspend fun coverGuesses(context: Context, files: List<File>, caption: String? = null, author: String? = null, sellerList: Boolean = false, video: Boolean = false, onPicture: (Int, Int) -> Unit = { _, _ -> }): List<Guess> {
        val m = io.github.prithirajn.readync.ai.Ai.model() ?: return emptyList()
        // What the post says, to settle a half-read title or an author (it doesn't add books by itself).
        val context0 = listOfNotNull(
            caption?.takeIf { it.isNotBlank() }?.let { "The post's caption: \"${it.take(600)}\"" },
            author?.let { "The post is about the author $it." },
        ).joinToString("\n")
        val prompt = """List the books this social media post is showing off: the cover facing the camera, books held up, a stack being shown${if (sellerList) ", every book laid out for sale" else ""}. Read the titles and authors on covers and on spines, upright or sideways.
Rules:
- A book only on a shelf in the background, not the one being shown, goes in with "featured": false.${if (video) """
- This is a frame of a video. Only a book held up, pointed at, or filling the middle of the frame is "featured": true. Books on shelves behind the person, even readable ones, are "featured": false. If no book is being shown in this frame (someone talking), every book in it is "featured": false.""" else ""}
- Use what you know about a book only when you're sure (a distinctive cover and part of its title). If a title is too blurred or cut off to be sure, leave the book out. Never make up a title.
- "From the author of X" on a cover: X is another book, not this one.
${if (context0.isNotEmpty()) context0 + "\n" else ""}Answer with JSON only, no other words:
{"books":[{"title":"…","author":"… or null","featured":true,"confidence":"high|medium|low","visible_text":"the words you can read on it"}]}
At most six books. With none you're sure of: {"books":[]}"""
        val out = ArrayList<Pair<Guess, Boolean>>()
        val frameOf = ArrayList<Int>()
        for ((n, f) in files.take(8).withIndex()) {
            onPicture(n + 1, minOf(files.size, 8))
            val tried = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { m.look(f.path, prompt) } }
            tried.exceptionOrNull()?.let { android.util.Log.w("CoverGrid", "AI picture ${n + 1} failed: $it") }
            // A model that can't see pictures: no use asking about the rest. One picture it couldn't take: the next.
            val reply = tried.getOrNull() ?: if (tried.isSuccess) return out.map { it.first } else continue
            android.util.Log.i("CoverGrid", "AI picture ${n + 1}: " + reply.replace('\n', ' ').take(600))
            val books = runCatching {
                val json = reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1)
                JSONObject(json).optJSONArray("books")
            }.getOrNull()
            if (books != null) {
                for (i in 0 until books.length()) {
                    val b = books.optJSONObject(i) ?: continue
                    val title = b.optString("title").takeIf { it.isNotBlank() && it != "null" }?.trim('"', '“', '”', ' ') ?: continue
                    if (b.optString("confidence").equals("low", true)) continue
                    val by = b.optString("author").takeIf { it.isNotBlank() && it != "null" }?.trim()
                    out += Guess(title, by, "cover") to (b.opt("featured") != false && b.optString("featured") != "false")
                    frameOf += n
                }
            } else {
                // Not JSON after all: read it as "Title — Author" lines.
                reply.lines().forEach { l ->
                    val t = l.replace(RX_15, "").trim().trim('*')
                    if (t.isEmpty() || t.equals("NONE", true) || t.startsWith("{") || t.startsWith("}")) return@forEach
                    val parts = t.split(RX_16, limit = 2)
                    val title = parts[0].trim('"', '“', '”', ' ')
                    if (title.length >= 2) { out += Guess(title, parts.getOrNull(1)?.trim()?.ifBlank { null }, "cover") to true; frameOf += n }
                }
            }
        }
        if (video) {
            // A video's frames (5 Dec): a book the model called background in any frame is the shelf
            // behind (it gets called "shown" in frames where nothing else is). And a book in nearly
            // every frame while others come and go is the shelf too; when all of them stay (one stack
            // shown throughout), they're all kept.
            val key = { g: Guess -> letters(Matcher.baseTitle(g.query)) }
            val behind = out.filter { !it.second }.map { key(it.first) }.toSet()
            val frames = frameOf.toSet().size
            val inFrames = out.indices.groupBy { key(out[it].first) }.mapValues { (_, ix) -> ix.map { frameOf[it] }.toSet().size }
            val stays = if (frames >= 4 && inFrames.values.any { it * 10 <= frames * 4 }) inFrames.filterValues { it * 10 >= frames * 6 }.keys else emptySet()
            val front = out.filter { key(it.first) !in behind && key(it.first) !in stays }
            android.util.Log.i("CoverGrid", "video: behind=$behind stays=$stays kept=${front.map { it.first.query }.distinct()}")
            return front.map { it.first }.distinctBy { letters(it.query) }
        }
        // The books being shown, when the model told them apart from the shelf behind; else everything it named.
        val shown = out.filter { it.second }.ifEmpty { out }
        return shown.map { it.first }.distinctBy { letters(it.query) }
    }

    /** The post's pictures saved for the model to look at (the first few). */
    private suspend fun pictureFiles(context: Context, urls: List<String>, max: Int = 3): List<File> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val got = urls.take(max + 4).mapIndexedNotNull { i, u ->
            val bytes = runCatching { Http.bytes(u, maxBytes = 8_000_000) }.getOrNull() ?: return@mapIndexedNotNull null
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            Triple(i, bytes, o.outWidth)
        }
        // A carousel's small preview copies (240 px) of slides already here at full size: left out.
        val big = got.any { it.third >= 400 }
        // Written as JPEG whatever it came as (X sends WebP, which the model's picture reader turns down).
        got.filter { !big || it.third >= 400 }.take(max).mapNotNull { (i, bytes, _) ->
            val f = File(context.cacheDir, "post-look-$i.jpg")
            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@mapNotNull null
            runCatching { f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) } }
            bmp.recycle()
            f.takeIf { it.length() > 0 }
        }
    }

    // ---- picking the names out ----

    /** A name to check: its title, author when given, where it came from, and the account it was credited to ("by @someone"). */
    data class Guess(val query: String, val author: String?, val from: String, val handle: String? = null)

    private val NOT_BOOKS = setOf(
        "booktok", "bookstagram", "booktube", "books", "book", "reading", "reader", "readers", "bookish", "booklover", "bookworm",
        "fantasy", "romance", "romantasy", "thriller", "fyp", "foryou", "foryoupage", "viral", "tbr", "booktoker", "bookrecs",
        "bookrecommendations", "bookreview", "reels", "explore", "trending", "fiction", "scifi", "horror", "darkromance", "spicybooks",
        "kindle", "kindleunlimited", "audiobook", "audiobooks", "booksbooksbooks", "currentlyreading", "readingvlog", "bookhaul",
        // Shops, subscription boxes and edition talk, not books.
        "brokenbinding", "thebrokenbinding", "illumicrate", "fairyloot", "owlcrate", "litjoy", "litjoycrate", "goldsboro", "goldsborobooks",
        "waterstones", "barnesandnoble", "bookshop", "specialedition", "specialeditions", "sprayededges", "sprayedges", "bookunboxing", "unboxing",
    )

    /** The names a post's caption and picture give, most likely first. */
    fun guesses(caption: String?, picture: List<String>, authors: List<String> = pricedNames(caption)): List<Guess> {
        val out = LinkedHashMap<String, Guess>()
        fun add(q: String, a: String?, from: String, handle: String? = null) {
            val t = q.replace(RX_17, "").replace(RX_18, "").trim()
            if (t.length < 3 || t.split(' ').size > 12) return
            if (t.lowercase().replace(" ", "") in NOT_BOOKS) return
            out.putIfAbsent(t.lowercase(), Guess(t, a?.trim()?.takeIf { it.length in 3..60 }, from, handle))
        }
        // A seller's "Vogt - 300" lines name who wrote the books, not what they are: left out here.
        val text = caption.orEmpty().lines().filterNot { PRICED.containsMatchIn(it) }.joinToString("\n").replace(PRICED_INLINE, " ")
        // "Title by Author" (also "Title - Author" on a list line).
        for (line in text.split('\n', '•', '|')) {
            RX_19.findAll(line).forEach { m ->
                // "Behold the cover of Last Song of Ash by aptshadow": the title is the name-like end of the
                // phrase, and an account's handle (one word, small letters or @) isn't the author.
                val a = nameRun(m.groupValues[2].trim())
                val handle = a.startsWith("@") || (!a.contains(' ') && (a.first().isLowerCase() || a.any { it == '_' || it.isDigit() }))
                // An account credited as the author: the rest of its handle after the words ("@david.scott.hay.official").
                val full = if (a.startsWith("@")) RX_20.find(line, m.range.first + m.value.indexOf(a))?.value ?: a else a
                add(titleTail(m.groupValues[1]).ifBlank { m.groupValues[1] }, a.takeUnless { handle || a.first().isLowerCase() }, "caption", full.takeIf { handle })
            }
        }
        // Quoted titles.
        RX_21.findAll(text).forEach { add(it.groupValues[1], null, "caption") }
        // Numbered or bulleted list lines.
        for (line in text.split('\n')) {
            RX_22.find(line)?.let { add(it.groupValues[1].substringBefore(" by ").substringBefore(" - "), it.groupValues[1].substringAfter(" by ", "").ifBlank { null }, "caption") }
        }
        // The picture's lines: two or three words or more, in title or capital letters (not the app's
        // own buttons and counts: likes, follow, reply, views…).
        val chrome = Regex("(?i)^(follow|following|reply|replies|share|like[sd]?|views?|comments?|send|save|repost|more|original audio|see translation|add comment|suggested|sponsored)\\b|\\b\\d+(\\.\\d+)?[KkMm]\\b|^@")
        // A line with one of the post's authors in it ("IAN WATSON THE BOOK OF BEING"): the rest is the
        // title, checked with that author. A line that's only the author ("A.E. van Vogt") isn't a title.
        fun authored(l: String): Pair<String, String>? {
            for (a in authors) withoutAuthor(l, a)?.let { return it to a }
            return null
        }
        fun onlyAuthor(l: String) = authors.any { a -> withoutAuthor(l, a) == "" }
        for (l in picture) {
            val byAuthor = authored(l)
            if (byAuthor != null) { if (byAuthor.first.isNotEmpty()) add(byAuthor.first, byAuthor.second, "picture"); continue }
            if (l.split(' ').size in 2..8 && RX_23.containsMatchIn(l) && !chrome.containsMatchIn(l)) add(l, null, "picture")
        }
        // A cover's title is often split over lines ("LAST SONG" / "OF ASH"): neighbouring short lines put together.
        val short = picture.map { it.trim() }
        for (i in short.indices) for (n in 2..3) {
            if (i + n > short.size) continue
            val part = short.subList(i, i + n)
            if (part.any { it.split(' ').size > 4 || chrome.containsMatchIn(it) || !RX_24.containsMatchIn(it) }) continue
            val joined = part.joinToString(" ")
            val byAuthor = authored(joined)
            if (byAuthor != null) { if (byAuthor.first.split(' ').size in 2..8) add(byAuthor.first, byAuthor.second, "picture"); continue }
            if (part.any { onlyAuthor(it) }) continue
            if (joined.split(' ').size in 2..8 && RX_23.containsMatchIn(joined)) add(joined, null, "picture")
        }
        // Hashtags that name a book or series (#fourthwing), after the rest; by the post's author when it names one.
        val about = postAuthor(caption)
        RX_25.findAll(text).map { it.groupValues[1] }.forEach { h ->
            if (about != null && letters(h) == letters(about)) return@forEach
            if (h.lowercase() !in NOT_BOOKS && !h.lowercase().startsWith("book")) add(h.replace(RX_26, "$1 $2"), about, "hashtag")
        }
        return out.values.toList()
    }

    /** A seller's list line: a name, then its price ("Vogt - 300", "Ian Watson - ₹200 each"). */
    private val PRICED = Regex("""(?i)^\s*([\p{L}][\p{L}.' ]{1,40}?)\s*[-–—:=]\s*(?:₹|rs\.?|inr|\$|£|€)?\s*\d{2,6}\s*(?:/-)?\s*(?:each|only|rs|inr|/-)?\s*$""")

    /**
     * The same, inside running text: a post's caption read from its page arrives as one line
     * ("Vogt - 300 Cj Cherryh - 300 Ian Watson - 200 each"), each name in capitals before its price.
     */
    private val PRICED_INLINE = Regex("""\b([A-Z][\p{L}.']*(?:\s+[A-Z][\p{L}.']*){0,3})\s*[-–—:=]\s*(?:₹|[Rr]s\.?|INR|\$|£|€)?\s*\d{2,6}\b(?:\s*/-)?(?:\s+each)?""")

    /** The authors a seller's post lists with prices: who wrote the books it shows, not their titles. */
    fun pricedNames(caption: String?): List<String> {
        val text = caption.orEmpty()
        val byLine = text.lines().mapNotNull { PRICED.find(it)?.groupValues?.get(1)?.trim() }
        val inline = PRICED_INLINE.findAll(text).map { it.groupValues[1].trim() }.toList()
        return (byLine + inline).filter { it.split(' ').size <= 4 && letters(it).length >= 3 }
            .filterNot { it.lowercase() in setOf("likes", "comments", "comment", "views", "rs", "price") }
            .distinctBy { letters(it) }
    }

    private val PARTICLES = setOf("van", "von", "de", "der", "den", "la", "le", "du", "di", "da", "del", "st", "st.", "mc", "mac", "and", "&")

    /**
     * [line] with [author] taken out: what's left (maybe nothing), or null when the author isn't in it.
     * The author is found by their surname; the initials, first names and "van"s before it go with it.
     */
    internal fun withoutAuthor(line: String, author: String): String? {
        val words = line.trim().split(RX_27).filter { it.isNotEmpty() }
        val names = author.split(RX_28).map { letters(it) }.filter { it.isNotEmpty() }
        val surname = names.lastOrNull()?.takeIf { it.length >= 3 } ?: return null
        val at = words.indexOfFirst { letters(it) == surname }
        if (at < 0) return null
        var from = at
        while (from > 0) {
            val w = words[from - 1]
            val l = letters(w)
            val initials = Regex("^([A-Za-z]\\.){1,3}$").matches(w) || (l.length <= 2 && w.all { it.isUpperCase() || it == '.' })
            if (l in names || l in PARTICLES || w.lowercase() in PARTICLES || initials) from-- else break
        }
        // A co-author written next to it ("C.J. Cherryh Mercedes Lackey") is left in: the title is the longer side.
        val before = words.subList(0, from)
        val after = words.subList(at + 1, words.size)
        val rest = if (after.size >= before.size) after else before
        return rest.joinToString(" ").trim().trim('-', '–', '—', ':', ',', ' ')
    }

    /** A "book" whose title is only a person the post names as an author ("A. E. van Vogt"): not one of its books. */
    fun isAuthorName(title: String, authors: Collection<String>): Boolean {
        val t = letters(Matcher.baseTitle(title))
        if (t.isEmpty() || title.trim().split(RX_27).size > 5) return false
        return authors.any { a ->
            val surname = a.split(RX_28).map { letters(it) }.lastOrNull { it.isNotEmpty() } ?: return@any false
            surname.length >= 3 && (t == letters(a) || t.endsWith(surname))
        }
    }

    /** The names the on-device AI reads out of the caption and picture text, as "Title — Author" lines. */
    fun aiGuesses(caption: String?, picture: List<String>): List<Guess> {
        val m = io.github.prithirajn.readync.ai.Ai.model() ?: return emptyList()
        val prompt = """List the books this social media post is about. Use the caption and the words read from the post's picture.
Leave out books it only compares them to ("X meets Y", "for fans of X"), an author's other books ("from the author of X"), and anything you'd be guessing. Never make up a title.
Write one book per line as: Title — Author (leave the author out if it isn't given). Write nothing else. If no book is named, write NONE.

Caption:
${caption.orEmpty().take(1500)}

Words on the picture:
${picture.joinToString("\n").take(800)}"""
        val raw = runCatching { m.generate(prompt) }.getOrNull() ?: return emptyList()
        if (raw.trim().equals("NONE", true)) return emptyList()
        return raw.lines().mapNotNull { l ->
            val t = l.replace(RX_15, "").trim()
            if (t.isEmpty() || t.equals("NONE", true)) return@mapNotNull null
            val parts = t.split(RX_16, limit = 2)
            Guess(parts[0].trim('"', '“', '”', ' '), parts.getOrNull(1)?.trim(), "ai")
        }.take(20)
    }

    private val SMALL_WORDS = setOf("of", "the", "a", "an", "and", "in", "on", "to", "for", "at", "or", "with", "from", "into", "&")

    /** The name-like end of a phrase: "Behold the cover of Last Song of Ash" -> "Last Song of Ash". */
    fun titleTail(phrase: String): String {
        val w = phrase.trim().split(RX_27).filter { it.isNotEmpty() }
        var i = w.size
        while (i > 0) {
            val x = w[i - 1]
            if (x.first().isUpperCase() || x.first().isDigit() || x.lowercase() in SMALL_WORDS) i-- else break
        }
        var start = i
        while (start < w.size && w[start].lowercase() in SMALL_WORDS && !w[start].first().isUpperCase()) start++
        return w.drop(start).joinToString(" ")
    }

    /**
     * Books a post only compares its book to ("X meets Y", "for fans of X", "perfect for readers of X"),
     * as letters: not the books the post is about.
     */
    private val NAME_PARTICLES = setOf("van", "von", "de", "der", "den", "la", "le", "du", "di", "da", "del", "st.", "mc", "mac", "bin", "al")

    /**
     * The name at the start of [raw]: its capitalised words (initials and "van"s included), up to the
     * first ordinary word ("Nat Cassidy yet" -> "Nat Cassidy"). A handle (@…, or one small word) as it is.
     */
    internal fun nameRun(raw: String): String {
        if (raw.startsWith("@") || !raw.contains(' ')) return raw
        val words = raw.split(RX_27)
        val kept = ArrayList<String>()
        for (w in words) {
            val ok = w.firstOrNull()?.isUpperCase() == true || (kept.isNotEmpty() && w.lowercase() in NAME_PARTICLES)
            if (!ok) break
            kept += w
        }
        return if (kept.isEmpty()) raw else kept.joinToString(" ")
    }

    /**
     * The author a post is about, when it names one both in its words and as a hashtag
     * ("…how I feel about Christopher Buehlman! #ChristopherBuehlman"): its hashtagged books are theirs.
     */
    fun postAuthor(caption: String?): String? {
        val text = caption ?: return null
        val plain = letters(text.replace(RX_29, " "))
        return RX_30.findAll(text).map { it.groupValues[1] }
            .firstOrNull { h -> h.lowercase() !in NOT_BOOKS && letters(h).length >= 8 && plain.contains(letters(h)) }
            ?.replace(RX_26, "$1 $2")
    }

    fun comparisons(caption: String?): Set<String> {
        val text = caption ?: return emptySet()
        val out = HashSet<String>()
        RX_31.findAll(text).forEach { m ->
            out += letters(titleTail(m.groupValues[1])); out += letters(m.groupValues[2].trim())
        }
        RX_32.findAll(text).forEach { m ->
            out += letters(m.groupValues[1].trim().trim('"', '“', '”'))
        }
        RX_33.findAll(text).forEach { m ->
            m.groupValues[1].split(RX_34).forEach { out += letters(it.trim().trim('"', '“', '”')) }
        }
        return out.filter { it.length >= 4 }.toSet()
    }

    /** A line on a cover that reads like its author's name ("ADRIAN TCHAIKOVSKY"), not its title or a blurb. */
    fun pictureAuthor(picture: List<String>, title: String): String? {
        val t = letters(title)
        val blurb = setOf("novel", "bestseller", "bestselling", "author", "times", "edition", "book", "books", "series", "story", "stories",
            "coming", "cover", "reveal", "new", "york", "sunday", "award", "winning", "winner", "of", "the", "and", "a", "an", "in", "presents")
        return picture.map { it.trim() }.firstOrNull { l ->
            val w = l.split(RX_27)
            w.size in 2..3 && w.all { x -> x.length >= 2 && x.all { it.isLetter() || it == '.' || it == '\'' || it == '-' } && x.lowercase() !in blurb } &&
                !t.contains(letters(l)) && !letters(l).contains(t)
        }?.split(RX_27)?.joinToString(" ") { x -> if (x.all { !it.isLowerCase() }) x.lowercase().replaceFirstChar { it.uppercase() } else x }
    }

    /**
     * Names the catalogue doesn't know yet (a cover reveal for next year's book) that the post's caption
     * gives and its picture shows too: kept, as the post names them, with the cover's author line.
     */
    fun unlisted(guesses: List<Guess>, picture: List<String>, found: List<Found>, thumb: String?, caption: String? = null): List<Found> {
        val seen = letters(picture.joinToString(" "))
        val have = found.map { letters(Matcher.baseTitle(it.title)) }.toSet()
        // A post plainly about a book (its cover, a paperback, a release): "Title by @account" counts on its own.
        val aboutABook = caption?.let { BOOK_WORDS.containsMatchIn(it) } == true
        return guesses.asSequence()
            .filter { it.from == "caption" && letters(it.query).length >= 6 && letters(it.query) !in have }
            .filter { g -> (seen.isNotEmpty() && seen.contains(letters(g.query))) || (aboutABook && g.handle != null && g.query.first().isUpperCase()) }
            .distinctBy { letters(it.query) }
            .take(2)
            .map { g -> Found(g.query, g.author ?: pictureAuthor(picture, g.query) ?: g.handle?.let(::nameOfHandle), thumb, null, null, "caption") }
            .toList()
    }

    private val BOOK_WORDS = Regex("(?i)\\b(cover|paperback|hardcover|hardback|novel|book|preorder|pre-order|out now|release|releases|available|coming|debut|ARC|edition|signed|chapter)\\b")

    /** An author's name from their account: "@david.scott.hay.official" -> David Scott Hay. */
    fun nameOfHandle(handle: String): String? {
        val words = handle.removePrefix("@").split('.', '_').filter { it.isNotBlank() }
            .filter { it.lowercase() !in setOf("official", "author", "writes", "writer", "books", "book", "the", "real", "iam", "art", "official1") && it.all { c -> c.isLetter() } }
        if (words.size !in 2..4) return null
        return words.joinToString(" ") { it.lowercase().replaceFirstChar { c -> c.uppercase() } }
    }

    // ---- checking each against a catalogue ----

    private fun letters(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** The book [g] names, from Google Books, else Open Library, when one clearly is it. Blocking. */
    fun verify(g: Guess): Found? = runCatching { goodreads(g) }.getOrNull() ?: runCatching { google(g) }.getOrNull() ?: runCatching { openLibrary(g) }.getOrNull()

    /**
     * Goodreads' search-box suggestions first: ranked by how many readers a book has, so a bare
     * title in a seller's list ("Mother knows best") finds the book people mean, and new small-press
     * books are there (Google's keyless quota is often used up, and Open Library lacks them).
     */
    private fun goodreads(g: Guess): Found? {
        val q = listOfNotNull(g.query, g.author).joinToString(" ")
        val r = Http.request("GET", "https://www.goodreads.com/book/auto_complete?format=json&q=" + URLEncoder.encode(q, "UTF-8"),
            mapOf("User-Agent" to GR_UA, "Accept" to "application/json"), timeoutMs = 12_000)
        if (!r.ok) return null
        val hits0 = runCatching { JSONArray(r.body) }.getOrNull() ?: return null
        // A volume named in brackets ("Samagra (Vol. 4)", "(চতুর্থ খণ্ড)"): that volume's listing first.
        val vol = Regex("\\(([^)]+)\\)").find(g.query)?.groupValues?.get(1)?.let { letters(it) }?.takeIf { it.length >= 2 }
        val order = (0 until hits0.length()).mapNotNull { hits0.optJSONObject(it) }
            .sortedBy { h -> if (vol != null && letters(h.optString("title")).contains(vol)) 0 else 1 }
        val hits = JSONArray(order)
        for (i in 0 until hits.length()) {
            val h = hits.optJSONObject(i) ?: continue
            val title = unescape(h.optString("bookTitleBare").ifBlank { h.optString("title") }).ifBlank { continue }
            val author = unescape(h.optJSONObject("author")?.optString("name").orEmpty()).replace(RX_27, " ").trim()
            if (author.isBlank() || author == "Unknown Author" || title.contains(" by ", ignoreCase = true)) continue
            // Box sets and collections name the book inside them: not the book.
            if (RX_35.containsMatchIn(title)) continue
            if (!titleFits(g, title)) continue
            if (g.author != null && !letters(author).contains(letters(g.author).takeLast(5))) continue
            val cover = h.optString("imageUrl").takeIf { it.startsWith("http") && !it.contains("nophoto") }?.replace(RX_36, ".")
            return Found(title, author, cover, null, h.optInt("numPages").takeIf { it > 0 }, g.from)
        }
        return null
    }

    /** Goodreads' "Wi&#347;niewska" as "Wiśniewska". */
    internal fun unescape(s: String): String = if ('&' in s) android.text.Html.fromHtml(s, android.text.Html.FROM_HTML_MODE_LEGACY).toString() else s

    /** A catalogue's long edition title cut to the book's own ("Wicker: Der Ehemann aus Korb und weitere Stories | …" → "Wicker"). */
    internal fun tidyTitle(t: String): String {
        val main = t.substringBefore(':').substringBefore(" | ").trim()
        return if (t.length > 50 && main.length >= 2 && main.length < t.length) main else t
    }

    private const val GR_UA = Http.DESKTOP_UA

    /** Whether a catalogue's [title] is the name [g] gives (the whole title, or its start). */
    private fun titleFits(g: Guess, title: String): Boolean {
        val want = letters(g.query)
        val have = letters(Matcher.baseTitle(title))
        return when (g.from) {
            "hashtag", "picture", "cover" -> have == want || (have.length >= 6 && want.startsWith(have))
            else -> have == want || (have.length >= 5 && (want.startsWith(have) || have.startsWith(want)))
        }
    }

    /** Open Library's search, for books Google Books doesn't list (or when it turns the app away). */
    private fun openLibrary(g: Guess): Found? {
        val q = "title=" + URLEncoder.encode(g.query, "UTF-8") + (g.author?.let { "&author=" + URLEncoder.encode(it, "UTF-8") } ?: "")
        val j = JSONObject(Http.request("GET", "https://openlibrary.org/search.json?$q&limit=5&fields=title,author_name,isbn,cover_i,number_of_pages_median", timeoutMs = 12_000).body)
        val docs = j.optJSONArray("docs") ?: return null
        for (i in 0 until docs.length()) {
            val d = docs.optJSONObject(i) ?: continue
            val title = d.optString("title").ifBlank { continue }
            if (!titleFits(g, title)) continue
            val authors = d.optJSONArray("author_name")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            if (g.author != null && authors.isNotEmpty() && authors.none { a -> letters(a).contains(letters(g.author).takeLast(5)) }) continue
            val isbn = d.optJSONArray("isbn")?.let { a -> (0 until a.length()).map { a.optString(it) }.firstOrNull { it.length == 13 } }
            val cover = d.optInt("cover_i").takeIf { it > 0 }?.let { "https://covers.openlibrary.org/b/id/$it-L.jpg" }
            return Found(title, authors.firstOrNull() ?: g.author, cover, isbn, d.optInt("number_of_pages_median").takeIf { it > 0 }, g.from)
        }
        return null
    }

    private fun google(g: Guess): Found? {
        val q = buildString {
            append("intitle:").append(g.query)
            g.author?.let { append(" inauthor:").append(it) }
        }
        val j = runCatching {
            JSONObject(Http.request("GET", "https://www.googleapis.com/books/v1/volumes?maxResults=5&printType=books&q=" + URLEncoder.encode(q, "UTF-8"), timeoutMs = 12_000).body)
        }.getOrNull() ?: return null
        val items = j.optJSONArray("items") ?: return null
        val want = letters(g.query)
        for (i in 0 until items.length()) {
            val v = items.optJSONObject(i)?.optJSONObject("volumeInfo") ?: continue
            val title = v.optString("title").ifBlank { continue }
            val have = letters(Matcher.baseTitle(title))
            // The name has to be the book's title (or its title the name), not just share a word with it;
            // a hashtag or a line off the picture has to be the whole title.
            val ok = when (g.from) {
                "hashtag", "picture", "cover" -> have == want || (have.length >= 6 && want.startsWith(have))
                else -> have == want || (have.length >= 5 && (want.startsWith(have) || have.startsWith(want)))
            }
            if (!ok) continue
            val authors = v.optJSONArray("authors")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            if (g.author != null && authors.isNotEmpty() && authors.none { a -> letters(a).contains(letters(g.author).takeLast(5)) }) continue
            val isbn = v.optJSONArray("industryIdentifiers")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("type") == "ISBN_13" }?.optString("identifier")
            }
            val cover = v.optJSONObject("imageLinks")?.let { it.optString("thumbnail").ifBlank { it.optString("smallThumbnail") } }
                ?.ifBlank { null }?.replace("http://", "https://")?.replace("&edge=curl", "")
            return Found(title, authors.firstOrNull() ?: g.author, cover, isbn, v.optInt("pageCount").takeIf { it > 0 }, g.from)
        }
        return null
    }

    /**
     * One name you picked or typed (a line read off the picture, a title): checked against Google
     * Books, with and without the author; kept as written when the catalogue doesn't have it yet. Blocking.
     */
    fun lookUp(name: String, author: String? = null): Found {
        val q = name.trim()
        val g = Guess(q, author?.trim()?.ifBlank { null }, "caption")
        return runCatching { verify(g) }.getOrNull()
            ?: g.author?.let { runCatching { verify(g.copy(author = null)) }.getOrNull() }
            ?: Found(if (q.none { it.isLowerCase() }) q.lowercase().split(' ').joinToString(" ") { w -> if (w in SMALL_WORDS) w else w.replaceFirstChar { it.uppercase() } }.replaceFirstChar { it.uppercase() } else q,
                g.author, null, null, null, "typed")
    }

    /** The book a quote is from (Goodreads' quotes), checked like a book named in a post. */
    suspend fun fromQuote(text: String, progress: (String) -> Unit = {}): Trap {
        progress("Finding which book that's from")
        val now = System.currentTimeMillis() / 1000
        val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { quoteBook(text) }
        return Trap(Post("quote:" + text, "Quote", null, text.take(600), null), listOfNotNull(found), now, emptyList())
    }

    /** The book [text] is quoted from, as found in a post ("quote"), or null. */
    internal fun quoteBook(text: String): Found? {
        val hit = runCatching { QuoteFinder.find(text) }.getOrNull() ?: return null
        val t = hit.title ?: return null
        return (runCatching { verify(Guess(t, hit.author, "quote")) }.getOrNull() ?: Found(t, hit.author, null, null, null, "quote")).copy(from = "quote")
    }

    /**
     * The books in screenshots or a screen recording of a post (shared to the app, or picked): the
     * words read on each picture, or on a frame of the recording about every second, on the phone.
     * A line seen in several frames comes first (a cover held up for a while beats a passing word).
     */
    suspend fun fromMedia(context: Context, uris: List<android.net.Uri>, progress: (String) -> Unit = {}): Trap {
        val counts = LinkedHashMap<String, Int>()
        val bySegment = HashMap<Int, Pair<Double, File>>()
        fun note(lines: List<String>) = lines.map { it.trim() }.filter { it.length >= 3 }.distinct().forEach { counts[it] = (counts[it] ?: 0) + 1 }
        var videos = 0
        var pictures = 0
        // A recording's sharpest frames (not ones blurred mid-pan), kept for the model to look at.
        val sharpFrames = ArrayList<Pair<Double, File>>()
        for ((n, uri) in uris.withIndex()) {
            val type = context.contentResolver.getType(uri)
                // A video downloaded to the cache (a reel's, pro) comes as a file, which has no type of its own.
                ?: if (uri.scheme == "file" && uri.path?.substringAfterLast('.')?.lowercase() in setOf("mp4", "webm", "mkv", "mov", "m4v", "3gp")) "video/file" else ""
            if (type.startsWith("video/")) {
                videos++
                progress("Reading the recording")
                val frames = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { videoFrames(context, uri) }
                for ((i, f) in frames.withIndex()) {
                    progress("Reading frame ${i + 1} of ${frames.size}")
                    val read = runCatching { io.github.prithirajn.readync.ui.PageScanner.read(context, android.net.Uri.fromFile(f)) }.getOrDefault(emptyList())
                    note(listOfNotNull(biggestLettering(read)) + read.map { it.text })
                    // Frames with words on them are the ones worth showing the model; the three sharpest kept.
                    // A reel's own video: the sharpest of each eighth of it instead, so a list shown one
                    // book after another is looked at all through, not eight times at its sharpest moment.
                    val sharp = if (read.isNotEmpty()) sharpness(f) else 0.0
                    if (uri.scheme == "file") {
                        val part = i * 8 / frames.size
                        val had = bySegment[part]
                        if (sharp > 0 && (had == null || sharp > had.first)) { had?.second?.delete(); bySegment[part] = sharp to f } else f.delete()
                        continue
                    }
                    if (sharp > 0 && (sharpFrames.size < 3 || sharp > sharpFrames.minOf { it.first })) {
                        sharpFrames += sharp to f
                        sharpFrames.sortByDescending { it.first }
                        while (sharpFrames.size > 3) sharpFrames.removeAt(sharpFrames.lastIndex).second.delete()
                    } else f.delete()
                }
                sharpFrames += bySegment.toSortedMap().values
                bySegment.clear()
            } else {
                pictures++
                progress("Reading picture ${n + 1} of ${uris.size}")
                val read = runCatching { io.github.prithirajn.readync.ui.PageScanner.read(context, uri) }.getOrDefault(emptyList())
                note(listOfNotNull(biggestLettering(read)) + read.map { it.text })
            }
        }
        val lines = counts.entries.sortedByDescending { it.value }.map { it.key }.take(120)
        progress("Picking out the books")
        val guesses = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            (aiGuesses(null, lines) + guesses(null, lines)).distinctBy { letters(it.query) }.take(30)
        }
        progress("Checking ${guesses.size} names against Google Books")
        val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            guesses.mapNotNull { g -> runCatching { verify(g) }.getOrNull() }
                .distinctBy { letters(Matcher.baseTitle(it.title)) + "|" + letters(it.author ?: "") }
        }
        // Nothing named in words: the model looks at the pictures (or a few frames), when it can.
        var foundAll = found
        // A video (5 Dec): the words read off its frames are mostly blurbs and spines half seen ("—David
        // Mitchell", "Sisters" of "Sisters in Yellow"), and each matched some other book. So the model
        // looks at its sharpest frames every time, and a name from the words alone stays only when the
        // model saw it too, or its whole title and its author's name are on the frames as they are.
        if (videos > 0 && sharpFrames.isNotEmpty() && io.github.prithirajn.readync.ai.Ai.model() != null) {
            progress("Looking at the frames")
            val frameFiles = sharpFrames.map { it.second }
            val seen = coverGuesses(context, frameFiles, video = true) { n, of -> progress("AI looking at frame $n of $of") }
            val saw = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                seen.mapNotNull { g -> runCatching { verify(g) ?: g.author?.let { verify(g.copy(author = null)) } }.getOrNull() }
                    .distinctBy { letters(Matcher.baseTitle(it.title)) }
            }
            val onFrames = lines.map { letters(it) }
            fun written(f: Found): Boolean {
                val t = letters(Matcher.baseTitle(f.title)).takeIf { it.length >= 8 } ?: return false
                val surname = f.author?.lowercase()?.split(RX_39)?.lastOrNull { it.length >= 3 }?.let(::letters) ?: return false
                return onFrames.any { t in it } && onFrames.any { surname in it } && !isAuthorName(f.title, emptyList())
            }
            val sawKeys = saw.map { letters(Matcher.baseTitle(it.title)) }.toSet()
            foundAll = saw + found.filter { f -> letters(Matcher.baseTitle(f.title)).let { k -> k !in sawKeys && written(f) } }
        } else if (found.isEmpty() && io.github.prithirajn.readync.ai.Ai.model() != null) {
            progress("Looking at the pictures")
            val files = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                uris.filter { !context.contentResolver.getType(it).orEmpty().startsWith("video/") }.take(3).mapIndexedNotNull { i, u ->
                    runCatching { context.contentResolver.openInputStream(u)?.use { inp -> File(context.cacheDir, "post-look-m$i.jpg").apply { outputStream().use { inp.copyTo(it) } } } }.getOrNull()
                } + sharpFrames.map { it.second }
            }
            val seen = coverGuesses(context, files)
            files.forEach { it.delete() }
            if (seen.isNotEmpty()) foundAll = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                seen.mapNotNull { g -> runCatching { verify(g) ?: g.author?.let { verify(g.copy(author = null)) } }.getOrNull() }
                    .distinctBy { letters(Matcher.baseTitle(it.title)) + "|" + letters(it.author ?: "") }
            }
        }
        // No book named or shown, but the picture is a quote (a quote card, a page): the book it's from.
        if (foundAll.isEmpty()) QuoteFinder.quoteIn(lines)?.let { q ->
            progress("Finding which book that quote is from")
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { quoteBook(q) }?.let { foundAll = listOf(it) }
        }
        val label = when {
            videos > 0 && pictures == 0 -> "Screen recording"
            videos == 0 -> if (pictures == 1) "Screenshot" else "$pictures screenshots"
            else -> "Recording and screenshots"
        }
        val now = System.currentTimeMillis() / 1000
        sharpFrames.forEach { it.second.delete() }
        return Trap(Post("media:$now", label, null, null, null), foundAll, now, lines.take(40))
    }

    /** A frame about every second of a recording (up to 45), as pictures in the app's cache. */
    /**
     * How sharp a picture is: the spread of its edges (variance of the Laplacian) on a small grey copy.
     * A frame blurred by a pan scores low.
     */
    private fun sharpness(f: File): Double {
        val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
        val bmp = android.graphics.BitmapFactory.decodeFile(f.path, o) ?: return 0.0
        val w = minOf(bmp.width, 320); val h = (bmp.height * w.toDouble() / bmp.width).toInt().coerceAtLeast(3)
        val small = android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true)
        val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== bmp) small.recycle(); bmp.recycle()
        val g = DoubleArray(px.size) { i -> val p = px[i]; 0.299 * ((p shr 16) and 0xFF) + 0.587 * ((p shr 8) and 0xFF) + 0.114 * (p and 0xFF) }
        var sum = 0.0; var sq = 0.0; var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val lap = g[i - 1] + g[i + 1] + g[i - w] + g[i + w] - 4 * g[i]
            sum += lap; sq += lap * lap; n++
        }
        if (n == 0) return 0.0
        val mean = sum / n
        return sq / n - mean * mean
    }

    private fun videoFrames(context: Context, uri: android.net.Uri): List<File> {
        val r = android.media.MediaMetadataRetriever()
        val out = ArrayList<File>()
        try {
            r.setDataSource(context, uri)
            val ms = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return emptyList()
            val step = maxOf(1000L, ms / 45)
            var t = 0L
            var i = 0
            while (t < ms && out.size < 45) {
                val bmp = r.getFrameAtTime(t * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (bmp != null) {
                    val f = File(context.cacheDir, "post-frame-$i.jpg")
                    f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                    bmp.recycle()
                    out += f; i++
                }
                t += step
            }
        } catch (_: Exception) {
        } finally {
            runCatching { r.release() }
        }
        return out
    }

    /** Every book in the post at [link], checked. Blocking (it reads, looks at the picture, asks Google Books). */
    suspend fun find(context: Context, link: String, progress: (String) -> Unit = {}, step: (String, Int, Int) -> Unit = { _, _, _ -> }): Trap {
        // A quote shared as words ("quote:" and the line): which book it's from.
        if (link.startsWith("quote:")) return fromQuote(link.removePrefix("quote:"), progress)
        progress("Reading the post")
        val post = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { read(context, link) }
        val urls = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { pictures(post) }
        progress(if (urls.size > 1) "Reading the words on its ${urls.size} pictures" else "Reading the words on its picture")
        val picture = pictureText(context, urls)
        // Covers set out side by side: each one found, read and looked up on its own.
        android.util.Log.i("CoverGrid", "post pictures: ${urls.size}")
        // Each cover's small picture is kept with the post, to show beside what it turned out to be.
        val keep = java.io.File(context.filesDir, "post-covers/" + Integer.toHexString(keyOf(link).hashCode()))
        keep.deleteRecursively()
        val read = runCatching {
            CoverGrid.read(context, urls, keep) { n, of -> step("Reading cover $n of $of", n, of) }
        }.onFailure { android.util.Log.w("CoverGrid", it) }.getOrDefault(emptyList())
        val covers = read.map { it.lines }
        // Each cover's answer (or none), in the covers' order.
        val perCover: MutableList<Found?> = if (covers.isEmpty()) mutableListOf() else {
            progress("Looking up the ${covers.size} covers in its pictures")
            val done = java.util.concurrent.atomic.AtomicInteger()
            val got = java.util.concurrent.atomic.AtomicInteger()
            step("Looking up cover 0 of ${covers.size}", 0, covers.size)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
                try {
                    covers.map { c -> pool.submit(java.util.concurrent.Callable {
                        runCatching { CoverGrid.lookUp(c) }.getOrNull().also { f ->
                            val n = done.incrementAndGet()
                            // "· 3 found": the live alert marks a dot on its bar for each book found.
                            val k = if (f != null) got.incrementAndGet() else got.get()
                            step("Looking up cover $n of ${covers.size}" + if (k > 0) " · $k found" else "", n, covers.size)
                        }
                    }) }.map { f -> runCatching { f.get(120, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull() }
                } finally { pool.shutdownNow() }
            }.toMutableList()
        }
        // Covers whose words found nothing (lettering too stylised to read as text): the on-device AI,
        // when there's one that sees pictures, reads each like a person, and what it reads is looked up.
        val said = ((post.caption ?: "") + " " + (post.creator ?: "")).lowercase().split(RX_37).filter { it.length >= 3 }.toSet()
        fun onlySaid(words: String): Boolean {
            // Only words of four letters or more count: "OUR. UT" (Our Cut of Salt) mustn't pass for the caption's "our".
            val ws = words.lowercase().split(RX_37).filter { it.length >= 4 }
            return ws.isNotEmpty() && ws.all { w -> w in said || said.any { s2 -> kotlin.math.abs(s2.length - w.length) <= 2 && CoverGrid.edits(s2, w) <= 2 } }
        }
        val model = io.github.prithirajn.readync.ai.Ai.model()
        val unread = perCover.indices.filter { perCover[it] == null && read[it].big != null && !onlySaid(CoverGrid.title(read[it].lines)) }
        if (model != null && unread.isNotEmpty()) {
            progress("Asking the on-device AI about ${unread.size} cover${if (unread.size == 1) "" else "s"}")
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                for ((n, i) in unread.withIndex()) {
                    step("AI reading cover ${n + 1} of ${unread.size}", n + 1, unread.size)
                    val got = CoverGrid.aiRead(model, read[i].big!!, CoverGrid.title(read[i].lines))
                    android.util.Log.i("CoverGrid", "AI cover $i: ${got?.let { it.first + " / " + it.second } ?: "nothing"}")
                    // A model that can't see pictures answers nothing at all: no use asking about the rest.
                    if (got == null && n == 0 && runCatching { model.look(read[i].big!!, "Say OK.") }.getOrNull() == null) break
                    perCover[i] = got?.let { (t, a) -> runCatching { CoverGrid.lookUpRead(t, a) }.getOrNull() }
                }
            }
        }
        read.forEach { r -> r.big?.let { java.io.File(it).delete() } }
        val byCover: List<Found> = perCover.filterNotNull().distinctBy { letters(Matcher.baseTitle(it.title)) }
        // A still with a caption word or the poster's name on it ("medieval", "@mother.horror") isn't a cover (onlySaid, above).
        val slots = read.mapIndexedNotNull { i, r -> r.file?.let { Slot(it, CoverGrid.title(r.lines), perCover.getOrNull(i)?.title) } }
            .filterNot { it.title == null && onlySaid(it.words) }
        // The way book posts are written first (quick); the on-device AI only when that finds nothing
        // (loading and asking it takes a while).
        val comps = comparisons(post.caption) + comparisons(picture.joinToString("\n"))
        val about = postAuthor(post.caption)
        // A seller's list ("Vogt - 300 / Cj Cherryh - 300 / Ian Watson - 200 each") says how many books
        // to expect at least, and who wrote them.
        val priced = pricedNames(post.caption)
        val wanted = maxOf(1, priced.size, covers.size)
        progress("Picking out the books")
        val ruled = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            guesses(post.caption, picture, priced).distinctBy { letters(it.query) }.filterNot { letters(it.query) in comps }
                // With the covers read one by one, the whole picture's jumbled lines add only false finds.
                .filter { byCover.isEmpty() || it.from != "picture" }.take(if (post.platform == "Reddit") 150 else 30)
        }
        // Several names at once (six at a time), each given at most 25 seconds, in the order found:
        // one by one, thirty names could take longer than Android lets a background job run.
        suspend fun check(gs: List<Guess>): List<Found> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
            val checked = try {
                gs.map { g -> pool.submit(java.util.concurrent.Callable { runCatching { verify(g) ?: g.author?.takeIf { g.from == "picture" }?.let { verify(g.copy(author = null)) } }.getOrNull() }) }
                    .mapNotNull { f -> runCatching { f.get(25, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull() }
            } finally { pool.shutdownNow() }
                .filterNot { letters(Matcher.baseTitle(it.title)) in comps || isAuthorName(it.title, priced) }
                .distinctBy { letters(Matcher.baseTitle(it.title)) + "|" + letters(it.author ?: "") }
            checked + unlisted(gs, picture, checked, post.thumbnail, post.caption)
        }
        // What the caption names first ("NESTLINGS by Nat Cassidy"): when that's the post's book (or
        // books), the lines off its picture (a blurb, a quote, the publisher's name) needn't be checked.
        val fromCaption = ruled.filter { it.from == "caption" || (it.from == "hashtag" && it.author != null) }
        progress(if (fromCaption.isNotEmpty()) "Checking what the caption names" else "Checking ${ruled.size} names against Google Books")
        val found = (byCover + (if (fromCaption.isNotEmpty()) check(fromCaption) else emptyList())).toMutableList()
        dedupe(found)
        val rest = ruled.filter { it !in fromCaption }
        if (rest.isNotEmpty() && (found.size < wanted || priced.isNotEmpty())) {
            if (fromCaption.isNotEmpty()) progress("Checking ${rest.size} more names from the picture")
            found += check(rest).filter { f -> found.none { letters(Matcher.baseTitle(it.title)) == letters(Matcher.baseTitle(f.title)) } }
        }
        // Fewer books than the post shows: the AI reads the words again, then looks at the pictures.
        // With the covers read (and the AI's done that cover by cover), whole-picture guesses only add wrong books.
        val byCovers = read.isNotEmpty()
        if (!byCovers && found.size < wanted && io.github.prithirajn.readync.ai.Ai.model() != null) {
            progress("Asking the on-device AI")
            val asked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                aiGuesses(post.caption, picture).distinctBy { letters(it.query) }.filterNot { letters(it.query) in comps || it.query.lowercase() in ruled.map { r -> r.query.lowercase() } }.take(15)
            }
            if (asked.isNotEmpty()) { progress("Checking what it named"); found += check(asked) }
            dedupe(found)
        }
        // Nothing named in words: the model looks at the pictures themselves, when it can.
        // With no grid of covers, every picture is looked at (a shop's promo slides, a stack, a cover held
        // up): the words read off a picture alone miss most and pick up blurbs ("…—Stephen King").
        if (!byCovers && urls.isNotEmpty() && io.github.prithirajn.readync.ai.Ai.model() != null) {
            progress("Looking at the pictures")
            val files = pictureFiles(context, urls, max = 8)
            val seen = coverGuesses(context, files, post.caption, about, sellerList = priced.isNotEmpty()) { n, of -> step("AI looking at picture $n of $of", n, of) }
            // Words read off the pictures, to back up a title the catalogues don't list yet.
            val onPics = picture.joinToString(" ").lowercase().split(RX_37).filter { it.length >= 3 }.toSet()
            val capWords = (post.caption ?: "").lowercase().split(RX_37).filter { it.length >= 3 }.toSet()
            fun authorInCaption(a: String?): Boolean = a != null && a.lowercase().split(RX_37).filter { it.length >= 3 }.let { ws -> ws.isNotEmpty() && ws.all { it in capWords } }
            // Every word of a title not listed anywhere must be on the picture as it is.
            fun backedUp(t: String): Boolean {
                val ws = t.lowercase().split(RX_37).filter { it.length >= 3 && it !in setOf("the", "and", "from", "with") }
                return ws.size >= 2 && ws.all { it in onPics }
            }
            // A title the model copied, put right from the picture's own words ("Fantasy" read as "Fantastic"
            // on it): kept when at least three of four of its words are there, each as written or by its start.
            fun fromPicture(t: String): String? {
                val ws = t.split(RX_27).filter { it.isNotBlank() }
                val telling = ws.map { it.lowercase().replace(RX_38, "") }.filter { it.length >= 3 && it !in setOf("the", "and", "from", "with") }
                if (telling.size < 2) return null
                fun near(w: String) = if (w in onPics) w else if (w.length >= 5) onPics.firstOrNull { it.length >= 5 && it.take(5) == w.take(5) } else null
                if (telling.count { near(it) != null } * 4 < telling.size * 3) return null
                return ws.joinToString(" ") { w -> val k = w.lowercase().replace(RX_38, ""); (near(k) ?: k).replaceFirstChar { c -> c.uppercase() } }
            }
            // What's on the picture or in the caption, to check what the model says against: it sometimes
            // names a better-known book ("The Devil in the White City" for "The Devil by Name").
            val known = onPics + capWords
            fun onPost(w: String) = w in known || (w.length >= 5 && known.any { o -> kotlin.math.abs(o.length - w.length) <= 1 && CoverGrid.edits(o, w) <= 1 })
            fun shown(f: Found): Boolean {
                val ws = Matcher.baseTitle(f.title).lowercase().split(RX_37).filter { it.length >= 3 && it !in setOf("the", "and", "for", "from", "with") }
                val titleOk = ws.isEmpty() || ws.count(::onPost) * 10 >= ws.size * 6
                val surname = f.author?.lowercase()?.split(RX_39)?.lastOrNull { it.length >= 3 }
                return titleOk || (surname != null && onPost(surname) && ws.any(::onPost))
            }
            // Nothing seen on a post of a picture or two (a cover in a script the text reader can't read,
            // Bengali, Tamil…, or a book the model doesn't call "shown"), with nothing found but words off
            // the picture: the model copies the cover's big lettering as written, and that's searched for.
            if (seen.isEmpty() && found.none { it.from != "picture" } && files.size <= 2) {
                val m = io.github.prithirajn.readync.ai.Ai.model()
                for (f in files) {
                    val text = runCatching { m?.look(f.path, "Copy the biggest lettering on this picture (a book cover's title, then its author's name) exactly as written, in its own script and language. Don't translate. Answer with JSON only: {\"title\":\"…\",\"author\":\"… or null\"}") }.getOrNull() ?: continue
                    android.util.Log.i("CoverGrid", "AI copied: " + text.replace('\n', ' ').take(300))
                    val o = runCatching { JSONObject(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1)) }.getOrNull() ?: continue
                    val t = o.optString("title").takeIf { !o.isNull("title") && it.isNotBlank() && it != "null" } ?: continue
                    val hit = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { CoverGrid.lookUpCopied(t, o.optString("author").takeIf { !o.isNull("author") && it.isNotBlank() && it != "null" }, post.caption) }.getOrNull()
                    }
                    val got = hit?.copy(from = "picture-ai")
                        // Not listed anywhere yet, but every word of it is on the picture: as written.
                        ?: (fromPicture(t)
                            // Listed nowhere and the picture's words unreadable, but a full title (three words or more) copied off the cover: as copied.
                            ?: t.split(RX_27).filter { w -> w.length >= 3 && w.lowercase() !in setOf("the", "and", "from", "with") }.takeIf { it.size >= 3 && t.length <= 80 }?.let { t.split(RX_27).joinToString(" ") { w -> w.lowercase().replaceFirstChar { c -> c.uppercase() } } })?.let { Found(it, o.optString("author").takeIf { a -> !o.isNull("author") && a.isNotBlank() && a != "null" && authorInCaption(a) }, null, null, null, "picture-unlisted") }
                    if (got != null) {
                        // The book on the cover stands; names from the picture's other words (a spine behind it) go.
                        found.retainAll { it.from != "picture" }
                        found += got
                    }
                }
            }
            // The model looked and saw no book: names taken only from the picture's words (a shop's name,
            // a spine in the background) aren't what the post shows.
            if (seen.isEmpty() && files.isNotEmpty()) found.retainAll { it.from != "picture" }
            files.forEach { it.delete() }
            if (seen.isNotEmpty()) {
                progress("Checking what it saw")
                val saw = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    seen.mapNotNull { g ->
                        runCatching {
                            verify(g)?.takeIf(::shown)
                                // Found only without the author the model gave: kept when that book's author is on the picture or in the caption.
                                ?: g.author?.let { verify(g.copy(author = null))?.takeIf { f -> shown(f) && f.author?.lowercase()?.split(RX_39)?.lastOrNull { it.length >= 3 }?.let(::onPost) == true } }
                        }.getOrNull()
                            // A title in another script (Bengali, Tamil…): searched for as written, with the caption's names.
                            ?: g.query.takeIf { q -> q.any { c -> c.isLetter() && c.code > 0x24F } }?.let { q -> runCatching { CoverGrid.lookUpCopied(q, g.author, post.caption) }.getOrNull()?.copy(from = "picture-ai")
                                // Not in any catalogue (small Bengali presses rarely are): as the model copied it, when it's a title of two words or more.
                                ?: q.takeIf { it.trim().split(RX_27).size >= 2 && it.length <= 80 }?.let { Found(it.trim(), g.author, null, null, null, "picture-unlisted") } }
                            // Not listed anywhere yet (a book just out), but the model and the words on the picture agree: as written.
                            ?: g.takeIf { backedUp(it.query) || authorInCaption(it.author) }?.let { Found(it.query.split(' ').joinToString(" ") { w -> w.lowercase().replaceFirstChar { c -> c.uppercase() } }, it.author, null, null, null, "picture-unlisted") }
                    }.filterNot { letters(Matcher.baseTitle(it.title)) in comps || isAuthorName(it.title, priced) }
                }
                if (saw.isNotEmpty()) {
                    // What the model saw on the pictures stands; names taken only from a picture's words that
                    // it didn't see as books (a blurb, a price, a shop's name) go.
                    val sawKeys = saw.map { letters(Matcher.baseTitle(it.title)) }.toSet()
                    found.retainAll { it.from != "picture" || letters(Matcher.baseTitle(it.title)) in sawKeys }
                    found += saw
                }
                dedupe(found)
            }
        }
        // A video post (pro): the video itself, downloaded for a moment,
        // its frames read and its words heard (a title said out loud), then deleted.
        var note: String? = null
        val video = when (post.platform) {
            "Instagram" -> listOf("/reel/", "/reels/", "/tv/").any { it in link }
            "TikTok" -> "/photo/" !in link
            "YouTube" -> true
            else -> false
        }
        // Read even when the caption names a book: a reel often shows several ("the wide range of…")
        // and names one, or none of those it shows.
        if (ReelVideo.available && video) {
            val clip = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ReelVideo.download(context, link, progress) } }
                .onFailure { e -> android.util.Log.w("PostBooks", "video download", e); note = "The video couldn't be downloaded (${e.message?.take(120) ?: "no reason given"}). A screen recording of it shared to Readync is read the same way." }
                .getOrNull()
            if (clip != null) try {
                clip.video?.let { v ->
                    val fromVideo = fromMedia(context, listOf(android.net.Uri.fromFile(v)), progress).books
                    found += fromVideo.filter { f -> found.none { letters(Matcher.baseTitle(it.title)) == letters(Matcher.baseTitle(f.title)) } }.map { it.copy(from = "video") }
                }
                clip.audio?.let { a -> found += heardBooks(context, a, post.caption, progress).filter { f -> found.none { letters(Matcher.baseTitle(it.title)) == letters(Matcher.baseTitle(f.title)) } } }
                dedupe(found)
            } finally { ReelVideo.clean(context) }
        }
        // A post about one author: books of theirs were found, so others seen only in the picture
        // (a shelf behind them) aren't what it's about.
        if (about != null) {
            val theirs: (Found) -> Boolean = { f -> f.author?.let { a -> letters(a).contains(letters(about).takeLast(6)) || letters(about).contains(letters(a).takeLast(6)) } == true }
            if (found.any(theirs)) found.retainAll { f -> theirs(f) || f.from == "caption" }
        }
        // Each cover's own big lettering first in "Missing one?" (tap one that's a title).
        val coverLines = covers.map { CoverGrid.title(it) }.filter { it.length >= 3 }
        // Nothing found, but the caption (or the picture's words) is a quote: the book it's from.
        if (found.isEmpty()) {
            val q = post.caption?.takeIf { QuoteFinder.looksLikeQuote(it) } ?: QuoteFinder.quoteIn(picture)
            if (q != null) { progress("Finding which book that quote is from"); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { quoteBook(q) }?.let { found += it } }
        }
        val tidy = found.map { it.copy(title = tidyTitle(it.title), author = it.author?.let(::unescape)) }
            // The post's own heading copied off its picture or a frame ("Best Reads Of 2026", "Top 10
            // books I read"): not a book, however big its lettering.
            .filterNot { listHeading(it.title) || (it.cover == null && post.caption?.let { c -> letters(c).contains(letters(it.title)) && letters(it.title).length >= 8 } == true && it.from.endsWith("unlisted")) }
        return Trap(post, tidy, System.currentTimeMillis() / 1000, (coverLines + picture).distinct().take(60), slots.map { sl -> sl.copy(title = sl.title?.let(::tidyTitle)) }, note.takeIf { tidy.isEmpty() })
    }

    /**
     * The books said out loud in a video (a reel saying "this book is…"): its sound heard by the
     * on-device model, 30 seconds at a time (up to three minutes), and the names it took down
     * checked. Nothing without a model that hears (Gemma 4).
     */
    private suspend fun heardBooks(context: Context, file: File, caption: String?, progress: (String) -> Unit): List<Found> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val model = io.github.prithirajn.readync.ai.Ai.model() ?: return@withContext emptyList()
        val seconds = runCatching {
            android.media.MediaMetadataRetriever().let { r -> try { r.setDataSource(file.path); r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.div(1000.0) } finally { r.release() } }
        }.getOrNull() ?: return@withContext emptyList()
        val said = StringBuilder()
        var t = 0.0
        val wav = File(context.cacheDir, "reel-listen.wav")
        try {
            while (t < minOf(seconds, 180.0)) {
                progress("Listening to the video" + if (seconds > 35) " · ${(t / 60).toInt()}:${"%02d".format((t % 60).toInt())}" else "")
                val pcm = io.github.prithirajn.readync.trackers.AudioClip.read(file.path, emptyMap(), t, 30.0) ?: break
                if (pcm.size < io.github.prithirajn.readync.trackers.AudioClip.RATE * 2) break
                io.github.prithirajn.readync.trackers.AudioClip.wav(pcm, 0.0, pcm.size.toDouble() / io.github.prithirajn.readync.trackers.AudioClip.RATE, wav)
                // A model that doesn't hear answers null: no use going on.
                val heard = runCatching { model.listen(wav.path, "Write down exactly the words spoken in this recording, in order. Only the words, nothing else. If no one speaks (music only), write nothing.") }.getOrNull()
                    ?: break
                said.append(heard.trim()).append(' ')
                t += 30.0
            }
        } finally { wav.delete() }
        val words = said.toString().trim().takeIf { it.length >= 20 } ?: return@withContext emptyList()
        android.util.Log.i("PostBooks", "heard: " + words.take(300))
        progress("Checking the books it said")
        val gs = aiGuesses(listOfNotNull(caption?.let { "(caption) $it" }, "(said in the video) $words").joinToString("\n"), emptyList()).distinctBy { letters(it.query) }.take(12)
        // Only a book whose title was said: most of its words are in what was heard (the model and the
        // catalogue between them turn a song's lyrics into books otherwise).
        val heardWords = (words + " " + caption.orEmpty()).lowercase().split(RX_37).filter { it.length >= 3 }.toSet()
        fun said(f: Found): Boolean {
            val ws = Matcher.baseTitle(f.title).lowercase().split(RX_37).filter { it.length >= 3 && it !in setOf("the", "and", "for", "from", "with") }
            return ws.isNotEmpty() && ws.count { it in heardWords } * 10 >= ws.size * 7
        }
        gs.mapNotNull { g -> runCatching { verify(g) ?: g.author?.let { verify(g.copy(author = null)) } }.getOrNull() }
            .filter(::said)
            .distinctBy { letters(Matcher.baseTitle(it.title)) }
            .map { it.copy(from = "spoken") }
    }

    private val LIST_HEADING = Regex("""(?i)\b(?:best|top\s*\d+|favou?rites?|most anticipated|must[- ]reads?)\b.*\b(?:reads?|books?|novels?|releases?)\b|\b(?:reads?|books?)\s+(?:of|in|i read in)\s+(?:19|20)\d\d\b|\b(?:tbr|wrap[- ]?up|book haul|recommendations?)\b""")

    /** A list's heading rather than a book's title ("Best Reads Of 2026", "Top 10 Books I Read", "March wrap up"). */
    fun listHeading(title: String): Boolean = LIST_HEADING.containsMatchIn(title)

    /** The same book found twice (by its words and by its picture): kept once, the first time. */
    private fun dedupe(found: MutableList<Found>) {
        val seen = HashSet<String>()
        found.retainAll { seen.add(letters(Matcher.baseTitle(it.title))) }
    }
}
