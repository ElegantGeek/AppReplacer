package com.elegantgeek.appreplacer

import android.app.Application
import android.content.Intent
import android.os.Build

/**
 * Process-wide bootstrap. Accessibility service and activities can start in
 * separate processes; opening the log core here means every process gets the
 * same EGLC-backed logger before any screen or service writes a record.
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Log.init(this)
        // Install the crash sink in every process, not only in the UI activity.
        CrashGuard.install()
        // Debug-only MCP endpoint, hosted in a foreground service so the
        // socket survives the UI going to the background. Release has no such
        // class and R8 removes this constant-false branch.
        if (BuildConfig.PREVIEW) runCatching {
            val cls = Class.forName("com.elegantgeek.appreplacer.McpService")
            val intent = Intent(this, cls)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        }
    }
}
