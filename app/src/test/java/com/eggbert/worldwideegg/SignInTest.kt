package com.eggbert.worldwideegg

import org.junit.Assert.*
import org.junit.Test

class SignInTest {
    @Test fun `a site and its other addresses share sign-ins, strangers don't`() {
        assertTrue(Logins.matches("accounts.example.com", "example.com"))
        assertTrue(Logins.matches("example.com", "login.example.com"))
        assertTrue(Logins.matches("example.com", "www.example.com"))
        assertFalse(Logins.matches("notexample.com", "example.com"))
        assertFalse(Logins.matches("example.com.evil.net", "example.com"))
        assertFalse(Logins.matches("example.com", "example.org"))
    }

    @Test fun `only the site part of an address is kept`() {
        assertEquals("https://www.site.com", Logins.originOf("https://www.Site.com/login?next=/a"))
        assertEquals("http://10.0.0.5:8096", Logins.originOf("http://10.0.0.5:8096/web/"))
        assertEquals("https://site.com", Logins.originOf("site.com"))
        assertNull(Logins.originOf("androidapp://com.site"))
        assertNull(Logins.originOf("My bank"))
        assertNull(Logins.originOf(""))
    }

    @Test fun `signing in again updates the password instead of adding a second one`() {
        val one = Logins.put(emptyList(), "https://site.com", "egg", "old", 5)
        val two = Logins.put(one, "https://www.site.com", "egg", "new", 9)
        assertEquals(1, two.size); assertEquals("new", two[0].pass); assertEquals(one[0].id, two[0].id); assertEquals(9, two[0].used)
        assertEquals(2, Logins.put(two, "https://site.com", "other", "x", 9).size)
        assertEquals(two, Logins.parse(Logins.json(two)))
    }

    @Test fun `reads what Bitwarden and Edge export`() {
        val bw = "folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp\n" +
            ",,login,Shop,\"two\nlines, with commas\",,0,\"https://shop.com/login,https://m.shop.com\",egg@mail.com,\"p,a\"\"ss\",\n" +
            ",,note,Wifi,hello,,0,,,,\n" + ",,login,App,,,0,androidapp://com.app,egg,pw,\r\n"
        assertTrue(Logins.isExport(bw))
        val got = Logins.fromExport(bw)
        assertEquals(listOf("https://shop.com", "https://m.shop.com"), got.map { it.origin })
        assertEquals("p,a\"ss", got[0].pass); assertEquals("egg@mail.com", got[0].user)
        val edge = "\uFEFFname,url,username,password,note\r\nreddit.com,https://www.reddit.com/login,egg,hunter2,\r\n"
        assertTrue(Logins.isExport(edge))
        assertEquals(listOf("https://www.reddit.com" to "hunter2"), Logins.fromExport(edge).map { it.origin to it.pass })
        assertFalse("history isn't a password file", Logins.isExport("DateTime,NavigatedToUrl,PageTitle\n2026-01-01,https://a.com,A\n"))
    }

    @Test fun `fingerprint rules`() {
        Logins.lock()
        assertFalse(Logins.locked("never", 1000)); assertTrue(Logins.locked("always", 1000)); assertTrue(Logins.locked("15", 1000))
        Logins.unlocked(1000)
        assertFalse(Logins.locked("15", 1000 + 14 * 60_000L)); assertTrue(Logins.locked("15", 1000 + 15 * 60_000L)); assertTrue(Logins.locked("always", 1001))
        Logins.lock()
    }
}
