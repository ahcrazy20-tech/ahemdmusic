package com.ahmedsoliman.asmusic.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * "Fix all tags": works out the real singer (plus a clean title and the album) for
 * every song, so the library can be grouped and turned into per-artist playlists.
 *
 * Three layers, most certain first:
 *  1. rules: junk words, "Artist - Title" file names, "X - Topic" / "XVEVO" channels;
 *  2. the music catalogue (Deezer, then iTunes): a hit only counts when the title
 *     words line up, and it may only replace an artist that is missing or looks like
 *     an uploader / label channel, never a real name the user has;
 *  3. the AI (if set up), only for songs that still have no believable artist.
 *
 * Nothing is written until the user reviews the list. Applying keeps a snapshot of
 * the old values, so the whole batch can be undone.
 */
object TagFixer {

    data class Fix(
        val songId: String,
        val oldTitle: String,
        val oldArtist: String,
        val oldAlbum: String?,
        val newTitle: String,
        val newArtist: String,
        val newAlbum: String?,
        val source: String
    ) {
        val artistChanged get() = newArtist != oldArtist
        val changed get() = newTitle != oldTitle || artistChanged || (newAlbum != null && newAlbum != oldAlbum)
    }

    /** Uploader channels and labels that are not the singer. */
    private val LABELS = listOf(
        "as music", "unknown", "various", "topic", "vevo", "official", "records", "music channel",
        "channel", " tv", "rotana", "mazzika", "nogoum", "melody", "free music", "lyrics", "nojoom",
        "universal music", "sony music", "warner", "platinum records", "el sobky", "high quality",
        "قناة", "روتانا", "مزيكا", "نجوم", "اغاني", "أغاني", "مهرجانات", "ميلودي", "حصريا", "طرب",
        "منوعات", "منوعه", "كوكتيل", "اغنية", "أغنية", "كليبات", "تسجيلات", "انتاج", "إنتاج",
        "playlist", "best of", "collection", "compilation", "hits", "songs", "music",
        "karaoke", "cover", "nightcore", "slowed", "remix"
    )

    fun suspicious(artist: String, title: String = ""): Boolean {
        val a = artist.trim().lowercase()
        if (a.isBlank() || a.length < 2) return true
        if (title.isNotBlank() && Dedupe.normalize(a) == Dedupe.normalize(title)) return true
        if (a.any { it.isDigit() } && a.count { it.isDigit() } > 3) return true
        if (a.split(Regex("\\s+")).size > 4) return true                 // a sentence, not a name
        if (title.isNotBlank()) {
            val na = Dedupe.normalize(a).replace(" ", "")
            val nt = Dedupe.normalize(title).replace(" ", "")
            if (nt.length >= 4 && na.contains(nt)) return true             // "منوعات Hiba Hiba" for the song "Hiba Hiba"
        }
        return LABELS.any { a.contains(it) }
    }

    /** Shown when no source is sure who sings it: better unknown than wrong. */
    const val UNKNOWN = "Unknown artist"

    /** "Wegz - Topic" → "Wegz", "AmrDiabVEVO" → "AmrDiab". */
    private fun stripChannel(a: String): String = a
        .replace(Regex("(?i)\\s*-\\s*topic$"), "")
        .replace(Regex("(?i)\\s*vevo$"), "")
        .replace(Regex("(?i)\\s*official( channel)?$"), "")
        .trim()

    // ------------------------------------------------------------------ scan

    /**
     * Blocking; run on IO. [online] uses the catalogue, [useAi] the configured model.
     * Progress is reported as (done, total).
     */
    fun scan(
        library: Library,
        ai: AiCore?,
        online: Boolean = true,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): List<Fix> {
        val songs = library.songs.value
        val total = songs.size
        val done = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(4)
        val jobs = songs.map { s ->
            Callable<Fix?> {
                val f = runCatching { one(library, s, online) }.getOrNull()
                onProgress(done.incrementAndGet(), total)
                f
            }
        }
        val fixes = ArrayList<Fix>()
        try {
            pool.invokeAll(jobs).forEach { fut -> runCatching { fut.get() }.getOrNull()?.let { fixes.add(it) } }
        } finally {
            pool.shutdown()
        }

        if (ai != null && ai.isConfigured()) {
            runCatching { aiPass(fixes, ai) }
        }
        // nobody is sure: say so instead of keeping a channel or a song title as the artist
        for (i in fixes.indices) {
            val f = fixes[i]
            if (suspicious(f.newArtist, f.newTitle) && f.newArtist != UNKNOWN) fixes[i] = f.copy(newArtist = UNKNOWN, source = "unsure")
        }
        return unify(fixes, library).filter { it.changed }
    }

    private fun one(library: Library, s: Song, online: Boolean): Fix {
        val (ruleTitle, ruleArtist0) = TitleDoctor.rules(s.title, s.artist)
        var title = ruleTitle
        var artist = stripChannel(ruleArtist0)
        val oldAlbum = library.tag(s.id, "album")
        var album: String? = null
        var source = "rules"

        // "Artist - Title" inside the title when the uploader isn't the singer
        if (suspicious(artist, title)) {
            Regex("^\\s*(.{2,40}?)\\s+[-–—|]\\s+(.{2,})$").find(title)?.let { m ->
                val left = m.groupValues[1].trim()
                if (!suspicious(left)) { artist = left; title = m.groupValues[2].trim(); source = "rules" }
            }
        }

        if (online) {
            val weak = suspicious(artist, title)
            val myDur = Ringtone.durationMs(s.path) / 1000
            val query = if (weak) title else "$artist $title"
            val hits = Catalog.searchTracks(query, 6)
            val hit = hits.firstOrNull { h ->
                val durOk = myDur <= 0 || h.durationSec <= 0 || kotlin.math.abs(myDur - h.durationSec) <= 20
                val titleOk = Catalog.overlap(title, h.title) >= (if (weak) 0.8 else 0.6)
                durOk && titleOk && !suspicious(h.artist, h.title) &&
                    (weak || Catalog.sameName(h.artist, artist))
            }
            if (hit != null) {
                if (weak && hit.artist.isNotBlank()) {
                    artist = hit.artist
                    source = "catalogue"
                }
                // keep the user's script and wording; only adopt the catalogue's when it's the same words
                if (Dedupe.normalize(hit.title) == Dedupe.normalize(title)) title = hit.title
                if (oldAlbum == null && !hit.album.isNullOrBlank() &&
                    !Dedupe.normalize(hit.album).equals(Dedupe.normalize(hit.title))
                ) {
                    album = hit.album; if (source == "rules") source = "catalogue"
                }
            }
        }
        return Fix(s.id, s.title, s.artist, oldAlbum, title, artist, album, source)
    }

    /** Ask the model who sings the songs that still have no believable artist. */
    private fun aiPass(fixes: MutableList<Fix>, ai: AiCore) {
        val unknown = fixes.withIndex().filter { suspicious(it.value.newArtist, it.value.newTitle) }.take(150)
        unknown.chunked(25).forEach { chunk ->
            val listing = chunk.mapIndexed { i, (_, f) -> "$i|${f.newTitle}|${f.oldArtist}" }.joinToString("\n")
            val reply = ai.chat(
                system = "You identify the singer of songs. Each line is `index|title|uploader`. " +
                    "The uploader may be a channel or label, not the singer. Return the real main " +
                    "singer's name as commonly written (Arabic singers in Arabic script if the title " +
                    "is Arabic). Give your confidence from 0 to 1. If you are not sure, return an empty artist. " +
                    "Never return the song title, a channel, a label or words like various/منوعات. Reply ONLY as JSON: " +
                    "[{\"i\":0,\"artist\":\"…\",\"c\":0.9}]",
                user = listing,
                temperature = 0.1,
                maxTokens = 900
            ) ?: return@forEach
            val arr = runCatching {
                JSONArray(reply.substring(reply.indexOf('['), reply.lastIndexOf(']') + 1))
            }.getOrNull() ?: return@forEach
            for (k in 0 until arr.length()) {
                val o = arr.optJSONObject(k) ?: continue
                val entry = chunk.getOrNull(o.optInt("i", -1)) ?: continue
                val name = o.optString("artist").trim()
                if (name.isBlank() || name.length > 60 || suspicious(name, entry.value.newTitle)) continue
                if (o.optDouble("c", 0.0) < 0.75) continue
                fixes[entry.index] = entry.value.copy(newArtist = name, source = "AI")
            }
        }
    }

    /** One spelling per artist: the variant most of the library already uses. */
    private fun unify(fixes: List<Fix>, library: Library): List<Fix> {
        val all = fixes.map { it.newArtist } + library.songs.value.map { it.artist }
        val best = HashMap<String, String>()
        all.filter { it.isNotBlank() }
            .groupBy { Dedupe.normalize(it).replace(" ", "") }
            .forEach { (_, variants) ->
                val pick = variants.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                if (pick != null) variants.forEach { best[it] = pick }
            }
        return fixes.map { it.copy(newArtist = best[it.newArtist] ?: it.newArtist) }
    }

    // ---------------------------------------------------------- apply / undo

    private fun undoFile(ctx: Context) = File(ctx.filesDir, "tag_undo.json")

    fun apply(ctx: Context, library: Library, fixes: List<Fix>): Int {
        if (fixes.isEmpty()) return 0
        val snapshot = JSONArray()
        val changes = LinkedHashMap<String, Map<String, String?>>()
        fixes.forEach { f ->
            snapshot.put(
                JSONObject().put("id", f.songId)
                    .put("t", library.tag(f.songId, "title") ?: JSONObject.NULL)
                    .put("a", library.tag(f.songId, "artist") ?: JSONObject.NULL)
                    .put("al", library.tag(f.songId, "album") ?: JSONObject.NULL)
            )
            val m = LinkedHashMap<String, String?>()
            m["title"] = f.newTitle
            m["artist"] = f.newArtist
            if (f.newAlbum != null) m["album"] = f.newAlbum
            changes[f.songId] = m
        }
        runCatching {
            undoFile(ctx).writeText(
                JSONObject().put("at", System.currentTimeMillis()).put("items", snapshot).toString()
            )
        }
        library.applyTags(changes)
        return fixes.size
    }

    fun canUndo(ctx: Context): Boolean = undoFile(ctx).exists()

    fun undoInfo(ctx: Context): Int = runCatching {
        JSONObject(undoFile(ctx).readText()).optJSONArray("items")?.length() ?: 0
    }.getOrDefault(0)

    fun undo(ctx: Context, library: Library): Int {
        val f = undoFile(ctx)
        val items = runCatching { JSONObject(f.readText()).optJSONArray("items") }.getOrNull() ?: return 0
        val changes = LinkedHashMap<String, Map<String, String?>>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            fun v(k: String) = if (o.isNull(k)) null else o.optString(k).ifBlank { null }
            changes[o.optString("id")] = mapOf("title" to v("t"), "artist" to v("a"), "album" to v("al"))
        }
        library.applyTags(changes)
        f.delete()
        return changes.size
    }
}
