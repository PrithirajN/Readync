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

/** One screen: pairing, the two ways backups go, what was last sent, and updates. */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var root: LinearLayout
    private val work = Executors.newSingleThreadExecutor()

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun col(id: Int) = getColor(id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(28), dp(20), dp(40)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(col(R.color.page)); isFillViewport = true; addView(root) })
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

    // --- Pieces -------------------------------------------------------------------------------

    private fun text(s: CharSequence, size: Float = 16f, bold: Boolean = false, color: Int = R.color.ink, top: Int = 0) = TextView(this).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(col(color)); setLineSpacing(0f, 1.25f)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    }

    private fun button(label: String, filled: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(col(if (filled) R.color.page else R.color.ink)); minHeight = dp(46); stateListAnimator = null
        background = GradientDrawable().apply { cornerRadius = dp(23).toFloat(); if (filled) setColor(col(R.color.ink)) else { setColor(0); setStroke(dp(2), col(R.color.ink)) } }
        setPadding(dp(18), 0, dp(18), 0)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10); marginEnd = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun card(title: String, vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(18))
        background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(col(R.color.card)) }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
        addView(text(title, 17f, bold = true))
        views.forEach { addView(it) }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; views.forEach { addView(it) } }

    // --- The screen ---------------------------------------------------------------------------

    private fun render() {
        root.removeAllViews()
        root.addView(row(
            ImageView(this).apply { setImageResource(R.mipmap.ic_launcher); layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) } },
            text("Send to Readync", 26f, bold = true),
        ))
        root.addView(text("Passes what you read in Mihon here on to Readync on your phone: manga and comics, down to the page.", 15f, color = R.color.dim, top = 10))

        // Your phone.
        if (!prefs.paired) {
            root.addView(card("1  Pair with your phone",
                text("In Readync on your phone: Sync › Sources › Manga & comics › On another device › Pair a device. Then scan its code here.", 15f, color = R.color.dim, top = 6),
                row(button("Scan pairing code", filled = true) { scan() }, button("Paste link") { paste() }),
            ))
        } else {
            val last = if (prefs.lastAt > 0) "Last sent ${DateUtils.getRelativeTimeSpanString(prefs.lastAt)} · ${prefs.lastSeries} series" + (prefs.lastHow?.let { " · $it" } ?: "") else "Nothing sent yet"
            root.addView(card("Paired with your phone ✓",
                text(last, 15f, color = R.color.dim, top = 6),
                *listOfNotNull(prefs.error?.let { text(it, 14f, color = R.color.bad, top = 6) }).toTypedArray(),
            ))
        }

        // Backups you make.
        root.addView(card("Backups you make",
            text("In Mihon: More › Settings › Data and storage › Create backup. In the save screen, open the menu (☰) and choose Send to Readync, then Save. It's sent the moment it's saved, and the save screen opens there next time.", 15f, color = R.color.dim, top = 6),
            text("The last 5 stay here too (Files app › Send to Readync), so you can still restore Mihon from them.", 14f, color = R.color.dim, top = 8),
        ))

        // Automatic backups.
        val folder = prefs.folder?.let { Uri.parse(it).lastPathSegment?.substringAfterLast(':')?.ifBlank { null } }
        root.addView(card("Automatic backups",
            text(if (folder == null) "Choose the autobackup folder inside Mihon's storage location (shown in Mihon › Settings › Data and storage). Only that folder is read; your downloads are never touched."
                else "Watching $folder. Each new automatic backup is sent within a minute or so (at most 15).", 15f, color = R.color.dim, top = 6),
            row(*listOfNotNull(
                button(if (folder == null) "Choose the folder" else "Change folder", filled = folder == null && prefs.paired) { pickFolder.launch() },
                folder?.let { button("Send newest now") { sendNewest() } },
            ).toTypedArray()),
        ))

        // This device's name.
        val name = EditText(this).apply {
            setText(prefs.name); setTextColor(col(R.color.ink)); setSingleLine(); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setStroke(dp(1), col(R.color.line)); setColor(col(R.color.page)) }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            setOnFocusChangeListener { v, has -> if (!has) prefs.name = (v as EditText).text.toString().trim() }
        }
        root.addView(card("This device's name in Readync", name))

        // Updates, and unpairing.
        val v = BuildConfig.VERSION_NAME
        root.addView(text("Send to Readync $v" + (prefs.newVersion?.let { " · $it is out" } ?: ""), 13f, color = R.color.dim, top = 22))
        root.addView(row(*listOfNotNull(
            if (prefs.newVersion != null) button("Get $v → ${prefs.newVersion}", filled = true) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.DOWNLOAD))) }
            else button("Check for updates") { maybeCheckUpdates(true) },
            if (prefs.paired) button("Unpair") { confirmUnpair() } else null,
        ).toTypedArray()))
        root.addView(text("If backups don't go on their own, allow this app to run in the background: Settings › Apps › Send to Readync › Battery › Unrestricted.", 13f, color = R.color.dim, top = 14))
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
        fun launch() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 7)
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
                if (Watch.check(this, force = true)) "Sent the newest backup" else "No backup in that folder yet"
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
