package io.github.prithirajn.readync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.source.BookCopies
import io.github.prithirajn.readync.source.SessionLog
import io.github.prithirajn.readync.sync.ReadingLog
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Words in a book copy kept here, counted once and remembered. */
internal object WordCounts {
    fun of(context: android.content.Context, document: String): Int? {
        val prefs = context.getSharedPreferences("word-counts", android.content.Context.MODE_PRIVATE)
        prefs.getInt(document, -1).takeIf { it >= 0 }?.let { return it.takeIf { n -> n > 0 } }
        if (!BookCopies.has(context, document)) return null
        val book = BookCopies.open(context, document) ?: return null
        val n = (0 until book.size).sumOf { i -> book.chapter(i)?.let { ReadingLog.countWords(it.text) } ?: 0 }
        prefs.edit().putInt(document, n).apply()
        return n.takeIf { it > 0 }
    }
}

