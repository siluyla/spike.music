package dev.lsm.spike.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * Runtime state plus the debug console feed.
 *
 * The log is kept in memory for the console and mirrored to `files/session.log`
 * so a crash that happened while the app was in the background is still visible
 * the next time the app starts.
 */
data class ServerConnection(val base: String, val password: String, val timeoutMs: Int)

object Session {
    @Volatile private var activeConnection = ServerConnection("", "", 10_000)
    val connection get() = activeConnection
    val base get() = activeConnection.base
    val password get() = activeConnection.password
    val timeoutMs get() = activeConnection.timeoutMs
    @Volatile var autoplayEnabled = true
    var seekStartedAt = 0L

    fun configureServer(base: String, password: String, timeoutMs: Int) {
        activeConnection = ServerConnection(base, password, timeoutMs)
    }

    /** Set by the debug console while it is on screen. Always called on the main thread. */
    @Volatile var onLog: (() -> Unit)? = null

    private const val MAX_LINES = 1_500
    private const val MAX_FILE_BYTES = 256L * 1024
    private val lines = ArrayDeque<String>()
    private val main = Handler(Looper.getMainLooper())
    private val fileWriter = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lsm-log").apply { isDaemon = true }
    }
    private val clock = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

    @Volatile private var logFile: File? = null
    @Volatile private var initialized = false
    private val logStateLock = Any()
    @Volatile private var logGeneration = 0L

    /** Safe to call from both the activity and the service; only the first call wins. */
    fun init(context: Context) {
        synchronized(this) {
            if (initialized) return
            initialized = true
        }
        val file = File(context.filesDir, "session.log")
        logFile = file
        runCatching {
            if (file.exists()) {
                file.readText().takeLast(MAX_FILE_BYTES.toInt() / 2)
                    .lineSequence().filter { it.isNotBlank() }.forEach { line ->
                        synchronized(lines) { lines.addLast(line) }
                    }
            }
        }
        installCrashHandler()
    }

    fun add(message: String) {
        Log.i("LsmSpike", message)
        val line = "${clock.format(LocalDateTime.now())}  $message"
        synchronized(logStateLock) {
            val generation = logGeneration
            main.post {
                synchronized(logStateLock) {
                    if (generation != logGeneration) return@post
                    synchronized(lines) {
                        lines.addLast(line)
                        while (lines.size > MAX_LINES) lines.removeFirst()
                    }
                }
                onLog?.invoke()
            }
            logFile?.let { file ->
                fileWriter.execute {
                    synchronized(logStateLock) {
                        if (generation == logGeneration) append(file, line)
                    }
                }
            }
        }
    }

    fun snapshot(): List<String> = synchronized(lines) { lines.toList() }

    fun clear() {
        synchronized(logStateLock) {
            logGeneration++
            synchronized(lines) { lines.clear() }
            logFile?.let { file ->
                fileWriter.execute { synchronized(logStateLock) { runCatching { file.delete() } } }
            }
            val generation = logGeneration
            main.post {
                synchronized(logStateLock) {
                    if (generation != logGeneration) return@post
                }
                onLog?.invoke()
            }
        }
    }

    /** Playback timing helper used by the service for READY/seek diagnostics. */
    fun elapsed(): String = "${SystemClock.elapsedRealtime() / 1000}s"

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // This runs after the process is already doomed, so write synchronously.
            runCatching {
                val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                val entry = "${clock.format(LocalDateTime.now())}  CRASH on ${thread.name}: " +
                    trace.replace('\n', ' ')
                synchronized(lines) {
                    lines.addLast(entry)
                    while (lines.size > MAX_LINES) lines.removeFirst()
                }
                logFile?.let { append(it, entry) }
            }
            previous?.uncaughtException(thread, error)
        }
    }

    @Synchronized
    private fun append(file: File, line: String) {
        runCatching {
            if (file.length() > MAX_FILE_BYTES) {
                val keep = file.readText().takeLast(MAX_FILE_BYTES.toInt() / 2)
                file.writeText(keep)
            }
            file.appendText(line + "\n")
        }
    }

    object PlaybackSettings {
        private const val PREFS = "playback_settings"
        private const val AUTOPLAY = "autoplay"

        fun autoplayEnabled(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(AUTOPLAY, true)

        fun setAutoplayEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(AUTOPLAY, enabled).apply()
            Session.autoplayEnabled = enabled
            Session.add("Autoplay ${if (enabled) "enabled" else "disabled"}")
        }
    }
}
