package com.ahmedsoliman.asmusic.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Converter sites that answered with whole songs on 2026-12-27, when cnvmp3 and the
 * Mp3Juice worker were both gone (`scripts/candidate_check.py` measures them):
 *
 *   yttowav    starts a job, then says when the file is ready
 *   ytdl-neww  one question, one answer
 *   api-cloud  "pending" means ask again. mp3 128k, five songs a minute
 *
 * They all start from the same YouTube sound this phone gets by itself, so they are the
 * way out when YouTube refuses the phone, not a way to better sound. The first two hand
 * over that sound as it is (AAC 130k .m4a), so it is what we ask for: their "320k" mp3 is
 * the same sound squeezed a second time, in a file more than twice as big.
 */
object Converters {

    const val YTTOWAV = "yttowav"
    const val YTNEWW = "ytdl-neww"
    const val APICLOUD = "api-cloud"
    val NAMES = listOf(YTTOWAV, YTNEWW, APICLOUD)

    /** The ones that give the sound as YouTube has it. */
    val ORIGINAL = listOf(YTTOWAV, YTNEWW)

    private const val WAV_API = "https://api.yttowav.net"
    private const val WAV_REFERER = "https://yttowav.net/"

    fun resolve(name: String, vid: String): Resolver.Resolved? = when (name) {
        YTTOWAV -> yttowav(vid)
        YTNEWW -> ytneww(vid)
        APICLOUD -> apicloud(vid)
        else -> null
    }

    private fun watch(vid: String) = Net.enc("https://www.youtube.com/watch?v=$vid")

    private fun yttowav(vid: String): Resolver.Resolved? {
        val job = Net.getJson("https://yttowav.net/convert.php?url=${watch(vid)}&format=m4a", 25000, WAV_REFERER) ?: return null
        val id = job.optString("job_id", "").ifBlank { return null }
        var way = "wait"
        var silent = 0
        repeat(60) {
            val p = Net.getJson("$WAV_API/api/$way/${Net.enc(id)}", 25000, WAV_REFERER)
            if (p == null) {
                // a finished job is only known under the other address
                way = if (way == "wait") "status" else "wait"
                if (++silent > 4) return null
            } else {
                silent = 0
                if (failed(p)) return null
                link(p, WAV_API)?.let { return checked(it, "m4a", YTTOWAV, WAV_REFERER, job.optJSONObject("video_info")?.optString("title")) }
            }
            Thread.sleep(800)
        }
        return null
    }

    private fun ytneww(vid: String): Resolver.Resolved? {
        val base = "https://ytdl-neww.vercel.app"
        val j = Net.getJson("$base/api/v2/ytmp3?url=${watch(vid)}&quality=m4a", 45000) ?: return null
        return link(j, base)?.let { checked(it, "m4a", YTNEWW, null, j.optString("title")) }
    }

    private fun apicloud(vid: String): Resolver.Resolved? {
        val base = "https://api-cloud.my.id"
        repeat(8) {
            val j = Net.getJson("$base/downloader/ytmp3?url=${watch(vid)}", 40000) ?: return null
            if (!pending(j)) return link(j, base)?.let { checked(it, "mp3", APICLOUD, null, j.optJSONObject("result")?.optString("title")) }
            Thread.sleep(3000)
        }
        return null
    }

    private fun checked(url: String, ext: String, name: String, referer: String?, title: String?): Resolver.Resolved? =
        if (Net.probeForAudio(url, referer, 20000)) Resolver.Resolved(url, ext, name, referer, title?.ifBlank { null }) else null

    // ------------------------------------------------ reading the answers (pure, tested)

    fun pending(j: JSONObject): Boolean = j.optJSONObject("result")?.optBoolean("pending", false) == true

    fun failed(j: JSONObject): Boolean {
        val e = j.opt("error")
        val bad = e != null && e != JSONObject.NULL && e != false && e != 0 && e.toString().isNotBlank()
        return bad || j.optString("status").lowercase() in setOf("error", "failed")
    }

    private val LINK_KEYS = listOf("download_url", "downloadUrl", "proxyUrl", "mp3Url", "download", "url", "link")

    /**
     * The file's address, wherever the answer keeps it. The same answer often repeats the
     * YouTube address and the cover, and those must never be taken for the song.
     */
    fun link(j: JSONObject, base: String): String? {
        for (k in LINK_KEYS) {
            val s = j.opt(k) as? String ?: continue
            val u = if (s.startsWith("/") && !s.startsWith("//")) base + s else s
            if (u.startsWith("https://") && !notASong.containsMatchIn(u)) return u
        }
        for (k in j.keys()) when (val v = j.opt(k)) {
            is JSONObject -> link(v, base)?.let { return it }
            is JSONArray -> for (i in 0 until v.length()) v.optJSONObject(i)?.let { o -> link(o, base)?.let { return it } }
        }
        return null
    }

    private val notASong = Regex("""^https://([a-z.]*youtube\.com|youtu\.be|[a-z0-9.]*ytimg\.com|[a-z0-9.]*ggpht\.com)/|\.(jpe?g|png|webp)(\?|$)""", RegexOption.IGNORE_CASE)
}
