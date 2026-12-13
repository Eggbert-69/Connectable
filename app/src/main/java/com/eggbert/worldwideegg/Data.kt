package com.eggbert.worldwideegg

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** One background thread for file writes, so saving never stalls scrolling or typing. Writes run in order. */
object Io {
    private val ex = Executors.newSingleThreadExecutor { r -> Thread(r, "connectable-io").apply { isDaemon = true } }
    fun run(block: () -> Unit) = ex.execute { try { block() } catch (_: Throwable) { } }
    /** Writes [text] to a temp file, then swaps it in, so a crash mid-write can't wipe the old copy. */
    fun write(f: File, text: String) = run { writeNow(f, text) }
    /** Waits (briefly) for queued writes to finish, before reading a file they may be writing. */
    fun flush() { try { ex.submit(Runnable { }).get(2, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { } }
    fun writeNow(f: File, text: String) {
        val tmp = File(f.path + ".tmp"); tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }
}

data class Page(val url: String, val title: String, val time: Long = System.currentTimeMillis()) {
    fun json(): JSONObject = JSONObject().put("u", url).put("t", title).put("ts", time)
    val label: String get() = title.ifBlank { host(url) }

    companion object {
        fun of(o: JSONObject) = Page(o.optString("u"), o.optString("t"), o.optLong("ts"))
    }
}

fun host(url: String): String = try {
    (Uri.parse(url).host ?: url).removePrefix("www.").removePrefix("m.")
} catch (_: Exception) { url }

/** Simple JSON-file backed lists. Everything stays on the phone. */
class PageList(context: Context, name: String, private val max: Int) {
    private val file = File(context.filesDir, "$name.json")
    val items: MutableList<Page> = load()

    private fun load(): MutableList<Page> = try {
        val a = JSONArray(file.readText())
        MutableList(a.length()) { Page.of(a.getJSONObject(it)) }
    } catch (_: Exception) { mutableListOf() }

    fun save() {
        while (items.size > max) items.removeAt(items.size - 1)
        val copy = items.toList()   // pages don't change, so a shallow copy is a safe snapshot
        val f = file
        Io.run { val a = JSONArray(); copy.forEach { a.put(it.json()) }; Io.writeNow(f, a.toString()) }
    }

    /** Puts the page first, replacing any older copy of the same URL. */
    fun addFront(p: Page) {
        items.removeAll { it.url == p.url }
        items.add(0, p)
        save()
    }

    fun remove(url: String) { items.removeAll { it.url == url }; save() }
    fun contains(url: String) = items.any { it.url == url }
}

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("wwe", Context.MODE_PRIVATE)

    var engine: String
        get() = (p.getString("engine", "google") ?: "google").let { if (it in engineNames) it else "google" }
        set(v) = p.edit().putString("engine", v).apply()

    /** Firefox's "Strict" tracking protection: blocks more, occasionally breaks a site. */
    var strictTracking: Boolean
        get() = p.getBoolean("strict_tracking", false)
        set(v) = p.edit().putBoolean("strict_tracking", v).apply()

    /** Global Privacy Control: tells sites not to sell or share your data. */
    var gpc: Boolean
        get() = p.getBoolean("gpc", true)
        set(v) = p.edit().putBoolean("gpc", v).apply()

    var adBlock: Boolean
        get() = p.getBoolean("adblock", true)
        set(v) = p.edit().putBoolean("adblock", v).apply()

    var autoParkDays: Int
        get() = p.getInt("autopark_days", 7)
        set(v) = p.edit().putInt("autopark_days", v).apply()

    var desktopSites: Boolean
        get() = p.getBoolean("desktop", false)
        set(v) = p.edit().putBoolean("desktop", v).apply()

    var ublockInstalled: Boolean
        get() = p.getBoolean("ublock", false)
        set(v) = p.edit().putBoolean("ublock", v).apply()

    /** "dark" = ask sites for dark mode, "force" = darken every site (Dark Reader), "off" = light pages */
    var darkMode: String
        get() = p.getString("dark_mode", "dark") ?: "dark"
        set(v) = p.edit().putString("dark_mode", v).apply()

    var style: Style
        get() = Style.of(p.getString("style", null))
        set(v) = p.edit().putString("style", v.json().toString()).apply()

    var customThemes: List<Theme>
        get() = try {
            val a = org.json.JSONArray(p.getString("custom_themes", "[]"))
            List(a.length()) { Theme.of(a.getJSONObject(it)) }
        } catch (_: Exception) { emptyList() }
        set(v) { val a = org.json.JSONArray(); v.forEach { a.put(it.json()) }; p.edit().putString("custom_themes", a.toString()).apply() }

    var textSize: Int
        get() = p.getInt("text_size", 100)
        set(v) = p.edit().putInt("text_size", v).apply()

    var suggestions: Boolean
        get() = p.getBoolean("suggest", true)
        set(v) = p.edit().putBoolean("suggest", v).apply()

    /** Say no to "accept cookies" banners automatically. */
    var cookieDecline: Boolean
        get() = p.getBoolean("cookie_decline", true)
        set(v) = p.edit().putBoolean("cookie_decline", v).apply()

    /** Reader mode text size in sp. */
    var readerSize: Int
        get() = p.getInt("reader_size", 19)
        set(v) = p.edit().putInt("reader_size", v).apply()

    var askedNotify: Boolean
        get() = p.getBoolean("asked_notify", false)
        set(v) = p.edit().putBoolean("asked_notify", v).apply()

    /** Per-site memory: "desk" (1 = desktop site), "pad" (side padding %), "text" (text size %). -1 = not set. */
    fun site(kind: String, host: String): Int = if (host.isBlank()) -1 else p.getInt("site_${kind}_$host", -1)
    fun setSite(kind: String, host: String, v: Int) {
        if (host.isBlank()) return
        if (v < 0) p.edit().remove("site_${kind}_$host").apply() else p.edit().putInt("site_${kind}_$host", v).apply()
    }

    /** Side padding around web pages on the unfolded screen, % of the width on each side. Folded never has any. */
    var unfoldedPad: Int
        get() = p.getInt("unfolded_pad", 0)
        set(v) = p.edit().putInt("unfolded_pad", v).apply()

    var menuStyle: String
        get() = p.getString("menu_style", "sheet") ?: "sheet"
        set(v) = p.edit().putString("menu_style", v).apply()

    var homeBg: String
        get() = p.getString("home_bg", "glow") ?: "glow"
        set(v) = p.edit().putString("home_bg", v).apply()

    var bgInterval: Int
        get() = p.getInt("bg_interval", 60)
        set(v) = p.edit().putInt("bg_interval", v).apply()

    var icsUrl: String
        get() = p.getString("ics_url", "") ?: ""
        set(v) = p.edit().putString("ics_url", v.trim()).apply()

    var workCache: String
        get() = p.getString("work_cache", "[]") ?: "[]"
        set(v) = p.edit().putString("work_cache", v).apply()

    var themeId: String
        get() = p.getString("theme", "garden") ?: "garden"
        set(v) = p.edit().putString("theme", v).apply()

    fun searchUrl(q: String): String {
        val e = Uri.encode(q)
        return when (engine) {
            "bing" -> "https://www.bing.com/search?q=$e"
            "ddg" -> "https://duckduckgo.com/?q=$e"
            else -> "https://www.google.com/search?q=$e"
        }
    }

    val engineName get() = engineNames[engine] ?: "Google"
    val engineLetter get() = when (engine) { "bing" -> "B"; "ddg" -> "D"; else -> "G" }
    fun nextEngine(): String { val k = engineNames.keys.toList(); return k[(k.indexOf(engine) + 1) % k.size] }

    companion object {
        val engineNames = linkedMapOf("google" to "Google", "bing" to "Bing", "ddg" to "DuckDuckGo")
    }
}

/** Turns what was typed into a URL, or a search. */
fun toUrl(input: String, prefs: Prefs): String {
    val t = input.trim()
    if (t.isEmpty()) return ""
    if (Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://""").containsMatchIn(t) || t.startsWith("about:")) return t
    if (Regex("""^(?:[\p{L}\p{N}_\-]+\.)+(?:\p{L}{2,}|xn--[a-zA-Z0-9\-]+)(:\d+)?([/?#]\S*)?$""").matches(t)) return "https://$t"
    if (Regex("""^(?:localhost|\d{1,3}(?:\.\d{1,3}){3}|\[[a-f0-9:.]*:[a-f0-9:.]+\])(:\d+)?([/?#]\S*)?$""", RegexOption.IGNORE_CASE).matches(t)) return "http://$t"
    return prefs.searchUrl(t)
}
