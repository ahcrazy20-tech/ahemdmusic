package com.ahmedsoliman.asmusic.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Ten new songs every week, picked from what you already like (the For You feed) but
 * never ones you own. The set is fixed for the whole week so it doesn't shuffle under
 * you; each can be previewed before downloading.
 */
object WeeklyPicks {

    data class Week(val key: String, val items: List<SearchResult>)

    private lateinit var file: File

    fun init(ctx: Context) { file = File(ctx.filesDir, "weekly.json") }

    fun weekKey(): String {
        val c = Calendar.getInstance().apply { firstDayOfWeek = Calendar.SATURDAY }
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.WEEK_OF_YEAR)}"
    }

    fun cached(): Week? = runCatching {
        val o = JSONObject(file.readText())
        if (o.optString("week") != weekKey()) return null
        val a = o.getJSONArray("items")
        Week(o.getString("week"), (0 until a.length()).map { ForYou.resultFrom(a.getJSONObject(it)) })
    }.getOrNull()

    /** Blocking. Returns this week's picks, building them the first time. */
    fun get(library: Library, ai: AiCore?, follow: Follow?, force: Boolean = false): Week {
        if (!force) cached()?.let { return it }
        if (ForYou.feed.value == null) ForYou.refresh(library, ai, follow, force = true)
        val owned = ForYou.Owned(library)
        val feed = ForYou.feed.value
        val perArtist = HashMap<String, Int>()
        val picks = ArrayList<SearchResult>()
        // round-robin across sections so one artist doesn't take the whole list
        val lists = feed?.sections?.map { it.items.toMutableList() }.orEmpty()
        var progressed = true
        while (picks.size < 10 && progressed) {
            progressed = false
            for (l in lists) {
                val r = l.firstOrNull() ?: continue
                l.removeAt(0); progressed = true
                val ak = Dedupe.normalize(r.artist)
                if (owned.has(r) || picks.any { it.vid == r.vid && r.vid.isNotBlank() }) continue
                if ((perArtist[ak] ?: 0) >= 2) continue
                perArtist[ak] = (perArtist[ak] ?: 0) + 1
                picks += r
                if (picks.size >= 10) break
            }
        }
        val w = Week(weekKey(), picks)
        runCatching {
            file.writeText(JSONObject().put("week", w.key).put("items", JSONArray(w.items.map { ForYou.resultJson(it) })).toString())
        }
        return w
    }
}
