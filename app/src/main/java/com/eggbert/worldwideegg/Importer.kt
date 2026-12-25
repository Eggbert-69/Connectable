package com.eggbert.worldwideegg

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import org.jsoup.Jsoup

/** Imports bookmarks (Chrome/Edge/Firefox HTML export), history (Google Takeout JSON or CSV), and spots password exports and Connectable's own backups. */
object Importer {

    /** [sorted]: bookmarks you already had that got their folder. [logins] and [backup] are handed back, since both need a yes first. */
    class Result(val bookmarks: Int, val history: Int, val sorted: Int = 0, val logins: List<Logins.Login>? = null, val backup: Backup.Contents? = null)

    fun import(c: Context, uri: Uri, bookmarks: PageList, history: PageList): Result {
        val text = c.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return Result(0, 0)
        val trimmed = text.removePrefix("\uFEFF").trimStart()
        return when {
            Backup.isBackup(trimmed) -> Result(0, 0, backup = Backup.read(trimmed))
            trimmed.startsWith("{") -> Result(0, takeout(trimmed, history))
            trimmed.startsWith("<") -> html(text, bookmarks).let { (n, sorted) -> Result(n, 0, sorted) }
            Logins.isExport(trimmed) -> Result(0, 0, logins = Logins.fromExport(trimmed))
            else -> Result(0, csv(text, history))
        }
    }

    /** Bookmarks from another browser, in the folders they were in there. Ones you already have just get their folder, if they don't have one yet. */
    private fun html(text: String, bookmarks: PageList): Pair<Int, Int> {
        val found = bookmarksFrom(text)
        return onMain {
            val at = HashMap<String, Int>(); bookmarks.items.forEachIndexed { i, p -> at[p.url] = i }
            var sorted = 0; val add = ArrayList<Page>()
            found.forEach { p ->
                val i = at[p.url]
                if (i == null) { add += p; at[p.url] = -1 }
                else if (i >= 0 && p.folder.isNotBlank() && bookmarks.items[i].folder.isBlank()) { bookmarks.items[i] = bookmarks.items[i].copy(folder = p.folder); sorted++ }
            }
            bookmarks.items.addAll(add); bookmarks.save()
            add.size to sorted
        }
    }

    /** The names browsers give the folder everything sits in. Being in there isn't worth a folder of its own. */
    private val rootNames = setOf("bookmarks bar", "favorites bar", "bookmarks", "favorites", "other bookmarks", "other favorites", "mobile bookmarks", "mobile favorites", "bookmarks toolbar", "bookmarks menu", "unsorted bookmarks")

    internal fun bookmarksFrom(text: String): List<Page> {
        val out = ArrayList<Page>(); val seen = HashSet<String>()
        for (link in Jsoup.parse(text).select("a[href]")) {
            val url = link.attr("href").trim()
            if ((!url.startsWith("http://", true) && !url.startsWith("https://", true)) || !seen.add(url)) continue
            val secs = link.attr("add_date").toLongOrNull() ?: 0L
            out += Page(url, link.text(), if (secs in 1L..(Long.MAX_VALUE / 1000)) secs * 1000 else System.currentTimeMillis(), folderOf(link))
        }
        return out
    }

    /** A folder is a heading followed by a list, so it's the nearest heading before the list the link is in. */
    private fun folderOf(link: org.jsoup.nodes.Element): String {
        var list = link.parent()
        while (list != null && list.tagName() != "dl") list = list.parent()
        var before = list?.previousElementSibling()
        while (before != null && before.tagName() != "h3") before = if (before.tagName() == "p") before.previousElementSibling() else null
        val name = before?.text()?.trim().orEmpty()
        return if (name.lowercase() in rootNames || before?.attr("personal_toolbar_folder") == "true") "" else name.take(40)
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
        val now = onMain { history.items.toList() }
        val all = (now + pages).sortedByDescending { it.time }.distinctBy { it.url }
        onMain { history.items.clear(); history.items.addAll(all); history.save() }
        return pages.size
    }

    /** The lists belong to the main thread; this import runs on its own. */
    private fun <T> onMain(block: () -> T): T {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return block()
        val task = java.util.concurrent.FutureTask(block)
        android.os.Handler(android.os.Looper.getMainLooper()).post(task)
        return task.get()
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
}
