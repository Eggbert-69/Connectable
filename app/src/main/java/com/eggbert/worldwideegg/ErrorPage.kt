package com.eggbert.worldwideegg

import org.mozilla.geckoview.WebRequestError as E

/** What you see when a page can't load: what happened, in plain words, and a button to try again. */
object ErrorPage {
    /** The Try again button "goes" here; the app catches it and loads the page again. */
    const val RETRY = "connectable:retry"
    const val BACK = "connectable:back"

    class Words(val title: String, val body: String, val retry: Boolean = true)

    /** Is it the connection, rather than the site? Then the page is tried again on its own when the signal is back. */
    fun isNetwork(code: Int) = code in setOf(E.ERROR_OFFLINE, E.ERROR_NET_INTERRUPT, E.ERROR_NET_TIMEOUT, E.ERROR_NET_RESET, E.ERROR_UNKNOWN_HOST, E.ERROR_CONNECTION_REFUSED)

    fun words(code: Int, category: Int, site: String, online: Boolean): Words = when {
        code == E.ERROR_OFFLINE || (!online && isNetwork(code)) -> Words("You're offline", "This page will load by itself as soon as you're back online.")
        code == E.ERROR_UNKNOWN_HOST -> Words("Can't find $site", "Check the address for a typo. If it's right, the site may be down.")
        code == E.ERROR_NET_TIMEOUT -> Words("$site is taking too long", "It might be busy, or your signal might be weak.")
        code == E.ERROR_CONNECTION_REFUSED -> Words("$site isn't answering", "The site is probably down right now.")
        code == E.ERROR_NET_RESET || code == E.ERROR_NET_INTERRUPT -> Words("The connection dropped", "Something cut $site off before the page finished loading.")
        code == E.ERROR_REDIRECT_LOOP -> Words("$site keeps sending you in circles", "Clearing cookies for the site usually fixes this.")
        code == E.ERROR_MALFORMED_URI || code == E.ERROR_UNKNOWN_PROTOCOL -> Words("That address doesn't work", "Check it for a typo.", retry = false)
        code == E.ERROR_FILE_NOT_FOUND || code == E.ERROR_FILE_ACCESS_DENIED -> Words("Can't open that file", "It may have been moved or deleted.", retry = false)
        category == E.ERROR_CATEGORY_SAFEBROWSING -> Words("This site looks dangerous", "It's on a list of sites that trick people or spread harmful downloads, so it was blocked.", retry = false)
        category == E.ERROR_CATEGORY_SECURITY -> Words("Can't connect safely to $site", "Its security certificate has a problem, so someone could be listening in or pretending to be this site. Wrong date and time on your phone can cause this too.")
        category == E.ERROR_CATEGORY_PROXY -> Words("Your proxy or VPN isn't answering", "Turn it off, or check its settings, and try again.")
        else -> Words("This page didn't load", "Something went wrong on the way to $site.")
    }

    fun html(w: Words, address: String, t: Theme): String {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        fun hex(c: Int) = String.format("#%06X", c and 0xFFFFFF)
        val main = "<a class=\"go\" href=\"${if (w.retry) RETRY else BACK}\">${if (w.retry) "Try again" else "Go back"}</a>"
        val dark = String.format("#%06X", if (lum(t.accent) > 0.45) 0x1C1712 else 0xFFFFFF)
        return """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="theme-color" content="${hex(t.bg)}"><title>${esc(w.title)}</title><style>
html,body{height:100%;margin:0}body{background:${hex(t.bg)};color:#F6EFE6;font-family:system-ui,sans-serif;display:flex;align-items:center;justify-content:center}
main{max-width:420px;padding:32px 28px 120px;text-align:center}svg{width:84px;height:84px;color:${hex(t.accent)}}h1{font-size:24px;line-height:1.25;margin:22px 0 10px;overflow-wrap:anywhere}
p{font-size:16px;line-height:1.5;margin:0 0 8px;opacity:.82}.at{font-size:13px;opacity:.55;overflow-wrap:anywhere;margin-top:14px}
.go{display:inline-block;margin-top:24px;padding:15px 34px;border-radius:26px;background:${hex(t.accent)};color:$dark;font-weight:700;font-size:16px;text-decoration:none}.go:active{transform:scale(.96)}
</style></head><body><main><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M3 21c0-3 2-4 4.2-4.8"/><rect x="6" y="9.4" width="7" height="6.4" rx="1.8" transform="rotate(-45 9.5 12.6)" fill="currentColor" fill-opacity=".16"/><path d="M12.4 6.6 14 5M15 9.2l1.6-1.6"/><path d="M21 3c0 1.6-.8 2.6-2 3.2" stroke-dasharray=".1 3"/></svg>
<h1>${esc(w.title)}</h1><p>${esc(w.body)}</p>$main<p class="at">${esc(address.take(140))}</p></main></body></html>"""
    }

    private fun lum(c: Int): Double {
        fun f(s: Int) = ((c shr s) and 0xFF) / 255.0
        return 0.299 * f(16) + 0.587 * f(8) + 0.114 * f(0)
    }

    fun uri(html: String) = "data:text/html;charset=utf-8;base64," + java.util.Base64.getEncoder().encodeToString(html.toByteArray(Charsets.UTF_8))
}
