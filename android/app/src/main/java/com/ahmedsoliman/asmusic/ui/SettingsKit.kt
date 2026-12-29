package com.ahmedsoliman.asmusic.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Title with a small ⓘ; the explanation only shows when you tap it. */
@Composable
fun SettingText(title: String, description: String, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
            if (description.isNotBlank()) Icon(
                AsIcons.Info, contentDescription = "About this setting",
                tint = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.padding(start = 6.dp).size(18.dp).clip(CircleShape).clickable { open = !open }
            )
        }
        AnimatedVisibility(open) {
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** A rounded icon tile, used at the start of every settings row. */
@Composable
fun IconTile(icon: ImageVector, tint: Color) {
    Box(
        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(tint, tint.copy(alpha = 0.6f)))),
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp)) }
}

@Composable
fun Chevron() {
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    Icon(
        AsIcons.Chevron, contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.size(22.dp).graphicsLayer { scaleX = if (rtl) -1f else 1f }
    )
}

data class NavItem(val key: String, val title: String, val value: String, val icon: ImageVector, val tint: Color)

/** A card holding rows, iOS/One UI style. */
@Composable
fun SettingsCard(title: String?, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        if (title != null) Text(
            title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp, top = 8.dp)
        )
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp))) { content() }
    }
}

@Composable
fun NavRow(item: NavItem, last: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().bounceClick(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(item.icon, item.tint)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (item.value.isNotBlank()) Text(
                item.value, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Chevron()
    }
    if (!last) HorizontalDivider(
        modifier = Modifier.padding(start = 66.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    )
}

/** Folds the options most people never touch, so a page opens with the few that matter. */
@Composable
fun MoreOptions(open: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .bounceClick(onClick = onToggle).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (open) "Fewer options" else "More options",
            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold
        )
        Icon(
            if (open) AsIcons.Up else AsIcons.Down, contentDescription = null,
            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp).size(20.dp)
        )
    }
}

/** The switches people change most, right on the Settings home. */
@Composable
fun QuickSettings(app: com.ahmedsoliman.asmusic.AsMusicApp, onOpen: (String) -> Unit) {
    val eq by app.prefs.eq.collectAsState()
    val quality by app.prefs.quality.collectAsState()
    val wifiOnly by app.prefs.wifiOnly.collectAsState()
    val smartMix by app.prefs.smartMix.collectAsState()
    SettingsCard("Most used") {
        NavRow(NavItem("sound", "Equalizer", eq.label, AsIcons.Equalizer, Color(0xFF7C4DFF)), last = false) { onOpen("sound") }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            QuickSwitch("Best download quality", "Bigger files. Off = 128k, the fastest", quality == 0) { app.prefs.setQuality(if (it) 0 else 4) }
            QuickSwitch("Wi-Fi only", "Wait for Wi-Fi to download", wifiOnly) { app.prefs.setWifiOnly(it) }
            QuickSwitch("Smart mix", "Matches the overlap to each song's ending", smartMix) { app.prefs.setSmartMix(it) }
        }
    }
}

@Composable
private fun QuickSwitch(title: String, about: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SettingText(title, about, Modifier.weight(1f))
        androidx.compose.material3.Switch(checked = on, onCheckedChange = onChange)
    }
}

/** The Settings home: a hero card and grouped pages. */
@Composable
fun SettingsHome(songCount: Int, aiLabel: String, themeLabel: String, onOpen: (String) -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color.Transparent,
        shadowElevation = 14.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .background(brandBrush())
                .bounceClick { onOpen("about") }
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(com.ahmedsoliman.asmusic.R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(54.dp)
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Tarab", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                Text("$songCount songs · by A.SOLIMAN", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val groups = listOf(
        "Playback" to listOf(
            NavItem("sound", "Sound", "Equalizer, effects, sleep timer", AsIcons.Equalizer, Color(0xFF7C4DFF)),
            NavItem("look", "Appearance", themeLabel, AsIcons.Palette, Color(0xFFFF6D8A)),
            NavItem("car", "Car & Android Auto", "", AsIcons.Car, Color(0xFF26A69A))
        ),
        "Music" to listOf(
            NavItem("downloads", "Downloads & artists", "Quality, speed, followed artists", AsIcons.Download, Color(0xFF42A5F5)),
            NavItem("library", "Library & backup", "Songs backup, clean up, duplicates, Drive", AsIcons.Cloud, Color(0xFFFFA726)),
            NavItem("stats", "Listening stats", "", AsIcons.Chart, Color(0xFF66BB6A))
        ),
        "Smart" to listOf(
            NavItem("ai", "AI", aiLabel, AsIcons.Sparkles, Color(0xFFAB47BC))
        ),
        "More" to listOf(
            NavItem("servers", "Servers", "Which servers work, test, remove, add", AsIcons.Globe, Color(0xFF26C6DA)),
            NavItem("advanced", "Advanced", "Your own server, engines, diagnostics", AsIcons.Tune, Color(0xFF78909C)),
            NavItem("about", "About", "", AsIcons.Info, Color(0xFF5C6BC0))
        )
    )
    groups.forEach { (title, items) ->
        SettingsCard(title) {
            items.forEachIndexed { i, it -> NavRow(it, i == items.lastIndex) { onOpen(it.key) } }
        }
    }
    Spacer(Modifier.height(24.dp))
}

val settingsPageTitles = mapOf(
    "sound" to "Sound", "look" to "Appearance", "car" to "Car & Android Auto",
    "downloads" to "Downloads & artists", "library" to "Library & backup", "stats" to "Listening stats",
    "ai" to "AI", "servers" to "Servers", "advanced" to "Advanced", "about" to "About"
)

/** Tappable row inside a settings page: looks like an option, with a chevron. */
@Composable
fun ActionRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .bounceClick(onClick = onClick).glass(RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Chevron()
    }
}

@Suppress("unused")
private val keepArrangement = Arrangement.Center

/** Find a setting by name; tapping a result opens its page. */
private val settingsIndex = listOf(
    "Equalizer presets" to "sound", "Night sound" to "sound", "Gapless · trim silence" to "sound", "Resume after a call" to "sound", "Step aside when idle" to "sound",
    "Stop when swiped away" to "sound", "Volume levelling (ReplayGain)" to "sound", "Level volume across the library" to "sound",
    "Keep what I keep playing" to "downloads", "Auto-tag finished downloads" to "downloads", "Parallel streams per track" to "downloads",
    "Recently deleted" to "library", "What song is this?" to "library", "Clean up song names with AI" to "library", "Bluetooth headphones preset" to "sound", "Loudness boost" to "sound",
    "Crossfade and gapless" to "sound", "Smart mix" to "sound", "Sleep timer" to "sound", "Surround sound" to "sound", "Always skip the introduction" to "sound",
    "Language / اللغة" to "look", "Themes and colours" to "look", "Interface size, text size, density" to "look", "App icon" to "look",
    "Animated background" to "look", "Dark, light, AMOLED" to "look",
    "Wi-Fi only downloads" to "downloads", "Night downloads" to "downloads", "Battery saver" to "downloads",
    "Download quality" to "downloads", "Skip songs I already have" to "downloads", "Followed artists" to "downloads",
    "Backup and restore" to "library", "Back up downloaded songs" to "library", "Restore songs after reinstall" to "library", "Daily auto-backup folder" to "library", "Verify song info" to "library",
    "Fix artist names" to "library", "Last.fm, Discogs, TheAudioDB keys" to "library", "Duplicates" to "library",
    "Tarab Sync" to "library", "Gemini / AI keys" to "ai", "Groq key (gsk_…)" to "ai", "AI model and provider" to "ai", "Hear me with Google's speech model" to "ai", "What Tarab remembers about you" to "ai",
    "Car mode and Bluetooth" to "car", "Android Auto" to "car", "Listening stats" to "stats",
    "App log and safe mode" to "advanced", "Custom download server" to "advanced",
    "Servers status, test, remove dead" to "servers", "Add Piped / Invidious / cobalt server" to "servers", "Updates and version" to "about"
)

@Composable
fun SettingsSearch(q: String, change: (String) -> Unit, onOpen: (String) -> Unit) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val ar = com.ahmedsoliman.asmusic.core.Tr.arabic
    androidx.compose.material3.OutlinedTextField(
        value = q, onValueChange = change, singleLine = true,
        leadingIcon = { Icon(AsIcons.Search, contentDescription = null) },
        trailingIcon = {
            if (q.isNotEmpty()) androidx.compose.material3.IconButton(onClick = { change(""); focus.clearFocus() }) {
                Icon(AsIcons.Close, contentDescription = if (ar) "مسح البحث" else "Clear search")
            }
        },
        placeholder = { Text("Search settings") },
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    )
    if (q.isBlank()) return
    val hits = remember(q, ar) {
        settingsIndex.filter { (name, page) ->
            val title = settingsPageTitles[page].orEmpty()
            com.ahmedsoliman.asmusic.core.UiRules.matches(q, name, title,
                com.ahmedsoliman.asmusic.core.tr(name), com.ahmedsoliman.asmusic.core.tr(title))
        }.groupBy { it.second }
    }
    if (hits.isEmpty()) Text("No setting called that", modifier = Modifier.padding(20.dp))
    hits.forEach { (page, matches) ->
        SettingsCard(null) {
            Row(Modifier.fillMaxWidth().clickable { focus.clearFocus(); onOpen(page) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(settingsPageTitles[page].orEmpty(), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(matches.joinToString("  ·  ") { com.ahmedsoliman.asmusic.core.tr(it.first) },
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Chevron()
            }
        }
    }
}
