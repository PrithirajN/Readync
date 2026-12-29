package io.github.prithirajn.readync.send

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.util.concurrent.Executors

/** One screen: where things stand, then three steps (pair, Mihon's folder, a backup), then updates. */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var root: LinearLayout
    private val work = Executors.newSingleThreadExecutor()

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun col(id: Int) = getColor(id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(32)) }
        val scroll = ScrollView(this).apply { setBackgroundColor(col(R.color.page)); isFillViewport = true; clipToPadding = false; addView(root) }
        // Drawn edge to edge (Android 15+): keep clear of the status and navigation bars.
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        setContentView(scroll)
        intent?.data?.let { pairFrom(it.toString()) }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.let { pairFrom(it.toString()) }
    }

    override fun onResume() {
        super.onResume()
        render()
        maybeCheckUpdates(false)
    }

    // --- Pieces (Readync's look: paper, ink, a coloured ledge under each card) -------------------

    private val display by lazy { runCatching { resources.getFont(R.font.riso_bodoni) }.getOrDefault(Typeface.SERIF) }
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private fun text(s: CharSequence, size: Float = 15f, color: Int = R.color.ink, top: Int = 0, face: Typeface? = null) = TextView(this).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(col(color)); setLineSpacing(0f, 1.2f)
        face?.let { typeface = it }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    }

    private fun button(label: String, filled: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); typeface = medium
        setTextColor(col(if (filled) R.color.onRed else R.color.ink)); minHeight = dp(44); minimumHeight = dp(44); stateListAnimator = null
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            if (filled) setColor(col(R.color.red)) else { setColor(0); setStroke(dp(2), col(R.color.ink)) }
        }
        setPadding(dp(18), 0, dp(18), 0)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12); marginEnd = dp(8) }
        setOnClickListener { onClick() }
    }

    /** A card with a solid ledge of [ledge] ink below and to the right, like Readync's. */
    private fun ledged(ledge: Int, fill: Int, top: Int, vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val r = dp(18).toFloat()
        val under = GradientDrawable().apply { cornerRadius = r; setColor(col(ledge)) }
        val face = GradientDrawable().apply { cornerRadius = r; setColor(col(fill)) }
        background = android.graphics.drawable.LayerDrawable(arrayOf(under, face)).apply {
            setLayerInset(0, dp(5), dp(5), 0, 0); setLayerInset(1, 0, 0, dp(5), dp(5))
        }
        setPadding(dp(18), dp(16), dp(18 + 5), dp(18 + 5))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
        views.forEach { addView(it) }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; views.forEach { addView(it) }
    }

    /** One step: its number (or a tick when done), a title, what it says, and its buttons. */
    private fun step(n: Int, done: Boolean, title: String, body: CharSequence?, vararg buttons: View): View {
        val mark = TextView(this).apply {
            text = if (done) "✓" else n.toString(); gravity = Gravity.CENTER; typeface = medium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); setTextColor(col(if (done) R.color.onRed else R.color.ink))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (done) setColor(col(R.color.teal)) else { setColor(0); setStroke(dp(2), col(R.color.ink)) }
            }
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(12) }
        }
        val head = row(mark, text(title, 18f, face = medium).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        val inner = mutableListOf<View>(head)
        body?.let { inner += text(it, 14.5f, R.color.dim, top = 6).apply { setPadding(dp(42), 0, 0, 0) } }
        if (buttons.isNotEmpty()) inner += row(*buttons).apply { setPadding(dp(42), 0, 0, 0) }
        return ledged(if (done) R.color.teal else R.color.line, R.color.card, 14, *inner.toTypedArray())
    }

    // --- The screen ---------------------------------------------------------------------------

    private fun render() {
        root.removeAllViews()
        val paired = prefs.paired
        val folder = prefs.folder?.let { Uri.parse(it).lastPathSegment?.substringAfterLast(':')?.ifBlank { null } ?: "Internal storage" }
        val ready = paired && folder != null

        // Title.
        root.addView(row(
            ImageView(this).apply { setImageResource(R.mipmap.ic_launcher); layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) } },
            text("Send to Readync", 30f, face = display).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) },
        ))

        // Where things stand: the dark "screen", as on Readync's own cards.
        val left = listOf(!paired, folder == null).count { it }
        val headline = when {
            prefs.error != null && paired -> "Something's stuck"
            ready -> "Ready"
            else -> if (left == 1) "One step left" else "Two steps left"
        }
        val sub = when {
            prefs.error != null && paired -> prefs.error!!
            prefs.lastAt > 0 -> "Last sent ${DateUtils.getRelativeTimeSpanString(prefs.lastAt)}: ${prefs.lastSeries} series" + (prefs.lastHow?.let { " ($it)" } ?: "")
            ready -> "Make a backup in Mihon and it goes to your phone."
            else -> "Mihon here, Readync on your phone: your manga and comics, to the page."
        }
        root.addView(ledged(if (prefs.error != null && paired) R.color.red else if (ready) R.color.teal else R.color.yellow, R.color.screen, 18,
            text(headline, 26f, R.color.screenText, face = display),
            text(sub, 14.5f, if (prefs.error != null && paired) R.color.red else R.color.screenDim, top = 4),
        ))

        // 1 · Pair.
        root.addView(
            if (!paired) step(1, false, "Pair with your phone",
                "In Readync on your phone: Sync › Sources › Manga & comics › On another device › Pair a device.",
                button("Scan its code", filled = true) { scan() }, button("Paste link") { paste() })
            else step(1, true, "Paired with your phone", "Shown in Readync as “${prefs.name}”.",
                button("Rename") { rename() }, button("Unpair") { confirmUnpair() }),
        )

        // 2 · Mihon's folder.
        root.addView(
            if (folder == null) step(2, false, "Let it see Mihon's folder",
                "Pick the Mihon folder (Mihon › Settings › Data and storage › Storage location). Only backups are read; downloads are never opened.",
                button("Choose Mihon's folder", filled = paired) { pickFolder.launch() })
            else step(2, true, "Watching $folder", "Automatic backups go on their own.",
                button("Change") { pickFolder.launch() }, button("Send newest now") { sendNewest() }),
        )

        // 3 · Making a backup.
        root.addView(step(3, prefs.lastAt > 0, "Make a backup",
            "Mihon › Settings › Data and storage › Create backup, and save it in the Mihon folder. It's sent within seconds.",
        ))

        // Updates; the battery tip.
        val v = BuildConfig.VERSION_NAME
        root.addView(text("Version $v" + (prefs.newVersion?.let { " · $it is out" } ?: ""), 13f, R.color.dim, top = 24))
        root.addView(row(
            if (prefs.newVersion != null) button("Get ${prefs.newVersion}", filled = true) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.DOWNLOAD))) }
            else button("Check for updates") { maybeCheckUpdates(true) },
        ))
        root.addView(text("Backups not going on their own? Settings › Apps › Send to Readync › Battery › Unrestricted.", 13f, R.color.dim, top = 14))
    }

    private fun rename() {
        val field = EditText(this).apply { setText(prefs.name); setSingleLine(); setSelection(text.length) }
        AlertDialog.Builder(this).setTitle("This device's name in Readync").setView(
            LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(field, LinearLayout.LayoutParams(-1, -2)) },
        ).setPositiveButton("Save") { _, _ -> field.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.name = it }; render() }
            .setNegativeButton("Cancel", null).show()
    }

    // --- Actions ------------------------------------------------------------------------------

    private fun scan() {
        GmsBarcodeScanning.getClient(this).startScan()
            .addOnSuccessListener { b -> pairFrom(b.rawValue.orEmpty()) }
            .addOnFailureListener { Toast.makeText(this, "Couldn't open the scanner: ${it.message}", Toast.LENGTH_LONG).show() }
    }

    private fun paste() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (!pairFrom(clip)) Toast.makeText(this, "Copy the pairing link from Readync on your phone first", Toast.LENGTH_LONG).show()
    }

    private fun pairFrom(text: String): Boolean {
        val p = PairLink.parse(text) ?: run {
            if (text.isNotBlank()) Toast.makeText(this, "That isn't Readync's pairing code", Toast.LENGTH_LONG).show()
            return false
        }
        prefs.topic = p.first; prefs.key = p.second; prefs.relay = p.third; prefs.error = null
        if (prefs.folder != null) Watch.start(this)
        Toast.makeText(this, "Paired with your phone", Toast.LENGTH_SHORT).show()
        render()
        return true
    }

    private val pickFolder = object {
        fun launch() = startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                // Opens at Internal storage › Mihon, Mihon's usual storage location.
                .putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Mihon")),
            7,
        )
    }

    @Deprecated("Activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != 7 || resultCode != RESULT_OK || uri == null) return
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs.folder?.let { old -> if (old != uri.toString()) runCatching { contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        prefs.folder = uri.toString(); prefs.folderSent = null
        Watch.start(this)
        render()
        sendNewest()
    }

    private fun sendNewest() {
        if (!prefs.paired) return
        Toast.makeText(this, "Looking for the newest backup…", Toast.LENGTH_SHORT).show()
        work.execute {
            val msg = try {
                if (Watch.check(this, force = true)) "Sent the newest backup" else "No Mihon backup in that folder yet"
            } catch (e: Exception) { prefs.error = e.message; "Couldn't send: ${e.message}" }
            runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); render() }
        }
    }

    private fun confirmUnpair() {
        AlertDialog.Builder(this).setTitle("Unpair from your phone?")
            .setMessage("Backups stop going to Readync until you scan a pairing code again.")
            .setPositiveButton("Unpair") { _, _ -> prefs.unpair(); render() }
            .setNegativeButton("Keep", null).show()
    }

    private fun maybeCheckUpdates(asked: Boolean) {
        if (!asked && System.currentTimeMillis() - prefs.checkedUpdatesAt < DateUtils.DAY_IN_MILLIS) return
        work.execute {
            val newer = runCatching { Updates.newer(BuildConfig.VERSION_NAME) }
            prefs.checkedUpdatesAt = System.currentTimeMillis()
            newer.getOrNull().let { prefs.newVersion = it }
            runOnUiThread {
                if (asked) Toast.makeText(this, newer.fold({ it?.let { v -> "$v is out" } ?: "This is the newest" }, { "Couldn't check: ${it.message}" }), Toast.LENGTH_SHORT).show()
                render()
            }
        }
    }
}

/** A backup shared here (Files app › Share, or Mihon's notification): sent at once. */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = when (intent?.action) {
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        // Read before this closes: the leave to read a shared file ends with it.
        val bytes = uri?.let { u -> runCatching { contentResolver.openInputStream(u)?.use { it.readBytes() } }.getOrNull() }
        if (!Prefs(this).paired) {
            Toast.makeText(this, "Pair with your phone first", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java)); finish(); return
        }
        if (bytes == null || bytes.isEmpty()) { Toast.makeText(this, "The shared file arrived empty", Toast.LENGTH_LONG).show(); finish(); return }
        val f = java.io.File(java.io.File(filesDir, "backups").apply { mkdirs() }, "shared-${System.currentTimeMillis()}.tachibk")
        f.writeBytes(bytes)
        Toast.makeText(this, "Sending to Readync…", Toast.LENGTH_SHORT).show()
        Sender.sendFileSoon(this, f, "shared")
        finish()
    }
}
