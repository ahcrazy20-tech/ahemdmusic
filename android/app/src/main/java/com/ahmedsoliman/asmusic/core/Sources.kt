package com.ahmedsoliman.asmusic.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Extra *sources*, not just extra converters.
 *
 * Every YouTube backend depends on a third-party converter that can rate-limit or die.
 * These two don't: they hand back a plain audio URL that the chunked downloader can
 * pull straight away, so there is always a path that works.
 *
 *  · **Internet Archive** — verified live: `advancedsearch.php` → `metadata/<id>` →
 *    `https://<server><dir>/<file>`. Enormous free/public-domain catalogue, direct MP3s,
 *    no conversion, no rate limit.
 *  · **SoundCloud** — ported from `ExtractorKit.SoundCloudResolver`: scrape a `client_id`
 *    out of the site's JS bundles, search the v2 API, pick the `progressive` transcoding
 *    and ask it for the real media URL. Direct MP3 again, no converter in the middle.
 */
object Sources {

    // ------------------------------------------------------------- Archive.org

    object Archive {
        fun search(query: String, limit: Int = 8): List<SearchResult> {
            val q = URLEncoder.encode("mediatype:(audio) AND ($query)", "UTF-8")
            val url = "https://archive.org/advancedsearch.php?q=$q" +
                "&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=creator&rows=$limit&page=1&output=json"
            val body = Net.getString(url, 15000) ?: return emptyList()
            val docs = runCatching {
                JSONObject(body).optJSONObject("response")?.optJSONArray("docs")
            }.getOrNull() ?: return emptyList()

            val out = ArrayList<SearchResult>()
            for (i in 0 until docs.length()) {
                val d = docs.optJSONObject(i) ?: continue
                val id = d.optString("identifier", "")
                if (id.isBlank()) continue
                out.add(
                    SearchResult(
                        vid = "ia:$id",
                        title = d.optString("title", id),
                        artist = creatorOf(d).ifBlank { "Internet Archive" },
                        thumbnail = "https://archive.org/services/img/$id",
                        source = "Archive",
                        directUrl = "ia://$id"          // resolved lazily, see [resolve]
                    )
                )
            }
            return out
        }

        private fun creatorOf(d: JSONObject): String = when (val c = d.opt("creator")) {
            is String -> c
            is JSONArray -> c.optString(0, "")
            else -> ""
        }

        /** `ia://<identifier>` → a real audio file URL inside that item. */
        fun resolve(identifier: String): Pair<String, String>? {
            val body = Net.getString("https://archive.org/metadata/$identifier", 15000) ?: return null
            val j = runCatching { JSONObject(body) }.getOrNull() ?: return null
            val server = j.optString("server", "archive.org")
            val dir = j.optString("dir", "")
            val files = j.optJSONArray("files") ?: return null

            var best: JSONObject? = null
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val name = f.optString("name", "").lowercase()
                val ok = name.endsWith(".mp3") || name.endsWith(".m4a") ||
                    name.endsWith(".ogg") || name.endsWith(".flac")
                if (!ok) continue
                val size = f.optString("size", "0").toLongOrNull() ?: 0
                val bestSize = best?.optString("size", "0")?.toLongOrNull() ?: -1
                // prefer the biggest ordinary audio file (usually the full track)
                if (size > bestSize) best = f
            }
            val file = best ?: return null
            val name = file.optString("name", "")
            val ext = name.substringAfterLast('.', "mp3")
            val url = "https://$server$dir/" + name.split("/").joinToString("/") {
                URLEncoder.encode(it, "UTF-8").replace("+", "%20")
            }
            return url to ext
        }
    }

    // -------------------------------------------------------------- SoundCloud

    object SoundCloud {
        @Volatile
        private var clientId: String? = null

        /** yt-dlp-style scrape: find a client_id inside the site's JS bundles. */
        fun clientId(): String? {
            clientId?.let { return it }
            val html = Net.getString("https://soundcloud.com/", 15000) ?: return null
            Regex("""client_id\s*[:=]\s*"([a-zA-Z0-9]{20,60})"""").find(html)?.let {
                clientId = it.groupValues[1]; return clientId
            }
            val scripts = Regex("""src="(https://[a-z0-9\-.]*sndcdn\.com/assets/[^"]+\.js)"""")
                .findAll(html).map { it.groupValues[1] }.toList().reversed()
            for (s in scripts.take(6)) {
                val js = Net.getString(s, 15000) ?: continue
                Regex("""client_id\s*[:=]\s*"([a-zA-Z0-9]{20,60})"""").find(js)?.let {
                    clientId = it.groupValues[1]; return clientId
                }
            }
            return null
        }

        fun search(query: String, limit: Int = 8): List<SearchResult> {
            val cid = clientId() ?: return emptyList()
            val q = URLEncoder.encode(query, "UTF-8")
            val body = Net.getString(
                "https://api-v2.soundcloud.com/search/tracks?q=$q&client_id=$cid&limit=$limit", 15000
            ) ?: return emptyList()
            val arr = runCatching { JSONObject(body).optJSONArray("collection") }.getOrNull()
                ?: return emptyList()

            val out = ArrayList<SearchResult>()
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                val transcodings = t.optJSONObject("media")?.optJSONArray("transcodings") ?: continue
                var progressive: String? = null
                for (k in 0 until transcodings.length()) {
                    val tr = transcodings.optJSONObject(k) ?: continue
                    if (tr.optJSONObject("format")?.optString("protocol") == "progressive") {
                        progressive = tr.optString("url", ""); break
                    }
                }
                if (progressive.isNullOrBlank()) continue
                out.add(
                    SearchResult(
                        vid = "sc:" + t.optLong("id"),
                        title = t.optString("title", "SoundCloud track"),
                        artist = t.optJSONObject("user")?.optString("username", "SoundCloud") ?: "SoundCloud",
                        thumbnail = t.optString("artwork_url", "").ifBlank { null },
                        durationSec = (t.optLong("duration", 0) / 1000).toInt(),
                        source = "SoundCloud",
                        directUrl = "sc://$progressive"
                    )
                )
            }
            return out
        }

        /** `sc://<transcoding url>` → the real media URL (valid for a few minutes). */
        fun resolve(transcodingUrl: String): String? {
            val cid = clientId() ?: return null
            val body = Net.getString("$transcodingUrl?client_id=$cid", 15000) ?: return null
            return runCatching { JSONObject(body).optString("url", "").ifBlank { null } }.getOrNull()
        }

        /** A shared SoundCloud link (`soundcloud.com/artist/track`) → playable result. */
        fun resolvePage(pageUrl: String): SearchResult? {
            val cid = clientId() ?: return null
            val body = Net.getString(
                "https://api-v2.soundcloud.com/resolve?url=" +
                    URLEncoder.encode(pageUrl, "UTF-8") + "&client_id=$cid", 15000
            ) ?: return null
            val t = runCatching { JSONObject(body) }.getOrNull() ?: return null
            val transcodings = t.optJSONObject("media")?.optJSONArray("transcodings") ?: return null
            for (k in 0 until transcodings.length()) {
                val tr = transcodings.optJSONObject(k) ?: continue
                if (tr.optJSONObject("format")?.optString("protocol") == "progressive") {
                    return SearchResult(
                        vid = "sc:" + t.optLong("id"),
                        title = t.optString("title", "SoundCloud track"),
                        artist = t.optJSONObject("user")?.optString("username", "SoundCloud") ?: "SoundCloud",
                        thumbnail = t.optString("artwork_url", "").ifBlank { null },
                        durationSec = (t.optLong("duration", 0) / 1000).toInt(),
                        source = "SoundCloud",
                        directUrl = "sc://" + tr.optString("url", "")
                    )
                }
            }
            return null
        }
    }

    /** Turns a source-specific pseudo URL into something downloadable. */
    fun resolveDirect(directUrl: String): Resolver.Resolved? = when {
        directUrl.startsWith("ia://") -> Archive.resolve(directUrl.removePrefix("ia://"))
            ?.let { (url, ext) -> Resolver.Resolved(url, ext, "Archive", null) }

        directUrl.startsWith("sc://") -> SoundCloud.resolve(directUrl.removePrefix("sc://"))
            ?.let { Resolver.Resolved(it, "mp3", "SoundCloud", "https://soundcloud.com/") }

        directUrl.startsWith("http") -> Resolver.Resolved(
            directUrl,
            directUrl.substringBefore('?').substringAfterLast('.', "mp3").take(4).ifBlank { "mp3" },
            "Direct link",
            null
        )

        else -> null
    }
}
