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

    // Order matters: these two answered on 2026-09-26, the rest are kept as spares.
    val bundledPiped = listOf(
        "https://api.piped.private.coffee",
        "https://pipedapi.ducks.party",
        "https://pipedapi.kavin.rocks",
        "https://pipedapi-libre.kavin.rocks",
        "https://pipedapi.leptons.xyz",
        "https://pipedapi.adminforge.de",
        "https://api.piped.private.coffee",
        "https://pipedapi.nosebs.ru",
        "https://piped-api.privacy.com.de",
        "https://api.piped.yt",
        "https://pipedapi.drgns.space",
        "https://pipedapi.owo.si",
        "https://pipedapi.ducks.party",
        "https://piped-api.codespace.cz",
        "https://pipedapi.reallyaweso.me",
        "https://pipedapi.darkness.services",
        "https://pipedapi.orangenet.cc"
    )

    val bundledInvidious = listOf(
        "https://invidious.f5.si",
        "https://iv.melmac.space",
        "https://invidious.nerdvpn.de",
        "https://inv.nadeko.net",
        "https://yewtu.be",
        "https://vid.puffyan.us",
        "https://invidious.snopyta.org",
        "https://inv.in.projectsegfau.lt"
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

    fun piped(): List<String> = (pipedOverride ?: bundledPiped).takeIf { pipedEnabled } ?: emptyList()
    fun invidious(): List<String> =
        (invidiousOverride ?: bundledInvidious).takeIf { invidiousEnabled } ?: emptyList()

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
        j.optJSONArray("extractServers")?.let { extractOverride = it.toStringList().take(8) }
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
