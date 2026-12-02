package com.eggbert.worldwideegg

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.provider.CalendarContract
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class GEntry(
    val title: String, val start: Long, val end: Long, val allDay: Boolean = false,
    val place: String = "", val seats: String = "", val eventId: Long = -1,
)

object Movies {

    fun hasPermission(c: Context) =
        c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private val amc = Regex("""\bAMC\b""", RegexOption.IGNORE_CASE)
    private val seatRx = Regex("""Seats?\s*(?:#|:)?\s*([A-Z]{1,2}\s?-?\d{1,3}(?:\s*(?:,|&|and|-|–)\s*[A-Z]{0,2}\s?\d{1,3})*)""", RegexOption.IGNORE_CASE)

    /** Upcoming AMC reservations from the calendars on this phone. */
    fun load(c: Context, now: Long = System.currentTimeMillis()): List<GEntry> {
        if (!hasPermission(c)) return emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - 4 * 3_600_000L)
            ContentUris.appendId(it, now + 120L * 86_400_000L)
        }.build()
        val proj = arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.DESCRIPTION,
        )
        val out = ArrayList<GEntry>()
        try {
            c.contentResolver.query(uri, proj, null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { cur ->
                while (cur.moveToNext()) {
                    val title = cur.getString(1) ?: ""
                    val begin = cur.getLong(2); val end = cur.getLong(3)
                    val loc = cur.getString(4) ?: ""
                    val desc = cur.getString(5) ?: ""
                    if (!(amc.containsMatchIn(loc) || amc.containsMatchIn(title) || amc.containsMatchIn(desc))) continue
                    // Keep showing a movie until it ends (or 3h after start if no end)
                    val realEnd = if (end > begin) end else begin + 3 * 3_600_000L
                    if (realEnd < now) continue
                    out.add(GEntry(cleanTitle(title), begin, realEnd, false, theater(loc, title, desc), seats(desc + "\n" + title), cur.getLong(0)))
                }
            }
        } catch (e: Throwable) { /* calendar unavailable */ }
        return out.distinctBy { it.title + it.start }
    }

    private fun cleanTitle(t: String): String {
        var s = t.trim()
        s = s.replace(Regex("""^(Movie|Showtime|Tickets?)\s*[:\-–]\s*""", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("""\s+(at|@|[-–|])\s+AMC\b.*$""", RegexOption.IGNORE_CASE), "")
        return s.ifBlank { t }
    }

    private fun theater(loc: String, title: String, desc: String): String {
        val src = listOf(loc, title, desc).firstOrNull { amc.containsMatchIn(it) } ?: return ""
        val m = Regex("""AMC[^,\n|]*""", RegexOption.IGNORE_CASE).find(src) ?: return ""
        return m.value.trim().replace(Regex("""\s+"""), " ").take(28)
    }

    private fun seats(text: String): String {
        val m = seatRx.find(text) ?: return ""
        return m.groupValues[1].replace(Regex("""\s+"""), " ").trim().uppercase().replace(" AND ", ", ")
    }

    fun openIntent(id: Long, begin: Long, end: Long) =
        android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
}


/** Today's weather and tomorrow's high/low from Open-Meteo (no key needed). */
object GlanceWeather {
    data class W(val now: String, val today: String, val tomorrow: String)

    fun fetch(c: Context): W? = try {
        var lat = 34.7541; var lon = -77.4302 // Jacksonville, NC until the phone gives a location
        if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            val lm = c.getSystemService(LocationManager::class.java)
            listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.FUSED_PROVIDER)
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
                ?.let { lat = it.latitude; lon = it.longitude }
        }
        val u = URL(String.format(java.util.Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&current=temperature_2m,weather_code,is_day&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&temperature_unit=fahrenheit&timezone=auto&forecast_days=2", lat, lon))
        val conn = u.openConnection() as HttpURLConnection
        conn.connectTimeout = 8000; conn.readTimeout = 8000
        val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val cur = o.getJSONObject("current"); val d = o.getJSONObject("daily")
        fun day(i: Int) = "${word(d.getJSONArray("weather_code").getInt(i))} · ${Math.round(d.getJSONArray("temperature_2m_max").getDouble(i))}° / ${Math.round(d.getJSONArray("temperature_2m_min").getDouble(i))}°" +
            (d.optJSONArray("precipitation_probability_max")?.optInt(i, 0)?.takeIf { it >= 20 }?.let { " · $it% rain" } ?: "")
        W("${Math.round(cur.getDouble("temperature_2m"))}°F ${word(cur.getInt("weather_code"))}", day(0), day(1))
    } catch (_: Exception) { null }

    private fun word(code: Int) = when (code) {
        0 -> "Clear"; 1, 2 -> "Partly cloudy"; 3 -> "Cloudy"; 45, 48 -> "Fog"
        in 51..57 -> "Drizzle"; in 61..67 -> "Rain"; in 71..77, 85, 86 -> "Snow"; in 80..82 -> "Showers"; in 95..99 -> "Storms"
        else -> "—"
    }
}

/** Keeps a copy of Claude Duet's notifications only (briefs and alerts), so the glance page can show them. */
class DuetListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            if (!isDuet(this, sbn.packageName)) return
            val ex = sbn.notification.extras
            val title = ex.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = (ex.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString() ?: ""
            if (title.isBlank() && text.isBlank()) return
            if ((sbn.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return
            save(this, sbn.packageName, title, text, sbn.postTime)
        } catch (_: Throwable) { }
    }

    companion object {
        private const val PREFS = "duet"

        fun isDuet(c: Context, pkg: String): Boolean {
            if (pkg.contains("duet", true)) return true
            return try {
                val label = c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
                label.contains("Duet", true)
            } catch (_: Exception) { false }
        }

        fun save(c: Context, pkg: String, title: String, text: String, time: Long) {
            val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val a = try { JSONArray(p.getString("items", "[]")) } catch (_: Exception) { JSONArray() }
            val list = ArrayList<JSONObject>()
            for (i in 0 until a.length()) list += a.getJSONObject(i)
            list.removeAll { it.optString("title") == title && it.optString("text") == text }
            list.add(0, JSONObject().put("title", title).put("text", text).put("time", time))
            val out = JSONArray(); list.take(12).forEach { out.put(it) }
            p.edit().putString("items", out.toString()).putString("pkg", pkg).apply()
        }

        data class Item(val title: String, val text: String, val time: Long)

        fun items(c: Context): List<Item> = try {
            val a = JSONArray(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("items", "[]"))
            List(a.length()) { a.getJSONObject(it).let { o -> Item(o.optString("title"), o.optString("text"), o.optLong("time")) } }
        } catch (_: Exception) { emptyList() }

        fun pkg(c: Context): String? = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("pkg", null)

        fun clear(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("items").apply()

        fun enabled(c: Context): Boolean {
            val flat = android.provider.Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
            return flat.contains(c.packageName)
        }

        /** Finds the installed Duet app (for "open Duet"). */
        fun findApp(c: Context): String? {
            pkg(c)?.let { return it }
            val pm = c.packageManager
            val launch = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            return pm.queryIntentActivities(launch, 0).firstOrNull {
                it.activityInfo.packageName.contains("duet", true) || it.loadLabel(pm).toString().contains("Duet", true)
            }?.activityInfo?.packageName
        }
    }
}
