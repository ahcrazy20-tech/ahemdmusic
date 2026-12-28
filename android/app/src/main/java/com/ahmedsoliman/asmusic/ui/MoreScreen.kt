package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp

/**
 * Everything that is not the main loop (Library → Discover → Lists → Downloads) lives
 * here, in plain groups: things to listen to, tools, and the app itself.
 */
@Composable
fun MoreScreen(app: AsMusicApp, go: (Int) -> Unit) {
    var sheet by remember { mutableStateOf("") }
    val asked by com.ahmedsoliman.asmusic.core.AppNav.sheet.collectAsState()
    androidx.compose.runtime.LaunchedEffect(asked) {
        asked?.let { sheet = it; com.ahmedsoliman.asmusic.core.AppNav.sheet.value = null }
    }
    when (sheet) {
        "radio" -> RadioDialog(app) { sheet = "" }
        "quran" -> QuranDialog(app) { sheet = "" }
        "podcast" -> PodcastDialog(app) { sheet = "" }
        "voice" -> AskScreen(app) { sheet = "" }
        "car" -> CarModeDialog(app) { sheet = "" }
        "identify" -> IdentifyDialog(app) { sheet = "" }
        "taste" -> TasteDialog(app) { sheet = "" }
        "import" -> ImportListDialog(app) { sheet = "" }
        "health" -> HealthDialog(app) { sheet = "" }
        "applog" -> AppHealthDialog { sheet = "" }
        "wrapped" -> WrappedDialog(app) { sheet = "" }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BrandTitle("More", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp))
        Group("Listen")
        MoreRow(AsIcons.Globe, "Radio", "Live stations: Quran, news, Arabic, pop") { sheet = "radio" }
        MoreRow(AsIcons.LibraryMusic, "Quran", "Recitations by reciter and surah") { sheet = "quran" }
        MoreRow(AsIcons.Playlist, "Podcasts", "Search any show, play or download episodes") { sheet = "podcast" }
        Group("Sing and play")
        MoreRow(AsIcons.Mic, "Tarab studio", "Take the singer out, sing instead, get a score") { StudioStore.open.value = StudioPage.Home }
        MoreRow(AsIcons.Equalizer, "Party DJ", "Your songs in one long mix, each on the beat of the last") { StudioStore.open.value = StudioPage.Party }
        MoreRow(AsIcons.Person, "The story of a singer", "An episode about their life, with their songs in between") { StudioStore.open.value = StudioPage.Tale() }
        MoreRow(AsIcons.Tune, "Instrument mixer", "Drums, bass, voice and the rest, each with its own volume") { StudioStore.open.value = StudioPage.Mixer() }
        MoreRow(AsIcons.LibraryMusic, "Chords and maqam", "For whoever plays an instrument") { StudioStore.open.value = StudioPage.Players() }
        MoreRow(AsIcons.Sparkles, "Bring old recordings back", "Takes out hiss and crackle, your file stays") { StudioStore.open.value = StudioPage.Clean() }
        MoreRow(AsIcons.Search, "Hum it", "Hum a tune and find the song in your library") { StudioStore.open.value = StudioPage.Hum }
        MoreRow(AsIcons.Shuffle, "One singer, another music", "A voice from one song over the music of another") { StudioStore.open.value = StudioPage.Mash() }
        MoreRow(AsIcons.Chart, "Guess the song", "A game with your own songs, alone or with friends") { StudioStore.open.value = StudioPage.Guess }
        Group("Tools")
        MoreRow(AsIcons.Sparkles, "Ask Tarab", "Play, download, playlists, questions: say it or type it") { sheet = "voice" }
        MoreRow(AsIcons.Search, "Identify a song", "Hold the phone near any music") { sheet = "identify" }
        MoreRow(AsIcons.Car, "Car mode", "Big buttons, trip by time or distance") { sheet = "car" }
        MoreRow(AsIcons.Download, "Import a playlist", "Spotify link or data file, or a list of names") { sheet = "import" }
        MoreRow(AsIcons.Sparkles, "Your taste", "Top artists, when and what you play") { sheet = "taste" }
        MoreRow(AsIcons.Chart, "Wrapped", "Your listening year") { sheet = "wrapped" }
        Group("App")
        MoreRow(AsIcons.Globe, "Browser", "Download from any web page") { go(4) }
        MoreRow(AsIcons.Settings, "Settings", "Sound, appearance, size, backup, accounts") { go(5) }
        MoreRow(AsIcons.Check, "Library health", "Find broken files and extra copies") { sheet = "health" }
        MoreRow(AsIcons.Info, "App health", "Crash log, kept on this phone") { sheet = "applog" }
        Column(Modifier.size(24.dp)) {}
    }
}

@Composable
private fun Group(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 6.dp)
    )
}

@Composable
private fun MoreRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .bounceClick(onClick = onClick).glass(RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
