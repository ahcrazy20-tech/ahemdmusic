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
import androidx.compose.foundation.layout.width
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
import com.ahmedsoliman.asmusic.core.AiModels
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
    val autoFolder = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            com.ahmedsoliman.asmusic.core.Backup.setFolder(ctx, uri)
            backupNote = "Folder set. Backing up…"
            kotlin.concurrent.thread(isDaemon = true) {
                backupNote = com.ahmedsoliman.asmusic.core.Backup.autoBackup(ctx, app.library, app.prefs, app.ai, force = true)
            }
        }
    }
    val songBackup by com.ahmedsoliman.asmusic.core.SongBackup.state.collectAsState()
    var songFolder by remember { mutableStateOf(com.ahmedsoliman.asmusic.core.SongBackup.folderLabel(ctx)) }
    var songAuto by remember { mutableStateOf(com.ahmedsoliman.asmusic.core.SongBackup.auto(ctx)) }
    val songFolderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            com.ahmedsoliman.asmusic.core.SongBackup.setFolder(ctx, uri)
            songFolder = com.ahmedsoliman.asmusic.core.SongBackup.folderLabel(ctx)
            com.ahmedsoliman.asmusic.core.SongBackup.backupAsync(ctx, app.library, app.prefs, app.ai)
        }
    }
    val songRestorePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            com.ahmedsoliman.asmusic.core.SongBackup.restoreAsync(ctx, uri, app.library, app.prefs) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    app.player.applyAudioSettings()
                    songFolder = com.ahmedsoliman.asmusic.core.SongBackup.folderLabel(ctx)
                }
            }
        }
    }
    var showGroq by remember { mutableStateOf(false) }
    var showGemini by remember { mutableStateOf(false) }
    var keyStatus by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var showModels by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    // the rarely used half of a page stays folded, unless a search led here
    var more by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var settingsQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val settingsScroll = rememberScrollState()
    val askedPage by com.ahmedsoliman.asmusic.core.AppNav.settings.collectAsState()
    androidx.compose.runtime.LaunchedEffect(askedPage) {
        askedPage?.let { settingsQuery = ""; page = it.ifEmpty { null }; more = false; com.ahmedsoliman.asmusic.core.AppNav.settings.value = null }
    }
    androidx.compose.runtime.LaunchedEffect(page) { settingsScroll.scrollTo(0) }
    var showCar by remember { mutableStateOf(false) }
    var showFixAll by remember { mutableStateOf(false) }
    var showWrapped by remember { mutableStateOf(false) }
    if (showCar) CarModeDialog(app) { showCar = false }
    if (showFixAll) TagFixerDialog(app) { showFixAll = false }
    if (showWrapped) WrappedDialog(app) { showWrapped = false }
    var showLevel by remember { mutableStateOf(false) }
    var showVerify by remember { mutableStateOf(false) }
    var showDismissed by remember { mutableStateOf(false) }
    if (showDismissed) DismissedDialog { showDismissed = false }
    if (showVerify) VerifyDialog(app) { showVerify = false }
    var showStats by remember { mutableStateOf(false) }
    var showSync by remember { mutableStateOf(false) }
    if (showLevel) LevelLibraryDialog(app) { showLevel = false }
    if (showStats) LiveStatsDialog(app) { showStats = false }
    if (showSync) SyncDialog(app) { showSync = false }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(settingsScroll)
    ) {
        androidx.activity.compose.BackHandler(enabled = page != null) { page = null }
        if (page == null) {
            BrandTitle(
                "Settings",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
            )
            androidx.activity.compose.BackHandler(enabled = settingsQuery.isNotBlank()) { settingsQuery = "" }
            SettingsSearch(settingsQuery, { settingsQuery = it }) { more = true; page = it }
            if (settingsQuery.isBlank()) {
            QuickSettings(app) { more = false; page = it }
            SettingsHome(
                songCount = songs.size,
                aiLabel = aiProvider.displayName,
                themeLabel = com.ahmedsoliman.asmusic.ui.ThemeMode.from(themeMode).label,
                onOpen = { more = false; page = it }
            )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.IconButton(onClick = { page = null }) {
                    Icon(AsIcons.Back, contentDescription = "Back")
                }
                Text(
                    settingsPageTitles[page] ?: "Settings",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (page == "ai") {
        // today's models, without having to press anything
        androidx.compose.runtime.LaunchedEffect(aiProvider) {
            withContext(Dispatchers.IO) {
                if (aiProvider == AiProvider.GEMINI) app.ai.refreshGeminiModels()
                if (aiProvider == AiProvider.APINEX) app.ai.refreshApinexCatalog()
                if (aiProvider == AiProvider.GROQ) app.ai.refreshGroqModels()
            }
        }
        SectionHeader("AI intelligence")
        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AiProvider.entries.forEach { pr ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { app.ai.setProvider(pr); keyStatus = null }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.material3.RadioButton(selected = aiProvider == pr, onClick = { app.ai.setProvider(pr); keyStatus = null })
                    SettingText(pr.displayName, pr.subtitle, Modifier.weight(1f))
                }
            }

            when (aiProvider) {
                AiProvider.APINEX -> {
                    OutlinedTextField(
                        value = apinexKey,
                        onValueChange = { app.ai.setApinexKey(it); keyStatus = null },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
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

                AiProvider.GEMINI -> {
                    OutlinedTextField(
                        value = geminiKey,
                        onValueChange = { app.ai.setGeminiKey(it); keyStatus = null },
                        singleLine = true,
                        // hidden, so a screenshot of this page doesn't give the key away
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        label = { Text("Google AI Studio key") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    val picked by app.ai.geminiModel.collectAsState()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { showGemini = true }) {
                            Text(if (picked == AiModels.AUTO) "Model: automatic, the newest free one" else "Model: ${AiModels.label(picked)}")
                        }
                    }
                    val uri = androidx.compose.ui.platform.LocalUriHandler.current
                    TextButton(onClick = { runCatching { uri.openUri(com.ahmedsoliman.asmusic.core.Intel.GEMINI_KEY_URL) } }) { Text("Get a free key") }
                }

                AiProvider.GROQ -> {
                    val groqKey by app.ai.groqKey.collectAsState()
                    val picked by app.ai.groqModel.collectAsState()
                    OutlinedTextField(
                        value = groqKey,
                        onValueChange = { app.ai.setGroqKey(it); keyStatus = null },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        label = { Text("Groq key (gsk_…)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(onClick = { showGroq = true }) {
                        Text(if (picked == AiModels.AUTO) "Model: automatic, the strongest free one" else "Model: ${AiModels.label(picked)}")
                    }
                    val uri = androidx.compose.ui.platform.LocalUriHandler.current
                    TextButton(onClick = { runCatching { uri.openUri(com.ahmedsoliman.asmusic.core.AiCore.GROQ_KEY_URL) } }) { Text("Get a free key") }
                }

                AiProvider.ON_DEVICE -> Text(
                    "Runs on the phone. Add a key for cloud models.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingText("Auto-failover", "Switches model when one fails.", Modifier.weight(1f))
                Switch(checked = autoFailover, onCheckedChange = { app.ai.setAutoFailover(it) })
            }
            val cloudEars by app.prefs.cloudEars.collectAsState()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingText(
                    "Hear me with Google's speech model",
                    "Understands Egyptian Arabic and the names in your library better. Needs a Gemini key. What you say, with names from your library, goes to Google (or Groq), and Google may use it to improve its services. Off = the phone's own speech service.",
                    Modifier.weight(1f)
                )
                Switch(checked = cloudEars, onCheckedChange = { app.prefs.setCloudEars(it) })
            }
            val used by app.ai.used.collectAsState()
            SettingText("AI requests today", if (used.isEmpty()) "None yet" else "${used.values.sum()} in all. The free allowance starts over every day", Modifier.fillMaxWidth())
            used.entries.sortedByDescending { it.value }.take(6).forEach { (m, n) ->
                RawText("${AiModels.label(m)}: $n", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            androidx.compose.runtime.LaunchedEffect(Unit) { com.ahmedsoliman.asmusic.core.AskTarab.load(app) }
            val notes by com.ahmedsoliman.asmusic.core.AskMemory.notes.collectAsState()
            SettingText(
                "What Tarab remembers about you",
                if (notes.isEmpty()) "Nothing yet. Tell it, for example: remember that when I say the Plateau I mean Amr Diab" else "It is sent to your AI service with your requests. Tap one to forget it",
                Modifier.fillMaxWidth()
            )
            notes.forEach { n ->
                TextButton(onClick = { com.ahmedsoliman.asmusic.core.AskMemory.forget(n) }) { RawText("✕  $n") }
            }

            Button(
                onClick = {
                    testing = true
                    keyStatus = null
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
        }

        if (page == "look") {
        SectionHeader("Language / اللغة")
        val lang by app.prefs.lang.collectAsState()
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = lang != "en", onClick = { app.prefs.setLang("ar") }, label = { RawText("العربية") })
            FilterChip(selected = lang == "en", onClick = { app.prefs.setLang("en") }, label = { RawText("English") })
        }
        val style = TarabStyle.current
            val arabicUi = com.ahmedsoliman.asmusic.core.Tr.arabic
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(if (arabicUi) "تصميم طرب الجديد" else "Tarab Premium UI", fontWeight = FontWeight.Bold)
                    Text(if (arabicUi) "ألوان الغلاف وبطاقة التشغيل الذكية. عطّله للرجوع للتصميم السابق." else "Artwork colours and smart playback card. Turn off for classic layout.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = style.value, onCheckedChange = { enabled ->
                    ctx.getSharedPreferences("tarab_ui", 0).edit().putBoolean("premium", enabled).apply()
                    style.value = enabled
                })
            }
            SectionHeader("Themes")
        ThemePresets(app)
        SectionHeader("Size & density")
        SizeSettings(app)
        SectionHeader("Accent colour")
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AsThemes.forEachIndexed { i, t ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(72.dp).clickable { app.prefs.setAccent(i) }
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
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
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
                    SettingText("Wallpaper colours (Material You)", "Colours from your wallpaper", Modifier.weight(1f))
                    Switch(checked = dynamicColor, onCheckedChange = { app.prefs.setDynamicColor(it) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText("Colours from the cover", "Accent follows the playing cover", Modifier.weight(1f))
                Switch(checked = coverColors, onCheckedChange = { app.prefs.setCoverColors(it) })
            }
        }
        }

        if (page == "sound") {
        SectionHeader("Audio & playback")
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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

            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText("Volume levelling (ReplayGain)", "Even out loud and quiet songs", Modifier.weight(1f))
                Switch(checked = replayGain, onCheckedChange = { app.prefs.setReplayGain(it); app.player.refreshTrackSound() })
            }
            val skipIntro by app.prefs.skipIntro.collectAsState()
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText("Always skip the introduction", "Starts where the singer comes in, for songs whose parts are known", Modifier.weight(1f))
                Switch(checked = skipIntro, onCheckedChange = { app.prefs.setSkipIntro(it) })
            }
            val smartMix by app.prefs.smartMix.collectAsState()
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText("Smart mix", "Matches the overlap to each song's ending", Modifier.weight(1f))
                Switch(checked = smartMix, onCheckedChange = { app.prefs.setSmartMix(it) })
            }
            if (!smartMix) Text("Crossfade: songs overlap", style = MaterialTheme.typography.bodyMedium)
            if (!smartMix)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0 to "Off", 2 to "2 s", 4 to "4 s", 6 to "6 s", 10 to "10 s").forEach { (v, label) ->
                    FilterChip(
                        selected = crossfade == v,
                        onClick = { app.prefs.setCrossfade(v) },
                        label = { Text(label) }
                    )
                }
            }
        }
        MoreOptions(more) { more = !more }
        if (more) {
        SectionHeader("For each output")
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val btEq by app.prefs.btEq.collectAsState()
            Text("Bluetooth headphones preset (applied automatically while connected)", style = MaterialTheme.typography.bodyMedium)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = btEq.isBlank(), onClick = { app.prefs.setBtEq(""); app.refreshOutputEq() }, label = { Text("Off") })
                listOf(EqPreset.BT_BUDS, EqPreset.BT_OVER_EAR, EqPreset.BASS, EqPreset.VOCAL, EqPreset.LOUDNESS).forEach { p ->
                    FilterChip(selected = btEq == p.name, onClick = { app.prefs.setBtEq(p.name); app.refreshOutputEq() }, label = { Text(p.label) })
                }
            }

            val carEq by app.prefs.carEq.collectAsState()
            Text("Car preset (your car's Bluetooth, set in Car mode)", style = MaterialTheme.typography.bodyMedium)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = carEq.isBlank(), onClick = { app.prefs.setCarEq(""); app.refreshOutputEq() }, label = { Text("Same as Bluetooth") })
                listOf(EqPreset.BASS, EqPreset.LOUDNESS, EqPreset.ARABIC, EqPreset.VOCAL, EqPreset.HIPHOP, EqPreset.FLAT).forEach { p ->
                    FilterChip(selected = carEq == p.name, onClick = { app.prefs.setCarEq(p.name); app.refreshOutputEq() }, label = { Text(p.label) })
                }
            }

            val wiredEq by app.prefs.wiredEq.collectAsState()
            Text("Wired / USB-C headphones preset", style = MaterialTheme.typography.bodyMedium)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = wiredEq.isBlank(), onClick = { app.prefs.setWiredEq(""); app.refreshOutputEq() }, label = { Text("Off") })
                listOf(EqPreset.BASS, EqPreset.VOCAL, EqPreset.ARABIC, EqPreset.TREBLE, EqPreset.LOUDNESS, EqPreset.FLAT).forEach { p ->
                    FilterChip(selected = wiredEq == p.name, onClick = { app.prefs.setWiredEq(p.name); app.refreshOutputEq() }, label = { Text(p.label) })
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
                SettingText("Surround sound", "On headphones: the singer in front of you, the band around you", Modifier.weight(1f))
                Switch(
                    checked = spatial,
                    onCheckedChange = {
                        app.prefs.setSpatial(it)
                        app.player.applyAudioSettings()
                    }
                )
            }
        }
        val audioAr = com.ahmedsoliman.asmusic.core.Tr.arabic
        SectionHeader("Audio Pro")
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val adaptive by app.prefs.adaptiveEq.collectAsState()
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText(if (audioAr) "معادل صوت متكيّف" else "Adaptive EQ",
                    if (audioAr) "يخفف الترددات الحادة أو الجهير للأغاني المحللة فقط، مع الاحتفاظ بإعدادك الأصلي." else "Gently attenuate highs or bass on analysed songs while preserving your preset.", Modifier.weight(1f))
                Switch(checked = adaptive, onCheckedChange = {
                    app.prefs.setAdaptiveEq(it); app.player.refreshTrackSound()
                })
            }
            if (spatial) {
                val depth by app.prefs.spatialDepth.collectAsState()
                Text(if (audioAr) "عمق الصوت المحيطي" else "Headphone surround depth")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(25, 50, 75, 100).forEach { amount ->
                        FilterChip(selected = depth == amount, onClick = {
                            app.prefs.setSpatialDepth(amount); app.player.applyAudioSettings()
                        }, label = { Text("$amount%") })
                    }
                }
            }
            val device by app.personalOutput.collectAsState()
            device?.let { (address, name) ->
                var selectedDeviceEq by remember(address) { mutableStateOf(app.prefs.devicePreset(address)) }
                Text(if (audioAr) "إعداد خاص بسماعة $name" else "Preset for $name")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = selectedDeviceEq.isEmpty(), onClick = {
                        app.prefs.saveDevicePreset(address, ""); selectedDeviceEq = ""; app.refreshOutputEq()
                    }, label = { Text(if (audioAr) "الإعداد العام" else "Default") })
                    EqPreset.entries.forEach { preset ->
                        FilterChip(selected = selectedDeviceEq == preset.name, onClick = {
                            app.prefs.saveDevicePreset(address, preset.name); selectedDeviceEq = preset.name; app.refreshOutputEq()
                        }, label = { Text(preset.label) })
                    }
                }
            }
        }
        SectionHeader("Sound engine")
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val night by app.prefs.nightSound.collectAsState()
                SettingText("Night sound", if (android.os.Build.VERSION.SDK_INT >= 28) "Loud parts get softer and quiet parts clearer" else "Needs Android 9 or newer", Modifier.weight(1f))
                Switch(checked = night, enabled = android.os.Build.VERSION.SDK_INT >= 28, onCheckedChange = {
                    app.prefs.setNightSound(it); app.player.applyAudioSettings()
                })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText("Gapless · trim silence", "Remove silence between tracks", Modifier.weight(1f))
                Switch(checked = gapless, onCheckedChange = {
                    app.prefs.setGapless(it); app.player.applyAudioSettings()
                })
            }
            run {
                val resumeAfterCall by app.prefs.resumeAfterCall.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingText("Resume after a call", "Music comes back when the call ends", Modifier.weight(1f))
                    Switch(
                        checked = resumeAfterCall,
                        onCheckedChange = { app.prefs.setResumeAfterCall(it) }
                    )
                }
            }

            run {
                val releaseIdle by app.prefs.releaseSessionWhenIdle.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingText("Step aside when idle", "After 3 idle minutes, play buttons go to other apps", Modifier.weight(1f))
                    Switch(
                        checked = releaseIdle,
                        onCheckedChange = { app.prefs.setReleaseSessionWhenIdle(it) }
                    )
                }
            }

            run {
                val stopOnSwipe by app.prefs.stopOnSwipe.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingText("Stop when swiped away", "Closing Tarab from recent apps stops the music too", Modifier.weight(1f))
                    Switch(
                        checked = stopOnSwipe,
                        onCheckedChange = { app.prefs.setStopOnSwipe(it) }
                    )
                }
            }
        }
        SectionHeader("Audio editor")
        MenuRowPadded("Level volume across the library") { showLevel = true }
        }
        }

        if (page == "downloads") {
        SectionHeader("Downloads")
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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

            val wifiOnly by app.prefs.wifiOnly.collectAsState()
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText("Wi-Fi only", "Wait for Wi-Fi to download", Modifier.weight(1f))
                Switch(checked = wifiOnly, onCheckedChange = { app.prefs.setWifiOnly(it) })
            }
            run {
                val skipExisting by app.prefs.skipExisting.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingText("Skip songs I already have", "Checks your library and downloads first, even with other spellings", Modifier.weight(1f))
                    Switch(checked = skipExisting, onCheckedChange = { app.prefs.setSkipExisting(it) })
                }
            }
        }
        SectionHeader("Followed artists")
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            var artist by remember { mutableStateOf("") }
            var followNote by remember { mutableStateOf("") }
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
                        followNote = "Updated \"$artist\""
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
                SettingText("Notify me about new songs", "Checked twice a day", Modifier.weight(1f))
                Switch(checked = notifyNew, onCheckedChange = { notifyNew = it; app.follow.notify = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText("Auto-download new songs", "Download new songs when you open Tarab", Modifier.weight(1f))
                Switch(checked = autoDl, onCheckedChange = { autoDl = it; app.follow.autoDownload = it })
            }
        }
        MoreOptions(more) { more = !more }
        if (more) {
        SectionHeader("Downloads behaviour")
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val nightOnly by app.prefs.nightOnly.collectAsState()
            val saver by app.prefs.saver.collectAsState()
            val autoTag by app.prefs.autoTag.collectAsState()
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText("Night downloads only", "Downloads wait for 1–7 AM", Modifier.weight(1f))
                Switch(checked = nightOnly, onCheckedChange = { app.prefs.setNightOnly(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText("Battery saver", "Fewer download streams, no animated background", Modifier.weight(1f))
                Switch(checked = saver, onCheckedChange = { app.prefs.setSaver(it) })
            }
            run {
                val autoKeep by app.prefs.autoKeep.collectAsState()
                val keepPlays by app.prefs.autoKeepPlays.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingText(
                        "Keep what I keep playing",
                        "A song you stream online $keepPlays times in a month is downloaded by itself, so it plays offline",
                        Modifier.weight(1f)
                    )
                    Switch(checked = autoKeep, onCheckedChange = { app.prefs.setAutoKeep(it) })
                }
                if (autoKeep) Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(2, 3, 5).forEach { n ->
                        FilterChip(selected = keepPlays == n, onClick = { app.prefs.setAutoKeepPlays(n) }, label = { Text("After $n plays") })
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingText("Auto-tag finished downloads", "Add album, year and genre", Modifier.weight(1f))
                Switch(checked = autoTag, onCheckedChange = { app.prefs.setAutoTag(it) })
            }
        }
        SectionHeader("Download speed")
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                "Auto: 6 parts on fast Wi-Fi, 4 on other Wi-Fi, 3 on mobile data.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text("Measured backends", style = MaterialTheme.typography.bodyMedium)
            Text(
                BackendHealth.summary(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        }
        }

        if (page == "library") {
        SectionHeader("Songs backup")
        Text(
            "Downloaded songs live inside Tarab's own storage, so uninstalling the app or clearing its data deletes them. " +
                "Copy them to a folder on the phone or SD card (for example Music/Tarab backup) and they survive; restore them from there after reinstalling.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        MenuRowPadded(
            if (songFolder == null) "Choose a folder and back up songs" else "Songs folder: $songFolder (change)"
        ) { songFolderPicker.launch(null) }
        if (songFolder != null) {
            MenuRowPadded(if (songBackup.running) "Backing up…" else "Back up songs now") {
                com.ahmedsoliman.asmusic.core.SongBackup.backupAsync(ctx, app.library, app.prefs, app.ai)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
                SettingText("Back up new songs automatically", "New downloads are copied when you open Tarab", Modifier.weight(1f))
                Switch(checked = songAuto, onCheckedChange = {
                    songAuto = it; com.ahmedsoliman.asmusic.core.SongBackup.setAuto(ctx, it)
                })
            }
        }
        MenuRowPadded("Restore songs from a backup folder") { songRestorePicker.launch(null) }
        if (songBackup.running && songBackup.total > 0) {
            LinearProgressIndicator(
                progress = { songBackup.done.toFloat() / songBackup.total },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
        if (songBackup.message.isNotBlank()) Text(
            songBackup.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        SectionHeader("Library tools")
        MenuRowPadded("Duplicate finder & cleaner") { showDupes = true }
        MenuRowPadded("Recently deleted (${app.library.trashed().size})") { showTrash = true }
        MenuRowPadded("Rescan music folder (${songs.size} songs)") { app.library.rescan() }
        MenuRowPadded("Fix artist names") { showFixAll = true }
        MoreOptions(more) { more = !more }
        if (more) {
        SectionHeader("Playlists & settings backup")
        MenuRowPadded("Back up to Google Drive") {
            runCatching { com.ahmedsoliman.asmusic.core.Backup.shareToDrive(ctx, app.library, app.prefs, app.ai) }
                .onFailure { backupNote = "Could not create the backup" }
        }
        MenuRowPadded("Save backup to a file") {
            exporter.launch(com.ahmedsoliman.asmusic.core.Backup.suggestedName())
        }
        MenuRowPadded("Restore from backup") { importer.launch(arrayOf("application/json", "*/*")) }
        MenuRowPadded(
            if (com.ahmedsoliman.asmusic.core.Backup.folder(ctx) == null) "Daily auto-backup: choose a folder (Drive works)"
            else "Daily auto-backup folder: change"
        ) { autoFolder.launch(null) }
        if (com.ahmedsoliman.asmusic.core.Backup.folder(ctx) != null) {
            MenuRowPadded("Back up now") {
                kotlin.concurrent.thread(isDaemon = true) {
                    backupNote = com.ahmedsoliman.asmusic.core.Backup.autoBackup(ctx, app.library, app.prefs, app.ai, force = true)
                }
            }
            MenuRowPadded("Restore the latest auto-backup (one tap)") {
                kotlin.concurrent.thread(isDaemon = true) {
                    backupNote = com.ahmedsoliman.asmusic.core.Backup.restoreLatest(ctx, app.library, app.prefs)
                    android.os.Handler(android.os.Looper.getMainLooper()).post { app.player.applyAudioSettings() }
                }
            }
        }
        Text(
            if (backupNote.isNotBlank()) backupNote
            else "Tags, playlists, favourites and settings (not the songs). Also backed up to your Google account automatically.",
            style = MaterialTheme.typography.bodySmall,
            color = if (backupNote.isNotBlank()) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        SectionHeader("Devices")
        MenuRowPadded("Tarab Sync") { showSync = true }
        SectionHeader("Accuracy")
        MenuRowPadded("Clean up song names with AI") { showDoctor = true }
        MenuRowPadded("Verify song info") { showVerify = true }
            MenuRowPadded("Re-verify the whole library") {
                com.ahmedsoliman.asmusic.core.Verify.reset(); VerifyStore.start(app); showVerify = true
            }
        AccuracyKeysSection(app)
        SectionHeader("Suggestions")
        MenuRowPadded("Not interested list (${com.ahmedsoliman.asmusic.core.Dismissed.all().size}) - show songs again") { showDismissed = true }
        SectionHeader("Recognise music")
        MenuRowPadded("What song is this?") { showListen = true }
        }
        }

        if (page == "servers") {
            ServersPage()
        }

        if (page == "advanced") {
        SectionHeader("Your own server (unlimited)")
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Your own cobalt server is tried first and has no limits. See SELF-HOSTED-SERVER.md.",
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
                "Active · tried first",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        }

        if (page == "advanced") {
        SectionHeader("Download engines")
        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Search and downloads try several engines at once and use the fastest. Mirror lists update daily.",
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
                "GET {base}/extract?v={id} -> {\"url\":\"…\",\"ext\":\"m4a\"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        }

        if (page == "stats") {
        SectionHeader("Listening")
        run {
            var taste by remember { mutableStateOf("") }
            var tasteBusy by remember { mutableStateOf(false) }
            val stats = remember(taste) { com.ahmedsoliman.asmusic.core.PlayHistory.stats() }
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (stats.totalPlays == 0) {
                    Text(
                        "No plays yet.",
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
        }

        if (page == "car") {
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
        }

        if (page == "advanced") {
        SectionHeader("Diagnostics")
        MenuRowPadded("Keep running in the background") {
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
            "Set Tarab to \"Unrestricted\" so downloads aren't stopped.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        MenuRowPadded(
            if (CrashLog.hasCrash()) "⚠ Crash log (a crash was recorded)" else "App log / crash report"
        ) { showLog = true }
        }

        if (page == "about") {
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
        }

        if (page == "about") {
            var upNote by remember { mutableStateOf("") }
            var upAuto by remember { mutableStateOf(com.ahmedsoliman.asmusic.core.Updater.autoCheck(ctx)) }
            MenuRowPadded(if (upNote.isBlank()) "Check for updates" else upNote) {
                upNote = "Checking…"
                scope.launch {
                    val found = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { com.ahmedsoliman.asmusic.core.Updater.check(ctx) }.getOrNull()
                    }
                    if (found != null) {
                        com.ahmedsoliman.asmusic.core.Updater.dismissed.value = false
                        upNote = "Build ${found.code} available"
                    } else upNote = "You're up to date"
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Check automatically", modifier = Modifier.weight(1f))
                Switch(checked = upAuto, onCheckedChange = {
                    upAuto = it; com.ahmedsoliman.asmusic.core.Updater.setAutoCheck(ctx, it)
                })
            }
        }

        if (page == "car") {
            SectionHeader("Car mode")
            MenuRowPadded("Open car mode") { showCar = true }
        }
        if (page == "stats") {
            MenuRowPadded("Live stats") { showStats = true }
            MenuRowPadded("Tarab Wrapped") { showWrapped = true }
        }
        Column(Modifier.height(32.dp)) {}
    }

    if (showGemini) {
        val live by app.ai.geminiModels.collectAsState()
        val free = com.ahmedsoliman.asmusic.core.Registry.geminiModels() ?: AiModels.GEMINI_FREE
        AlertDialog(
            onDismissRequest = { showGemini = false },
            title = { Text("Gemini model") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    MenuRow("Automatic (the newest free one)") { app.ai.setGeminiModel(AiModels.AUTO); showGemini = false }
                    live.ifEmpty { free }.forEach { m ->
                        MenuRow(AiModels.label(m) + if (m in free) "  ·  FREE" else "") { app.ai.setGeminiModel(m); showGemini = false }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showGemini = false }) { Text("Close") } }
        )
    }

    if (showGroq) {
        val live by app.ai.groqModels.collectAsState()
        val free = com.ahmedsoliman.asmusic.core.Registry.groqModels() ?: AiModels.GROQ_FREE
        AlertDialog(
            onDismissRequest = { showGroq = false },
            title = { Text("Groq model") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    MenuRow("Automatic (the strongest free one)") { app.ai.setGroqModel(AiModels.AUTO); showGroq = false }
                    live.ifEmpty { free }.forEach { m -> MenuRow(AiModels.label(m)) { app.ai.setGroqModel(m); showGroq = false } }
                }
            },
            confirmButton = { TextButton(onClick = { showGroq = false }) { Text("Close") } }
        )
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
                        if (proposals.isEmpty()) "Names already look good."
                        else "${proposals.size} names can be tidied.",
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

    if (showListen) IdentifyDialog(app) { showListen = false }

    if (showLog) {
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        val logCtx = androidx.compose.ui.platform.LocalContext.current
        val logText = remember { CrashLog.read() }
        AlertDialog(
            onDismissRequest = { showLog = false },
            title = { Text("App log") },
            text = {
                Column(modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    Text("Share sends the full report (build, phone model, last crash, log) to the app you pick.", style = MaterialTheme.typography.labelSmall)
                    RawText(logText, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { CrashLog.share(logCtx) }) { Text("Share") }
                    TextButton(onClick = {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(CrashLog.report()))
                        showLog = false
                    }) { Text("Copy") }
                }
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
                        Text("No duplicates by name. Try the deep scan below.")
                    } else {
                        Text(
                            "${groups.size} songs have copies, wasting " +
                                com.ahmedsoliman.asmusic.core.Dedupe.humanSize(wasted) +
                                ". The best quality copy is kept.",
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
                                        g.filter { it.id != keep.id }.forEach { app.library.deleteSong(it, dismiss = false) }
                                        deepGroups = deepGroups?.filterNot { it === g }
                                        note = "Kept \"${keep.title}\""
                                    }
                                }
                            }
                            TextButton(onClick = {
                                var n = 0
                                dg.forEach { g ->
                                    val keep = com.ahmedsoliman.asmusic.core.Dedupe.best(g)
                                    g.filter { it.id != keep.id }.forEach { app.library.deleteSong(it, dismiss = false); n++ }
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
                                        extra.forEach { runCatching { app.library.deleteSong(it, dismiss = false) } }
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
                                        if (runCatching { app.library.deleteSong(it, dismiss = false) }.isSuccess) removed++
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
private fun MenuRowPadded(label: String, onClick: () -> Unit) = ActionRow(label, onClick)
