package io.github.prithirajn.readync.send

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.util.concurrent.Executors

/** One screen, in Readync's Highlighter look: where things stand, then three steps (pair, Mihon's folder, a backup), then updates. */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var root: LinearLayout
    private val work = Executors.newSingleThreadExecutor()

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun col(id: Int) = getColor(id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(20), dp(24), dp(20), dp(32)) }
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

    // --- Pieces (Readync's Highlighter look: ink, marker strokes, quiet rows) --------------------

    private val plex by lazy { runCatching { resources.getFont(R.font.hi_plex) }.getOrDefault(Typeface.SANS_SERIF) }
    private val kalam by lazy { runCatching { resources.getFont(R.font.hi_kalam) }.getOrDefault(Typeface.SERIF) }

    private fun text(s: CharSequence, size: Float = 15f, color: Int = R.color.ink, top: Int = 0, weight: Int = 400, line: Float = 1.15f) = TextView(this).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(col(color)); setLineSpacing(0f, line); includeFontPadding = false
        typeface = plex; fontVariationSettings = "'wght' $weight"
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    }

    /** A word or two in the marker hand. */
    private fun hand(s: CharSequence, size: Float, color: Int) = text(s, size, color).apply { typeface = kalam }

    /** The one thing to press now is [main], in marker yellow; the others are quiet. */
    private fun button(label: String, main: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); typeface = plex; fontVariationSettings = "'wght' 600"
        setTextColor(col(if (main) R.color.onMarker else R.color.ink)); minHeight = dp(48); minimumHeight = dp(48); minWidth = 0; minimumWidth = 0; stateListAnimator = null
        val shape = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            if (main) setColor(col(R.color.yellow)) else { setColor(col(R.color.raised)); setStroke(dp(1), col(R.color.track)) }
        }
        background = RippleDrawable(ColorStateList.valueOf(0x22808080), shape, null)
        setPadding(dp(18), 0, dp(18), 0)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) }
        setOnClickListener { onClick() }
    }

    private fun column(vararg views: View) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; views.forEach { addView(it) } }

    private fun buttons(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
        views.forEach { addView(it) }
    }

    /** One step: its number on a dab of its own marker (a tick once done), what it says, and its buttons. */
    private fun step(n: Int, done: Boolean, marker: Int, title: String, body: String, last: Boolean, vararg keys: View): View {
        val mark = hand(if (done) "✓" else n.toString(), 19f, R.color.onMarker).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0); background = Dab(col(if (done) R.color.green else marker), resources.displayMetrics.density, n * 7)
            contentDescription = if (done) "Done" else "Step $n"
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(34)).apply { marginEnd = dp(14) }
        }
        val words = column(text(title, 17f, weight = 600), text(body, 14.5f, R.color.quiet, top = 5, line = 1.25f)).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f); setPadding(0, dp(6), 0, 0)
            if (keys.isNotEmpty()) addView(buttons(*keys))
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(18), 0, dp(20)); addView(mark); addView(words) }
        return column(row).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            if (!last) addView(View(this@MainActivity).apply { setBackgroundColor(col(R.color.divider)) }, LinearLayout.LayoutParams(-1, dp(1)))
        }
    }

    // --- The screen ---------------------------------------------------------------------------

    private var opened = false

    /** "at 00:29", or "on 28 Dec at 00:29" when that wasn't today. */
    private fun made(at: Long): String {
        val time = android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(at))
        return if (DateUtils.isToday(at)) "at $time" else "on ${DateUtils.formatDateTime(this, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)} at $time"
    }

    private fun render() {
        root.removeAllViews()
        val paired = prefs.paired
        val folder = prefs.folder?.let { Uri.parse(it).lastPathSegment?.substringAfterLast(':')?.ifBlank { null } ?: "Internal storage" }
        val sent = prefs.lastAt > 0
        val ready = paired && folder != null
        val stuck = prefs.error?.takeIf { paired }

        val title = TitleView(this, "Send to", "Readync", plex, kalam, col(R.color.ink), col(R.color.onMarker), col(R.color.yellow), animate = !opened)
        opened = true

        // Where things stand.
        val done = listOf(paired, folder != null).count { it }
        val note = when {
            stuck != null -> "Something's stuck"
            sent && System.currentTimeMillis() - prefs.lastAt < DateUtils.MINUTE_IN_MILLIS -> "Sent just now"
            sent -> "Last sent " + DateUtils.getRelativeTimeSpanString(prefs.lastAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar { it.lowercaseChar() }
            ready -> "All set"
            else -> if (done == 0) "Two steps to go" else "One step to go"
        }
        val headline = when {
            stuck != null -> stuck
            sent -> "${prefs.lastSeries} series sent to your phone"
            ready -> "Waiting for your next backup"
            else -> "Your manga and comics, on your phone"
        }
        val sub = when {
            stuck != null -> if (folder == null) "Choose Mihon's folder below, then it can try again." else "It tries again on its own, or you can send now."
            // How old the backup itself is: what was read after it was made isn't in it.
            ready && sent && prefs.lastMade > 0 -> "From the backup made ${made(prefs.lastMade)}. What you've read since goes with the next one."
            ready -> "Each new Mihon backup goes on its own."
            else -> "Mihon on this device, Readync on your phone. This passes on what you've read, sealed so only your phone can open it."
        }
        val status = column(
            hand(note, 17f, if (stuck != null) R.color.bad else R.color.pinkText),
            text(headline, 21f, top = 2, weight = 600),
            text(sub, 14.5f, R.color.quiet, top = 6, line = 1.25f),
        ).apply {
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(col(R.color.raised)); setStroke(dp(1), col(R.color.hairline)) }
            setPadding(dp(18), dp(16), dp(18), dp(18))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) }
            if (!ready && done > 0) addView(MarkerBar(this@MainActivity, done / 2f, col(R.color.yellow), col(R.color.track)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
            if (ready) addView(buttons(button("Send newest now", main = true) { sendNewest() }))
        }

        val steps = column(
            if (!paired) step(1, false, R.color.yellow, "Pair with your phone",
                "In Readync on your phone, open Sync › Sources › Manga & comics › On another device › Pair a device.", false,
                button("Scan pairing code", main = true) { scan() }, button("Paste link") { paste() })
            else step(1, true, R.color.yellow, "Paired with your phone", "Readync calls this device “${prefs.name}”.", false,
                button("Rename") { rename() }, button("Unpair") { confirmUnpair() }),
            if (folder == null) step(2, false, R.color.blue, "Choose Mihon's folder",
                "It's the one in Mihon › Settings › Data and storage › Storage location. Only backups are read, never your downloads.", false,
                button("Choose folder", main = paired) { pickFolder.launch() })
            else step(2, true, R.color.blue, "Watching $folder", "New backups there are sent for you.", false,
                button("Change folder") { pickFolder.launch() }),
            step(3, sent, R.color.pink, "Make a backup",
                "In Mihon, open Settings › Data and storage › Create backup and save it in that folder. It's sent within seconds. Automatic backups count too.", true),
        )

        // Updates, and the battery tip.
        val foot = column(
            text("Backups not going on their own? Set Battery to Unrestricted in this app's settings.", 13f, R.color.quiet, line = 1.25f),
            text("Version ${BuildConfig.VERSION_NAME}" + (prefs.newVersion?.let { " · $it is out" } ?: ""), 13f, R.color.quiet, top = 16),
        ).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
            addView(link("Open this app's settings") { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }, 1)
            addView(
                if (prefs.newVersion != null) link("Get ${prefs.newVersion}") { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.DOWNLOAD))) }
                else link("Check for updates") { maybeCheckUpdates(true) },
            )
        }

        // A phone, or a tablet held upright: one column. A wide tablet: where things stand on the left, the steps beside it.
        val wide = resources.configuration.screenWidthDp
        if (wide >= 840) {
            val left = column(title, status, foot).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 5f).apply { marginEnd = dp(48) } }
            val right = column(steps).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 6f); setPadding(0, dp(48), 0, 0) }
            root.addView(LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; addView(left); addView(right) }, LinearLayout.LayoutParams(dp(minOf(wide - 80, 1080)), -2))
        } else {
            val page = column(title, status, steps, foot)
            steps.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            root.addView(page, LinearLayout.LayoutParams(if (wide > 640) dp(600) else -1, -2))
        }
    }

    private fun link(label: String, onClick: () -> Unit) = text(label, 14f, R.color.link, weight = 600).apply {
        gravity = Gravity.CENTER_VERTICAL; minHeight = dp(44)
        layoutParams = LinearLayout.LayoutParams(-2, -2)
        setOnClickListener { onClick() }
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
                val before = prefs.folderSent
                if (Watch.check(this, force = true)) { if (before != null && before == prefs.folderSent) "Sent again: there's no newer backup than the one made ${made(prefs.lastMade)}. Make one in Mihon to send what you've read since." else "Sent the backup made ${made(prefs.lastMade)}" } else "No Mihon backup in that folder yet"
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
