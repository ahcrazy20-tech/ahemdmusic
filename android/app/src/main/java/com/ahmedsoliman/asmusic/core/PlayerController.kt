package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.content.Intent
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Port of the playback half of MusicManager.swift onto ExoPlayer:
 * queue, shuffle, repeat, speed, seek, EQ presets, loudness boost and the
 * surround ([Stage]). Background playback + lock-screen controls come from
 * PlaybackService, which shares this exact player instance.
 */
@OptIn(UnstableApi::class)
class PlayerController(private val ctx: Context, private val library: Library, private val prefs: Prefs) {

    /**
     * Streaming needs per-host request headers: a cnv.cx tunnel answers 403 without
     * `Referer: https://mp3youtube.cc/`. ResolvingDataSource lets us attach the right
     * header once the URI is known, which plain DefaultHttpDataSource cannot do.
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal val dataSourceFactory: androidx.media3.datasource.DataSource.Factory = run {
        val http = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20000)
            .setReadTimeoutMs(30000)
        val base = androidx.media3.datasource.DefaultDataSource.Factory(ctx, http)
        androidx.media3.datasource.ResolvingDataSource.Factory(base) { spec ->
            val referer = Net.streamReferer(spec.uri.host ?: "")
            val headers = HashMap(spec.httpRequestHeaders)
            headers["User-Agent"] = Net.streamUserAgent(spec.uri.toString())
            if (referer != null) headers["Referer"] = referer
            spec.withRequestHeaders(headers)
        }
    }

    /**
     * Read-through cache for streaming (1.5 GB, least-recently-used eviction).
     *
     * Converter links change on every resolve, so caching by URL would never hit. Each
     * stream MediaItem carries a stable `customCacheKey` (see [StreamPick.cacheKey]), which ExoPlayer
     * passes down as the DataSpec key — so replaying a track you heard an hour ago is
     * instant and offline even though the URL is brand new. Nothing is written to the
     * music library: listening and downloading stay separate.
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private val cachedFactory: androidx.media3.datasource.DataSource.Factory =
        androidx.media3.datasource.cache.CacheDataSource.Factory()
            .setCache(streamCache(ctx))
            .setUpstreamDataSourceFactory(dataSourceFactory)
            .setCacheWriteDataSinkFactory(
                androidx.media3.datasource.cache.CacheDataSink.Factory()
                    .setCache(streamCache(ctx))
                    .setFragmentSize(java.lang.Long.MAX_VALUE)
            )
            .setFlags(
                androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR
            )

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun renderers(vocals: VocalRemover, stage: StageProcessor) = object : androidx.media3.exoplayer.DefaultRenderersFactory(ctx) {
        // Karaoke: the vocal remover sits in the audio chain and passes audio
        // through untouched until it is switched on.
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean
        ): androidx.media3.exoplayer.audio.AudioSink? =
            androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(vocals, stage))
                .build()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val player: ExoPlayer = ExoPlayer.Builder(ctx, renderers(Karaoke.processor, Stage.processor))
        .setMediaSourceFactory(
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(cachedFactory)
        )
        .setHandleAudioBecomingNoisy(true)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            /* handleAudioFocus = */ true
        )
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("player"))

    private val _current = MutableStateFlow<Song?>(null)
    val current: StateFlow<Song?> = _current

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying

    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration

    private val _shuffle = MutableStateFlow(false)
    val shuffle: StateFlow<Boolean> = _shuffle

    private val _repeat = MutableStateFlow(RepeatMode.OFF)
    val repeat: StateFlow<RepeatMode> = _repeat

    private val _speed = MutableStateFlow(1.0f)
    val speed: StateFlow<Float> = _speed

    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue

    /** Consecutive unplayable local files, so skipping them can't loop forever. */
    private var localErrors = 0

    /** Volume the current track should play at once ReplayGain is applied. */
    private var trackVolume = 1f
    private var soundProfile: SoundSense.Sound? = null
    private var profileJob: kotlinx.coroutines.Job? = null

    fun refreshTrackSound() {
        profileJob?.cancel()
        val song = _current.value
        val hadAdaptive = soundProfile != null
        soundProfile = null
        if (hadAdaptive) attachEffects()
        if (song == null || song.path.isBlank() || (!prefs.replayGain.value && !prefs.adaptiveEq.value)) {
            trackVolume = 1f
            applyVolumeCurve()
            return
        }
        profileJob = scope.launch {
            val (gain, sound) = withContext(Dispatchers.IO) {
                val g = if (prefs.replayGain.value) runCatching { ReplayGain.volumeFor(song) }.getOrDefault(1f) else 1f
                val sound = if (prefs.adaptiveEq.value) runCatching { SongSense.of(song.id) }.getOrNull() else null
                g to sound
            }
            if (_current.value?.id != song.id) return@launch
            soundProfile = sound
            if (sound != null) attachEffects()
            val start = trackVolume
            val target = gain.coerceIn(0f, 1f)
            if (start == target) { applyVolumeCurve(); return@launch }
            for (step in 1..8) {
                if (_current.value?.id != song.id) return@launch
                trackVolume = start + (target - start) * step / 8f
                applyVolumeCurve()
                delay(20L)
            }
        }
    }

    /** Lowered while the DJ voice talks over the start of a song. */
    @Volatile private var duck = 1f

    private var fadeSeconds: Int? = null
    private fun baseVolume() = PlaybackRules.timedGain(
        (if (prefs.replayGain.value) trackVolume else 1f) * duck, fadeSeconds
    )

    /** Fade/crossfade + ReplayGain, driven from the position ticker. */
    private fun applyVolumeCurve() {
        if (mixing || casting) return            // the blend moves both volumes itself
        val fade = prefs.crossfade.value
        val base = baseVolume()
        // songs overlap (see "blend" below); an online song only does when the next one's
        // link is ready in time, otherwise it still fades out and in
        if (fade <= 0 || !_streaming.value) {
            player.volume = base
            return
        }
        // a song that came in through a blend has had its fade-in already
        if (_current.value?.id == blendedIn && player.currentPosition < player.duration / 2) { player.volume = base; return }
        val factor = PlaybackRules.fadeFactor(player.currentPosition, player.duration, fade * 1000L)
        player.volume = base * factor
    }

    /** Minutes left on the sleep timer, 0 = off. */
    private val _sleepLeft = MutableStateFlow(0)
    val sleepLeft: StateFlow<Int> = _sleepLeft
    private var sleepJob: kotlinx.coroutines.Job? = null
    private val timerScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main + CrashLog.handler("sleep timer")
    )

    /** Sleep timer with a 20-second fade-out so it never cuts a song dead. */
    fun startSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        fadeSeconds = null
        applyVolumeCurve()
        if (minutes <= 0) { _sleepLeft.value = 0; return }
        _sleepLeft.value = minutes
        sleepJob = timerScope.launch {
            var left = minutes * 60
            // Sleeps a minute at a time (it used to wake the CPU every second for the
            // whole timer) and only goes second by second for the 20 s fade-out.
            while (left > 0) {
                val chunk = PlaybackRules.sleepChunkS(left)
                kotlinx.coroutines.delay(chunk * 1000L)
                left -= chunk
                _sleepLeft.value = PlaybackRules.sleepMinutesShown(left)
                if (left < PlaybackRules.SLEEP_FADE_S) {
                    fadeSeconds = left
                    applyVolumeCurve()
                }
            }
            pauseOutput()
            fadeSeconds = null
            _sleepLeft.value = 0
            applyVolumeCurve()
        }
    }

    fun cancelSleepTimer() = startSleepTimer(0)

    private var equalizer: Equalizer? = null
    private var loudness: LoudnessEnhancer? = null

    /** Wakes the progress ticker early (play, app shown, screen on). */
    private val tickerPoke = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private fun pokeTicker() { tickerPoke.trySend(Unit) }
    private val power by lazy { ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager }
    private fun screenOn(): Boolean = power?.isInteractive ?: true

    init {
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId != effectsSession) attachEffects()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Casting: the TV plays, the phone only keeps its place. Anything that
                // tries to start the phone's player (a widget, an old code path) is held.
                if (playWhenReady && casting) { player.playWhenReady = false; return }
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
                    noteInterruption()
                } else if (playWhenReady) {
                    cancelInterruption()
                }
                if (!playWhenReady) {
                    if (mixing) _isPlaying.value = false     // its "not playing" was held back below
                    endMix()
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                if (casting) return          // the TV's state is mirrored by CastLink
                // the half-blink while a blend moves to the next song is not a pause
                if (!playing && mixing && player.playWhenReady && player.playbackState == Player.STATE_BUFFERING) return
                if (playing) pokeTicker()
                com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(ctx)
                runCatching {
                    com.ahmedsoliman.asmusic.widget.LyricsWidget.tick(ctx, _current.value, player.currentPosition, player.duration.coerceAtLeast(0L), playing)
                }
                if (!playing) saveSession()
                if (playing) idleJob?.cancel() else scheduleIdleRelease()
                _isPlaying.value = playing
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                pokeTicker()                    // a new song may start with a fade-in
                // how the previous song ended (finished, partly heard or skipped) feeds the taste model
                closeListen(
                    endedNaturally = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT || mixHandover
                )
                val song = mediaItem?.mediaId?.let { library.song(it) ?: streamSongs[it] }
                if (_part.value != null && song?.id != partSong) partOff()
                openListen(song)
                if (_key.value != 0 && song?.id != _current.value?.id) { _key.value = 0; player.playbackParameters = androidx.media3.common.PlaybackParameters(_speed.value) }
                _current.value = song
                // Only after the new song is set: this used to run first, so the widget's
                // worker could read the previous song and nothing redrew it until the next
                // play/pause. The flow watcher below also catches it; this is belt and braces.
                com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(ctx)
                song?.let { s ->
                    // on the TV the phone can't hear how long it plays, so the song itself counts
                    if (casting && !s.id.startsWith("stream:")) library.notePlayed(s)
                    // Reading ID3 ReplayGain tags opens the file and scans up to 512 KB —
                    // never on the UI thread. Volume snaps in when it is ready.
                    refreshTrackSound()
                    com.ahmedsoliman.asmusic.core.Artwork.ensure(s)
                    if (DjVoice.enabled && player.playWhenReady) {
                        val ai = aiForRadio
                        scope.launch(Dispatchers.IO) { DjVoice.introduce(s, ai) }
                    }
                    if (prefs.skipIntro.value && !casting && !s.id.startsWith("stream:") && !mixHandover) scope.launch {
                        val at = withContext(Dispatchers.IO) { SongParts.of(s.id)?.let { SongMap.voiceAt(it) } } ?: return@launch
                        // opened in the middle, or moved by hand in the meantime: leave it
                        if (_current.value?.id == s.id && !mixing && player.currentPosition < 3000) seekTo(at * 1000L)
                    }
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                CrashLog.note("player error ${error.errorCodeName}: ${error.message}")
                if (!_streaming.value) {
                    // a broken or deleted file used to stop the whole queue; skip it instead
                    // (bounded, so a folder of bad files can't loop forever)
                    say("This file can't be played: ${_current.value?.title.orEmpty()}")
                    // paused (the app just opened on its last song): don't burst into the next one
                    if (!player.playWhenReady) return
                    if (PlaybackRules.skipBrokenLocal(++localErrors, player.hasNextMediaItem())) {
                        player.seekToNextMediaItem()
                        player.prepare()
                        player.playWhenReady = true
                    }
                    return
                }
                val r = currentStreamResult ?: return
                Resolver.invalidate(r.vid)               // the link was dead or expired
                // this phone's own link was refused: let the servers answer the retry
                if (streamBackend == StreamPick.DEVICE) BackendHealth.park(StreamPick.DEVICE, 10 * 60)
                if (streamAttempt == 0) startStream(r, attempt = 1)
                else if (!streamNext(1)) say("Could not play that track")
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) closeListen(endedNaturally = true)
                // during a blend the next song is already on its way: don't skip it
                if (state == Player.STATE_ENDED && _streaming.value && !blendWaiting) streamNext(1)
                if (state == Player.STATE_READY) {
                    localErrors = 0
                    if (_streaming.value) streamFails = 0
                    _duration.value = player.duration.coerceAtLeast(0L)
                    attachEffects()
                    _current.value?.let { if (!_streaming.value && player.playWhenReady) SongParts.playing(it, _duration.value) }
                }
            }
        })

        DjVoice.onDuck = { v ->
            scope.launch {
                duck = v
                applyVolumeCurve()
            }
        }

        // Progress ticker. Its pace comes from PlaybackRules.tickDelayMs: parked while
        // paused, fast only while something on screen (or a fade) needs it, and up to
        // 5 s apart with the screen off. It used to run every 250 ms forever.
        scope.launch {
            var lastSaved = android.os.SystemClock.elapsedRealtime()
            var lastTickAt = android.os.SystemClock.elapsedRealtime()
            var wasPlaying = false
            while (true) {
                val tickAt = android.os.SystemClock.elapsedRealtime()
                val sinceTick = (tickAt - lastTickAt).coerceIn(0L, 6_000L)   // ticks are 250 ms..5 s apart
                lastTickAt = tickAt
                val playing = player.isPlaying
                val heardMs = if (wasPlaying && playing) sinceTick else 0L   // don't count paused gaps
                wasPlaying = playing
                if (playing) {
                    _position.value = player.currentPosition.coerceAtLeast(0L)
                    val d = player.duration
                    if (d > 0) _duration.value = d
                    if (listenSong != null && listenSong?.id == _current.value?.id) {
                        listenMs += heardMs
                        if (d > 0) listenDur = d
                        countPlay()
                    }
                    applyVolumeCurve()
                    planMix()
                    resyncCurrent()
                    val now = tickAt
                    if (PlaybackRules.shouldSaveSession(now, lastSaved)) {
                        lastSaved = now
                        saveSession()
                        if (playCounted) listenSong?.let { PlayHistory.heard(it.id, listenMs, save = false) }
                    }
                    if (_streaming.value && keepCountedToken != listenToken && _position.value >= AutoKeep.MIN_LISTEN_MS) countListen()
                    // widgets can't be seen with the screen off: don't redraw them
                    if (screenOn()) runCatching {
                        com.ahmedsoliman.asmusic.widget.LyricsWidget.tick(ctx, _current.value, _position.value, _duration.value, true)
                    }
                }
                val wait = PlaybackRules.tickDelayMs(
                    playing = playing,
                    appVisible = CrashLog.isForeground,
                    screenOn = screenOn(),
                    posMs = _position.value,
                    durMs = _duration.value,
                    // wake in time for the blend, which needs a few seconds to get ready
                    fadeMs = mixPlan?.let { m -> if (mixing) 0L else (_duration.value - m.startMs).coerceAtLeast(0L) + MIX_READY_MS }
                        ?: (prefs.crossfade.value * 1000L)
                )
                // Parked (paused) or sleeping: a play, a visible screen or the screen
                // turning on wakes it at once through tickerPoke.
                kotlinx.coroutines.withTimeoutOrNull(wait ?: Long.MAX_VALUE) { tickerPoke.receive() }
                delay(PlaybackRules.FAST_TICK_MS / 5)            // never a tight loop
            }
        }
        CrashLog.onForegroundChanged = { pokeTicker() }
        runCatching {
            val f = android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_ON)
            androidx.core.content.ContextCompat.registerReceiver(ctx.applicationContext, object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context?, i: android.content.Intent?) { pokeTicker() }
            }, f, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    // ------------------------------------------------------------- blend
    //
    // Two songs really playing at once. The main player owns the session (notification,
    // car, Bluetooth), so it must never be the one that goes away: when the blend starts,
    // a second player picks up the ending of the current song at the same second, and the
    // main player moves to the next song. The second one fades out and rests.

    private var tail: ExoPlayer? = null
    private var mixJob: kotlinx.coroutines.Job? = null
    private var mixPlan: MixPlan.Mix? = null
    private var mixPlanKey = ""
    /** True while both songs are heard. */
    private var mixing = false
    /** True only for the moment the main player is moved on by the blend. */
    private var mixHandover = false

    /** The next online song was asked for and the old one (now silent) is still loaded. */
    private var blendWaiting = false
    /** Id of the last online song that came in through a blend. */
    private var blendedIn: String? = null

    private fun canMix(): Boolean = !casting && _sleepLeft.value == 0 && _part.value == null &&
        _repeat.value != RepeatMode.ONE && _speed.value == 1f && _key.value == 0 &&
        (if (_streaming.value) nextOnline() != null else player.hasNextMediaItem()) &&
        (prefs.smartMix.value || prefs.crossfade.value > 0)

    /** The online song a blend may move to: songs only, never Quran, radio or podcasts. */
    private fun nextOnline(): SearchResult? {
        val now = currentStreamResult ?: return null
        val next = _streamQueue.value.getOrNull(streamIndex + 1) ?: return null
        return next.takeIf { now.directUrl == null && next.directUrl == null && next.vid.isNotBlank() }
    }

    /** Called by the ticker: works out where this song's blend starts, then waits for it. */
    private fun planMix() {
        val song = _current.value ?: return
        val dur = player.duration
        if (dur <= 0 || !canMix()) { if (!mixing) { mixJob?.cancel(); mixPlan = null; mixPlanKey = "" }; return }
        val smart = prefs.smartMix.value
        val incoming = if (smart && !_streaming.value) _queue.value.getOrNull(player.nextMediaItemIndex)?.id else null
        val key = "${song.id}|$dur|$smart|${prefs.crossfade.value}|$incoming"
        if (key != mixPlanKey) {
            mixPlanKey = key
            val fallback = MixPlan.fixed(dur, (prefs.crossfade.value.takeIf { it > 0 } ?: 5) * 1000L)
            mixPlan = fallback
            if (smart && !_streaming.value) scope.launch {
                val shift = AudioEdit.get(song.id)?.startMs ?: 0L      // trimmed songs start later in the file
                val from = (dur - 30_000L).coerceAtLeast(0L)
                val lv = withContext(Dispatchers.IO) { AudioEdit.levels(song.path, from + shift, dur + shift) }
                val (bpm, nextBpm) = withContext(Dispatchers.IO) {
                    (SongSense.of(song.id)?.bpm ?: 0) to (incoming?.let { SongSense.of(it)?.bpm } ?: 0)
                }
                val best = (lv?.let { MixPlan.smart(it, from, dur) } ?: fallback)?.let { MixPlan.pair(it, bpm, nextBpm) }
                if (mixPlanKey == key && best != null) { mixPlan = best; pokeTicker() }
            }
        }
        val m = mixPlan ?: return
        val pos = player.currentPosition
        if (_streaming.value) {
            // links live about a minute and a half, so the one fetched when this song
            // started is old by now: get a fresh one shortly before it is needed
            val next = nextOnline() ?: return
            if (pos > m.startMs - 45_000L) Resolver.prefetch(next.vid)
            if (!Resolver.hasLink(next.vid)) return
        }
        if (mixing || mixJob?.isActive == true || pos < m.startMs - MIX_READY_MS || pos > dur - 1200) return
        mixJob = scope.launch { runMix(song, m) }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun runMix(song: Song, m: MixPlan.Mix) {
        val t = tail ?: ExoPlayer.Builder(ctx, renderers(Karaoke.tailProcessor, Stage.tailProcessor))
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(cachedFactory))
            .build().also { tail = it }
        val online = _streaming.value
        try {
            // same effects (equalizer, loudness) on both
            runCatching { t.audioSessionId = player.audioSessionId }
            t.skipSilenceEnabled = false
            t.volume = 0f
            // an online song needs a moment to start: hand over a little earlier
            val startAt = maxOf(if (online) m.startMs - ONLINE_LEAD_MS else m.startMs, player.currentPosition + 700)
            t.setMediaItem(if (online) player.currentMediaItem ?: return else itemFor(song), startAt)
            t.playWhenReady = false
            t.prepare()
            fun still() = player.isPlaying && _current.value?.id == song.id && canMix() && duck == 1f
            while (true) {
                if (!still()) return
                val left = startAt - player.currentPosition
                if (left > MIX_READY_MS + 2000) return           // the listener jumped back
                if (left <= 40) break
                delay(minOf(left, 200L).coerceAtLeast(20L))
            }
            if (t.playbackState != Player.STATE_READY) return    // not ready: a normal change of song
            t.play()
            var waited = 0
            while (!t.isPlaying && waited < 400) { delay(20); waited += 20 }
            if (!t.isPlaying || !still()) return

            mixing = true
            // hand the ending over to the second player (a blink, so no doubling is heard)
            val from = player.volume
            for (i in 1..5) {
                if (!still()) return
                t.volume = from * i / 5f
                player.volume = from * (1 - i / 5f)
                delay(16)
            }
            if (!still()) return
            mixHandover = true
            if (online) {
                blendWaiting = true
                if (!streamNext(1)) return
                // the second player carries the old song until the new one is heard
                while (t.isPlaying && (_current.value?.id == song.id || !player.isPlaying)) {
                    if (_current.value?.id != song.id) blendWaiting = false
                    delay(30)
                }
                blendWaiting = false
                if (_current.value?.id != song.id) blendedIn = _current.value?.id
            } else player.seekToNextMediaItem()
            mixHandover = false
            val began = android.os.SystemClock.elapsedRealtime()
            while (mixing) {
                val x = (android.os.SystemClock.elapsedRealtime() - began).toFloat() / m.fadeMs
                if (x >= 1f || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) break
                player.volume = baseVolume() * MixPlan.fadeIn(x)
                t.volume = from * MixPlan.fadeOut(x)
                delay(40)
            }
        } finally {
            blendWaiting = false
            mixHandover = false
            val was = mixing
            mixing = false
            runCatching { t.stop(); t.clearMediaItems() }
            if (was && !casting) player.volume = baseVolume()
        }
    }

    /** Pause, a jump or another song: the ending that was still fading out stops too. */
    private fun endMix() { mixJob?.cancel(); mixJob = null }

    /** Puts a song right after the online one playing. */
    fun playNextOnline(r: SearchResult) {
        val q = _streamQueue.value.toMutableList()
        if (!_streaming.value || q.isEmpty()) { playOnline(listOf(r), 0); return }
        q.add((streamIndex + 1).coerceIn(0, q.size), r)
        _streamQueue.value = q
        if (r.directUrl == null) Resolver.prefetch(r.vid)
    }

    /** Adds songs to the end of the online queue without touching what is playing. */
    fun appendOnline(more: List<SearchResult>) {
        if (!_streaming.value || more.isEmpty()) return
        val have = _streamQueue.value.map { it.vid }.toSet()
        _streamQueue.value = _streamQueue.value + more.filter { it.vid !in have }
    }

    // ------------------------------------------------------------- playback

    /**
     * media3 only posts the media notification (lock screen, Now Bar, Bluetooth,
     * Android Auto) while its MediaSessionService is actually running. The UI drives
     * the ExoPlayer directly, so nothing ever started that service — this connects a
     * MediaController to it once, which starts it and keeps the session published.
     */
    private var mediaSessionStarted = false

    /** Held on purpose: the binding keeps PlaybackService alive across a pause. */
    private var sessionController: androidx.media3.session.MediaController? = null

    /**
     * Android 8+ throws IllegalStateException ("app is in background") from startService
     * when the app has no visible screen and no foreground service: e.g. the online radio
     * moving to the next song with the screen off, a retry after a dead stream link, or a
     * widget tap minutes after pausing. That exception used to close the whole app. The
     * MediaController binding in [ensureMediaSession] starts the service anyway, so a
     * refused start is safe to ignore.
     */
    private fun startPlaybackService() {
        runCatching { ctx.startService(Intent(ctx, PlaybackService::class.java)) }
            .onFailure {
                CrashLog.note("playback service start refused (${it.javaClass.simpleName}) — using the binding")
                ensureMediaSession()
            }
    }

    fun ensureMediaSession() {
        if (mediaSessionStarted) return
        mediaSessionStarted = true
        // may be refused in the background; binding below still brings the service up
        runCatching { ctx.startService(android.content.Intent(ctx, PlaybackService::class.java)) }
        runCatching {
            val token = androidx.media3.session.SessionToken(
                ctx, android.content.ComponentName(ctx, PlaybackService::class.java)
            )
            val future = androidx.media3.session.MediaController.Builder(ctx, token)
                .setListener(object : androidx.media3.session.MediaController.Listener {
                    // the service went away (system kill, swipe from recents): bind again next time
                    override fun onDisconnected(controller: androidx.media3.session.MediaController) {
                        if (sessionController === controller) sessionController = null
                        mediaSessionStarted = false
                    }
                })
                .buildAsync()
            future.addListener(
                {
                    runCatching { sessionController = future.get() }
                        .onFailure { mediaSessionStarted = false }
                },
                androidx.core.content.ContextCompat.getMainExecutor(ctx)
            )
        }.onFailure { mediaSessionStarted = false }
    }

    // ------------------------------------------------- interruptions (calls)
    //
    // A phone call takes audio focus. Samsung's dialer often takes it *permanently*
    // rather than transiently, so ExoPlayer pauses and never resumes — which is why
    // playback only came back after unlocking and reopening the app.
    //
    // Fix: remember that the pause came from focus loss, then watch the audio mode.
    // When the device leaves MODE_IN_CALL / MODE_IN_COMMUNICATION, resume by ourselves.

    private val audioManager =
        ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager

    @Volatile
    private var pausedByInterruption = false
    private var modeWatcher: kotlinx.coroutines.Job? = null

    private fun inCall(): Boolean = audioManager.mode.let { m ->
        m == android.media.AudioManager.MODE_IN_CALL ||
            m == android.media.AudioManager.MODE_IN_COMMUNICATION ||
            m == android.media.AudioManager.MODE_RINGTONE
    }

    /**
     * Only a **phone call** may trigger the auto-resume.
     *
     * Audio focus is also lost whenever another app starts playing — YouTube, a video in
     * a chat, a voice note. The first version of this watched the audio mode only, so
     * after YouTube took focus it saw "not in a call", assumed the call had ended and
     * resumed, stealing playback back and pausing the video. Now the pause is ignored
     * unless the device really is ringing or in a call.
     */
    private fun cancelInterruption() {
        modeWatcher?.cancel()
        modeWatcher = null
        val pending = pausedByInterruption
        pausedByInterruption = false
        if (pending && !player.playWhenReady && !casting) scheduleIdleRelease()
    }

    private fun noteInterruption() {
        cancelInterruption()
        if (!prefs.resumeAfterCall.value || casting) return
        val since = android.os.SystemClock.elapsedRealtime()
        // Keep detection and monitoring in one cancellable job. A pause during
        // the two-second focus-loss probe must also revoke the pending resume.
        modeWatcher = scope.launch {
            var probes = 0
            while (!inCall() && probes++ < 8) delay(250)
            if (!inCall() || player.playWhenReady || casting || !prefs.resumeAfterCall.value) return@launch
            pausedByInterruption = true
            CrashLog.note("playback paused by a call — will resume afterwards")
            var clearSamples = 0
            while (pausedByInterruption) {
                delay(1500)
                val onCall = inCall()
                clearSamples = if (onCall) 0 else clearSamples + 1
                val action = PlaybackRules.callAction(
                    android.os.SystemClock.elapsedRealtime() - since, clearSamples,
                    prefs.resumeAfterCall.value && !casting && !player.playWhenReady,
                    clearSamples >= 3 && audioManager.isMusicActive
                )
                when (action) {
                    PlaybackRules.CallAction.WAIT -> continue
                    PlaybackRules.CallAction.RESUME -> resumeAfterInterruption()
                    PlaybackRules.CallAction.STAY_PAUSED -> pausedByInterruption = false
                }
                if (!player.playWhenReady && !casting) scheduleIdleRelease()
                return@launch
            }
        }
    }

    /**
     * While our MediaSession is alive it stays a candidate for media buttons — a car or
     * a headset "play" can land on us instead of the app the user was actually using.
     * So after a few idle minutes the session is released; the next real play rebuilds
     * it instantly. Skipped while a call interruption is pending.
     */
    private var idleJob: kotlinx.coroutines.Job? = null

    private fun scheduleIdleRelease() {
        idleJob?.cancel()
        if (!prefs.releaseSessionWhenIdle.value) return
        idleJob = scope.launch {
            delay(3 * 60 * 1000)
            if (player.isPlaying || pausedByInterruption || casting) return@launch
            runCatching {
                sessionController?.release()
                sessionController = null
                ctx.stopService(android.content.Intent(ctx, PlaybackService::class.java))
                mediaSessionStarted = false
                CrashLog.note("idle: media session released (other apps own the play button)")
            }
        }
    }

    /**
     * Tarab was swiped away from recent apps. Paused (or "stop when swiped away" is on):
     * save where we were, stop, drop the binding that kept PlaybackService alive and
     * remove the notification, so nothing of the app keeps running and the widget shows
     * the truth. Playing (and the option off): keep playing, like any music app.
     * Returns true when everything was shut down.
     */
    fun onAppSwipedAway(): Boolean {
        if (casting) return false            // the TV still pulls the music from this phone
        val keepPlaying = player.playWhenReady && player.mediaItemCount > 0 && !prefs.stopOnSwipe.value
        if (keepPlaying) return false
        runCatching { saveSession() }
        runCatching { sleepJob?.cancel(); fadeSeconds = null; _sleepLeft.value = 0 }
        cancelInterruption()
        idleJob?.cancel()
        runCatching { player.pause() }
        runCatching { sessionController?.release() }
        sessionController = null
        mediaSessionStarted = false
        CrashLog.note("swiped away while stopped — shutting the media session down")
        com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(ctx)
        return true
    }

    private fun resumeAfterInterruption() {
        if (!pausedByInterruption) return
        pausedByInterruption = false
        if (audioManager.isMusicActive) return      // never talk over another app
        runCatching {
            ensureMediaSession()
            if (player.mediaItemCount > 0 && !player.isPlaying) {
                player.playWhenReady = true
                player.play()
                CrashLog.note("AUTO-START: resumed after a call")
            }
        }
    }

    // --------------------------------------------------------- online play
    //
    // "Listen now" — a search result is resolved to a real audio URL (cnv.cx first,
    // ~1 s) and handed straight to ExoPlayer. Nothing is written to storage, but the
    // track can be saved to the library at any moment with [saveCurrentStream].

    private val streamSongs = HashMap<String, Song>()      // id -> pseudo-Song
    private val _streamQueue = MutableStateFlow<List<SearchResult>>(emptyList())
    val streamQueue: StateFlow<List<SearchResult>> = _streamQueue
    private var streamIndex = 0

    private val _streaming = MutableStateFlow(false)
    val streaming: StateFlow<Boolean> = _streaming

    private val _buffering = MutableStateFlow<String?>(null)
    val buffering: StateFlow<String?> = _buffering

    init {
        // The home-screen widgets follow the player itself, not the screen: every change of
        // song, play state, shuffle, repeat or streaming pushes a fresh picture, whether the
        // app is open, in the background or the screen is off, and whether the skip came
        // from the app, the notification, a Bluetooth button or the next song starting.
        scope.launch {
            kotlinx.coroutines.flow.combine(_current, _isPlaying, _shuffle, _repeat, _streaming) { c, p, s, r, st ->
                WidgetKey(c?.id, c?.title, p, s, r, st)
            }.collect {
                com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(ctx)
                com.ahmedsoliman.asmusic.widget.PlayTile.refresh(ctx)
            }
        }
        // short names for the car and the notification, ready before a long queue asks for them
        scope.launch(Dispatchers.Default) {
            kotlinx.coroutines.flow.combine(library.songs, prefs.lang) { l, _ -> l }.collect { l -> l.forEach { CarText.of(it.title, it.artist) } }
        }
        // A cover that finishes loading after the song started used to leave the widget
        // on the music-note placeholder until something else changed.
        com.ahmedsoliman.asmusic.core.Artwork.onLoaded = { id ->
            if (_current.value?.id == id) com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(ctx)
        }
    }

    private data class WidgetKey(
        val id: String?, val title: String?, val playing: Boolean,
        val shuffle: Boolean, val repeat: RepeatMode, val streaming: Boolean
    )

    /**
     * Safety net: if the player has moved to another item but [current] still names the old
     * one (a missed or out-of-order callback), correct it. Main thread, cheap (map lookup).
     */
    private fun resyncCurrent() {
        val mid = player.currentMediaItem?.mediaId ?: return
        if (mid == _current.value?.id) return
        val song = library.song(mid) ?: streamSongs[mid] ?: return
        CrashLog.note("now-playing was stale (${_current.value?.title} → ${song.title}), fixed")
        _current.value = song
    }

    /** The result currently streaming, so the UI can offer "save to library". */
    @Volatile
    var currentStreamResult: SearchResult? = null
        private set

    fun playOnline(results: List<SearchResult>, index: Int) {
        endMix()
        if (results.isEmpty()) return
        ensureMediaSession()
        // a new station: what was skipped in the last one no longer steers this one
        radioSession.clear()
        sessionMuted.clear()
        reseed = null
        ++station
        streamFails = 0
        _streamQueue.value = results
        streamIndex = index.coerceIn(0, results.lastIndex)
        if (casting) {
            _streaming.value = true
            listenToken++
            currentStreamResult = results[streamIndex]
            applyRepeatToPlayer()
            cast?.reload(0L, true)
            return
        }
        startStream(results[streamIndex])
    }

    /** Online songs in a row that no server had. */
    private var streamFails = 0

    /** An online song still being looked up must not barge in on what was chosen after it. */
    private fun dropStreamJob() {
        ++streamGen
        ++station
        streamJob?.cancel()
        _buffering.value = null
    }

    /** One line above the tab bar for a moment. */
    private fun say(text: String) {
        _buffering.value = text
        scope.launch { delay(3500); if (_buffering.value == text) _buffering.value = null }
    }

    private fun connected(): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(true)

    private var streamAttempt = 0
    /** The engine that supplied the song now streaming. */
    private var streamBackend = ""

    /**
     * Bumped on every tap. A resolve that finishes after the user already tapped another
     * song is thrown away (it used to start the *old* song, or leave "Connecting…" on
     * screen), and its server race is stopped instead of running on in the background.
     */
    @Volatile private var streamGen = 0
    private var streamJob: kotlinx.coroutines.Job? = null

    // ------------------------------------------------------- auto-keep

    // ------------------------------------------------------- taste signals

    /** The song being listened to, and how long it has really played (pauses excluded). */
    private var listenSong: Song? = null
    private var listenMs = 0L
    private var listenDur = 0L
    /** This radio session's listens, for [TasteModel.steer]. */
    private val radioSession = ArrayList<TasteModel.Listen>()
    /** Artists skipped twice in this radio session: kept out of it until it ends. */
    private val sessionMuted = HashSet<String>()
    /** Set after three skips in a row: the next radio top-up starts from this song. */
    private var reseed: SearchResult? = null

    private fun openListen(song: Song?) {
        listenSong = song
        listenMs = 0L
        listenDur = 0L
        playCounted = false
    }

    private var playCounted = false

    /** Counts the play once enough of the song was heard ([PlaybackRules.countsAsPlay]), online songs too. */
    private fun countPlay() {
        val s = listenSong ?: return
        if (playCounted || !PlaybackRules.countsAsPlay(listenMs, listenDur)) return
        playCounted = true
        if (!s.id.startsWith("stream:")) library.notePlayed(s, listenMs)
        // songs only: no radio stations, recitations or podcast episodes among the "top singers"
        else if (currentStreamResult?.directUrl.let { it == null || it.startsWith("sc://") }) PlayHistory.note(s, listenMs)
        else playCounted = false
    }

    private fun closeListen(endedNaturally: Boolean) {
        val s = listenSong ?: return
        countPlay()
        if (playCounted) PlayHistory.heard(s.id, listenMs, save = true)
        listenSong = null
        val l = runCatching { TasteStore.record(s.title, s.artist, listenMs, listenDur, endedNaturally) }.getOrNull() ?: return
        if (l.outcome == TasteModel.Outcome.SKIP) CrashLog.note("taste: skipped \"${s.title}\" after ${listenMs / 1000}s")
        if (!_streaming.value || !_radioMode.value) return
        radioSession.add(l)
        if (radioSession.size > 60) radioSession.removeAt(0)
        steerRadio()
    }

    /** Learns inside the session: mutes an artist after two skips, re-seeds after three in a row. */
    private fun steerRadio() {
        val st = TasteModel.steer(radioSession)
        val newlyMuted = st.mutedArtists - sessionMuted
        sessionMuted.addAll(st.mutedArtists)
        val q = _streamQueue.value
        if (q.isEmpty()) return
        val keep = q.filterIndexed { i, r ->
            i <= streamIndex || TasteModel.artistKey(r.artist) !in sessionMuted
        }
        st.reseedFrom?.let { from ->
            CrashLog.note("taste: 3 skips in a row — radio re-seeds from \"${from.title}\"")
            reseed = SearchResult(vid = "", title = from.title, artist = from.artist)
            // the songs queued after the current one came from the stale seed
            _streamQueue.value = keep.take(streamIndex + 1)
            radioSession.clear()
            extendRadio()
            return
        }
        if (newlyMuted.isNotEmpty() && keep.size != q.size) {
            CrashLog.note("taste: muted ${newlyMuted.joinToString()} for this radio session")
            _streamQueue.value = keep
            if (keep.size - streamIndex <= 2) extendRadio()
        }
    }

    /** Called on the main thread when a streamed song earned its download (see [AutoKeep]). */
    var onAutoKeep: ((SearchResult) -> Unit)? = null
    private val keepStore by lazy { AutoKeepStore(ctx) }
    /** One per fresh tap (a retry after a dead link keeps it), so a listen counts once. */
    private var listenToken = 0
    private var keepCountedToken = -1

    private fun countListen() {
        keepCountedToken = listenToken
        if (!prefs.autoKeep.value) return
        val r = currentStreamResult ?: return
        if (r.vid.isBlank() && r.directUrl == null) return
        runCatching {
            val key = AutoKeep.key(r.vid, r.title, r.artist)
            if (keepStore.listen(key, prefs.autoKeepPlays.value)) {
                CrashLog.note("auto-keep: \"${r.title}\" streamed ${prefs.autoKeepPlays.value}× — downloading")
                onAutoKeep?.invoke(r)
            }
        }.onFailure { CrashLog.note("auto-keep failed: ${it.message}") }
    }

    private fun startStream(result: SearchResult, attempt: Int = 0, startAtMs: Long = 0L, autoPlay: Boolean = true, byItself: Boolean = false) {
        _streaming.value = true
        if (casting) { currentStreamResult = result; cast?.reload(0L, true); return }
        if (attempt == 0) listenToken++
        streamAttempt = attempt
        val gen = ++streamGen
        streamJob?.cancel()
        _buffering.value = if (attempt == 0) "Connecting to \"${result.title}\"…"
        else "Stream failed — trying another source…"
        currentStreamResult = result
        streamJob = scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                if (result.directUrl != null) Sources.resolveDirect(result.directUrl)
                // Every server at once, first playable link wins (Resolver/Race).
                else Resolver.resolveForStream(
                    result.vid,
                    budgetSec = if (attempt == 0) 30 else 45,
                    isCancelled = { gen != streamGen }
                ) { stage ->
                    if (gen == streamGen) _buffering.value = stage
                }
            }
            if (gen != streamGen) return@launch          // the user moved on
            if (resolved == null) {
                // the station goes on without the one song nobody has; it used to go silent here
                if (PlaybackRules.skipDeadStream(++streamFails, byItself || attempt > 0, connected()) &&
                    _streamQueue.value.size > 1 && _repeat.value != RepeatMode.ONE
                ) {
                    CrashLog.note("stream: no server has \"${result.title}\", moving on ($streamFails)")
                    _buffering.value = null
                    if (streamNext(1)) return@launch
                }
                _buffering.value = "No server answered — check your connection, tap the song to retry or ↓ to download"
                delay(5000)
                if (gen == streamGen) _buffering.value = null
                return@launch
            }
            streamBackend = resolved.backend
            val id = streamIdOf(result)
            val song = Song(
                id = id,
                title = resolved.title ?: result.title,
                artist = result.artist,
                path = resolved.url,
                artworkUrl = result.thumbnail
            )
            if (streamSongs.size > 60) streamSongs.clear()
            streamSongs[id] = song
            val line = if (result.source in listOf("Radio", "Quran", "Podcast")) CarText.Line(song.title, song.artist) else CarText.of(song.title, song.artist)
            val item = MediaItem.Builder()
                .setMediaId(id)
                .setUri(Uri.parse(Net.sanitize(resolved.url)))
                .apply { if (resolved.hls) setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8) }
                .setCustomCacheKey(StreamPick.cacheKey(id, resolved.backend, resolved.ext))   // stable across re-resolves
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(line.title)
                        .setArtist(line.artist)
                        .setArtworkUri(song.artworkUrl?.let { Uri.parse(it) })
                        .build()
                )
                .build()
            applyRepeatToPlayer()            // force REPEAT_OFF so the station can advance
            player.setMediaItem(item, startAtMs.coerceAtLeast(0L))
            player.prepare()
            player.playWhenReady = autoPlay
            _current.value = song
            if (!autoPlay) _position.value = startAtMs
            _buffering.value = null
            startPlaybackService()

            // Warm the next track so skipping forward is instant.
            val q = _streamQueue.value
            q.getOrNull(streamIndex + 1)?.let { nxt ->
                if (nxt.directUrl == null) Resolver.prefetch(nxt.vid)
            }
        }
    }

    /** Endless radio: keep the online queue topped up instead of stopping. */
    private val _radioMode = MutableStateFlow(true)
    val radioMode: StateFlow<Boolean> = _radioMode
    fun setRadioMode(on: Boolean) { _radioMode.value = on }

    private var extending = false
    /** Changes with every new station, so songs found for the last one never land in this one. */
    private var station = 0

    /** The AI picks what fits your taste; plain search is the safety net. */
    var aiForRadio: AiCore? = null

    internal fun extendRadioForCast() = extendRadio()

    private fun extendRadio() {
        if (extending || !_radioMode.value) return
        extending = true
        val seed = reseed ?: currentStreamResult
        reseed = null
        val muted = sessionMuted.toSet()
        val forStation = station
        scope.launch {
            val more = withContext(Dispatchers.IO) {
                val owned = runCatching { ForYou.Owned(library) }.getOrNull()
                runCatching {
                    val played = _streamQueue.value.map { it.vid }.toSet()
                    aiForRadio?.let { ai ->
                        val smart = AiBrain.radioPicks(seed, library, ai, played)
                        if (smart.isNotEmpty()) return@runCatching smart
                    }
                    val queries = buildList {
                        seed?.artist?.takeIf { it.isNotBlank() }?.let { add(it) }
                        seed?.title?.split(" ")?.take(3)?.joinToString(" ")?.let { add(it) }
                    }.ifEmpty { listOf("top songs") }
                    queries.flatMap { SearchEngine.search(it, budgetSec = 10) }
                        .filter { it.vid.isNotBlank() && it.vid !in played }
                        .distinctBy { it.vid }
                        .shuffled()
                        .take(10)
                }.getOrDefault(emptyList())
                    .filter { owned == null || !owned.has(it) }      // never suggest songs you already have
                    .filter { TasteModel.artistKey(it.artist) !in muted }
                    .let { found ->
                        // learned taste: drop what you keep skipping, favour what you finish and replay
                        runCatching {
                            TasteModel.rerank(found, TasteStore.profile(), TasteStore.partNow(), java.util.Random(),
                                jitter = 1.5, title = { it.title }, artist = { it.artist })
                        }.getOrDefault(found)
                    }
            }
            if (more.isNotEmpty() && forStation == station) {
                // endless radio must not grow the queue (and memory) without bound
                var merged = _streamQueue.value + more
                if (merged.size > 200) {
                    val drop = merged.size - 200
                    merged = merged.drop(drop)
                    streamIndex = (streamIndex - drop).coerceAtLeast(0)
                }
                _streamQueue.value = merged
            }
            extending = false
        }
    }

    /** Advance inside the online queue (called on track end and by next()). */
    private fun streamNext(step: Int = 1): Boolean {
        val q = _streamQueue.value
        if (!_streaming.value || q.isEmpty()) return false

        // repeat lives in streamStep, because the player only holds one streamed item
        val next = streamIndex + step
        val d = PlaybackRules.streamStep(streamIndex, step, q.size, _repeat.value, _radioMode.value)
        val movesOn = d !is PlaybackRules.Step.Play || d.index == next      // not a repeat
        // Near the end of the queue? Fetch more so the music never stops.
        if (movesOn && PlaybackRules.shouldExtendRadio(next, step, q.size)) extendRadio()
        when (d) {
            PlaybackRules.Step.Stop -> return false
            is PlaybackRules.Step.WaitForRadio -> {
                // the extension is still loading — wait briefly, then try once more
                val gen = streamGen
                scope.launch {
                    delay(2500)
                    val q2 = _streamQueue.value
                    if (gen == streamGen && d.index in q2.indices) { streamIndex = d.index; startStream(q2[d.index], byItself = true) }
                }
                return true
            }
            is PlaybackRules.Step.Play -> { streamIndex = d.index; startStream(q[d.index], byItself = true) }
        }
        return true
    }

    /** Jump to a specific entry of the online queue (Up Next list). */
    fun playOnlineAt(index: Int) {
        val q = _streamQueue.value
        if (index !in q.indices) return
        endMix()
        streamIndex = index
        if (casting) {
            if (cast?.jumpTo(streamIdOf(q[index])) != true) cast?.reload(0L, true)
            return
        }
        startStream(q[index])
    }

    fun removeFromStreamQueue(index: Int) {
        val q = _streamQueue.value.toMutableList()
        if (index !in q.indices || index == streamIndex) return
        if (casting) cast?.remove(streamIdOf(q[index]))
        q.removeAt(index)
        if (index < streamIndex) streamIndex--
        _streamQueue.value = q
    }

    /** Index of the track playing inside [streamQueue], for the Up Next list. */
    fun currentStreamIndex(): Int = streamIndex

    /** Keep what you are listening to: queues the same track as a normal download. */
    fun saveCurrentStream(downloads: DownloadCenter, force: Boolean = false): Boolean {
        val r = currentStreamResult ?: return false
        downloads.enqueue(r, force = force)
        return true
    }

    // ------------------------------------------------------------- resume

    private var savedLocal = java.lang.ref.WeakReference<List<Song>>(null)
    private var savedOnline: List<SearchResult>? = null
    private val sessionPrefs = ctx.getSharedPreferences("asmusic_session", android.content.Context.MODE_PRIVATE)

    /**
     * Remembers the local queue, the track and the position, so the next launch opens
     * where you stopped (paused, not playing). An online queue is kept too, as names and
     * ids: links expire, so the song is looked up again when you press play.
     */
    fun saveSession() = runCatching {
        if (_streaming.value) {
            val q = _streamQueue.value
            val r = currentStreamResult ?: return@runCatching
            if (player.mediaItemCount == 0) return@runCatching      // brought back, not started yet: nothing new
            val live = player.duration <= 0 || player.currentMediaItem?.mediaId != streamIdOf(r)
            sessionPrefs.edit().apply {
                if (savedOnline !== q || !sessionPrefs.contains("online")) {
                    putString("online", OnlineQueue.write(q, streamIndex))
                    savedOnline = q
                }
                putString("online_now", OnlineQueue.key(r))
                putLong("pos", if (live) 0L else player.currentPosition.coerceAtLeast(0L))
            }.apply()
            return@runCatching
        }
        savedOnline = null
        val q = _queue.value
        val cur = _current.value ?: return@runCatching
        if (q.isEmpty() || cur.id.startsWith("stream:")) return@runCatching
        val editor = sessionPrefs.edit()
        val changed = savedLocal.get() !== q || !sessionPrefs.contains("ids")
        if (changed) editor.putString("ids", q.joinToString("\n") { it.id })
        editor
            .putString("current", cur.id)
            .remove("online").remove("online_now")
            .putLong("pos", player.currentPosition.coerceAtLeast(0L))
            .apply()
        if (changed) savedLocal = java.lang.ref.WeakReference(q)
    }

    /** Loads the saved session paused. Does nothing if something is already playing. */
    fun restoreSession() = runCatching {
        if (_current.value != null) return@runCatching
        val online = OnlineQueue.read(sessionPrefs.getString("online", null))
        if (online.isNotEmpty()) {
            val now = sessionPrefs.getString("online_now", null)
            streamIndex = online.indexOfFirst { OnlineQueue.key(it) == now }.coerceAtLeast(0)
            val r = online[streamIndex]
            val song = Song(id = streamIdOf(r), title = r.title, artist = r.artist, path = "", artworkUrl = r.thumbnail)
            streamSongs[song.id] = song
            _streaming.value = true
            _streamQueue.value = online
            currentStreamResult = r
            _current.value = song
            _position.value = sessionPrefs.getLong("pos", 0L)
            _duration.value = r.durationSec * 1000L
            Artwork.ensure(song)
            CrashLog.note("restored online queue at ${r.title} · ${_position.value / 1000}s")
            return@runCatching
        }
        val ids = sessionPrefs.getString("ids", null)?.split('\n')?.filter { it.isNotBlank() } ?: return@runCatching
        val songs = ids.mapNotNull { library.song(it) }
        if (songs.isEmpty()) return@runCatching
        val curId = sessionPrefs.getString("current", null)
        val index = songs.indexOfFirst { it.id == curId }.coerceAtLeast(0)
        val pos = sessionPrefs.getLong("pos", 0L)
        _streaming.value = false
        _queue.value = songs
        CarText.of(songs[index].title, songs[index].artist)
        player.setMediaItems(songs.map(::itemFor), index, pos)
        player.prepare()
        player.playWhenReady = false
        _current.value = songs[index]
        _position.value = pos
        CrashLog.note("restored last session at ${songs[index].title} · ${pos / 1000}s")
    }

    /**
     * Cover for the notification, lock screen and Bluetooth displays: the cached cover
     * file when there is one (most downloads), otherwise the web thumbnail. Before, only
     * the web URL was passed, so downloaded songs showed no cover there.
     */
    private fun coverUri(s: Song): Uri? {
        // a content:// address: the lock screen and the car run outside the app and can't open its files
        if (Artwork.file(s.id).exists()) return CarArt.song(ctx, s)
        return s.artworkUrl?.let { Uri.parse(it) }
    }

    private fun itemFor(s: Song): MediaItem {
        // what the car, the notification and Bluetooth displays write: no "official video", no name twice
        val line = CarText.ready(s.title, s.artist)
        val b = MediaItem.Builder()
            .setMediaId(s.id)
            .setUri(Uri.fromFile(File(s.path)))
            // without a type the player decodes every address to guess one, on the main thread:
            // seconds of freeze when a queue has thousands of songs. It still reads the real format itself.
            .setMimeType("audio/x-unknown")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(line.title)
                    .setArtist(line.artist)
                    .setArtworkUri(coverUri(s))
                    .build()
            )
        // Audio editor: trimmed start/end points play without touching the file.
        AudioEdit.get(s.id)?.takeIf { it.trimmed }?.let { e ->
            val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(e.startMs)
            if (e.endMs > e.startMs) clip.setEndPositionMs(e.endMs)
            b.setClippingConfiguration(clip.build())
        }
        return b.build()
    }

    /** Re-applies a song's trim right away if it is the one playing. */
    fun refreshEdits(song: Song) {
        if (_streaming.value) return
        val idx = _queue.value.indexOfFirst { it.id == song.id }
        if (idx < 0 || idx >= player.mediaItemCount) return
        val wasCurrent = player.currentMediaItemIndex == idx
        val pos = player.currentPosition
        player.replaceMediaItem(idx, itemFor(song))
        if (wasCurrent) {
            val e = AudioEdit.get(song.id)
            player.seekTo(idx, if (e?.trimmed == true) 0L else pos)
        }
        ReplayGain.forget()
        if (_current.value?.id == song.id) refreshTrackSound()
    }

    /** Puts a song right after the one playing (the old "Play next" added it at the end). */
    fun playNext(song: Song) {
        if (_streaming.value || _current.value == null) { play(listOf(song), 0); return }
        val at = (player.currentMediaItemIndex + 1).coerceIn(0, player.mediaItemCount)
        val q = _queue.value.toMutableList()
        q.add(at.coerceAtMost(q.size), song)
        _queue.value = q
        player.addMediaItem(at, itemFor(song))
        if (casting) cast?.insertNext(song)
    }

    /** [song] goes on without a break when it is the one playing; [next] replaces what came after it. */
    fun playAfterThis(song: Song, next: List<Song>) {
        val here = player.currentMediaItem?.mediaId
        if (_streaming.value || casting || here != song.id || player.mediaItemCount == 0) { play(listOf(song) + next, 0); return }
        endMix()
        val at = player.currentMediaItemIndex
        if (at + 1 < player.mediaItemCount) player.removeMediaItems(at + 1, player.mediaItemCount)
        if (at > 0) player.removeMediaItems(0, at)
        player.addMediaItems(next.map(::itemFor))
        _queue.value = listOf(song) + next
        if (!player.isPlaying) toggle()
    }

    fun play(songs: List<Song>, startIndex: Int) {
        endMix()
        // another song of the list that is in the player already: go to it, don't load the whole list again
        val loaded = !_streaming.value && songs.isNotEmpty() && player.mediaItemCount == songs.size && _queue.value == songs
        dropStreamJob()
        _streaming.value = false
        currentStreamResult = null
        _streamQueue.value = emptyList()
        streamSongs.clear()
        applyRepeatToPlayer()               // back to the user's real repeat setting
        ensureMediaSession()
        if (songs.isEmpty()) return
        if (!loaded) _queue.value = songs.toList()
        val at = startIndex.coerceIn(0, songs.lastIndex)
        // the names of the first songs now, the rest of a long queue came from the background
        songs.subList(at, minOf(at + 30, songs.size)).forEach { CarText.of(it.title, it.artist) }
        if (loaded) player.seekTo(at, 0L) else player.setMediaItems(songs.map(::itemFor), at, 0L)
        player.prepare()
        player.playWhenReady = true
        _current.value = songs[startIndex.coerceIn(0, songs.lastIndex)]
        if (casting) { player.playWhenReady = false; cast?.reload(0L, true); return }
        startPlaybackService()
    }

    fun playSong(song: Song, inList: List<Song>) {
        val idx = inList.indexOfFirst { it.id == song.id }
        play(inList, if (idx >= 0) idx else 0)
    }

    /** The car's Bluetooth connected: pick up where you left off, or shuffle everything. */
    fun resumeForCar() {
        if (player.isPlaying) return
        restoreSession()
        if (_current.value == null) {
            val all = library.songs.value
            if (all.isEmpty()) return
            play(all.shuffled(), 0)
            return
        }
        toggle()
    }

    /** Pause whatever the state is, also while the phone is holding the sound back for a moment. */
    fun pause() { pauseOutput() }

    fun resume() { if (!_isPlaying.value) toggle() }

    fun toggle() {
        cancelInterruption()
        if (casting) { cast?.toggle(); return }
        if (player.isPlaying) player.pause()
        else if (_streaming.value && player.mediaItemCount == 0) {
            // an online queue from last time: find the song again and go on from the same second
            if (streamJob?.isActive == true) return
            ensureMediaSession()
            currentStreamResult?.let { startStream(it, startAtMs = _position.value) }
        } else {
            // after the idle release nothing is bound: without this the song played with
            // no notification and Android killed it a minute later
            ensureMediaSession()
            // after a playback error the player sits idle and play() alone does nothing;
            // at the end of the queue it would also stay silent
            if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) player.prepare()
            if (player.playbackState == Player.STATE_ENDED && !_streaming.value && player.mediaItemCount > 0) player.seekTo(0, 0L)
            player.play()
            startPlaybackService()
        }
    }

    fun next() {
        if (casting) { cast?.next(); return }
        endMix()
        if (_streaming.value && streamNext(1)) return
        player.seekToNextMediaItem()
        // after a damaged file the player rests, and moving on alone stays silent
        if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) player.prepare()
    }

    fun previous() {
        if (casting) { cast?.previous(); return }
        endMix()
        if (_streaming.value) {
            if (PlaybackRules.previousGoesBack(player.currentPosition) && streamNext(-1)) return
            player.seekTo(0)                 // first track (or mid-song): restart it
            return
        }
        if (player.currentPosition > 4000) player.seekTo(0) else player.seekToPreviousMediaItem()
    }

    fun seekTo(ms: Long) {
        if (casting) { cast?.seekTo(ms); _position.value = ms; return }
        if (mixing) endMix()
        player.seekTo(ms)
        _position.value = ms
    }

    // ------------------------------------------------- one part, over and over
    //
    // For learning a verse or a solo by ear: a start, an end, and the song stays between them.

    /** The part being repeated; [Part.end] is 0 while only its start is set. */
    data class Part(val start: Long, val end: Long = 0L)

    private val _part = MutableStateFlow<Part?>(null)
    val part: StateFlow<Part?> = _part
    private var partJob: kotlinx.coroutines.Job? = null
    private var partSong: String? = null

    /** False when it can't be done now (on the TV, nothing playing). */
    fun partStart(): Boolean {
        if (casting || _current.value == null || player.duration <= 0) return false
        endMix()
        partJob?.cancel()
        partSong = _current.value?.id
        _part.value = Part(player.currentPosition.coerceAtLeast(0L))
        return true
    }

    /** Ends the part here and starts repeating it. False when no part was started or it is too short. */
    fun partEnd(): Boolean {
        val p = _part.value ?: return false
        val (a, b) = PlaybackRules.part(p.start, player.currentPosition, player.duration) ?: return false
        _part.value = Part(a, b)
        partJob?.cancel()
        partJob = scope.launch {
            player.seekTo(a)
            while (true) {
                val at = player.currentPosition
                if (at >= b) { player.seekTo(a); _position.value = a; delay(200); continue }
                // jumped back or forward inside the song by hand: it still comes round at the end
                delay(PlaybackRules.partWaitMs(at, b, _speed.value))
            }
        }
        return true
    }

    fun partOff() { partJob?.cancel(); partJob = null; partSong = null; _part.value = null }

    /** Ten seconds (or [byMs]) forward or back inside the song. */
    fun jumpBy(byMs: Long) = seekTo(PlaybackRules.jumpTo(_position.value, _duration.value, byMs))

    /** Title and singer of the song that comes next, or null when none is known. Main thread. */
    fun nextUp(): Pair<String, String>? {
        if (_streaming.value) {
            val q = _streamQueue.value
            val i = PlaybackRules.streamUpNext(streamIndex, q.size, _repeat.value, _radioMode.value) ?: return null
            return q.getOrNull(i)?.let { it.title to it.artist }
        }
        // the player knows its own shuffled order
        if (casting || _repeat.value == RepeatMode.ONE) return null
        val i = player.nextMediaItemIndex
        if (i < 0 || i == player.currentMediaItemIndex) return null
        return _queue.value.getOrNull(i)?.let { it.title to it.artist }
    }

    fun setShuffle(on: Boolean) { if (_shuffle.value != on) toggleShuffle() }

    fun toggleShuffle() {
        _shuffle.value = !_shuffle.value
        player.shuffleModeEnabled = _shuffle.value
        com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(ctx)

        // Streaming keeps its queue outside the player, so shuffling has to happen here.
        if (_streaming.value && _shuffle.value) {
            val q = _streamQueue.value
            if (q.size > 2) {
                val current = q.getOrNull(streamIndex)
                val rest = q.filterIndexed { i, _ -> i != streamIndex }.shuffled()
                _streamQueue.value = (listOfNotNull(current) + rest)
                streamIndex = 0
            }
        }
        if (casting) cast?.reload(_position.value, _isPlaying.value)
    }

    fun cycleRepeat() = setRepeat(
        when (_repeat.value) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
    )

    fun setRepeat(mode: RepeatMode) {
        _repeat.value = mode
        applyRepeatToPlayer()
        cast?.takeIf { casting }?.setRepeat(_repeat.value)
        com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(ctx)
    }

    /**
     * While streaming, ExoPlayer holds a **single** item, so REPEAT_ALL or REPEAT_ONE
     * would loop that one track and `STATE_ENDED` would never fire — the online station
     * could never advance. Repeat is therefore forced OFF on the player during streaming
     * and honoured by [streamNext] instead; local playback keeps the native behaviour.
     */
    private fun applyRepeatToPlayer() {
        player.repeatMode = if (_streaming.value) Player.REPEAT_MODE_OFF
        else when (_repeat.value) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
    }

    /** Same 1.0 -> 1.25 -> 1.5 -> 2.0 -> 0.75 cycle as `cyclePlaybackRate()`. */
    fun cycleSpeed() {
        val next = when (_speed.value) {
            1.0f -> 1.25f
            1.25f -> 1.5f
            1.5f -> 2.0f
            2.0f -> 0.75f
            else -> 1.0f
        }
        setSpeed(next)
    }

    fun setSpeed(v: Float) {
        val to = v.coerceIn(0.5f, 2f)
        _speed.value = to
        player.setPlaybackSpeed(to)
        if (casting) cast?.setSpeed(to)
    }

    private val _key = MutableStateFlow(0)
    /** Semitones the song is moved up or down, for somebody who plays or sings along. Back to 0 with the next song. */
    val key: StateFlow<Int> = _key

    fun setKey(semitones: Int) {
        val to = semitones.coerceIn(-6, 6)
        _key.value = to
        if (mixing) endMix()
        player.playbackParameters = androidx.media3.common.PlaybackParameters(_speed.value, Math.pow(2.0, to / 12.0).toFloat())
    }

    /** Jump straight to a position in the current (local) queue. */
    fun jumpTo(index: Int) {
        if (index !in _queue.value.indices) return
        if (casting) {
            if (cast?.jumpTo(_queue.value[index].id) != true) {
                runCatching { player.seekTo(index, 0L) }
                cast?.reload(0L, true)
            }
            return
        }
        endMix()
        runCatching {
            player.seekTo(index, 0L)
            player.playWhenReady = true
        }
    }

    fun removeFromQueue(index: Int) {
        val q = _queue.value.toMutableList()
        if (index !in q.indices) return
        if (index == player.currentMediaItemIndex) return   // never yank the playing track
        if (casting) cast?.remove(q[index].id)
        q.removeAt(index)
        runCatching { player.removeMediaItem(index) }
        _queue.value = q
    }

    fun moveInQueue(from: Int, to: Int) {
        val q = _queue.value.toMutableList()
        if (from !in q.indices || to !in q.indices) return
        if (casting && from != to) cast?.move(q[from].id, q[to].id)
        q.add(to, q.removeAt(from))
        runCatching { player.moveMediaItem(from, to) }
        _queue.value = q
    }

    fun currentQueueIndex(): Int = runCatching { player.currentMediaItemIndex }.getOrDefault(0)

    /** Stop when the current song finishes, instead of after N minutes. */
    fun sleepAtEndOfTrack() {
        sleepJob?.cancel()
        fadeSeconds = null
        applyVolumeCurve()
        _sleepLeft.value = 1
        sleepJob = timerScope.launch {
            // one wake just before the end instead of every 500 ms for the whole song
            // (while casting, the TV's position is mirrored, so check at least every 2 s)
            while (if (casting) _isPlaying.value else player.isPlaying) {
                val pos = if (casting) _position.value else player.currentPosition
                val dur = if (casting) _duration.value else player.duration
                val wait = PlaybackRules.endOfTrackWaitMs(pos, dur)
                if (wait == 0L) break
                kotlinx.coroutines.delay(if (casting) wait.coerceAtMost(2000L) else wait)
            }
            pauseOutput()
            fadeSeconds = null
            _sleepLeft.value = 0
            applyVolumeCurve()
        }
    }

    fun addToQueue(song: Song) {
        _queue.value = _queue.value + song
        player.addMediaItem(itemFor(song))
        if (casting) cast?.append(song)
    }

    fun stopAndClear() {
        cancelInterruption()
        if (casting) cast?.stopPlayback()
        dropStreamJob()
        player.stop()
        player.clearMediaItems()
        _streaming.value = false
        currentStreamResult = null
        _streamQueue.value = emptyList()
        _current.value = null
        _queue.value = emptyList()
    }

    // -------------------------------------------------------------- casting
    //
    // CastLink (Chromecast / Cast speakers) takes over the output; the queue stays here.

    /** Set once the Cast SDK is up; null on phones without Google Play services. */
    var cast: CastLink? = null

    val casting: Boolean get() = cast?.active == true

    private fun pauseOutput() {
        cancelInterruption()
        if (casting) cast?.pause() else player.pause()
    }

    /** What is queued on the phone right now, for handing to the TV. */
    data class CastSnapshot(
        val streaming: Boolean,
        val songs: List<Song>,
        val results: List<SearchResult>,
        val index: Int,
        val positionMs: Long,
        val playing: Boolean,
        val repeat: RepeatMode,
        val shuffle: Boolean
    ) {
        val hasSomething: Boolean get() = if (streaming) results.isNotEmpty() else songs.isNotEmpty()
    }

    fun castSnapshot(): CastSnapshot {
        val streaming = _streaming.value
        val pos: Long
        val playing: Boolean
        if (casting) {
            pos = _position.value
            playing = _isPlaying.value
        } else if (streaming) {
            val cur = _streamQueue.value.getOrNull(streamIndex)
            pos = if (cur != null && player.currentMediaItem?.mediaId == streamIdOf(cur)) player.currentPosition else 0L
            playing = player.playWhenReady || streamJob?.isActive == true
        } else {
            pos = player.currentPosition
            playing = player.isPlaying
        }
        return CastSnapshot(
            streaming = streaming,
            songs = if (streaming) emptyList() else _queue.value,
            results = if (streaming) _streamQueue.value else emptyList(),
            index = if (streaming) streamIndex else runCatching { player.currentMediaItemIndex }.getOrDefault(0),
            positionMs = pos.coerceAtLeast(0L),
            playing = playing,
            repeat = _repeat.value,
            shuffle = _shuffle.value
        )
    }

    /** The TV took over: silence the phone and drop any half-finished stream resolve. */
    internal fun enterCast() {
        partOff()
        ++streamGen
        streamJob?.cancel()
        _buffering.value = null
        idleJob?.cancel()
        runCatching {
            player.playWhenReady = false
            player.volume = 0f
        }
    }

    /** Follows the TV: what plays, where, and the phone's own place in the queue. */
    internal fun mirrorFromCast(id: String, result: SearchResult?, playing: Boolean, pos: Long, dur: Long) {
        _isPlaying.value = playing
        _position.value = pos
        if (dur > 0) _duration.value = dur
        if (id == _current.value?.id) return
        if (result != null) {
            val song = streamSongs[id] ?: Song(id = id, title = result.title, artist = result.artist, path = "", artworkUrl = result.thumbnail)
                .also { streamSongs[id] = it }
            currentStreamResult = result
            val i = _streamQueue.value.indexOfFirst { streamIdOf(it) == id }
            if (i >= 0) streamIndex = i
            _current.value = song
            Artwork.ensure(song)
        } else {
            val song = library.song(id) ?: return
            val i = _queue.value.indexOfFirst { it.id == id }
            if (i >= 0 && i < player.mediaItemCount && i != player.currentMediaItemIndex) {
                runCatching { player.seekTo(i, 0L) }      // also counts the play, like local playback
            }
            _current.value = song
        }
    }

    /** The TV let go: carry on from the same song and second on the phone, paused. */
    internal fun leaveCast(id: String?, pos: Long) {
        _isPlaying.value = false
        runCatching { player.volume = baseVolume() }
        if (_streaming.value) {
            val q = _streamQueue.value
            val i = q.indexOfFirst { streamIdOf(it) == id }.takeIf { it >= 0 } ?: streamIndex
            val r = q.getOrNull(i) ?: return
            streamIndex = i
            startStream(r, startAtMs = pos, autoPlay = false)
        } else {
            val i = _queue.value.indexOfFirst { it.id == id }
            runCatching {
                if (i >= 0 && i < player.mediaItemCount) player.seekTo(i, pos)
                if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) player.prepare()
            }
            _position.value = pos
            saveSession()
        }
        scheduleIdleRelease()
    }

    // -------------------------------------------------------------- effects

    fun applyAudioSettings() = attachEffects()

    private var effectsSession: Int = C.AUDIO_SESSION_ID_UNSET

    private fun attachEffects() {
        // Gapless is automatic in ExoPlayer for same-format tracks; this trims the
        // silent padding many converted MP3s carry, which is what makes it audible.
        runCatching { player.skipSilenceEnabled = prefs.gapless.value }
        val sessionId = player.audioSessionId
        if (sessionId == C.AUDIO_SESSION_ID_UNSET) return
        // The session id can change between tracks; effects bound to the old one keep
        // running silently, which is why the EQ sometimes "stopped working".
        if (effectsSession != sessionId) {
            runCatching { equalizer?.release() }
            runCatching { loudness?.release() }
            equalizer = null; loudness = null
            runCatching { night?.release() }
            night = null
            effectsSession = sessionId
        }
        runCatching {
            if (equalizer == null) equalizer = Equalizer(0, sessionId).apply { enabled = true }
            val eq = equalizer ?: return@runCatching
            val bands = eq.numberOfBands.toInt()
            val gains = if (prefs.adaptiveEq.value) OutputEq.adapt(prefs.eq.value.gains, soundProfile?.bright, soundProfile?.energy) else prefs.eq.value.gains
            val range = eq.bandLevelRange
            for (b in 0 until bands) {
                val src = if (bands == 1) 0 else b * (gains.size - 1) / (bands - 1)
                val mb = (gains[src] * 100).toShort()
                val clamped = mb.coerceIn(range[0], range[1])
                eq.setBandLevel(b.toShort(), clamped)
            }
        }
        runCatching {
            if (loudness == null) loudness = LoudnessEnhancer(sessionId)
            loudness?.setTargetGain(prefs.loudness.value * 100)
            loudness?.enabled = prefs.loudness.value > 0
        }
        runCatching {
            // from the phone's own speaker the trick for headphones only sounds hollow
            Stage.depth = prefs.spatialDepth.value / 100f
            Stage.set(prefs.spatial.value && MixDeck.headphones(ctx))
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) runCatching {
            if (prefs.nightSound.value && night == null) night = nightEffect(sessionId)
            night?.enabled = prefs.nightSound.value
        }.onFailure { CrashLog.note("night sound: ${it.javaClass.simpleName}") }
    }

    private var night: android.media.audiofx.AudioEffect? = null

    /** Loud parts come down and quiet parts come up, so nobody wakes up and nothing gets lost. */
    @androidx.annotation.RequiresApi(28)
    private fun nightEffect(session: Int): android.media.audiofx.AudioEffect {
        val config = android.media.audiofx.DynamicsProcessing.Config.Builder(
            android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, false, 0, true, 1, false, 0, true
        ).build()
        val fx = android.media.audiofx.DynamicsProcessing(0, session, config)
        // one band over everything: from -34 dB up, four times louder in comes out once louder
        fx.setMbcBandAllChannelsTo(0, android.media.audiofx.DynamicsProcessing.MbcBand(true, 20_000f, 8f, 180f, 4f, -34f, 8f, -80f, 1f, 0f, 9f))
        fx.setLimiterAllChannelsTo(android.media.audiofx.DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -2f, 0f))
        return fx
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { loudness?.release() }
        runCatching { night?.release() }
        endMix()
        runCatching { tail?.release() }
        player.release()
    }
}

/** How long before a blend its second player is prepared. */
private const val MIX_READY_MS = 4000L
/** How early an online blend asks for the next song, so it is heard on time. */
private const val ONLINE_LEAD_MS = 1000L

/** One SimpleCache per process — instantiating it twice on the same folder throws. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private var streamCacheInstance: androidx.media3.datasource.cache.SimpleCache? = null

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Synchronized
private fun streamCache(ctx: Context): androidx.media3.datasource.cache.SimpleCache {
    streamCacheInstance?.let { return it }
    val dir = java.io.File(ctx.cacheDir, "stream-cache")
    val created = androidx.media3.datasource.cache.SimpleCache(
        dir,
        androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(1_500_000_000L),
        androidx.media3.database.StandaloneDatabaseProvider(ctx)
    )
    streamCacheInstance = created
    return created
}
