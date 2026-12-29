package com.example.newsapp.data

import android.content.Context
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

object CrashReporter {
    private const val FILE_NAME = "crash_reports.json"
    private const val MAX_REPORTS = 20
    private val installed = AtomicBoolean(false)
    private val json = Json { ignoreUnknownKeys = true }

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { recordCrash(appContext, thread, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun loadReports(context: Context): List<CrashReport> {
        val file = reportFile(context)
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(CrashReport.serializer()), file.readText())
        }.getOrDefault(emptyList())
    }

    fun clearReports(context: Context) {
        val file = reportFile(context)
        if (file.exists()) {
            file.delete()
        }
    }

    private fun recordCrash(context: Context, thread: Thread, throwable: Throwable) {
        val reports = loadReports(context).toMutableList()
        reports.add(
            0,
            CrashReport(
                id = UUID.randomUUID().toString(),
                timestamp = System.currentTimeMillis(),
                threadName = thread.name,
                exceptionClass = throwable::class.java.name,
                message = throwable.message.orEmpty(),
                stacktrace = stackTraceToString(throwable)
            )
        )
        val trimmed = reports.take(MAX_REPORTS)
        reportFile(context).writeText(
            json.encodeToString(ListSerializer(CrashReport.serializer()), trimmed)
        )
    }

    private fun reportFile(context: Context): File {
        return File(context.filesDir, FILE_NAME)
    }

    private fun stackTraceToString(throwable: Throwable): String {
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        throwable.printStackTrace(pw)
        pw.flush()
        return sw.toString()
    }
}
