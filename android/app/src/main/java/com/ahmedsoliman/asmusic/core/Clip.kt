package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.net.ConnectivityManager
import com.ahmedsoliman.asmusic.AsMusicApp

/** Finds the video clip of a song; `ClipActivity` shows it. Which clip belongs to a song is remembered. */
object Clip {
    private fun prefs(app: AsMusicApp) = app.getSharedPreferences("asmusic_clips", Context.MODE_PRIVATE)
    private fun key(s: Song) = DupMatch.normalize("${s.title} ${s.artist}").ifEmpty { s.id }

    /** Every video that is this song, the best first; empty = none. Blocking, needs the internet. */
    fun find(app: AsMusicApp, s: Song, durationMs: Long): List<ClipPick.Found> {
        val artist = s.artist.takeIf { !TagFixer.suspicious(it) }.orEmpty()
        val seconds = (durationMs / 1000).toInt()
        val seen = LinkedHashMap<String, ClipPick.Found>()
        for (q in listOf("$artist ${s.title} official video", "$artist ${s.title} كليب")) {
            val l = runCatching { DeviceExtractor.searchVideos(q.trim()) }.getOrNull().orEmpty()
                .ifEmpty { runCatching { SearchEngine.videos(q.trim()) }.getOrNull().orEmpty().map { ClipPick.Found(it.vid, it.title, it.artist, it.durationSec) } }
            l.forEach { seen.putIfAbsent(it.vid, it) }
            if (ClipPick.sure(ClipPick.ranked(s.title, artist, seconds, seen.values.toList()).firstOrNull())) break
        }
        val l = ClipPick.ranked(s.title, artist, seconds, seen.values.toList()).toMutableList()
        // the video a song was downloaded from always shows something of it
        SongFacts.vidOf(s).takeIf { v -> v.length == 11 && l.none { it.vid == v } }?.let { l += ClipPick.Found(it, s.title, s.artist, seconds) }
        val chosen = prefs(app).getString(key(s), null) ?: return l
        return l.sortedByDescending { it.vid == chosen }
    }

    fun remember(app: AsMusicApp, s: Song, vid: String) = prefs(app).edit().putString(key(s), vid).apply()

    /** Lines of the picture: enough for a phone, less when the data is paid for. */
    fun lines(ctx: Context): Int {
        val paid = runCatching { (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered }.getOrDefault(false)
        return if (paid) 480 else 720
    }
}
