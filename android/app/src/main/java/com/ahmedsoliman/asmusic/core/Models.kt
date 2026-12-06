package com.ahmedsoliman.asmusic.core

/**
 * Port of the iOS `Song` / `Playlist` models (MusicManager.swift).
 * Ids are stable strings derived from the file name, exactly like the iOS
 * `MusicManager.stableID(for:)` helper, so a re-scan never renumbers a library.
 */
data class Song(
    val id: String,
    val title: String,
    val artist: String = "AS Music",
    val path: String,
    val artworkUrl: String? = null,
    val sourceVid: String? = null,
    val genre: String? = null,
    val addedAt: Long = 0L,
    val sizeBytes: Long = 0L
)

data class Playlist(
    val id: String,
    val name: String,
    val songIds: List<String> = emptyList()
)

enum class RepeatMode { OFF, ALL, ONE }

/** Same six presets and gain curves as EQPreset in MusicManager.swift. */
enum class EqPreset(val label: String, val gains: List<Int>) {
    FLAT("Flat", listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)),
    BASS("Bass Boost", listOf(6, 7, 6, 4, 2, 0, 0, 0, 0, 0)),
    VOCAL("Vocal Boost", listOf(-2, -2, -1, 1, 3, 4, 4, 3, 1, 0)),
    ARABIC("Arabic/Maqaam", listOf(3, 3, 2, 1, 0, 1, 2, 3, 4, 3)),
    TREBLE("Treble Boost", listOf(0, 0, 0, 0, 0, 1, 3, 5, 6, 6)),
    ROCK("Rock", listOf(5, 4, 3, 1, -1, 1, 3, 4, 5, 5)),
    POP("Pop", listOf(-1, 1, 3, 4, 3, 1, -1, -1, 1, 2)),
    JAZZ("Jazz", listOf(3, 2, 1, 2, -2, -2, 0, 1, 3, 4)),
    CLASSICAL("Classical", listOf(4, 3, 2, 2, -1, -1, 0, 2, 3, 4)),
    ELECTRONIC("Electronic", listOf(5, 4, 1, 0, -2, 2, 1, 3, 5, 5)),
    HIPHOP("Hip-hop / Mahraganat", listOf(6, 5, 3, 3, 1, -1, 1, 1, 3, 3)),
    LOUDNESS("Loudness", listOf(5, 4, 1, 0, 0, 0, 0, 1, 4, 5)),
    SPEECH("Podcast / Speech", listOf(-3, -2, 0, 2, 4, 4, 3, 1, 0, -2)),
    BT_BUDS("Bluetooth buds", listOf(2, 3, 2, 0, 0, 1, 2, 2, 3, 1)),
    BT_OVER_EAR("Bluetooth over-ear", listOf(1, 2, 1, 0, 0, 0, 1, 2, 2, 1));

    companion object {
        fun from(name: String?): EqPreset = entries.firstOrNull { it.name == name } ?: FLAT
    }
}

enum class SortMode(val label: String) {
    TITLE("Title"),
    ARTIST("Artist"),
    RECENT("Recently added"),
    MOST_PLAYED("Most played")
}

/** A result from the Discover / Magic search (Piped `items`). */
data class SearchResult(
    val vid: String,
    val title: String,
    val artist: String,
    val thumbnail: String? = null,
    val durationSec: Int = 0,
    val source: String = "",
    /** Non-YouTube sources hand back a playable pseudo-URL (`ia://`, `sc://`, `http…`). */
    val directUrl: String? = null
)

fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val total = ms / 1000
    val m = total / 60
    val s = total % 60
    return "%d:%02d".format(m, s)
}

fun formatDuration(sec: Int): String = formatTime(sec * 1000L)
