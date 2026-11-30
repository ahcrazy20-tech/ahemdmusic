package com.ahmedsoliman.asmusic.core

import android.content.Context
import org.json.JSONObject

/**
 * Remembers which backend actually delivers, and how fast — the smart part of
 * "smarter downloads". Replaces the fixed order in `startFastRace` with an order
 * learned on this phone, on this network.
 *
 * Score = exponentially weighted moving average of "bytes per second delivered",
 * with failures pulling the score down and a 429 (cnvmp3 rate-limits hard) parking
 * the backend for a couple of minutes instead of retrying into the same wall.
 */
object BackendHealth {

    private const val PREFS = "asmusic_backends"
    private lateinit var prefs: android.content.SharedPreferences

    private val scores = HashMap<String, Double>()       // backend -> EWMA bytes/sec
    private val parkedUntil = HashMap<String, Long>()    // backend -> epoch millis

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        runCatching {
            val j = JSONObject(prefs.getString("scores", "{}") ?: "{}")
            j.keys().forEach { k -> scores[k] = j.optDouble(k, 0.0) }
        }
    }

    fun score(backend: String): Double = scores[backend] ?: 0.0

    fun isParked(backend: String): Boolean =
        (parkedUntil[backend] ?: 0L) > System.currentTimeMillis()

    /** 429 / hard refusal — stand down for a while so the whole queue doesn't burn. */
    fun park(backend: String, seconds: Long = 120) {
        parkedUntil[backend] = System.currentTimeMillis() + seconds * 1000
    }

    fun recordSuccess(backend: String, bytesPerSec: Long) {
        val old = scores[backend] ?: bytesPerSec.toDouble()
        scores[backend] = old * 0.7 + bytesPerSec.toDouble() * 0.3
        persist()
    }

    fun recordFailure(backend: String) {
        val old = scores[backend] ?: 0.0
        scores[backend] = old * 0.5
        persist()
    }

    /** Fastest-known first; never-tried backends sit in the middle, parked ones last. */
    /**
     * Parked last, then fastest-measured first — but a backend that has **never been
     * measured** is optimistic, not pessimistic. The old code gave unknowns a score of
     * 1.0, so a newly added (and much faster) engine always lost to an old one with a
     * real MB/s score and was effectively never used.
     */
    fun order(backends: List<String>): List<String> {
        val best = scores.values.maxOrNull() ?: 0.0
        return backends.sortedWith(
            compareBy<String> { if (isParked(it)) 1 else 0 }
                .thenByDescending { scores[it] ?: (best + 1.0) }
        )
    }

    fun summary(): String =
        if (scores.isEmpty()) "No downloads measured yet."
        else scores.entries.sortedByDescending { it.value }.joinToString("\n") { (k, v) ->
            val mbps = v / 1_048_576.0
            "· $k — ${"%.2f".format(mbps)} MB/s${if (isParked(k)) "  (cooling down)" else ""}"
        }

    private fun persist() {
        if (!::prefs.isInitialized) return
        val j = JSONObject()
        scores.forEach { (k, v) -> j.put(k, v) }
        prefs.edit().putString("scores", j.toString()).apply()
    }
}
