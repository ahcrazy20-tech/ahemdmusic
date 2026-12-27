package com.ahmedsoliman.asmusic.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Artwork
import com.ahmedsoliman.asmusic.core.CrashLog
import com.ahmedsoliman.asmusic.core.Lyrics
import com.ahmedsoliman.asmusic.core.MixDeck
import com.ahmedsoliman.asmusic.core.ShareKit
import com.ahmedsoliman.asmusic.core.StoryVideo
import com.ahmedsoliman.asmusic.core.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Pick a part of a song and get it as a video for WhatsApp status. */
@Composable
fun StoryScreen(app: AsMusicApp, page: StudioPage.Video, onClose: () -> Unit) {
    val song = page.song
    val sound = page.sung?.file?.path ?: song.path
    val scope = rememberCoroutineScope()
    val deck = remember(sound) { app.player.pause(); MixDeck(app, sound).also { it.mix.music = 1f } }
    DisposableEffect(deck) { onDispose { deck.close() } }
    val duration by deck.duration.collectAsState()
    val playing by deck.playing.collectAsState()
    val broken by deck.failed.collectAsState()
    var length by remember { mutableLongStateOf(30_000L) }
    var start by remember { mutableLongStateOf(-1L) }
    var look by remember { mutableStateOf(StoryVideo.Look.COVER) }
    var lines by remember { mutableStateOf<List<Lyrics.Line>?>(null) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var progress by remember { mutableFloatStateOf(-1f) }
    var done by remember { mutableStateOf<File?>(null) }
    var note by remember { mutableStateOf("") }
    val stop = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    DisposableEffect(stop) { onDispose { stop.set(true) } }

    LaunchedEffect(duration) {
        if (duration <= 0 || lines != null) return@LaunchedEffect
        // a recording may begin in the middle of its song: its words move with it
        val shift = page.sung?.fromMs ?: 0L
        val l = withContext(Dispatchers.IO) { runCatching { Lyrics.fetch(song, if (page.sung == null) duration else 0L) }.getOrNull() }.orEmpty()
            .map { if (it.atMs >= 0) it.copy(atMs = it.atMs - shift) else it }.filter { it.atMs >= 0 }
        // where they were in the song, else a line of the words about a third in
        val want = if (page.atMs >= 0) page.atMs else (duration * 0.3).toLong()
        val line = l.minByOrNull { kotlin.math.abs(it.atMs - want) }?.atMs
        start = (if (page.atMs == 0L) 0L else if (line != null && kotlin.math.abs(line - want) < 12_000) (line - 300).coerceAtLeast(0) else want).coerceIn(0, (duration - 5_000).coerceAtLeast(0))
        lines = l
    }
    val clip = minOf(length, (duration - start).coerceAtLeast(1000))
    suspend fun scene() = withContext(Dispatchers.Default) {
        StoryVideo.Scene(song.title, song.artist, Artwork.load(song.id), look, lines.orEmpty(), start, clip, FloatArray(2000) { 0.25f + 0.6f * kotlin.math.abs(kotlin.math.sin(it * 0.7f) * kotlin.math.sin(it * 0.23f)) })
    }
    LaunchedEffect(start, look, lines, length) {
        if (start < 0 || lines == null) return@LaunchedEffect
        done = null
        kotlinx.coroutines.delay(120)
        val s = scene()
        picture = withContext(Dispatchers.Default) {
            // the moment a line is on the screen says more than the first instant
            val at = s.lines.firstOrNull { it.atMs >= start }?.let { it.atMs - start + 400 }?.takeIf { it < clip } ?: 0L
            Bitmap.createBitmap(StoryVideo.W, StoryVideo.H, Bitmap.Config.ARGB_8888).also { StoryVideo.draw(Canvas(it), s, at) }
        }
    }
    // listening stops where the clip will
    LaunchedEffect(playing, start, clip) { if (playing) deck.position.collect { if (it > start + clip) deck.pause() } }

    StudioFrame("Status video", onClose) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                picture?.let { Image(it.asImageBitmap(), "Preview", Modifier.clip(RoundedCornerShape(24.dp))) } ?: CircularProgressIndicator(color = StudioPink)
            }
            if (broken) Text("This song can't be played here", color = StudioGold)
            if (progress >= 0) {
                Text("Making the video…", color = Color.White)
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = StudioPink)
                StudioChip("Cancel", false) { stop.set(true) }
                Box(Modifier.height(12.dp))
                return@Column
            }
            Ltr {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RawText(formatTime(start.coerceAtLeast(0)), color = Color.White)
                    Slider(
                        start.coerceAtLeast(0).toFloat(), { start = it.toLong() }, valueRange = 0f..(duration - 5_000).coerceAtLeast(1).toFloat(), modifier = Modifier.weight(1f),
                        onValueChangeFinished = { if (playing) deck.seek(start) },
                        colors = SliderDefaults.colors(thumbColor = StudioPink, activeTrackColor = StudioPink, inactiveTrackColor = Color.White.copy(alpha = 0.2f))
                    )
                    RawText(formatTime(start.coerceAtLeast(0) + clip), color = Color.White)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 60).forEach { s -> StudioChip("$s sec", length == s * 1000L) { length = s * 1000L } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioChip("Cover", look == StoryVideo.Look.COVER) { look = StoryVideo.Look.COVER }
                if (!lines.isNullOrEmpty()) StudioChip("Words", look == StoryVideo.Look.WORDS) { look = StoryVideo.Look.WORDS }
                StudioChip(if (playing) "Stop" else "Listen", false, if (playing) AsIcons.Pause else AsIcons.Play) { if (playing) deck.pause() else { deck.seek(start.coerceAtLeast(0)); deck.play() } }
            }
            if (lines?.isEmpty() == true) Text("No timed words for this song, so the video shows the cover", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            if (note.isNotEmpty()) Text(note, color = StudioGold, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val f = done
                if (f == null) GradientButton("Make the video", icon = AsIcons.Sparkles) {
                    if (start < 0 || lines == null) return@GradientButton
                    deck.pause(); stop.set(false); progress = 0f; note = ""
                    scope.launch {
                        val s = scene()
                        val made = withContext(Dispatchers.Default) {
                            runCatching { StoryVideo.make(app, s, sound, start, stop::get) { progress = it } }
                                .onFailure { CrashLog.note("status video: ${it.javaClass.simpleName} ${it.message}") }
                        }
                        progress = -1f
                        done = made.getOrNull()
                        if (made.isFailure) note = "Couldn't make the video"
                    }
                } else {
                    GradientButton("Share the video", icon = AsIcons.Arrow) { ShareKit.shareFile(app, f, "video/mp4") }
                    StudioChip("Save to gallery", false, AsIcons.Download) {
                        scope.launch { note = if (withContext(Dispatchers.IO) { StoryVideo.toGallery(app, f, com.ahmedsoliman.asmusic.core.TitleCleaner.safeFileName(song.title)) }) "Saved in your gallery" else "Couldn't save it" }
                    }
                }
            }
        }
    }
}
