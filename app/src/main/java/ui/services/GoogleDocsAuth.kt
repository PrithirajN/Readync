package io.github.prithirajn.readync.ui

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import io.github.prithirajn.readync.sync.MoreExports
import java.util.concurrent.TimeUnit

/**
 * Google Docs for highlights (6 Dec): a token for Drive's "files this app made" scope from Play
 * services, the way Google Books gets its own; the first time needs you to allow it on screen
 * (Highlights › Google Docs › Connect), after that it comes without a screen.
 */
object GoogleDocsAuth {
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"

    fun request(): AuthorizationRequest = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    @Volatile private var cached: Pair<String, Long>? = null

    fun install(app: Context) {
        MoreExports.googleToken = {
            cached?.takeIf { it.second > System.currentTimeMillis() }?.first ?: runCatching {
                val r = Tasks.await(Identity.getAuthorizationClient(app).authorize(request()), 30, TimeUnit.SECONDS)
                if (r.hasResolution()) null else r.accessToken?.takeIf { it.isNotBlank() }?.also { cached = it to System.currentTimeMillis() + 45 * 60_000L }
            }.getOrNull()
        }
    }

    fun remember(token: String) { cached = token to System.currentTimeMillis() + 45 * 60_000L }
}
