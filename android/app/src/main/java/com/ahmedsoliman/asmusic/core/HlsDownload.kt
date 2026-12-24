package com.ahmedsoliman.asmusic.core

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Fetches a song that comes in pieces ([Hls]) and saves it as one .m4a ([M4aWriter]). */
object HlsDownload {

    /**
     * Same contract as [ChunkedDownloader.download]: bytes written, or null on failure or
     * cancel, and [target] only appears once the song is complete.
     */
    fun download(
        url: String,
        target: File,
        threads: Int,
        isCancelled: () -> Boolean = { false },
        get: (String) -> ByteArray? = { Net.getBytes(it) },
        onProgress: (ChunkedDownloader.Progress) -> Unit = {}
    ): Long? {
        val list = get(url)?.let { Hls.parse(String(it), url) } ?: return null
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        val pool = Executors.newFixedThreadPool(threads.coerceIn(1, 6)) { r ->
            Thread(r, "hls").apply { isDaemon = true }
        }
        val started = System.nanoTime()
        try {
            M4aWriter(tmp).use { w ->
                list.init?.let { w.header(piece(it, isCancelled, get) ?: return null) }
                // only a few pieces ahead, so a long mix never sits in memory
                val ahead = ArrayDeque<Future<ByteArray?>>()
                var next = 0
                var done = 0L
                for (i in list.parts.indices) {
                    while (next < list.parts.size && ahead.size < threads.coerceIn(1, 6) * 2) {
                        val u = list.parts[next++]
                        ahead.add(pool.submit(Callable { piece(u, isCancelled, get) }))
                    }
                    val b = ahead.removeFirst().get() ?: return null
                    if (isCancelled()) return null
                    w.part(b)
                    done += b.size
                    val secs = (System.nanoTime() - started) / 1e9
                    // the full size is not announced; judge it from the pieces so far
                    onProgress(ChunkedDownloader.Progress(done, done * list.parts.size / (i + 1), if (secs > 0.2) (done / secs).toLong() else 0L))
                }
                if (w.seconds < list.seconds * 0.97) return null
                w.finish()
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) return null
            return target.length()
        } catch (e: Exception) {
            CrashLog.note("song in pieces failed: ${e.javaClass.simpleName} ${e.message?.take(80)}")
            return null
        } finally {
            pool.shutdownNow()
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun piece(url: String, isCancelled: () -> Boolean, get: (String) -> ByteArray?): ByteArray? {
        repeat(3) { i ->
            if (isCancelled()) return null
            get(url)?.let { return it }
            if (i < 2) Thread.sleep(400L * (i + 1))
        }
        return null
    }

    /**
     * The whole song as a temporary file, for the players that can't read pieces: the
     * Chromecast proxy and the 25-second preview. Keeps the last few.
     */
    @Synchronized
    fun cached(url: String): File? {
        // on Android this is the app's own cache folder
        val dir = File(System.getProperty("java.io.tmpdir") ?: return null, "pieces").apply { mkdirs() }
        val f = File(dir, Integer.toHexString(url.hashCode()) + ".m4a")
        if (f.length() > 0) { f.setLastModified(System.currentTimeMillis()); return f }
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
        return if (download(url, f, threads = 6) != null) f else null
    }
}
