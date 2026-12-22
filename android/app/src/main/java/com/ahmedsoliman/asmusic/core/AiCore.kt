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
 * APInex, [AiModels.order] on Gemini) → the other provider if it has a key → on-device.
 * A retired model, a 429, a 5xx or an empty reply costs one silent retry and rests that
 * model for a while; a rejected key (401/403) skips the rest of that provider.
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

    // a new name: the old one was filled in by the app itself, so it was nobody's choice
    private val _geminiModel = MutableStateFlow(p.getString("gemini_pick", AiModels.AUTO)!!)
    /** The chosen model, or [AiModels.AUTO]. */
    val geminiModel: StateFlow<String> = _geminiModel

    private val _autoFailover = MutableStateFlow(p.getBoolean("auto_failover", true))
    val autoFailover: StateFlow<Boolean> = _autoFailover

    private val _catalog = MutableStateFlow(savedCatalog() ?: BUNDLED_APINEX)
    val catalog: StateFlow<List<AiModel>> = _catalog

    /** The Gemini models this key can use, newest known first. Empty until asked. */
    private val _geminiModels = MutableStateFlow(p.getString("gemini_models", "").orEmpty().split('\n').filter { it.isNotBlank() })
    val geminiModels: StateFlow<List<String>> = _geminiModels

    /** Model → until when it is left alone after failing. */
    private val resting = java.util.concurrent.ConcurrentHashMap<String, Long>()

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
        if (v.trim() != _geminiKey.value) { _geminiModels.value = emptyList(); resting.clear() }   // another key, other models
        _geminiKey.value = v.trim()
        p.edit().putString("gemini_key", v.trim()).apply()
        if (v.isNotBlank() && _provider.value == AiProvider.ON_DEVICE) setProvider(AiProvider.GEMINI)
    }
    fun setApinexModel(v: String) { _apinexModel.value = v; p.edit().putString("apinex_model", v).apply() }
    fun setGeminiModel(v: String) { _geminiModel.value = v; p.edit().putString("gemini_pick", v).apply() }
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
                    val now = System.currentTimeMillis()
                    AiModels.order(
                        _geminiModel.value, _geminiModels.value,
                        resting.filterValues { it > now }.keys, Registry.geminiModels() ?: AiModels.GEMINI_FREE
                    ).forEach { m ->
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
        return ask(chain, system, user, temperature, maxTokens, 45_000).text
    }

    /**
     * Walks [chain] until a model answers. Bounded as a whole: eight models that each hang
     * for a minute used to keep the screen on "Testing…" for eight minutes.
     */
    private fun ask(chain: List<Attempt>, system: String, user: String, temp: Double, maxTokens: Int, timeoutMs: Int): Outcome {
        val skipProvider = HashSet<AiProvider>()
        val began = System.currentTimeMillis()
        var last = Outcome(null, 0)
        for (a in chain) {
            if (a.provider in skipProvider) continue
            if (System.currentTimeMillis() - began > timeoutMs * 3L / 2) break
            val r = when (a.provider) {
                AiProvider.APINEX -> callApinex(a, system, user, temp, maxTokens, timeoutMs)
                AiProvider.GEMINI -> callGemini(a, system, user, temp, maxTokens, timeoutMs)
                AiProvider.ON_DEVICE -> Outcome(null, 0)
            }
            if (!r.text.isNullOrBlank()) {
                resting.remove(a.model)
                // The model that answered becomes the stored model (self-healing). Gemini's
                // order takes care of itself, so there the choice stays the person's.
                if (a.provider == AiProvider.APINEX && a.model != _apinexModel.value) setApinexModel(a.model)
                _lastStatus.value = "${a.provider.displayName} · ${AiModels.label(a.model)}"
                return r
            }
            last = r
            CrashLog.note("ai: ${a.model} gave no answer (${r.status}${if (r.keyRejected) ", key refused" else ""})")
            if (r.keyRejected) skipProvider.add(a.provider)       // rotating models can't fix a bad key
            else if (r.status != 0) resting[a.model] = System.currentTimeMillis() + AiModels.restMs(r.status)
        }
        _lastStatus.value = "On-device fallback"
        return last
    }

    /** [status]: the HTTP code, 0 = no connection or no answer in time. */
    private data class Outcome(val text: String?, val status: Int, val keyRejected: Boolean = false)

    private fun callApinex(a: Attempt, system: String, user: String, temp: Double, maxTokens: Int, timeoutMs: Int): Outcome {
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

        val (status, answer) = Net.postFull(
            "https://api.apinex.bond/v1/chat/completions",
            body,
            timeoutMs = timeoutMs,
            headers = mapOf("Authorization" to "Bearer ${a.key}")
        )
        val raw = answer ?: return Outcome(null, status)

        if (raw.contains("\"invalid_api_key\"") || raw.contains("Incorrect API key") ||
            raw.contains("\"code\":401") || raw.contains("\"code\":403")
        ) return Outcome(null, status, keyRejected = true)

        val j = Net.parseObj(raw) ?: return Outcome(null, status)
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
        return Outcome(text?.ifBlank { null }, status)
    }

    private fun callGemini(a: Attempt, system: String, user: String, temp: Double, maxTokens: Int, timeoutMs: Int): Outcome {
        fun body(plain: Boolean): String {
            // room for the model's own thinking on top of the answer (see AiModels.thinking)
            val config = JSONObject().put("maxOutputTokens", maxTokens + 2048)
            if (!plain) {
                config.put("temperature", temp)
                AiModels.thinking(a.model)?.let { config.put("thinkingConfig", JSONObject().put("thinkingLevel", it)) }
            }
            return JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", user)))))
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("generationConfig", config)
                .toString()
        }
        // the key goes in a header, never in the address, so it can't end up in a log
        fun send(plain: Boolean) = Net.postFull(
            "$GEMINI/models/${a.model}:generateContent", body(plain), timeoutMs, headers = mapOf("x-goog-api-key" to a.key)
        )
        var (status, raw) = send(plain = false)
        val badKey = { raw.orEmpty().contains("API_KEY_INVALID") || status == 401 }
        // a future model may refuse one of these options: ask once more without them
        if (status == 400 && !badKey()) send(plain = true).let { status = it.first; raw = it.second }
        if (badKey() || status == 403) return Outcome(null, status, keyRejected = true)

        val parts = raw?.let { Net.parseObj(it) }?.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts")
        val text = (0 until (parts?.length() ?: 0))
            .mapNotNull { parts?.optJSONObject(it) }
            .filter { !it.optBoolean("thought") }
            .joinToString("") { it.optString("text", "") }
        return Outcome(text.ifBlank { null }, status)
    }

    // ------------------------------------------------------- key / catalog

    /** "Test key now": only the chosen provider, and it says what is wrong. */
    fun testKey(): String {
        val pr = _provider.value
        when (pr) {
            AiProvider.ON_DEVICE -> return "On-device engine: no key needed."
            AiProvider.APINEX -> { if (_apinexKey.value.isBlank()) return "Paste a key first"; refreshApinexCatalog() }
            AiProvider.GEMINI -> { if (_geminiKey.value.isBlank()) return "Paste a key first"; resting.clear(); refreshGeminiModels() }
        }
        val r = ask(buildChain().filter { it.provider == pr }.take(4), "You are a test.", "Reply with the single word OK.", 0.0, 20, 20_000)
        return when {
            r.text != null -> "✓ Working · ${_lastStatus.value}"
            r.keyRejected -> "✗ The key was refused. Copy it again, or make a new one."
            r.status == 429 -> "✗ The key is right, but its free allowance is used up for now. Try later."
            r.status == 0 -> "✗ No answer. Check the internet and try again."
            else -> "✗ The service didn't answer properly (${r.status}). Try later."
        }
    }

    /** Asks Google which models this key can use, so new ones show up by themselves. */
    fun refreshGeminiModels() {
        val key = _geminiKey.value
        if (key.isBlank()) return
        val raw = Net.getString("$GEMINI/models?pageSize=1000", 15_000, headers = mapOf("x-goog-api-key" to key)) ?: return
        val arr = Net.parseObj(raw)?.optJSONArray("models") ?: return
        val ids = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { it.optJSONArray("supportedGenerationMethods")?.toString()?.contains("generateContent") != false }
            .map { it.optString("name") }
        val found = AiModels.chatModels(ids, Registry.geminiModels() ?: AiModels.GEMINI_FREE)
        if (found.isEmpty() || key != _geminiKey.value) return
        _geminiModels.value = found
        p.edit().putString("gemini_models", found.joinToString("\n")).apply()
    }

    /** GET /v1/models: live model list with FREE badges. */
    fun refreshApinexCatalog() {
        val key = _apinexKey.value
        if (key.isBlank()) return
        val raw = Net.getString("https://api.apinex.bond/v1/models", 20000, headers = mapOf("Authorization" to "Bearer $key")) ?: return
        val models = parseCatalog(raw) ?: return
        _catalog.value = models
        p.edit().putString("apinex_catalog", raw.take(200_000)).apply()
        // the saved model is gone: move to one that exists
        if (models.none { it.id == _apinexModel.value }) setApinexModel(models.first().id)
    }

    private fun savedCatalog(): List<AiModel>? = p.getString("apinex_catalog", null)?.let { parseCatalog(it) }

    private fun parseCatalog(raw: String): List<AiModel>? {
        val arr = Net.parseObj(raw)?.optJSONArray("data") ?: return null
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id", "").ifBlank { return@mapNotNull null }
            AiModel(id = id, label = AiModels.label(id), price = if (id.startsWith("free/")) "FREE" else o.optString("pricing", "paid"))
        }.sortedBy { !it.isFree }.ifEmpty { null }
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
        private const val GEMINI = "https://generativelanguage.googleapis.com/v1beta"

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
