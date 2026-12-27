package com.ahmedsoliman.asmusic.core

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.R
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Hands pictures to the car screen, the lock screen and Bluetooth displays, which run
 * outside the app and can't open its files or the web. A picture is made at the moment the
 * screen asks for it, so a list of 400 songs opens at once and only what is seen is drawn.
 *
 * Read only, and only pictures: an address names a song, singer, list or sign, never a file.
 * `v` in an address changes when the picture behind it does, because the car remembers
 * pictures by their address.
 */
class CarArt : ContentProvider() {

    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<String>?) = 0
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("read only")
        val app = context?.applicationContext as? AsMusicApp ?: throw FileNotFoundException("not ready")
        val f = runCatching { picture(app, uri) }.onFailure { CrashLog.note("car picture failed: ${it.message}") }.getOrNull()
            ?: throw FileNotFoundException("no such picture")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    companion object {

        private val workers = Executors.newFixedThreadPool(3) { r -> Thread(r, "car-art").apply { isDaemon = true } }
        /** Covers of lists and web songs the car was just shown: address → what it is made of. */
        private val lists = ConcurrentHashMap<String, List<String>>()
        private val web = ConcurrentHashMap<String, Pair<String, String>>()
        /** Singers nobody has a photo of; asked again after a restart. */
        private val noPhoto = ConcurrentHashMap.newKeySet<String>()
        private val asking = ConcurrentHashMap.newKeySet<String>()

        private val SIGNS = mapOf(
            "heart" to R.drawable.ic_car_heart, "recent" to R.drawable.ic_car_recent, "drive" to R.drawable.ic_car_drive,
            "radio" to R.drawable.ic_car_radio, "sparkles" to R.drawable.ic_car_sparkles, "shuffle" to R.drawable.ic_car_shuffle,
            "play" to R.drawable.ic_car_play, "globe" to R.drawable.ic_car_globe, "new" to R.drawable.ic_car_new,
            "repeat" to R.drawable.ic_car_repeat, "moon" to R.drawable.ic_car_moon, "bolt" to R.drawable.ic_car_bolt,
            "clock" to R.drawable.ic_car_clock, "book" to R.drawable.ic_car_book, "album" to R.drawable.ic_car_album,
            "star" to R.drawable.ic_car_star, "lists" to R.drawable.ic_car_lists, "singers" to R.drawable.ic_car_singers,
            "library" to R.drawable.ic_car_library
        )

        private fun uri(ctx: Context, kind: String, id: String, v: Any): Uri =
            Uri.Builder().scheme("content").authority("${ctx.packageName}.carart").appendPath(kind).appendPath(id)
                .appendQueryParameter("v", v.toString()).build()

        /** The song's cover as a square; its singer's photo or a letter until there is one. */
        fun song(ctx: Context, s: Song): Uri = uri(ctx, "song", s.id, Artwork.file(s.id).lastModified() / 1000)

        fun singer(ctx: Context, name: String): Uri = uri(ctx, "singer", name, photo(ctx, name).lastModified() / 1000)

        fun sign(ctx: Context, name: String, seed: Int): Uri = uri(ctx, "sign", name, seed)

        /** A number to read at a glance: how many minutes the trip takes. */
        fun number(ctx: Context, n: Int, seed: Int): Uri = uri(ctx, "number", n.toString(), seed)

        /** One picture out of the covers of [songs]; [sign] when none of them has a cover. */
        fun list(ctx: Context, songs: List<Song>, sign: String): Uri {
            // covers are read from the files one by one; the list gets its four as they arrive
            songs.asSequence().take(8).filter { !Artwork.file(it.id).exists() }.forEach { Artwork.ensure(it) }
            val with = songs.asSequence().filter { Artwork.file(it.id).exists() }.take(24).distinctBy { Artwork.file(it.id).length() }.take(4).map { it.id }.toList()
            if (with.isEmpty()) return sign(ctx, sign, songs.size)
            val key = Integer.toHexString((with.take(if (with.size < 4) 1 else 4).map { it to Artwork.file(it).lastModified() }).hashCode())
            if (lists.size > 400) lists.clear()
            lists[key] = with
            return uri(ctx, "list", key, 1)
        }

        /** A web picture (online songs, radio stations), fetched by us because the car can't. */
        fun online(ctx: Context, r: SearchResult, sign: String): Uri {
            val url = r.thumbnail?.takeIf { it.startsWith("http") } ?: return sign(ctx, sign, r.title.hashCode())
            val key = Integer.toHexString(url.hashCode())
            if (web.size > 400) web.clear()
            web[key] = url to sign
            return uri(ctx, "web", key, 1)
        }

        /** Fetches the photos of [names] ahead of time; true when a new one arrived. */
        fun learn(ctx: Context, names: List<String>): Boolean =
            names.filter { !photo(ctx, it).exists() && it !in noPhoto }.map { n -> workers.submit<Boolean> { fetchPhoto(ctx, n) } }
                .count { f -> runCatching { f.get(25, TimeUnit.SECONDS) }.getOrDefault(false) } > 0

        private fun safe(s: String) = s.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(40) + "_" + Integer.toHexString(s.hashCode())

        private fun photo(ctx: Context, name: String) = File(CarTiles.dir(ctx), "singer_${safe(NameGuess.person(name))}.jpg")

        private fun fetchPhoto(ctx: Context, name: String): Boolean {
            val out = photo(ctx, name)
            if (out.exists()) return false
            if (name in noPhoto || !asking.add(name)) return false
            try {
                val url = ArtistDiscovery.picture(name)
                // the catalogue answers with a grey head for singers it has no picture of
                if (url.isNullOrBlank() || "/artist//" in url) { if (url != null) noPhoto.add(name); return false }
                return download(url.replace("1000x1000", "500x500"), out)
            } finally {
                asking.remove(name)
            }
        }

        private fun download(url: String, out: File): Boolean {
            val bytes = Net.getBytes(Net.sanitize(url), 9000) ?: return false
            val raw = File(out.parentFile, "${out.name}.raw${System.nanoTime()}")
            return try {
                raw.writeBytes(bytes)
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(raw.path, o)
                minOf(o.outWidth, o.outHeight) >= 48 && CarTiles.square(raw, out) != null
            } finally {
                raw.delete()
            }
        }

        /** Waits a moment for a picture from the web; the work goes on when it takes longer. */
        private fun soon(seconds: Long, work: () -> Unit) {
            runCatching { workers.submit(work).get(seconds, TimeUnit.SECONDS) }
        }

        private fun picture(app: AsMusicApp, uri: Uri): File? {
            val seg = uri.pathSegments
            if (seg.size != 2) return null
            val (kind, id) = seg
            val v = uri.getQueryParameter("v")?.take(20)?.filter { it.isLetterOrDigit() || it == '-' }.orEmpty()
            val dir = CarTiles.dir(app)
            fun file(name: String) = File(dir, "$name.jpg")
            fun made(name: String, make: (File) -> File?): File? = file(name).let { f ->
                if (f.exists()) f.also { it.setLastModified(System.currentTimeMillis()) } else make(f)
            }
            fun letter(name: String) = CarText.singer(name).ifBlank { "♪" }.let { n -> made("letter_${safe(n)}") { CarTiles.letter(n, it) } }
            fun face(name: String, wait: Boolean): File? {
                val f = photo(app, name)
                if (!f.exists() && wait) soon(4) { fetchPhoto(app, name) }
                if (f.exists()) return f
                val cover = AgentTools.bySinger(app.library.songs.value, name).firstOrNull { Artwork.file(it.id).exists() }
                return cover?.let { c -> made("song_${safe(c.id)}_${Artwork.file(c.id).lastModified() / 1000}") { CarTiles.square(Artwork.file(c.id), it) } } ?: letter(name)
            }
            return when (kind) {
                "song" -> {
                    val s = app.library.song(id) ?: return null
                    val cover = Artwork.file(id)
                    if (!cover.exists()) {
                        Artwork.ensure(s)
                        for (i in 0 until 12) { if (cover.exists()) break; Thread.sleep(200) }
                    }
                    // a cover that is still being written can't be read yet: show the singer this time
                    (if (cover.exists()) made("song_${safe(id)}_${cover.lastModified() / 1000}") { CarTiles.square(cover, it) } else null)
                        ?: photo(app, s.artist).takeIf { it.exists() } ?: letter(s.artist)
                }
                "singer" -> face(id, wait = true)
                "list" -> made("list_${safe(id)}") { f -> lists[id]?.map { Artwork.file(it) }?.filter { it.exists() }?.let { CarTiles.mosaic(it, f) } }
                    ?: made("sign_lists_0") { CarTiles.icon(app, R.drawable.ic_car_lists, 0, it) }
                "sign" -> SIGNS[id]?.let { res -> made("sign_${id}_$v") { CarTiles.icon(app, res, v.toIntOrNull() ?: 0, it) } }
                "number" -> id.toIntOrNull()?.takeIf { it in 1..999 }?.let { n -> made("number_${n}_$v") { CarTiles.letter("$n", it, v.toIntOrNull() ?: 0) } }
                "web" -> {
                    val (url, sign) = web[id] ?: (null to "globe")
                    val f = file("web_${safe(id)}")
                    if (!f.exists() && url != null) soon(5) { download(url, f) }
                    if (f.exists()) f else SIGNS[sign]?.let { res -> made("sign_${sign}_0") { CarTiles.icon(app, res, 0, it) } }
                }
                else -> null
            }
        }
    }
}
