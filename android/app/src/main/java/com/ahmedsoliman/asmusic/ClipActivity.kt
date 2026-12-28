package com.ahmedsoliman.asmusic

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.session.MediaSession
import com.ahmedsoliman.asmusic.core.Clip
import com.ahmedsoliman.asmusic.core.ClipPick
import com.ahmedsoliman.asmusic.core.CrashLog
import com.ahmedsoliman.asmusic.core.DeviceExtractor
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.ui.AsMusicTheme
import com.ahmedsoliman.asmusic.ui.ClipScreen
import com.ahmedsoliman.asmusic.ui.LanguageScope
import com.ahmedsoliman.asmusic.ui.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The video clip of the song that plays, over the whole screen or in a small window over other
 * apps. It has its own player: the clip often has another length than the song, so its own sound
 * belongs to it. The music waits meanwhile and goes on where the clip was, when both run in step.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class ClipActivity : ComponentActivity() {

    companion object {
        /** The song to show; a song doesn't fit into an intent once it carries its tags. */
        private var wanted: Song? = null
        fun open(ctx: Context, song: Song) {
            wanted = song
            ctx.startActivity(Intent(ctx, ClipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** What the screen shows. [message] = why there is no picture. */
    data class State(
        val title: String = "", val artist: String = "", val message: String = "", val busy: Boolean = true, val playing: Boolean = false,
        val atMs: Long = 0, val totalMs: Long = 0, val ratio: Float = 16f / 9f, val small: Boolean = false, val others: Boolean = false
    )

    val state = MutableStateFlow(State())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("clip"))
    private val app get() = application as AsMusicApp
    lateinit var player: ExoPlayer; private set
    private var session: MediaSession? = null
    private var song: Song? = null
    private var songMs = 0L
    private var wasPlaying = false
    private var found = emptyList<ClipPick.Found>()
    private var which = 0
    private var work: Job? = null
    /** Ways to play this clip that haven't failed yet. */
    private var ways = ArrayDeque<MediaSource>()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(on: Boolean) { state.value = state.value.copy(playing = on) }
            override fun onPlaybackStateChanged(s: Int) {
                state.value = state.value.copy(busy = s == Player.STATE_BUFFERING, totalMs = player.duration.coerceAtLeast(0))
                if (s == Player.STATE_ENDED) { player.pause(); player.seekTo(0) }
            }
            override fun onVideoSizeChanged(v: VideoSize) {
                if (v.width > 0 && v.height > 0) { state.value = state.value.copy(ratio = v.width * v.pixelWidthHeightRatio / v.height); shape() }
            }
            override fun onPlayerError(e: PlaybackException) { CrashLog.note("clip: ${e.errorCodeName}"); next(player.currentPosition) }
        })
        // gives the small window its pause button, and the headset too
        session = runCatching { MediaSession.Builder(this, player).setId("clip").build() }.getOrNull()
        scope.launch {
            while (isActive) { delay(500); if (player.isPlaying) state.value = state.value.copy(atMs = player.currentPosition) }
        }
        setContent {
            val accent by app.prefs.accent.collectAsState()
            val mode by app.prefs.themeMode.collectAsState()
            val dynamic by app.prefs.dynamicColor.collectAsState()
            val lang by app.prefs.lang.collectAsState()
            LanguageScope(lang) { AsMusicTheme(accent, ThemeMode.from(mode), dynamic, null) { ClipScreen(this) } }
        }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) { override fun handleOnBackPressed() = leave() })
        bars()
        begin()
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); if (wanted?.id != song?.id || intent.data != null) { setIntent(intent); begin() } }

    private fun begin() {
        val s = wanted ?: song ?: app.player.current.value ?: return finish()
        song = s
        val main = app.player
        val same = main.current.value?.id == s.id
        songMs = if (same) main.duration.value else 0
        val at = if (same) main.position.value else 0
        if (main.isPlaying.value) { wasPlaying = true; main.pause() }
        player.stop(); player.clearMediaItems()
        state.value = State(s.title, s.artist, small = state.value.small)
        work?.cancel()
        // a video file, for trying the page without YouTube; the activity isn't open to other apps
        intent.data?.let { ways.clear(); ways += DefaultMediaSourceFactory(app.player.dataSourceFactory).createMediaSource(MediaItem.fromUri(it)); next(0); return }
        work = scope.launch {
            found = withContext(Dispatchers.IO) { Clip.find(app, s, songMs) }; which = 0
            state.value = state.value.copy(others = found.size > 1)
            if (found.isEmpty()) state.value = state.value.copy(busy = false, message = "There is no clip for this song")
            else show(at)
        }
    }

    /** This wasn't the right one: the next, which is then remembered for this song. */
    fun another() {
        if (found.size < 2) return
        which = (which + 1) % found.size
        song?.let { Clip.remember(app, it, found[which].vid) }
        player.stop()
        state.value = state.value.copy(busy = true, message = "", atMs = 0, totalMs = 0)
        work?.cancel(); work = scope.launch { show(0) }
    }

    fun again() { work?.cancel(); state.value = state.value.copy(busy = true, message = ""); if (found.isEmpty()) begin() else work = scope.launch { show(0) } }

    private suspend fun show(at: Long) {
        val f = found[which]
        val v = withContext(Dispatchers.IO) { runCatching { DeviceExtractor.video(f.vid, Clip.lines(this@ClipActivity)) }.getOrNull() }
        ways.clear()
        if (v != null) {
            val make = DefaultMediaSourceFactory(app.player.dataSourceFactory)
            fun one(url: String, hls: Boolean = false) = make.createMediaSource(MediaItem.Builder().setUri(url).apply { if (hls) setMimeType("application/x-mpegURL") }.build())
            v.hls?.let { ways += one(it, true) }
            val sound = v.sound; val picture = v.picture
            if (sound != null && picture != null) ways += MergingMediaSource(one(picture.url), one(sound))
            v.both?.let { ways += one(it.url) }
        }
        next(if (ClipPick.inStep(songMs, f.seconds * 1000L)) at else 0)
    }

    private fun next(at: Long) {
        val way = ways.removeFirstOrNull()
        if (way == null) { state.value = state.value.copy(busy = false, message = "Couldn't play the clip right now"); return }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setMaxVideoSize(Int.MAX_VALUE, Clip.lines(this)).build()
        player.setMediaSource(way, at.coerceAtLeast(0))
        player.prepare(); player.play()
    }

    fun toggle() { if (player.isPlaying) player.pause() else player.play() }
    fun seek(ms: Long) { player.seekTo(ms); state.value = state.value.copy(atMs = ms) }

    /** Back to the music, at the same place when song and clip run in step. */
    fun leave() {
        val s = song
        if (s != null && app.player.current.value?.id == s.id) {
            if (ClipPick.inStep(songMs, player.duration)) app.player.seekTo(player.currentPosition)
            // the clip's player lets go of the sound first, otherwise the two fight over it
            if (wasPlaying) { player.pause(); player.stop(); app.player.toggle() }
        }
        finishAndRemoveTask()
    }

    // ------------------------------------------------------------ small window, turning

    fun canFloat() = Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun params(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < 26) return null
        // Android refuses shapes narrower or wider than this
        val r = state.value.ratio.coerceIn(0.42f, 2.35f)
        return PictureInPictureParams.Builder().setAspectRatio(Rational((r * 1000).toInt(), 1000))
            .apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(player.isPlaying || state.value.playing) }.build()
    }
    private fun shape() { if (canFloat() && Build.VERSION.SDK_INT >= 26) runCatching { setPictureInPictureParams(params()!!) } }

    fun float() { if (Build.VERSION.SDK_INT >= 26 && canFloat()) runCatching { enterPictureInPictureMode(params()!!) } }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && player.isPlaying) float()
    }

    override fun onPictureInPictureModeChanged(small: Boolean, c: Configuration) {
        super.onPictureInPictureModeChanged(small, c)
        state.value = state.value.copy(small = small)
        // the small window was thrown away, not opened again
        if (!small && lifecycle.currentState == Lifecycle.State.CREATED) finishAndRemoveTask()
    }

    fun turn() {
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); bars() }

    private fun bars() = WindowCompat.getInsetsController(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
    }

    override fun onStop() {
        super.onStop()
        // a video nobody can see
        if (!isChangingConfigurations) player.pause()
    }

    override fun onDestroy() {
        scope.cancel(); session?.release(); player.release()
        super.onDestroy()
    }
}
