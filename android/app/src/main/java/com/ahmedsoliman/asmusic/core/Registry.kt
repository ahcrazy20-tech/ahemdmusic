package com.ahmedsoliman.asmusic.core

import android.content.Context
import org.json.JSONArray

/**
 * Port of `RegistryStore` (ExtractorKit.swift): bundled mirror lists that can be
 * overlaid — at most once per 24h — by the same `backend-registry.json` the iOS
 * app reads, so dead mirrors can be fixed without shipping a new APK.
 */
object Registry {

    private const val REMOTE =
        "https://raw.githubusercontent.com/ahcrazy20-tech/ahemdmusic/main/backend-registry.json"
    private const val PREFS = "asmusic_registry"
    private const val KEY_JSON = "json"
    private const val KEY_AT = "fetched_at"
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    // Live-tested 2026-12-02 (scripts/server_check.py in CI). Order = best first.
    // Most public Piped mirrors are behind YouTube's "confirm you're not a bot" wall
    // right now; they stay listed because they come back, and the app ranks them by
    // what actually works on this phone (Settings → Servers).
    val bundledPiped = listOf(
        "https://api.piped.private.coffee",
        "https://pipedapi.ducks.party",
        "https://pipedapi.reallyaweso.me",
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.in.projectsegfau.lt",
        "https://api.piped.projectsegfau.lt",
        "https://pipedapi.leptons.xyz",
        "https://pipedapi.orangenet.cc"
    )

    val bundledInvidious = listOf(
        "https://yt.chocolatemoo53.com",      // 2026-12-02: 1.5 s, real audio
        "https://invidious.ducks.party",
        "https://invidious.darkness.services",
        "https://invidious.nerdvpn.de",
        "https://inv.nadeko.net",
        "https://invidious.f5.si",
        "https://invidious.materialio.us"
    )

    /** Public cobalt instances that answer without a Turnstile token. */
    val bundledCobalt = listOf(
        "https://api.cobalt.liubquanti.click"   // 2026-12-02: works, ~20 s per song
    )

    @Volatile private var pipedOverride: List<String>? = null
    @Volatile private var invidiousOverride: List<String>? = null
    /**
     * Extra streaming servers that speak the "My server" API (`GET {base}/extract?v=ID`
     * → `{"url": "...", "ext": "m4a"}`). Empty by default; add URLs to
     * `extractServers` in backend-registry.json and every phone picks them up within a
     * day, no new APK needed. They join the "ask everyone at once" race.
     */
    @Volatile private var extractOverride: List<String> = emptyList()
    fun extractServers(): List<String> = extractOverride

    @Volatile private var pipedEnabled = true
    @Volatile private var invidiousEnabled = true

    @Volatile private var cobaltOverride: List<String> = emptyList()

    // Bundled (freshly tested) first, then whatever the remote registry adds, so an
    // old remote list can no longer hide a new working mirror.
    fun piped(): List<String> =
        if (!pipedEnabled) emptyList() else (bundledPiped + (pipedOverride ?: emptyList())).distinct()
    fun invidious(): List<String> =
        if (!invidiousEnabled) emptyList() else (bundledInvidious + (invidiousOverride ?: emptyList())).distinct()
    fun cobalt(): List<String> = (bundledCobalt + cobaltOverride).distinct()

    @Volatile private var geminiOverride: List<String>? = null
    /** Free Gemini models, best first, when the remote file names them (`geminiModels`). */
    fun geminiModels(): List<String>? = geminiOverride

    @Volatile private var groqOverride: List<String>? = null
    /** The same for Groq (`groqModels`). */
    fun groqModels(): List<String>? = groqOverride

    /** Call from a background thread. Silent no-op when offline or rate-limited. */
    fun refreshIfStale(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        p.getString(KEY_JSON, null)?.let { apply(it) }
        val age = System.currentTimeMillis() - p.getLong(KEY_AT, 0L)
        if (age < DAY_MS) return
        val body = Net.getString(REMOTE, 8000) ?: return
        if (apply(body)) p.edit().putString(KEY_JSON, body).putLong(KEY_AT, System.currentTimeMillis()).apply()
    }

    private fun apply(body: String): Boolean = try {
        val j = org.json.JSONObject(body)
        j.optJSONArray("pipedMirrors")?.let { pipedOverride = it.toStringList() }
        j.optJSONArray("invidiousInstances")?.let { invidiousOverride = it.toStringList() }
        j.optJSONArray("cobaltInstances")?.let { cobaltOverride = it.toStringList().take(8) }
        j.optJSONArray("extractServers")?.let { extractOverride = it.toStringList().take(8) }
        j.optJSONArray("geminiModels")?.let { a ->
            geminiOverride = (0 until a.length()).map { a.optString(it) }.filter { it.startsWith("gemini-") }.ifEmpty { null }
        }
        j.optJSONArray("groqModels")?.let { a ->
            groqOverride = (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.ifEmpty { null }
        }
        if (j.has("pipedEnabled")) pipedEnabled = j.optBoolean("pipedEnabled", true)
        if (j.has("invidiousEnabled")) invidiousEnabled = j.optBoolean("invidiousEnabled", true)
        true
    } catch (_: Throwable) {
        false
    }

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).mapNotNull { optString(it, null) }
            .map { it.trim().trimEnd('/') }
            .filter { it.startsWith("https://") }
            .distinct()
}
