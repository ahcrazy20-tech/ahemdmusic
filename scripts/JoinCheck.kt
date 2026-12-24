// Used by the "sources" job: joins a real song with the app's own code.
// kotlinc Hls.kt M4aWriter.kt JoinCheck.kt ; args: playlist address, output file
import com.ahmedsoliman.asmusic.core.Hls
import com.ahmedsoliman.asmusic.core.M4aWriter
import java.io.File
import java.net.URL

fun get(u: String) = URL(u).openConnection().apply {
    connectTimeout = 10_000; readTimeout = 10_000
    setRequestProperty("User-Agent", System.getenv("JOIN_UA") ?: "Mozilla/5.0")
}.getInputStream().use { it.readBytes() }

fun main(a: Array<String>) {
    val list = Hls.parse(String(get(a[0])), a[0]) ?: error("not a whole open playlist")
    M4aWriter(File(a[1])).use { w ->
        list.init?.let { w.header(get(it)) }
        list.parts.forEach { w.part(get(it)) }
        w.finish()
        println("app joined ${list.parts.size} parts: ${"%.1f".format(w.seconds)}s of ${"%.1f".format(list.seconds)}s")
    }
}
