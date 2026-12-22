package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Catalog
import com.ahmedsoliman.asmusic.core.SearchResult
import com.ahmedsoliman.asmusic.core.ShareKit
import com.ahmedsoliman.asmusic.core.ShareLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun QrImage(link: String) {
    val bmp = remember(link) { ShareLinks.qr(link) }
    if (bmp != null) Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = bmp.asImageBitmap(), contentDescription = "QR code",
            modifier = Modifier.size(240.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(8.dp)
        )
    }
}

/** Share a playlist: QR to scan, or a link + track list for chat apps. */
@Composable
fun ShareListDialog(name: String, items: List<ShareLinks.Item>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val qrLink = remember(items) { ShareLinks.encode("list", name, items.take(ShareLinks.MAX_QR)) }
    val fullLink = remember(items) { ShareLinks.encode("list", name, items) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Share \"$name\"") },
        text = {
            Column {
                Text(
                    "Scan with a phone that has Tarab." + if (items.size > ShareLinks.MAX_QR) " QR holds the first ${ShareLinks.MAX_QR}; the link has all ${items.size}." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                QrImage(qrLink)
            }
        },
        confirmButton = {
            TextButton(onClick = { ShareKit.shareText(ctx, ShareLinks.message(name, items, fullLink)) }) { Text("Share link") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    ShareLinks.qr(qrLink, 1080)?.let { ShareKit.shareBitmap(ctx, it, "tarab-playlist-qr.png", "$name · open with Tarab") }
                }) { Text("Share QR") }
                TextButton(onClick = onClose) { Text("Close") }
            }
        }
    )
}

/** Resolve shared items that came without a video id, by searching for them. Blocking. */
private fun playable(rs: List<SearchResult>): List<SearchResult> = rs.mapNotNull { r ->
    if (r.vid.isNotBlank()) r else Catalog.toPlayable(Catalog.Track(r.title, r.artist))
}

/** Something opened from a tarab:// link: a playlist, a party queue or a song request. */
@Composable
fun SharedLinkDialog(app: AsMusicApp, shared: ShareLinks.Shared, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val (owned, missing) = remember(shared) { ShareLinks.resolve(app.library, shared.items) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val title = when (shared.kind) {
        "party" -> "Party queue · ${shared.name.ifBlank { "Tarab" }}"
        "req" -> "Song request"
        else -> shared.name.ifBlank { "Shared playlist" }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "${shared.items.size} songs · ${owned.size} already in your library",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                shared.items.take(60).forEach {
                    Text("${it.artist} – ${it.title}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp), maxLines = 1)
                }
                if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            when (shared.kind) {
                "req" -> Button(enabled = !busy, onClick = {
                    owned.forEach { app.player.playNext(it) }
                    if (missing.isNotEmpty()) {
                        busy = true; note = "Finding the song…"
                        scope.launch {
                            val rs = withContext(Dispatchers.IO) { playable(missing) }
                            app.downloads.enqueueAll(rs)
                            busy = false; onClose()
                        }
                    } else onClose()
                }) { Text(if (owned.isNotEmpty()) "Play next" else "Download") }

                "party" -> Button(enabled = !busy, onClick = {
                    busy = true; note = "Joining…"
                    scope.launch {
                        val rs = withContext(Dispatchers.IO) {
                            playable(shared.items.map { SearchResult(vid = it.vid, title = it.title, artist = it.artist, source = "Party") })
                        }
                        busy = false
                        if (rs.isEmpty()) note = "Couldn't find these songs online" else {
                            app.player.setRadioMode(false); app.player.playOnline(rs, 0); onClose()
                        }
                    }
                }) { Text("Listen along") }

                else -> Button(enabled = !busy, onClick = {
                    val pl = app.library.createPlaylist(shared.name.ifBlank { "Shared playlist" })
                    owned.forEach { app.library.addToPlaylist(it, pl) }
                    if (missing.isEmpty()) onClose() else {
                        busy = true; note = "Finding ${missing.size} missing songs…"
                        scope.launch {
                            val rs = withContext(Dispatchers.IO) { playable(missing) }
                            app.downloads.enqueueAll(rs, pl.id)
                            busy = false; onClose()
                        }
                    }
                }) { Text(if (missing.isEmpty()) "Save playlist" else "Save + download ${missing.size}") }
            }
        },
        dismissButton = {
            Row {
                if (shared.kind == "list" && owned.isNotEmpty()) TextButton(onClick = { app.player.play(owned, 0); onClose() }) { Text("Play") }
                TextButton(onClick = onClose) { Text("Close") }
            }
        }
    )
}
