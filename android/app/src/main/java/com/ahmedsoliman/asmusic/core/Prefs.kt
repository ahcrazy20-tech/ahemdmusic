package com.ahmedsoliman.asmusic.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The Settings tab's storage (iOS kept the same values in UserDefaults). */
class Prefs(ctx: Context) {

    private val p = ctx.getSharedPreferences("asmusic", Context.MODE_PRIVATE)

    private val _lang = MutableStateFlow(p.getString("lang", "ar") ?: "ar")
    /** Interface language: "ar" (Egyptian Arabic, right to left) or "en". */
    val lang: StateFlow<String> = _lang
    fun setLang(v: String) { _lang.value = v; Tr.arabic = v != "en"; p.edit().putString("lang", v).apply() }

    private val _accent = MutableStateFlow(p.getInt("accent", 0))
    val accent: StateFlow<Int> = _accent

    private val _themeMode = MutableStateFlow(p.getString("theme_mode", "DARK") ?: "DARK")
    val themeMode: StateFlow<String> = _themeMode

    private val _dynamicColor = MutableStateFlow(p.getBoolean("dynamic_color", false))
    val dynamicColor: StateFlow<Boolean> = _dynamicColor

    // Recent Discover searches, newest first (one per line in prefs).
    private val _searchHistory = MutableStateFlow(
        (p.getString("search_history", "") ?: "").split('\n').filter { it.isNotBlank() }
    )
    val searchHistory: StateFlow<List<String>> = _searchHistory

    fun addSearch(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        val list = (listOf(t) + _searchHistory.value.filterNot { it.equals(t, ignoreCase = true) }).take(12)
        _searchHistory.value = list
        p.edit().putString("search_history", list.joinToString("\n")).apply()
    }

    fun removeSearch(q: String) {
        val list = _searchHistory.value.filterNot { it == q }
        _searchHistory.value = list
        p.edit().putString("search_history", list.joinToString("\n")).apply()
    }

    fun clearSearchHistory() {
        _searchHistory.value = emptyList()
        p.edit().remove("search_history").apply()
    }

    private val _coverColors = MutableStateFlow(p.getBoolean("cover_colors", false))
    val coverColors: StateFlow<Boolean> = _coverColors
    fun setCoverColors(v: Boolean) { _coverColors.value = v; p.edit().putBoolean("cover_colors", v).apply() }

    fun setThemeMode(v: String) { _themeMode.value = v; p.edit().putString("theme_mode", v).apply() }
    fun setDynamicColor(v: Boolean) { _dynamicColor.value = v; p.edit().putBoolean("dynamic_color", v).apply() }

    private val _eq = MutableStateFlow(EqPreset.from(p.getString("eq", null)))
    val eq: StateFlow<EqPreset> = _eq

    private val _uiScale = MutableStateFlow(p.getFloat("ui_scale", 0.85f))
    /** Interface size: scales icons, touch targets and spacing together. */
    val uiScale: StateFlow<Float> = _uiScale
    fun setUiScale(v: Float) { _uiScale.value = v; p.edit().putFloat("ui_scale", v).apply() }

    private val _textScale = MutableStateFlow(p.getFloat("text_scale", 0.92f))
    val textScale: StateFlow<Float> = _textScale
    fun setTextScale(v: Float) { _textScale.value = v; p.edit().putFloat("text_scale", v).apply() }

    private val _cloudEars = MutableStateFlow(p.getBoolean("cloud_ears", true))
    /** Talking to Tarab is heard by Google's speech model (needs the Gemini key), not by the phone's own service. */
    val cloudEars: StateFlow<Boolean> = _cloudEars
    fun setCloudEars(v: Boolean) { _cloudEars.value = v; p.edit().putBoolean("cloud_ears", v).apply() }

    private val _nightOnly = MutableStateFlow(p.getBoolean("night_only", false))
    /** Downloads wait for the night window (1–7 AM). */
    val nightOnly: StateFlow<Boolean> = _nightOnly
    fun setNightOnly(v: Boolean) { _nightOnly.value = v; p.edit().putBoolean("night_only", v).apply() }

    private val _saver = MutableStateFlow(p.getBoolean("saver", false))
    /** Battery saver: no animated background, fewer download streams. */
    val saver: StateFlow<Boolean> = _saver
    fun setSaver(v: Boolean) {
        _saver.value = v; p.edit().putBoolean("saver", v).apply()
        if (v) setAnimBg(false)
    }

    private val _animBg = MutableStateFlow(p.getBoolean("anim_bg", false))
    val animBg: StateFlow<Boolean> = _animBg
    fun setAnimBg(v: Boolean) { _animBg.value = v; p.edit().putBoolean("anim_bg", v).apply() }

    val adaptiveEq = MutableStateFlow(p.getBoolean("adaptive_eq", false))
    fun setAdaptiveEq(on: Boolean) { adaptiveEq.value = on; p.edit().putBoolean("adaptive_eq", on).apply() }
    val spatialDepth = MutableStateFlow(p.getInt("spatial_depth", 100).coerceIn(0,100))
    fun setSpatialDepth(percent: Int) {
        spatialDepth.value = percent.coerceIn(0,100)
        p.edit().putInt("spatial_depth", spatialDepth.value).apply()
    }
    fun devicePreset(address: String) = p.getString("output_eq_$address", "").orEmpty()
    fun saveDevicePreset(address: String, preset: String) {
        p.edit().putString("output_eq_$address", preset).apply()
    }
    private val _btEq = MutableStateFlow(p.getString("bt_eq", "") ?: "")
    /** Preset applied automatically while Bluetooth headphones are connected ("" = off). */
    val btEq: StateFlow<String> = _btEq
    fun setBtEq(v: String) { _btEq.value = v; p.edit().putString("bt_eq", v).apply() }

    private val _carEq = MutableStateFlow(p.getString("car_eq", "") ?: "")
    /** Preset for the car's Bluetooth ("" = use the Bluetooth preset). */
    val carEq: StateFlow<String> = _carEq
    fun setCarEq(v: String) { _carEq.value = v; p.edit().putString("car_eq", v).apply() }

    private val _wiredEq = MutableStateFlow(p.getString("wired_eq", "") ?: "")
    /** Preset for wired / USB-C headphones ("" = off). */
    val wiredEq: StateFlow<String> = _wiredEq
    fun setWiredEq(v: String) { _wiredEq.value = v; p.edit().putString("wired_eq", v).apply() }

    /** The user's own main preset while an output preset has replaced it (survives a restart). */
    var eqBefore: String
        get() = p.getString("eq_before", "") ?: ""
        set(v) { p.edit().putString("eq_before", v).apply() }

    private val _autoKeep = MutableStateFlow(p.getBoolean("auto_keep", false))
    /** Download a song by itself after it was streamed [autoKeepPlays] times. */
    val autoKeep: StateFlow<Boolean> = _autoKeep
    fun setAutoKeep(v: Boolean) { _autoKeep.value = v; p.edit().putBoolean("auto_keep", v).apply() }

    private val _autoKeepPlays = MutableStateFlow(p.getInt("auto_keep_plays", 3).coerceIn(2, 10))
    val autoKeepPlays: StateFlow<Int> = _autoKeepPlays
    fun setAutoKeepPlays(v: Int) { _autoKeepPlays.value = v.coerceIn(2, 10); p.edit().putInt("auto_keep_plays", v.coerceIn(2, 10)).apply() }

    private val _loudness = MutableStateFlow(p.getInt("loudness", 0))   // 0..10 dB
    val loudness: StateFlow<Int> = _loudness

    private val _spatial = MutableStateFlow(p.getBoolean("spatial", false))
    val spatial: StateFlow<Boolean> = _spatial

    private val _sort = MutableStateFlow(
        runCatching { SortMode.valueOf(p.getString("sort", SortMode.TITLE.name)!!) }.getOrDefault(SortMode.TITLE)
    )
    val sort: StateFlow<SortMode> = _sort

    private val _chunks = MutableStateFlow(p.getInt("chunks", 0))   // 0 = auto by network
    val chunks: StateFlow<Int> = _chunks

    private val _quality = MutableStateFlow(p.getInt("quality", 4)) // 0 = best, 4 = 128k
    val quality: StateFlow<Int> = _quality

    fun setChunks(v: Int) { _chunks.value = v; p.edit().putInt("chunks", v).apply() }
    fun setQuality(v: Int) { _quality.value = v; p.edit().putInt("quality", v).apply() }

    private val _crossfade = MutableStateFlow(p.getInt("crossfade", 0))    // seconds, 0 = off
    val crossfade: StateFlow<Int> = _crossfade

    private val _smartMix = MutableStateFlow(p.getBoolean("smart_mix", false))
    /** Blend songs at the point where each one really ends, instead of a fixed time. */
    val smartMix: StateFlow<Boolean> = _smartMix
    private val _skipIntro = MutableStateFlow(p.getBoolean("skip_intro", false))
    /** Start a song where the singer comes in, when its parts are known ([SongParts]). */
    val skipIntro: StateFlow<Boolean> = _skipIntro
    fun setSkipIntro(v: Boolean) { _skipIntro.value = v; p.edit().putBoolean("skip_intro", v).apply() }
    fun setSmartMix(v: Boolean) { _smartMix.value = v; p.edit().putBoolean("smart_mix", v).apply() }

    private val _nightSound = MutableStateFlow(p.getBoolean("night_sound", false))
    /** Quiet and loud parts brought closer together. Android 9 and newer. */
    val nightSound: StateFlow<Boolean> = _nightSound
    fun setNightSound(v: Boolean) { _nightSound.value = v; p.edit().putBoolean("night_sound", v).apply() }

    private val _gapless = MutableStateFlow(p.getBoolean("gapless", true))
    val gapless: StateFlow<Boolean> = _gapless

    private val _replayGain = MutableStateFlow(p.getBoolean("replay_gain", true))
    val replayGain: StateFlow<Boolean> = _replayGain

    fun setCrossfade(v: Int) { _crossfade.value = v; p.edit().putInt("crossfade", v).apply() }
    fun setGapless(v: Boolean) { _gapless.value = v; p.edit().putBoolean("gapless", v).apply() }
    fun setReplayGain(v: Boolean) { _replayGain.value = v; p.edit().putBoolean("replay_gain", v).apply() }

    private val _wifiOnly = MutableStateFlow(p.getBoolean("wifi_only", false))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly

    private val _autoTag = MutableStateFlow(p.getBoolean("auto_tag", true))
    val autoTag: StateFlow<Boolean> = _autoTag

    fun setWifiOnly(v: Boolean) { _wifiOnly.value = v; p.edit().putBoolean("wifi_only", v).apply() }
    fun setAutoTag(v: Boolean) { _autoTag.value = v; p.edit().putBoolean("auto_tag", v).apply() }

    private val _resumeAfterCall = MutableStateFlow(p.getBoolean("resume_after_call", true))
    val resumeAfterCall: StateFlow<Boolean> = _resumeAfterCall

    fun setResumeAfterCall(v: Boolean) {
        _resumeAfterCall.value = v; p.edit().putBoolean("resume_after_call", v).apply()
    }

    private val _auddToken = MutableStateFlow(p.getString("audd_token", "") ?: "")
    val auddToken: StateFlow<String> = _auddToken

    fun setAuddToken(v: String) { _auddToken.value = v.trim(); p.edit().putString("audd_token", v.trim()).apply() }

    private val _skipExisting = MutableStateFlow(p.getBoolean("skip_existing", true))
    val skipExisting: StateFlow<Boolean> = _skipExisting

    fun setSkipExisting(v: Boolean) { _skipExisting.value = v; p.edit().putBoolean("skip_existing", v).apply() }

    private val _releaseSessionWhenIdle = MutableStateFlow(p.getBoolean("release_idle", true))
    val releaseSessionWhenIdle: StateFlow<Boolean> = _releaseSessionWhenIdle

    fun setReleaseSessionWhenIdle(v: Boolean) {
        _releaseSessionWhenIdle.value = v; p.edit().putBoolean("release_idle", v).apply()
    }

    /** Swiping Tarab away from recent apps stops the music and closes everything. */
    private val _stopOnSwipe = MutableStateFlow(p.getBoolean("stop_on_swipe", false))
    val stopOnSwipe: StateFlow<Boolean> = _stopOnSwipe

    fun setStopOnSwipe(v: Boolean) {
        _stopOnSwipe.value = v; p.edit().putBoolean("stop_on_swipe", v).apply()
    }

    private val _customServer = MutableStateFlow(p.getString("custom_server", "") ?: "")
    val customServer: StateFlow<String> = _customServer

    private val _cobaltUrl = MutableStateFlow(p.getString("cobalt_url", "") ?: "")
    val cobaltUrl: StateFlow<String> = _cobaltUrl

    private val _cobaltKey = MutableStateFlow(p.getString("cobalt_key", "") ?: "")
    val cobaltKey: StateFlow<String> = _cobaltKey

    fun setCobalt(url: String, key: String) {
        _cobaltUrl.value = url.trim(); _cobaltKey.value = key.trim()
        p.edit().putString("cobalt_url", url.trim()).putString("cobalt_key", key.trim()).apply()
    }

    fun setCustomServer(v: String) {
        _customServer.value = v.trim()
        p.edit().putString("custom_server", v.trim()).apply()
    }

    fun setAccent(i: Int) { _accent.value = i; p.edit().putInt("accent", i).apply() }
    fun setEq(e: EqPreset) { _eq.value = e; p.edit().putString("eq", e.name).apply() }
    fun setLoudness(v: Int) { _loudness.value = v; p.edit().putInt("loudness", v).apply() }
    fun setSpatial(b: Boolean) { _spatial.value = b; p.edit().putBoolean("spatial", b).apply() }
    fun setSort(s: SortMode) { _sort.value = s; p.edit().putString("sort", s.name).apply() }
}
