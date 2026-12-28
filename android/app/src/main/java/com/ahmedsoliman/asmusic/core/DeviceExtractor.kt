package com.ahmedsoliman.asmusic.core

import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.HttpURLConnection
import java.net.URL

/**
 * The phone gets the song's audio address itself (NewPipe Extractor), with no converter
 * website in the middle. The sound is the original one, not converted to mp3 again.
 *
 * It is one more lane next to the servers, never a replacement: YouTube changes often and
 * sometimes blocks an address for a while. When that happens this engine rests and the
 * servers carry on.
 */
object DeviceExtractor {

    private val ready: Boolean by lazy {
        NewPipe.init(Http, Localization("en", "GB"), ContentCountry("EG"))
        true
    }

    fun resolve(vid: String): Resolver.Resolved? {
        if (vid.isBlank() || !ready) return null
        val info = try {
            StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$vid")
        } catch (e: Throwable) {
            rest(e)
            return null
        }
        val pick = StreamPick.best(
            info.audioStreams
                .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                .map { s ->
                    StreamPick.Option(
                        url = s.content,
                        ext = s.format?.suffix ?: "m4a",
                        kbps = s.averageBitrate,
                        original = s.audioTrackType == null || s.audioTrackType == AudioTrackType.ORIGINAL
                    )
                }
        )
        // no title: the one from the search list is already cleaned up
        if (pick != null && Net.probeForAudio(pick.url, null, 8000) && !Net.cutAfterFirstMegabyte(pick.url))
            return Resolver.Resolved(pick.url, pick.ext, StreamPick.DEVICE, null)
        return inPieces(runCatching { info.hlsUrl }.getOrNull())
    }

    /** The same sound as the m4a, in pieces YouTube does not cut off. */
    private fun inPieces(master: String?): Resolver.Resolved? {
        if (master.isNullOrBlank()) return null
        val list = Net.getString(master, 8000)?.let { Hls.bestAudio(it, master) } ?: return null
        if (Net.getString(list, 8000)?.let { Hls.parse(it, list) } == null) return null
        CrashLog.note("this phone: the plain file is refused, using the song in pieces")
        return Resolver.Resolved(list, "m4a", StreamPick.DEVICE, null, hls = true)
    }

    /** What a video can be played from: the list of pieces (picture and sound, any sharpness), one file with both, or two files. */
    class Video(val hls: String?, val both: ClipPick.File?, val picture: ClipPick.File?, val sound: String?, val title: String)

    fun video(vid: String, most: Int): Video? {
        if (vid.isBlank() || !ready) return null
        val info = try { StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$vid") } catch (e: Throwable) { rest(e); return null }
        fun files(l: List<org.schabi.newpipe.extractor.stream.VideoStream>, sound: Boolean) =
            l.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                .map { ClipPick.File(it.content, it.height.takeIf { h -> h > 0 } ?: Regex("(\\d{3,4})p").find(it.getResolution())?.groupValues?.get(1)?.toIntOrNull() ?: 0, it.format?.suffix == "mp4", sound) }
        val sound = info.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .map { StreamPick.Option(it.content, it.format?.suffix ?: "m4a", it.averageBitrate, it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL) }
            .let { StreamPick.best(it) }?.url
        return Video(runCatching { info.hlsUrl }.getOrNull()?.ifBlank { null }, ClipPick.best(files(info.videoStreams, true), most), ClipPick.best(files(info.videoOnlyStreams, false), most), sound, info.name.orEmpty())
            .takeIf { it.hls != null || it.both != null || (it.picture != null && it.sound != null) }
    }

    /** Videos as they are named on YouTube. */
    fun searchVideos(query: String): List<ClipPick.Found> {
        if (!ready) return emptyList()
        val handler = ServiceList.YouTube.searchQHFactory.fromQuery(query, listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), "")
        return SearchInfo.getInfo(ServiceList.YouTube, handler).relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { s ->
            val vid = Regex("[?&]v=([\\w-]{11})").find(s.url)?.groupValues?.get(1) ?: return@mapNotNull null
            ClipPick.Found(vid, s.name, s.uploaderName.orEmpty(), s.duration.toInt().coerceAtLeast(0))
        }
    }

    /** Songs only (no clips, reactions or hour-long mixes), from YouTube Music's catalogue. */
    fun searchSongs(query: String): List<SearchResult> {
        if (!ready) return emptyList()
        val handler = ServiceList.YouTube.searchQHFactory
            .fromQuery(query, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), "")
        val items: List<InfoItem> = SearchInfo.getInfo(ServiceList.YouTube, handler).relatedItems
        return items.filterIsInstance<StreamInfoItem>().mapNotNull { s ->
            val vid = Regex("[?&]v=([\\w-]{11})").find(s.url)?.groupValues?.get(1) ?: return@mapNotNull null
            SearchResult(
                vid = vid,
                title = s.name,
                artist = s.uploaderName.orEmpty(),
                thumbnail = s.thumbnails.maxByOrNull { it.width }?.url ?: "https://i.ytimg.com/vi/$vid/mqdefault.jpg",
                durationSec = s.duration.toInt().coerceAtLeast(0),
                source = SONGS
            )
        }
    }

    const val SONGS = "YouTube Music"

    private fun rest(e: Throwable) {
        // a cancelled lane throws too; that says nothing about YouTube
        if (Race.token()?.cancelled == true) return
        val blocked = e is SignInConfirmNotBotException || e is ReCaptchaException
        if (blocked) BackendHealth.park(StreamPick.DEVICE, 20 * 60)
        CrashLog.note("this phone: ${e.javaClass.simpleName} ${e.message?.take(120)}")
    }

    private object Http : Downloader() {
        private const val UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

        override fun execute(request: Request): Response {
            val c = URL(request.url()).openConnection() as HttpURLConnection
            // losing the race closes this connection, like every other lane's
            val handle = java.io.Closeable { runCatching { c.disconnect() } }
            Race.token()?.register(handle)
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 15_000
                c.requestMethod = request.httpMethod()
                c.setRequestProperty("User-Agent", UA)
                request.headers().forEach { (name, values) ->
                    values.forEachIndexed { i, v ->
                        if (i == 0) c.setRequestProperty(name, v) else c.addRequestProperty(name, v)
                    }
                }
                request.dataToSend()?.let { body ->
                    c.doOutput = true
                    c.outputStream.use { it.write(body) }
                }
                val code = c.responseCode
                if (code == 429) throw ReCaptchaException("Too many requests", request.url())
                val text = (if (code >= 400) c.errorStream else c.inputStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                val headers = c.headerFields.filterKeys { it != null }
                return Response(code, c.responseMessage, headers, text, c.url.toString())
            } finally {
                c.disconnect()
                Race.token()?.unregister(handle)
            }
        }
    }
}
