package com.eggbert.worldwideegg

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Sign-ins Connectable remembers for you, so getting back into a site is one tap.
 * They're encrypted with a key that never leaves the phone's secure hardware, and a page only gets a password after you tap to fill it.
 */
object Logins {
    data class Login(val id: String, val origin: String, val user: String, val pass: String, val used: Long = 0) {
        val site get() = host(origin)
    }

    private lateinit var app: Context
    private val file get() = File(app.filesDir, "logins.bin")
    private val never get() = app.getSharedPreferences("logins", Context.MODE_PRIVATE)

    /** What the page engine is told instead of the real password, until you pick that sign-in. */
    const val HIDDEN = "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022"

    private var cache: List<Login>? = null
    private var unlockedUntil = 0L

    fun init(c: Context) { app = c.applicationContext }

    @Synchronized fun all(): List<Login> {
        cache?.let { return it }
        if (!file.exists()) return emptyList<Login>().also { cache = it }
        // couldn't be read this time (the phone was still starting up, say): don't remember that as "none"
        val text = Vault.read(file) ?: return emptyList()
        return parse(text).also { cache = it }
    }

    @Synchronized private fun write(list: List<Login>): Boolean = try {
        // never let a list we couldn't read be replaced by a shorter one
        if (cache == null && file.exists() && Vault.read(file) == null) false
        else { Vault.write(file, json(list)); cache = list; true }
    } catch (_: Exception) { false }

    val count get() = all().size

    /** Sign-ins for a site and its other addresses (accounts.example.com and www.example.com are the same place), last used first. */
    fun forDomain(domain: String): List<Login> = all().filter { matches(it.site, domain) }.sortedByDescending { it.used }

    fun byId(id: String?): Login? = all().firstOrNull { it.id == id }

    /** Adds a sign-in, or updates its password if that username is already here for the site. Returns false if it couldn't be stored. */
    fun save(origin: String, user: String, pass: String, now: Long = System.currentTimeMillis()): Boolean = write(put(all(), originOf(origin) ?: return false, user, pass, now))

    fun saveAll(list: List<Login>): Int {
        var next = all(); val before = next
        list.forEach { next = put(next, it.origin, it.user, it.pass, 0) }
        return if (write(next)) next.count { n -> before.none { it.id == n.id && it.pass == n.pass } } else -1
    }

    fun delete(id: String) = write(all().filter { it.id != id })
    fun clear() = write(emptyList())
    fun markUsed(id: String) { write(all().map { if (it.id == id) it.copy(used = System.currentTimeMillis()) else it }) }

    /** Is this exact sign-in already here? Then there's nothing to ask about. */
    fun knows(origin: String, user: String, pass: String) = all().any { it.user == user && it.pass == pass && matches(it.site, host(origin)) }

    fun isNever(origin: String) = never.getBoolean("never_" + host(origin), false)
    fun setNever(origin: String) = never.edit().putBoolean("never_" + host(origin), true).apply()

    // ---------------------------------------------------------------- asking for your fingerprint

    /** Whether filling needs your fingerprint right now. */
    fun locked(policy: String, now: Long = android.os.SystemClock.elapsedRealtime()) = when (policy) { "never" -> false; "always" -> true; else -> now >= unlockedUntil }
    fun unlocked(now: Long = android.os.SystemClock.elapsedRealtime()) { unlockedUntil = now + 15 * 60_000L }
    fun lock() { unlockedUntil = 0 }

    // ---------------------------------------------------------------- the plain parts, kept apart so they can be tested

    internal fun matches(site: String, domain: String): Boolean {
        val a = site.lowercase(); val b = domain.lowercase().removePrefix("www.")
        return a == b || a.endsWith(".$b") || (b.endsWith(".$a") && a.contains('.'))
    }

    internal fun put(list: List<Login>, origin: String, user: String, pass: String, now: Long): List<Login> {
        val at = list.indexOfFirst { it.user == user && host(it.origin) == host(origin) }
        if (at < 0) return list + Login(UUID.randomUUID().toString(), origin, user, pass, now)
        return list.toMutableList().also { it[at] = it[at].copy(pass = pass, used = maxOf(now, it[at].used)) }
    }

    /** "https://www.site.com/login?x" is "https://www.site.com". Null for anything that isn't a website. */
    internal fun originOf(address: String): String? {
        val s = address.trim()
        val url = if (s.contains("://")) s else if (Regex("""^[\w-]+(\.[\w-]+)+(:\d+)?(/.*)?$""").matches(s)) "https://$s" else return null
        return Regex("""^(https?://[^/?#\s@]+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.lowercase()
    }

    internal fun json(list: List<Login>): String = JSONArray().also { a -> list.forEach { a.put(JSONObject().put("i", it.id).put("o", it.origin).put("u", it.user).put("p", it.pass).put("t", it.used)) } }.toString()
    internal fun parse(text: String): List<Login> = try {
        val a = JSONArray(text); List(a.length()) { a.getJSONObject(it).let { o -> Login(o.getString("i"), o.getString("o"), o.optString("u"), o.optString("p"), o.optLong("t")) } }
    } catch (_: Exception) { emptyList() }

    private val urlNames = setOf("url", "login_uri", "uri", "website", "web site", "origin", "site")
    private val userNames = setOf("username", "login_username", "user", "login", "email")
    private val passNames = setOf("password", "login_password", "pass")

    /** Is this the kind of file a password app exports? */
    fun isExport(text: String): Boolean {
        val head = Csv.rows(text.removePrefix("\uFEFF").take(4000)).firstOrNull()?.map { it.trim().lowercase() } ?: return false
        return head.any { it in passNames } && head.any { it in urlNames }
    }

    /** Reads an export from Bitwarden, Edge, Chrome or Firefox (CSV). */
    fun fromExport(text: String): List<Login> {
        val rows = Csv.rows(text.removePrefix("\uFEFF"))
        val head = rows.firstOrNull()?.map { it.trim().lowercase() } ?: return emptyList()
        val u = head.indexOfFirst { it in urlNames }; val n = head.indexOfFirst { it in userNames }; val p = head.indexOfFirst { it in passNames }
        if (u < 0 || p < 0) return emptyList()
        return rows.drop(1).flatMap { r ->
            val pass = r.getOrNull(p).orEmpty(); val user = if (n < 0) "" else r.getOrNull(n).orEmpty().trim()
            if (pass.isEmpty()) emptyList()
            // Bitwarden puts every address of a login in one box, with commas between them
            else r.getOrNull(u).orEmpty().split(',', '\n').mapNotNull { originOf(it) }.distinct().map { Login("", it, user, pass) }
        }
    }
}

/** Comma-separated files, with quotes, commas and line breaks inside the quotes. */
object Csv {
    fun rows(text: String): List<List<String>> {
        val out = ArrayList<List<String>>(); var row = ArrayList<String>(); val cell = StringBuilder()
        var quoted = false; var i = 0
        fun endCell() { row.add(cell.toString()); cell.setLength(0) }
        fun endRow() { endCell(); if (row.size > 1 || row[0].isNotEmpty()) out.add(row); row = ArrayList() }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
                quoted -> cell.append(c)
                c == ',' -> endCell()
                c == '\n' -> endRow()
                c == '\r' -> {}
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return out
    }
}
