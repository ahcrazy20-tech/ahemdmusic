package com.ahmedsoliman.asmusic.ui

import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ahmedsoliman.asmusic.ClipActivity
import com.ahmedsoliman.asmusic.core.formatTime
import kotlinx.coroutines.delay

/** The clip and the few buttons it needs. They leave after a moment and come back with a tap. */
@Composable
fun ClipScreen(a: ClipActivity) {
    val s by a.state.collectAsState()
    var shown by remember { mutableStateOf(true) }
    var touched by remember { mutableStateOf(0) }
    LaunchedEffect(touched, s.playing, shown) { if (shown && s.playing) { delay(3500); shown = false } }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { shown = !shown; touched++ },
        contentAlignment = Alignment.Center
    ) {
        AndroidView({ c -> TextureView(c).also { a.player.setVideoTextureView(it) } }, Modifier.aspectRatio(s.ratio.coerceIn(0.4f, 3f)))
        // in the small window Android draws its own buttons
        if (s.small) return@Box
        if (s.busy) CircularProgressIndicator(color = Color.White)
        if (s.message.isNotEmpty()) Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(s.message, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
            StudioChip("Try again", true) { a.again() }
        }
        AnimatedVisibility(shown || !s.playing, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth().align(Alignment.TopCenter), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { a.leave() }) { Icon(AsIcons.Down, "Back to the song", tint = Color.White, modifier = Modifier.size(30.dp)) }
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        RawText(s.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        RawText(s.artist, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    if (a.canFloat() && s.message.isEmpty()) IconButton(onClick = { a.float() }) { Icon(AsIcons.Window, "Small window", tint = Color.White) }
                    IconButton(onClick = { a.turn() }) { Icon(AsIcons.Expand, "Turn the picture", tint = Color.White) }
                }
                if (s.message.isEmpty() && !s.busy) IconButton(onClick = { a.toggle(); touched++ }, modifier = Modifier.size(84.dp).align(Alignment.Center)) {
                    Icon(if (s.playing) AsIcons.Pause else AsIcons.Play, if (s.playing) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(60.dp))
                }
                Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (s.others) StudioChip("Another clip", false, AsIcons.Repeat) { a.another(); touched++ }
                    if (s.totalMs > 0) Ltr {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            var drag by remember { mutableStateOf<Float?>(null) }
                            RawText(formatTime(drag?.toLong() ?: s.atMs), color = Color.White, style = MaterialTheme.typography.labelMedium)
                            Slider(
                                drag ?: s.atMs.toFloat().coerceIn(0f, s.totalMs.toFloat()), { drag = it; touched++ }, valueRange = 0f..s.totalMs.toFloat(),
                                onValueChangeFinished = { drag?.let { a.seek(it.toLong()) }; drag = null }, modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.3f))
                            )
                            RawText(formatTime(s.totalMs), color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}
