package com.ahmedsoliman.asmusic.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Karaoke
import com.ahmedsoliman.asmusic.core.Lyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Sing-along screen: the voice is removed and the lyrics scroll big and in time. */
@Composable
fun KaraokeDialog(app: AsMusicApp, onClose: () -> Unit) {
    val song by app.player.current.collectAsState()
    val position by app.player.position.collectAsState()
    val duration by app.player.duration.collectAsState()
    val playing by app.player.isPlaying.collectAsState()
    val vocalsOff by Karaoke.on.collectAsState()
    var lines by remember(song?.id) { mutableStateOf<List<Lyrics.Line>?>(null) }

    LaunchedEffect(Unit) { Karaoke.set(true) }
    LaunchedEffect(song?.id, duration) {
        val s = song ?: return@LaunchedEffect
        if (lines == null) lines = withContext(Dispatchers.IO) { runCatching { Lyrics.fetch(s, duration) }.getOrNull() } ?: emptyList()
    }

    rememberWordTimes(song, lines) { lines = it }
    val speed by app.player.speed.collectAsState()
    val smooth = rememberSmooth(app.player.position.collectAsState(), playing, speed)

    FullDialog(onDismissRequest = { Karaoke.set(false); onClose() }) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF1B0B2E), Color(0xFF3A0F4F), Color(0xFF0B0B14))))
        ) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { Karaoke.set(false); onClose() }) {
                        Icon(AsIcons.Down, contentDescription = "Close", tint = Color.White)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Karaoke", color = Color(0xFFFF7AD9), fontWeight = FontWeight.Black)
                        RawText(song?.title ?: com.ahmedsoliman.asmusic.core.tr("Nothing playing"), color = Color.White, maxLines = 1)
                    }
                    Text("No vocals", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.size(6.dp))
                    Switch(checked = vocalsOff, onCheckedChange = { Karaoke.set(it) })
                }
                // the quick remover above works on anything; the studio does it properly
                song?.takeIf { !it.id.startsWith("stream:") }?.let { s ->
                    Spacer(Modifier.height(8.dp))
                    GradientButton("Remove the voice fully and record yourself", Modifier.fillMaxWidth(), AsIcons.Mic) {
                        Karaoke.set(false); onClose(); StudioStore.open.value = StudioPage.Sing(s)
                    }
                }
                Spacer(Modifier.height(12.dp))

                val l = lines
                val idx = remember(position, l) { l?.indexOfLast { it.atMs in 0..position } ?: -1 }
                val state = rememberLazyListState()
                LaunchedEffect(idx) { if (idx >= 0) state.animateScrollToItem(maxOf(0, idx - 1)) }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        l == null -> LinearProgressIndicator()
                        l.isEmpty() -> Text("No synced lyrics for this song.\nYou can still sing along without the voice.", color = Color.White, textAlign = TextAlign.Center)
                        else -> LazyColumn(state = state, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            itemsIndexed(l) { i, line ->
                                val active = i == idx
                                val color by animateColorAsState(
                                    when {
                                        active -> Color(0xFFFFE066)
                                        i < idx -> Color.White.copy(alpha = 0.35f)
                                        else -> Color.White.copy(alpha = 0.8f)
                                    }, label = "kc"
                                )
                                val size by animateFloatAsState(if (active) 30f else 22f, label = "ks")
                                if (active && line.text.isNotBlank()) LitText(
                                    line, l.getOrNull(i + 1)?.atMs, smooth, color, Color.White.copy(alpha = 0.85f),
                                    MaterialTheme.typography.titleLarge.copy(fontSize = size.sp, lineHeight = (size * 1.25f).sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center),
                                    Modifier.fillMaxWidth().clickable { app.player.seekTo(line.atMs) }
                                ) else RawText(
                                    line.text.ifBlank { "♪" },
                                    color = color,
                                    fontSize = size.sp,
                                    lineHeight = (size * 1.25f).sp,
                                    fontWeight = if (active) FontWeight.Black else FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().clickable(enabled = line.atMs >= 0) { app.player.seekTo(line.atMs) }
                                )
                            }
                        }
                    }
                }

                song?.let { WordTimesLine(it, l, Color(0xFFFFE066), Modifier.align(Alignment.CenterHorizontally)) }
                if (duration > 0) LinearProgressIndicator(
                    progress = { (position.toFloat() / duration).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    color = Color(0xFFFF7AD9)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { app.player.previous() }) { Icon(AsIcons.Prev, null, tint = Color.White, modifier = Modifier.size(36.dp)) }
                    IconButton(onClick = { app.player.toggle() }, modifier = Modifier.size(72.dp)) {
                        Icon(if (playing) AsIcons.Pause else AsIcons.Play, null, tint = Color.White, modifier = Modifier.size(56.dp))
                    }
                    IconButton(onClick = { app.player.next() }) { Icon(AsIcons.Next, null, tint = Color.White, modifier = Modifier.size(36.dp)) }
                }
                Text(
                    "Works best on studio recordings where the singer is in the centre.",
                    color = Color.White.copy(alpha = 0.5f),
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
