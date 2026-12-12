package com.bista.app

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Installs a persistent uncaught-exception handler + reads native C++ stage breadcrumbs
 * so if ANY crash ever occurs on a real device without adb attached, the exact stack trace
 * or native Vulkan/EGL stage is preserved on disk and shown on next launch.
 */
object BistaCrashGuard {
    private const val CRASH_FILE = "bista_last_crash.txt"
    private const val NATIVE_STAGE_FILE = "bista_native_stage.txt"

    @Volatile private var installed = false

    fun nativeStagePath(context: Context): String {
        return File(context.applicationContext.filesDir, NATIVE_STAGE_FILE).absolutePath
    }

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                val pw = PrintWriter(sw)
                pw.println("BISTA Crash Report (${Date()})")
                pw.println("Device: ${Build.BRAND} ${Build.MODEL} (${Build.DEVICE}) / Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                pw.println("Thread: ${thread.name} (id=${thread.threadId()})")
                val stage = readNativeStage(appCtx)
                if (!stage.isNullOrBlank()) {
                    pw.println("Last Native Stage: $stage")
                }
                pw.println("--- Stack Trace ---")
                throwable.printStackTrace(pw)
                pw.flush()
                val report = sw.toString()

                File(appCtx.filesDir, CRASH_FILE).writeText(report)
                exportToDownloadsBestEffort(appCtx, report)
            } catch (_: Throwable) {
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    fun readLastCrash(context: Context): String? {
        return try {
            val f = File(context.applicationContext.filesDir, CRASH_FILE)
            if (f.exists()) f.readText().takeIf { it.isNotBlank() } else null
        } catch (_: Throwable) {
            null
        }
    }

    fun clearLastCrash(context: Context) {
        try {
            File(context.applicationContext.filesDir, CRASH_FILE).delete()
            File(context.applicationContext.filesDir, NATIVE_STAGE_FILE).delete()
        } catch (_: Throwable) {}
    }

    fun readNativeStage(context: Context): String? {
        return try {
            val f = File(context.applicationContext.filesDir, NATIVE_STAGE_FILE)
            if (f.exists()) f.readText().trim().takeIf { it.isNotBlank() } else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun exportToDownloadsBestEffort(context: Context, text: String) {
        try {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "BISTA_Crash_$ts.txt")
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/BISTA_Lab")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return
            context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
        } catch (_: Throwable) {}
    }
}
