package com.muselee.harkplayer.log

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * App-wide log: usage, playback, downloads, network errors and crashes go to files/logs/app.log
 * (rotated at 4 MB, one old file kept) and to logcat. Viewable and shareable from Settings.
 */
object AppLog {
    private const val MAX_BYTES = 4L shl 20
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "applog").apply { isDaemon = true } }
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    @Volatile private var dir: File? = null

    fun init(context: Context) {
        if (dir != null) return
        dir = File(context.filesDir, "logs").apply { mkdirs() }
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        i("App", "启动 v$version, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SUPPORTED_ABIS.joinToString()}")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            writeNow(line("E", "Crash", "线程 ${t.name} 崩溃", e))
            previous?.uncaughtException(t, e)
        }
    }

    fun i(tag: String, msg: String) { Log.i(tag, msg); enqueue(line("I", tag, msg, null)) }
    fun w(tag: String, msg: String, e: Throwable? = null) { Log.w(tag, msg, e); enqueue(line("W", tag, msg, e)) }
    fun e(tag: String, msg: String, e: Throwable? = null) { Log.e(tag, msg, e); enqueue(line("E", tag, msg, e)) }
    fun d(tag: String, msg: String) { Log.d(tag, msg); enqueue(line("D", tag, msg, null)) }

    private fun line(level: String, tag: String, msg: String, e: Throwable?): String {
        val sb = StringBuilder()
        synchronized(time) { sb.append(time.format(Date())) }
        sb.append(' ').append(level).append('/').append(tag).append(": ").append(msg).append('\n')
        if (e != null) sb.append(StringWriter().also { e.printStackTrace(PrintWriter(it)) }).append('\n')
        return sb.toString()
    }

    private fun enqueue(text: String) { if (dir != null) writer.execute { writeNow(text) } }

    @Synchronized
    private fun writeNow(text: String) {
        val d = dir ?: return
        runCatching {
            val f = File(d, "app.log")
            if (f.length() > MAX_BYTES) { File(d, "app.old.log").delete(); f.renameTo(File(d, "app.old.log")) }
            File(d, "app.log").appendText(text)
        }
    }

    /** Newest log text, the last [maxChars] characters of old + current files. */
    fun read(maxChars: Int = 400_000): String {
        val d = dir ?: return ""
        val text = listOf("app.old.log", "app.log").map { File(d, it) }.filter { it.exists() }.joinToString("") { it.readText() }
        return if (text.length > maxChars) text.takeLast(maxChars) else text
    }

    fun file(): File? = dir?.let { File(it, "app.log") }

    fun clear() { writer.execute { dir?.listFiles()?.forEach { it.delete() } } }
}
