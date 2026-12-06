package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/**
 * In-app updates. Every CI build publishes the APK plus a small update.json to the
 * GitHub release "tarab-latest"; the app compares that build number with its own
 * and, if newer, downloads the APK and hands it to Android's installer.
 */
object Updater {

    private const val BASE = "https://github.com/ahcrazy20-tech/ahemdmusic/releases/download/tarab-latest/"

    data class Info(val code: Long, val name: String, val notes: String, val apkUrl: String, val sizeMb: Double)

    /** A newer build than the installed one, once a check found it. */
    val available = MutableStateFlow<Info?>(null)
    /** Download progress 0..1 while the APK is downloading, null otherwise. */
    val progress = MutableStateFlow<Float?>(null)
    /** Set once the user dismisses the prompt, so it isn't shown again this session. */
    val dismissed = MutableStateFlow(false)

    fun installedCode(ctx: Context): Long = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }.getOrDefault(0L)

    /** Blocking: asks GitHub for the latest build. Returns it only if it is newer. */
    fun check(ctx: Context): Info? {
        val j = Net.getJson(BASE + "update.json?t=" + System.currentTimeMillis(), 15000) ?: return null
        val code = j.optLong("versionCode", 0L)
        val info = Info(
            code = code,
            name = j.optString("versionName", "4.0"),
            notes = j.optString("notes", ""),
            apkUrl = j.optString("apk", "").ifBlank { BASE + "AS-Music-android.apk" },
            sizeMb = j.optDouble("sizeMb", 0.0)
        )
        ctx.getSharedPreferences("asmusic_update", Context.MODE_PRIVATE).edit()
            .putLong("lastCheck", System.currentTimeMillis()).apply()
        val newer = code > installedCode(ctx)
        available.value = if (newer) info else null
        return if (newer) info else null
    }

    /** Checks at most every 12 hours (called on app open). */
    fun checkIfDue(ctx: Context) {
        val sp = ctx.getSharedPreferences("asmusic_update", Context.MODE_PRIVATE)
        if (!sp.getBoolean("auto", true)) return
        if (System.currentTimeMillis() - sp.getLong("lastCheck", 0L) < 12L * 3600 * 1000) return
        runCatching { check(ctx) }
    }

    fun autoCheck(ctx: Context) = ctx.getSharedPreferences("asmusic_update", Context.MODE_PRIVATE).getBoolean("auto", true)
    fun setAutoCheck(ctx: Context, on: Boolean) =
        ctx.getSharedPreferences("asmusic_update", Context.MODE_PRIVATE).edit().putBoolean("auto", on).apply()

    /** Blocking: downloads the APK to the shareable cache folder. */
    fun download(ctx: Context, info: Info): File? {
        val f = File(ShareKit.shareDir(ctx), "tarab-update.apk")
        progress.value = 0f
        return try {
            Net.download(info.apkUrl, f) { p -> progress.value = p }?.let { f }
        } finally {
            progress.value = null
        }
    }

    /** Android 8+ needs the user to allow this app to install updates once. */
    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun askInstallPermission(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun install(ctx: Context, apk: File) {
        val uri = ShareKit.uriFor(ctx, apk)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(i)
    }
}
