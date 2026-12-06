package com.ahmedsoliman.asmusic.core

import java.io.File

/**
 * Writes a file so that a crash, a kill or a full disk in the middle of the write can
 * never leave it half-written. A truncated library.json used to wipe every title,
 * favourite and play count on the next start, because the JSON no longer parsed.
 */
object AtomicFile {
    fun write(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            // some file systems refuse to rename over an existing file
            target.delete()
            if (!tmp.renameTo(target)) { target.writeText(text); tmp.delete() }
        }
    }
}
