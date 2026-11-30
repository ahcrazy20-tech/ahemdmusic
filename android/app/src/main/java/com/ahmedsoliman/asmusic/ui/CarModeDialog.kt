package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.CarBluetooth

/** Driving screen: huge buttons, big text, screen stays on, voice search. */
@Composable
fun CarModeDialog(app: AsMusicApp, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val current by app.player.current.collectAsState()
    val playing by app.player.isPlaying.collectAsState()
    val view = LocalView.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val voice = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val q = res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!q.isNullOrBlank()) {
            ctx.startActivity(
                android.content.Intent(android.content.Intent.ACTION_SEARCH)
                    .setPackage(ctx.packageName)
                    .putExtra(android.app.SearchManager.QUERY, q)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
    }
    var picking by remember { mutableStateOf(false) }
    var tripPicking by remember { mutableStateOf(false) }
    var tripEnds by remember { mutableStateOf("") }
    if (tripPicking) {
        AlertDialog(
            onDismissRequest = { tripPicking = false },
            title = { Text("How long is the drive?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tarab fills the trip with your road songs so the music ends when you arrive.")
                    var km by remember { mutableStateOf("") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.OutlinedTextField(
                            value = km, onValueChange = { km = it.filter { c -> c.isDigit() }.take(4) }, singleLine = true,
                            label = { Text("or distance in km") }, modifier = Modifier.weight(1f),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                        )
                        androidx.compose.material3.Button(enabled = km.isNotBlank(), onClick = {
                            val m = ((km.toIntOrNull() ?: 0) * 60 / 70).coerceAtLeast(5)   // about 70 km/h on average
                            val q = com.ahmedsoliman.asmusic.core.TripMix.build(app.library, m)
                            if (q.isNotEmpty()) {
                                app.player.play(q, 0)
                                val end = System.currentTimeMillis() + com.ahmedsoliman.asmusic.core.TripMix.totalMs(q)
                                tripEnds = "$km km ≈ $m min · ${q.size} songs · ends around " +
                                    android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(end))
                            } else tripEnds = "Add some songs to your library first"
                            tripPicking = false
                        }) { Text("Go") }
                    }
                    com.ahmedsoliman.asmusic.core.TripMix.LENGTHS.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { m ->
                                androidx.compose.material3.Button(onClick = {
                                    val q = com.ahmedsoliman.asmusic.core.TripMix.build(app.library, m)
                                    if (q.isNotEmpty()) {
                                        app.player.play(q, 0)
                                        val end = System.currentTimeMillis() + com.ahmedsoliman.asmusic.core.TripMix.totalMs(q)
                                        tripEnds = "${q.size} songs · ends around " +
                                            android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(end))
                                    } else tripEnds = "Add some songs to your library first"
                                    tripPicking = false
                                }) { Text("$m min", fontSize = 18.sp) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { tripPicking = false }) { Text("Cancel") } }
        )
    }
    var device by remember { mutableStateOf(CarBluetooth.device(ctx)) }
    val btPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { ok -> if (ok) picking = true }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color.Black, contentColor = androidx.compose.ui.graphics.Color.White) {
          Box(Modifier.fillMaxSize()) {
            CoverBackdrop(current, Modifier.fillMaxSize(), dim = 0.72f)
            Column(
                modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Car mode", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("Exit", fontSize = 20.sp) }
                }
                current?.let { SongArt(song = it, size = 220, rounded = 28) }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        current?.title ?: "Nothing playing",
                        fontSize = 30.sp, fontWeight = FontWeight.Black, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
                    )
                    Text(current?.artist.orEmpty(), fontSize = 20.sp, maxLines = 1, color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.7f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BigButton(AsIcons.Prev, "Previous", 96) { app.player.previous() }
                    BigButton(if (playing) AsIcons.Pause else AsIcons.Play, "Play", 132, primary = true) {
                        if (current == null) app.library.songs.value.takeIf { it.isNotEmpty() }?.let { app.player.play(it.shuffled(), 0) }
                        else app.player.toggle()
                    }
                    BigButton(AsIcons.Next, "Next", 96) { app.player.next() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    BigButton(AsIcons.Mic, "Voice search", 80) {
                        runCatching {
                            voice.launch(
                                android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Song or artist")
                            )
                        }
                    }
                    BigButton(AsIcons.Shuffle, "Shuffle all", 80) {
                        app.library.songs.value.takeIf { it.isNotEmpty() }?.let { app.player.play(it.shuffled(), 0) }
                    }
                    BigButton(AsIcons.Car, "Trip timer", 80) { tripPicking = true }
                }
                if (tripEnds.isNotBlank()) Text(tripEnds, fontSize = 16.sp, color = androidx.compose.ui.graphics.Color(0xFF9BE7A0))
                Text(
                    device?.let { "Auto-play when ${it.second} connects · change" } ?: "Auto-play when the car's Bluetooth connects · set up",
                    fontSize = 15.sp,
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.clickable {
                        if (CarBluetooth.hasPermission(ctx)) picking = true
                        else if (android.os.Build.VERSION.SDK_INT >= 31) btPermission.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
                    }.padding(8.dp)
                )
            }
          }
        }
    }

    if (picking) {
        val devices = remember { CarBluetooth.paired(ctx) }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Your car's Bluetooth") },
            text = {
                Column {
                    if (devices.isEmpty()) Text("No paired devices. Pair the car in Android settings first.")
                    devices.forEach { (addr, name) ->
                        MenuRow(name + if (device?.first == addr) "  ✓" else "") {
                            CarBluetooth.setDevice(ctx, addr, name); device = addr to name; picking = false
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
            dismissButton = {
                if (device != null) TextButton(onClick = {
                    CarBluetooth.setDevice(ctx, null, null); device = null; picking = false
                }) { Text("Turn off") }
            }
        )
    }
}

@Composable
private fun BigButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    size: Int,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (primary) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.12f),
        contentColor = if (primary) MaterialTheme.colorScheme.onPrimary else androidx.compose.ui.graphics.Color.White,
        modifier = Modifier.size(size.dp).clip(CircleShape).clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, modifier = Modifier.size((size * 0.48f).dp))
        }
    }
}
