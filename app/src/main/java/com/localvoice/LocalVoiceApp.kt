package com.localvoice

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.os.Build
import com.localvoice.status.AppLog

class LocalVoiceApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.i(this, "App", "Started v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            AppLog.e(this, "Crash", "Uncaught on thread ${t.name}", e)
            prev?.uncaughtException(t, e)
        }
        logPreviousExits()
    }

    /** Native crashes (e.g. in whisper.cpp) bypass Java handlers; Android records them, so log them on next start. */
    private fun logPreviousExits() {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            val prefs = getSharedPreferences("applog", MODE_PRIVATE)
            val seen = prefs.getLong("lastExit", 0L)
            val exits = getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 5)
            exits.filter { it.timestamp > seen }.sortedBy { it.timestamp }.forEach {
                val bad = it.reason in setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
                    ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_LOW_MEMORY)
                if (bad) AppLog.e(this, "PrevExit", "Previous run ended: reason=${it.reason} ${it.description ?: ""} at ${java.util.Date(it.timestamp)}")
            }
            exits.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("lastExit", it).apply() }
        }
    }
}
