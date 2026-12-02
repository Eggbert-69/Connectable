package com.eggbert.worldwideegg

import android.content.Context
import android.net.Uri
import org.json.JSONObject

/** Imports bookmarks (Chrome/Edge/Firefox HTML export) and history (Google Takeout JSON or CSV). */
object Importer {

    data class Result(val bookmarks: Int, val history: Int)

    fun import(c: Context, uri: Uri, bookmarks: PageList, history: PageList): Result {
        val text = c.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return Result(0, 0)
        val trimmed = text.trimStart()
        return when {
            trimmed.startsWith("{") -> Result(0, takeout(trimmed, history))
            trimmed.contains("<DT><A", ignoreCase = true) || trimmed.contains("NETSCAPE-Bookmark", true) ->
                Result(html(text, bookmarks), 0)
            else -> Result(0, csv(text, history))
        }
    }

    private fun html(text: String, bookmarks: PageList): Int {
        val rx = Regex("""<A\s+[^>]*HREF="([^"]+)"[^>]*?(?:ADD_DATE="(\d+)")?[^>]*>(.*?)</A>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        var n = 0
        val existing = bookmarks.items.map { it.url }.toHashSet()
        for (m in rx.findAll(text)) {
            val url = m.groupValues[1]
            if (!url.startsWith("http") || url in existing) continue
            val secs = m.groupValues[2].toLongOrNull() ?: 0L
            val title = unescape(m.groupValues[3])
            bookmarks.items.add(Page(url, title, if (secs > 0) secs * 1000 else System.currentTimeMillis()))
            existing += url; n++
        }
        bookmarks.save()
        return n
    }

    private fun takeout(text: String, history: PageList): Int {
        val o = JSONObject(text)
        val arr = o.optJSONArray("Browser History") ?: return 0
        val pages = ArrayList<Page>()
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            val url = e.optString("url")
            if (!url.startsWith("http")) continue
            pages += Page(url, e.optString("title"), e.optLong("time_usec") / 1000)
        }
        return merge(pages, history)
    }

    private fun csv(text: String, history: PageList): Int {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return 0
        val head = split(lines[0]).map { it.lowercase() }
        val ui = head.indexOfFirst { it.contains("url") }.takeIf { it >= 0 } ?: return 0
        val ti = head.indexOfFirst { it.contains("title") }
        val di = head.indexOfFirst { it.contains("time") || it.contains("date") }
        val pages = lines.drop(1).mapNotNull { l ->
            val f = split(l)
            val url = f.getOrNull(ui) ?: return@mapNotNull null
            if (!url.startsWith("http")) return@mapNotNull null
            val t = f.getOrNull(di)?.let { parseTime(it) } ?: 0L
            Page(url, f.getOrNull(ti) ?: "", t)
        }
        return merge(pages, history)
    }

    private fun merge(pages: List<Page>, history: PageList): Int {
        val all = (history.items + pages).sortedByDescending { it.time }.distinctBy { it.url }
        history.items.clear(); history.items.addAll(all); history.save()
        return pages.size
    }

    private fun parseTime(s: String): Long {
        val n = s.trim().toLongOrNull()
        if (n != null) return when {
            n > 10_000_000_000_000L -> n / 1000  // microseconds
            n > 10_000_000_000L -> n             // ms
            else -> n * 1000                      // seconds
        }
        return try { java.time.Instant.parse(s.trim()).toEpochMilli() } catch (_: Exception) {
            try { java.time.LocalDateTime.parse(s.trim().replace(' ', 'T')).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (_: Exception) { 0L }
        }
    }

    private fun split(line: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && q && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == ',' && !q -> { out += sb.toString(); sb.clear() }
                else -> sb.append(ch)
            }
            i++
        }
        out += sb.toString()
        return out
    }

    private fun unescape(s: String) = s.replace(Regex("<[^>]+>"), "").replace("&amp;", "&").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").trim()
}
