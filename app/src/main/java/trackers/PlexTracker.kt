package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * Plex audiobooks (6 Dec): audiobooks kept in a Plex music library (as Prologue, Plexamp and
 * Chronicle play them), an album a book and its tracks the parts. Signed in with a Plex code
 * (plex.tv/link). Where you are is worked out from the tracks: those played, then how far into
 * the one you're on; sent back the same way (earlier tracks marked played, the place in the track).
 */
object PlexTracker : Tracker {
    override val id = "plex"
    override val name = "Plex"
    override val signInKind = SignInKind.DEVICE_CODE
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own Plex server: nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED)
    override val bringsPositions = true
    override val hint = "Audiobooks on your Plex server, and where you are in them"
    override val pairingHelp = "Open plex.tv/link on any device signed in to Plex and enter the code. Audiobooks are looked for in your music libraries named like \"Audiobooks\" (or all music libraries when none is)."

    private const val PRODUCT = "Readync"

    private fun plexHeaders(client: String, token: String? = null) = mapOf(
        "Accept" to "application/json", "X-Plex-Product" to PRODUCT, "X-Plex-Client-Identifier" to client,
        "X-Plex-Version" to "4", "X-Plex-Platform" to "Android", "X-Plex-Device-Name" to "Readync",
    ) + (token?.let { mapOf("X-Plex-Token" to it) } ?: emptyMap())

    // ---- signing in ----

    override fun beginDeviceLink(): DeviceLink {
        val client = java.util.UUID.randomUUID().toString()
        val r = Http.request("POST", "https://plex.tv/api/v2/pins?strong=false", plexHeaders(client))
        checkAnswer(r, name, "starting the sign-in")
        val o = jsonOrNull(r.body) ?: throw ServiceException("Plex didn't start the sign-in")
        return DeviceLink(JSONObject().put("pin", o.optLong("id")).put("client", client).toString(), o.optString("code"), "https://plex.tv/link", 3, o.optInt("expiresIn", 900))
    }

    override fun pollDeviceLink(deviceCode: String): DevicePoll {
        val st = JSONObject(deviceCode)
        val client = st.getString("client")
        val r = Http.request("GET", "https://plex.tv/api/v2/pins/${st.getLong("pin")}", plexHeaders(client))
        if (r.code == 404) return DevicePoll.Failed("The code ran out; start again")
        if (!r.ok) return DevicePoll.Pending
        val token = jsonOrNull(r.body)?.str("authToken") ?: return DevicePoll.Pending
        val servers = servers(client, token)
        if (servers.length() == 0) return DevicePoll.Failed("No Plex server is on this Plex account")
        val user = runCatching { jsonOrNull(Http.request("GET", "https://plex.tv/api/v2/user", plexHeaders(client, token)).body)?.str("username") }.getOrNull()
        val cred = JSONObject().put("client", client).put("token", token).put("servers", servers)
        return DevicePoll.Linked(SignInResult(cred.toString(), user ?: "Plex account"))
    }

    /** The account's servers: each name, its token, and its addresses (outside ones first, relays last). */
    private fun servers(client: String, token: String): JSONArray {
        val r = Http.request("GET", "https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1", plexHeaders(client, token))
        checkAnswer(r, name, "listing your servers")
        val out = JSONArray()
        for (d in (jsonArrayOrNull(r.body) ?: JSONArray()).objs()) {
            if (d.str("provides")?.contains("server") != true) continue
            val conns = d.optJSONArray("connections").objs().sortedBy { c -> (if (c.optBoolean("relay")) 2 else 0) + (if (c.optBoolean("local")) 1 else 0) }.mapNotNull { it.str("uri") }
            if (conns.isEmpty()) continue
            out.put(JSONObject().put("name", d.str("name")).put("token", d.str("accessToken") ?: token).put("uris", JSONArray(conns)))
        }
        return out
    }

    // ---- talking to the server ----

    /** A working address per server, found once a run (the first that answers). */
    private val reach = java.util.concurrent.ConcurrentHashMap<String, String>()

    private class Server(val name: String, val token: String, val base: String)

    private fun reachable(session: Session): List<Server> {
        val client = session.data.str("client") ?: throw AuthException("Link Plex again")
        val list = session.data.optJSONArray("servers").objs()
        return list.mapNotNull { s ->
            val token = s.str("token") ?: return@mapNotNull null
            val key = s.optString("name")
            val base = reach[key] ?: s.optJSONArray("uris")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().firstOrNull { uri ->
                runCatching { Http.request("GET", "$uri/identity", plexHeaders(client, token), timeoutMs = 6_000).ok }.getOrDefault(false)
            }?.also { reach[key] = it } ?: return@mapNotNull null
            Server(key, token, base)
        }
    }

    private fun get(session: Session, s: Server, path: String): JSONObject {
        val r = Http.request("GET", s.base + path, plexHeaders(session.data.str("client")!!, s.token), timeoutMs = 30_000)
        if (r.code == 401) throw AuthException("Plex didn't accept the sign-in; link Plex again")
        checkAnswer(r, name)
        return jsonOrNull(r.body)?.optJSONObject("MediaContainer") ?: JSONObject()
    }

    private fun send(session: Session, s: Server, path: String) {
        val r = Http.request("GET", s.base + path, plexHeaders(session.data.str("client")!!, s.token), timeoutMs = 20_000)
        if (r.code == 401) throw AuthException("Plex didn't accept the sign-in; link Plex again")
        checkAnswer(r, name)
    }

    // ---- your audiobooks ----

    /** An audiobook: the server it's on, its album key, title, author, cover. */
    private class PBook(val server: String, val key: String, val title: String, val author: String?, val cover: String?, val viewed: Int, val leaves: Int, val lastViewed: Long)

    private val library = LibraryCache<List<PBook>>()

    private fun books(session: Session): List<PBook> = library.get {
        val out = ArrayList<PBook>()
        for (s in reachable(session)) {
            val sections = get(session, s, "/library/sections").optJSONArray("Directory").objs().filter { it.str("type") == "artist" }
            val books = sections.filter { it.optString("title").contains(Regex("(?i)audio|book|hörbuch|livre")) }.ifEmpty { sections }
            for (sec in books) {
                val albums = get(session, s, "/library/sections/${sec.str("key")}/all?type=9").optJSONArray("Metadata").objs()
                for (a in albums) {
                    out += PBook(
                        s.name, a.str("ratingKey") ?: continue, a.str("title") ?: continue, a.str("parentTitle"),
                        a.str("thumb")?.let { "${s.base}$it?X-Plex-Token=${s.token}" },
                        a.optInt("viewedLeafCount"), a.optInt("leafCount"), a.optLong("lastViewedAt"),
                    )
                }
            }
        }
        out
    }

    private fun toRemote(b: PBook) = RemoteBook("${b.server}|${b.key}", b.title, b.author, coverUrl = b.cover, format = "Audiobook")

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = libraryMatches(books(session).map(::toRemote), title, author)
    override fun shelfCandidates(session: Session): List<RemoteBook> = books(session).map(::toRemote)

    private fun serverFor(session: Session, link: Link): Pair<Server, String> {
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        val name = id.substringBefore('|'); val key = id.substringAfter('|')
        val s = reachable(session).firstOrNull { it.name == name } ?: throw io.github.prithirajn.readync.net.BusyException("Your Plex server \"$name\" didn't answer; will try again")
        return s to key
    }

    /** The audiobook's tracks in order: key, length and how far into each (ms), and whether played. */
    private class Track(val key: String, val duration: Long, val offset: Long, val played: Boolean)

    private fun tracks(session: Session, s: Server, album: String): List<Track> =
        get(session, s, "/library/metadata/$album/children").optJSONArray("Metadata").objs()
            .sortedWith(compareBy({ it.optInt("parentIndex") }, { it.optInt("index") }))
            .mapNotNull { t -> Track(t.str("ratingKey") ?: return@mapNotNull null, t.optLong("duration"), t.optLong("viewOffset"), t.optInt("viewCount") > 0) }

    /** Where you are (0–1): the tracks played before the one you're on, and how far into it. */
    private fun fractionOf(ts: List<Track>): Double? {
        val total = ts.sumOf { it.duration }.takeIf { it > 0 } ?: return null
        val current = ts.indexOfLast { it.offset > 0 }.takeIf { it >= 0 } ?: ts.indexOfLast { it.played }.let { if (it < 0) return 0.0 else it + 1 }
        if (current >= ts.size) return 1.0
        val before = ts.take(current).sumOf { it.duration }
        return ((before + ts[current].offset).toDouble() / total).coerceIn(0.0, 1.0)
    }

    override fun state(session: Session, link: Link): RemoteState {
        val (s, key) = serverFor(session, link)
        val f = fractionOf(tracks(session, s, key))
        return RemoteState(when { f == null -> null; f >= 0.99 -> ReadStatus.FINISHED; f > 0 -> ReadStatus.READING; else -> null }, pct(f))
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun position(session: Session, link: Link): RemotePosition? {
        val b = books(session).firstOrNull { "${it.server}|${it.key}" == link.externalId } ?: return null
        val (s, key) = serverFor(session, link)
        val f = fractionOf(tracks(session, s, key)) ?: return null
        if (f <= 0) return null
        return RemotePosition(f, f >= 0.99, b.lastViewed.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000))
    }

    private fun setFraction(session: Session, link: Link, f: Double) {
        val (s, key) = serverFor(session, link)
        val ts = tracks(session, s, key)
        val total = ts.sumOf { it.duration }.takeIf { it > 0 } ?: throw SkipException("Plex doesn't know this audiobook's length")
        val now = fractionOf(ts)
        if (now != null && Math.abs(now - f) * total < 20_000) return
        var at = (f * total).toLong()
        val lib = "&identifier=com.plexapp.plugins.library"
        for (t in ts) {
            when {
                at >= t.duration && f < 1.0 || f >= 1.0 -> { if (!t.played) send(session, s, "/:/scrobble?key=${t.key}$lib"); at -= t.duration }
                at > 0 -> { send(session, s, "/:/progress?key=${t.key}$lib&time=$at&state=stopped"); at = 0 }
                // Later tracks left as they are: listened ahead there stays listened.
                else -> {}
            }
        }
        library.clear()
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) = setFraction(session, link, percent.coerceIn(0, 100) / 100.0)

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        if (status == ReadStatus.FINISHED) setFraction(session, link, 1.0)
    }

    override val readsLibrary = true

    override fun library(session: Session): List<LibraryBook> = books(session).filter { it.viewed > 0 || it.lastViewed > 0 }.map { b ->
        LibraryBook(
            id = "${b.server}|${b.key}", title = b.title, author = b.author, coverUrl = b.cover,
            status = if (b.leaves > 0 && b.viewed >= b.leaves) ReadStatus.FINISHED else ReadStatus.READING,
            fraction = if (b.leaves > 0 && b.viewed >= b.leaves) 1.0 else null, updatedAt = b.lastViewed,
            keys = setOf("plex:${b.server}|${b.key}"), mediaKind = "audiobook",
        )
    }
}
