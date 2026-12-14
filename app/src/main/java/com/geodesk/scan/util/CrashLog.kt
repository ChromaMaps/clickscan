package com.geodesk.scan.util

import android.content.Context
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes the last crash to a small text file so it can be shared from Settings.
 * Never sends anything anywhere by itself.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"

    fun file(context: Context): File = File(File(context.filesDir, "crash").apply { mkdirs() }, FILE)

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file(app).writeText(report(app, thread, error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun lastCrash(context: Context): File? = file(context).takeIf { it.exists() && it.length() > 0 }

    fun clear(context: Context) {
        file(context).delete()
    }

    private fun report(context: Context, thread: Thread, error: Throwable): String {
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        return buildString {
            appendLine("ClickScan crash report")
            appendLine("Time: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date()))
            appendLine("App: ${info?.versionName} (${info?.let { PackageInfoCompat.getLongVersionCode(it) }})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(trace.take(60_000))
        }
    }
}
