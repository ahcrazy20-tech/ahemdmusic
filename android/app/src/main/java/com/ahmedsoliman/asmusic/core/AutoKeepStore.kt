package com.ahmedsoliman.asmusic.core

/** SharedPreferences-backed counts for [AutoKeep]. */
class AutoKeepStore(ctx: android.content.Context) {
    private val p = ctx.getSharedPreferences("asmusic_autokeep", android.content.Context.MODE_PRIVATE)

    private fun load(): Map<String, List<Long>> = runCatching {
        val o = org.json.JSONObject(p.getString("plays", "{}") ?: "{}")
        o.keys().asSequence().associateWith { k ->
            val a = o.getJSONArray(k)
            (0 until a.length()).map { a.getLong(it) }
        }
    }.getOrDefault(emptyMap())

    private fun kept(): Set<String> = p.getStringSet("kept", emptySet()) ?: emptySet()

    /** Counts one listen; true when the track just earned a download. */
    @Synchronized
    fun listen(key: String, threshold: Int, now: Long = System.currentTimeMillis()): Boolean {
        val kept = kept()
        val (plays, fire) = AutoKeep.record(load(), kept, key, now, threshold)
        val o = org.json.JSONObject()
        plays.forEach { (k, v) -> o.put(k, org.json.JSONArray(v)) }
        val e = p.edit().putString("plays", o.toString())
        if (fire) e.putStringSet("kept", (kept + key).toList().takeLast(AutoKeep.MAX_ENTRIES).toSet())
        e.apply()
        return fire
    }
}
