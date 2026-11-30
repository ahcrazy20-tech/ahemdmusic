package com.ahmedsoliman.asmusic.core

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "The app suddenly stops" is impossible to fix blind, so the app now keeps its own
 * black box: every uncaught exception is written to `files/crash.log` before the
 * process dies, and Settings → Diagnostics can show and copy it.
 *
 * It also records soft events (service starts, kills) so a silent Samsung
 * "deep sleep" kill can be told apart from a real crash.
 */
object CrashLog {

    private const val MAX_CHARS = 24_000

    /** Run (best effort) just before the process dies from a crash. */
    @Volatile var onCrash: (() -> Unit)? = null
    private lateinit var file: File

    fun install(ctx: Context) {
        file = File(ctx.filesDir, "crash.log")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                append("CRASH on thread \"${thread.name}\"\n$sw")
            }
            // the widget would otherwise keep showing "playing" for an app that is gone
            runCatching { onCrash?.invoke() }
            previous?.uncaughtException(thread, error)
        }
        val version = runCatching {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            val code = if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode
            else @Suppress("DEPRECATION") pi.versionCode.toLong()
            "v${pi.versionName} ($code)"
        }.getOrDefault("unknown build")
        note("app started · $version")
    }

    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "log-io").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /** Timestamped one-liner, for tracing what happened before a stop. */
    fun note(line: String) {
        if (!::file.isInitialized) return
        io.execute { runCatching { append("· $line") } }
    }

    private fun append(body: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val existing = if (file.exists()) file.readText() else ""
        val merged = (existing + "[$stamp] $body\n").takeLast(MAX_CHARS)
        file.writeText(merged)
    }

    /**
     * Main-thread watchdog. Every few seconds it posts a token to the UI thread and
     * measures how long it takes to run. If the thread was blocked longer than
     * ~1.2 s the stall is logged **with the main thread's stack trace**, so a future
     * freeze points straight at the code that caused it instead of being a mystery.
     */
    fun startWatchdog() {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val mainThread = android.os.Looper.getMainLooper().thread
            while (true) {
                val sent = System.currentTimeMillis()
                val ran = java.util.concurrent.atomic.AtomicBoolean(false)
                main.post { ran.set(true) }
                Thread.sleep(3000)
                if (!ran.get()) {
                    val waited = System.currentTimeMillis() - sent
                    if (waited > 1200) {
                        val stack = runCatching {
                            mainThread.stackTrace.take(8).joinToString("\n   ") { f ->
                                "${f.className}.${f.methodName}(${f.fileName}:${f.lineNumber})"
                            }
                        }.getOrDefault("stack unavailable")
                        note("UI STALL ${waited}ms at:\n   $stack")
                    }
                    // wait for it to recover before measuring again
                    while (!ran.get()) Thread.sleep(500)
                }
            }
        }.apply { isDaemon = true; priority = Thread.MIN_PRIORITY; name = "ui-watchdog" }.start()
    }

    /**
     * For app-lifetime coroutine scopes: an exception inside one background job is
     * written to the log instead of killing the whole app (an uncaught exception in a
     * coroutine is a process crash on Android, and the player and download scopes run
     * for as long as the app lives).
     */
    fun handler(where: String): kotlinx.coroutines.CoroutineExceptionHandler =
        kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
            if (e is kotlinx.coroutines.CancellationException) return@CoroutineExceptionHandler
            val top = e.stackTrace.take(6).joinToString("\n   ") { f -> "${f.className}.${f.methodName}(${f.fileName}:${f.lineNumber})" }
            note("CAUGHT in $where (app kept running): ${e.javaClass.name}: ${e.message}\n   $top")
        }

    fun read(): String =
        if (::file.isInitialized && file.exists()) file.readText().trim() else "No log yet."

    fun hasCrash(): Boolean = read().contains("CRASH on thread")

    fun clear() = runCatching { if (::file.isInitialized) file.writeText("") }
}
