package io.github.prithirajn.readync.net

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("(?i)HTTP (429|5\\d\\d)\\b|rate.?limit|too many requests|\\bbusy\\b|try again later|temporarily|timed? ?out|service unavailable|bad gateway|gateway time|cloudflare|bot check|just a moment")

/** A finished HTTP exchange. Header names are lowercased. */
class HttpResponse(
    val code: Int,
    val headers: Map<String, List<String>>,
    val body: String,
    val url: String,
) {
    val ok: Boolean get() = code in 200..299
    val isRedirect: Boolean get() = code in 300..399
    fun header(name: String): String? = headers[name.lowercase()]?.firstOrNull()
    fun headerAll(name: String): List<String> = headers[name.lowercase()] ?: emptyList()
}

/**
 * The request never got an HTTP answer (offline, DNS, timeout, TLS). [maybeSent]: it had already
 * gone out whole when the answer didn't come (a post the site may have saved); false when it never
 * left the phone (no connection, no name, refused), so sending it again can't make a second one.
 */
class NetworkException(message: String, cause: Throwable? = null, val maybeSent: Boolean = false) : Exception(friendly(message, cause), cause)

/** A refused certificate said in words, with what to do (a home server's own certificate, usually). */
private fun friendly(message: String, cause: Throwable?): String {
    var e: Throwable? = cause
    while (e != null) {
        if (e is javax.net.ssl.SSLHandshakeException || e is java.security.cert.CertPathValidatorException || e is java.security.cert.CertificateException) {
            return "The server's certificate isn't trusted (a home server's own certificate?). Install it on this phone as a CA certificate (Settings › Security › Encryption & credentials), or use the server's http:// address on your own network."
        }
        if (e is javax.net.ssl.SSLPeerUnverifiedException) {
            return "The server's certificate is for a different name than the address you entered. Use the name on the certificate, or the server's http:// address on your own network."
        }
        e = e.cause
    }
    return message
}

/** The service rejected the saved login: the user has to sign in again. */
class AuthException(message: String) : Exception(message)

/** The service answered, but not with what we needed. */
class ServiceException(message: String) : Exception(message)

/**
 * The service is there but can't take it right now: rate-limited (429), down for a moment (5xx),
 * or a bot check in the way. Not the update's fault, so it stays queued and isn't counted as a
 * failed try; the service is left alone for [retryAfterSec] (or a while) before it's tried again.
 */
class BusyException(message: String, val retryAfterSec: Long? = null) : Exception(message) {
    companion object {
        /** Seconds from a Retry-After header (a number of seconds, or an HTTP date), if it has one. */
        fun retryAfter(r: HttpResponse): Long? {
            // Hardcover says when in ratelimit-reset: seconds to wait, or the time itself (crosspoint-sync 2b48d5b).
            val v = r.header("retry-after")?.trim() ?: return r.header("ratelimit-reset")?.trim()?.toDoubleOrNull()?.let { n ->
                (if (n > 1e9) Math.ceil(n - System.currentTimeMillis() / 1000.0) else Math.ceil(n)).toLong().coerceIn(1, 6 * 3600)
            }
            v.toLongOrNull()?.let { return it.coerceIn(1, 6 * 3600) }
            return runCatching {
                val at = java.time.ZonedDateTime.parse(v, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()
                (at - System.currentTimeMillis() / 1000).coerceIn(1, 6 * 3600)
            }.getOrNull()
        }

        /**
         * Whether [e] (from any tracker) means "not now" rather than "not this": the services' own
         * words for being busy, rate limits, server errors and timeouts. Lets the queue keep an update
         * that a tracker reported as a plain error, without changing every tracker.
         */
        fun looksBusy(e: Throwable): Boolean {
            if (e is BusyException) return true
            val m = e.message ?: return false
            return RX_1.containsMatchIn(m)
        }
    }
}

/**
 * Not an error: the update can't be made for a reason only the user can fix on the
 * tracker (e.g. no page count). Shown as a note on the book, not retried.
 */
class SkipException(message: String) : Exception(message)

/** A review whose rating went but whose written text the service won't take from an app at all. */
class ReviewTextNotTaken(val ratingSent: Boolean, message: String) : Exception(message)

/**
 * Clears a site's bot check (Amazon's WAF on Goodreads, Cloudflare on StoryGraph) as a browser
 * would: given the page, the saved cookies and the user agent, it loads the page unseen, lets the
 * check's script run, and hands back the cookies the site then has. Set when the app starts
 * (PageBrowser); null in tests, when a check just means "try again later".
 */
object BotCheck {
    @Volatile var solver: ((url: String, cookieHeader: String, userAgent: String?) -> String?)? = null

    /**
     * A check the unseen page couldn't pass: shown to you in the app, the next time it's open, to pass
     * yourself (SiteCheck; 25 Dec, a user: Goodreads' check came back every few hours and only removing
     * and adding Goodreads again cleared it). Set when the app starts; null in tests.
     */
    @Volatile var askUser: ((origin: String, userAgent: String?) -> Unit)? = null
    fun ask(origin: String, userAgent: String?) { runCatching { askUser?.invoke(origin, userAgent) } }

    /** The site's cookies once you passed its check in the app, per host: taken once by the tracker. */
    private val passed = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun passedBy(host: String, cookies: String) { if (cookies.contains('=')) passed[host] = cookies }
    fun takePassed(host: String): String? = passed.remove(host)

    /** When clearing last failed, per site (ms): not tried unseen again for 20 minutes after. */
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Fresh cookies for [url] with the check passed, or null (no solver, tried lately, or it didn't clear). */
    fun clear(url: String, cookieHeader: String, userAgent: String?): String? {
        val s = solver ?: return null
        val host = runCatching { java.net.URL(url).host }.getOrNull() ?: return null
        if (System.currentTimeMillis() - (failedAt[host] ?: 0L) < 20 * 60_000L) return null
        val fresh = runCatching { s(url, cookieHeader, userAgent) }.getOrNull()
        if (fresh.isNullOrBlank() || !fresh.contains('=')) { failedAt[host] = System.currentTimeMillis(); return null }
        failedAt.remove(host)
        return fresh
    }
}

/**
 * Requests sent from inside the app's unseen browser, on a page of the site itself (20 Dec:
 * StoryGraph's Cloudflare check passes in the browser, but its pass is refused when another
 * client carries it). Set when the app starts (PageBrowser); null in tests.
 * [send] gives the answer and the browser's cookies for the site afterwards; null when the
 * browser couldn't get past the check or the request failed.
 */
object InBrowser {
    /**
     * A WebView's user agent as Chrome's: without "; wv" and "Version/4.0", which mark an app's
     * page. StoryGraph refuses those ("signing in through third-party in-app browsers is not
     * supported", 20 Dec).
     */
    fun browserUa(ua: String?): String? = ua?.replace("; wv)", ")")?.replace(Regex("""Version/\d+\.\d+ """), "")

    @Volatile var noter: (() -> String)? = null
    fun note(): String = runCatching { noter?.invoke() }.getOrNull() ?: "not set up"
    @Volatile var sender: ((origin: String, cookieHeader: String, userAgent: String?, method: String, url: String, headers: Map<String, String>, body: String?) -> Pair<HttpResponse, String?>?)? = null
    fun send(origin: String, cookieHeader: String, userAgent: String?, method: String, url: String, headers: Map<String, String>, body: String?) =
        runCatching { sender?.invoke(origin, cookieHeader, userAgent, method, url, headers, body) }.getOrNull()
}

object Http {
    /** A desktop browser's user agent, for sites that only serve full pages to one (Goodreads, shops). */
    const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131 Safari/537.36"
    /** The plainest browser user agent: enough for X, Threads and Goodreads' quotes to answer. */
    const val PLAIN_UA = "Mozilla/5.0"

    const val BROWSER_USER_AGENT: String =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/UD1A.230803.041) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
    /** This phone's browser (set when the app starts); the fixed one only until then. */
    var defaultUserAgent: String = BROWSER_USER_AGENT

    /**
     * The client hints a Chromium browser sends with [ua] (its brands and version, phone, Android),
     * so a request's hints always agree with its user agent. None for a user agent that isn't Chromium's.
     */
    fun clientHints(ua: String): Map<String, String> {
        val v = Regex("Chrome/(\\d+)").find(ua)?.groupValues?.get(1) ?: return emptyMap()
        val brand = if (ua.contains("; wv")) "Android WebView" else "Google Chrome"
        return mapOf(
            "sec-ch-ua" to "\"$brand\";v=\"$v\", \"Chromium\";v=\"$v\", \"Not?A_Brand\";v=\"99\"",
            "sec-ch-ua-mobile" to if (ua.contains("Mobile")) "?1" else "?0",
            "sec-ch-ua-platform" to if (ua.contains("Android")) "\"Android\"" else "\"Linux\"",
        )
    }

    private fun executeSingle(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        timeoutMs: Int,
        raw: ByteArray?,
    ): HttpResponse {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw NetworkException(e.message ?: "Couldn't open $url", e)
        }
        // Whether the request had gone out whole: past here, a lost answer may mean it was saved.
        var out = false
        try {
            try {
                conn.requestMethod = method
            } catch (e: java.net.ProtocolException) {
                // Android's client takes PATCH; a plain JVM one doesn't, so set the field it checks.
                runCatching {
                    val f = HttpURLConnection::class.java.getDeclaredField("method")
                    f.isAccessible = true
                    f.set(conn, method)
                    conn.javaClass.declaredFields.firstOrNull { it.name == "delegate" }?.let { d ->
                        d.isAccessible = true
                        (d.get(conn) as? HttpURLConnection)?.let { inner -> f.set(inner, method) }
                    }
                }.getOrElse { throw e }
            }
            conn.instanceFollowRedirects = false
            conn.connectTimeout = timeoutMs
            // A post waits longer for its answer: a slow site's late "saved" taken as a failure is what
            // gets a post sent twice.
            conn.readTimeout = if (method == "POST") maxOf(timeoutMs, 45_000) else timeoutMs
            conn.useCaches = false
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                conn.setRequestProperty("User-Agent", defaultUserAgent)
            }
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            if (body != null || raw != null) {
                val bytes = raw ?: body!!.toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            } else conn.connect()
            out = true
            val code = conn.responseCode
            val stream: InputStream? = if (code >= 400) conn.errorStream else conn.inputStream
            val text = stream?.use { readCapped(it) } ?: ""
            val hs = HashMap<String, List<String>>()
            for ((k, v) in conn.headerFields) {
                if (k != null) hs[k.lowercase()] = v
            }
            timeoutsInARow.set(0)
            return HttpResponse(code, hs, text, conn.url.toString())
        } catch (e: IOException) {
            if (e is java.net.SocketTimeoutException) timeoutsInARow.incrementAndGet()
            throw NetworkException(e.message ?: "Network error", e, maybeSent = out && method != "GET" && method != "HEAD")
        } finally {
            conn.disconnect()
        }
    }

    /** Most an answer may be read into memory: a far bigger one (a file by mistake) is refused, not the app closed. */
    private const val MAX_ANSWER = 48 * 1024 * 1024

    private fun readCapped(input: InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_ANSWER) throw IOException("The answer was too big to read")
        }
        return out.toString("UTF-8")
    }

    /**
     * Requests that ran out of time one after another, with no answer between (any answer resets
     * it). A sync stops taking on new parts at a few: the connection is too slow then, and waiting
     * out every request (20 s each) kept syncs going for many minutes (Bookmarks 298 s, 28 Nov).
     */
    val timeoutsInARow = java.util.concurrent.atomic.AtomicInteger(0)

    fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        followRedirects: Boolean = true,
        timeoutMs: Int = 20_000,
        /** A binary body (a multipart upload with an image), sent instead of [body]. */
        raw: ByteArray? = null,
    ): HttpResponse {
        var currentUrl = url
        var currentMethod = method
        var currentBody = body
        var currentRaw = raw
        var currentHeaders = headers
        var redirectCount = 0
        val maxRedirects = if (followRedirects) 5 else 0

        while (true) {
            val r = executeSingle(currentMethod, currentUrl, currentHeaders, currentBody, timeoutMs, currentRaw)
            if (followRedirects && r.isRedirect && redirectCount < maxRedirects) {
                val location = r.header("location")
                if (!location.isNullOrBlank()) {
                    redirectCount++
                    val nextUrl = try {
                        URL(URL(currentUrl), location).toString()
                    } catch (e: Exception) {
                        return r
                    }
                    val from = URL(currentUrl)
                    val to = URL(nextUrl)
                    // Never from https down to plain http: the redirect is handed back instead.
                    if (from.protocol == "https" && to.protocol != "https") return r
                    // Sign-ins stay with the site they belong to: dropped when the redirect leaves it.
                    if (!from.host.equals(to.host, ignoreCase = true)) currentHeaders = withoutCredentials(currentHeaders)
                    if (r.code in listOf(301, 302, 303) && currentMethod != "GET" && currentMethod != "HEAD") {
                        currentMethod = "GET"
                        currentBody = null
                        currentRaw = null
                    }
                    currentUrl = nextUrl
                    continue
                }
            }
            return r
        }
    }

    private val credentialHeader = Regex("(?i)^(authorization|proxy-authorization|cookie)$|auth|token|api-?key|session|csrf")

    /** [headers] without anything that carries a sign-in (Authorization, Cookie, API keys, tokens). */
    internal fun withoutCredentials(headers: Map<String, String>): Map<String, String> =
        headers.filterKeys { !credentialHeader.containsMatchIn(it) }

    /**
     * Runs [send] and, if the service answered with a gateway error (502/503/504: the request
     * didn't get through, e.g. a server waking up), waits and tries once more. Other errors
     * aren't retried, since the request may already have taken effect.
     */
    /**
     * As [retryGateway], for a request that may add something (a POST: a status, a journal entry,
     * a highlight). It's sent again only after 503 (the site turned it away before handling it): a
     * 502 or 504 can come after the site saved it, and a second send would show it twice.
     */
    fun retryGateway(adds: Boolean, send: () -> HttpResponse): HttpResponse {
        if (!adds) return retryGateway(send)
        val r = send()
        if (r.code != 503) return r
        Thread.sleep(2_000)
        return send()
    }

    fun retryGateway(send: () -> HttpResponse): HttpResponse {
        val r = send()
        if (r.code !in 502..504) return r
        Thread.sleep(2_000)
        val again = send()
        if (again.code !in 502..504) return again
        // Still not through after a longer wait: one last try, then it's handed back to be queued.
        Thread.sleep(6_000)
        return send()
    }

    /** Readync by its own name, for sites that turn away an app calling itself a browser. */
    const val APP_USER_AGENT = "Readync (Android; github.com/PrithirajN/Readync)"

    /**
     * A picture from the web. Some sites (29 Dec: Mihon's cover site, MangaDex) refuse an app that says it's
     * Chrome, with a 403 or a page instead of the picture, and give it to Readync by name.
     */
    fun picture(url: String): ByteArray? {
        fun ok(b: ByteArray?) = b?.takeIf { it.size > 100 && it[0] != '<'.code.toByte() }
        return ok(bytes(url)) ?: if (url.startsWith("http")) ok(bytes(url, headers = mapOf("User-Agent" to APP_USER_AGENT))) else null
    }

    /**
     * Downloads a file (a cover image, a book). Follows cross-protocol redirects up to 5 times;
     * [headers] (a sign-in) go only to the first site, never to one it redirects to. Returns null on any failure.
     */
    fun bytes(url: String, maxBytes: Int = 4_000_000, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 15_000): ByteArray? = if (url.startsWith("file:")) {
        // A picture kept on the phone (a cover you chose from your photos).
        runCatching { java.io.File(java.net.URI(url)).takeIf { it.length() <= maxBytes }?.readBytes() }.getOrNull()
    } else try {
        val firstHost = URL(url).host
        var currentUrl = url
        var redirects = 0
        var result: ByteArray? = null
        while (redirects < 5) {
            val conn = URL(currentUrl).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", defaultUserAgent)
                if (URL(currentUrl).host == firstHost) for ((k, v) in headers) conn.setRequestProperty(k, v)
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    if (loc.isNullOrBlank()) break
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    break
                }
                result = conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > maxBytes) return null
                    }
                    out.toByteArray()
                }
                break
            } finally {
                conn.disconnect()
            }
        }
        result
    } catch (e: IOException) {
        null
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /**
     * Whether [e] is the phone being offline or the network failing on the way (no DNS, a timeout,
     * a dropped connection), not the other side saying no: worth trying again later, never a reason
     * to give up on what was being sent.
     */
    fun isOffline(e: Throwable?): Boolean {
        var t = e
        var depth = 0
        while (t != null && depth++ < 6) {
            if (t is NetworkException || t is java.net.UnknownHostException || t is java.net.SocketTimeoutException ||
                t is java.net.ConnectException || t is java.net.NoRouteToHostException || t is javax.net.ssl.SSLException ||
                t is java.io.InterruptedIOException || t is java.net.SocketException) return true
            val m = t.message.orEmpty()
            if (m.contains("Unable to resolve host") || m.contains("timeout", ignoreCase = true) || m.contains("connection abort", ignoreCase = true) ||
                m.contains("Connection reset", ignoreCase = true) || m.contains("Failed to connect", ignoreCase = true)) return true
            t = t.cause
        }
        return false
    }

    fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }
}

/**
 * A small cookie jar: name -> value, sent as one Cookie header, updated from
 * Set-Cookie responses. Expiry and paths are ignored; each tracker uses one host.
 */
class CookieJar(initial: Map<String, String> = emptyMap()) {
    private val cookies = LinkedHashMap(initial)

    val values: Map<String, String> get() = LinkedHashMap(cookies)

    operator fun get(name: String): String? = cookies[name]

    fun header(): String = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

    /** Returns true when a cookie changed. */
    fun absorb(response: HttpResponse): Boolean {
        var changed = false
        for (line in response.headerAll("set-cookie")) {
            val pair = line.substringBefore(';')
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val name = pair.substring(0, eq).trim()
            val value = pair.substring(eq + 1).trim()
            val deleted = value.isEmpty() || line.contains("max-age=0", ignoreCase = true) ||
                line.contains("expires=Thu, 01 Jan 1970", ignoreCase = true)
            if (deleted) {
                if (cookies.remove(name) != null) changed = true
            } else if (cookies[name] != value) {
                cookies[name] = value
                changed = true
            }
        }
        return changed
    }

    companion object {
        fun parse(header: String): CookieJar {
            val map = LinkedHashMap<String, String>()
            for (part in header.split(';')) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                map[part.substring(0, eq).trim()] = part.substring(eq + 1).trim()
            }
            return CookieJar(map)
        }
    }
}
