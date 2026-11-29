package com.ahmedsoliman.asmusic.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Follow an artist and the app keeps an eye out for tracks you don't own yet.
 *
 * Deliberately simple and offline-friendly: for each followed name it runs the normal
 * multi-source search, drops anything already in the library (or already seen and
 * dismissed), and hands back the rest. The Magic DL tab can queue them with one tap,
 * or "Auto-download" can do it unattended.
 */
class Follow(ctx: Context) {

    private val p = ctx.getSharedPreferences("asmusic_follow", Context.MODE_PRIVATE)

    fun artists(): List<String> = runCatching {
        val arr = JSONArray(p.getString("artists", "[]"))
        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    fun isFollowing(name: String) = artists().any { it.equals(name.trim(), true) }

    fun toggle(name: String) {
        val n = name.trim()
        if (n.isBlank()) return
        val list = artists().toMutableList()
        if (!list.removeIf { it.equals(n, true) }) list.add(n)
        p.edit().putString("artists", JSONArray(list).toString()).apply()
    }

    var autoDownload: Boolean
        get() = p.getBoolean("auto", false)
        set(v) = p.edit().putBoolean("auto", v).apply()

    private fun seen(): MutableSet<String> =
        p.getStringSet("seen", emptySet())!!.toMutableSet()

    fun markSeen(ids: Collection<String>) {
        val s = seen(); s.addAll(ids)
        p.edit().putStringSet("seen", s.take(2000).toSet()).apply()
    }

    fun lastCheck(): Long = p.getLong("last_check", 0)

    /** Blocking — run it off the main thread. */
    fun check(library: Library, onStage: (String) -> Unit = {}): List<SearchResult> {
        val names = artists()
        if (names.isEmpty()) return emptyList()
        val have = library.songs.value.map { "${it.artist} ${it.title}".lowercase() }
        val known = seen()
        val out = LinkedHashMap<String, SearchResult>()

        names.forEachIndexed { i, artist ->
            onStage("Checking ${i + 1}/${names.size}: $artist")
            SearchEngine.search(artist, budgetSec = 10).take(12).forEach { r ->
                val key = r.vid.ifBlank { r.title }
                val dup = have.any { it.contains(r.title.lowercase().take(24)) }
                if (!dup && key !in known && key !in out) out[key] = r
            }
        }
        p.edit().putLong("last_check", System.currentTimeMillis()).apply()
        return out.values.toList()
    }

    /** Store metadata for the UI: last result count per artist. */
    fun remember(json: JSONObject) = p.edit().putString("state", json.toString()).apply()
}
