package com.eggbert.worldwideegg

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** "yt cats" searches YouTube for cats: a short word in front picks where to search. */
data class SearchKey(val key: String, val name: String, val url: String) {
    fun link(q: String) = url.replace("%s", URLEncoder.encode(q.trim(), "UTF-8").replace("+", "%20"))
}

object SearchKeys {
    val builtIn = listOf(
        SearchKey("yt", "YouTube", "https://www.youtube.com/results?search_query=%s"),
        SearchKey("rd", "Reddit", "https://www.reddit.com/search/?q=%s"),
        SearchKey("wiki", "Wikipedia", "https://en.wikipedia.org/wiki/Special:Search?search=%s"),
        SearchKey("amz", "Amazon", "https://www.amazon.com/s?k=%s"),
        SearchKey("gm", "Google Maps", "https://www.google.com/maps/search/%s"),
        SearchKey("img", "Google Images", "https://www.google.com/search?udm=2&q=%s"),
        SearchKey("gh", "GitHub", "https://github.com/search?q=%s"),
    )

    /** The shortcut at the front of what was typed, and the words after it. */
    fun find(typed: String, keys: List<SearchKey>): Pair<SearchKey, String>? {
        val t = typed.trimStart(); val cut = t.indexOf(' ')
        if (cut <= 0) return null
        val rest = t.substring(cut + 1).trim()
        if (rest.isEmpty()) return null
        return keys.firstOrNull { it.key.equals(t.substring(0, cut), true) }?.let { it to rest }
    }

    /**
     * Turns a pasted search address into one with a %s in it. "https://site.com/search?q=test" works when the word searched was "test".
     * Null if there's no telling where the words go.
     */
    fun template(address: String): String? {
        val a = address.trim().let { if (it.contains("://")) it else "https://$it" }
        if (!Regex("""^https?://[^\s/]+\.[^\s/]+\S*$""", RegexOption.IGNORE_CASE).matches(a)) return null
        if ("%s" in a) return a
        val m = Regex("""([?&](?:q|query|search|search_query|k|s|keyword|keywords|term|text|p|w|_nkw)=)[^&#]*""", RegexOption.IGNORE_CASE).find(a) ?: return null
        return a.replaceRange(m.range, m.groupValues[1] + "%s")
    }

    fun json(list: List<SearchKey>): String = JSONArray().also { a -> list.forEach { a.put(JSONObject().put("k", it.key).put("n", it.name).put("u", it.url)) } }.toString()
    fun parse(s: String?): List<SearchKey> = try {
        val a = JSONArray(s ?: "[]"); List(a.length()) { a.getJSONObject(it).let { o -> SearchKey(o.getString("k"), o.getString("n"), o.getString("u")) } }
    } catch (_: Exception) { emptyList() }

    /** What was searched for, if [url] is a results page of one of the search engines on the bar. */
    fun queryOf(url: String): String? {
        val m = Regex("""^https?://(?:www\.)?(google\.[a-z.]+/search|bing\.com/search|duckduckgo\.com/)\?(.*)$""", RegexOption.IGNORE_CASE).find(url) ?: return null
        val q = m.groupValues[2].substringBefore('#').split('&').firstOrNull { it.startsWith("q=") } ?: return null
        return try { java.net.URLDecoder.decode(q.substring(2), "UTF-8").trim().ifBlank { null } } catch (_: Exception) { null }
    }
}
