package com.eggbert.worldwideegg

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything you'd miss if you lost this phone, in one file: bookmarks and folders, Later, history, open tabs and groups, themes and settings.
 * Passwords, My info and Privacy mode are left out on purpose, because the file isn't locked.
 */
object Backup {
    const val MARK = "Connectable backup"

    /** The settings files that go in, and the few things in them that don't: they belong to this phone or this moment. */
    private val stores = listOf("wwe", "bar", "photo_focus")
    private val skip = setOf("work_cache", "addon_check", "asked_notify", "ublock")

    class OpenTab(val url: String, val title: String, val group: String?, val pinned: Boolean)
    class Contents(val bookmarks: List<Page>, val later: List<Page>, val history: List<Page>, val tabs: List<OpenTab>, val settings: Map<String, Map<String, Any>>, val time: Long)

    fun isBackup(text: String) = text.take(300).contains("\"$MARK\"")

    fun write(bookmarks: List<Page>, later: List<Page>, history: List<Page>, tabs: List<OpenTab>, settings: Map<String, Map<String, Any>>, now: Long): String {
        fun pages(l: List<Page>) = JSONArray().also { a -> l.forEach { a.put(it.json()) } }
        val sets = JSONObject()
        settings.forEach { (store, all) ->
            val o = JSONObject()
            // the kind is kept too, because a whole number and a long look the same once they're text
            all.forEach { (k, v) -> kind(v)?.let { t -> o.put(k, JSONArray().put(t).put(if (v is Float) v.toDouble() else v)) } }
            sets.put(store, o)
        }
        val body = JSONObject().put("bookmarks", pages(bookmarks)).put("later", pages(later)).put("history", pages(history))
            .put("tabs", JSONArray().also { a -> tabs.forEach { a.put(JSONObject().put("u", it.url).put("t", it.title).put("g", it.group ?: "").put("p", it.pinned)) } })
            .put("settings", sets)
        // the mark goes first by hand, so a glance at the start of the file is enough to know what it is
        return "{\"kind\":\"$MARK\",\"version\":1,\"time\":$now,\"data\":$body}"
    }

    fun read(text: String): Contents {
        val top = JSONObject(text.removePrefix("\uFEFF")); val o = top.getJSONObject("data")
        fun pages(k: String) = o.optJSONArray(k)?.let { a -> List(a.length()) { Page.of(a.getJSONObject(it)) }.filter { p -> web(p.url) } } ?: emptyList()
        val sets = HashMap<String, Map<String, Any>>()
        o.optJSONObject("settings")?.let { s -> stores.forEach { store -> s.optJSONObject(store)?.let { x ->
            val m = HashMap<String, Any>()
            x.keys().forEach { k -> if (k !in skip) x.optJSONArray(k)?.let { v -> value(v)?.let { m[k] = it } } }
            sets[store] = m
        } } }
        val tabs = o.optJSONArray("tabs")?.let { a -> List(a.length()) { a.getJSONObject(it).let { t -> OpenTab(t.getString("u"), t.optString("t"), t.optString("g").ifBlank { null }, t.optBoolean("p")) } }.filter { web(it.url) } } ?: emptyList()
        return Contents(pages("bookmarks"), pages("later"), pages("history"), tabs, sets, top.optLong("time"))
    }

    private fun web(u: String) = u.startsWith("http://", true) || u.startsWith("https://", true)
    private fun kind(v: Any) = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; else -> null }
    private fun value(v: JSONArray): Any? = try { when (v.getString(0)) { "b" -> v.getBoolean(1); "i" -> v.getInt(1); "l" -> v.getLong(1); "f" -> v.getDouble(1).toFloat(); "s" -> v.getString(1); else -> null } } catch (_: Exception) { null }

    fun settings(c: Context): Map<String, Map<String, Any>> = stores.associateWith { s ->
        c.getSharedPreferences(s, Context.MODE_PRIVATE).all.filter { (k, v) -> v != null && k !in skip }.mapValues { it.value!! }
    }

    fun restoreSettings(c: Context, from: Map<String, Map<String, Any>>) = from.forEach { (store, all) ->
        if (store in stores) c.getSharedPreferences(store, Context.MODE_PRIVATE).edit().also { e -> all.forEach { (k, v) -> e.any(k, v) } }.commit()
    }

    private fun SharedPreferences.Editor.any(k: String, v: Any) { when (v) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is Long -> putLong(k, v); is Float -> putFloat(k, v); is String -> putString(k, v) } }
}
