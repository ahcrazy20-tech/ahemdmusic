package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.delay

/**
 * Cast button: grey when nothing is connected, the "connected" icon in [activeTint]
 * while casting. Hidden on phones without Google Play services.
 */
@Composable
fun CastButton(app: AsMusicApp, tint: Color, activeTint: Color, modifier: Modifier = Modifier) {
    val link = app.player.cast ?: return
    val ready by link.ready.collectAsState()
    if (!ready) return
    val status by link.status.collectAsState()
    var open by remember { androidx.compose.runtime.mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = modifier) {
        Icon(
            if (status != null) AsIcons.CastOn else AsIcons.Cast,
            "Cast to TV or speaker",
            tint = if (status != null) activeTint else tint,
            modifier = Modifier.size(24.dp)
        )
    }
    if (open) CastSheet(app) { open = false }
}

/** Device picker while idle; "Playing on …" with volume and stop while casting. */
@Composable
fun CastSheet(app: AsMusicApp, onDismiss: () -> Unit) {
    val link = app.player.cast ?: return
    val status by link.status.collectAsState()
    val routes by link.routes.collectAsState()
    val message by link.message.collectAsState()
    val song by app.player.current.collectAsState()

    DisposableEffect(Unit) {
        link.startScan()
        onDispose { link.stopScan() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    status?.connecting == true -> "Connecting to ${status?.device}…"
                    status != null -> "Playing on ${status?.device}"
                    else -> "Play on a TV or speaker"
                }
            )
        },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val st = status
                if (st != null && !st.connecting) {
                    song?.let {
                        Text(it.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(it.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    var vol by remember { mutableFloatStateOf(link.volume()) }
                    LaunchedEffect(Unit) {
                        // follow changes made with the TV remote or the volume keys
                        while (true) { delay(1000); vol = link.volume() }
                    }
                    Text("Volume on ${st.device}", style = MaterialTheme.typography.labelMedium)
                    Slider(value = vol, onValueChange = { vol = it; link.setVolume(it) })
                    Text(
                        "Volume keys (inside Tarab), the notification and the lock screen control it now. " +
                            "Keep Tarab on this Wi-Fi: the music comes from this phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    if (st?.connecting == true) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (routes.isEmpty()) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            "Looking for Chromecast, Google TV and Cast speakers on your Wi-Fi…",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "The phone and the TV or speaker must be on the same Wi-Fi network.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    routes.forEach { r ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = st == null) { link.connect(r.id) }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (r.speaker) AsIcons.Speaker else AsIcons.Tv, null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(r.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                if (r.detail.isNotBlank()) {
                                    Text(r.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                message?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (status != null) {
                Button(onClick = { link.disconnect(); onDismiss() }) { Text("Stop casting") }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (status != null && status?.connecting == false) TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
