package app.slap.stickers

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Captures uncaught exceptions into `filesDir/last_crash.txt` before delegating
 * to Android's default handler, enabling on-device crash inspection without ADB.
 */
object CrashLogStore {
    const val CRASH_FILE_NAME = "last_crash.txt"

    fun crashFile(context: Context): File = File(context.filesDir, CRASH_FILE_NAME)

    fun install(application: Application) {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val report = formatCrashReport(thread.name, throwable)
                crashFile(application).writeText(report)
            } catch (_: Throwable) {
                // Never throw inside uncaught exception handler
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    fun formatCrashReport(threadName: String, throwable: Throwable): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return buildString {
            appendLine("SLAP Crash Report")
            appendLine("Time: $timestamp")
            appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            appendLine("Thread: $threadName")
            appendLine()
            append(sw.toString())
        }
    }

    fun readLastCrash(context: Context): String? {
        return try {
            val file = crashFile(context)
            if (file.exists() && file.length() > 0L) file.readText().takeIf { it.isNotBlank() } else null
        } catch (_: Throwable) {
            null
        }
    }

    fun clearLastCrash(context: Context) {
        try {
            crashFile(context).delete()
        } catch (_: Throwable) {
        }
    }
}
