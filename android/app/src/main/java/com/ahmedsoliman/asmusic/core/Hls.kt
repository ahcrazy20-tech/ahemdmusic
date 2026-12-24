package com.ahmedsoliman.asmusic.core

import java.net.URL

/**
 * Songs that come as a list of short pieces (an HLS playlist) instead of one file.
 * SoundCloud only works this way now, and YouTube keeps serving the pieces on networks
 * where it cuts the plain file off after the first megabyte.
 *
 * Pure text reading, so it is tested. [HlsDownload] fetches the pieces.
 */
object Hls {

    /** [init] = the header piece some lists need first; [seconds] = how long the song should be. */
    data class Playlist(val init: String?, val parts: List<String>, val seconds: Double)

    /** Null when this is not a complete, unprotected song: live, encrypted, or not a list at all. */
    fun parse(text: String, base: String): Playlist? {
        if (!text.trimStart().startsWith("#EXTM3U")) return null
        var init: String? = null
        var seconds = 0.0
        var whole = false
        val parts = ArrayList<String>()
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            when {
                l.isEmpty() -> {}
                l.startsWith("#EXT-X-KEY") -> if (attr(l, "METHOD") != "NONE") return null
                l.startsWith("#EXT-X-BYTERANGE") || l.startsWith("#EXT-X-STREAM-INF") -> return null
                l.startsWith("#EXT-X-MAP") -> {
                    if (init != null || attr(l, "BYTERANGE") != null) return null
                    init = absolute(base, attr(l, "URI") ?: return null)
                }
                l.startsWith("#EXTINF:") ->
                    seconds += l.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
                l == "#EXT-X-ENDLIST" || l == "#EXT-X-PLAYLIST-TYPE:VOD" -> whole = true
                !l.startsWith("#") -> parts.add(absolute(base, l) ?: return null)
            }
        }
        return if (whole && parts.isNotEmpty()) Playlist(init, parts, seconds) else null
    }

    /**
     * YouTube's top list → its best sound-only list. 234 is the same sound as the plain
     * m4a, 233 the low one. The original recording (marked default) wins over a dub.
     */
    fun bestAudio(master: String, base: String): String? = master.lineSequence()
        .filter { it.startsWith("#EXT-X-MEDIA:") && attr(it, "TYPE") == "AUDIO" && attr(it, "URI") != null }
        .maxWithOrNull(
            compareBy<String> { if (attr(it, "DEFAULT") == "YES") 1 else 0 }
                .thenBy { attr(it, "GROUP-ID")?.toIntOrNull() ?: 0 }
        )
        ?.let { absolute(base, attr(it, "URI")!!) }

    private fun attr(line: String, name: String): String? =
        Regex("(?:^|[:,])" + Regex.escape(name) + "=(?:\"([^\"]*)\"|([^,]*))").find(line)
            ?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }?.ifEmpty { null }

    private fun absolute(base: String, ref: String): String? =
        runCatching { URL(URL(base), ref).toString() }.getOrNull()?.takeIf { it.startsWith("https://") }
}
