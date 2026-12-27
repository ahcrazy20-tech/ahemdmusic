package com.ahmedsoliman.asmusic.core

import java.io.File
import java.security.MessageDigest

/** A file the app fetches once (a trained network) and only trusts when it is exactly the one we tested. */
object NetFile {
    /** The file, fetched if need be; null when no address had it or [stop] said so. Blocking. */
    fun get(target: File, sha256: String, urls: List<String>, stop: () -> Boolean, progress: (Float) -> Unit): File? {
        if (target.exists()) return target
        val fresh = File(target.parentFile, target.name + ".new")
        for (u in urls) {
            if (stop()) return null
            Net.download(u, fresh, isCancelled = stop, least = 1, onProgress = progress) ?: continue
            if (sha(fresh) == sha256 && fresh.renameTo(target)) return target
            CrashLog.note("wrong file from $u"); fresh.delete()
        }
        return null
    }

    private fun sha(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; d.update(b, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /** Half the processor: the fast cores, and the phone stays usable. */
    fun threads() = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
}
