package com.eggbert.worldwideegg

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews

/** Home-screen widget: a glass search bar, your top sites, and (when stretched taller) your last two pages. */
class SearchWidget : AppWidgetProvider() {

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(c, m, it) }
    }

    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, options: Bundle) {
        update(c, m, id)
    }

    companion object {
        const val ACTION_SEARCH = "com.eggbert.worldwideegg.SEARCH"

        private val SLOTS = intArrayOf(R.id.s0, R.id.s1, R.id.s2, R.id.s3, R.id.s4)
        private val SLOT_ICONS = intArrayOf(R.id.s0i, R.id.s1i, R.id.s2i, R.id.s3i, R.id.s4i)
        private val SLOT_LABELS = intArrayOf(R.id.s0t, R.id.s1t, R.id.s2t, R.id.s3t, R.id.s4t)
        private val ROWS = intArrayOf(R.id.r0, R.id.r1)
        private val ROW_ICONS = intArrayOf(R.id.r0i, R.id.r1i)
        private val ROW_TITLES = intArrayOf(R.id.r0t, R.id.r1t)
        private val ROW_HOSTS = intArrayOf(R.id.r0h, R.id.r1h)

        /** Redraws every Connectable search widget (called when you leave the app). */
        fun refresh(c: Context) {
            val app = c.applicationContext
            Thread {
                try {
                    val m = AppWidgetManager.getInstance(app)
                    m.getAppWidgetIds(ComponentName(app, SearchWidget::class.java)).forEach { update(app, m, it) }
                } catch (_: Throwable) { }
            }.start()
        }

        private fun update(c: Context, m: AppWidgetManager, id: Int) {
            val bookmarks = PageList(c, "bookmarks", 5000).items
            val history = PageList(c, "history", 20000).items
            val prefs = Prefs(c)

            // same picks as the home screen's shortcut row: bookmarks first, then most visited sites
            val bookmarked = bookmarks.map { host(it.url) }.toSet()
            val most = history.take(3000).groupBy { host(it.url) }
                .filterKeys { it !in bookmarked && it.isNotBlank() }
                .entries.sortedByDescending { it.value.size }
                .map { (h, pages) -> Page("https://${Uri.parse(pages.first().url).host ?: h}/", h) }
            val sites = (bookmarks + most).distinctBy { host(it.url) }.take(5)
            val recent = history.asSequence().filter { !it.url.contains("/search?") }.distinctBy { host(it.url) }.take(2).toList()

            val short = build(c, id, prefs, sites, emptyList())
            val tall = build(c, id, prefs, sites, recent)
            val views = RemoteViews(mapOf(SizeF(180f, 100f) to short, SizeF(180f, 215f) to tall))
            m.updateAppWidget(id, views)
        }

        private fun build(c: Context, id: Int, prefs: Prefs, sites: List<Page>, recent: List<Page>): RemoteViews {
            val v = RemoteViews(c.packageName, R.layout.widget_search)
            v.setTextViewText(R.id.engine, prefs.engineLetter)
            v.setOnClickPendingIntent(R.id.search, PendingIntent.getActivity(c, id * 100,
                Intent(c, MainActivity::class.java).setAction(ACTION_SEARCH)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

            SLOTS.forEachIndexed { i, slot ->
                val p = sites.getOrNull(i)
                if (p == null) { v.setViewVisibility(slot, View.INVISIBLE); return@forEachIndexed }
                v.setViewVisibility(slot, View.VISIBLE)
                v.setImageViewBitmap(SLOT_ICONS[i], bubble(p.url, 120))
                v.setTextViewText(SLOT_LABELS[i], host(p.url).substringBefore('.').take(12))
                v.setOnClickPendingIntent(slot, open(c, id * 100 + 1 + i, p.url))
            }

            v.setViewVisibility(R.id.recent, if (recent.isEmpty()) View.GONE else View.VISIBLE)
            ROWS.forEachIndexed { i, row ->
                val p = recent.getOrNull(i)
                if (p == null) { v.setViewVisibility(row, View.GONE); return@forEachIndexed }
                v.setViewVisibility(row, View.VISIBLE)
                v.setImageViewBitmap(ROW_ICONS[i], bubble(p.url, 72))
                v.setTextViewText(ROW_TITLES[i], p.label)
                v.setTextViewText(ROW_HOSTS[i], host(p.url))
                v.setOnClickPendingIntent(row, open(c, id * 100 + 10 + i, p.url))
            }
            return v
        }

        private fun open(c: Context, code: Int, url: String): PendingIntent =
            PendingIntent.getActivity(c, code,
                Intent(c, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        /** The same coloured letter bubble the app uses for sites, drawn as a picture. */
        internal fun bubble(url: String, px: Int): Bitmap {
            val h = host(url)
            val letter = h.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "•"
            val hues = intArrayOf(0xFFB5643C.toInt(), 0xFF8A6A2E.toInt(), 0xFF5F7A3E.toInt(), 0xFF3E6F6A.toInt(),
                0xFF6A4C7A.toInt(), 0xFF8A3E4E.toInt(), 0xFF73391D.toInt(), 0xFF46607E.toInt())
            val color = hues[(h.hashCode() and 0x7fffffff) % hues.size]
            val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val cv = Canvas(b)
            val r = px / 2f
            cv.drawCircle(r, r, r - 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
            cv.drawCircle(r, r, r - 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = px / 40f; this.color = Color.parseColor("#66FFFFFF")
            })
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = Color.WHITE; textSize = px * 0.44f; textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            cv.drawText(letter, r, r - (tp.descent() + tp.ascent()) / 2, tp)
            return b
        }
    }
}
