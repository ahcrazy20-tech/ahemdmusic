package com.ahmedsoliman.asmusic.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * The online queue as text, so closing the app doesn't lose it. Only what is needed to find
 * the songs again: their links are gone within minutes. No Android; tested in OnlineQueueTest.
 */
object OnlineQueue {

    /** Songs kept around the one playing. */
    const val KEEP = 80

    fun key(r: SearchResult): String = r.vid.ifBlank { r.directUrl ?: r.title }

    fun write(queue: List<SearchResult>, index: Int): String {
        val from = (index - KEEP / 4).coerceIn(0, (queue.size - KEEP).coerceAtLeast(0))
        val arr = JSONArray()
        queue.drop(from).take(KEEP).forEach { r ->
            arr.put(JSONObject().put("v", r.vid).put("t", r.title).put("a", r.artist).put("d", r.durationSec).put("s", r.source).apply {
                r.thumbnail?.let { put("i", it) }
                r.directUrl?.let { put("u", it) }
            })
        }
        return arr.toString()
    }

    fun read(text: String?): List<SearchResult> = runCatching {
        val arr = JSONArray(text ?: return emptyList())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val r = SearchResult(
                o.optString("v"), o.optString("t"), o.optString("a"), o.optString("i").ifBlank { null },
                o.optInt("d"), o.optString("s"), o.optString("u").ifBlank { null }
            )
            r.takeIf { it.title.isNotBlank() && (it.vid.isNotBlank() || it.directUrl != null) }
        }
    }.getOrDefault(emptyList())
}
