package com.ahmedsoliman.asmusic.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.StringReader
import java.net.URLEncoder

/**
 * Extra things to listen to, all from free public sources with no key:
 * online radio (radio-browser.info), Quran recitations by reciter (mp3quran.net) and
 * podcasts (Apple's podcast directory + the show's own RSS feed). Everything becomes a
 * [SearchResult] with a direct stream URL, so the normal player, queue and downloader
 * handle it.
 */
object Content {

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------------------------------------------------------------- radio

    fun radio(query: String, tag: String = "", country: String = ""): List<SearchResult> {
        val qs = buildString {
            append("limit=40&hidebroken=true&order=clickcount&reverse=true")
            if (query.isNotBlank()) append("&name=${enc(query.trim())}")
            if (tag.isNotBlank()) append("&tag=${enc(tag)}")
            if (country.isNotBlank()) append("&countrycode=$country")
        }
        for (host in listOf("de1", "nl1", "at1")) {
            val body = Net.getString("https://$host.api.radio-browser.info/json/stations/search?$qs", 10000) ?: continue
            val arr = runCatching { JSONArray(body) }.getOrNull() ?: continue
            val out = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url_resolved").ifBlank { o.optString("url") }
                if (url.isBlank() || o.optInt("hls", 0) == 1) return@mapNotNull null
                SearchResult(
                    vid = "radio:" + o.optString("stationuuid"),
                    title = o.optString("name").trim().ifBlank { return@mapNotNull null },
                    artist = listOf(o.optString("countrycode"), o.optString("tags").split(',').take(2).joinToString(", "))
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    thumbnail = o.optString("favicon").ifBlank { null },
                    source = "Radio",
                    directUrl = url
                )
            }
            if (out.isNotEmpty()) return out
        }
        return emptyList()
    }

    // ---------------------------------------------------------------- quran

    data class Reciter(val id: Int, val name: String, val riwaya: String, val server: String, val surahs: List<Int>)

    @Volatile private var reciterCache: List<Reciter>? = null
    @Volatile private var surahNames: Map<Int, String>? = null

    fun reciters(): List<Reciter> {
        reciterCache?.let { return it }
        val j = Net.getJson("https://mp3quran.net/api/v3/reciters?language=ar", 15000) ?: return emptyList()
        val arr = j.optJSONArray("reciters") ?: return emptyList()
        val out = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val m = o.optJSONArray("moshaf") ?: return@mapNotNull null
            val best = (0 until m.length()).mapNotNull { m.optJSONObject(it) }.maxByOrNull { it.optInt("surah_total") }
                ?: return@mapNotNull null
            Reciter(
                o.optInt("id"), o.optString("name"), best.optString("name"), best.optString("server"),
                best.optString("surah_list").split(',').mapNotNull { it.trim().toIntOrNull() }
            )
        }
        if (out.isNotEmpty()) reciterCache = out
        return out
    }

    fun surahName(n: Int): String {
        if (surahNames == null) {
            val j = Net.getJson("https://mp3quran.net/api/v3/suwar?language=ar", 15000)
            val arr = j?.optJSONArray("suwar")
            if (arr != null) surahNames = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .associate { it.optInt("id") to it.optString("name") }
        }
        return surahNames?.get(n) ?: "سورة $n"
    }

    fun surahResult(r: Reciter, n: Int): SearchResult = SearchResult(
        vid = "quran:${r.id}:$n",
        title = surahName(n),
        artist = r.name,
        source = "Quran",
        directUrl = r.server.trimEnd('/') + "/" + n.toString().padStart(3, '0') + ".mp3"
    )

    // -------------------------------------------------------------- podcasts

    data class Podcast(val title: String, val author: String, val feed: String, val art: String?)

    fun podcasts(query: String): List<Podcast> {
        val j = Net.getJson("https://itunes.apple.com/search?media=podcast&limit=25&term=${enc(query.trim())}", 12000) ?: return emptyList()
        val arr = j.optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { o ->
            val feed = o.optString("feedUrl")
            if (feed.isBlank()) null
            else Podcast(o.optString("collectionName"), o.optString("artistName"), feed, o.optString("artworkUrl600").ifBlank { null })
        }
    }

    fun episodes(p: Podcast): List<SearchResult> {
        val xml = Net.getString(p.feed, 20000) ?: return emptyList()
        val out = ArrayList<SearchResult>()
        runCatching {
            val x = android.util.Xml.newPullParser()
            x.setInput(StringReader(xml))
            var ev = x.eventType
            var inItem = false
            var title = ""; var url = ""; var dur = 0
            while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT && out.size < 40) {
                if (ev == org.xmlpull.v1.XmlPullParser.START_TAG) {
                    val n = x.name
                    when {
                        n == "item" -> { inItem = true; title = ""; url = ""; dur = 0 }
                        inItem && n == "title" -> title = x.nextText()
                        inItem && n == "enclosure" -> url = x.getAttributeValue(null, "url").orEmpty()
                        inItem && n.endsWith("duration") -> dur = parseDuration(x.nextText())
                    }
                } else if (ev == org.xmlpull.v1.XmlPullParser.END_TAG && x.name == "item") {
                    if (url.isNotBlank()) out.add(
                        SearchResult(
                            vid = "pod:" + url.hashCode(), title = title.trim().ifBlank { "Episode" },
                            artist = p.title, thumbnail = p.art, durationSec = dur, source = "Podcast", directUrl = url
                        )
                    )
                    inItem = false
                }
                ev = x.next()
            }
        }
        return out
    }

    private fun parseDuration(s: String): Int {
        val parts = s.trim().split(':').mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            1 -> parts[0]
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    // ------------------------------------------------- playlist text import

    /** Song lines out of pasted text: "Artist - Title", numbering and bullets removed. */
    fun linesFrom(text: String): List<String> = text.lines()
        .map { it.trim().replace(Regex("^[\\d]+[.)\\-\\s]+"), "").replace(Regex("^[•*\\-–]\\s*"), "").trim() }
        .filter { it.length >= 3 }.distinct().take(120)

    /** Titles from a public Spotify playlist link (the web player's embed page). Null if it can't be read. */
    fun spotifyLines(url: String): List<String>? {
        val id = Regex("playlist/([A-Za-z0-9]+)").find(url)?.groupValues?.get(1) ?: return null
        val html = Net.getString("https://open.spotify.com/embed/playlist/$id", 15000) ?: return null
        val pairs = Regex("\"title\":\"([^\"]{1,120})\",\"subtitle\":\"([^\"]{0,120})\"").findAll(html)
            .map { "${it.groupValues[2]} - ${it.groupValues[1]}".replace("\\u0026", "&").replace("\\\"", "\"") }
            .distinct().toList()
        return pairs.ifEmpty { null }
    }
}
