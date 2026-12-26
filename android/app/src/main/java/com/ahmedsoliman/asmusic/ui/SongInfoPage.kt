@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Credits
import com.ahmedsoliman.asmusic.core.Dedupe
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.SongFacts
import com.ahmedsoliman.asmusic.core.Tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Any screen sets [open] to a song to show what is known about it. */
object SongInfoStore { val open = MutableStateFlow<Song?>(null) }

/** About a song: who wrote, composed and arranged it, its album and date, what it talks about, and its singer. */
@Composable
fun SongInfoPage(app: AsMusicApp, s: Song, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val local = !s.id.startsWith("stream:")
    var facts by remember(s.id) { mutableStateOf<SongFacts.Facts?>(null) }
    var looking by remember(s.id) { mutableStateOf(true) }
    var bio by remember(s.id) { mutableStateOf<SongFacts.Bio?>(null) }
    var meaning by remember(s.id) { mutableStateOf("") }
    var thinking by remember(s.id) { mutableStateOf(false) }
    var quality by remember(s.id) { mutableStateOf("") }
    var person by remember(s.id) { mutableStateOf<Credits.Person?>(null) }
    var theirs by remember(s.id) { mutableStateOf<List<Song>>(emptyList()) }
    val version by SongFacts.version.collectAsState()
    val songs by app.library.songs.collectAsState()

    LaunchedEffect(s.id) {
        launch(Dispatchers.IO) { if (!s.artist.startsWith("Unknown")) bio = runCatching { SongFacts.bio(s.artist) }.getOrNull() }
        if (local) launch(Dispatchers.IO) { quality = runCatching { Dedupe.quality(s) }.getOrDefault("") }
        val f = withContext(Dispatchers.IO) { runCatching { SongFacts.of(s, app.library.song(s.id)?.let { com.ahmedsoliman.asmusic.core.TripMix.durationMs(it, read = true) } ?: 0L) }.getOrNull() }
        facts = f
        meaning = f?.meaning.orEmpty()
        looking = false
    }
    LaunchedEffect(person, version, songs) {
        val p = person
        theirs = if (p == null) emptyList() else withContext(Dispatchers.IO) { SongFacts.by(p.arabic.ifEmpty { p.latin }, songs) + SongFacts.by(p.latin.ifEmpty { p.arabic }, songs) }.distinctBy { it.id }
    }

    FullDialog(onDismissRequest = onClose) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                CoverBackdrop(s, Modifier.fillMaxWidth().height(420.dp), dim = 0.35f)
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(Modifier.fillMaxWidth()) {
                        IconButton(onClick = onClose) { Icon(AsIcons.Down, "Close", tint = Color.White, modifier = Modifier.size(30.dp)) }
                    }
                    SongArt(s, size = 170, rounded = 24)
                    RawText(s.title, style = MaterialTheme.typography.headlineSmall, color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    RawText(
                        s.artist, style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.clip(CircleShape).clickable(enabled = !s.artist.startsWith("Unknown")) { onClose(); ArtistPageStore.open.value = s.artist }.padding(horizontal = 12.dp, vertical = 4.dp)
                    )

                    val f = facts
                    if (looking) Panel {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Looking up who made this song…", modifier = Modifier.padding(start = 12.dp))
                        }
                    } else if (f == null) Panel { Text("I found nothing about this song", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    else {
                        if (f.sheet.people.isNotEmpty()) Panel {
                            Text("Who made it", style = MaterialTheme.typography.titleMedium)
                            f.sheet.people.forEach { (role, people) ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(role.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        people.forEach { p ->
                                            RawText(
                                                p.show(Tr.arabic), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = if (person == p) 0.30f else 0.14f))
                                                    .clickable { person = if (person == p) null else p }.padding(horizontal = 12.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            person?.let { p ->
                                val name = p.show(Tr.arabic)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("$name: ${theirs.size} songs in your library", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    if (theirs.isNotEmpty()) TextButton(onClick = { app.player.play(theirs, 0) }) { Text("Play") }
                                }
                                theirs.filter { it.id != s.id }.take(5).forEach { t ->
                                    RawText("♪ ${t.title} · ${t.artist}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        val lines = listOf("Album" to f.sheet.album, "Released" to f.sheet.date, "Label" to f.sheet.label, "Genre" to f.genre).filter { it.second.isNotEmpty() }
                        if (lines.isNotEmpty()) Panel { lines.forEach { (k, v) -> Fact(k, v) } }
                    }

                    Panel {
                        Text("What is it about?", style = MaterialTheme.typography.titleMedium)
                        when {
                            meaning.isNotEmpty() -> RawText(meaning, style = MaterialTheme.typography.bodyMedium)
                            !app.ai.isConfigured() -> Text("Add a free AI key in Settings > AI and I'll explain it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            thinking -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else -> TextButton(onClick = {
                                thinking = true
                                scope.launch {
                                    meaning = withContext(Dispatchers.IO) { runCatching { SongFacts.meaning(app, s) }.getOrNull() }
                                        ?: com.ahmedsoliman.asmusic.core.tr("I couldn't read the words of this song, so I can't explain it")
                                    thinking = false
                                }
                            }) { Text("Explain the words") }
                        }
                    }

                    if (local) Panel {
                        Text("On your phone", style = MaterialTheme.typography.titleMedium)
                        if (quality.isNotEmpty()) Fact("Quality", quality)
                        com.ahmedsoliman.asmusic.core.SongSense.of(s.id)?.let { snd ->
                            Fact("How it feels", com.ahmedsoliman.asmusic.core.tr(when { snd.energy < 0.35f -> "Calm"; snd.energy < 0.6f -> "In between"; else -> "Lively" }))
                            if (snd.bpm > 0) Fact("Speed", com.ahmedsoliman.asmusic.core.tr("${snd.bpm} beats a minute"))
                        }
                        Fact("Times played", "${app.library.playCounts.value[s.id] ?: 0}")
                        if (s.addedAt > 0) Fact("Added", remember(s.id) { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(s.addedAt)) })
                    }

                    bio?.let { BioCard(it) }

                    val job by SongFacts.job.collectAsState()
                    Panel {
                        val j = job
                        if (j == null) {
                            Text("Know my whole library", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Looks up who wrote and composed each of your songs. Then you can ask: play the songs composed by Amr Mostafa",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = { SongFacts.learnAll(songs) }) { Text("Start") }
                        } else {
                            Text("Reading about your songs: ${j.first} of ${j.second}", style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(progress = { if (j.second > 0) j.first.toFloat() / j.second else 0f }, modifier = Modifier.fillMaxWidth())
                            TextButton(onClick = { SongFacts.stopAll() }) { Text("Stop") }
                        }
                    }
                }
            }
        }
    }
}

/** A few sentences about a singer, folded until tapped, with where they come from. */
@Composable
fun BioCard(b: SongFacts.Bio, modifier: Modifier = Modifier) {
    var open by remember(b.url) { mutableStateOf(false) }
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    Column(modifier.fillMaxWidth().glass().clickable { open = !open }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        RawText(b.title, style = MaterialTheme.typography.titleMedium)
        RawText(b.text, style = MaterialTheme.typography.bodyMedium, maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
        Text(
            "From Wikipedia", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable { runCatching { links.openUri(b.url) } }.padding(vertical = 4.dp)
        )
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().glass().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Fact(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
        RawText(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}
