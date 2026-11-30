package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.ContextRadio
import com.ahmedsoliman.asmusic.core.Preview
import com.ahmedsoliman.asmusic.core.VoiceAssistant
import com.ahmedsoliman.asmusic.core.WeeklyPicks
import com.ahmedsoliman.asmusic.core.SearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Say or type what you want, in Arabic or English; Tarab works it out and plays it. */
@Composable
fun VoiceDialog(app: AsMusicApp, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var heard by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun go(q: String) {
        if (q.isBlank() || busy) return
        busy = true; result = ""
        scope.launch {
            val msg = withContext(Dispatchers.IO) {
                runCatching {
                    val cmd = VoiceAssistant.parse(q, app.ai)
                    heard = cmd.kind.name.lowercase() +
                        (if (cmd.mood.isNotBlank()) " · ${cmd.mood}" else "") +
                        (if (cmd.artist.isNotBlank()) " · ${cmd.artist}" else "") +
                        (if (cmd.era.isNotBlank()) " · ${cmd.era}" else "")
                    VoiceAssistant.execute(app, cmd) { block ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post(block)
                    }
                }.getOrElse { "Could not do that" }
            }
            result = msg; busy = false
        }
    }

    val mic = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val q = res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!q.isNullOrBlank()) { text = q; go(q) }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Voice assistant") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Try: «شغلي حاجة هادية» · «أغاني عمرو دياب القديمة» · \"play something upbeat\"",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it }, singleLine = true,
                        modifier = Modifier.weight(1f), placeholder = { Text("Say or type…") }
                    )
                    IconButton(onClick = {
                        runCatching {
                            mic.launch(
                                android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                    .putExtra(
                                        android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                                    )
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-EG")
                            )
                        }
                    }) { Icon(AsIcons.Mic, contentDescription = "Speak", tint = MaterialTheme.colorScheme.primary) }
                }
                if (busy) CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                if (heard.isNotBlank()) Text("Understood: $heard", style = MaterialTheme.typography.labelMedium)
                if (result.isNotBlank()) Text(result, fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = { Button(enabled = !busy && text.isNotBlank(), onClick = { go(text) }) { Text("Go") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

/** Ten fresh picks a week, with a 25 s preview before you decide to download. */
@Composable
fun WeeklyPicksDialog(app: AsMusicApp, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<SearchResult>?>(null) }
    val playing by Preview.playing.collectAsState()
    val note by Preview.note.collectAsState()

    LaunchedEffect(Unit) {
        items = withContext(Dispatchers.IO) {
            runCatching { WeeklyPicks.get(app.library, app.ai, app.follow).items }.getOrDefault(emptyList())
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Preview.stop(app.player) } }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("This week's picks") },
        text = {
            val list = items
            if (list == null) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else if (list.isEmpty()) {
                Text("Nothing yet. Play and download a few songs and the picks will appear.")
            } else {
                Column {
                    if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.labelMedium)
                    LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                        items(list, key = { it.vid.ifBlank { it.title + it.artist } }) { r ->
                            val key = r.vid.ifBlank { r.title }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                    Text(r.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(onClick = {
                                    if (playing == key) Preview.stop(app.player) else Preview.start(app.player, r)
                                }) { Text(if (playing == key) "Stop" else "Preview") }
                                IconButton(onClick = { scope.launch(Dispatchers.IO) { app.downloads.enqueue(r) } }) {
                                    Icon(AsIcons.Download, contentDescription = "Download", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                items = null
                scope.launch {
                    items = withContext(Dispatchers.IO) {
                        runCatching { WeeklyPicks.get(app.library, app.ai, app.follow, force = true).items }.getOrDefault(emptyList())
                    }
                }
            }) { Text("New picks") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

/** "Radio for now": mood picked from the time of day, weekday and car Bluetooth. */
@Composable
fun NowRadioCard(app: AsMusicApp) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = remember { ContextRadio.now(ctx) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .glass()
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Radio for now · ${pick.title}", fontWeight = FontWeight.Bold)
            Text(if (note.isNotBlank()) note else pick.hint, style = MaterialTheme.typography.bodySmall)
        }
        if (busy) CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
        else GradientButton("Play", icon = AsIcons.Play) {
            busy = true
            scope.launch {
                val songs = withContext(Dispatchers.IO) { ContextRadio.build(app.library, app.ai, pick.mood) }
                busy = false
                if (songs.isEmpty()) note = "Add some songs first" else app.player.play(songs, 0)
            }
        }
    }
}

/** The top of Discover: a greeting for the time of day, where you stopped, and a daily surprise. */
@Composable
fun HomeCards(app: AsMusicApp) {
    val songs by app.library.songs.collectAsState()
    val counts by app.library.playCounts.collectAsState()
    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    val greeting = when (hour) {
        in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..21 -> "Good evening"; else -> "Late night"
    }
    val last = remember(songs.size) {
        com.ahmedsoliman.asmusic.core.PlayHistory.all().asReversed().firstNotNullOfOrNull { e -> app.library.song(e.songId) }
    }
    // one song a day you haven't heard in a long time (or never): same all day, new tomorrow
    val surprise = remember(songs.size, counts.size) {
        if (songs.size < 5) null else {
            val day = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
            val pool = songs.filter { (counts[it.id] ?: 0) <= 1 }.ifEmpty { songs }
            pool.getOrNull(java.util.Random(day.toLong() * 31 + songs.size).nextInt(pool.size))
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(greeting, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        val ctx = LocalContext.current
        val offline = remember {
            runCatching {
                val cm = ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) != true
            }.getOrDefault(false)
        }
        if (offline) Text(
            "You're offline. Your library, saved lyrics and saved suggestions still work; downloads resume when the connection returns.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary
        )
        last?.let { s ->
            Row(
                Modifier.fillMaxWidth().glass().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Continue where you left off", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(s.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                GradientButton("Resume", icon = AsIcons.Play) { app.player.play(songs.dropWhile { it.id != s.id }.ifEmpty { listOf(s) }, 0) }
            }
        }
        surprise?.let { s ->
            Row(
                Modifier.fillMaxWidth().glass().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Today's surprise", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(s.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                GradientButton("Play", icon = AsIcons.Play) { app.player.play(listOf(s), 0) }
            }
        }
    }
}
