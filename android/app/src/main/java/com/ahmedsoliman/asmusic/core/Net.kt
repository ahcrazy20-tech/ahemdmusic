package com.ahmedsoliman.asmusic.core

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Tiny HTTP helper — the Android twin of the URLSession calls in ExtractorKit.swift. */
object Net {

    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/122.0.0.0 Mobile Safari/537.36"

    /**
     * Some stream hosts refuse requests without their own site as Referer (a cnv.cx
     * tunnel answers 403). Shared by the player and the cast server's proxy.
     */
    fun streamReferer(host: String): String? = when {
        host.contains("yt-dl.click") || host.contains("cnv.cx") -> "https://mp3youtube.cc/"
        host.contains("yttowav") -> "https://yttowav.net/"
        host.contains("sndcdn") || host.contains("soundcloud") -> "https://soundcloud.com/"
        else -> null
    }

    /**
     * YouTube's media servers expect the app that asked for the link to be the one that
     * plays it, so links made for its visionOS app must be opened under that name.
     * Its songs in pieces ([Hls]) use addresses with slashes, and only that app gets those.
     */
    fun streamUserAgent(url: String): String =
        if (url.contains("googlevideo.com/") &&
            (Regex("[?&]c=VISIONOS(&|$)").containsMatchIn(url) || url.contains("/videoplayback/") || url.contains("/api/manifest/hls")))
            "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; GB)"
        else MOBILE_UA

    fun getString(url: String, timeoutMs: Int = 12000, referer: String? = null, headers: Map<String, String> = emptyMap()): String? {
        var c: HttpURLConnection? = null
        return try {
            c = open(url, timeoutMs, referer)
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { c?.disconnect() }
        }
    }

    /** A small file (one piece of a song); null unless all of it arrived. */
    fun getBytes(url: String, timeoutMs: Int = 15000): ByteArray? {
        var c: HttpURLConnection? = null
        return try {
            c = open(url, timeoutMs, null)
            if (c.responseCode !in 200..299) return null
            val want = c.contentLengthLong
            c.inputStream.use { it.readBytes() }.takeIf { it.isNotEmpty() && (want < 0 || it.size.toLong() == want) }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { c?.disconnect() }
        }
    }

    /**
     * On some networks YouTube serves only the first megabyte of a song and refuses the
     * rest, so a link that starts fine stops after a minute. Ask for a byte behind that point.
     */
    fun cutAfterFirstMegabyte(url: String, timeoutMs: Int = 6000): Boolean {
        var c: HttpURLConnection? = null
        return try {
            c = open(url, timeoutMs, null)
            c.setRequestProperty("Range", "bytes=1200000-1200999")
            c.responseCode == 403          // 416 = the song is simply shorter than that
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { c?.disconnect() }
        }
    }

    fun getJson(url: String, timeoutMs: Int = 12000, referer: String? = null): JSONObject? =
        getString(url, timeoutMs, referer)?.let { parseObj(it) }

    /** POST a JSON body and read a JSON reply (used by cnvmp3, APInex, Gemini, InnerTube). */
    fun postJson(
        url: String,
        body: String,
        timeoutMs: Int = 30000,
        referer: String? = null,
        headers: Map<String, String> = emptyMap()
    ): JSONObject? = postRaw(url, body, timeoutMs, referer, headers)?.let { parseObj(it) }

    fun postRaw(
        url: String,
        body: String,
        timeoutMs: Int = 30000,
        referer: String? = null,
        headers: Map<String, String> = emptyMap()
    ): String? = postFull(url, body, timeoutMs, referer, headers).second

    /** Same as [postRaw] but keeps the HTTP status (429 handling needs it). [onFail] hears why there was no answer at all. */
    fun postFull(
        url: String,
        body: String,
        timeoutMs: Int = 30000,
        referer: String? = null,
        headers: Map<String, String> = emptyMap(),
        onFail: (Throwable) -> Unit = {}
    ): Pair<Int, String?> = post(url, body.toByteArray(Charsets.UTF_8), "application/json", timeoutMs, referer, headers, onFail)

    /** A form with one file in it, the way speech services take sound. */
    fun postForm(
        url: String, fields: Map<String, String>, fileField: String, fileName: String, mime: String, file: ByteArray,
        timeoutMs: Int, headers: Map<String, String> = emptyMap()
    ): Pair<Int, String?> {
        val edge = "----tarab" + System.nanoTime()
        val out = java.io.ByteArrayOutputStream(file.size + 2048)
        fun line(s: String) = out.write((s + "\r\n").toByteArray(Charsets.UTF_8))
        fields.forEach { (k, v) -> line("--$edge"); line("Content-Disposition: form-data; name=\"$k\""); line(""); line(v) }
        line("--$edge"); line("Content-Disposition: form-data; name=\"$fileField\"; filename=\"$fileName\""); line("Content-Type: $mime"); line("")
        out.write(file); line(""); line("--$edge--")
        return post(url, out.toByteArray(), "multipart/form-data; boundary=$edge", timeoutMs, null, headers) {}
    }

    private fun post(
        url: String, body: ByteArray, type: String, timeoutMs: Int, referer: String?, headers: Map<String, String>, onFail: (Throwable) -> Unit
    ): Pair<Int, String?> {
        var c: HttpURLConnection? = null
        return try {
            c = open(url, timeoutMs, referer)
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", type)
            c.setRequestProperty("Accept", "application/json, */*")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            code to stream?.bufferedReader()?.use { it.readText() }
        } catch (t: Throwable) {
            onFail(t)
            0 to null
        } finally {
            c?.disconnect()
        }
    }

    fun parseObj(s: String): JSONObject? = try {
        if (s.trimStart().startsWith("[")) JSONObject("{\"items\":$s}") else JSONObject(s)
    } catch (_: Throwable) {
        null
    }

    /**
     * Range probe — the port of `DownloadCenter.probeForAudio`: a candidate only
     * counts if the server answers with real media bytes, not an HTML error page.
     */
    fun probeForAudio(url: String, referer: String? = null, timeoutMs: Int = 10000): Boolean = try {
        val c = open(url, timeoutMs, referer)
        c.setRequestProperty("Range", "bytes=0-2047")
        val code = c.responseCode
        val type = (c.contentType ?: "").lowercase()
        val len = c.contentLengthLong
        c.disconnect()
        code in 200..299 &&
            !type.contains("text/html") &&
            !type.contains("application/json") &&
            (len < 0 || len > 1024)
    } catch (_: Throwable) {
        false
    }

    /**
     * Streams a URL to disk, reporting 0..1 progress. Returns the byte count,
     * or null if the transfer failed / was cancelled / produced junk.
     */
    fun download(
        url: String,
        target: File,
        referer: String? = null,
        isCancelled: () -> Boolean = { false },
        /** Anything smaller is taken for an error page. */
        least: Long = 64 * 1024L,
        onProgress: (Float) -> Unit = {}
    ): Long? {
        var conn: HttpURLConnection? = null
        try {
            conn = open(url, 30000, referer)
            if (conn.responseCode !in 200..299) return null
            val type = (conn.contentType ?: "").lowercase()
            if (type.contains("text/html")) return null
            val total = conn.contentLengthLong
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, target.name + ".part")
            var written = 0L
            BufferedInputStream(conn.inputStream, 64 * 1024).use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) {
                            tmp.delete(); return null
                        }
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n
                        if (total > 0) onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                    }
                    out.flush()
                }
            }
            if (written < least) { // an error page pretending to be audio
                tmp.delete(); return null
            }
            // the connection dropped part-way: a cut-off file (or update APK, which then
            // fails with "problem parsing the package") is worse than a retry
            if (total > 0 && written < total) {
                tmp.delete(); return null
            }
            if (target.exists()) target.delete()
            tmp.renameTo(target)
            onProgress(1f)
            return written
        } catch (_: Throwable) {
            return null
        } finally {
            conn?.disconnect()
        }
    }

    fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    /**
     * cnvmp3 hands back links with spaces and Arabic characters in them
     * ("…/download.php?file=/البخت_62290.mp3"). curl copes; Java's HTTP stack
     * does not, so anything non-ASCII gets percent-encoded here. URLs that are
     * already pure ASCII are left untouched, so nothing gets double-encoded.
     */
    fun sanitize(raw: String): String {
        if (raw.none { it.code > 127 || it == ' ' }) return raw
        return try {
            val u = URL(raw)
            java.net.URI(u.protocol, u.userInfo, u.host, u.port, u.path, u.query, u.ref).toASCIIString()
        } catch (_: Throwable) {
            raw
        }
    }

    private fun open(url: String, timeoutMs: Int, referer: String?): HttpURLConnection {
        val c = URL(sanitize(url)).openConnection() as HttpURLConnection
        // Inside a server race the loser's connections are closed the moment someone
        // wins, so a slow server can't keep a thread (or cnvmp3's gate) busy afterwards.
        Race.token()?.register(java.io.Closeable { runCatching { c.disconnect() } })
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", streamUserAgent(url))
        c.setRequestProperty("Accept", "*/*")
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
        if (referer != null) {
            c.setRequestProperty("Referer", referer)
            c.setRequestProperty("Origin", referer.trimEnd('/').let {
                Regex("^(https?://[^/]+)").find(it)?.groupValues?.get(1) ?: it
            })
        }
        return c
    }
}
