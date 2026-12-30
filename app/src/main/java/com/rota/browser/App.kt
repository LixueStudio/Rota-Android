package com.rota.browser

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import java.io.File
import java.util.concurrent.Executors

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        it = this
        isPrivateProcess = Build.VERSION.SDK_INT >= 28 && getProcessName().endsWith(":gizli")
        if (isPrivateProcess) {
            // Nothing from an earlier private session may be left when a new one starts.
            wipePrivateFiles()
            WebView.setDataDirectorySuffix(PRIVATE_SUFFIX)
        } else cleanAfterPrivate()
        Prefs.init(this)
        Tr.init(this)
        Route.init(this)
        Shields.init(this)
    }

    companion object {
        const val PRIVATE_SUFFIX = "gizli"
        lateinit var it: App
        var isPrivateProcess = false
        val canPrivate get() = Build.VERSION.SDK_INT >= 28

        /** Cookies, storage and cache of the private window ("app_webview_gizli", "webview_gizli"). */
        fun wipePrivateFiles() {
            for (dir in listOf(it.dataDir, it.cacheDir, it.codeCacheDir, it.noBackupFilesDir))
                dir.listFiles { f -> f.name.endsWith("_$PRIVATE_SUFFIX", true) }?.forEach { f -> f.deleteRecursively() }
            File(it.dataDir, "shared_prefs/rota_gizli.xml").delete()
        }

        fun privateRunning() = (it.getSystemService(ACTIVITY_SERVICE) as ActivityManager).runningAppProcesses?.any { p -> p.processName.endsWith(":gizli") } == true

        /** For a private window that the system killed before it could clean up. */
        fun cleanAfterPrivate() = io {
            if (!privateRunning()) wipePrivateFiles()
        }
    }
}

private val pool = Executors.newFixedThreadPool(4)
val mainHandler = Handler(Looper.getMainLooper())

fun io(block: () -> Unit) {
    pool.execute {
        try {
            block()
        } catch (e: Exception) {
            android.util.Log.w("Rota", "background task failed", e)
        }
    }
}

fun ui(delay: Long = 0, block: () -> Unit) {
    if (delay == 0L) mainHandler.post(block) else mainHandler.postDelayed(block, delay)
}

val Context.version: String get() = BuildConfig.VERSION_NAME
