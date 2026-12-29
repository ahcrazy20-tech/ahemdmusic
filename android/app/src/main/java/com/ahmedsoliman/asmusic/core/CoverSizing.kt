package com.ahmedsoliman.asmusic.core

internal object CoverSizing {
    fun sample(width: Int, height: Int, maxEdge: Int): Int {
        require(maxEdge > 0)
        var sample = 1
        val edge = maxOf(width, height)
        while (sample < (1 shl 30) && edge.toLong() > maxEdge.toLong() * sample) sample *= 2
        return sample
    }
}
