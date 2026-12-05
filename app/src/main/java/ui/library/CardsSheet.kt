package io.github.prithirajn.readync.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Cards
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * Your library and bookshop cards, ready to scan at the counter: tap one for its barcode, big and
 * bright. Add one by scanning the card itself, or typing its number.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CardsSheet(onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var cards by remember { mutableStateOf(Cards.all(context)) }
    var showing by remember { mutableStateOf<Cards.Card?>(null) }
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var format by remember { mutableStateOf("CODE_128") }
    var said by remember { mutableStateOf<String?>(null) }
    GuardedSheet(onDismissRequest = onClose, containerColor = c.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Your cards", style = CpType.section, color = c.text)
            Quiet("Library and bookshop cards, to show at the counter. Kept on this phone.", color = c.faint)
            VSpace(12)
            val s = showing
            if (s != null) {
                // Full brightness while the barcode is up, so the counter's scanner reads it.
                val act = context as? android.app.Activity
                DisposableEffect(s) {
                    val w = act?.window; val before = w?.attributes?.screenBrightness
                    w?.attributes = w.attributes?.apply { screenBrightness = 1f }
                    onDispose { w?.attributes = w.attributes?.apply { screenBrightness = before ?: -1f } }
                }
                val bmp = remember(s) { Cards.barcode(s, 900, 300) }
                Column(Modifier.fillMaxWidth().background(Color.White).padding(16.dp)) {
                    Text(s.name, style = CpType.bodyStrong, color = Color.Black)
                    VSpace(8)
                    bmp?.let { Image(it.asImageBitmap(), s.name, Modifier.fillMaxWidth().height(if (it.width == it.height) 240.dp else 120.dp)) }
                    VSpace(6)
                    Text(s.number, style = CpType.body, color = Color.Black)
                }
                VSpace(8)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Done", { showing = null })
                    PillButton("Remove", { Cards.remove(context, s.number); cards = Cards.all(context); showing = null }, danger = true)
                }
                VSpace(16)
            }
            for (card in cards) {
                CpCard(Modifier.padding(bottom = 8.dp)) {
                    Column(Modifier.fillMaxWidth().clickable { showing = card }.padding(14.dp)) {
                        Text(card.name, style = CpType.bodyStrong, color = c.text)
                        Quiet("•••• " + card.number.takeLast(4) + " · tap to show", color = c.faint)
                    }
                }
            }
            VSpace(8)
            Text("Add a card", style = CpType.small, color = c.quiet)
            VSpace(6)
            CpTextField(name, { name = it }, "Name", placeholder = "e.g. Kolkata Central Library")
            VSpace(8)
            CpTextField(number, { number = it.trim() }, "Card number", placeholder = "as printed, or scan it")
            VSpace(8)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Scan the card", {
                    val opts = com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions.Builder().enableAutoZoom().build()
                    com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(context, opts).startScan()
                        .addOnSuccessListener { b -> b.rawValue?.let { number = it; format = Cards.formatOf(b.format) } }
                        .addOnFailureListener { said = "The scanner couldn't start here. Type the number instead." }
                })
                PillButton("Save", {
                    if (name.isBlank() || number.isBlank()) said = "Give it a name and a number."
                    else { Cards.add(context, Cards.Card(name.trim(), number, format)); cards = Cards.all(context); name = ""; number = ""; format = "CODE_128"; said = null }
                }, outlined = false)
            }
            said?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
        }
    }
}
