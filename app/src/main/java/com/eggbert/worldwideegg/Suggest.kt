package com.eggbert.worldwideegg

import android.net.Uri
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/** Search suggestions as you type, from the chosen search engine. */
object Suggest {
    /** Two threads at most, instead of a new thread for every letter typed. */
    val pool: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newFixedThreadPool(2)

    fun fetch(engine: String, q: String): List<String> = try {
        val e = Uri.encode(q)
        val url = when (engine) {
            "bing" -> "https://api.bing.com/osjson.aspx?query=$e"
            "ddg" -> "https://duckduckgo.com/ac/?q=$e&type=list"
            else -> "https://suggestqueries.google.com/complete/search?client=firefox&q=$e"
        }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 3000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 Connectable")
        val body = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val arr = JSONArray(body).getJSONArray(1)
        List(arr.length()) { arr.getString(it) }.filter { !it.equals(q, true) }.take(5)
    } catch (_: Exception) { emptyList() }
}
