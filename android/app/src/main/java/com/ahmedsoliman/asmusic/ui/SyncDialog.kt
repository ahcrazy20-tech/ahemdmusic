package com.ahmedsoliman.asmusic.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Sync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Link phones through one file in Google Drive; playlists and favourites follow. */
@Composable
fun SyncDialog(app: AsMusicApp, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val busy by Sync.busy.collectAsState()
    val result by Sync.last.collectAsState()
    var linked by remember { mutableStateOf(Sync.uri(ctx) != null) }
    var note by remember { mutableStateOf("") }

    fun runSync() {
        scope.launch { withContext(Dispatchers.IO) { Sync.sync(ctx, app.library) } }
    }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) { Sync.link(ctx, uri); linked = true; runSync() }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { Sync.link(ctx, uri); linked = true; runSync() }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Tarab Sync") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!linked) {
                    Text("Keep playlists, favourites and play counts the same on all your phones. No account needed: the phones share one file in your Google Drive.")
                    Text("1. On the first phone tap New sync file and save it in Drive.", style = MaterialTheme.typography.bodySmall)
                    Text("2. On the other phone tap Use existing file and pick the same file.", style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { create.launch("tarab-sync.json") }, modifier = Modifier.fillMaxWidth()) { Text("New sync file") }
                    OutlinedButton(onClick = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Use existing file")
                    }
                } else {
                    val lastAt = Sync.lastSync(ctx)
                    Text(
                        if (lastAt > 0) "Last synced " + android.text.format.DateUtils.getRelativeTimeSpanString(lastAt) else "Not synced yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(enabled = !busy, onClick = { runSync() }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Syncing…" else "Sync now") }
                    if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    result?.let { r ->
                        Text(r.message, color = if (r.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        if (r.missing.isNotEmpty()) {
                            Text("${r.missing.size} songs from your other phone aren't on this one", fontWeight = FontWeight.Bold)
                            r.missing.take(5).forEach {
                                Text("• ${it.artist} — ${it.title}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                            if (r.missing.size > 5) Text("and ${r.missing.size - 5} more", style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = {
                                note = "Finding them…"
                                val list = r.missing
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) { Sync.toDownloads(list) }
                                    val (queued, _) = app.downloads.enqueueAll(res)
                                    note = "Downloading $queued songs"
                                }
                            }) { Text("Download them here") }
                        }
                    }
                    if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "Syncs by itself when you open Tarab (at most once an hour). Drive can take a minute to carry changes between phones.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row {
                        TextButton(onClick = { open.launch(arrayOf("*/*")) }) { Text("Change file") }
                        TextButton(onClick = { Sync.unlink(ctx); linked = false }) { Text("Unlink") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}
