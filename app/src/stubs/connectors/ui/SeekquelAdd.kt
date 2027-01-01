package io.github.prithirajn.readync.ui

import androidx.compose.runtime.Composable
import io.github.prithirajn.readync.data.Release
import io.github.prithirajn.readync.data.Snapshot

/** This edition doesn't include adding books to Seekquel's catalogue, so there's nothing to show. */
@Composable
internal fun SeekquelAddRow(@Suppress("UNUSED_PARAMETER") vm: AppViewModel, @Suppress("UNUSED_PARAMETER") state: Snapshot, @Suppress("UNUSED_PARAMETER") coming: List<Release>) = Unit

internal const val SEEKQUEL_CATALOGUE = false

@Composable
internal fun SeekquelAddBook(@Suppress("UNUSED_PARAMETER") vm: AppViewModel, @Suppress("UNUSED_PARAMETER") book: io.github.prithirajn.readync.data.Book, @Suppress("UNUSED_PARAMETER") onClose: () -> Unit) = Unit
