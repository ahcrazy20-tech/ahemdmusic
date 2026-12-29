package com.ahmedsoliman.asmusic.core

import java.io.File

internal object SafeMove {
    @Synchronized
    fun into(source: File, folder: File): Boolean = runCatching {
        if (!source.isFile || !folder.isDirectory) return false
        val dest = available(source, folder)
        if (source.renameTo(dest)) true else copyThenRemove(source, dest)
    }.getOrDefault(false)

    fun available(source: File, folder: File): File {
        var dest = File(folder, source.name)
        var i = 1
        while (dest.exists()) {
            dest = File(folder, source.nameWithoutExtension + " (" + i++ + ")" +
                source.extension.let { if (it.isEmpty()) "" else ".$it" })
        }
        return dest
    }

    fun copyThenRemove(source: File, dest: File, copy: (File, File) -> Unit = { from, to ->
        from.inputStream().use { input ->
            to.outputStream().use { output ->
                input.copyTo(output)
                output.fd.sync()
            }
        }
    }): Boolean = runCatching {
        if (!source.isFile || dest.exists()) return false
        val size = source.length()
        val tmp = File.createTempFile("transfer-", ".part", dest.parentFile)
        try {
            copy(source, tmp)
            if (tmp.length() != size || !source.isFile || source.length() != size ||
                dest.exists() || !tmp.renameTo(dest)) return false
            source.delete()
        } finally {
            tmp.delete()
        }
    }.getOrDefault(false)
}
