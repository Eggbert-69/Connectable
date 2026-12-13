package com.eggbert.worldwideegg

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import org.json.JSONArray
import java.io.File

/** Shared bits for the Tabs and Glance widgets (same glass list look as the search widget). */
object ListWidget {
    const val ACTION_OPEN_TAB = "com.eggbert.worldwideegg.OPEN_TAB"

    private val ROWS = intArrayOf(R.id.r0, R.id.r1, R.id.r2, R.id.r3)
    private val ICONS = intArrayOf(R.id.r0i, R.id.r1i, R.id.r2i, R.id.r3i)
    private val TITLES = intArrayOf(R.id.r0t, R.id.r1t, R.id.r2t, R.id.r3t)
    private val SUBS = intArrayOf(R.id.r0s, R.id.r1s, R.id.r2s, R.id.r3s)

    data class Row(val title: String, val sub: String, val iconUrl: String?, val tap: PendingIntent?)

    fun refresh(c: Context) {
        val app = c.applicationContext
        Thread {
            try {
                val m = AppWidgetManager.getInstance(app)
                m.getAppWidgetIds(ComponentName(app, TabsWidget::class.java)).forEach { TabsWidget.update(app, m, it) }
                m.getAppWidgetIds(ComponentName(app, GlanceWidget::class.java)).forEach { GlanceWidget.update(app, m, it) }
            } catch (_: Throwable) { }
        }.start()
    }

    fun build(c: Context, head: String, action: String, actionTap: PendingIntent, rows: List<Row>, empty: String): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_list)
        v.setTextViewText(R.id.head, head)
        v.setTextViewText(R.id.action, action)
        v.setOnClickPendingIntent(R.id.action, actionTap)
        v.setViewVisibility(R.id.empty, if (rows.isEmpty()) View.VISIBLE else View.GONE)
        v.setTextViewText(R.id.empty, empty)
        ROWS.forEachIndexed { i, id ->
            val r = rows.getOrNull(i)
            if (r == null) { v.setViewVisibility(id, View.GONE); return@forEachIndexed }
            v.setViewVisibility(id, View.VISIBLE)
            v.setTextViewText(TITLES[i], r.title)
            v.setTextViewText(SUBS[i], r.sub)
            if (r.iconUrl != null) v.setImageViewBitmap(ICONS[i], SearchWidget.bubble(r.iconUrl, 84))
            else v.setImageViewResource(ICONS[i], R.drawable.widget_dot)
            r.tap?.let { v.setOnClickPendingIntent(id, it) }
        }
        return v
    }

    fun activity(c: Context, code: Int, i: Intent): PendingIntent =
        PendingIntent.getActivity(c, code, i.setClass(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60000
        return when { m < 1 -> "just now"; m < 60 -> "${m}m ago"; m < 1440 -> "${m / 60}h ago"; else -> "${m / 1440}d ago" }
    }
}

/** Open tabs, newest first. Tap one to jump straight to it. */
class TabsWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = ids.forEach { update(c, m, it) }

    companion object {
        fun update(c: Context, m: AppWidgetManager, id: Int) {
            data class T(val url: String, val title: String, val ts: Long)
            val tabs = try {
                val a = JSONArray(File(c.filesDir, "tabs.json").readText())
                List(a.length()) { a.getJSONObject(it).let { o -> T(o.optString("u"), o.optString("t"), o.optLong("ts")) } }
            } catch (_: Exception) { emptyList() }.filter { it.url.isNotBlank() }.sortedByDescending { it.ts }
            val rows = tabs.take(4).mapIndexed { i, t ->
                ListWidget.Row(t.title.ifBlank { host(t.url) }, "${host(t.url)} · ${ListWidget.ago(t.ts)}", t.url,
                    ListWidget.activity(c, id * 100 + 20 + i, Intent(ListWidget.ACTION_OPEN_TAB).putExtra("url", t.url).setData(Uri.parse("tab:$i"))))
            }
            val plus = ListWidget.activity(c, id * 100 + 19, Intent(SearchWidget.ACTION_SEARCH))
            m.updateAppWidget(id, ListWidget.build(c, "⧉  ${tabs.size} open tab${if (tabs.size == 1) "" else "s"}", "＋ New", plus, rows, "No tabs open"))
        }
    }
}

/** A mini glance page: weather, your latest Claude Duet note, the next reminder, and what's in Later. */
class GlanceWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        val app = c.applicationContext
        val pending = goAsync()
        Thread {
            try { ids.forEach { update(app, m, it) } } finally { pending.finish() }
        }.start()
    }

    companion object {
        fun update(c: Context, m: AppWidgetManager, id: Int) {
            val rows = ArrayList<ListWidget.Row>()
            val open = ListWidget.activity(c, id * 100 + 40, Intent(Intent.ACTION_MAIN))
            val wx = try { GlanceWeather.fetch(c) } catch (_: Throwable) { null }
            if (wx != null) rows += ListWidget.Row(wx.now, "Today · ${wx.today}", null, open)
            DuetListener.items(c).firstOrNull()?.let { d ->
                val claude = DuetListener.pkg(c)?.let { c.packageManager.getLaunchIntentForPackage(it) }
                val tap = claude?.let { PendingIntent.getActivity(c, id * 100 + 41, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) } ?: open
                rows += ListWidget.Row(d.title.ifBlank { "Claude Duet" }, d.text, null, tap)
            }
            val reminders = Reminders.all(c)
            (reminders.firstOrNull { !it.missed } ?: reminders.firstOrNull())?.let { r ->
                val whenText = java.time.Instant.ofEpochMilli(r.at).atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("EEE h:mm a"))
                rows += ListWidget.Row("Reminder · " + r.title.ifBlank { host(r.url) }, if (r.missed) "Missed · $whenText" else whenText, r.url,
                    ListWidget.activity(c, id * 100 + 42, Intent(Intent.ACTION_VIEW, Uri.parse(r.url))))
            }
            val later = PageList(c, "parked", 2000).items
            later.firstOrNull()?.let { p ->
                rows += ListWidget.Row("Later · ${later.size}", p.label, p.url,
                    ListWidget.activity(c, id * 100 + 43, Intent(Intent.ACTION_VIEW, Uri.parse(p.url))))
            }
            val today = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMM d"))
            m.updateAppWidget(id, ListWidget.build(c, today, "Open", open, rows, "All quiet"))
        }
    }
}
