package com.ahmedsoliman.asmusic.core

import org.json.JSONArray

/**
 * Which of a song's audio versions to play. Pure, so the rules are tested.
 *
 * m4a (AAC) wins over webm/opus: every part of the app (tags, trimming, ringtones,
 * Chromecast) handles it. The original recording always wins over an auto-dubbed or
 * described track, whatever their bitrate.
 */
object StreamPick {

    data class Option(val url: String, val ext: String, val kbps: Int, val original: Boolean = true)

    fun best(options: List<Option>): Option? {
        val usable = options.filter { it.url.startsWith("https://") }
        val pool = usable.filter { it.original }.ifEmpty { usable }
        return pool.maxWithOrNull(compareBy<Option> { if (it.ext == "m4a") 1 else 0 }.thenBy { it.kbps })
    }

    /**
     * Name of a streamed song's bytes in the play cache. Two servers can hand back
     * different encodings of one song; under one name, the end of an mp3 would be glued
     * to the start of an m4a. The untouched YouTube m4a is the same file wherever it
     * comes from, so those share a name.
     */
    fun cacheKey(songId: String, backend: String, ext: String): String =
        if (ext == "m4a" && (backend == DEVICE || backend == "Piped" || backend == "Invidious")) "$songId:m4a"
        else "$songId:$backend:$ext"

    /** Name of the "this phone fetches the song itself" engine. */
    const val DEVICE = "This phone"
}

/**
 * When to stop asking a server that keeps failing. A server rests after [LIMIT] failures
 * in a row, and gets one new chance every [RETRY_MS], so it comes back by itself.
 */
object ServerRest {
    const val LIMIT = 6
    const val RETRY_MS = 3L * 24 * 60 * 60 * 1000

    fun resting(failsInARow: Int, lastFailAt: Long, now: Long): Boolean =
        failsInARow >= LIMIT && now - lastFailAt in 0 until RETRY_MS

    /** Failures while nothing else worked say "no internet", not "dead server". */
    fun next(failsInARow: Int, ok: Boolean, othersWorked: Boolean): Int = when {
        ok -> 0
        othersWorked -> failsInARow + 1
        else -> failsInARow
    }
}

/** Which version of a SoundCloud song to use. Pure, so the rules are tested. */
object SoundCloudPick {

    /**
     * Best first: 160k AAC, the old plain mp3 (nearly gone since 2026), 96k AAC, anything
     * else open. Never a 30-second sample, and never a protected version.
     */
    fun best(transcodings: JSONArray?): String? {
        val all = (0 until (transcodings?.length() ?: 0)).mapNotNull { transcodings?.optJSONObject(it) }
        return all.filter { !it.optBoolean("snipped") && it.optString("url").startsWith("https://") }
            .mapNotNull { t ->
                val preset = t.optString("preset")
                val rank = when (t.optJSONObject("format")?.optString("protocol")) {
                    "progressive" -> 3
                    "hls" -> when {
                        preset.startsWith("aac_160") -> 4
                        preset.startsWith("aac_96") -> 2
                        preset.startsWith("aac") -> 1
                        else -> return@mapNotNull null      // opus/mp3 pieces: M4aWriter can't join those
                    }
                    else -> return@mapNotNull null
                }
                rank to t.optString("url")
            }.maxByOrNull { it.first }?.second
    }

    /** The address of a version says how it is delivered. */
    fun inPieces(transcodingUrl: String): Boolean = transcodingUrl.substringBefore('?').endsWith("/hls")

    /** The key SoundCloud's own page uses; written as client_id or clientId, in the page or its scripts. */
    fun clientId(text: String): String? =
        Regex("""client_?[iI]d"?\s*[:=]\s*"([a-zA-Z0-9]{20,60})"""").find(text)?.groupValues?.get(1)
}
