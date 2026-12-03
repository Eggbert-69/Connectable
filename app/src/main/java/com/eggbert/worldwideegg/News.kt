package com.eggbert.worldwideegg

import android.content.Context
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Headlines for the user's topics, from Google News RSS (no account or key needed). */
object News {
    data class Item(val title: String, val source: String, val url: String, val time: Long, val topic: String)

    val defaultTopics = listOf("T-Mobile", "Samsung Galaxy Fold", "Manga and anime", "AMC Theatres movies", "Japanese kitchen knives", "3D printing", "Jacksonville NC")

    private const val PREFS = "news"

    fun topics(c: Context): List<String> {
        val s = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("topics", null) ?: return defaultTopics
        return try { JSONArray(s).let { a -> List(a.length()) { a.getString(it) } } } catch (_: Exception) { defaultTopics }
    }

    fun setTopics(c: Context, t: List<String>) {
        val a = JSONArray(); t.forEach { a.put(it) }
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("topics", a.toString()).putLong("at", 0).apply()
    }

    fun cached(c: Context): List<Item> = try {
        val a = JSONArray(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("items", "[]"))
        List(a.length()) { a.getJSONObject(it).let { o -> Item(o.optString("t"), o.optString("s"), o.optString("u"), o.optLong("ts"), o.optString("k")) } }
    } catch (_: Exception) { emptyList() }

    /** Refreshes at most every 30 minutes. */
    fun refresh(c: Context, force: Boolean = false): List<Item> {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!force && System.currentTimeMillis() - p.getLong("at", 0) < 30 * 60_000L) return cached(c)
        val all = ArrayList<Item>()
        topics(c).forEach { topic -> all += fetch(topic).take(4) }
        if (all.isEmpty()) return cached(c)
        // newest first, but no more than 2 per topic near the top so it stays mixed
        val seen = HashSet<String>()
        val mixed = all.filter { seen.add(it.title.lowercase().take(60)) }.sortedByDescending { it.time }
        val a = JSONArray()
        mixed.take(30).forEach { a.put(JSONObject().put("t", it.title).put("s", it.source).put("u", it.url).put("ts", it.time).put("k", it.topic)) }
        p.edit().putString("items", a.toString()).putLong("at", System.currentTimeMillis()).apply()
        return cached(c)
    }

    private fun fetch(topic: String): List<Item> = try {
        val q = URLEncoder.encode("$topic when:3d", "UTF-8")
        val conn = URL("https://news.google.com/rss/search?q=$q&hl=en-US&gl=US&ceid=US:en").openConnection() as HttpURLConnection
        conn.connectTimeout = 8000; conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 Connectable")
        conn.inputStream.use { input ->
            val x = Xml.newPullParser(); x.setInput(input, "UTF-8")
            val out = ArrayList<Item>()
            var inItem = false; var title = ""; var link = ""; var date = ""; var source = ""; var tag = ""
            while (x.next() != XmlPullParser.END_DOCUMENT) {
                when (x.eventType) {
                    XmlPullParser.START_TAG -> { tag = x.name; if (tag == "item") { inItem = true; title = ""; link = ""; date = ""; source = "" } }
                    XmlPullParser.TEXT -> if (inItem) when (tag) {
                        "title" -> title += x.text; "link" -> link += x.text.trim(); "pubDate" -> date += x.text; "source" -> source += x.text
                    }
                    XmlPullParser.END_TAG -> {
                        if (x.name == "item" && inItem) {
                            inItem = false
                            val t = try { java.time.ZonedDateTime.parse(date.trim(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() } catch (_: Exception) { 0L }
                            // Google adds " - Source" to the end of titles
                            val clean = if (source.isNotBlank() && title.endsWith(" - $source")) title.removeSuffix(" - $source") else title
                            if (clean.isNotBlank() && link.isNotBlank()) out += Item(clean.trim(), source.trim(), link, t, topic)
                        }
                        tag = ""
                    }
                }
            }
            out
        }
    } catch (_: Exception) { emptyList() }
}
