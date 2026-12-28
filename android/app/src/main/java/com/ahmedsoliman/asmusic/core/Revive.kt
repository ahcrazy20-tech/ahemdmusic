package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** Cleans an old recording ([OldSound]) into `Studio/<song>/clean.m4a`. The song itself is never touched. */
object Revive {
    private lateinit var app: AsMusicApp
    /** What was found in a song and how strongly it was cleaned. */
    data class Done(val file: File, val strength: OldSound.Strength, /** Scratches a second. */ val clicks: Float, /** Music over hiss, in dB. */ val noisy: Float)
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    fun init(app: AsMusicApp) { this.app = app }
    private fun folder(id: String) = File(app.getExternalFilesDir(null) ?: app.filesDir, "Studio/clean-${Bench.hash(id)}")

    fun of(id: String): Done? {
        val f = File(folder(id), "clean.m4a"); val n = File(folder(id), "about")
        if (!f.exists() || !n.exists()) return null
        return runCatching { n.readText().split(' ').let { Done(f, OldSound.Strength.valueOf(it[0]), it[1].toFloat(), it[2].toFloat()) } }.getOrNull()
    }

    fun clean(song: Song, how: OldSound.Strength) {
        if (song.id.startsWith("stream:")) return
        Bench.add(Bench.Kind.CLEAN, song.id, song.title) { d ->
            val dir = folder(song.id).also { it.mkdirs() }
            fun pass(text: String, each: (FloatArray, Int) -> Unit) = PcmReader(song.path).use { r ->
                val buf = FloatArray(8192 * 2); val total = (r.durationMs * StemCutter.RATE / 1000).coerceAtLeast(1); var read = 0L
                d.show(text, 0f)
                while (true) {
                    d.check(); val k = r.read(buf, 8192); if (k == 0) break
                    each(buf, k); read += k
                    if (read / 8192 % 40 == 0L) d.show(text, (read.toFloat() / total).coerceIn(0f, 1f))
                }
            }
            val first = OldSound.Listen(StemCutter.RATE)
            pass("Learning what the hiss sounds like") { b, n -> first.push(b, n) }
            val known = first.learned()
            M4aFile(File(dir, "clean.m4a")).use { out ->
                val second = OldSound.Clean(StemCutter.RATE, known, how) { b, n -> out.write(b, n) }
                pass("Cleaning the recording") { b, n -> second.push(b, n) }
                second.finish(); out.finish()
            }
            File(dir, "about").writeText("${how.name} ${known.clicks} ${known.noisy}")
            _version.value++
        }
    }

    /** The cleaned song goes into the library beside the old one. */
    fun keep(song: Song): Song? {
        val d = of(song.id) ?: return null
        val title = "${song.title} (${tr("Cleaned")})"
        val target = File(app.library.musicDir, TitleCleaner.safeFileName("${song.artist} - $title") + ".m4a")
        return runCatching {
            d.file.copyTo(target, overwrite = true)
            app.library.registerDownloaded(target, title, song.artist, null, song.artworkUrl)
            val fresh = app.library.songs.value.firstOrNull { it.path == target.path }
            if (fresh != null) runCatching { Artwork.file(song.id).takeIf { it.exists() }?.copyTo(Artwork.file(fresh.id), overwrite = true) }
            fresh
        }.onFailure { target.delete() }.getOrNull()
    }

    fun forget(id: String) { folder(id).deleteRecursively(); _version.value++ }
}
