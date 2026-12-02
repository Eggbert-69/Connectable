package com.eggbert.worldwideegg

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks GitHub releases for a newer build and installs it (same flow as Eggclock). */
object Updater {
    private const val API = "https://api.github.com/repos/Eggbert-69/worldwideegg/releases/latest"
    private const val PREFS = "wwe_update"

    data class Release(val build: Long, val name: String, val apkUrl: String)

    fun installedBuild(c: Context): Long = c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode

    fun check(c: Context, minGapMs: Long = 6 * 3_600_000L): Release? {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - p.getLong("checked_at", 0) >= minGapMs) {
            try {
                val conn = URL(API).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000; conn.readTimeout = 10000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "WorldwideEgg")
                if (conn.responseCode == 200) {
                    val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val tag = o.optString("tag_name")
                    val build = Regex("""build(\d+)""").find(tag)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    var apk = ""
                    o.optJSONArray("assets")?.let { a ->
                        for (i in 0 until a.length()) {
                            val x = a.getJSONObject(i)
                            if (x.optString("name").endsWith(".apk")) { apk = x.optString("browser_download_url"); break }
                        }
                    }
                    p.edit().putLong("checked_at", now).putLong("build", build)
                        .putString("name", o.optString("name", tag)).putString("apk", apk).apply()
                }
            } catch (_: Throwable) { }
        }
        return available(c)
    }

    fun available(c: Context): Release? {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val build = p.getLong("build", 0)
        val apk = p.getString("apk", "") ?: ""
        if (build <= installedBuild(c) || apk.isBlank()) return null
        return Release(build, p.getString("name", "") ?: "", apk)
    }

    fun canInstall(c: Context) = c.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(c: Context) =
        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.packageName))

    fun download(c: Context, r: Release): Long {
        File(c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "WorldwideEgg-update.apk").delete()
        val req = DownloadManager.Request(Uri.parse(r.apkUrl))
            .setTitle("Worldwide Egg update").setDescription(r.name)
            .setMimeType("application/vnd.android.package-archive")
            .setDestinationInExternalFilesDir(c, Environment.DIRECTORY_DOWNLOADS, "WorldwideEgg-update.apk")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
        return c.getSystemService(DownloadManager::class.java).enqueue(req)
    }

    fun install(c: Context, id: Long): Boolean {
        val uri = c.getSystemService(DownloadManager::class.java).getUriForDownloadedFile(id) ?: return false
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
