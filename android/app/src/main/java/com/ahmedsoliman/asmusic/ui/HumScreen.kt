package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ahmedsoliman.asmusic.AsMusicApp
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.ahmedsoliman.asmusic.core.HumBook
import com.ahmedsoliman.asmusic.core.PitchEar
import com.ahmedsoliman.asmusic.core.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HUM_MOST = 15_000L

/** Hum a tune and the song it belongs to comes up, ready to play from that very place. */
@Composable
fun HumScreen(app: AsMusicApp, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val known by HumBook.known.collectAsState()
    val learning by HumBook.learning.collectAsState()
    val songs by app.library.songs.collectAsState()
    val notes = remember { mutableStateListOf<Int>() }
    var listening by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<HumBook.Found>?>(null) }
    var note by remember { mutableStateOf("") }
    val stop = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    DisposableEffect(Unit) { HumBook.hurry = true; onDispose { stop.set(true); HumBook.hurry = false } }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { HumBook.learn() } }

    fun listen() {
        app.player.pause()
        notes.clear(); found = null; note = ""; stop.set(false); listening = true
        scope.launch {
            val hum = withContext(Dispatchers.IO) { HumBook.record(HUM_MOST, stop::get) { n -> scope.launch { if (listening) notes.add(n) } } }
            listening = false
            if (hum == null) { note = "The microphone is busy or not allowed"; return@launch }
            searching = true
            val f = withContext(Dispatchers.Default) { HumBook.find(hum) }
            searching = false; found = f
            if (f.isEmpty()) note = if (hum.count { it > 0 } * PitchEar.HOP_MS < 3500) "I didn't hear enough of the tune. Hum a little louder, for ten seconds" else "No song came close. Try the part everybody knows"
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) listen() else note = "Tarab needs the microphone to hear you" }

    StudioFrame("Hum it", onClose) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(
                    if (listening) "Hum the tune… la la la works too" else if (searching) "Looking for it…" else "Forgot the name? Hum the tune for ten seconds and I'll find the song in your library.",
                    color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
            item {
                // the tune as it is heard: seeing it move says the phone is listening
                Ltr {
                    Canvas(Modifier.fillMaxWidth().height(130.dp).background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(22.dp)).padding(12.dp)) {
                        val sung = notes.filter { it > 0 }
                        if (sung.isEmpty()) return@Canvas
                        val mid = sung.sorted()[sung.size / 2]; val step = size.width / (HUM_MOST / PitchEar.HOP_MS)
                        notes.forEachIndexed { i, c ->
                            if (c > 0) drawCircle(StudioPink, 3.dp.toPx(), Offset(i * step, size.height * (0.5f - ((c - mid) / 1800f).coerceIn(-0.5f, 0.5f))))
                        }
                    }
                }
            }
            item {
                Box(
                    Modifier.size(108.dp).bounceClick(enabled = !searching) {
                        when {
                            listening -> stop.set(true)
                            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> listen()
                            else -> ask.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }.background(if (listening) StudioGold else StudioPink, CircleShape), contentAlignment = Alignment.Center
                ) {
                    if (searching) androidx.compose.material3.CircularProgressIndicator(color = Color(0xFF1B0B2E))
                    else Icon(if (listening) AsIcons.Check else AsIcons.Mic, if (listening) "I'm done" else "Start humming", tint = Color(0xFF1B0B2E), modifier = Modifier.size(52.dp))
                }
            }
            if (note.isNotEmpty()) item { Text(note, color = StudioGold, textAlign = TextAlign.Center) }
            val f = found.orEmpty()
            if (f.isNotEmpty()) item { Text(if (f[0].sure) "Here it is!" else "It could be one of these", color = StudioPink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            items(f, key = { it.song.id }) { h ->
                StudioCard(Modifier.bounceClick {
                    app.player.play(listOf(h.song), 0); app.player.seekTo((h.atMs - 1500).coerceAtLeast(0))
                }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SongArt(h.song, size = if (h.sure) 64 else 46)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            RawText(h.song.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            RawText(h.song.artist, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            Text("Plays from ${formatTime(h.atMs)}, where you hummed", color = StudioGold, style = MaterialTheme.typography.labelSmall)
                        }
                        Icon(AsIcons.Play, "Play", tint = StudioPink, modifier = Modifier.size(30.dp))
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (learning && known < songs.size) {
                        Text("Learning the tunes of your songs: $known of ${songs.size}", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { known / songs.size.toFloat().coerceAtLeast(1f) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), color = StudioPink)
                        Text("The most played ones come first. It goes on by itself, you can already try.", color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
                    } else Text("I know the tunes of $known songs", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
