package com.ahmedsoliman.asmusic.core

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-connection downloader — Android port of `ChunkedDownloader`
 * (SmartDownloader.swift), and the main reason v1.2 is faster.
 *
 * Measured on the cnvmp3 CDN: it answers `Accept-Ranges: bytes` with 206, so the
 * file can be pulled through several sockets at once and stitched together. On a
 * single socket you get one TCP window's worth of throughput; on Wi-Fi 7 / 5G that
 * leaves most of the pipe idle. Chunk count adapts to the connection, and anything
 * that doesn't support Range silently falls back to one stream.
 */
object ChunkedDownloader {

    data class Progress(val done: Long, val total: Long, val bytesPerSec: Long)

    /**
     * Returns bytes written, or null on failure/cancel.
     *
     * No probe request is made: converter links expire within minutes and some hosts
     * (apio12dlp.cnvmp3.online, measured) ignore `Range` and answer 200 with the whole
     * body, so a probe would waste a whole transfer. Instead the FIRST request is the
     * real download, sent with `Range: bytes=0-`:
     *   · 206 + Content-Range  -> host supports ranges, fan out the remaining chunks
     *                             while this socket keeps pulling chunk 0;
     *   · 200                  -> host ignores ranges, just stream this one response.
     */
    fun download(
        url: String,
        target: File,
        referer: String?,
        threads: Int,
        isCancelled: () -> Boolean,
        onProgress: (Progress) -> Unit
    ): Long? {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        if (tmp.exists()) tmp.delete()

        val started = System.nanoTime()
        val done = AtomicLong(0)
        val failed = AtomicBoolean(false)
        var total = -1L

        fun report() {
            val secs = (System.nanoTime() - started) / 1_000_000_000.0
            val d = done.get()
            onProgress(Progress(d, total, if (secs > 0.2) (d / secs).toLong() else 0L))
        }

        var first: HttpURLConnection? = null
        try {
            first = open(url, referer, 30000)
            first.setRequestProperty("Range", "bytes=0-")
            val code = first.responseCode
            if (code !in 200..299) return null
            if ((first.contentType ?: "").contains("text/html")) return null

            val contentRange = first.getHeaderField("Content-Range") ?: ""
            val rangeOk = code == 206 && contentRange.contains('/')
            total = if (rangeOk) {
                contentRange.substringAfterLast('/').toLongOrNull() ?: -1L
            } else {
                first.contentLengthLong
            }

            val useThreads = when {
                !rangeOk || total <= 0 -> 1
                total < 1_500_000 -> 1                 // too small to be worth the sockets
                else -> threads.coerceIn(1, 8)
            }

            if (useThreads == 1) {
                // One stream — the response in hand already is that stream.
                val ok = pump(first, tmp, 0L, Long.MAX_VALUE, isCancelled) { n ->
                    done.addAndGet(n); report()
                }
                if (!ok || isCancelled()) { tmp.delete(); return null }
            } else {
                RandomAccessFile(tmp, "rw").use { it.setLength(total) }
                val part = total / useThreads
                val pool = Executors.newFixedThreadPool(useThreads - 1) { r ->
                    Thread(r, "chunk").apply { isDaemon = true }
                }
                for (i in 1 until useThreads) {
                    val start = i * part
                    val end = if (i == useThreads - 1) total - 1 else (start + part - 1)
                    pool.execute {
                        if (failed.get() || isCancelled()) return@execute
                        val ok = fetchRange(url, tmp, referer, start, end, isCancelled) { n ->
                            done.addAndGet(n); report()
                        }
                        if (!ok) failed.set(true)
                    }
                }
                // chunk 0 rides the connection that is already open
                val ok0 = pump(first, tmp, 0L, part, isCancelled) { n ->
                    done.addAndGet(n); report()
                }
                pool.shutdown()
                pool.awaitTermination(30, TimeUnit.MINUTES)
                if (!ok0 || failed.get() || isCancelled()) { tmp.delete(); return null }
            }
        } catch (_: Throwable) {
            tmp.delete(); return null
        } finally {
            first?.disconnect()
        }

        val written = tmp.length()
        if (written < 64 * 1024) { tmp.delete(); return null }
        if (target.exists()) target.delete()
        tmp.renameTo(target)
        report()
        return written
    }

    /** Writes an open response into [target] at [offset], stopping after [limit] bytes. */
    private fun pump(
        conn: HttpURLConnection,
        target: File,
        offset: Long,
        limit: Long,
        isCancelled: () -> Boolean,
        onBytes: (Long) -> Unit
    ): Boolean = try {
        RandomAccessFile(target, "rw").use { raf ->
            raf.seek(offset)
            conn.inputStream.use { input ->
                val buf = ByteArray(128 * 1024)
                var written = 0L
                while (written < limit) {
                    if (isCancelled()) return false
                    val want = minOf(buf.size.toLong(), limit - written).toInt()
                    val n = input.read(buf, 0, want)
                    if (n <= 0) break
                    raf.write(buf, 0, n)
                    written += n
                    onBytes(n.toLong())
                }
            }
        }
        true
    } catch (_: Throwable) {
        false
    }

    private fun fetchRange(
        url: String,
        target: File,
        referer: String?,
        start: Long,
        end: Long,
        isCancelled: () -> Boolean,
        onBytes: (Long) -> Unit
    ): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = open(url, referer, 30000)
            conn.setRequestProperty("Range", "bytes=$start-$end")
            if (conn.responseCode !in 200..299) return false
            RandomAccessFile(target, "rw").use { raf ->
                raf.seek(start)
                conn.inputStream.use { input ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        if (isCancelled()) return false
                        val n = input.read(buf)
                        if (n <= 0) break
                        raf.write(buf, 0, n)
                        onBytes(n.toLong())
                    }
                }
            }
            true
        } catch (_: Throwable) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun open(url: String, referer: String?, timeoutMs: Int): HttpURLConnection {
        val c = URL(Net.sanitize(url)).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", Net.streamUserAgent(url))
        c.setRequestProperty("Accept", "*/*")
        c.setRequestProperty("Accept-Encoding", "identity") // never gzip audio
        if (referer != null) {
            c.setRequestProperty("Referer", referer)
            c.setRequestProperty(
                "Origin",
                Regex("^(https?://[^/]+)").find(referer)?.groupValues?.get(1) ?: referer
            )
        }
        return c
    }
}
