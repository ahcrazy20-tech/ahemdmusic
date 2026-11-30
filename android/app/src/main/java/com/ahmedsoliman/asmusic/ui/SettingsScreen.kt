package com.ahmedsoliman.asmusic.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.AiProvider
import com.ahmedsoliman.asmusic.core.BackendHealth
import com.ahmedsoliman.asmusic.core.CrashLog
import com.ahmedsoliman.asmusic.core.EqPreset
import com.ahmedsoliman.asmusic.core.Resolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope

@Composable
fun SettingsScreen(app: AsMusicApp) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val eq by app.prefs.eq.collectAsState()
    val loudness by app.prefs.loudness.collectAsState()
    val spatial by app.prefs.spatial.collectAsState()
    val accent by app.prefs.accent.collectAsState()
    val songs by app.library.songs.collectAsState()

    var showTrash by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var showDoctor by remember { mutableStateOf(false) }
    var showListen by remember { mutableStateOf(false) }
    var showDupes by remember { mutableStateOf(false) }

    val aiProvider by app.ai.provider.collectAsState()
    val apinexKey by app.ai.apinexKey.collectAsState()
    val geminiKey by app.ai.geminiKey.collectAsState()
    val apinexModel by app.ai.apinexModel.collectAsState()
    val autoFailover by app.ai.autoFailover.collectAsState()
    val catalog by app.ai.catalog.collectAsState()
    val customServer by app.prefs.customServer.collectAsState()
    val cobaltUrl by app.prefs.cobaltUrl.collectAsState()
    val cobaltKey by app.prefs.cobaltKey.collectAsState()
    val chunks by app.prefs.chunks.collectAsState()
    val quality by app.prefs.quality.collectAsState()
    val themeMode by app.prefs.themeMode.collectAsState()
    val dynamicColor by app.prefs.dynamicColor.collectAsState()
    val coverColors by app.prefs.coverColors.collectAsState()
    val sleepLeft by app.player.sleepLeft.collectAsState()
    val crossfade by app.prefs.crossfade.collectAsState()
    val gapless by app.prefs.gapless.collectAsState()
    val replayGain by app.prefs.replayGain.collectAsState()
    var backupNote by remember { mutableStateOf("") }
    val exporter = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val json = com.ahmedsoliman.asmusic.core.Backup.export(ctx, app.library, app.prefs, app.ai)
            backupNote = if (com.ahmedsoliman.asmusic.core.Backup.writeTo(ctx, uri, json))
                "Backup saved" else "Could not write that file"
        }
    }
    val importer = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            backupNote = com.ahmedsoliman.asmusic.core.Backup.import(ctx, uri, app.library, app.prefs)
            app.player.applyAudioSettings()
        }
    }
    var keyStatus by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var showModels by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            "Settings",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(16.dp)
        )

        SectionHeader("AI intelligence")
        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AiProvider.entries.forEach { pr ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { app.ai.setProvider(pr) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (aiProvider == pr) "●  " else "○  ", color = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(pr.displayName, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            pr.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            when (aiProvider) {
                AiProvider.APINEX -> {
                    OutlinedTextField(
                        value = apinexKey,
                        onValueChange = { app.ai.setApinexKey(it) },
                        singleLine = true,
                        label = { Text("APInex key (sk-apx…)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { showModels = true }) { Text("Model: ${apinexModel.take(22)}") }
                        Button(onClick = {
                            scope.launch { withContext(Dispatchers.IO) { app.ai.refreshApinexCatalog() } }
                        }) { Text("Refresh list") }
                    }
                }

                AiProvider.GEMINI -> OutlinedTextField(
                    value = geminiKey,
                    onValueChange = { app.ai.setGeminiKey(it) },
                    singleLine = true,
                    label = { Text("Google AI Studio key") },
                    modifier = Modifier.fillMaxWidth()
                )

                AiProvider.ON_DEVICE -> Text(
                    "Nothing leaves the phone. Paste a key above to switch on cloud models.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-failover", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "A dead model, a rate limit or an empty reply silently rolls to the next one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = autoFailover, onCheckedChange = { app.ai.setAutoFailover(it) })
            }

            Button(
                onClick = {
                    testing = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { app.ai.testKey() }
                        keyStatus = r
                        testing = false
                    }
                },
                enabled = !testing
            ) { Text(if (testing) "Testing…" else "Test key now") }
            keyStatus?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }

        SectionHeader("Audio & playback")
        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Equalizer preset", style = MaterialTheme.typography.bodyMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EqPreset.entries.forEach { p ->
                    FilterChip(
                        selected = eq == p,
                        onClick = {
                            app.prefs.setEq(p)
                            app.player.applyAudioSettings()
                        },
                        label = { Text(p.label) }
                    )
                }
            }

            Text("Loudness boost: +$loudness dB", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = loudness.toFloat(),
                onValueChange = {
                    app.prefs.setLoudness(it.toInt())
                    app.player.applyAudioSettings()
                },
                valueRange = 0f..10f,
                steps = 9
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Spatial widener", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Virtualizer effect — wider stereo on headphones",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = spatial,
                    onCheckedChange = {
                        app.prefs.setSpatial(it)
                        app.player.applyAudioSettings()
                    }
                )
            }
        }

        SectionHeader("Appearance")
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AsThemes.forEachIndexed { i, t ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable { app.prefs.setAccent(i) }
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                androidx.compose.ui.graphics.Brush.linearGradient(
                                    listOf(t.primary, t.secondary, t.gradTop)
                                )
                            )
                            .border(
                                width = if (accent == i) 3.dp else 0.dp,
                                color = Color.White,
                                shape = RoundedCornerShape(14.dp)
                            )
                    )
                    Text(
                        t.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (accent == i) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Mode", style = MaterialTheme.typography.bodyMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ThemeMode.entries.forEach { m ->
                    FilterChip(
                        selected = themeMode == m.name,
                        onClick = { app.prefs.setThemeMode(m.name) },
                        label = { Text(m.label) }
                    )
                }
            }
            if (Build.VERSION.SDK_INT >= 31) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Wallpaper colours (Material You)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Let One UI recolour the app from your wallpaper",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = dynamicColor, onCheckedChange = { app.prefs.setDynamicColor(it) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Colours from the cover", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "The accent follows the artwork of the song that's playing",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = coverColors, onCheckedChange = { app.prefs.setCoverColors(it) })
            }

            Text("Sleep timer", style = MaterialTheme.typography.bodyMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0 to "Off", 15 to "15 min", 30 to "30 min", 45 to "45 min", 60 to "1 hour", 120 to "2 hours")
                    .forEach { (m, label) ->
                        FilterChip(
                            selected = if (m == 0) sleepLeft == 0 else sleepLeft in (m - 1)..m,
                            onClick = { app.player.startSleepTimer(m) },
                            label = { Text(label) }
                        )
                    }
                FilterChip(
                    selected = false,
                    onClick = { app.player.sleepAtEndOfTrack() },
                    label = { Text("End of track") }
                )
            }
            if (sleepLeft > 0) Text(
                "Fading out and pausing in $sleepLeft min",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        SectionHeader("Sound engine")
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Volume levelling (ReplayGain)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Reads ReplayGain tags so a loud track never blasts after a quiet one",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = replayGain, onCheckedChange = { app.prefs.setReplayGain(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Gapless · trim silence", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Removes the silent padding converted MP3s carry between tracks",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = gapless, onCheckedChange = {
                    app.prefs.setGapless(it); app.player.applyAudioSettings()
                })
            }
            run {
                val resumeAfterCall by app.prefs.resumeAfterCall.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Resume after a call", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Samsung's dialer takes audio focus permanently, so music never came " +
                                "back by itself. This watches the call state and resumes for you.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = resumeAfterCall,
                        onCheckedChange = { app.prefs.setResumeAfterCall(it) }
                    )
                }
            }

            run {
                val releaseIdle by app.prefs.releaseSessionWhenIdle.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Step aside when idle", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "After 3 idle minutes the media session is released, so a car or " +
                                "headset play button goes to the app you are actually using",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = releaseIdle,
                        onCheckedChange = { app.prefs.setReleaseSessionWhenIdle(it) }
                    )
                }
            }

            Text("Crossfade / fade between tracks", style = MaterialTheme.typography.bodyMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0 to "Off", 2 to "2s", 4 to "4s", 6 to "6s", 10 to "10s").forEach { (v, label) ->
                    FilterChip(
                        selected = crossfade == v,
                        onClick = { app.prefs.setCrossfade(v) },
                        label = { Text(label) }
                    )
                }
            }
        }

        SectionHeader("Downloads behaviour")
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val wifiOnly by app.prefs.wifiOnly.collectAsState()
            val autoTag by app.prefs.autoTag.collectAsState()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Wi-Fi only", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Queue on mobile data, transfer when you reach Wi-Fi",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = wifiOnly, onCheckedChange = { app.prefs.setWifiOnly(it) })
            }
            run {
                val skipExisting by app.prefs.skipExisting.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Skip songs I already have", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Checks the library before downloading (and again after), so importing " +
                                "a playlist never re-downloads what you own",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = skipExisting, onCheckedChange = { app.prefs.setSkipExisting(it) })
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-tag finished downloads", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Fills in album, year and genre from iTunes when the match is certain",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = autoTag, onCheckedChange = { app.prefs.setAutoTag(it) })
            }

            var artist by remember { mutableStateOf("") }
            var followNote by remember { mutableStateOf("") }
            Text("Followed artists", style = MaterialTheme.typography.bodyMedium)
            Text(
                app.follow.artists().joinToString(", ").ifBlank { "None yet" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    placeholder = { Text("Artist name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    if (artist.isNotBlank()) {
                        app.follow.toggle(artist)
                        followNote = "Updated \"$artist\" — check for new tracks in Magic DL"
                        artist = ""
                    }
                }) { Text("Add / remove") }
            }
            if (followNote.isNotBlank()) Text(
                followNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
            var notifyNew by remember { mutableStateOf(app.follow.notify) }
            var autoDl by remember { mutableStateOf(app.follow.autoDownload) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Notify me about new songs", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Checks followed artists twice a day in the background",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = notifyNew, onCheckedChange = { notifyNew = it; app.follow.notify = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-download new songs", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "When you open the app, new songs from followed artists are downloaded",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = autoDl, onCheckedChange = { autoDl = it; app.follow.autoDownload = it })
            }
            var showFixer by remember { mutableStateOf(false) }
            TextButton(onClick = { showFixer = true }) { Text("Fix artist names for all songs…") }
            if (showFixer) TagFixerDialog(app) { showFixer = false }
        }

        SectionHeader("Backup & restore")
        MenuRowPadded("Export everything to a file") {
            exporter.launch(com.ahmedsoliman.asmusic.core.Backup.suggestedName())
        }
        MenuRowPadded("Restore from a backup file") { importer.launch(arrayOf("application/json", "*/*")) }
        Text(
            if (backupNote.isNotBlank()) backupNote
            else "Saves tags you fixed, playlists, favourites, play counts and settings. " +
                "Audio files are not included — re-download them instead.",
            style = MaterialTheme.typography.bodySmall,
            color = if (backupNote.isNotBlank()) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        SectionHeader("Library tools")
        MenuRowPadded("Rescan music folder (${songs.size} songs)") { app.library.rescan() }
        MenuRowPadded("Clean up song names with AI") { showDoctor = true }
        MenuRowPadded("Duplicate finder & cleaner") { showDupes = true }
        MenuRowPadded("Recently deleted (${app.library.trashed().size})") { showTrash = true }

        SectionHeader("Download speed")
        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Parallel streams per track", style = MaterialTheme.typography.bodyMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0 to "Auto", 2 to "2", 4 to "4", 6 to "6", 8 to "8").forEach { (v, label) ->
                    FilterChip(
                        selected = chunks == v,
                        onClick = { app.prefs.setChunks(v) },
                        label = { Text(label) }
                    )
                }
            }
            Text(
                "Auto picks 6 streams on unmetered Wi-Fi (what your S26 gets at home), 4 on other " +
                    "Wi-Fi and 3 on mobile data. Servers that refuse byte ranges fall back to one stream.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text("Audio quality", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(4 to "Standard 128k (fastest)", 0 to "Best available").forEach { (v, label) ->
                    FilterChip(
                        selected = quality == v,
                        onClick = { app.prefs.setQuality(v) },
                        label = { Text(label) }
                    )
                }
            }

            Text("Measured backends", style = MaterialTheme.typography.bodyMedium)
            Text(
                BackendHealth.summary(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionHeader("Your own server (unlimited)")
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "A private cobalt instance has no rate limit and no shared-IP block, so it is " +
                    "always tried first. Deploy one in about five minutes — see " +
                    "SELF-HOSTED-SERVER.md in the project folder.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            var url by remember(cobaltUrl) { mutableStateOf(cobaltUrl) }
            var key by remember(cobaltKey) { mutableStateOf(cobaltKey) }
            OutlinedTextField(
                value = url,
                onValueChange = { url = it; app.prefs.setCobalt(it, key); Resolver.cobaltUrl = it.trim() },
                label = { Text("cobalt API URL") },
                placeholder = { Text("https://my-cobalt.up.railway.app") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = key,
                onValueChange = { key = it; app.prefs.setCobalt(url, it); Resolver.cobaltKey = it.trim() },
                label = { Text("API key (only if you enabled auth)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (cobaltUrl.isNotBlank()) Text(
                "Active — your instance is tried before every public backend.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        SectionHeader("Download engines")
        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Search races YouTube's own API + Piped + Invidious + mp3juice in parallel.\n" +
                    "Downloads race cnvmp3 and the Cloudflare worker first (cnvmp3 returns a tagged " +
                    "160 kbps MP3), then fall back to Piped, Invidious and your own server. " +
                    "Mirror lists still refresh daily from backend-registry.json in your repo.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = customServer,
                onValueChange = {
                    app.prefs.setCustomServer(it)
                    Resolver.customServer = it.trim()
                },
                singleLine = true,
                label = { Text("Your own yt-dlp server (optional)") },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "GET {base}/extract?v={id} -> {\"url\":\"…\",\"ext\":\"m4a\"} — same contract as CustomExtractor.swift.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionHeader("Recognise music")
        MenuRowPadded("What song is this? (other apps or the mic)") { showListen = true }

        SectionHeader("Listening")
        run {
            var taste by remember { mutableStateOf("") }
            var tasteBusy by remember { mutableStateOf(false) }
            val stats = remember(taste) { com.ahmedsoliman.asmusic.core.PlayHistory.stats() }
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (stats.totalPlays == 0) {
                    Text(
                        "No plays recorded yet. Statistics start building as you listen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text("${stats.totalPlays} plays · ${stats.uniqueSongs} songs · ~${stats.minutesEstimate} min")
                    Text(
                        "${stats.thisWeek} this week" +
                            (if (stats.streakDays > 1) " · ${stats.streakDays}-day streak" else "") +
                            " · peak hour ${stats.peakHour}:00",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (stats.topArtists.isNotEmpty()) Text(
                        "Top artists: " + stats.topArtists.joinToString { "${it.first} (${it.second})" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (stats.topSongs.isNotEmpty()) Text(
                        "Most played: " + stats.topSongs.first().first,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    enabled = !tasteBusy,
                    onClick = {
                        tasteBusy = true
                        scope.launch {
                            val t = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.ahmedsoliman.asmusic.core.AiBrain.tasteSummary(app.ai)
                            }
                            taste = t; tasteBusy = false
                        }
                    }
                ) { Text(if (tasteBusy) "Reading your taste…" else "What does my taste say?") }
                if (taste.isNotBlank()) Text(
                    taste,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        SectionHeader("Android Auto")
        run {
            var report by remember {
                mutableStateOf(com.ahmedsoliman.asmusic.core.AutoCheck.run(ctx))
            }
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    com.ahmedsoliman.asmusic.core.AutoCheck.explain(report),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (report.appSideOk) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.error
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { com.ahmedsoliman.asmusic.core.AutoCheck.openAutoSettings(ctx) }) {
                        Text("Open Android Auto settings")
                    }
                    TextButton(onClick = { report = com.ahmedsoliman.asmusic.core.AutoCheck.run(ctx) }) {
                        Text("Re-check")
                    }
                }
            }
        }

        SectionHeader("Diagnostics")
        MenuRowPadded("Keep running in the background (battery settings)") {
            runCatching {
                ctx.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure {
                runCatching {
                    ctx.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(android.net.Uri.parse("package:" + ctx.packageName))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
        Text(
            "One UI puts unused apps to sleep, which stops downloads and can close the app. " +
                "Set Tarab to \"Unrestricted\" here.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        MenuRowPadded(
            if (CrashLog.hasCrash()) "⚠ Crash log (a crash was recorded)" else "App log / crash report"
        ) { showLog = true }

        SectionHeader("About")
        run {
            val versionLabel = remember {
                runCatching {
                    val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                    val code = if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
                    "Version ${pi.versionName} (build $code)"
                }.getOrDefault("")
            }
            androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "Tarab · طرب",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Black,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text("Find it, play it, keep it.", style = MaterialTheme.typography.bodyMedium)
                    androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                    Text(
                        "Created by A.SOLIMAN",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    )
                    if (versionLabel.isNotBlank()) Text(
                        versionLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "© ${java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)} A.SOLIMAN · All rights reserved",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Column(Modifier.height(32.dp)) {}
    }

    if (showModels) {
        AlertDialog(
            onDismissRequest = { showModels = false },
            title = { Text("APInex model") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    catalog.forEach { m ->
                        MenuRow("${if (m.isFree) "FREE  " else ""}${m.label}  ·  ${m.id}") {
                            app.ai.setApinexModel(m.id)
                            showModels = false
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showModels = false }) { Text("Close") } }
        )
    }

    if (showTrash) {
        val files = app.library.trashed()
        AlertDialog(
            onDismissRequest = { showTrash = false },
            title = { Text("Recently deleted") },
            text = {
                Column {
                    if (files.isEmpty()) Text("Nothing here.")
                    files.take(12).forEach { f ->
                        MenuRow("Restore  ·  ${f.nameWithoutExtension}") {
                            app.library.restoreTrashed(f)
                            showTrash = false
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    app.library.emptyTrash()
                    showTrash = false
                }) { Text("Empty trash") }
            },
            dismissButton = { TextButton(onClick = { showTrash = false }) { Text("Close") } }
        )
    }

    if (showDoctor) {
        var proposals by remember {
            mutableStateOf(com.ahmedsoliman.asmusic.core.TitleDoctor.scan(app.library))
        }
        var busy by remember { mutableStateOf(false) }
        var note by remember { mutableStateOf("") }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        AlertDialog(
            onDismissRequest = { showDoctor = false },
            title = { Text("Clean up names") },
            text = {
                Column(modifier = Modifier.heightIn(max = 420.dp)) {
                    Text(
                        if (proposals.isEmpty()) "Nothing to clean — your names already look good."
                        else "${proposals.size} names can be tidied. Review, then apply.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (note.isNotBlank()) Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    androidx.compose.foundation.lazy.LazyColumn {
                        items(proposals.size) { i ->
                            val p = proposals[i]
                            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                Text(
                                    "${p.oldArtist} — ${p.oldTitle}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "→ ${p.newArtist} — ${p.newTitle}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row {
                    TextButton(
                        enabled = !busy && proposals.isNotEmpty(),
                        onClick = {
                            busy = true; note = "Asking the AI for a second opinion…"
                            scope.launch {
                                val refined = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.ahmedsoliman.asmusic.core.TitleDoctor.aiPass(
                                        proposals, app.library, app.ai
                                    )
                                }
                                proposals = refined
                                busy = false
                                note = "AI reviewed ${refined.size} names"
                            }
                        }
                    ) { Text("Refine with AI") }
                    TextButton(
                        enabled = !busy && proposals.isNotEmpty(),
                        onClick = {
                            val n = com.ahmedsoliman.asmusic.core.TitleDoctor.apply(app.library, proposals)
                            note = "Renamed $n songs"
                            proposals = emptyList()
                        }
                    ) { Text("Apply all") }
                }
            },
            dismissButton = { TextButton(onClick = { showDoctor = false }) { Text("Close") } }
        )
    }

    if (showListen) {
        val ctxLocal = ctx
        var result by remember { mutableStateOf<com.ahmedsoliman.asmusic.core.Recognizer.Match?>(null) }
        var stage by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val micPermission = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { }
        val token by app.prefs.auddToken.collectAsState()

        AlertDialog(
            onDismissRequest = { showListen = false },
            title = { Text("What song is this?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Playing in another app on this phone? That is detected instantly and for " +
                            "free. Playing in the room, a car or on TV? That needs the microphone " +
                            "and a free AudD token.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!com.ahmedsoliman.asmusic.core.Recognizer.hasNotificationAccess(ctxLocal)) {
                        TextButton(onClick = {
                            com.ahmedsoliman.asmusic.core.Recognizer.openNotificationAccess(ctxLocal)
                        }) { Text("Allow reading what other apps play") }
                    }
                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true; stage = "Checking this phone…"; result = null
                            scope.launch {
                                val onPhone = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.ahmedsoliman.asmusic.core.Recognizer.nowPlayingOnPhone(ctxLocal)
                                }
                                if (onPhone != null) { result = onPhone; busy = false; stage = ""; return@launch }
                                if (token.isBlank()) {
                                    stage = "Nothing playing here. Add an AudD token below to use the mic."
                                    busy = false; return@launch
                                }
                                if (!com.ahmedsoliman.asmusic.core.Recognizer.canUseMic(ctxLocal)) {
                                    micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                                    stage = "Grant the microphone, then tap again."
                                    busy = false; return@launch
                                }
                                val heard = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.ahmedsoliman.asmusic.core.Recognizer.listen(ctxLocal, token) { stage = it }
                                }
                                result = heard
                                stage = if (heard == null) "Could not identify that" else ""
                                busy = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (busy) stage.ifBlank { "Working…" } else "Identify now") }

                    if (stage.isNotBlank() && !busy) Text(
                        stage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    result?.let { m ->
                        Text("${m.artist} — ${m.title}", fontWeight = FontWeight.Bold)
                        Text(
                            "found via ${m.source}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                scope.launch {
                                    val hits = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        com.ahmedsoliman.asmusic.core.SearchEngine
                                            .search("${m.artist} ${m.title}", budgetSec = 10)
                                    }
                                    if (hits.isNotEmpty()) app.player.playOnline(hits, 0)
                                }
                                showListen = false
                            }) { Text("Play it") }
                            androidx.compose.material3.OutlinedButton(onClick = {
                                scope.launch {
                                    val hits = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        com.ahmedsoliman.asmusic.core.SearchEngine
                                            .search("${m.artist} ${m.title}", budgetSec = 10)
                                    }
                                    hits.firstOrNull()?.let { app.downloads.enqueue(it) }
                                }
                                showListen = false
                            }) { Text("Download") }
                        }
                    }
                    var tok by remember(token) { mutableStateOf(token) }
                    OutlinedTextField(
                        value = tok,
                        onValueChange = { tok = it; app.prefs.setAuddToken(it) },
                        label = { Text("AudD token (free at audd.io)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showListen = false }) { Text("Close") } }
        )
    }

    if (showLog) {
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        val logText = remember { CrashLog.read() }
        AlertDialog(
            onDismissRequest = { showLog = false },
            title = { Text("App log") },
            text = {
                Column(modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    Text(logText, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(logText))
                    showLog = false
                }) { Text("Copy") }
            },
            dismissButton = {
                TextButton(onClick = { CrashLog.clear(); showLog = false }) { Text("Clear") }
            }
        )
    }

    if (showDupes) {
        // Grouping runs every title through TitleDoctor's regexes; on a big library that
        // is too slow for the main thread, so it happens on IO and the dialog shows
        // "Looking…" meanwhile.
        var groups by remember { mutableStateOf<List<List<com.ahmedsoliman.asmusic.core.Song>>>(emptyList()) }
        var loadingGroups by remember { mutableStateOf(true) }
        var cleaning by remember { mutableStateOf(false) }
        var note by remember { mutableStateOf("") }
        val dupeScope = androidx.compose.runtime.rememberCoroutineScope()
        fun regroup() {
            dupeScope.launch {
                loadingGroups = true
                groups = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { com.ahmedsoliman.asmusic.core.Dedupe.groups(app.library) }.getOrDefault(emptyList())
                }
                loadingGroups = false
            }
        }
        androidx.compose.runtime.LaunchedEffect(Unit) { regroup() }
        var deepGroups by remember {
            mutableStateOf<List<List<com.ahmedsoliman.asmusic.core.Song>>?>(null)
        }
        var scanning by remember { mutableStateOf(false) }
        var progress by remember { mutableStateOf(0f) }
        val scanScope = androidx.compose.runtime.rememberCoroutineScope()
        // Computed from the groups already found, not by grouping the library again.
        val wasted = remember(groups) {
            groups.sumOf { g -> g.sumOf { it.sizeBytes } - com.ahmedsoliman.asmusic.core.Dedupe.best(g).sizeBytes }
        }
        AlertDialog(
            onDismissRequest = { showDupes = false },
            title = { Text("Duplicate finder") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    if (loadingGroups) {
                        Text("Looking for copies…")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                    } else if (groups.isEmpty()) {
                        Text("No duplicates found by name. Try the deep scan below — it compares the audio itself.")
                    } else {
                        Text(
                            "${groups.size} songs have copies, wasting " +
                                com.ahmedsoliman.asmusic.core.Dedupe.humanSize(wasted) +
                                ". The biggest file of each is kept; the rest go to Recently Deleted.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (note.isNotBlank()) Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    // Same audio, different name: compares the sound itself.
                    Button(
                        enabled = !scanning,
                        onClick = {
                            scanning = true; progress = 0f; note = "Listening to your library…"
                            scanScope.launch {
                                val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.ahmedsoliman.asmusic.core.AudioFingerprint.duplicateGroups(app.library) { done, total ->
                                        progress = if (total > 0) done.toFloat() / total else 0f
                                    }
                                }
                                deepGroups = found
                                scanning = false
                                note = if (found.isEmpty()) "No repeated audio found"
                                else "${found.size} songs are the same audio under different names"
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (scanning) "Scanning ${(progress * 100).toInt()}%" else "Deep scan (compare the audio)") }
                    if (scanning) LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )

                    deepGroups?.let { dg ->
                        if (dg.isNotEmpty()) {
                            Text(
                                "Same recording, different names:",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                            dg.take(12).forEach { g ->
                                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                    g.forEach { s2 ->
                                        val keep = com.ahmedsoliman.asmusic.core.Dedupe.best(g)
                                        Text(
                                            (if (s2.id == keep.id) "✓ " else "✕ ") +
                                                "${s2.artist} — ${s2.title} · " +
                                                com.ahmedsoliman.asmusic.core.Dedupe.humanSize(s2.sizeBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (s2.id == keep.id) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    MenuRow("   Delete the extra copies") {
                                        val keep = com.ahmedsoliman.asmusic.core.Dedupe.best(g)
                                        g.filter { it.id != keep.id }.forEach { app.library.deleteSong(it) }
                                        deepGroups = deepGroups?.filterNot { it === g }
                                        note = "Kept \"${keep.title}\""
                                    }
                                }
                            }
                            TextButton(onClick = {
                                var n = 0
                                dg.forEach { g ->
                                    val keep = com.ahmedsoliman.asmusic.core.Dedupe.best(g)
                                    g.filter { it.id != keep.id }.forEach { app.library.deleteSong(it); n++ }
                                }
                                deepGroups = emptyList()
                                note = "Removed $n repeated recordings"
                            }) { Text("Delete all repeated audio") }
                        }
                    }

                    // A plain loop, not a LazyColumn: a lazy list inside this
                    // verticalScroll Column is measured with infinite height and
                    // throws, which is what crashed the Duplicate finder on open.
                    groups.forEach { g ->
                            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                Text(
                                    "${g.first().title} · ${g.size} copies",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    com.ahmedsoliman.asmusic.core.Dedupe.describe(g),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                MenuRow("   Clean this one") {
                                    val keep = com.ahmedsoliman.asmusic.core.Dedupe.best(g)
                                    val extra = g.filter { it.id != keep.id }
                                    groups = groups.filterNot { it === g }
                                    note = "Cleaned \"${keep.title}\""
                                    dupeScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                        extra.forEach { runCatching { app.library.deleteSong(it) } }
                                    }
                                }
                            }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = groups.isNotEmpty() && !cleaning && !loadingGroups,
                    onClick = {
                        // Deletes the copies of the groups shown (not a fresh regroup)
                        // off the main thread, then looks again.
                        val snapshot = groups
                        cleaning = true
                        dupeScope.launch {
                            val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                var removed = 0
                                snapshot.forEach { g ->
                                    val keep = com.ahmedsoliman.asmusic.core.Dedupe.best(g)
                                    g.filter { it.id != keep.id }.forEach {
                                        if (runCatching { app.library.deleteSong(it) }.isSuccess) removed++
                                    }
                                }
                                removed
                            }
                            cleaning = false
                            note = "Removed $n duplicate files"
                            regroup()
                        }
                    }
                ) { Text(if (cleaning) "Cleaning…" else "Clean all") }
            },
            dismissButton = { TextButton(onClick = { showDupes = false }) { Text("Close") } }
        )
    }
}

@Composable
private fun MenuRowPadded(label: String, onClick: () -> Unit) {
    Text(
        label,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodyLarge
    )
}
