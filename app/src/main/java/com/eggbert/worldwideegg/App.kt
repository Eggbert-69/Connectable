package com.eggbert.worldwideegg

import android.app.Application
import android.content.Context
import java.io.File

/** Writes any crash to a file so the next launch can show it. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            record(this, e)
            prev?.uncaughtException(t, e)
        }
    }

    companion object {
        fun crashFile(c: Context) = File(c.filesDir, "last_crash.txt")
        fun record(c: Context, e: Throwable) {
            try {
                val info = "Build ${c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode} · Android ${android.os.Build.VERSION.RELEASE}\n"
                crashFile(c).writeText(info + android.util.Log.getStackTraceString(e).take(6000))
            } catch (_: Throwable) { }
        }
    }
}
