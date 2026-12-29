package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.bookLike
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.Nearby
import io.github.prithirajn.readync.source.PostBooks
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Discover › Catalogs › Nearby: where you are (or a city you're off to), its bookshops and libraries,
 * and books set there; the ones on your shelves marked. Location only when you tap for it.
 */
@Composable
internal fun NearbyView(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val context = LocalContext.current
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    var city by remember { mutableStateOf("") }
    var where by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var shops by remember { mutableStateOf<List<Nearby.Place>>(emptyList()) }
    var books by remember { mutableStateOf<List<Nearby.SetHere>>(emptyList()) }
    fun look(lat: Double, lon: Double, name: String) {
        busy = true; error = null; where = name
        scope.launch {
            val (s, b) = withContext(Dispatchers.IO) {
                runCatching { Nearby.shops(lat, lon) }.getOrDefault(emptyList()) to runCatching { Nearby.setHere(lat, lon) }.getOrDefault(emptyList())
            }
            shops = s; books = b; busy = false
            if (s.isEmpty() && b.isEmpty()) error = "Nothing found around $name."
        }
    }
    fun here() {
        val lm = context.getSystemService(android.location.LocationManager::class.java)
        @Suppress("MissingPermission")
        val loc = runCatching { listOf(android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.PASSIVE_PROVIDER).firstNotNullOfOrNull { lm.getLastKnownLocation(it) } }.getOrNull()
        if (loc != null) look(loc.latitude, loc.longitude, "you")
        else if (android.os.Build.VERSION.SDK_INT >= 30) {
            busy = true
            @Suppress("MissingPermission")
            runCatching { lm.getCurrentLocation(android.location.LocationManager.NETWORK_PROVIDER, null, context.mainExecutor) { l -> if (l != null) look(l.latitude, l.longitude, "you") else { busy = false; error = "Couldn't tell where you are. Type a city instead." } } }
                .onFailure { busy = false; error = "Couldn't tell where you are. Type a city instead." }
        } else error = "Couldn't tell where you are. Type a city instead."
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) here() else error = "No location allowed: type a city instead." }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Quiet("Bookshops, libraries and books set around you, or a city you're travelling to.", color = c.faint)
        VSpace(10)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1f)) { CpTextField(city, { city = it }, "A city or place", placeholder = "e.g. Edinburgh") }
            PillButton("Go", {
                if (city.isNotBlank()) { busy = true; error = null; scope.launch { val g = withContext(Dispatchers.IO) { runCatching { Nearby.geocode(city) }.getOrNull() }; if (g == null) { busy = false; error = "Couldn't find “$city”." } else look(g.first, g.second, g.third) } }
            })
        }
        VSpace(8)
        PillButton("Around me", {
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED) here()
            else ask.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        })
        // Signings, tours, launches and fairs in the news for authors you read.
        val events = remember(state.sffItems) {
            val re = Regex("(?i)\\b(signing|signed copies|book tour|on tour|launch event|in conversation|literary festival|lit fest|book fair|meet the author|author event)\\b")
            state.sffItems.filter { it.matchedLibraryBook != null && re.containsMatchIn((it.aiHeadline ?: it.title) + " " + (it.summary ?: "").take(400)) }.sortedByDescending { it.publishedAt }.take(5)
        }
        if (events.isNotEmpty()) {
            VSpace(12)
            Text("Events for authors you read", style = CpType.bodyStrong, color = c.text)
            for (e in events) Column(Modifier.fillMaxWidth().clickable { AppActions.pending.value = AppAction.Sff(e.id) }.padding(vertical = 5.dp)) {
                Text(e.aiHeadline ?: e.title, style = CpType.body, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Quiet(e.source.substringBefore(" ·"), color = c.faint)
            }
        }
        VSpace(12)
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = c.faint)
        error?.let { Text(it, style = CpType.small, color = c.errorText) }
        if (!busy && where != null) {
            if (books.isNotEmpty()) {
                Text("Books set around ${where}", style = CpType.bodyStrong, color = c.text)
                VSpace(4)
                for (b in books.take(20)) {
                    val mine = state.bookLike(b.title, b.author)
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(b.title + (b.author?.let { " · $it" } ?: ""), style = CpType.body, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Quiet(listOfNotNull(b.place.takeIf { it.isNotBlank() }, mine?.status?.label?.let { "on your shelves: $it" }).joinToString(" · "), color = if (mine != null) c.accentText else c.faint, maxLines = 1)
                        }
                        if (mine == null) PillButton("Want", { vm.addPostBooks(listOf(PostBooks.Found(b.title, b.author, null, null, null, "nearby"))) { vm.notify(it, null) } })
                    }
                }
                Quiet("From Wikidata.", color = c.faint)
                VSpace(14)
            }
            if (shops.isNotEmpty()) {
                Text("Bookshops and libraries", style = CpType.bodyStrong, color = c.text)
                VSpace(4)
                for (p in shops.take(30)) {
                    Column(Modifier.fillMaxWidth().clickable {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(" + Uri.encode(p.name) + ")")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }.padding(vertical = 5.dp)) {
                        Text(p.name, style = CpType.body, color = c.text)
                        Quiet(listOfNotNull(p.kind, p.street, String.format(java.util.Locale.US, "%.1f km", p.km)).joinToString(" · "), color = c.faint)
                    }
                }
                Quiet("From OpenStreetMap. Tap one for directions.", color = c.faint)
            }
        }
    }
}
