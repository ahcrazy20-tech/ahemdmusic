package com.ahmedsoliman.asmusic.core

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Surface
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * A tall video of a part of a song for WhatsApp status, stories and reels: the cover, the
 * words in time, and the sound moving. Made on the phone, nothing is uploaded.
 */
object StoryVideo {

    const val W = 720; const val H = 1280; const val FPS = 24

    enum class Look { COVER, WORDS }

    /** Everything one picture needs; [levels] has [STEPS] values a second. */
    class Scene(val title: String, val artist: String, cover: Bitmap?, val look: Look, val lines: List<Lyrics.Line>, val startMs: Long, val lengthMs: Long, var levels: FloatArray = FloatArray(0)) {
        internal val accent: Int = cover?.let { accentOf(it) } ?: Color.rgb(255, 92, 138)
        internal val back = backdrop(cover, accent)
        internal val art = roundCover(cover, accent)
        internal val timed = lines.filter { it.atMs >= 0 }
    }

    private const val STEPS = 20
    private const val ART = 440

    private fun accentOf(b: Bitmap): Int {
        val s = Bitmap.createScaledBitmap(b, 12, 12, true)
        var best = Color.rgb(255, 92, 138); var top = 0.15f
        val hsv = FloatArray(3)
        for (x in 0 until 12) for (y in 0 until 12) {
            Color.colorToHSV(s.getPixel(x, y), hsv)
            val v = hsv[1] * hsv[2]
            if (v > top) { top = v; best = Color.HSVToColor(floatArrayOf(hsv[0], hsv[1].coerceIn(0.35f, 0.75f), 1f)) }
        }
        return best
    }

    private fun backdrop(cover: Bitmap?, accent: Int): Bitmap {
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); val p = Paint(Paint.FILTER_BITMAP_FLAG)
        c.drawColor(Color.rgb(18, 12, 28))
        if (cover != null) {
            // shrunk to a few points and stretched again: the cheapest soft blur there is
            var tiny = Bitmap.createScaledBitmap(cover, 24, 24, true)
            tiny = Bitmap.createScaledBitmap(tiny, 96, 96, true)
            c.drawBitmap(tiny, null, RectF((W - H) / 2f, 0f, (W + H) / 2f, H.toFloat()), p)
        } else {
            p.shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), accent, Color.rgb(40, 16, 70), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p); p.shader = null
        }
        p.shader = LinearGradient(0f, 0f, 0f, H.toFloat(), intArrayOf(0x66000000, 0x4D000000, 0xD9000000.toInt()), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)
        return out
    }

    private fun roundCover(cover: Bitmap?, accent: Int): Bitmap {
        val out = Bitmap.createBitmap(ART, ART, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val r = RectF(0f, 0f, ART.toFloat(), ART.toFloat())
        if (cover != null) {
            val side = minOf(cover.width, cover.height); val k = ART.toFloat() / side
            p.shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setTranslate(-(cover.width - side) / 2f, -(cover.height - side) / 2f); postScale(k, k) })
            }
        } else p.shader = LinearGradient(0f, 0f, ART.toFloat(), ART.toFloat(), accent, Color.rgb(60, 24, 110), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, 44f, 44f, p)
        if (cover == null) {
            p.shader = null; p.color = Color.WHITE; p.textSize = 200f; p.textAlign = Paint.Align.CENTER
            c.drawText("♪", ART / 2f, ART / 2f + 70f, p)
        }
        return out
    }

    private fun words(c: Canvas, text: CharSequence, y: Float, size: Float, alpha: Float, bold: Boolean, maxLines: Int, fromBottom: Boolean = false): Float {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE; p.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt(); p.textSize = size
        p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        p.setShadowLayer(8f, 0f, 2f, 0x66000000)
        val l = StaticLayout.Builder.obtain(text, 0, text.length, p, W - 110).setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(0f, 1.12f).build()
        c.save(); c.translate(55f, if (fromBottom) y - l.height else y); l.draw(c); c.restore()
        return l.height.toFloat()
    }

    /** The line with the words that were already sung in gold; as it is when nobody timed its words. */
    private fun sung(line: Lyrics.Line, now: Long): CharSequence {
        if (line.words.isEmpty()) return line.text
        val lit = WordSheet.lit(line, now, null); val out = android.text.SpannableString(line.text); var from = 0
        WordSheet.words(line.text).forEachIndexed { i, w ->
            val a = line.text.indexOf(w, from); from = a + w.length
            val f = (lit - i).coerceIn(0f, 1f)
            // from white to gold while the word is being sung
            if (f > 0) out.setSpan(android.text.style.ForegroundColorSpan(Color.rgb(255, 255 - (31 * f).toInt(), 255 - (153 * f).toInt())), a, from, 0)
        }
        return out
    }

    /** Draws the picture at [t] ms from the start of the video. */
    fun draw(c: Canvas, s: Scene, t: Long) {
        val part = t.toFloat() / s.lengthMs.coerceAtLeast(1)
        val level = s.levels.getOrElse((t * STEPS / 1000).toInt()) { 0.3f }
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        // the background drifts slowly closer
        c.save(); val z = 1f + 0.08f * part; c.scale(z, z, W / 2f, H / 2f); c.drawBitmap(s.back, 0f, 0f, null); c.restore()

        val now = s.startMs + t
        val at = s.timed.indexOfLast { it.atMs <= now }
        val big = s.look == Look.COVER || s.timed.isEmpty()
        val size = if (big) ART.toFloat() else 170f
        val top = if (big) 150f else 90f
        c.save()
        val beat = 1f + 0.03f * level
        c.scale(beat, beat, W / 2f, top + size / 2)
        c.drawBitmap(s.art, null, RectF((W - size) / 2, top, (W + size) / 2, top + size), p)
        c.restore()
        var y = top + size + if (big) 44f else 24f
        y += words(c, s.title, y, if (big) 46f else 34f, 1f, true, 2) + 6f
        y += words(c, s.artist, y, if (big) 32f else 26f, 0.75f, false, 1)

        if (at >= 0 || s.timed.isNotEmpty()) {
            val line = s.timed.getOrNull(at)
            // a new line slides up into its place
            val fresh = if (line == null) 1f else ((now - line.atMs) / 260f).coerceIn(0f, 1f)
            val mid = if (big) 850f else 560f
            if (line != null) {
                val h = words(c, sung(line, now), mid + 34f * (1 - fresh), if (big) 50f else 66f, fresh, true, if (big) 3 else 4)
                s.timed.getOrNull(at + 1)?.let { words(c, it.text, mid + h + 26f, if (big) 32f else 40f, 0.45f, false, 2) }
            } else s.timed.firstOrNull()?.let { words(c, it.text, mid, if (big) 32f else 40f, 0.45f, false, 2) }
            if (!big && at > 0) words(c, s.timed[at - 1].text, mid - 24f, 38f, 0.35f, false, 2, fromBottom = true)
        }

        // the sound itself: a moment before now on the left, a moment after on the right
        p.color = s.accent
        val bars = 41; val gap = 12f; val x0 = (W - (bars - 1) * gap) / 2
        for (i in 0 until bars) {
            val k = (t * STEPS / 1000).toInt() + i - bars / 2
            val h = 6f + 74f * s.levels.getOrElse(k) { 0f } * (1f - kotlin.math.abs(i - bars / 2) / (bars * 0.62f))
            p.alpha = if (i <= bars / 2) 255 else 120
            c.drawRoundRect(RectF(x0 + i * gap - 3.5f, 1128f - h / 2, x0 + i * gap + 3.5f, 1128f + h / 2), 4f, 4f, p)
        }
        p.alpha = 255
        words(c, "♪ طرب", 1192f, 28f, 0.8f, true, 1)
        p.color = 0x40FFFFFF; c.drawRect(0f, H - 8f, W.toFloat(), H.toFloat(), p)
        p.color = s.accent; c.drawRect(0f, H - 8f, W * part.coerceIn(0f, 1f), H.toFloat(), p)
    }

    private class Packet(val data: ByteArray, val us: Long, val flags: Int)

    /** Blocking, about as long as the clip itself on a slow phone. [stop] ends it early with null. */
    fun make(ctx: Context, scene: Scene, sound: String, soundFromMs: Long, stop: () -> Boolean, progress: (Float) -> Unit): File? {
        val out = File(ShareKit.shareDir(ctx), "tarab-${System.currentTimeMillis()}.mp4")
        var aFormat: MediaFormat? = null
        val packets = ArrayList<Packet>()
        val frames = (scene.lengthMs * StemCutter.RATE / 1000).toInt()
        val power = DoubleArray((scene.lengthMs * STEPS / 1000).toInt() + 1)
        PcmReader(sound).use { r ->
            AacEncoder(160_000, { aFormat = it }) { b, i -> packets += Packet(ByteArray(i.size).also { b.get(it) }, i.presentationTimeUs, i.flags) }.use { e ->
                r.seek(soundFromMs)
                val buf = FloatArray(2048 * 2); var n = 0
                val fade = StemCutter.RATE * 6 / 10
                while (n < frames && !stop()) {
                    val k = r.read(buf, minOf(2048, frames - n)); if (k == 0) break
                    for (i in 0 until k) {
                        val g = minOf(1f, (n + i) / (fade * 0.3f), (frames - n - i).toFloat() / fade)
                        buf[2 * i] *= g; buf[2 * i + 1] *= g
                        val m = (buf[2 * i] + buf[2 * i + 1]) * 0.5f
                        power[((n + i).toLong() * STEPS / StemCutter.RATE).toInt()] += (m * m).toDouble()
                    }
                    e.write(buf, k); n += k
                }
                e.finish()
            }
        }
        if (stop()) return null
        val loud = power.maxOrNull()?.coerceAtLeast(1e-6) ?: 1.0
        scene.levels = FloatArray(power.size) { sqrt(power[it] / loud).toFloat() }

        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, 3_500_000)
        f.setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var gl: Gl? = null
        var mux: MediaMuxer? = null
        try {
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            gl = Gl(codec.createInputSurface())
            codec.start()
            val m = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { mux = it }
            val info = MediaCodec.BufferInfo(); val ai = MediaCodec.BufferInfo()
            var vTrack = -1; var aTrack = -1; var sent = 0
            fun audioUpTo(us: Long) {
                while (sent < packets.size && packets[sent].us <= us) {
                    val k = packets[sent++]
                    ai.set(0, k.data.size, k.us, k.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME); m.writeSampleData(aTrack, ByteBuffer.wrap(k.data), ai)
                }
            }
            fun drain(waitUs: Long): Boolean {
                while (true) {
                    val o = codec.dequeueOutputBuffer(info, waitUs)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        vTrack = m.addTrack(codec.outputFormat); aTrack = m.addTrack(aFormat ?: throw IOException("no sound"))
                        m.start()
                    } else if (o >= 0) {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && vTrack >= 0) {
                            audioUpTo(info.presentationTimeUs)
                            m.writeSampleData(vTrack, codec.getOutputBuffer(o)!!, info)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                    } else return false
                }
            }
            val pic = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); val c = Canvas(pic)
            val total = (scene.lengthMs * FPS / 1000).toInt()
            for (i in 0 until total) {
                if (stop()) return null
                draw(c, scene, i * 1000L / FPS)
                gl.show(pic, i * 1_000_000_000L / FPS)
                drain(0)
                progress((i + 1f) / total)
            }
            codec.signalEndOfInputStream()
            var tries = 0
            while (!drain(10_000)) if (++tries > 1000) throw IOException("the video encoder never finished")
            audioUpTo(Long.MAX_VALUE)
            m.stop()
            return out
        } catch (t: Throwable) {
            out.delete(); throw t
        } finally {
            gl?.close()
            runCatching { codec.stop() }; codec.release()
            runCatching { mux?.release() }
            if (stop()) out.delete()
        }
    }

    /** Copies the video into the phone's gallery (Android 10+). */
    fun toGallery(ctx: Context, f: File, name: String): Boolean = Build.VERSION.SDK_INT >= 29 && runCatching {
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.mp4"); put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Tarab")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v)!!
        ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        true
    }.getOrDefault(false)

    /** Puts bitmaps on the encoder's surface with an exact time on each, which a plain canvas can't do. */
    private class Gl(private val surface: Surface) {
        private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: android.opengl.EGLContext
        private val window: android.opengl.EGLSurface
        private var first = true

        init {
            val v = IntArray(2)
            if (!EGL14.eglInitialize(display, v, 0, v, 1)) throw IOException("no graphics")
            val conf = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            // 0x3142 = "can be recorded"
            EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142, 1, EGL14.EGL_NONE), 0, conf, 0, 1, n, 0)
            if (n[0] == 0) throw IOException("no graphics mode for video")
            context = EGL14.eglCreateContext(display, conf[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            window = EGL14.eglCreateWindowSurface(display, conf[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            if (!EGL14.eglMakeCurrent(display, window, window, context)) throw IOException("graphics refused")
            fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it, src); GLES20.glCompileShader(it) }
            val prog = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, "attribute vec2 p; varying vec2 t; void main(){ gl_Position=vec4(p,0.,1.); t=vec2(p.x*.5+.5,.5-p.y*.5); }"))
            GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER, "precision mediump float; varying vec2 t; uniform sampler2D s; void main(){ gl_FragColor=vec4(texture2D(s,t).rgb,1.); }"))
            GLES20.glLinkProgram(prog); GLES20.glUseProgram(prog)
            val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); quad.position(0)
            val at = GLES20.glGetAttribLocation(prog, "p")
            GLES20.glEnableVertexAttribArray(at); GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, quad)
            val tex = IntArray(1); GLES20.glGenTextures(1, tex, 0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glViewport(0, 0, W, H)
        }

        fun show(b: Bitmap, ns: Long) {
            if (first) { GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0); first = false } else GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, b)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            EGLExt.eglPresentationTimeANDROID(display, window, ns)
            if (!EGL14.eglSwapBuffers(display, window)) throw IOException("the video surface closed")
        }

        fun close() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, window); EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread(); EGL14.eglTerminate(display)
            surface.release()
        }
    }
}
