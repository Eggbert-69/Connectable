package com.eggbert.worldwideegg

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.File
import org.jsoup.nodes.Element

/** Pulls the article out of a page: title, site, and the text blocks in order. */
object Reader {
    sealed class Block {
        data class Heading(val text: String) : Block()
        data class Para(val text: String) : Block()
        data class Quote(val text: String) : Block()
        data class Bullet(val text: String) : Block()
        data class Image(val src: String) : Block()
    }

    data class Article(val title: String, val site: String, val blocks: List<Block>, val minutes: Int)

    fun load(url: String): Article? {
        val doc = Jsoup.connect(url)
            .userAgent("Mozilla/5.0 (Android 16; Mobile; rv:146.0) Gecko/146.0 Firefox/146.0")
            .followRedirects(true).timeout(15000).maxBodySize(6_000_000)
            .get()
        doc.select("script,style,noscript,nav,footer,header,aside,form,iframe,svg,button,[aria-hidden=true],.ad,.ads,.advert,.share,.social,.related,.newsletter,.comments,#comments").remove()

        // the part of the page with the most paragraph text wins
        val root: Element = doc.selectFirst("article")
            ?: doc.selectFirst("[itemprop=articleBody]")
            ?: doc.selectFirst("main")
            ?: doc.select("div,section").maxByOrNull { el -> el.select("> p").sumOf { it.text().length } }
            ?: doc.body() ?: return null

        val blocks = ArrayList<Block>()
        var words = 0
        for (el in root.select("h1,h2,h3,h4,p,li,blockquote,pre,img,figure img")) {
            if (el.parents().any { it.tagName() == "blockquote" } && el.tagName() != "blockquote") continue
            when (el.tagName()) {
                "h1", "h2", "h3", "h4" -> el.text().trim().takeIf { it.length in 2..200 }?.let { blocks += Block.Heading(it) }
                "p", "pre" -> el.text().trim().takeIf { it.length > 1 }?.let { blocks += Block.Para(it); words += it.split(' ').size }
                "li" -> if (el.parents().none { it.tagName() == "li" }) el.text().trim().takeIf { it.length > 1 }?.let { blocks += Block.Bullet(it); words += it.split(' ').size }
                "blockquote" -> el.text().trim().takeIf { it.isNotEmpty() }?.let { blocks += Block.Quote(it); words += it.split(' ').size }
                "img" -> {
                    val src = el.absUrl("src").ifBlank { el.absUrl("data-src") }
                    val w = el.attr("width").toIntOrNull() ?: 999
                    if (src.startsWith("http") && w >= 200 && blocks.none { it is Block.Image && it.src == src }) blocks += Block.Image(src)
                }
            }
        }
        if (words < 60) return null
        val title = doc.selectFirst("meta[property=og:title]")?.attr("content")?.takeIf { it.isNotBlank() } ?: doc.title()
        val site = doc.selectFirst("meta[property=og:site_name]")?.attr("content")?.takeIf { it.isNotBlank() } ?: host(url)
        // drop a leading heading that just repeats the title
        if ((blocks.firstOrNull() as? Block.Heading)?.text?.equals(title.trim(), true) == true) blocks.removeAt(0)
        return Article(title.trim(), site, blocks, maxOf(1, words / 230))
    }

    // ---------------------------------------------------------------- saved for offline

    data class Saved(val dir: File, val url: String, val title: String, val site: String, val minutes: Int, val time: Long)

    private fun root(c: Context) = File(c.filesDir, "offline").apply { mkdirs() }

    fun saved(c: Context): List<Saved> = (root(c).listFiles() ?: emptyArray()).mapNotNull { d ->
        try {
            val o = JSONObject(File(d, "article.json").readText())
            Saved(d, o.getString("url"), o.optString("title"), o.optString("site"), o.optInt("min", 1), o.optLong("ts"))
        } catch (_: Exception) { null }
    }.sortedByDescending { it.time }

    fun isSaved(c: Context, url: String) = File(root(c), key(url)).exists()

    private fun key(url: String) = "a" + (url.hashCode().toLong() and 0xffffffffL)

    /** Downloads the article and its pictures so it opens with no signal. */
    fun saveOffline(c: Context, url: String): Article? {
        val a = load(url) ?: return null
        val dir = File(root(c), key(url)).apply { deleteRecursively(); mkdirs() }
        var n = 0
        val blocks = JSONArray()
        a.blocks.forEach { b ->
            val o = JSONObject()
            when (b) {
                is Block.Heading -> o.put("k", "h").put("v", b.text)
                is Block.Para -> o.put("k", "p").put("v", b.text)
                is Block.Quote -> o.put("k", "q").put("v", b.text)
                is Block.Bullet -> o.put("k", "li").put("v", b.text)
                is Block.Image -> {
                    if (n >= 10) return@forEach
                    val f = File(dir, "img$n"); n++
                    try {
                        java.net.URL(b.src).openStream().use { ins -> f.outputStream().use { ins.copyTo(it) } }
                        o.put("k", "img").put("v", f.toURI().toString())
                    } catch (_: Exception) { return@forEach }
                }
            }
            blocks.put(o)
        }
        File(dir, "article.json").writeText(JSONObject().put("url", url).put("title", a.title).put("site", a.site)
            .put("min", a.minutes).put("ts", System.currentTimeMillis()).put("blocks", blocks).toString())
        return a
    }

    fun readSaved(dir: File): Article? = try {
        val o = JSONObject(File(dir, "article.json").readText())
        val a = o.getJSONArray("blocks")
        val blocks = (0 until a.length()).map { i ->
            val b = a.getJSONObject(i); val v = b.optString("v")
            when (b.optString("k")) { "h" -> Block.Heading(v); "q" -> Block.Quote(v); "li" -> Block.Bullet(v); "img" -> Block.Image(v); else -> Block.Para(v) }
        }
        Article(o.optString("title"), o.optString("site"), blocks, o.optInt("min", 1))
    } catch (_: Exception) { null }
}
