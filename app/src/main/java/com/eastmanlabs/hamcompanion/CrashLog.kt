package com.eastmanlabs.hamcompanion

import java.io.File

/** Keeps the last crash's stack trace on the phone so it can be shown and copied on the next launch. Never sent anywhere. */
class CrashLog(private val file: File) {
    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { record(t.name, e) }
            previous?.uncaughtException(t, e)
        }
    }

    fun record(thread: String, e: Throwable) = file.writeText("Thread: $thread\n${e.stackTraceToString()}".take(20_000))

    /** The saved crash, cleared once read. */
    fun take(): String? = file.takeIf { it.exists() }?.readText()?.also { file.delete() }
}
