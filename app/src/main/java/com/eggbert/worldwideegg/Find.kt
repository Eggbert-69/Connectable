package com.eggbert.worldwideegg

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Finds pages for the address bar and the Bookmarks and History lists. Runs off the main thread, so typing never waits for it. */
object Find {
    val pool: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "connectable-find").apply { isDaemon = true } }

    fun words(q: String) = q.trim().lowercase().split(' ').filter { it.isNotEmpty() }

    /** How well [p] matches: 0 = not at all. Every word has to be somewhere in the title or address. */
    fun score(p: Page, words: List<String>): Int {
        if (words.isEmpty()) return 0
        val key = p.key; val site = p.site
        var total = 0
        for (w in words) {
            val at = key.indexOf(w)
            if (at < 0) return 0
            total += when {
                site.startsWith(w) -> 400
                key.startsWith(w) -> 260                                   // the title starts with it
                site.contains(w) -> 200
                wordStart(key, w, at) -> 150
                else -> 40
            }
        }
        return total / words.size
    }

    private fun wordStart(s: String, w: String, first: Int): Boolean {
        var i = first
        while (i >= 0) {
            if (i == 0 || !s[i - 1].isLetterOrDigit()) return true
            i = s.indexOf(w, i + 1)
        }
        return false
    }

    /** The best [max] matches. Newer pages (nearer the front) win ties, and a site's front page beats its deeper ones. */
    fun best(list: List<Page>, q: String, max: Int): List<Page> {
        val words = words(q)
        if (words.isEmpty()) return list.take(max)
        val hits = ArrayList<Pair<Page, Int>>()
        list.forEachIndexed { i, p ->
            val s = score(p, words)
            if (s > 0) hits += p to s + maxOf(0, 90 - i / 40) + if (isFront(p.url)) 60 else 0
        }
        return hits.sortedByDescending { it.second }.take(max).map { it.first }
    }

    private fun isFront(url: String): Boolean {
        val start = url.indexOf("://"); if (start < 0) return false
        val slash = url.indexOf('/', start + 3)
        return slash < 0 || slash == url.length - 1
    }

    /** Everything that matches, in its own order (for the lists). */
    fun all(list: List<Page>, q: String): List<Page> {
        val words = words(q)
        return if (words.isEmpty()) list else list.filter { score(it, words) > 0 }
    }
}
