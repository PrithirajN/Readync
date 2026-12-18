package io.github.prithirajn.readync.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope

/**
 * A screen's coroutine scope (as rememberCoroutineScope, cancelled when the screen goes) where an
 * error that escapes a job is written to the sync log and shown as a short message instead of
 * closing the app.
 */
@Composable
fun rememberSafeScope(): CoroutineScope {
    val base = rememberCoroutineScope()
    val app = LocalContext.current.applicationContext
    return remember(base) {
        CoroutineScope(base.coroutineContext + CoroutineExceptionHandler { _, e ->
            runCatching { (app as io.github.prithirajn.readync.ReadyncApp).store.log(null, "Something went wrong: ${e.javaClass.simpleName}${e.message?.let { ": $it" } ?: ""}", error = true) }
            runCatching { android.widget.Toast.makeText(app, "Something went wrong" + (e.message?.let { ": ${it.take(120)}" } ?: ""), android.widget.Toast.LENGTH_LONG).show() }
        })
    }
}
