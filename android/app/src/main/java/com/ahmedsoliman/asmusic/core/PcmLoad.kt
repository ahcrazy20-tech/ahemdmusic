package com.ahmedsoliman.asmusic.core

/** A whole song as mono sound at a low rate, for listening to rather than playing. Blocking. */
object PcmLoad {
    /** Null when [stop] ended it. Songs longer than [maxMs] are only read that far. [each] sees the full sound too (stereo, 44.1 kHz). */
    fun mono(path: String, rate: Int, maxMs: Long, stop: () -> Boolean = { false }, each: ((FloatArray, Int) -> Unit)? = null): FloatArray? =
        PcmReader(path).use { r ->
            val slow = Resampler(StemCutter.RATE, rate)
            val want = (minOf(r.durationMs.takeIf { it > 0 } ?: maxMs, maxMs) * rate / 1000).toInt()
            var out = FloatArray(want + rate); var n = 0
            val buf = FloatArray(8192 * 2); val most = maxMs * StemCutter.RATE / 1000; var read = 0L
            while (read < most) {
                if (stop()) return null
                val k = r.read(buf, 8192); if (k == 0) break
                read += k
                each?.invoke(buf, k)
                val s = slow.push(buf, k)
                if (n + s.size / 2 > out.size) out = out.copyOf(maxOf(out.size * 3 / 2, n + s.size))
                for (i in 0 until s.size / 2) out[n++] = (s[2 * i] + s[2 * i + 1]) * 0.5f
            }
            out.copyOf(n)
        }
}
