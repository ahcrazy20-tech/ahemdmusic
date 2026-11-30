package com.ahmedsoliman.asmusic.core

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.media.session.MediaSessionManager
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * "What song is this?" — two routes, because they solve different problems.
 *
 *  1. **On-device sniffing (free, instant, no key).** If the sound is coming from another
 *     app on this phone — YouTube, Instagram, a browser, TikTok — that app publishes a
 *     media session with the title and artist. Reading it needs no microphone and no
 *     service: just Notification-access permission, which the user grants once.
 *
 *  2. **Microphone listening (AudD).** For music playing in the room, in a car, on TV.
 *     Records ~7 seconds and posts it to AudD, which needs a free API token the user
 *     pastes in Settings. No token, no mic upload — nothing is sent anywhere silently.
 */
object Recognizer {

    data class Match(val title: String, val artist: String, val source: String)

    // ------------------------------------------------- 1. other apps on this phone

    fun hasNotificationAccess(ctx: Context): Boolean {
        val enabled = android.provider.Settings.Secure.getString(
            ctx.contentResolver, "enabled_notification_listeners"
        ) ?: return false
        return enabled.contains(ctx.packageName)
    }

    fun openNotificationAccess(ctx: Context) = runCatching {
        ctx.startActivity(
            android.content.Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Whatever another app is playing right now, if anything. */
    fun nowPlayingOnPhone(ctx: Context): Match? {
        if (!hasNotificationAccess(ctx)) return null
        val manager = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return null
        val component = ComponentName(ctx, NotificationAccess::class.java)
        val sessions = runCatching { manager.getActiveSessions(component) }.getOrNull() ?: return null

        for (controller in sessions) {
            if (controller.packageName == ctx.packageName) continue          // not ourselves
            val md = controller.metadata ?: continue
            val title = md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
                ?: md.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                ?: continue
            if (title.isBlank()) continue
            val artist = md.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
                ?: md.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: md.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                ?: ""
            val appName = runCatching {
                val pm = ctx.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(controller.packageName, 0)).toString()
            }.getOrDefault(controller.packageName)
            val (t, a) = TitleDoctor.rules(title, artist)
            return Match(t, a, appName)
        }
        return null
    }

    // ------------------------------------------------------- 2. microphone (AudD)

    fun canUseMic(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Blocking: records [seconds] of audio and asks AudD what it is.
     * Returns null when the token is missing, the upload fails, or nothing matched.
     */
    fun listen(ctx: Context, token: String, seconds: Int = 7, onStage: (String) -> Unit = {}): Match? {
        if (!canUseMic(ctx)) return null
        val file = File(ctx.cacheDir, "listen.m4a")
        if (file.exists()) file.delete()

        onStage("Listening…")
        val recorder = if (android.os.Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx)
        else @Suppress("DEPRECATION") MediaRecorder()
        val recorded = runCatching {
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(128000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            Thread.sleep(seconds * 1000L)
            recorder.stop()
            true
        }.getOrDefault(false)
        runCatching { recorder.release() }
        if (!recorded || !file.exists() || file.length() < 4096) return null

        onStage("Identifying…")
        return upload(file, token)
    }

    private fun upload(file: File, token: String): Match? {
        val boundary = "----asmusic" + System.currentTimeMillis()
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://api.audd.io/").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 20000
                readTimeout = 60000
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("User-Agent", Net.MOBILE_UA)
            }
            DataOutputStream(conn.outputStream).use { out ->
                fun field(name: String, value: String) {
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    out.write(value.toByteArray())
                    out.writeBytes("\r\n")
                }
                if (token.isNotBlank()) field("api_token", token)
                field("return", "apple_music,spotify")
                out.writeBytes("--$boundary\r\n")
                out.writeBytes(
                    "Content-Disposition: form-data; name=\"file\"; filename=\"listen.m4a\"\r\n"
                )
                out.writeBytes("Content-Type: audio/mp4\r\n\r\n")
                file.inputStream().use { it.copyTo(out) }
                out.writeBytes("\r\n--$boundary--\r\n")
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: return null
            val j = runCatching { JSONObject(body) }.getOrNull() ?: return null
            if (j.optString("status") != "success") return null
            val r = j.optJSONObject("result") ?: return null
            val title = r.optString("title", "").ifBlank { return null }
            Match(title, r.optString("artist", ""), "AudD")
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

/**
 * Empty listener — its only job is to exist so the system grants us permission to read
 * other apps' media sessions. It never reads a single notification.
 */
class NotificationAccess : android.service.notification.NotificationListenerService()
