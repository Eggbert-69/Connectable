package com.eggbert.worldwideegg

import org.junit.Assert.*
import org.junit.Test
import org.mozilla.geckoview.WebRequestError as E

class ListsAndSearchTest {
    @Test fun `short words in front pick where to search`() {
        val keys = SearchKeys.builtIn
        assertEquals("https://www.youtube.com/results?search_query=cats%20%26%20dogs", SearchKeys.find("yt cats & dogs", keys)!!.let { (k, q) -> k.link(q) })
        assertEquals("YouTube", SearchKeys.find("YT cats", keys)!!.first.name)
        assertNull("just the word is a normal search", SearchKeys.find("yt", keys)); assertNull(SearchKeys.find("yt  ", keys))
        assertNull(SearchKeys.find("best yt channels", keys))
    }

    @Test fun `a pasted results page becomes a shortcut`() {
        assertEquals("https://www.ebay.com/sch/i.html?_nkw=%s&_sacat=0", SearchKeys.template("https://www.ebay.com/sch/i.html?_nkw=fold+case&_sacat=0"))
        assertEquals("https://site.com/find?q=%s", SearchKeys.template("site.com/find?q=test"))
        assertEquals("https://a.com/x/%s", SearchKeys.template("https://a.com/x/%s"))
        assertNull(SearchKeys.template("https://a.com/about")); assertNull(SearchKeys.template("nonsense"))
        val mine = listOf(SearchKey("eb", "Ebay", "https://e.com?q=%s")); assertEquals(mine, SearchKeys.parse(SearchKeys.json(mine)))
    }

    @Test fun `knows what a results page was searching for`() {
        assertEquals("egg fried rice", SearchKeys.queryOf("https://www.google.com/search?client=x&q=egg+fried+rice&sca=1"))
        assertEquals("50% off", SearchKeys.queryOf("https://www.bing.com/search?q=50%25+off"))
        assertEquals("a", SearchKeys.queryOf("https://duckduckgo.com/?q=a&t=h_"))
        assertNull(SearchKeys.queryOf("https://www.google.com/maps?q=pizza")); assertNull(SearchKeys.queryOf("https://notgoogle.com/search?q=x")); assertNull(SearchKeys.queryOf("https://duckduckgo.com/"))
    }

    @Test fun `bookmarks keep the folders they had in Edge`() {
        val html = """<!DOCTYPE NETSCAPE-Bookmark-file-1><META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8"><TITLE>Favorites</TITLE><H1>Favorites</H1>
<DL><p>
    <DT><H3 ADD_DATE="1" PERSONAL_TOOLBAR_FOLDER="true">Favorites bar</H3>
    <DL><p>
        <DT><A HREF="https://top.com/" ADD_DATE="1700000000">Top</A>
        <DT><H3 ADD_DATE="1">Recipes</H3>
        <DL><p>
            <DT><A HREF="https://food.com/a" ADD_DATE="1700000000">Bread</A>
            <DT><H3>Dessert</H3>
            <DL><p>
                <DT><A HREF="https://food.com/b">Cake</A>
            </DL><p>
            <DT><A HREF="https://food.com/c">Soup</A>
        </DL><p>
        <DT><A HREF="https://after.com/">After</A>
        <DT><A HREF="javascript:alert(1)">Nope</A>
    </DL><p>
</DL><p>"""
        assertEquals(listOf("Top" to "", "Bread" to "Recipes", "Cake" to "Dessert", "Soup" to "Recipes", "After" to ""), Importer.bookmarksFrom(html).map { it.title to it.folder })
        assertEquals(1700000000000L, Importer.bookmarksFrom(html)[0].time)
    }

    @Test fun `a backup comes back the same`() {
        val marks = listOf(Page("https://a.com", "A \"quoted\"", 5, "Recipes"), Page("https://b.com", "B", 6))
        val tabs = listOf(Backup.OpenTab("https://t.com", "T", "Work", true), Backup.OpenTab("javascript:alert(1)", "bad", null, false))
        val sets = mapOf("wwe" to mapOf<String, Any>("engine" to "bing", "text_size" to 115, "adblock" to false, "voice_rate" to 1.25f, "big" to 5_000_000_000L), "bar" to mapOf<String, Any>("x_fold" to 0.5f, "y_fold" to 1f))
        val text = Backup.write(marks, emptyList(), emptyList(), tabs, sets, 99)
        assertTrue(Backup.isBackup(text)); assertFalse(Backup.isBackup("{\"Browser History\":[]}"))
        val c = Backup.read(text)
        assertEquals(marks, c.bookmarks); assertEquals(sets, c.settings); assertEquals(99, c.time)
        assertEquals("only web pages come back as tabs", listOf("https://t.com"), c.tabs.map { it.url }); assertTrue(c.tabs[0].pinned); assertEquals("Work", c.tabs[0].group)
    }

    @Test fun `the page for a page that didn't load`() {
        assertEquals("You're offline", ErrorPage.words(E.ERROR_UNKNOWN_HOST, E.ERROR_CATEGORY_URI, "a.com", online = false).title)
        assertEquals("Can't find a.com", ErrorPage.words(E.ERROR_UNKNOWN_HOST, E.ERROR_CATEGORY_URI, "a.com", online = true).title)
        assertFalse("no way past a dangerous site", ErrorPage.words(E.ERROR_SAFEBROWSING_PHISHING_URI, E.ERROR_CATEGORY_SAFEBROWSING, "a.com", true).retry)
        val html = ErrorPage.html(ErrorPage.words(E.ERROR_NET_TIMEOUT, E.ERROR_CATEGORY_NETWORK, "a.com", true), "https://a.com/?x=<script>alert(1)</script>", Theme.fromRoles("t", "T", 0xFF101010.toInt(), 0xFF202020.toInt(), 0xFFF0C890.toInt(), 0xFFFFFFFF.toInt()))
        assertFalse("the address can't run anything", html.contains("<script")); assertTrue(html.contains(ErrorPage.RETRY))
    }

    @Test fun `file names`() {
        assertEquals("résumé final.pdf", Downloads.nameFor("attachment; filename=\"x.pdf\"; filename*=UTF-8''r%C3%A9sum%C3%A9%20final.pdf", "https://a.com/d", null))
        assertEquals("can't climb out of Downloads", "passwd", Downloads.nameFor("attachment; filename*=UTF-8''..%2F..%2Fetc%2Fpasswd", "https://a.com/d", null))
        assertEquals("12.4 MB", Downloads.sizeText(12_400_000)); assertEquals("", Downloads.sizeText(-1))
    }
}
