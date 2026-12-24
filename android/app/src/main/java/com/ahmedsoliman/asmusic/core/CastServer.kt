package com.ahmedsoliman.asmusic.core

import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * A tiny HTTP server on the phone that the TV / speaker pulls the music from.
 *
 * - Downloaded songs are served straight from the file (with Range, so seeking works).
 * - Streamed songs are resolved **when the TV asks for them** (same server race as
 *   normal streaming) and passed through, with the Referer some hosts insist on.
 *   That is why a long online queue can go to the TV at once: nothing is resolved
 *   until it is about to play.
 * - Every path starts with a random secret, so other devices on the Wi-Fi can't
 *   browse the library.
 *
 * Only runs while a cast session is open.
 */
object CastServer {

    sealed class Source {
        data class FileSrc(val path: String) : Source()
        data class StreamSrc(val result: SearchResult) : Source()
    }

    private val sources = ConcurrentHashMap<String, Source>()
    private val resolved = ConcurrentHashMap<String, Resolver.Resolved>()
    private val rnd = SecureRandom()
    private val secret: String = token(16)

    @Volatile private var server: ServerSocket? = null
    @Volatile private var host: String? = null
    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "cast-http").apply { isDaemon = true }
    }

    private fun token(bytes: Int): String {
        val b = ByteArray(bytes)
        rnd.nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    /**
     * Starts (or keeps) the server and returns its base URL as the TV will see it, or
     * null when the phone has no LAN address. Network calls: never on the main thread.
     */
    @Synchronized
    fun start(device: InetAddress?): String? {
        val ip = localIpFor(device) ?: return null
        host = ip
        val s = server
        if (s == null || s.isClosed) {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(0))
            server = ss
            pool.execute { acceptLoop(ss) }
            CrashLog.note("cast: server on $ip:${ss.localPort}")
        }
        return base()
    }

    private fun base(): String? {
        val s = server ?: return null
        val h = host ?: return null
        return "http://$h:${s.localPort}/$secret/"
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
        sources.clear()
        resolved.clear()
    }

    /** URL for a downloaded file. */
    fun fileUrl(path: String): String? {
        val b = base() ?: return null
        val key = "f" + token(6)
        sources[key] = Source.FileSrc(path)
        trim()
        return b + key + "." + path.substringAfterLast('.', "mp3").lowercase().take(5)
    }

    /** URL for an online song; it is resolved only when the TV requests it. */
    fun streamUrl(result: SearchResult): String? {
        val b = base() ?: return null
        val key = "s" + token(6)
        sources[key] = Source.StreamSrc(result)
        trim()
        return b + key
    }

    private fun trim() {
        if (sources.size > 3000) {
            sources.keys.take(1000).forEach { sources.remove(it); resolved.remove(it) }
        }
    }

    // ------------------------------------------------------------------ http

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            val sock = try { ss.accept() } catch (_: Throwable) { break }
            pool.execute { runCatching { handle(sock) }; runCatching { sock.close() } }
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) return null
            sb.append(c.toChar())
        }
    }

    private fun handle(sock: Socket) {
        sock.soTimeout = 30_000
        val input = sock.getInputStream()
        val out = BufferedOutputStream(sock.getOutputStream(), 64 * 1024)
        val request = readLine(input) ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val parts = request.split(' ')
        val method = parts.getOrNull(0)?.uppercase() ?: return
        val path = parts.getOrNull(1)?.substringBefore('?') ?: return
        if (method == "OPTIONS") { status(out, 204, "No Content", emptyMap()); out.flush(); return }
        if (method != "GET" && method != "HEAD") { status(out, 405, "Method Not Allowed", emptyMap()); out.flush(); return }
        val segs = path.trim('/').split('/')
        if (segs.size != 2 || segs[0] != secret) { status(out, 404, "Not Found", emptyMap()); out.flush(); return }
        val key = segs[1].substringBefore('.')
        when (val src = sources[key]) {
            is Source.FileSrc -> serveFile(out, method, headers["range"], src.path)
            is Source.StreamSrc -> proxy(out, method, headers["range"], key, src.result)
            null -> status(out, 404, "Not Found", emptyMap())
        }
        out.flush()
    }

    private fun status(out: OutputStream, code: Int, text: String, headers: Map<String, String>) {
        val sb = StringBuilder("HTTP/1.1 $code $text\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Headers: *\r\n")
        sb.append("Connection: close\r\n")
        headers.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        if (!headers.containsKey("Content-Length") && code !in 200..299) sb.append("Content-Length: 0\r\n")
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun serveFile(out: OutputStream, method: String, range: String?, path: String) {
        val f = File(path)
        if (!f.isFile) { status(out, 404, "Not Found", emptyMap()); return }
        val total = f.length()
        val span = CastMath.parseRange(range, total)
        if (range != null && span == null && total > 0 && range.startsWith("bytes=")) {
            status(out, 416, "Range Not Satisfiable", mapOf("Content-Range" to "bytes */$total"))
            return
        }
        val start = span?.start ?: 0L
        val len = span?.length ?: total
        val h = linkedMapOf(
            "Content-Type" to CastMath.mimeForPath(path),
            "Content-Length" to len.toString(),
            "Accept-Ranges" to "bytes"
        )
        if (span != null) h["Content-Range"] = CastMath.contentRange(span, total)
        if (span != null) status(out, 206, "Partial Content", h) else status(out, 200, "OK", h)
        if (method == "HEAD") return
        RandomAccessFile(f, "r").use { raf ->
            raf.seek(start)
            val buf = ByteArray(64 * 1024)
            var left = len
            while (left > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
        }
    }

    private fun resolve(key: String, r: SearchResult, fresh: Boolean): Resolver.Resolved? {
        if (!fresh) resolved[key]?.let { return it }
        if (fresh && r.vid.isNotBlank()) Resolver.invalidate(r.vid)
        val got = runCatching {
            if (r.directUrl != null) Sources.resolveDirect(r.directUrl)
            else Resolver.resolveForStream(r.vid, budgetSec = 40)
        }.getOrNull() ?: return null
        resolved[key] = got
        return got
    }

    private fun openUpstream(res: Resolver.Resolved, range: String?): HttpURLConnection {
        val url = Net.sanitize(res.url)
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", Net.streamUserAgent(url))
        c.setRequestProperty("Accept", "*/*")
        (res.referer ?: Net.streamReferer(URL(url).host ?: ""))?.let { c.setRequestProperty("Referer", it) }
        if (range != null) c.setRequestProperty("Range", range)
        return c
    }

    private fun proxy(out: OutputStream, method: String, range: String?, key: String, r: SearchResult) {
        var res = resolve(key, r, fresh = false)
        if (res?.hls == true) {
            // a TV wants one file it can jump inside, not a list of pieces
            val f = HlsDownload.cached(res.url)
                ?: resolve(key, r, fresh = true)?.also { res = it }?.takeIf { it.hls }?.let { HlsDownload.cached(it.url) }
            if (f != null) { serveFile(out, method, range, f.path); return }
        }
        var conn: HttpURLConnection? = null
        var code = -1
        for (attempt in 0..1) {
            val cur = res ?: break
            conn = runCatching { openUpstream(cur, range) }.getOrNull()
            code = runCatching { conn?.responseCode ?: -1 }.getOrDefault(-1)
            if (code in 200..299) break
            runCatching { conn?.disconnect() }
            conn = null
            if (attempt == 0) {
                CrashLog.note("cast: link for \"${r.title}\" answered $code, resolving again")
                res = resolve(key, r, fresh = true)
            }
        }
        val c = conn
        val rr = res
        if (c == null || rr == null) {
            CrashLog.note("cast: could not get \"${r.title}\" for the TV")
            status(out, 502, "Bad Gateway", emptyMap())
            return
        }
        try {
            val h = linkedMapOf<String, String>()
            h["Content-Type"] = CastMath.normalizeAudioMime(c.contentType, CastMath.mimeForExt(rr.ext))
            h["Accept-Ranges"] = "bytes"
            val len = c.contentLengthLong
            if (len >= 0) h["Content-Length"] = len.toString()
            c.getHeaderField("Content-Range")?.let { h["Content-Range"] = it }
            if (code == 206) status(out, 206, "Partial Content", h) else status(out, 200, "OK", h)
            if (method == "HEAD") return
            c.inputStream.use { ins ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
        } finally {
            runCatching { c.disconnect() }
        }
    }

    // ------------------------------------------------------------- address

    /**
     * The phone's address on the network the TV is on. Asking the OS which local
     * address it would use to reach the TV picks the right Wi-Fi interface even with
     * mobile data or a VPN up. Falls back to the first private IPv4 address.
     */
    private fun localIpFor(device: InetAddress?): String? {
        if (device != null) runCatching {
            DatagramSocket().use { s ->
                s.connect(device, 9)
                val a = s.localAddress
                if (a is Inet4Address && !a.isAnyLocalAddress && !a.isLoopbackAddress) return a.hostAddress
            }
        }
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}
