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
    /** The file may grow to this before it is cut back to [MAX_CHARS]. */
    private const val TRIM_AT_BYTES = 64_000L

    /** Run (best effort) just before the process dies from a crash. */
    @Volatile var onCrash: (() -> Unit)? = null
    private lateinit var file: File
    /** The latest crash on its own, so the next launch can offer to share it. */
    private lateinit var pending: File
    private var header = ""

    fun install(ctx: Context) {
        file = File(ctx.filesDir, "crash.log")
        pending = File(ctx.filesDir, "last_crash.txt")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                append("CRASH on thread \"${thread.name}\"\n$sw")
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                pending.writeText("[$stamp] CRASH on thread \"${thread.name}\"\n${sw.toString().take(8000)}")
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
        header = "Tarab $version · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) · " +
            "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        note("app started · $version")
        appCtx = ctx.applicationContext
        io.execute { runCatching { recordExitReasons(ctx.applicationContext) } }
    }

    private var appCtx: Context? = null

    /**
     * The uncaught-exception handler can't see everything: a freeze (ANR), a native
     * crash, Samsung/Xiaomi battery savers and low-memory kills end the process with no
     * Java exception at all. Android 11+ keeps a record of why each run ended; every new
     * one is copied into the log on the next start (once, tracked in exit_seen.txt).
     */
    private fun recordExitReasons(ctx: Context) {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return
        val seenFile = File(ctx.filesDir, "exit_seen.txt")
        val seen = runCatching { seenFile.readText().trim().toLong() }.getOrDefault(0L)
        val exits = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 10)
            .filter { it.timestamp > seen }
            .sortedBy { it.timestamp }
        if (exits.isEmpty()) return
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        for (e in exits) {
            val label = ReportText.exitReasonLabel(e.reason)
            val mem = if (e.pss > 0) " · ${e.pss / 1024} MB in use" else ""
            val line = StringBuilder("exit: $label at ${fmt.format(Date(e.timestamp))}$mem")
            e.description?.takeIf { it.isNotBlank() }?.let { line.append(" · ").append(it.take(160)) }
            // a freeze comes with the main thread's stack: the line that hung
            if (e.reason == android.app.ApplicationExitInfo.REASON_ANR) runCatching {
                e.traceInputStream?.bufferedReader()?.use { r ->
                    val main = r.lineSequence().dropWhile { !it.startsWith("\"main\"") }.take(14).toList()
                    if (main.isNotEmpty()) line.append("\n   ").append(main.joinToString("\n   "))
                }
            }
            if (ReportText.exitIsProblem(e.reason)) append(line.toString())
        }
        seenFile.writeText(exits.last().timestamp.toString())
    }

    /** Phone settings that decide whether Tarab gets killed in the background. */
    private fun health(): String = buildString {
        val ctx = appCtx ?: return@buildString
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        runCatching { append("Battery optimisation: ").append(if (pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true) "off (Unrestricted) ✓" else "ON — may stop music/downloads").append('\n') }
        runCatching { if (pm?.isPowerSaveMode == true) append("Battery saver: ON\n") }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            runCatching { if (am?.isBackgroundRestricted == true) append("Background: RESTRICTED by the user\n") }
            runCatching {
                val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager
                val b = usm?.appStandbyBucket ?: 0
                val name = when {
                    b <= 10 -> "active"; b <= 20 -> "working set"; b <= 30 -> "frequent"; b <= 40 -> "rare"; else -> "restricted"
                }
                append("Standby bucket: $name ($b)\n")
            }
        }
        runCatching {
            val mi = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
            append("RAM free: ${mi.availMem / 1_048_576} MB of ${mi.totalMem / 1_048_576} MB${if (mi.lowMemory) " (LOW)" else ""}\n")
        }
        runCatching { append("Storage free: ${ctx.filesDir.usableSpace / 1_048_576} MB\n") }
        runCatching {
            val log = read()
            val t = ReportText.tally(log)
            append("In this log: ${t.crashes} crashes · ${t.freezes} freezes · ${t.kills} system kills · ${t.caught} caught errors\n")
        }
    }

    /** The crash from the previous run that has not been shown yet, or null. */
    fun pendingCrash(): String? =
        if (::pending.isInitialized && pending.exists()) runCatching { pending.readText().trim() }.getOrNull()?.ifBlank { null } else null

    fun dismissPending() { runCatching { if (::pending.isInitialized) pending.delete() } }

    /**
     * Everything a developer needs in one text: build, phone, background settings, the
     * last crash, the log. Stream links, keys and e-mails are blanked out first.
     */
    fun report(): String = ReportText.redact(buildString {
        append("Tarab crash report\n").append(header).append("\n\n")
        health().takeIf { it.isNotBlank() }?.let { append("PHONE\n").append(it).append('\n') }
        pendingCrash()?.let { append("LAST CRASH\n").append(it).append("\n\n") }
        append("LOG\n").append(read())
    })

    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "log-io").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /** Timestamped one-liner, for tracing what happened before a stop. */
    fun note(line: String) {
        if (!::file.isInitialized) return
        io.execute { runCatching { append("· $line") } }
    }

    /**
     * Adds one entry at the end of the file. It used to read and rewrite the whole
     * 24 KB file for every line (dozens of times a minute while streaming); now it
     * appends, and only cuts the file back once it passes [TRIM_AT_BYTES].
     */
    @Synchronized
    private fun append(body: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        file.appendText("[$stamp] $body\n")
        if (file.length() > TRIM_AT_BYTES) file.writeText(ReportText.trimTail(file.readText(), MAX_CHARS))
    }

    /**
     * Main-thread watchdog. Every few seconds it posts a token to the UI thread and
     * measures how long it takes to run. If the thread was blocked longer than
     * ~1.2 s the stall is logged **with the main thread's stack trace**, so a future
     * freeze points straight at the code that caused it instead of being a mystery.
     */
    private val fgLock = Object()
    @Volatile private var foreground = false

    /**
     * The watchdog only matters while a screen is visible. In the background (music
     * playing with the screen off) it used to wake the CPU and the UI thread every 3 s
     * for nothing; now it sleeps until an activity is shown again.
     */
    fun setForeground(visible: Boolean) {
        foreground = visible
        if (visible) synchronized(fgLock) { fgLock.notifyAll() }
        runCatching { onForegroundChanged?.invoke() }
    }

    /** True while any Tarab screen is visible. */
    val isForeground: Boolean get() = foreground

    /** Lets the player speed its progress ticker up the moment a screen appears. */
    @Volatile var onForegroundChanged: (() -> Unit)? = null

    fun startWatchdog() {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val mainThread = android.os.Looper.getMainLooper().thread
            while (true) {
                synchronized(fgLock) { while (!foreground) fgLock.wait() }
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
        if (::file.isInitialized && file.exists()) ReportText.trimTail(file.readText(), MAX_CHARS).trim() else "No log yet."

    fun hasCrash(): Boolean = read().contains("CRASH on thread")

    fun clear() = runCatching { if (::file.isInitialized) file.writeText(""); dismissPending() }

    /**
     * Shares [report] through any app (WhatsApp, Gmail, Drive…) as a .txt file, so a
     * long log is never cut off by a chat app; plain text if the file can't be made.
     * Returns false if no app can receive it.
     */
    fun share(ctx: Context): Boolean {
        val text = report()
        val asFile = runCatching {
            val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
            val f = File(ShareKit.shareDir(ctx), "tarab-report-$stamp.txt")
            ShareKit.shareDir(ctx).listFiles { x -> x.name.startsWith("tarab-report-") }?.forEach { it.delete() }
            f.writeText(text)
            ShareKit.shareFile(ctx, f, "text/plain", "Tarab crash report", "Share crash report").getOrThrow()
        }
        return asFile.isSuccess || ShareKit.shareText(ctx, text, "Share crash report").isSuccess
    }
}
