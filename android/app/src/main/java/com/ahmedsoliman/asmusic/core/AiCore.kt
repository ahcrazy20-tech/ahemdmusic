package com.ahmedsoliman.asmusic.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class AiProvider(val id: String, val displayName: String, val subtitle: String) {
    ON_DEVICE(
        "onDevice", "On-device only",
        "No key, nothing sent anywhere. Suggestions are computed from your own library."
    ),
    APINEX(
        "apinex", "APInex · many models",
        "One key (sk-apx…) → 20+ cloud models including free tiers. Models rotate automatically."
    ),
    GEMINI(
        "gemini", "Google Gemini",
        "Your own free Google AI Studio key, called directly."
    );

    companion object {
        fun from(id: String?): AiProvider = entries.firstOrNull { it.id == id } ?: ON_DEVICE
    }
}

data class AiModel(val id: String, val label: String, val price: String) {
    val isFree: Boolean get() = price.equals("FREE", true) || id.startsWith("free/")
}

/**
 * Port of AICore.swift + the `GeminiAI` failover chain in SmartKit.swift.
 *
 * One request walks: chosen model → the provider's other models (free first on
 * APInex) → the other provider if it has a key → on-device. A retired model, a
 * 429, a 5xx or an empty reply costs one silent retry; a rejected key (401/403)
 * skips the rest of that provider. Whichever model answers becomes the stored
 * one, so the app heals itself.
 */
class AiCore(ctx: Context) {

    private val p = ctx.getSharedPreferences("asmusic_ai", Context.MODE_PRIVATE)

    private val _provider = MutableStateFlow(AiProvider.from(p.getString("provider", null)))
    val provider: StateFlow<AiProvider> = _provider

    private val _apinexKey = MutableStateFlow(p.getString("apinex_key", "") ?: "")
    val apinexKey: StateFlow<String> = _apinexKey

    private val _geminiKey = MutableStateFlow(p.getString("gemini_key", "") ?: "")
    val geminiKey: StateFlow<String> = _geminiKey

    private val _apinexModel = MutableStateFlow(p.getString("apinex_model", "free/glm-5.3-flash")!!)
    val apinexModel: StateFlow<String> = _apinexModel

    private val _geminiModel = MutableStateFlow(p.getString("gemini_model", "gemini-3.5-flash")!!)
    val geminiModel: StateFlow<String> = _geminiModel

    private val _autoFailover = MutableStateFlow(p.getBoolean("auto_failover", true))
    val autoFailover: StateFlow<Boolean> = _autoFailover

    private val _catalog = MutableStateFlow(BUNDLED_APINEX)
    val catalog: StateFlow<List<AiModel>> = _catalog

    private val _lastStatus = MutableStateFlow("")
    val lastStatus: StateFlow<String> = _lastStatus

    fun setProvider(v: AiProvider) { _provider.value = v; p.edit().putString("provider", v.id).apply() }
    fun setApinexKey(v: String) {
        _apinexKey.value = v.trim()
        p.edit().putString("apinex_key", v.trim()).apply()
        // Pasting a key while on "on-device" switches the provider, like iOS.
        if (v.isNotBlank() && _provider.value == AiProvider.ON_DEVICE) setProvider(AiProvider.APINEX)
    }
    fun setGeminiKey(v: String) {
        _geminiKey.value = v.trim()
        p.edit().putString("gemini_key", v.trim()).apply()
        if (v.isNotBlank() && _provider.value == AiProvider.ON_DEVICE) setProvider(AiProvider.GEMINI)
    }
    fun setApinexModel(v: String) { _apinexModel.value = v; p.edit().putString("apinex_model", v).apply() }
    fun setGeminiModel(v: String) { _geminiModel.value = v; p.edit().putString("gemini_model", v).apply() }
    fun setAutoFailover(v: Boolean) { _autoFailover.value = v; p.edit().putBoolean("auto_failover", v).apply() }

    fun isConfigured(): Boolean = when (_provider.value) {
        AiProvider.ON_DEVICE -> false
        AiProvider.APINEX -> _apinexKey.value.isNotBlank()
        AiProvider.GEMINI -> _geminiKey.value.isNotBlank()
    }

    // ------------------------------------------------------------- the chain

    private data class Attempt(val provider: AiProvider, val model: String, val key: String)

    private fun buildChain(): List<Attempt> {
        val out = ArrayList<Attempt>()
        fun push(pr: AiProvider) {
            when (pr) {
                AiProvider.GEMINI -> {
                    val k = _geminiKey.value
                    if (k.isBlank()) return
                    (listOf(_geminiModel.value) + GEMINI_FALLBACKS).distinct().forEach { m ->
                        if (out.none { it.provider == pr && it.model == m }) out.add(Attempt(pr, m, k))
                    }
                }

                AiProvider.APINEX -> {
                    val k = _apinexKey.value
                    if (k.isBlank()) return
                    val models = (listOf(_apinexModel.value) + _catalog.value.sortedBy { !it.isFree }.map { it.id })
                        .distinct()
                    models.forEach { m ->
                        if (out.none { it.provider == pr && it.model == m }) out.add(Attempt(pr, m, k))
                    }
                }

                AiProvider.ON_DEVICE -> {}
            }
        }
        push(_provider.value)
        if (_autoFailover.value) {
            push(if (_provider.value == AiProvider.GEMINI) AiProvider.APINEX else AiProvider.GEMINI)
        }
        return out.take(8) // same hard cap as iOS
    }

    /** Returns the model reply, or null when everything failed (caller falls back on-device). */
    fun chat(system: String, user: String, temperature: Double = 0.7, maxTokens: Int = 700): String? {
        val chain = if (_autoFailover.value) buildChain() else buildChain().take(1)
        val skipProvider = HashSet<AiProvider>()
        for (a in chain) {
            if (a.provider in skipProvider) continue
            val r = when (a.provider) {
                AiProvider.APINEX -> callApinex(a, system, user, temperature, maxTokens)
                AiProvider.GEMINI -> callGemini(a, system, user, temperature, maxTokens)
                AiProvider.ON_DEVICE -> Outcome(null, false)
            }
            if (r.keyRejected) {
                skipProvider.add(a.provider)   // rotating models can't fix a bad key
                continue
            }
            if (!r.text.isNullOrBlank()) {
                // The model that answered becomes the stored model (self-healing).
                if (a.provider == AiProvider.APINEX && a.model != _apinexModel.value) setApinexModel(a.model)
                if (a.provider == AiProvider.GEMINI && a.model != _geminiModel.value) setGeminiModel(a.model)
                _lastStatus.value = "${a.provider.displayName} · ${a.model}"
                return r.text
            }
        }
        _lastStatus.value = "On-device fallback"
        return null
    }

    private data class Outcome(val text: String?, val keyRejected: Boolean)

    private fun callApinex(a: Attempt, system: String, user: String, temp: Double, maxTokens: Int): Outcome {
        val body = JSONObject()
            .put("model", a.model)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user))
            )
            .put("temperature", temp)
            .put("max_tokens", maxTokens)
            .toString()

        val raw = Net.postRaw(
            "https://api.apinex.bond/v1/chat/completions",
            body,
            timeoutMs = 60000,
            headers = mapOf("Authorization" to "Bearer ${a.key}")
        ) ?: return Outcome(null, false)

        if (raw.contains("\"invalid_api_key\"") || raw.contains("Incorrect API key") ||
            raw.contains("\"code\":401") || raw.contains("\"code\":403")
        ) return Outcome(null, true)

        val j = Net.parseObj(raw) ?: return Outcome(null, false)
        val msg = j.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        // Content can be a plain string or OpenAI "parts" array.
        val content = msg?.opt("content")
        val text = when (content) {
            is String -> content
            is JSONArray -> (0 until content.length())
                .mapNotNull { content.optJSONObject(it)?.optString("text", "") }
                .joinToString("")

            else -> null
        }
        return Outcome(text?.ifBlank { null }, false)
    }

    private fun callGemini(a: Attempt, system: String, user: String, temp: Double, maxTokens: Int): Outcome {
        val body = JSONObject()
            .put(
                "contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", user)))
                )
            )
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )
            .put(
                "generationConfig",
                JSONObject().put("temperature", temp).put("maxOutputTokens", maxTokens)
            )
            .toString()

        val raw = Net.postRaw(
            "https://generativelanguage.googleapis.com/v1beta/models/${a.model}:generateContent?key=${a.key}",
            body,
            timeoutMs = 60000
        ) ?: return Outcome(null, false)

        if (raw.contains("API_KEY_INVALID") || raw.contains("\"code\": 401") || raw.contains("\"code\": 403")) {
            return Outcome(null, true)
        }
        val j = Net.parseObj(raw) ?: return Outcome(null, false)
        val parts = j.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts")
        val text = (0 until (parts?.length() ?: 0))
            .mapNotNull { parts?.optJSONObject(it)?.optString("text", "") }
            .joinToString("")
        return Outcome(text.ifBlank { null }, false)
    }

    // ------------------------------------------------------- key / catalog

    /** "Test key now" — port of the Settings button. */
    fun testKey(): String {
        return when (_provider.value) {
            AiProvider.ON_DEVICE -> "On-device engine — no key needed."
            AiProvider.APINEX -> {
                if (_apinexKey.value.isBlank()) return "No APInex key saved."
                refreshApinexCatalog()
                val reply = chat("You are a test.", "Reply with the single word OK.", 0.0, 10)
                if (reply != null) "✓ Working · ${_lastStatus.value}" else "✗ Key or models refused the request."
            }

            AiProvider.GEMINI -> {
                if (_geminiKey.value.isBlank()) return "No Gemini key saved."
                val reply = chat("You are a test.", "Reply with the single word OK.", 0.0, 10)
                if (reply != null) "✓ Working · ${_lastStatus.value}" else "✗ Key or models refused the request."
            }
        }
    }

    /** GET /v1/models — live model list with FREE badges. */
    fun refreshApinexCatalog() {
        val key = _apinexKey.value
        if (key.isBlank()) return
        val raw = Net.getString("https://api.apinex.bond/v1/models", 20000) ?: return
        val arr = Net.parseObj(raw)?.optJSONArray("data") ?: return
        val models = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id", "").ifBlank { return@mapNotNull null }
            AiModel(
                id = id,
                label = id.substringAfter('/').replace('-', ' ').replaceFirstChar { it.uppercase() },
                price = if (id.startsWith("free/")) "FREE" else o.optString("pricing", "paid")
            )
        }
        if (models.isNotEmpty()) _catalog.value = models.sortedBy { !it.isFree }
    }

    /**
     * Song suggestions for the Discover assistant. Falls back to a library-derived
     * list when there's no key, so the feature never dead-ends (iOS behaviour).
     */
    fun suggestSongs(request: String, library: List<Song>): List<Pair<String, String>> {
        val known = library.take(40).joinToString("; ") { "${it.artist} – ${it.title}" }
        val reply = chat(
            system = "You are a music finder. Reply with ONLY a JSON array of objects " +
                "{\"title\":\"…\",\"artist\":\"…\"}, 8 items max, real released songs, no commentary.",
            user = "Request: $request\nThe user's library already contains: $known"
        )
        if (reply != null) {
            parseSongJson(reply)?.let { if (it.isNotEmpty()) return it }
        }
        // On-device: the most frequent artists in the library become the queries.
        return library.groupBy { it.artist }
            .entries.sortedByDescending { it.value.size }
            .take(6)
            .map { (artist, songs) -> Pair(songs.first().title, artist) }
    }

    private fun parseSongJson(reply: String): List<Pair<String, String>>? {
        val start = reply.indexOf('[')
        val end = reply.lastIndexOf(']')
        if (start < 0 || end <= start) return null
        val arr = runCatching { JSONArray(reply.substring(start, end + 1)) }.getOrNull() ?: return null
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val t = o.optString("title", "").ifBlank { return@mapNotNull null }
            Pair(t, o.optString("artist", ""))
        }
    }

    companion object {
        val GEMINI_FALLBACKS = listOf(
            "gemini-3.5-flash", "gemini-3.6-flash", "gemini-3.7-flash",
            "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-2.5-flash"
        )

        /** The bundled snapshot from backend-registry.json / APInexCatalog. */
        val BUNDLED_APINEX = listOf(
            AiModel("free/glm-5.3-flash", "GLM-5.3 Flash", "FREE"),
            AiModel("free/gpt-5.6-luna", "GPT-5.6 Luna", "FREE"),
            AiModel("free/gemini-3.8-flash", "Gemini 3.8 Flash", "FREE"),
            AiModel("free/muse-spark-1.3", "Muse Spark 1.3", "FREE"),
            AiModel("free/qwen-3.8-max", "Qwen 3.8 Max", "FREE"),
            AiModel("free/deepseek-v4-flash-0731", "DeepSeek V4 Flash", "FREE"),
            AiModel("gemini/3.8-flash", "Gemini 3.8 Flash", "$0.05 / 1M"),
            AiModel("deepseek/v4-flash", "DeepSeek V4 Flash", "$0.05 / 1M"),
            AiModel("glm/5.3-flash", "GLM 5.3 Flash", "$0.05 / 1M"),
            AiModel("gpt/5.6-luna", "GPT 5.6 Luna", "$0.05 / 1M")
        )
    }
}
