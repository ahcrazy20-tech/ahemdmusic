package com.ahmedsoliman.asmusic.core

internal object ResultRules {
    fun unrequested(query: String, labels: List<String>): List<String> {
        val q = " " + Dedupe.normalize(query) + " "
        return labels.map { " " + Dedupe.normalize(it) + " " }.filterNot { q.contains(it) }
    }

    fun matches(title: String, labels: List<String>): Boolean {
        val t = " " + Dedupe.normalize(title) + " "
        return labels.any { t.contains(it) }
    }

    // Keep the first ranked version. Distinct artists may share a title.
    fun <T> unique(items: List<T>, id: (T) -> String, title: (T) -> String, artist: (T) -> String): List<T> {
        val ids = HashSet<String>()
        val songs = HashSet<Pair<String, String>>()
        return items.filter { item ->
            val key = Dedupe.normalize(title(item)) to Dedupe.normalize(artist(item))
            val vid = id(item)
            val known = key.first.isNotBlank() && key.second.isNotBlank()
            if ((vid.isNotBlank() && vid in ids) || (known && key in songs)) false
            else {
                if (vid.isNotBlank()) ids.add(vid)
                if (known) songs.add(key)
                true
            }
        }
    }
}
