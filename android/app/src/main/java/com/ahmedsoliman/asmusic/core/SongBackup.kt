package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Backup of the downloaded songs themselves. Tarab keeps its songs in the app's own
 * folder (Android/data/…/Music), which Android deletes when the app is uninstalled or
 * its storage is cleared. This copies every song, plus a tarab-library.json with the
 * tags, playlists, favourites and settings, into a folder the person picks with the
 * system folder picker (no storage permission needed). A folder in internal storage
 * or on an SD card survives uninstall; a Drive folder works too but is slower.
 *
 * Copies are incremental: a song already in the folder with the same size is skipped,
 * so an interrupted run just continues next time. Nothing is ever deleted from the
 * backup folder, so a song removed by mistake can still be restored from it.
 *
 * Restore copies the songs back under the same file names (so playlists and
 * favourites find them again by id) and then applies tarab-library.json.
 */
object SongBackup {

    const val LIBRARY_FILE = "tarab-library.json"

    data class State(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val message: String = ""
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private fun sp(ctx: Context) = ctx.getSharedPreferences("asmusic_song_backup", Context.MODE_PRIVATE)

    fun folder(ctx: Context): String? = sp(ctx).getString("tree", null)
    fun lastRun(ctx: Context): Long = sp(ctx).getLong("last", 0)
    fun auto(ctx: Context): Boolean = sp(ctx).getBoolean("auto", true)
    fun setAuto(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("auto", on).apply()

    fun setFolder(ctx: Context, uri: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        sp(ctx).edit().putString("tree", uri.toString()).apply()
    }

    /** A readable name for the chosen folder, e.g. "Music/Tarab backup". */
    fun folderLabel(ctx: Context): String? {
        val tree = folder(ctx) ?: return null
        return runCatching {
            val id = android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(tree))
            id.substringAfter(':').ifBlank { DocumentFile.fromTreeUri(ctx, Uri.parse(tree))?.name ?: id }
        }.getOrNull()
    }

    private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp3", "mpga" -> "audio/mpeg"
        "m4a", "aac", "mp4" -> "audio/mp4"
        "opus", "ogg" -> "audio/ogg"
        "webm" -> "audio/webm"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        else -> "application/octet-stream"
    }

    /** Runs [work] on a background thread unless a backup or restore is already running. */
    private fun launch(work: () -> String): Boolean {
        synchronized(this) {
            if (_state.value.running) return false
            _state.value = State(running = true, message = "Starting…")
        }
        kotlin.concurrent.thread(isDaemon = true, name = "song-backup") {
            val msg = runCatching(work).getOrElse { "Stopped: ${it.message ?: it.javaClass.simpleName}" }
            _state.value = _state.value.copy(running = false, message = msg)
        }
        return true
    }

    /** Background backup. When [onlyIfAuto] is set it runs only if the automatic switch is on. */
    fun backupAsync(ctx: Context, library: Library, prefs: Prefs, ai: AiCore, onlyIfAuto: Boolean = false): Boolean {
        val app = ctx.applicationContext
        if (folder(app) == null) return false
        if (onlyIfAuto && !auto(app)) return false
        return launch { backup(app, library, prefs, ai) }
    }

    fun restoreAsync(ctx: Context, tree: Uri, library: Library, prefs: Prefs, after: () -> Unit = {}): Boolean {
        val app = ctx.applicationContext
        return launch { restore(app, tree, library, prefs).also { after() } }
    }

    /** Blocking. Copies songs that are new or changed, then refreshes tarab-library.json. */
    fun backup(ctx: Context, library: Library, prefs: Prefs, ai: AiCore): String {
        val tree = folder(ctx) ?: return "Choose a folder for the songs first"
        val dir = DocumentFile.fromTreeUri(ctx, Uri.parse(tree)) ?: return "Backup folder not available"
        if (!dir.canWrite()) return "Tarab can't write to that folder any more. Choose it again."

        val existing = HashMap<String, DocumentFile>()
        dir.listFiles().forEach { f -> f.name?.let { existing[it] = f } }

        val songs = library.musicDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 0 && Library.isAudio(it.name) }
            ?.sortedBy { it.lastModified() }
            ?: emptyList()
        val todo = songs.filter { f -> existing[f.name]?.length() != f.length() }
        _state.value = State(running = true, done = 0, total = todo.size, message = "Backing up ${todo.size} songs…")

        var copied = 0
        var failed = 0
        todo.forEachIndexed { i, f ->
            val ok = stagedWrite(dir, f.name, existing[f.name], f.length()) { out ->
                ctx.contentResolver.openOutputStream(out.uri, "w")?.use { os ->
                    f.inputStream().use { it.copyTo(os, 256 * 1024) }
                } == f.length()
            }
            if (ok) copied++ else failed++
            _state.value = State(running = true, done = i + 1, total = todo.size, message = "Backing up songs… ${i + 1} / ${todo.size}")
        }

        val metaOk = runCatching {
            val json = Backup.export(ctx, library, prefs, ai)
            stagedWrite(dir, LIBRARY_FILE, existing[LIBRARY_FILE], json.toByteArray().size.toLong()) {
                Backup.writeTo(ctx, it.uri, json)
            }
        }.getOrDefault(false)

        if (failed == 0 && metaOk) sp(ctx).edit().putLong("last", System.currentTimeMillis()).apply()
        val total = songs.size - failed
        return buildString {
            append(if (copied == 0 && failed == 0) "All $total songs are already backed up" else "Backed up $copied new songs ($total in the folder)")
            if (failed > 0) append(". $failed could not be copied (is the folder full?)")
            if (!metaOk) append(". Playlists file could not be written")
        }
    }

    // Providers without rename support can still create new backups. Never
    // truncate an existing document, even when the provider cannot replace it.
    private fun stagedWrite(dir: DocumentFile, name: String, old: DocumentFile?,
                            size: Long, write: (DocumentFile) -> Boolean): Boolean = runCatching {
        val id = java.util.UUID.randomUUID()
        val out = dir.createFile("application/octet-stream", if (old == null) name else "$id.part")
            ?: (if (old == null && name != LIBRARY_FILE)
                dir.createFile(mimeFor(name), name.substringBeforeLast('.')) else null)
            ?: return false
        var committed = false
        try {
            if (!write(out) || out.length() != size) return false
            if (old == null) {
                committed = out.name == name
            } else {
                if (!old.renameTo("$id.previous")) return false
                try {
                    committed = out.renameTo(name) && out.name == name
                } finally {
                    if (!committed) runCatching { old.renameTo(name) }
                }
                if (committed) runCatching { old.delete() }
            }
            committed
        } finally {
            if (!committed) runCatching { out.delete() }
        }
    }.getOrDefault(false)

    /** Blocking. Copies the songs in [tree] into the library, then restores playlists etc. */
    fun restore(ctx: Context, tree: Uri, library: Library, prefs: Prefs): String {
        val dir = DocumentFile.fromTreeUri(ctx, tree) ?: return "That folder can't be opened"
        val files = dir.listFiles()
        val audio = files.filter { it.isFile && Library.isAudio(it.name ?: "") }
        val todo = audio.filter { f ->
            val dest = File(library.musicDir, f.name!!)
            !dest.exists() || dest.length() != f.length()
        }
        val free = library.musicDir.usableSpace
        val need = todo.sumOf { it.length() }
        if (need > free) {
            return "Not enough space: the songs need ${need / (1024 * 1024)} MB, " +
                "the phone has ${free / (1024 * 1024)} MB free"
        }
        _state.value = State(running = true, done = 0, total = todo.size, message = "Restoring ${todo.size} songs…")

        var restored = 0
        var failed = 0
        todo.forEachIndexed { i, f ->
            val dest = File(library.musicDir, f.name!!)
            val part = runCatching { File.createTempFile("restore-", ".part", library.musicDir) }
                .getOrNull() ?: run { failed++; return@forEachIndexed }
            val ok = runCatching {
                ctx.contentResolver.openInputStream(f.uri)?.use { input ->
                    part.outputStream().use { input.copyTo(it, 256 * 1024) }
                } != null && part.length() == f.length()
            }.getOrDefault(false)
            if (ok && part.renameTo(dest)) restored++
            else { part.delete(); failed++ }
            _state.value = State(running = true, done = i + 1, total = todo.size, message = "Restoring songs… ${i + 1} / ${todo.size}")
        }
        library.rescan()

        val libFile = files.firstOrNull { it.name == LIBRARY_FILE }
        val metaNote = if (libFile != null) Backup.import(ctx, libFile.uri, library, prefs) else null

        // from now on, back up into the same folder
        if (folder(ctx) == null) setFolder(ctx, tree)

        return buildString {
            append(
                if (todo.isEmpty()) "All ${audio.size} songs were already on the phone"
                else "Restored $restored songs"
            )
            if (failed > 0) append(", $failed failed")
            if (metaNote != null) append(". $metaNote")
            else append(". No $LIBRARY_FILE in that folder, so playlists were not restored")
        }
    }
}
