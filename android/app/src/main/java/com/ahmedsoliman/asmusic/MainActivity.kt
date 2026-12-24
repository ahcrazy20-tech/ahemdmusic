package com.ahmedsoliman.asmusic

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.ahmedsoliman.asmusic.ui.AppRoot
import com.ahmedsoliman.asmusic.ui.AsMusicTheme

class MainActivity : ComponentActivity() {

    companion object {
        // a process logs its own cold-start time once, not on every rotation or reopen
        @Volatile private var firstFrameLogged = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()   // One UI 8.5 / Android 16 draws edge-to-edge by default
        super.onCreate(savedInstanceState)
        val app = application as AsMusicApp
        publishShortcuts()
        handleVoiceIntent(intent, app)
        handleShareLink(intent)

        // time from process start to the first drawn frame, logged once per cold start
        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 24 && !firstFrameLogged) {
            firstFrameLogged = true
            window.decorView.post {
                val ms = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
                com.ahmedsoliman.asmusic.core.CrashLog.note("first screen ${ms} ms after process start")
            }
        }

        setContent {
            val accent by app.prefs.accent.collectAsState()
            val themeMode by app.prefs.themeMode.collectAsState()
            val dynamic by app.prefs.dynamicColor.collectAsState()
            val permission = androidx.activity.compose.rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.library.rescanIfStale() }
                // Open where you stopped last time (paused), unless in safe mode.
                if (!app.safeMode) app.player.restoreSession()
                kotlinx.coroutines.delay(4000)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.onAppOpen() }
            }
            val mode = com.ahmedsoliman.asmusic.ui.ThemeMode.from(themeMode)
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val darkUi = when (mode) {
                com.ahmedsoliman.asmusic.ui.ThemeMode.LIGHT -> false
                com.ahmedsoliman.asmusic.ui.ThemeMode.SYSTEM -> systemDark
                else -> true
            }
            LaunchedEffect(darkUi) {
                // Light theme needs dark status-bar icons, and vice versa.
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                    .apply {
                        isAppearanceLightStatusBars = !darkUi
                        isAppearanceLightNavigationBars = !darkUi
                    }
            }
            val coverColors by app.prefs.coverColors.collectAsState()
            val nowPlaying by app.player.current.collectAsState()
            var coverAccent by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf<androidx.compose.ui.graphics.Color?>(null)
            }
            // read the artwork counter inside a flow, not in composition: reading it here
            // recomposed the whole app every time any thumbnail finished loading
            LaunchedEffect(coverColors, nowPlaying?.id) {
                val song = nowPlaying
                if (!coverColors || song == null) { coverAccent = null; return@LaunchedEffect }
                androidx.compose.runtime.snapshotFlow { com.ahmedsoliman.asmusic.core.Artwork.version }.collect {
                    coverAccent = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            val bmp = com.ahmedsoliman.asmusic.core.Artwork.cached(song.id)
                                ?: com.ahmedsoliman.asmusic.core.Artwork.load(song.id)
                            bmp?.let {
                                com.ahmedsoliman.asmusic.ui.coverAccent(
                                    android.graphics.Bitmap.createScaledBitmap(it, 1, 1, true).getPixel(0, 0)
                                )
                            }
                        }.getOrNull()
                    } ?: coverAccent
                }
            }
            val lang by app.prefs.lang.collectAsState()
            val uiScale by app.prefs.uiScale.collectAsState()
            val textScale by app.prefs.textScale.collectAsState()
            val base = androidx.compose.ui.platform.LocalDensity.current
            // one knob scales every dp (icons, touch targets, spacing); text has its own
            val scaled = androidx.compose.ui.unit.Density(base.density * uiScale, base.fontScale * textScale / uiScale)
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides scaled) {
                com.ahmedsoliman.asmusic.ui.LanguageScope(lang) { AsMusicTheme(accent, mode, dynamic && coverAccent == null, coverAccent) { AppRoot(app, initialTab = intent?.getIntExtra("tab", com.ahmedsoliman.asmusic.ui.TAB_HOME) ?: com.ahmedsoliman.asmusic.ui.TAB_HOME) } }
            }
        }
    }

    /** While casting, the phone's volume keys turn the TV / speaker up and down. */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
            val link = (application as AsMusicApp).player.cast
            if (link != null && link.stepVolume(keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP)) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleVoiceIntent(intent, application as AsMusicApp)
        handleShareLink(intent)
    }

    /** tarab:// links (from a QR code or a chat) open the shared playlist / party / request. */
    private fun handleShareLink(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            // Share → Tarab from Spotify (or a list of songs from any app) opens the importer
            intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                com.ahmedsoliman.asmusic.core.SpotifyImport.pendingText.value = it
            }
            return
        }
        val data = intent?.dataString ?: return
        if (!data.startsWith("tarab://")) return
        com.ahmedsoliman.asmusic.core.Room.codeIn(data)?.let { com.ahmedsoliman.asmusic.core.Room.invite.value = it; return }
        com.ahmedsoliman.asmusic.core.ShareLinks.decode(data)?.let { com.ahmedsoliman.asmusic.core.ShareLinks.pending.value = it }
    }

    /**
     * "Hey Google, play Amr Diab on AS Music" arrives as MEDIA_PLAY_FROM_SEARCH.
     * Library first, then an online search that starts streaming — so a voice request
     * works even for a song that was never downloaded.
     */
    private fun handleVoiceIntent(intent: Intent?, app: AsMusicApp) {
        val action = intent?.action ?: return
        if (action != "android.media.action.MEDIA_PLAY_FROM_SEARCH" &&
            action != Intent.ACTION_SEARCH
        ) return
        val query = (intent.getStringExtra(android.app.SearchManager.QUERY) ?: "").trim()
        if (query.isBlank()) {
            val all = app.library.songs.value
            if (all.isNotEmpty()) app.player.play(all.shuffled(), 0)
            return
        }
        Thread {
            runCatching {
                val cmd = com.ahmedsoliman.asmusic.core.VoiceAssistant.parse(query, app.ai)
                com.ahmedsoliman.asmusic.core.VoiceAssistant.execute(app, cmd) { runOnUiThread(it) }
            }
        }.apply { isDaemon = true }.start()
    }

    /** Long-press the icon on the home screen: straight into Magic DL or a shuffle. */
    private fun publishShortcuts() = runCatching {
        fun shortcut(id: String, label: String, tab: Int, icon: Int) =
            ShortcutInfoCompat.Builder(this, id)
                .setShortLabel(com.ahmedsoliman.asmusic.core.tr(label))
                .setLongLabel(com.ahmedsoliman.asmusic.core.tr(label))
                .setIcon(IconCompat.createWithResource(this, icon))
                .setIntent(
                    Intent(this, MainActivity::class.java)
                        .setAction(Intent.ACTION_VIEW)
                        .putExtra("tab", tab)
                )
                .build()
        ShortcutManagerCompat.setDynamicShortcuts(
            this,
            listOf(
                ShortcutInfoCompat.Builder(this, "talk")
                    .setShortLabel(getString(R.string.talk_name))
                    .setIcon(IconCompat.createWithResource(this, R.drawable.ic_w_mic).setTint(0xFFFF5C8A.toInt()))
                    .setIntent(TalkActivity.intent(this)).build(),
                shortcut("magic", "Downloads", 3, android.R.drawable.stat_sys_download),
                shortcut("shuffle", "Shuffle all", 0, android.R.drawable.ic_media_play)
            )
        )
    }
}
