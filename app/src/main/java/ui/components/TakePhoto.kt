package io.github.prithirajn.readync.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * Taking a photo with the camera app (5 Dec). The app asks for the camera for its own scanners,
 * and once it has asked, Android won't let another app take a photo for it while that permission
 * is off: the camera app is refused, and the app crashed. So it's asked for first (if it was
 * turned off), and a refusal is said, never thrown.
 */
class PhotoTaker internal constructor(
    private val context: Context,
    private val take: (Uri) -> Unit,
    private val ask: (Uri) -> Unit,
) {
    /** Opens the camera app to take a photo into [uri]; throws [ActivityNotFoundException] with no camera app, as before. */
    fun launch(uri: Uri) {
        if (needsAsking(context)) { ask(uri); return }
        try { take(uri) } catch (e: SecurityException) { refused(context) }
    }

    companion object {
        /** Whether the app asks for the camera (the pro and lite manifests do) and it's not allowed now. */
        internal fun needsAsking(context: Context): Boolean {
            val declared = runCatching {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.contains(Manifest.permission.CAMERA) == true
            }.getOrDefault(true)
            return declared && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        }

        internal fun refused(context: Context) {
            Toast.makeText(context, "The camera is turned off for Readync. Allow it in Settings › Apps › Readync › Permissions to take photos.", Toast.LENGTH_LONG).show()
        }
    }
}

/** A [PhotoTaker] calling [onResult] with whether a photo was taken, like ActivityResultContracts.TakePicture. */
@Composable
fun rememberPhotoTaker(onResult: (Boolean) -> Unit): PhotoTaker {
    val context = LocalContext.current
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture(), onResult)
    val waiting = remember { arrayOfNulls<Uri>(1) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val uri = waiting[0]; waiting[0] = null
        if (uri == null) return@rememberLauncherForActivityResult
        if (!ok) { PhotoTaker.refused(context); onResult(false); return@rememberLauncherForActivityResult }
        try { camera.launch(uri) }
        catch (e: SecurityException) { PhotoTaker.refused(context); onResult(false) }
        catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "No camera app found.", Toast.LENGTH_LONG).show(); onResult(false)
        }
    }
    return remember(camera, ask) { PhotoTaker(context, { camera.launch(it) }, { uri -> waiting[0] = uri; ask.launch(Manifest.permission.CAMERA) }) }
}
