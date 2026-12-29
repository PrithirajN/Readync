package io.github.prithirajn.readync.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.FriendShelves
import io.github.prithirajn.readync.source.PostBooks
import io.github.prithirajn.readync.trackers.GoodreadsTracker
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Friends you've added, to pick one, and adding one from their Goodreads profile link. */
@Composable
private fun FriendPicker(state: Snapshot, picked: String?, onPick: (String) -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var friends by remember { mutableStateOf(FriendShelves.friends(context)) }
    var link by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    if (FriendShelves.session(state) == null) {
        Quiet("Link Goodreads under Sync first: friends' shelves are read through your own Goodreads.", color = c.errorText)
        return
    }
    if (friends.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            for (f in friends.take(4)) PillButton(f.name, { onPick(f.uid) }, outlined = picked != f.uid)
        }
    }
    CpTextField(link, { link = it }, "A friend's Goodreads profile link", placeholder = "goodreads.com/user/show/1234…")
    VSpace(8)
    CpTextField(name, { name = it }, "Their name", placeholder = "e.g. Riya")
    VSpace(8)
    PillButton("Add", {
        val uid = FriendShelves.uidIn(link) ?: return@PillButton
        FriendShelves.add(context, uid, name); friends = FriendShelves.friends(context); link = ""; name = ""; onPick(uid)
    })
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
/** Deals: gift ideas from a friend's Want to Read, each with its price now. */
@Composable
internal fun GiftIdeasCard(vm: AppViewModel, state: Snapshot, bare: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    val c = Cp.colors
    val row: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().clickable { open = true }.padding(14.dp)) {
            Text("Gift ideas", style = CpType.bodyStrong, color = c.text)
            Quiet("From their Goodreads Want to Read, with today's prices ›", color = c.faint)
        }
    }
    if (bare) row() else CpCard { row() }
    if (open) GuardedSheet(onDismissRequest = { open = false }, containerColor = c.surface) {
        val context = LocalContext.current
        var uid by remember { mutableStateOf(FriendShelves.friends(context).firstOrNull()?.uid) }
        var books by remember(uid) { mutableStateOf<List<GoodreadsTracker.ShelfBook>?>(null) }
        LaunchedEffect(uid) { uid?.let { u -> books = withContext(Dispatchers.IO) { runCatching { FriendShelves.giftIdeas(context, state, u) }.getOrDefault(emptyList()) } } }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Gift ideas", style = CpType.section, color = c.text)
            VSpace(10)
            FriendPicker(state, uid) { uid = it }
            VSpace(14)
            val list = books
            when {
                uid == null -> {}
                list == null -> CircularProgressIndicator(Modifier.size(20.dp), color = c.faint)
                list.isEmpty() -> Quiet("Nothing on their Want to Read that Goodreads shows you (their shelves may be private).")
                else -> for (b in list) GiftRow(vm, state, b)
            }
        }
    }
}

@Composable
private fun GiftRow(vm: AppViewModel, state: Snapshot, b: GoodreadsTracker.ShelfBook) {
    val c = Cp.colors
    var price by remember(b.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(b.id) { vm.priceQuote(b.title, b.author, null, null) { q -> price = quoteLine(q) } }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        BookCover(b.cover, b.title, 36.dp, 54.dp)
        HSpace(10)
        Column(Modifier.weight(1f)) {
            Text(b.title, style = CpType.bodyStrong, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Quiet(listOfNotNull(b.author, price ?: "checking the shops…").joinToString(" · "), maxLines = 1)
        }
        PillButton("Track", { vm.trackPostBooks(listOf(PostBooks.Found(b.title, b.author, b.cover, null, null, "gift"))) { vm.notify(it, null) } })
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
/** Stats: how your reading matches a friend's. */
@Composable
internal fun ShelfMatchCard(vm: AppViewModel, state: Snapshot, bare: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    val c = Cp.colors
    val row: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().clickable { open = true }.padding(14.dp)) {
            Text("Shelf match", style = CpType.bodyStrong, color = c.text)
            Quiet("How your reading matches theirs, and what to read next ›", color = c.faint)
        }
    }
    if (bare) row() else CpCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { row() }
    if (open) GuardedSheet(onDismissRequest = { open = false }, containerColor = c.surface) {
        val context = LocalContext.current
        var uid by remember { mutableStateOf(FriendShelves.friends(context).firstOrNull()?.uid) }
        var m by remember(uid) { mutableStateOf<FriendShelves.Match?>(null) }
        var looked by remember(uid) { mutableStateOf(false) }
        LaunchedEffect(uid) { uid?.let { u -> m = withContext(Dispatchers.IO) { runCatching { FriendShelves.match(context, state, u) }.getOrNull() }; looked = true } }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Shelf match", style = CpType.section, color = c.text)
            VSpace(10)
            FriendPicker(state, uid) { uid = it }
            VSpace(14)
            val r = m
            when {
                uid == null -> {}
                !looked -> CircularProgressIndicator(Modifier.size(20.dp), color = c.faint)
                r == null -> Quiet("Couldn't see their Read shelf (it may be private to you).")
                else -> {
                    Text("${r.score}% match", style = CpType.pageTitle, color = c.accentText)
                    Quiet("${r.both} book${if (r.both == 1) "" else "s"} you've both read.")
                    if (r.bothLoved.isNotEmpty()) { VSpace(12); Text("You both loved", style = CpType.small, color = c.quiet); r.bothLoved.forEach { Text(it.title, style = CpType.body, color = c.text) } }
                    if (r.forYou.isNotEmpty()) {
                        VSpace(12); Text("They loved, you haven't read", style = CpType.small, color = c.quiet)
                        r.forYou.forEach { b ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                                Text(b.title + (b.author?.let { " · $it" } ?: ""), style = CpType.body, color = c.text, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                PillButton("Want", { vm.addPostBooks(listOf(PostBooks.Found(b.title, b.author, b.cover, null, null, "friend"))) { vm.notify(it, null) } })
                            }
                        }
                    }
                    if (r.forThem.isNotEmpty()) { VSpace(12); Text("You loved, they haven't read: lend or recommend", style = CpType.small, color = c.quiet); r.forThem.forEach { Text(it.displayTitle + (it.author?.let { a -> " · $a" } ?: ""), style = CpType.body, color = c.text) } }
                }
            }
        }
    }
}

/**
 * A friend's shelves, in one place (they were split between Deals and Stats): gift ideas from their
 * Want to Read with prices, and how your reading matches theirs.
 */
@Composable
internal fun FriendsCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    Text("A friend's shelves", style = CpType.bodyStrong, color = c.text)
    VSpace(8)
    CpCard {
        Column {
            GiftIdeasCard(vm, state, bare = true)
            RowDivider()
            ShelfMatchCard(vm, state, bare = true)
        }
    }
}
