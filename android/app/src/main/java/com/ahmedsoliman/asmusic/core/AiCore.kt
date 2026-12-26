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
    ),
    GROQ(
        "groq", "Groq · the fastest",
        "Strong open models that answer in about a second. A free key, no card needed."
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
 * A model that stays silent is overtaken by the next one ([Race.stagger]). A retired model,
 * a 429, a 5xx or an empty reply moves on at once and rests that model for a while; a rejected key (401/403) skips the rest of that provider.
 */
class AiCore(ctx: Context) {

    private val p = ctx.getSharedPreferences("asmusic_ai", Context.MODE_PRIVATE)

    private val _provider = MutableStateFlow(AiProvider.from(p.getString("provider", null)))
    val provider: StateFlow<AiProvider> = _provider

    private val _apinexKey = MutableStateFlow(AiModels.cleanKey(p.getString("apinex_key", "") ?: ""))
    val apinexKey: StateFlow<String> = _apinexKey

    private val _geminiKey = MutableStateFlow(AiModels.cleanKey(p.getString("gemini_key", "") ?: ""))
    val geminiKey: StateFlow<String> = _geminiKey

    private val _groqKey = MutableStateFlow(AiModels.cleanKey(p.getString("groq_key", "") ?: ""))
    val groqKey: StateFlow<String> = _groqKey
    private val _groqModel = MutableStateFlow(p.getString("groq_pick", AiModels.AUTO)!!)
    val groqModel: StateFlow<String> = _groqModel
    private val _groqModels = MutableStateFlow(p.getString("groq_models", "").orEmpty().split('\n').filter { it.isNotBlank() })
    val groqModels: StateFlow<List<String>> = _groqModels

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
        val key = AiModels.cleanKey(v)
        _apinexKey.value = key
        p.edit().putString("apinex_key", key).apply()
        // Pasting a key while on "on-device" switches the provider, like iOS.
        if (key.isNotBlank() && _provider.value == AiProvider.ON_DEVICE) setProvider(AiProvider.APINEX)
    }
    fun setGeminiKey(v: String) {
        val key = AiModels.cleanKey(v)
        if (key != _geminiKey.value) { _geminiModels.value = emptyList(); resting.clear() }   // another key, other models
        _geminiKey.value = key
        p.edit().putString("gemini_key", key).apply()
        if (key.isNotBlank() && _provider.value == AiProvider.ON_DEVICE) setProvider(AiProvider.GEMINI)
    }
    fun setGroqKey(v: String) {
        val key = AiModels.cleanKey(v)
        if (key != _groqKey.value) { _groqModels.value = emptyList(); resting.clear() }
        _groqKey.value = key
        p.edit().putString("groq_key", key).apply()
        if (key.isNotBlank() && _provider.value == AiProvider.ON_DEVICE) setProvider(AiProvider.GROQ)
    }
    fun setGroqModel(v: String) { _groqModel.value = v; p.edit().putString("groq_pick", v).apply() }
    fun setApinexModel(v: String) { _apinexModel.value = v; p.edit().putString("apinex_model", v).apply() }
    fun setGeminiModel(v: String) { _geminiModel.value = v; p.edit().putString("gemini_pick", v).apply() }
    fun setAutoFailover(v: Boolean) { _autoFailover.value = v; p.edit().putBoolean("auto_failover", v).apply() }

    fun isConfigured(): Boolean = when (_provider.value) {
        AiProvider.ON_DEVICE -> false
        AiProvider.APINEX -> _apinexKey.value.isNotBlank()
        AiProvider.GEMINI -> _geminiKey.value.isNotBlank()
        AiProvider.GROQ -> _groqKey.value.isNotBlank()
    }

    // ------------------------------------------------------------- the chain

    private data class Attempt(val provider: AiProvider, val model: String, val key: String)

    /**
     * [strong] = a question worth one of the few answers of the strong models; otherwise those come last.
     * [hearing] = there is a recording to listen to, which only Gemini can: it goes first.
     */
    private fun buildChain(strong: Boolean = false, hearing: Boolean = false): List<Attempt> {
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

                AiProvider.GROQ -> {
                    val k = _groqKey.value
                    if (k.isBlank()) return
                    val now = System.currentTimeMillis()
                    AiModels.order(
                        _groqModel.value, _groqModels.value,
                        resting.filterValues { it > now }.keys, Registry.groqModels() ?: AiModels.GROQ_FREE
                    ).forEach { out.add(Attempt(pr, it, k)) }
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
            // the fastest first
            listOf(AiProvider.GROQ, AiProvider.GEMINI, AiProvider.APINEX).filter { it != _provider.value }.forEach { push(it) }
        }
        if (hearing) out.sortBy { it.provider != AiProvider.GEMINI }
        if (!strong) out.sortBy { it.provider == AiProvider.GEMINI && AiModels.scarce(it.model, _geminiModel.value) }   // stable
        return out.take(8) // same hard cap as iOS
    }

    /** Returns the model reply, or null when everything failed (caller falls back on-device). */
    fun chat(system: String, user: String, temperature: Double = 0.7, maxTokens: Int = 700, strong: Boolean = false): String? =
        ask(chosen(buildChain(strong)), system, user, temperature, maxTokens, gapMs = 12_000, budgetMs = 65_000).text

    /** For someone waiting on a short command: gives up in seconds, because there are word rules to fall back on. */
    fun quick(system: String, user: String, maxTokens: Int): String? =
        ask(chosen(buildChain()), system, user, 0.1, maxTokens, gapMs = 3_500, budgetMs = 10_000).text

    /**
     * One round of [Agent]: an answer in JSON from a model that may think a little first.
     * [wav] = what they said, so the model hears it itself instead of trusting the written words.
     */
    fun reason(system: String, user: String, wav: ByteArray? = null, budgetMs: Long = 12_000, strong: Boolean = false): String? {
        // a minute of talking is not a request, and too much to send
        val sound = wav?.takeIf { it.size < 1_500_000 && _geminiKey.value.isNotBlank() }?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
        return ask(chosen(buildChain(strong, sound != null)), system, user, 0.1, 900, gapMs = 2_500, budgetMs = budgetMs, reason = true, sound = sound).text
    }

    /** One yes/no or pick-one round with Google's decision model ([Decide]). null = couldn't ask, or no clear answer. */
    fun decide(body: String): Decide.Verdict? {
        val key = _geminiKey.value
        if (key.isBlank() || !isConfigured() || (_provider.value != AiProvider.GEMINI && !_autoFailover.value)) return null
        if ((resting[Decide.MODEL] ?: 0) > System.currentTimeMillis()) return null
        count(Decide.MODEL)
        val (status, raw) = Net.postFull("$GEMINI/decisions", body, timeoutMs = 2_500, headers = mapOf("x-goog-api-key" to key))
        val v = if (status in 200..299) raw?.let { Decide.read(it) } else null
        if (v == null) {
            CrashLog.note("ai: ${Decide.MODEL} gave no answer ($status)")
            resting[Decide.MODEL] = System.currentTimeMillis() + AiModels.restMs(status)
        }
        return v
    }

    // ------------------------------------------------------------- counter

    /** Answers asked of each model today. Google and Groq start their free allowance over each day; Google's day is California's. */
    private val _used = MutableStateFlow(AiUse.read(p.getString("used", "").orEmpty(), AiUse.today()))
    val used: StateFlow<Map<String, Int>> = _used

    @Synchronized
    fun count(model: String) {
        val day = AiUse.today()
        val old = AiUse.read(p.getString("used", "").orEmpty(), day)
        val now = old + (model to (old[model] ?: 0) + 1)
        _used.value = now
        p.edit().putString("used", AiUse.write(day, now)).apply()
    }

    private fun chosen(chain: List<Attempt>) = if (_autoFailover.value) chain else chain.take(1)

    /**
     * Asks the models of [chain] in turn. Google's free models often hang for a minute or
     * more instead of failing, so after [gapMs] of silence the next one is asked as well and
     * the first answer wins. Waiting for each in turn used to spend all the time on two.
     */
    private fun ask(chain: List<Attempt>, system: String, user: String, temp: Double, maxTokens: Int, gapMs: Long, budgetMs: Long, reason: Boolean = false, sound: String? = null): Outcome {
        val began = System.currentTimeMillis()
        var last = Outcome(null, 0)
        var todo = chain
        for (round in 1..2) {
            val left = budgetMs - (System.currentTimeMillis() - began)
            if (todo.isEmpty() || left < 3_000) break
            val now = todo
            val refused = java.util.concurrent.ConcurrentHashMap.newKeySet<AiProvider>()
            val r = Race.stagger(now.size, gapMs, left, good = { o: Outcome -> !o.text.isNullOrBlank() }) { i ->
                val a = now[i]
                if (a.provider !in refused) count(a.model)
                val o = when {
                    a.provider in refused -> Outcome(null, 401, keyRejected = true)   // rotating models can't fix a bad key
                    a.provider == AiProvider.APINEX -> callApinex(a, system, user, temp, maxTokens, left.toInt())
                    a.provider == AiProvider.GROQ -> callGroq(a, system, user, temp, maxTokens, left.toInt(), reason)
                    a.provider == AiProvider.GEMINI -> callGemini(a, system, user, temp, maxTokens, left.toInt(), reason, sound)
                    else -> Outcome(null, 0)
                }
                if (o.keyRejected) refused.add(a.provider)
                o
            }
            val win = r.got.lastOrNull()?.takeIf { !it.second.text.isNullOrBlank() }
            for ((i, o) in r.got) {
                if (i == win?.first) continue
                CrashLog.note("ai: ${now[i].model} gave no answer (${o.status}${if (o.keyRejected) ", key refused" else ""}${o.why?.let { ", $it" } ?: ""})")
                // no connection at all says nothing about the model
                if (!o.keyRejected && (o.status != 0 || o.slow)) resting[now[i].model] = System.currentTimeMillis() + AiModels.restMs(o.status)
            }
            // Asked and still silent. One that only just started before the winner had no fair chance.
            val answered = r.got.map { it.first }.toSet()
            val silent = (0 until r.started).filter { it !in answered }
            for (i in silent) if (win == null || i < win.first) {
                CrashLog.note("ai: ${now[i].model} too slow")
                resting[now[i].model] = System.currentTimeMillis() + AiModels.restMs(0)
            }
            if (win != null) {
                val a = now[win.first]
                resting.remove(a.model)
                // The model that answered becomes the stored model (self-healing). Gemini's
                // order takes care of itself, so there the choice stays the person's.
                if (a.provider == AiProvider.APINEX && a.model != _apinexModel.value) setApinexModel(a.model)
                _lastStatus.value = "${a.provider.displayName} · ${AiModels.label(a.model)}"
                return win.second
            }
            last = r.got.firstOrNull { it.second.keyRejected }?.second
                ?: if (silent.isNotEmpty()) Outcome(null, 0, slow = true) else r.got.lastOrNull()?.second ?: last
            // "overloaded" usually passes in a moment: Google's own advice is to ask again
            todo = r.got.filter { it.second.status in 500..599 }.map { now[it.first] }
            if (round == 1 && todo.isNotEmpty()) Thread.sleep(2_000)
        }
        _lastStatus.value = "On-device fallback"
        return last
    }

    /**
     * [status]: the HTTP code, 0 = nothing came back; then [slow] = connected but silent,
     * and [why] is the error's name. For other codes [why] is what the service said.
     */
    private data class Outcome(
        val text: String?, val status: Int, val keyRejected: Boolean = false, val why: String? = null, val slow: Boolean = false
    )

    private fun callApinex(a: Attempt, system: String, user: String, temp: Double, maxTokens: Int, timeoutMs: Int): Outcome =
        callOpenAi("https://api.apinex.bond/v1", a, system, user, timeoutMs) { it.put("temperature", temp).put("max_tokens", maxTokens) }

    private fun callGroq(a: Attempt, system: String, user: String, temp: Double, maxTokens: Int, timeoutMs: Int, reason: Boolean): Outcome {
        // room for the model's own thinking on top of the answer
        fun JSONObject.basics() = put("max_completion_tokens", maxTokens + 1024)
        val r = callOpenAi(GROQ, a, system, user, timeoutMs) { o ->
            o.basics().put("temperature", temp)
            AiModels.groqEffort(a.model, reason)?.let { o.put("reasoning_effort", it) }
            if (reason) o.put("response_format", JSONObject().put("type", "json_object"))
            if ("gpt-oss" in a.model) o.put("include_reasoning", false)
        }
        // a future model may refuse one of these options: ask once more without them
        return if (r.status == 400 && !r.keyRejected) callOpenAi(GROQ, a, system, user, timeoutMs) { it.basics() } else r
    }

    /** The chat format that APInex and Groq share. */
    private fun callOpenAi(base: String, a: Attempt, system: String, user: String, timeoutMs: Int, options: (JSONObject) -> Unit): Outcome {
        val body = JSONObject()
            .put("model", a.model)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user))
            )
            .also(options)
            .toString()

        var error: Throwable? = null
        val (status, answer) = Net.postFull(
            "$base/chat/completions", body, timeoutMs = timeoutMs,
            headers = mapOf("Authorization" to "Bearer ${a.key}"), onFail = { error = it }
        )
        val raw = answer ?: return Outcome(null, status, why = error?.javaClass?.simpleName, slow = error is java.net.SocketTimeoutException)

        if (status == 401 || raw.contains("\"invalid_api_key\"") || raw.contains("Incorrect API key") ||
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
        return Outcome(text?.ifBlank { null }, status, why = j.optJSONObject("error")?.optString("message")?.take(120)?.ifBlank { null })
    }

    private fun callGemini(a: Attempt, system: String, user: String, temp: Double, maxTokens: Int, timeoutMs: Int, reason: Boolean, sound: String? = null): Outcome {
        fun body(plain: Boolean): String {
            val parts = JSONArray()
            if (sound != null && !plain) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav").put("data", sound)))
            parts.put(JSONObject().put("text", user))
            // room for the model's own thinking on top of the answer (see AiModels.thinking)
            val config = JSONObject().put("maxOutputTokens", maxTokens + 2048)
            if (!plain) {
                config.put("temperature", temp)
                if (reason) config.put("responseMimeType", "application/json")
                AiModels.thinking(a.model, reason)?.let { config.put("thinkingConfig", JSONObject().put("thinkingLevel", it)) }
            }
            return JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("generationConfig", config)
                .toString()
        }
        // the key goes in a header, never in the address, so it can't end up in a log
        var error: Throwable? = null
        fun send(plain: Boolean) = Net.postFull(
            "$GEMINI/models/${a.model}:generateContent", body(plain), timeoutMs, headers = mapOf("x-goog-api-key" to a.key),
            onFail = { error = it }
        )
        var (status, raw) = send(plain = false)
        val badKey = { raw.orEmpty().contains("API_KEY_INVALID") || status == 401 }
        // a model may refuse one of these options, or have no ears: ask once more without them
        if (status == 400 && !badKey()) send(plain = true).let { status = it.first; raw = it.second }
        val why = error?.javaClass?.simpleName
            ?: raw?.let { Net.parseObj(it) }?.optJSONObject("error")?.optString("message")?.take(120)?.ifBlank { null }
        if (badKey() || status == 403) return Outcome(null, status, keyRejected = true, why = why)

        val parts = raw?.let { Net.parseObj(it) }?.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts")
        val text = (0 until (parts?.length() ?: 0))
            .mapNotNull { parts?.optJSONObject(it) }
            .filter { !it.optBoolean("thought") }
            .joinToString("") { it.optString("text", "") }
        return Outcome(text.ifBlank { null }, status, why = why, slow = error is java.net.SocketTimeoutException)
    }

    // ------------------------------------------------------- key / catalog

    /** "Test key now": only the chosen provider, and it says what is wrong. */
    fun testKey(): String {
        val pr = _provider.value
        when (pr) {
            AiProvider.ON_DEVICE -> return "On-device engine: no key needed."
            AiProvider.APINEX -> { if (_apinexKey.value.isBlank()) return "Paste a key first"; refreshApinexCatalog() }
            AiProvider.GEMINI -> { if (_geminiKey.value.isBlank()) return "Paste a key first"; resting.clear() }
            AiProvider.GROQ -> { if (_groqKey.value.isBlank()) return "Paste a key first"; resting.clear(); refreshGroqModels() }
        }
        // Google lists its models only for a good key, so this tells "bad key" from "busy model"
        val keyIsGood = pr == AiProvider.GEMINI && refreshGeminiModels()
        val chain = chosen(buildChain().filter { it.provider == pr })
        val r = ask(chain, "You are a test.", "Reply with the single word OK.", 0.0, 20, gapMs = 5_000, budgetMs = 45_000)
        return when {
            r.text != null -> "✓ Working · ${_lastStatus.value}"
            r.keyRejected -> "✗ The key was refused. Copy it again, or make a new one."
            r.status == 429 -> "✗ The key is right, but its free allowance is used up for now. Try later."
            keyIsGood && (r.slow || r.status in 500..599) ->
                "✗ The key is right, but Google's free models are too busy right now. Try again in a few minutes."
            r.status == 0 -> "✗ No answer (${r.why ?: "timeout"}). Check the internet and try again."
            else -> "✗ The service didn't answer properly (${listOfNotNull(r.status, r.why).joinToString(" · ")}). Try later."
        }
    }

    /** Asks Google which models this key can use, so new ones show up by themselves. True = it answered with a list. */
    fun refreshGeminiModels(): Boolean {
        val key = _geminiKey.value
        if (key.isBlank()) return false
        val raw = Net.getString("$GEMINI/models?pageSize=1000", 15_000, headers = mapOf("x-goog-api-key" to key)) ?: return false
        val arr = Net.parseObj(raw)?.optJSONArray("models") ?: return false
        val ids = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { it.optJSONArray("supportedGenerationMethods")?.toString()?.contains("generateContent") != false }
            .map { it.optString("name") }
        val found = AiModels.chatModels(ids, Registry.geminiModels() ?: AiModels.GEMINI_FREE)
        if (key != _geminiKey.value) return false
        if (found.isNotEmpty()) {
            _geminiModels.value = found
            p.edit().putString("gemini_models", found.joinToString("\n")).apply()
        }
        return true
    }

    /** The same question to Groq. */
    fun refreshGroqModels() {
        val key = _groqKey.value
        if (key.isBlank()) return
        val raw = Net.getString("$GROQ/models", 15_000, headers = mapOf("Authorization" to "Bearer $key")) ?: return
        val arr = Net.parseObj(raw)?.optJSONArray("data") ?: return
        val ids = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { it.optBoolean("active", true) }.map { it.optString("id") }
        val found = AiModels.groqChatModels(ids, Registry.groqModels() ?: AiModels.GROQ_FREE)
        if (found.isEmpty() || key != _groqKey.value) return
        _groqModels.value = found
        p.edit().putString("groq_models", found.joinToString("\n")).apply()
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
        private const val GROQ = "https://api.groq.com/openai/v1"
        const val GROQ_KEY_URL = "https://console.groq.com/keys"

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
