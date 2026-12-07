package com.eggbert.worldwideegg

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
    private const val API = "https://api.github.com/repos/Eggbert-69/Connectable/releases/latest"
    private const val LATEST_PAGE = "https://github.com/Eggbert-69/Connectable/releases/latest"
    private const val PREFS = "wwe_update"

    data class Release(val build: Long, val name: String, val apkUrl: String)

    fun installedBuild(c: Context): Long = c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode

    var lastError: String = ""
    var lastSeenBuild: Long = 0

    /**
     * Finds the newest release. Uses the github.com "latest" redirect first, which has no rate limit
     * (the GitHub API allows only 60 checks an hour per network, and phone carriers share addresses),
     * and falls back to the API.
     */
    fun check(c: Context, minGapMs: Long = 6 * 3_600_000L): Release? {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - p.getLong("checked_at", 0) < minGapMs) return available(c)
        lastError = ""
        var tag: String? = null
        var apk: String? = null
        try {
            val conn = URL(LATEST_PAGE).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 10000; conn.readTimeout = 10000
            conn.setRequestProperty("User-Agent", "Connectable")
            val loc = conn.getHeaderField("Location")
            conn.disconnect()
            tag = loc?.substringAfter("/releases/tag/", "")?.takeIf { it.isNotBlank() }?.let { Uri.decode(it) }
            if (tag != null) apk = "https://github.com/Eggbert-69/Connectable/releases/download/$tag/Connectable.apk"
        } catch (e: Throwable) { lastError = e.message ?: e.javaClass.simpleName }
        if (tag == null) try {
            val conn = URL(API).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000; conn.readTimeout = 10000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "Connectable")
            if (conn.responseCode == 200) {
                val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                tag = o.optString("tag_name")
                o.optJSONArray("assets")?.let { a ->
                    for (i in 0 until a.length()) {
                        val x = a.getJSONObject(i)
                        if (x.optString("name").endsWith(".apk")) { apk = x.optString("browser_download_url"); break }
                    }
                }
            } else lastError = if (conn.responseCode == 404) "the Connectable repo on GitHub is private, so the app can't see its releases" else "GitHub said ${conn.responseCode}"
        } catch (e: Throwable) { if (lastError.isBlank()) lastError = e.message ?: e.javaClass.simpleName }

        val build = tag?.let { Regex("""build(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() } ?: 0L
        if (build > 0 && !apk.isNullOrBlank()) {
            lastError = ""
            lastSeenBuild = build
            p.edit().putLong("checked_at", now).putLong("build", build).putString("name", tag).putString("apk", apk).apply()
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

    /** Where a finished, checked download waits to be installed. */
    private fun dir(c: Context) = File(c.cacheDir, "update").apply { mkdirs() }

    /** A downloaded update that's ready to install (and still newer than what's installed), or null. */
    fun ready(c: Context): File? = dir(c).listFiles()?.firstOrNull { f ->
        f.name.endsWith(".apk") && (apkBuild(c, f) ?: 0L) > installedBuild(c)
    }

    private fun apkBuild(c: Context, f: File): Long? = try {
        c.packageManager.getPackageArchiveInfo(f.path, 0)?.takeIf { it.packageName == c.packageName }?.longVersionCode
    } catch (_: Throwable) { null }

    /**
     * Downloads the APK ourselves (no DownloadManager: its "done" broadcast could be missed, which left the app
     * stuck on "Downloading update"). Follows GitHub's redirect, reports progress, and checks the file is a real,
     * newer Connectable build before keeping it. Runs on the calling (background) thread. Throws with a reason on failure.
     */
    fun download(c: Context, r: Release, progress: (Int) -> Unit): File {
        val d = dir(c)
        d.listFiles()?.forEach { it.delete() }
        val part = File(d, "Connectable-${r.build}.part")
        var url = r.apkUrl
        var conn: HttpURLConnection? = null
        try {
            // follow redirects by hand (github.com -> objects.githubusercontent.com), at most 5 hops
            for (hop in 0 until 6) {
                val k = URL(url).openConnection() as HttpURLConnection
                k.instanceFollowRedirects = false
                k.connectTimeout = 15000; k.readTimeout = 30000
                k.setRequestProperty("User-Agent", "Connectable")
                val code = k.responseCode
                if (code in 300..399) {
                    val loc = k.getHeaderField("Location") ?: throw java.io.IOException("GitHub sent a broken link")
                    k.disconnect(); url = URL(URL(url), loc).toString()
                    if (hop == 5) throw java.io.IOException("too many redirects")
                    continue
                }
                if (code != 200) { k.disconnect(); throw java.io.IOException(if (code == 404) "this build has no APK yet" else "GitHub said $code") }
                conn = k; break
            }
            val k = conn ?: throw java.io.IOException("couldn't reach GitHub")
            val total = k.contentLengthLong
            var got = 0L; var lastPct = -1
            k.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); got += n
                        if (total > 0) { val pct = (got * 100 / total).toInt(); if (pct != lastPct) { lastPct = pct; progress(pct) } }
                    }
                }
            }
            if (total > 0 && got != total) throw java.io.IOException("the download was cut off")
        } catch (e: Throwable) {
            part.delete(); throw e
        } finally { conn?.disconnect() }
        val apk = File(d, "Connectable-${r.build}.apk")
        if (!part.renameTo(apk)) { part.delete(); throw java.io.IOException("couldn't save the update") }
        val b = apkBuild(c, apk)
        if (b == null) { apk.delete(); throw java.io.IOException("the file isn't a Connectable APK") }
        if (b <= installedBuild(c)) { apk.delete(); throw java.io.IOException("that build is already installed") }
        return apk
    }

    const val ACTION_STATUS = "com.eggbert.worldwideegg.UPDATE_STATUS"

    /** Hands the APK to Android's package installer. Its answer arrives as an [ACTION_STATUS] broadcast. */
    fun install(c: Context, apk: File) {
        val pi = c.packageManager.packageInstaller
        val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName(c.packageName) }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("Connectable.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val status = android.app.PendingIntent.getBroadcast(c, id, Intent(ACTION_STATUS).setPackage(c.packageName),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE)
            s.commit(status.intentSender)
        }
    }
}
