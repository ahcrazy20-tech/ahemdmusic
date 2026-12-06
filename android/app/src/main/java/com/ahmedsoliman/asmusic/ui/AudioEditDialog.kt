@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.AudioEdit
import com.ahmedsoliman.asmusic.core.Ringtone
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.formatTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Trim one song, cut its silence, or level its volume. The file itself is never changed. */
@Composable
fun AudioEditDialog(app: AsMusicApp, song: Song, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var total by remember { mutableStateOf(0L) }
    var range by remember { mutableStateOf(0f..1f) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(AudioEdit.get(song.id)) }

    LaunchedEffect(song.id) {
        total = withContext(Dispatchers.IO) { Ringtone.durationMs(song.path) }
        val e = edit
        if (total > 0) range = (e?.startMs ?: 0L).toFloat()..(e?.endMs?.takeIf { it > 0 } ?: total).toFloat()
    }

    fun save(e: AudioEdit.Edit?) {
        AudioEdit.set(song.id, e)
        edit = e
        app.player.refreshEdits(song)
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Edit audio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(song.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                if (total > 0) {
                    RangeSlider(value = range, onValueChange = { range = it }, valueRange = 0f..total.toFloat())
                    Text(
                        "Plays ${formatTime(range.start.toLong())} – ${formatTime(range.endInclusive.toLong())} of ${formatTime(total)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !busy, onClick = {
                        busy = true; note = "Finding silence…"
                        scope.launch {
                            val e = withContext(Dispatchers.IO) { AudioEdit.autoTrim(song) }
                            busy = false
                            if (e == null) { note = "Couldn't read this file"; return@launch }
                            edit = e
                            app.player.refreshEdits(song)
                            range = e.startMs.toFloat()..(e.endMs.takeIf { it > 0 } ?: total).toFloat()
                            note = if (e.trimmed) "Silence removed" else "No silence to remove"
                        }
                    }) { Text("Cut silence") }
                    OutlinedButton(enabled = !busy, onClick = {
                        busy = true; note = "Measuring…"
                        scope.launch {
                            val e = withContext(Dispatchers.IO) { AudioEdit.level(song) }
                            busy = false
                            if (e == null) { note = "Couldn't read this file"; return@launch }
                            edit = e
                            if (!app.prefs.replayGain.value) app.prefs.setReplayGain(true)
                            app.player.refreshEdits(song)
                            note = "Volume levelled"
                        }
                    }) { Text("Level volume") }
                }
                edit?.loudDb?.let {
                    Text(
                        "Levelled (measured %.1f dB)".format(it),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                Text(
                    "Your file isn't changed. Reset brings the original back.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(enabled = !busy && total > 0, onClick = {
                val start = range.start.toLong().let { if (it < 500) 0L else it }
                val end = range.endInclusive.toLong().let { if (total - it < 500) 0L else it }
                save((edit ?: AudioEdit.Edit()).copy(startMs = start, endMs = end))
                onClose()
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(enabled = !busy, onClick = { save(null); onClose() }) { Text("Reset") }
                TextButton(onClick = onClose) { Text("Close") }
            }
        }
    )
}

/** Keeps a library-wide levelling run going after its dialog is closed. */
object LevelStore {
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)
    val result = MutableStateFlow("")
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.ahmedsoliman.asmusic.core.CrashLog.handler("AudioEditDialog"))

    fun start(app: AsMusicApp, trim: Boolean) {
        if (job?.isActive == true) return
        result.value = ""
        progress.value = 0 to 0
        job = scope.launch {
            val me = coroutineContext[Job]
            val n = AudioEdit.normalizeAll(app.library.songs.value, trim, { me?.isActive != true }) { d, t ->
                progress.value = d to t
            }
            withContext(Dispatchers.Main) { if (!app.prefs.replayGain.value) app.prefs.setReplayGain(true) }
            progress.value = null
            result.value = if (n == 0) "Everything is already levelled" else "Levelled $n songs"
        }
    }

    fun stop() { job?.cancel(); progress.value = null }
}

/** "Level the whole library": every song plays at the same loudness. */
@Composable
fun LevelLibraryDialog(app: AsMusicApp, onClose: () -> Unit) {
    val progress by LevelStore.progress.collectAsState()
    val result by LevelStore.result.collectAsState()
    var trim by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Level volume") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Measures every song so quiet and loud tracks play at the same level. Files aren't changed.")
                Text(
                    "${AudioEdit.levelledCount()} of ${app.library.songs.value.size} songs levelled",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = trim, onCheckedChange = { trim = it }, enabled = progress == null)
                    Text("Also cut silence at the start and end")
                }
                progress?.let { (d, t) ->
                    LinearProgressIndicator(
                        progress = { if (t == 0) 0f else d.toFloat() / t },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("$d / $t · keeps going if you close this", style = MaterialTheme.typography.bodySmall)
                }
                if (result.isNotBlank()) Text(result, color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = {
            if (progress == null) Button(onClick = { LevelStore.start(app, trim) }) { Text("Start") }
            else TextButton(onClick = { LevelStore.stop() }) { Text("Stop") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}
