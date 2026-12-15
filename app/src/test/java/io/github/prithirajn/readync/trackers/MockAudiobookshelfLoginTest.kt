package io.github.prithirajn.readync.trackers

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A mock Audiobookshelf answering as its server code does (advplyr/audiobookshelf, Auth.js, 15 Dec):
 * POST /login with x-return-tokens gives user.accessToken and user.refreshToken; POST /auth/refresh
 * with x-refresh-token gives new ones (the refresh token renewed); an old access token gets 401.
 */
class MockAudiobookshelfLoginTest {
    private lateinit var server: ServerSocket
    private val seen = CopyOnWriteArrayList<String>()
    @Volatile private var access = "access-1"
    @Volatile private var refresh = "refresh-1"
    @Volatile private var legacy = false

    private fun route(method: String, path: String, h: Map<String, String>, body: String): Pair<Int, String> = when {
        method == "POST" && path == "/login" -> {
            val b = JSONObject(body)
            if (b.optString("username") != "prithiraj" || b.optString("password") != "secret pw") 401 to "Unauthorized"
            else if (legacy) 200 to """{"user":{"id":"u1","username":"prithiraj","token":"legacy-token"}}"""
            else 200 to """{"user":{"id":"u1","username":"prithiraj","accessToken":"$access","refreshToken":${if (h["x-return-tokens"] == "true") "\"$refresh\"" else "null"}}}"""
        }
        method == "POST" && path == "/auth/refresh" ->
            if (h["x-refresh-token"] != refresh) 401 to """{"error":"Invalid refresh token"}"""
            else { access = "access-" + (access.substringAfter('-').toInt() + 1); refresh = "refresh-" + (refresh.substringAfter('-').toInt() + 1)
                200 to """{"user":{"id":"u1","username":"prithiraj","accessToken":"$access","refreshToken":"$refresh"}}""" }
        h["authorization"] != "Bearer $access" && h["authorization"] != "Bearer legacy-token" -> 401 to "Unauthorized"
        path == "/api/me" -> 200 to """{"id":"u1","username":"prithiraj"}"""
        path == "/api/me/items-in-progress" -> 200 to """{"libraryItems":[{"id":"li1","media":{"duration":36000,"metadata":{"title":"Project Hail Mary","authorName":"Andy Weir"}}}]}"""
        else -> 404 to "{}"
    }

    @Before fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { so ->
                    val inp = so.getInputStream().bufferedReader(Charsets.UTF_8)
                    val first = inp.readLine() ?: return@use
                    var len = 0
                    val heads = HashMap<String, String>()
                    while (true) {
                        val h = inp.readLine() ?: break
                        if (h.isEmpty()) break
                        heads[h.substringBefore(':').trim().lowercase()] = h.substringAfter(':').trim()
                        if (h.lowercase().startsWith("content-length:")) len = h.substringAfter(':').trim().toInt()
                    }
                    val buf = CharArray(len); var got = 0
                    while (got < len) { val n = inp.read(buf, got, len - got); if (n < 0) break; got += n }
                    val (method, path) = first.split(' ').let { it[0] to it[1] }
                    seen += "$method $path auth=${heads["authorization"]}"
                    val (code, out) = route(method, path, heads, String(buf, 0, got))
                    val bytes = out.toByteArray()
                    so.getOutputStream().apply {
                        write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes); flush()
                    }
                }
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun stop() { server.close() }

    private val url get() = "http://127.0.0.1:${server.localPort}"

    @Test fun signsInWithAPasswordAndRenewsTheHourlyToken() {
        val r = AudiobookshelfTracker.signInWithServer(url, "prithiraj", "secret pw")
        val s = Session(r.credential)
        assertEquals("access-1", s.data.getString("token"))
        assertEquals("refresh-1", s.data.getString("refresh"))
        assertTrue(r.account.startsWith("prithiraj @"))
        // An hour later: the server has moved on (an old access token is turned down) and the call still works.
        s.put("at", System.currentTimeMillis() / 1000 - 3700)
        val books = AudiobookshelfTracker.shelfCandidates(s)
        assertEquals("Project Hail Mary", books.single().title)
        assertEquals("access-2", s.data.getString("token"))
        assertEquals("refresh-2", s.data.getString("refresh"))
        assertTrue(seen.any { it.startsWith("POST /auth/refresh") })
    }

    @Test fun anAccessTokenTurnedDownIsRenewedOnce() {
        val s = Session(AudiobookshelfTracker.signInWithServer(url, "prithiraj", "secret pw").credential)
        // Renewed elsewhere (the web app): this copy's access token is now old, though its clock says it's fresh.
        access = "access-9"
        assertEquals("Project Hail Mary", AudiobookshelfTracker.shelfCandidates(s).single().title)
    }

    @Test fun anOlderServerGivesALastingToken() {
        legacy = true
        val s = Session(AudiobookshelfTracker.signInWithServer(url, "prithiraj", "secret pw").credential)
        assertEquals("legacy-token", s.data.getString("token"))
        assertTrue(!s.data.has("refresh"))
        assertEquals("Project Hail Mary", AudiobookshelfTracker.shelfCandidates(s).single().title)
    }

    @Test fun aWrongPasswordSaysSo() {
        val e = runCatching { AudiobookshelfTracker.signInWithServer(url, "prithiraj", "nope") }.exceptionOrNull()
        assertEquals("Audiobookshelf didn't accept that username and password", e?.message)
    }

    @Test fun anApiKeyStillWorks() {
        access = "my-api-key"
        val s = Session(AudiobookshelfTracker.signInWithServer(url, "", "my-api-key").credential)
        assertEquals("Project Hail Mary", AudiobookshelfTracker.shelfCandidates(s).single().title)
    }
}
