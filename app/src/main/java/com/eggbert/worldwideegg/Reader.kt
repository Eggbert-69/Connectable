package com.eggbert.worldwideegg

import org.jsoup.Jsoup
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
}
