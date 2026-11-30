@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.ShareKit
import com.ahmedsoliman.asmusic.core.Wrapped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Tarab Wrapped: pick a period, see the story card, share it. */
@Composable
fun WrappedDialog(app: AsMusicApp, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var period by remember { mutableStateOf(Wrapped.Period.MONTH) }
    var card by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var summary by remember { mutableStateOf<Wrapped.Summary?>(null) }
    LaunchedEffect(period) {
        card = null
        val s = withContext(Dispatchers.Default) { Wrapped.build(app.library, period) }
        summary = s
        card = withContext(Dispatchers.Default) { runCatching { Wrapped.card(s) }.getOrNull() }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
            Column(
                modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(AsIcons.Close, contentDescription = "Close") }
                    Text("Tarab Wrapped", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Wrapped.Period.entries.forEach { p ->
                        FilterChip(selected = period == p, onClick = { period = p }, label = { Text(p.label) }, shape = CircleShape)
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val bmp = card
                    if (bmp == null) CircularProgressIndicator()
                    else Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Wrapped card",
                        modifier = Modifier.aspectRatio(9f / 16f).clip(RoundedCornerShape(20.dp))
                    )
                }
                if (summary?.plays == 0) Text(
                    "No plays in this period yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    enabled = card != null,
                    onClick = { card?.let { ShareKit.shareBitmap(ctx, it, "tarab-wrapped.png", "My Tarab Wrapped") } },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Share") }
            }
        }
    }
}
