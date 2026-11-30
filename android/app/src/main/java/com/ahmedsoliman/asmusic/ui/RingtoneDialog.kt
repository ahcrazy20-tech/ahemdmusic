@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.core.Ringtone
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pick a part of the song, preview it, save it as a ringtone / alarm / notification. */
@Composable
fun RingtoneDialog(song: Song, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var total by remember { mutableStateOf(0L) }
    var range by remember { mutableStateOf(0f..30_000f) }
    var kind by remember { mutableStateOf(Ringtone.Kind.RINGTONE) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf(false) }
    val mp = remember { android.media.MediaPlayer() }
    DisposableEffect(Unit) { onDispose { runCatching { mp.release() } } }

    LaunchedEffect(song.id) {
        total = withContext(Dispatchers.IO) { Ringtone.durationMs(song.path) }
        if (total > 0) {
            // start at the first third, where the chorus often is
            val s = (total / 3).coerceAtMost((total - 30_000).coerceAtLeast(0))
            range = s.toFloat()..minOf(total, s + 30_000).toFloat()
        }
    }
    LaunchedEffect(previewing) {
        if (!previewing) { runCatching { if (mp.isPlaying) mp.pause() }; return@LaunchedEffect }
        runCatching {
            mp.reset(); mp.setDataSource(song.path); mp.prepare()
            mp.seekTo(range.start.toInt()); mp.start()
        }.onFailure { previewing = false; return@LaunchedEffect }
        while (previewing && runCatching { mp.currentPosition < range.endInclusive }.getOrDefault(false)) delay(200)
        previewing = false
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Make a ringtone") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(song.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                if (total > 0) {
                    RangeSlider(
                        value = range,
                        onValueChange = { r -> range = if (r.endInclusive - r.start > 60_000) r.start..(r.start + 60_000) else r },
                        valueRange = 0f..total.toFloat()
                    )
                    Text(
                        "${formatTime(range.start.toLong())} – ${formatTime(range.endInclusive.toLong())} · ${((range.endInclusive - range.start) / 1000).toInt()} s",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Ringtone.Kind.entries.forEach { k ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) }, shape = CircleShape)
                    }
                }
                TextButton(onClick = { previewing = !previewing }) { Text(if (previewing) "Stop preview" else "Preview") }
                if (android.os.Build.VERSION.SDK_INT < 29) Text("Needs Android 10 or newer.", color = MaterialTheme.colorScheme.error)
                if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(enabled = !busy && total > 0 && android.os.Build.VERSION.SDK_INT >= 29, onClick = {
                previewing = false
                busy = true; note = "Cutting…"
                scope.launch {
                    val (uri, msg) = withContext(Dispatchers.IO) {
                        val (f, why) = Ringtone.cut(ctx, song, range.start.toLong(), range.endInclusive.toLong())
                        if (f == null) null to why
                        else (runCatching { Ringtone.save(ctx, f, song.title, kind) }.getOrNull()) to "Couldn't save it"
                    }
                    busy = false
                    if (uri == null) { note = msg; return@launch }
                    if (Ringtone.canSetDefault(ctx)) {
                        note = if (Ringtone.setDefault(ctx, uri, kind)) "Set as your ${kind.label.lowercase()}" else "Saved to ${kind.label}s"
                    } else {
                        note = "Saved. Allow Tarab to change settings, then tap Save again."
                        runCatching {
                            ctx.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS)
                                    .setData(android.net.Uri.parse("package:" + ctx.packageName))
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}
