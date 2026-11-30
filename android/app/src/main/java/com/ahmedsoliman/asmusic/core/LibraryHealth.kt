package com.ahmedsoliman.asmusic.core

import java.io.File

/** Finds files that cannot play (missing, empty, unreadable) and the extra copies of songs. */
object LibraryHealth {

    data class Report(val broken: List<Song>, val duplicateGroups: Int, val extraCopies: Int, val wastedBytes: Long)

    /** Blocking: reads every file's header. Run on IO. */
    fun scan(library: Library, onProgress: (Int, Int) -> Unit = { _, _ -> }): Report {
        val songs = library.songs.value
        val broken = ArrayList<Song>()
        songs.forEachIndexed { i, s ->
            val f = File(s.path)
            if (!f.exists() || f.length() < 30_000 || Ringtone.durationMs(s.path) <= 0) broken.add(s)
            if (i % 10 == 0) onProgress(i, songs.size)
        }
        val groups = Dedupe.groups(library)
        return Report(broken, groups.size, groups.sumOf { it.size - 1 }, Dedupe.wastedBytes(library))
    }

    /** Broken files go to Recently Deleted (restorable); duplicates keep the best copy. */
    fun repair(library: Library, report: Report): Int {
        report.broken.forEach { runCatching { library.deleteSong(it, dismiss = false) } }
        val removed = runCatching { Dedupe.removeDuplicates(library) }.getOrDefault(0)
        return report.broken.size + removed
    }
}
