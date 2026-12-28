package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Bench
import com.ahmedsoliman.asmusic.core.Lyrics
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.SongMap
import com.ahmedsoliman.asmusic.core.SongParts
import com.ahmedsoliman.asmusic.core.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The parts of the song, null while nobody has listened to it. */
@Composable
internal fun rememberParts(s: Song): List<SongMap.Part>? {
    val version by SongParts.version.collectAsState()
    val got by produceState<Pair<String, List<SongMap.Part>?>?>(null, s.id, version) { value = s.id to withContext(Dispatchers.IO) { SongParts.of(s.id) } }
    return got?.takeIf { it.first == s.id }?.second
}

/** Every verse, every stretch of music, the applause: tap one to go there. */
@Composable
internal fun PartsSheet(app: AsMusicApp, s: Song, onDismiss: () -> Unit) = TarabSheet(onDismiss) {
    val parts = rememberParts(s)
    val position by app.player.position.collectAsState()
    val duration by app.player.duration.collectAsState()
    val jobs by Bench.jobs.collectAsState()
    val problem by Bench.problem.collectAsState()
    val skip by app.prefs.skipIntro.collectAsState()
    val lines by produceState<List<Lyrics.Line>>(emptyList(), s.id) { value = withContext(Dispatchers.IO) { runCatching { Lyrics.fetch(s, duration) }.getOrNull() }.orEmpty() }
    // opening the sheet is asking for the parts
    LaunchedEffect(s.id) { withContext(Dispatchers.IO) { SongParts.find(s) } }
    SheetTitle("Parts of the song")
    val job = jobs.firstOrNull { it.kind == Bench.Kind.PARTS && it.key == s.id }
    when {
        job != null -> Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text(job.text, style = MaterialTheme.typography.bodyMedium)
            if (job.progress < 0) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            else LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        parts == null -> problem?.takeIf { it.key == s.id }?.let { Text(it.text, modifier = Modifier.padding(20.dp)) }
        parts.isEmpty() -> Text("This song goes on without a break, so there are no parts to choose from", modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        else -> {
            val now = SongMap.at(parts, (position / 1000).toInt())
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                itemsIndexed(parts) { i, p ->
                    val c = if (i == now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    Row(
                        Modifier.fillMaxWidth().bounceClick { app.player.seekTo(p.from * 1000L); if (!app.player.isPlaying.value) app.player.toggle() }.padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RawText(formatTime(p.from * 1000L).takeIf { p.from > 0 } ?: "0:00", color = c, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(SongParts.name(p), color = c, fontWeight = if (i == now) FontWeight.Black else FontWeight.Medium)
                            val w = SongParts.words(p, lines)
                            if (w.isNotEmpty()) RawText(w, color = c.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text("${p.seconds} sec", color = c.copy(alpha = 0.6f), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Always skip the introduction")
            Text("For songs whose parts are known", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(skip, { app.prefs.setSkipIntro(it) })
    }
}
