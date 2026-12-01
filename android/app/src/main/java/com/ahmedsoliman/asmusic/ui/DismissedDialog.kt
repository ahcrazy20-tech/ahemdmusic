package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.core.Dismissed

/** Songs that were deleted or marked "not interested": undo any of them here. */
@Composable
fun DismissedDialog(onClose: () -> Unit) {
    val v by Dismissed.version.collectAsState()
    val list = remember(v) { Dismissed.all().asReversed() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Hidden from suggestions (${list.size})") },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (list.isEmpty()) Text("Nothing here. Songs you delete, or long-press in Discover, are listed here and never suggested again.")
                val artists = remember(v) { Dismissed.artists() }
                if (artists.isNotEmpty()) Text("Artists", style = MaterialTheme.typography.titleSmall)
                artists.forEach { a ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(a, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { Dismissed.removeArtist(a) }) { Text("Show again") }
                    }
                }
                if (artists.isNotEmpty() && list.isNotEmpty()) Text("Songs", style = MaterialTheme.typography.titleSmall)
                list.forEach { it ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(it.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(it.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { Dismissed.remove(it) }) { Text("Show again") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        dismissButton = { if (list.isNotEmpty()) TextButton(onClick = { Dismissed.clear() }) { Text("Show all again") } }
    )
}
