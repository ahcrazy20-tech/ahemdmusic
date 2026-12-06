package com.ahmedsoliman.asmusic.core

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Bulk import: paste a link, get the whole thing queued.
 *
 * Supported:
 *  · YouTube playlist / mix (`list=…`) — three independent readers, because YouTube
 *    blocks different ones from different networks: Piped mirrors, the InnerTube
 *    `browse` endpoint, then a plain HTML scrape of `ytInitialData`;
 *  · SoundCloud track or playlist/set links, through the v2 API;
 *  · an Internet Archive item (`archive.org/details/<id>`);
 *  · a direct link to an audio file.
 */
object Bulk {

    data class Import(val name: String, val items: List<SearchResult>)

    fun looksImportable(text: String): Boolean {
        val t = text.trim()
        return t.startsWith("http") &&
            (t.contains("list=") || t.contains("soundcloud.com") ||
                t.contains("archive.org") || t.contains("youtu"))
    }

    fun import(link: String, onStage: (String) -> Unit = {}): Import {
        val url = link.trim()

        if (url.contains("soundcloud.com")) {
            onStage("Reading SoundCloud…")
            soundcloud(url)?.let { return it }
        }

        if (url.contains("archive.org")) {
            onStage("Reading Internet Archive…")
            archive(url)?.let { return it }
        }

        val listId = Regex("[?&]list=([\\w-]+)").find(url)?.groupValues?.get(1)
        if (listId != null) {
            onStage("Reading the YouTube playlist…")
            piped(listId)?.let { if (it.items.isNotEmpty()) return it }
            onStage("Playlist: trying YouTube directly…")
            innerTube(listId)?.let { if (it.items.isNotEmpty()) return it }
            onStage("Playlist: trying the page…")
            scrape(listId)?.let { if (it.items.isNotEmpty()) return it }
        }

        // A single video link still works — queue just that one.
        val vid = Regex("(?:v=|youtu\\.be/|shorts/)([\\w-]{11})").find(url)?.groupValues?.get(1)
        if (vid != null) {
            return Import("Single track", listOf(SearchResult(vid, "YouTube track", "Unknown")))
        }

        if (url.startsWith("http")) {
            val name = url.substringAfterLast('/').substringBefore('?').ifBlank { "Direct link" }
            return Import(
                "Direct link",
                listOf(SearchResult("", name, "Web", source = "Direct", directUrl = url))
            )
        }
        return Import("Nothing found", emptyList())
    }

    // ------------------------------------------------------------- YouTube

    private fun piped(listId: String): Import? {
        for (mirror in Servers.ranked(Servers.Kind.PIPED)) {
            val body = Net.getString("$mirror/playlists/$listId", 15000) ?: continue
            val j = runCatching { JSONObject(body) }.getOrNull() ?: continue
            val streams = j.optJSONArray("relatedStreams") ?: continue
            val items = ArrayList<SearchResult>()
            for (i in 0 until streams.length()) {
                val s = streams.optJSONObject(i) ?: continue
                val id = Regex("v=([\\w-]{11})").find(s.optString("url", ""))?.groupValues?.get(1)
                    ?: continue
                items.add(
                    SearchResult(
                        vid = id,
                        title = s.optString("title", "Track ${i + 1}"),
                        artist = s.optString("uploaderName", "YouTube"),
                        thumbnail = s.optString("thumbnail", "").ifBlank { null },
                        durationSec = s.optInt("duration", 0),
                        source = "Playlist"
                    )
                )
            }
            if (items.isNotEmpty()) return Import(j.optString("name", "YouTube playlist"), items)
        }
        return null
    }

    private fun innerTube(listId: String): Import? {
        val body = JSONObject()
            .put(
                "context", JSONObject().put(
                    "client", JSONObject()
                        .put("clientName", "WEB")
                        .put("clientVersion", "2.20240701.00.00")
                        .put("hl", "en").put("gl", "US")
                )
            )
            .put("browseId", "VL$listId")
            .toString()
        val raw = Net.postRaw(
            "https://www.youtube.com/youtubei/v1/browse?key=AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8",
            body, 20000, "https://www.youtube.com/",
            mapOf("X-Youtube-Client-Name" to "1", "X-Youtube-Client-Version" to "2.20240701.00.00")
        ) ?: return null
        return fromBlob(raw, "YouTube playlist")
    }

    private fun scrape(listId: String): Import? {
        val html = Net.getString("https://www.youtube.com/playlist?list=$listId", 20000) ?: return null
        val data = html.substringAfter("ytInitialData = ", "").substringBefore("</script>")
        return fromBlob(if (data.length > 200) data else html, "YouTube playlist")
    }

    /** Pulls `playlistVideoRenderer` entries out of any InnerTube-shaped blob. */
    private fun fromBlob(blob: String, fallbackName: String): Import? {
        val rx = Regex("\"playlistVideoRenderer\":\\{\"videoId\":\"([\\w-]{11})\"")
        val ids = rx.findAll(blob).map { it.groupValues[1] }.distinct().toList()
        if (ids.isEmpty()) return null
        val titles = Regex("\"title\":\\{\"runs\":\\[\\{\"text\":\"(.*?)\"")
            .findAll(blob).map { it.groupValues[1] }.toList()
        val items = ids.mapIndexed { i, id ->
            SearchResult(
                vid = id,
                title = titles.getOrNull(i + 1)?.take(120) ?: "Track ${i + 1}",
                artist = "YouTube",
                source = "Playlist"
            )
        }
        val name = Regex("\"title\":\\{\"simpleText\":\"(.*?)\"").find(blob)?.groupValues?.get(1)
            ?: fallbackName
        return Import(name, items)
    }

    // ---------------------------------------------------------- SoundCloud

    private fun soundcloud(url: String): Import? {
        val cid = Sources.SoundCloud.clientId() ?: return null
        val body = Net.getString(
            "https://api-v2.soundcloud.com/resolve?url=" +
                URLEncoder.encode(url, "UTF-8") + "&client_id=$cid", 15000
        ) ?: return null
        val j = runCatching { JSONObject(body) }.getOrNull() ?: return null

        // A set/playlist has a "tracks" array; a single track resolves directly.
        val tracks = j.optJSONArray("tracks")
        if (tracks == null) {
            val one = Sources.SoundCloud.resolvePage(url) ?: return null
            return Import(one.title, listOf(one))
        }
        val items = ArrayList<SearchResult>()
        for (i in 0 until tracks.length()) {
            val t = tracks.optJSONObject(i) ?: continue
            val permalink = t.optString("permalink_url", "")
            val trans = t.optJSONObject("media")?.optJSONArray("transcodings")
            var progressive: String? = null
            if (trans != null) for (k in 0 until trans.length()) {
                val tr = trans.optJSONObject(k) ?: continue
                if (tr.optJSONObject("format")?.optString("protocol") == "progressive") {
                    progressive = tr.optString("url", ""); break
                }
            }
            when {
                progressive != null -> items.add(
                    SearchResult(
                        vid = "sc:" + t.optLong("id"),
                        title = t.optString("title", "Track ${i + 1}"),
                        artist = t.optJSONObject("user")?.optString("username", "SoundCloud")
                            ?: "SoundCloud",
                        thumbnail = t.optString("artwork_url", "").ifBlank { null },
                        source = "SoundCloud",
                        directUrl = "sc://$progressive"
                    )
                )
                // "shallow" entries in big sets only carry an id; resolve them lazily
                permalink.isNotBlank() -> Sources.SoundCloud.resolvePage(permalink)?.let(items::add)
            }
        }
        return if (items.isEmpty()) null
        else Import(j.optString("title", "SoundCloud set"), items)
    }

    // ------------------------------------------------------------- Archive

    private fun archive(url: String): Import? {
        val id = Regex("archive\\.org/(?:details|download)/([^/?#]+)").find(url)?.groupValues?.get(1)
            ?: return null
        val body = Net.getString("https://archive.org/metadata/$id", 15000) ?: return null
        val j = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val server = j.optString("server", "archive.org")
        val dir = j.optString("dir", "")
        val files = j.optJSONArray("files") ?: return null
        val title = j.optJSONObject("metadata")?.optString("title", id) ?: id

        val items = ArrayList<SearchResult>()
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val name = f.optString("name", "")
            if (!name.lowercase().matches(Regex(".*\\.(mp3|m4a|ogg|flac)$"))) continue
            val encoded = name.split("/").joinToString("/") {
                URLEncoder.encode(it, "UTF-8").replace("+", "%20")
            }
            items.add(
                SearchResult(
                    vid = "ia:$id:$i",
                    title = f.optString("title", name.substringAfterLast('/').substringBeforeLast('.')),
                    artist = f.optString("creator", "Internet Archive"),
                    thumbnail = "https://archive.org/services/img/$id",
                    source = "Archive",
                    directUrl = "https://$server$dir/$encoded"
                )
            )
        }
        return if (items.isEmpty()) null else Import(title, items)
    }
}
