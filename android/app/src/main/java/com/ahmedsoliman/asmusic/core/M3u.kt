package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Extended-M3U import/export, the format every other player speaks.
 *
 * Export writes `#EXTINF:seconds,Artist - Title` plus the file name (relative, so the
 * list survives a reinstall or a move to another phone). Import matches by file name
 * first and falls back to fuzzy "artist - title" matching, so a playlist exported from
 * Poweramp or Musicolet still lands correctly.
 */
object M3u {

    fun export(library: Library, playlist: Playlist): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#PLAYLIST:${playlist.name}")
        playlist.songIds.mapNotNull { library.song(it) }.forEach { s ->
            appendLine("#EXTINF:-1,${s.artist} - ${s.title}")
            appendLine(File(s.path).name)
        }
    }

    fun write(ctx: Context, uri: Uri, content: String): Boolean = runCatching {
        ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray()) }
        true
    }.getOrDefault(false)

    /** Returns a short report for the UI. */
    fun import(ctx: Context, uri: Uri, library: Library): String {
        val text = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
        }.getOrNull() ?: return "Could not read that file"

        var name = "Imported playlist"
        val wanted = ArrayList<String>()
        var pendingTitle: String? = null

        text.lines().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("#PLAYLIST:", true) -> name = line.substringAfter(':').trim()
                line.startsWith("#EXTINF:", true) -> pendingTitle = line.substringAfter(',').trim()
                line.isBlank() || line.startsWith("#") -> Unit
                else -> {
                    wanted.add(line.substringAfterLast('/').substringAfterLast('\\'))
                    pendingTitle?.let { wanted.add("~$it") }   // fuzzy fallback entry
                    pendingTitle = null
                }
            }
        }
        if (wanted.isEmpty()) return "No tracks found in that file"

        val playlist = library.createPlaylist(name)
        val songs = library.songs.value
        var added = 0
        var missing = 0
        var i = 0
        while (i < wanted.size) {
            val fileName = wanted[i]
            val fuzzy = wanted.getOrNull(i + 1)?.takeIf { it.startsWith("~") }?.drop(1)
            i += if (fuzzy != null) 2 else 1
            if (fileName.startsWith("~")) continue

            val byName = songs.firstOrNull { File(it.path).name.equals(fileName, true) }
            val hit = byName ?: fuzzy?.let { f ->
                val words = f.lowercase().split(' ', '-').filter { w -> w.length > 2 }
                songs.maxByOrNull { s ->
                    val hay = "${s.artist} ${s.title}".lowercase()
                    words.count { w -> hay.contains(w) }
                }?.takeIf { s ->
                    val hay = "${s.artist} ${s.title}".lowercase()
                    words.count { w -> hay.contains(w) } >= maxOf(1, words.size / 2)
                }
            }
            if (hit != null) { library.addToPlaylist(hit, playlist); added++ } else missing++
        }
        return "\"$name\": $added added" + if (missing > 0) ", $missing not in your library" else ""
    }

    fun fileName(playlist: Playlist): String =
        playlist.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifBlank { "playlist" } + ".m3u8"
}
