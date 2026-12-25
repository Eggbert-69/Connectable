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
    val label: String get() = title.ifBlank { site }

    // worked out once and kept: lists of thousands of pages ask for these on every search
    @Volatile private var siteOnce: String? = null
    @Volatile private var keyOnce: String? = null
    /** The site, without www. */
    val site: String get() = siteOnce ?: host(url).also { siteOnce = it }
    /** What searches look through: title, then address, in lower case. */
    val key: String get() = keyOnce ?: (title + "\n" + url.substringAfter("://")).lowercase().also { keyOnce = it }

    companion object {
        fun of(o: JSONObject) = Page(o.optString("u"), o.optString("t"), o.optLong("ts"))
    }
}

fun host(url: String): String = (plainHost(url) ?: try { Uri.parse(url).host } catch (_: Exception) { null } ?: url)
    .removePrefix("www.").removePrefix("m.")

/** The host of an ordinary web address, without Uri's cost. Null = not that simple, let Uri work it out. */
internal fun plainHost(url: String): String? {
    val start = when { url.startsWith("https://") -> 8; url.startsWith("http://") -> 7; else -> return null }
    var i = start
    while (i < url.length) {
        val c = url[i]
        if (c == '/' || c == '?' || c == '#' || c == ':') break
        if (c == '@' || c == '[' || c == '%' || c == '\\') return null
        i++
    }
    // "name:password@site" looks like a port at first
    if (i < url.length && url[i] == ':') { var j = i + 1; while (j < url.length && url[j] != '/' && url[j] != '?' && url[j] != '#') { if (!url[j].isDigit()) return null; j++ } }
    return if (i == start) null else url.substring(start, i)
}

/**
 * Simple JSON-file backed lists. Everything stays on the phone.
 * With [onLoaded], the file is read in the background (history can be thousands of pages, which used to hold up opening the app);
 * pages added before it's in are kept on top.
 */
class PageList(context: Context, name: String, private val max: Int, onLoaded: (() -> Unit)? = null) {
    private val file = File(context.filesDir, "$name.json")
    val items: MutableList<Page> = if (onLoaded == null) load() else ArrayList()
    /** False while the file is still being read: nothing is written until then, so an early save can't wipe the list. */
    @Volatile var loaded = onLoaded == null
        private set
    private var saveWhenLoaded = false
    private var clearedEarly = false
    /** Goes up with every change, so screens can tell whether they're out of date. */
    var version = 0
        private set
    private var urls: HashSet<String>? = null

    init {
        if (onLoaded != null) Thread({
            val old = load()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (!clearedEarly) { val now = items.mapTo(HashSet()) { it.url }; old.forEach { if (it.url !in now) items.add(it) } }
                loaded = true; changed()
                if (saveWhenLoaded) save()
                onLoaded()
            }
        }, "connectable-load").start()
    }

    /** Call after touching [items] directly. */
    fun changed() { version++; urls = null }

    private fun urlSet() = urls ?: items.mapTo(HashSet(items.size * 2)) { it.url }.also { urls = it }

    private fun load(): MutableList<Page> = try {
        val a = JSONArray(file.readText())
        MutableList(a.length()) { Page.of(a.getJSONObject(it)) }
    } catch (_: Exception) { mutableListOf() }

    fun save() {
        changed()
        if (!loaded) { saveWhenLoaded = true; return }
        while (items.size > max) items.removeAt(items.size - 1)
        val copy = items.toList()   // pages don't change, so a shallow copy is a safe snapshot
        val f = file
        Io.run { val a = JSONArray(); copy.forEach { a.put(it.json()) }; Io.writeNow(f, a.toString()) }
    }

    /** Puts the page first, replacing any older copy of the same URL, without writing the file yet. */
    fun putFront(p: Page) {
        val set = urlSet()
        if (p.url in set) items.removeAll { it.url == p.url }
        items.add(0, p)
        version++; set += p.url
    }

    fun addFront(p: Page) { putFront(p); save() }

    fun remove(url: String) { items.removeAll { it.url == url }; save() }
    fun clear() { items.clear(); if (!loaded) clearedEarly = true; save() }
    fun contains(url: String) = url in urlSet()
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

    /** When the built-in add-ons last looked for updates. */
    var addonCheck: Long
        get() = p.getLong("addon_check", 0L)
        set(v) = p.edit().putLong("addon_check", v).apply()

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
