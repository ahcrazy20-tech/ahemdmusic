package com.ahmedsoliman.asmusic.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Songs the person deleted or said "not interested" about. They never come back in
 * suggestions, mixes, radio or new releases, until shown again from Settings.
 */
object Dismissed {
    class Item(val key: String, val title: String, val artist: String, val vid: String)

    private var p: android.content.SharedPreferences? = null
    private var items: List<Item> = emptyList()
    val version = MutableStateFlow(0)

    fun init(ctx: Context) {
        if (p != null) return
        p = ctx.getSharedPreferences("asmusic_dismissed", Context.MODE_PRIVATE)
        items = runCatching {
            val a = JSONArray(p!!.getString("items", "[]"))
            (0 until a.length()).map { a.getJSONObject(it) }
                .map { Item(it.optString("k"), it.optString("t"), it.optString("a"), it.optString("v")) }
        }.getOrDefault(emptyList())
    }

    private fun keyOf(title: String, artist: String) = Dedupe.normalize(title) + "|" + Dedupe.normalize(artist)

    @Synchronized
    private fun save() {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().put("k", it.key).put("t", it.title).put("a", it.artist).put("v", it.vid)) }
        p?.edit()?.putString("items", a.toString())?.apply()
        version.value = version.value + 1
    }

    @Synchronized
    fun add(title: String, artist: String, vid: String?) {
        val k = keyOf(title, artist)
        if (items.any { it.key == k }) return
        items = items + Item(k, title, artist, vid.orEmpty())
        save()
    }

    @Synchronized
    fun remove(title: String, artist: String, vid: String?) {
        val k = keyOf(title, artist)
        val n = items.filterNot { it.key == k || (!vid.isNullOrBlank() && it.vid == vid) }
        if (n.size != items.size) { items = n; save() }
    }

    @Synchronized fun remove(item: Item) { items = items.filterNot { it === item }; save() }
    @Synchronized fun clear() { items = emptyList(); save() }
    fun all(): List<Item> = items
    fun pairs(): List<Pair<String, String>> = items.map { it.title to it.artist }
    fun vids(): List<String> = items.map { it.vid }.filter { it.isNotBlank() }

    // ------------------------------------------------ artists ("not interested")

    private var artistList: List<String>? = null

    /** Artists never to suggest again in "Artists you might like". */
    @Synchronized fun artists(): List<String> = artistList ?: runCatching {
        val a = JSONArray(p?.getString("artists", "[]") ?: "[]")
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList()).also { artistList = it }

    @Synchronized fun addArtist(name: String) {
        val n = name.trim()
        if (n.isEmpty() || artists().any { it.equals(n, true) }) return
        setArtists(artists() + n)
    }

    @Synchronized fun removeArtist(name: String) = setArtists(artists().filterNot { it.equals(name, true) })

    @Synchronized private fun setArtists(list: List<String>) {
        artistList = list
        p?.edit()?.putString("artists", JSONArray(list).toString())?.apply()
        version.value = version.value + 1
    }
}
