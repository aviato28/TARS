package com.vesper28.gargantua

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File

/** Keeps the last crash on this device, to be copied from Settings. Nothing is sent anywhere. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val head = "Gargantua ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}, ${java.util.Date()}\n"
                log(this).writeText((head + error.stackTraceToString()).take(20_000))
            }
            next?.uncaughtException(thread, error)
        }
    }

    companion object {
        fun log(c: Context) = File(c.filesDir, "crash.txt")
        fun last(c: Context): String = runCatching { log(c).readText() }.getOrDefault("")
    }
}
