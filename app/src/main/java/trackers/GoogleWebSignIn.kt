package io.github.prithirajn.readync.trackers

import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.prithirajn.readync.net.ServiceException
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.SecureRandom

/** A tracker whose accounts live in Firebase and that can be signed into with Google (Fable, Pagebound). */
interface GoogleViaWeb {
    /** The site's own Firebase web key and sign-in domain (from its public config). */
    val firebaseApiKey: String
    val firebaseAuthDomain: String

    /** Finishes a Google sign-in from the Firebase session it gave (its refresh token). */
    fun signInWithRefreshToken(refreshToken: String, email: String?): SignInResult
}

/**
 * "Sign in with Google" for sites whose sign-in is Firebase and that list `localhost` among their
 * sign-in domains (Fable and Pagebound do, checked 14 Dec). Google refuses its sign-in inside an
 * app's own web view, and the phone's Google account picker only answers apps the site registered,
 * so: Readync serves a small page on this phone (http://localhost:<port>/<secret>) that runs the
 * site's own Firebase sign-in (Google's popup) and opens it in your browser. When you've picked your
 * account, the page hands the session (Firebase's refresh token and the email) back to Readync on
 * this phone only, and the server closes. Nothing goes anywhere but Google, the site, and this phone.
 */
object GoogleWebSignIn {
    private const val WAIT_MS = 10 * 60_000
    private const val FIREBASE_JS = "https://www.gstatic.com/firebasejs/10.12.2"

    data class Result(val refreshToken: String, val email: String?)

    /** A sign-in that came back through the app link with no sign-in waiting for it (Readync was closed meanwhile). */
    data class Orphan(val trackerId: String, val result: Result)

    private const val SCHEME = "readync-signin"
    private const val KEEP_MS = 30 * 60_000L
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.LinkedBlockingQueue<Result>>()

    private fun prefs(context: Context) = context.getSharedPreferences("google-web-signin", Context.MODE_PRIVATE)

    /**
     * The page's other way back: when it can't reach Readync's little server (Android closed or froze Readync while
     * you were in the browser), it opens Readync with the session in an app link meant only for this app
     * (readync-signin://done?s=<secret>&t=…&e=…). Handed to the sign-in still waiting, else returned for the app
     * to finish (only for a secret this phone handed out in the last 30 minutes).
     */
    fun arrived(context: Context, uri: Uri?): Orphan? {
        if (uri?.scheme != SCHEME) return null
        val secret = uri.getQueryParameter("s") ?: return null
        val refresh = uri.getQueryParameter("t")?.takeIf { it.length > 20 } ?: return null
        val result = Result(refresh, uri.getQueryParameter("e")?.takeIf { it.contains('@') })
        waiting[secret]?.let { it.offer(result); return null }
        val p = prefs(context)
        val saved = p.getString(secret, null) ?: return null
        p.edit().remove(secret).apply()
        val trackerId = saved.substringBefore('|')
        val at = saved.substringAfter('|').toLongOrNull() ?: 0
        if (System.currentTimeMillis() - at > KEEP_MS) return null
        return Orphan(trackerId, result)
    }

    fun isLink(uri: Uri?) = uri?.scheme == SCHEME

    /** Runs the sign-in for [t] (blocks until done, closed or 10 minutes). */
    fun run(context: Context, t: Tracker, cfg: GoogleViaWeb): Result {
        val secret = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val back = java.util.concurrent.LinkedBlockingQueue<Result>()
        waiting[secret] = back
        prefs(context).edit().apply {
            // Older ones out; this one kept in case Readync is closed while you're in the browser.
            prefs(context).all.forEach { (k, v) -> if (System.currentTimeMillis() - ((v as? String)?.substringAfter('|')?.toLongOrNull() ?: 0) > KEEP_MS) remove(k) }
            putString(secret, "${t.id}|${System.currentTimeMillis()}")
        }.apply()
        try {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 2_000
            val url = "http://localhost:${server.localPort}/$secret"
            val open = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { context.startActivity(open) } }
            val until = System.currentTimeMillis() + WAIT_MS
            while (System.currentTimeMillis() < until) {
                if (Thread.currentThread().isInterrupted) break
                back.poll()?.let { prefs(context).edit().remove(secret).apply(); return it }
                val sock = try { server.accept() } catch (_: SocketTimeoutException) { continue }
                val done = sock.use { s ->
                    s.soTimeout = 10_000
                    val inp = s.getInputStream().bufferedReader(Charsets.UTF_8)
                    val first = inp.readLine() ?: return@use null
                    var len = 0
                    while (true) {
                        val h = inp.readLine() ?: break
                        if (h.isEmpty()) break
                        if (h.lowercase().startsWith("content-length:")) len = h.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                    val parts = first.split(' ')
                    val method = parts.getOrNull(0).orEmpty()
                    val path = parts.getOrNull(1).orEmpty()
                    fun reply(code: String, type: String, body: String) {
                        val bytes = body.toByteArray(Charsets.UTF_8)
                        val head = "HTTP/1.1 $code\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
                        s.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
                    }
                    when {
                        method == "GET" && path.substringBefore('?') == "/$secret" -> { reply("200 OK", "text/html", page(t.name, cfg, secret, context.packageName)); null }
                        method == "POST" && path == "/$secret/done" && len in 1..20_000 -> {
                            val buf = CharArray(len); var got = 0
                            while (got < len) { val n = inp.read(buf, got, len - got); if (n < 0) break; got += n }
                            val o = runCatching { JSONObject(String(buf, 0, got)) }.getOrNull()
                            val refresh = o?.optString("refreshToken")?.takeIf { it.length > 20 }
                            if (refresh == null) { reply("400 Bad Request", "text/plain", "no session"); null }
                            else { reply("200 OK", "text/plain", "ok"); Result(refresh, o.optString("email").takeIf { it.contains('@') }) }
                        }
                        else -> { reply("404 Not Found", "text/plain", "not here"); null }
                    }
                }
                if (done != null) { prefs(context).edit().remove(secret).apply(); return done }
            }
        }
        } finally { waiting.remove(secret) }
        throw ServiceException("The Google sign-in wasn't finished; try again")
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

    /** The page: the site's own Firebase sign-in with Google, then the session handed back to Readync. */
    private fun page(name: String, cfg: GoogleViaWeb, secret: String, pkg: String): String = """<!DOCTYPE html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Sign in to ${esc(name)} for Readync</title>
<style>
body{margin:0;font-family:system-ui,sans-serif;background:#140A0F;color:#F2F1E6;display:flex;min-height:100vh;align-items:center;justify-content:center}
main{max-width:420px;padding:28px}h1{font-size:24px;margin:0 0 10px}p{color:#c9bfc3;line-height:1.5}
button{font:600 17px system-ui;border:0;border-radius:999px;padding:14px 22px;background:#FF4152;color:#fff;width:100%;margin-top:14px}
.quiet{background:transparent;color:#c9bfc3;border:1px solid #4a3a40}#msg{margin-top:16px;color:#19C2B2}
</style></head><body><main>
<h1>Sign in to ${esc(name)} with Google</h1>
<p>This page runs ${esc(name)}'s own sign-in on your phone. When you've chosen your Google account, Readync gets your ${esc(name)} session and nothing else.</p>
<button id="go">Continue with Google</button>
<button id="full" class="quiet">Popup blocked? Use a full page</button>
<p id="msg"></p>
<a id="back" style="display:none"><button>Finish in Readync</button></a>
</main>
<script src="$FIREBASE_JS/firebase-app-compat.js"></script>
<script src="$FIREBASE_JS/firebase-auth-compat.js"></script>
<script>
firebase.initializeApp({apiKey:"${esc(cfg.firebaseApiKey)}",authDomain:"${esc(cfg.firebaseAuthDomain)}"});
const auth=firebase.auth();
const msg=t=>document.getElementById('msg').textContent=t;
// The other way back, when Readync's little server can't be reached (Readync closed or paused while you were
// here): an app link that only Readync on this phone opens.
function backLink(user){
  const q='s=$secret&t='+encodeURIComponent(user.refreshToken)+'&e='+encodeURIComponent(user.email||'');
  return 'intent://done?'+q+'#Intent;scheme=readync-signin;package=$pkg;end';
}
async function hand(user){
  if(!user) return;
  msg('Signed in as '+(user.email||'you')+'. Handing it to Readync…');
  let ok=false;
  try{
    const r=await fetch('/$secret/done',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({refreshToken:user.refreshToken,email:user.email||''})});
    ok=r.ok;
  }catch(e){}
  if(ok){ msg('Done. Go back to Readync.'); try{await auth.signOut()}catch(e){} return; }
  const a=document.getElementById('back'); a.href=backLink(user); a.style.display='block';
  msg('Signed in. Tap Finish in Readync to bring it back.');
  try{ location.href=backLink(user); }catch(e){}
}
const provider=new firebase.auth.GoogleAuthProvider();
provider.setCustomParameters({prompt:'select_account'});
document.getElementById('go').onclick=()=>auth.signInWithPopup(provider).then(r=>hand(r.user)).catch(e=>msg(e.code==='auth/popup-blocked'?'The browser blocked the popup: use a full page below.':(e.message||String(e))));
document.getElementById('full').onclick=()=>auth.signInWithRedirect(provider).catch(e=>msg(e.message||String(e)));
auth.getRedirectResult().then(r=>hand(r&&r.user)).catch(e=>msg(e.message||String(e)));
</script></body></html>"""
}
