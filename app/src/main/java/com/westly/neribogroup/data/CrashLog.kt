package com.westly.neribogroup.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date

/**
 * Remembers why the app stopped. When the app crashes, the error is written to a small file; the next time the app
 * opens, it shows that error so it can be copied and sent for fixing. Nothing is sent anywhere by itself.
 */
object CrashLog {
    private const val FILE_NAME = "last_crash.txt"
    private const val MAX_CHARS = 8000
    private var installed = false

    @Synchronized
    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val trace = StringWriter()
                error.printStackTrace(PrintWriter(trace))
                val text = "Time: ${Date()}\nApp: ${app.packageName}\nThread: ${thread.name}\n\n$trace"
                File(app.filesDir, FILE_NAME).writeText(text.take(MAX_CHARS))
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The saved error, or null when the app did not crash last time. */
    fun read(context: Context): String? = runCatching {
        val file = File(context.filesDir, FILE_NAME)
        if (file.exists()) file.readText().takeIf { it.isNotBlank() } else null
    }.getOrNull()

    /**
     * When the app froze ("isn't responding"), Android keeps where the main thread was stuck. This returns that part for the
     * newest freeze that was not shown yet, or null. Needs Android 11 or newer. Call it from a background thread.
     */
    fun readFreeze(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val prefs = context.getSharedPreferences("crash_log", Context.MODE_PRIVATE)
            val shown = prefs.getLong("last_freeze_millis", 0L)
            val info = manager.getHistoricalProcessExitReasons(context.packageName, 0, 10)
                .filter { it.reason == ApplicationExitInfo.REASON_ANR && it.timestamp > shown }
                .maxByOrNull { it.timestamp }
            if (info == null) {
                null
            } else {
                prefs.edit().putLong("last_freeze_millis", info.timestamp).apply()
                val trace = info.traceInputStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val lines = trace.lines()
                val start = lines.indexOfFirst { it.startsWith("\"main\" prio=") }
                val mainPart = if (start >= 0) {
                    lines.drop(start).takeWhile { it.isNotBlank() }.take(70).joinToString("\n")
                } else {
                    trace.take(3000)
                }
                val report = ("The app stopped responding (freeze)\nTime: " + Date(info.timestamp) + "\nApp: " + context.packageName +
                    "\nWhy: " + (info.description ?: "") + "\n\nWhere the main thread was stuck:\n" + mainPart).take(MAX_CHARS)
                // Kept in the same file as a crash, so it stays until it is closed.
                runCatching { File(context.filesDir, FILE_NAME).writeText(report) }
                report
            }
        }.getOrNull()
    }

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE_NAME).delete() }
    }
}
