package com.ahmedsoliman.asmusic.core

/**
 * Where one song should start blending into the next. Pure numbers, tested in MixPlanTest.
 *
 * A fixed crossfade cuts the last seconds of a song that ends on a hard note and leaves
 * dead air after one that fades out early. The smart mix looks at how loud the last half
 * minute is and starts when the song is really on its way out.
 */
object MixPlan {
    // Round overlap to whole beats while keeping its analysed endpoint.
    fun pair(mix: Mix, bpm: Int, incoming: Int): Mix {
        if (incoming !in 60..200 || bpm !in 60..200 || mix.fadeMs < 1500L) return onBeat(mix, bpm)
        val ratio = maxOf(bpm, incoming).toDouble() / minOf(bpm, incoming)
        val adjusted = if (ratio > 1.18 && ratio < 1.85 || ratio > 2.15) {
            val short = minOf(mix.fadeMs, 2200L)
            Mix(mix.startMs + mix.fadeMs - short, short)
        } else mix
        return onBeat(adjusted, bpm)
    }

    fun onBeat(mix: Mix, bpm: Int): Mix {
        if (bpm !in 60..200 || mix.fadeMs < 1500L) return mix
        val beats = (mix.fadeMs * bpm + 30000L) / 60000L
        val length = (beats * 60000L + bpm / 2) / bpm
        val delta = mix.fadeMs - length
        if (kotlin.math.abs(delta) > 300L || mix.startMs + delta < 0) return mix
        return Mix(mix.startMs + delta, length)
    }


    /** Start the next song at [startMs] of this one and blend for [fadeMs]. */
    data class Mix(val startMs: Long, val fadeMs: Long)

    const val STEP_MS = 100L
    /** Songs shorter than this (jingles, skits) are never blended. */
    const val MIN_SONG_MS = 45_000L

    fun fixed(durMs: Long, fadeMs: Long): Mix? =
        if (durMs < MIN_SONG_MS || fadeMs <= 0) null else Mix(durMs - fadeMs, fadeMs)

    /**
     * [levels]: loudness (linear RMS) of each [STEP_MS] slice, the first one at [fromMs].
     * Null when there is nothing to go on.
     */
    fun smart(levels: FloatArray, fromMs: Long, durMs: Long): Mix? {
        if (durMs < MIN_SONG_MS || levels.size < 50) return null
        val body = levels.copyOfRange(0, levels.size / 2).sortedArray()
        val ref = body[(body.size * 0.8f).toInt().coerceAtMost(body.lastIndex)]
        if (ref <= 0.0005f) return null
        // the last moment you can really hear something
        val end = levels.indexOfLast { it > ref * 0.04f }
        if (end < 0) return null
        // walk back through the part that is already well below the song's own level
        var out = end
        while (out > 0 && average(levels, out - 5, out) < ref * 0.55f) out--
        val tail = (end - out) * STEP_MS
        val fade = when {
            tail < 1500 -> 3000L                      // ends on its feet: a short, tight blend
            else -> (tail + 1000).coerceIn(4000L, 10_000L)
        }
        val endMs = (fromMs + (end + 1) * STEP_MS).coerceAtMost(durMs)
        return Mix((endMs - fade).coerceAtLeast(durMs / 2), fade)
    }

    private fun average(l: FloatArray, a: Int, b: Int): Float {
        val from = a.coerceAtLeast(0)
        var s = 0f
        for (i in from..b) s += l[i]
        return s / (b - from + 1)
    }

    /** Equal-power curves: the two songs together stay as loud as one. [t] is 0..1. */
    fun fadeIn(t: Float): Float = kotlin.math.sin(t.coerceIn(0f, 1f) * Math.PI / 2).toFloat()
    fun fadeOut(t: Float): Float = kotlin.math.cos(t.coerceIn(0f, 1f) * Math.PI / 2).toFloat()
}
