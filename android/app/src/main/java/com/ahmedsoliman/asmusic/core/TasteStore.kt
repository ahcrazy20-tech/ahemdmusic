package com.ahmedsoliman.asmusic.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Remembers how each listen ended (skip / partial / complete, see [TasteModel]) and the
 * songs you hearted, streamed ones included, in files/taste.json. Library favourites
 * count as likes too. The [TasteModel.Profile] is rebuilt lazily after a change.
 */
object TasteStore {

    private const val MAX = 4000
    private lateinit var file: File
    private val listens = ArrayList<TasteModel.Listen>()
    /** song key -> artist, for hearts given while streaming. */
    private val liked = LinkedHashMap<String, String>()
    @Volatile private var cached: TasteModel.Profile? = null
    @Volatile private var cachedAt = 0L
    /** Library favourites, supplied by the app (song key -> artist). */
    @Volatile var favorites: () -> Map<String, String> = { emptyMap() }

    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "taste-io").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "taste.json")
        runCatching {
            if (!file.exists()) return@runCatching
            val o = JSONObject(file.readText())
            val arr = o.optJSONArray("l") ?: JSONArray()
            synchronized(this) {
                listens.clear()
                for (i in 0 until arr.length()) {
                    val e = arr.optJSONObject(i) ?: continue
                    val out = TasteModel.Outcome.values().getOrNull(e.optInt("o")) ?: continue
                    listens.add(TasteModel.Listen(e.optString("k"), e.optString("a"), e.optString("t"), e.optLong("at"), e.optInt("h"), out))
                }
                val likes = o.optJSONObject("likes") ?: JSONObject()
                liked.clear()
                likes.keys().forEach { k -> liked[k] = likes.optString(k) }
            }
        }.onFailure { CrashLog.note("taste: load failed ${it.message}") }
    }

    /**
     * Records how a listen ended. Returns the outcome (null = too short to mean anything).
     * Streams and downloads of the same song share one key.
     */
    fun record(title: String, artist: String, listenedMs: Long, durationMs: Long, endedNaturally: Boolean, at: Long = System.currentTimeMillis()): TasteModel.Listen? {
        if (!::file.isInitialized || title.isBlank()) return null
        val out = TasteModel.outcome(listenedMs, durationMs, endedNaturally) ?: return null
        val hour = Calendar.getInstance().apply { timeInMillis = at }.get(Calendar.HOUR_OF_DAY)
        val l = TasteModel.Listen(TasteModel.songKey(title, artist), artist, title, at, hour, out)
        synchronized(this) {
            listens.add(l)
            while (listens.size > MAX) listens.removeAt(0)
            cached = null
        }
        persist()
        return l
    }

    fun isLiked(title: String, artist: String): Boolean = synchronized(this) { TasteModel.songKey(title, artist) in liked }

    /** Heart for a streamed song (library songs use the library's favourites). */
    fun toggleLike(title: String, artist: String): Boolean {
        val k = TasteModel.songKey(title, artist)
        val now = synchronized(this) {
            val on = if (k in liked) { liked.remove(k); false } else { liked[k] = artist; true }
            cached = null
            on
        }
        persist()
        return now
    }

    /** The current profile; rebuilt after a change, or hourly so the decay keeps moving. */
    fun profile(): TasteModel.Profile {
        val now = System.currentTimeMillis()
        cached?.let { if (now - cachedAt < 3600_000L) return it }
        val (ls, likes) = synchronized(this) { listens.toList() to LinkedHashMap(liked) }
        val favs = runCatching { favorites() }.getOrDefault(emptyMap())
        val p = runCatching { TasteModel.build(ls, likes + favs, now) }.getOrDefault(TasteModel.EMPTY)
        cached = p
        cachedAt = now
        return p
    }

    /** Call when library favourites change. */
    fun invalidate() { cached = null }

    fun partNow(): Int = TasteModel.daypart(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))

    fun digest(): String = runCatching { TasteModel.digest(profile(), partNow()) }.getOrDefault("")

    fun count(): Int = synchronized(this) { listens.size }

    @Synchronized
    fun clear() {
        listens.clear()
        liked.clear()
        cached = null
        persist()
    }

    private fun persist() {
        val (ls, likes) = synchronized(this) { listens.toList() to LinkedHashMap(liked) }
        io.execute {
            runCatching {
                val arr = JSONArray()
                ls.forEach {
                    arr.put(JSONObject().put("k", it.key).put("a", it.artist).put("t", it.title)
                        .put("at", it.at).put("h", it.hour).put("o", it.outcome.ordinal))
                }
                val lk = JSONObject()
                likes.forEach { (k, a) -> lk.put(k, a) }
                AtomicFile.write(file, JSONObject().put("l", arr).put("likes", lk).toString())
            }
        }
    }
}
