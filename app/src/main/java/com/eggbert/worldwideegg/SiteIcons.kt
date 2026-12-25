package com.eggbert.worldwideegg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Real site icons. Pages say which icon they use (the built-in helper reads it), it's fetched once from that same site,
 * and kept on the phone. Nothing is asked of any other service, and Privacy mode never saves one.
 */
object SiteIcons {
    private lateinit var dir: File
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "connectable-icons").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val mem = LruCache<String, Bitmap>(160)
    /** Sites with no saved icon, so lists don't keep checking the disk. */
    private val none = HashSet<String>()
    private val busy = HashSet<String>()
    private const val SIZE = 128
    private const val RETRY = 5 * 86_400_000L

    fun init(c: Context) { dir = File(c.applicationContext.filesDir, "site_icons").apply { mkdirs() } }

    private fun file(site: String) = File(dir, site.replace(Regex("[^a-z0-9.-]"), "_").take(100) + ".png")
    private fun miss(site: String) = File(dir, site.replace(Regex("[^a-z0-9.-]"), "_").take(100) + ".none")

    fun cached(site: String): Bitmap? = mem.get(site)

    /** Shows [site]'s icon on [v] if there is one. With [fetch], also looks for one on the site itself. */
    fun into(v: View, site: String, fetch: Boolean = false) {
        if (!::dir.isInitialized || !site.contains('.')) return
        v.tag = site
        mem.get(site)?.let { show(v, it); return }
        if (site in none && !fetch) return
        pool.execute {
            val b = try { file(site).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } } catch (_: Throwable) { null }
            main.post {
                if (b != null) { mem.put(site, b); if (v.tag == site) show(v, b) }
                else {
                    none += site
                    if (fetch) guess(site) { got -> if (v.tag == site) show(v, got) }
                }
            }
        }
    }

    private fun show(v: View, b: Bitmap) {
        (v as? android.widget.TextView)?.text = ""
        v.background = SiteIcon(b, v.resources.displayMetrics.density)
    }

    /** The page told us its icons: keep the best one, unless we already have it. */
    fun offered(site: String, icons: JSONArray) {
        if (!::dir.isInitialized || !site.contains('.') || mem.get(site) != null || !busy.add(site)) return
        val urls = ranked(icons)
        pool.execute {
            val f = file(site)
            // refreshed about once a month, in case the site changes its look
            val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 30 * 86_400_000L
            val b = if (fresh) null else (urls + "https://$site/favicon.ico").take(4).firstNotNullOfOrNull { load(it) }
            if (b != null) keep(site, b)
            main.post { busy.remove(site); if (b != null) { mem.put(site, b); none.remove(site) } }
        }
    }

    /** Biggest sensible icon first; home-screen icons beat tiny tab icons. */
    fun ranked(icons: JSONArray): List<String> = (0 until icons.length()).mapNotNull { i ->
        val o = icons.optJSONObject(i) ?: return@mapNotNull null
        val href = o.optString("href")
        if (!href.startsWith("https://") || href.substringBefore('?').endsWith(".svg", true) || o.optString("type").contains("svg")) return@mapNotNull null
        val size = Regex("""(\d+)[xX]\d+""").findAll(o.optString("sizes")).maxOfOrNull { it.groupValues[1].toIntOrNull() ?: 0 } ?: 0
        val touch = o.optString("rel").contains("apple-touch")
        val score = (if (touch) 180 else size.coerceAtMost(256)).let { if (it > 200) 200 else it }
        href to score
    }.sortedByDescending { it.second }.map { it.first }.distinct()

    /** For a shortcut you haven't opened yet: tries the two usual places on the site. */
    private fun guess(site: String, done: (Bitmap) -> Unit) {
        if (!busy.add(site)) return
        pool.execute {
            val m = miss(site)
            val tried = m.exists() && System.currentTimeMillis() - m.lastModified() < RETRY
            val b = if (tried) null else listOf("https://$site/apple-touch-icon.png", "https://www.$site/apple-touch-icon.png",
                "https://$site/favicon.ico", "https://www.$site/favicon.ico").firstNotNullOfOrNull { load(it) }
            if (b != null) keep(site, b) else if (!tried) runCatching { m.writeText("") }
            main.post { busy.remove(site); if (b != null) { mem.put(site, b); none.remove(site); done(b) } }
        }
    }

    private fun keep(site: String, b: Bitmap) = runCatching {
        val f = file(site); val tmp = File(f.path + ".tmp")
        tmp.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        tmp.renameTo(f); miss(site).delete()
    }

    private fun load(url: String): Bitmap? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 6000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android 16; Mobile; rv:140.0) Gecko/140.0 Firefox/140.0")
        try {
            if (c.responseCode != 200 || c.url.protocol != "https") null
            else c.inputStream.use { ins ->
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16_384)
                while (true) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > 600_000) return null }
                decode(out.toByteArray())
            }
        } finally { c.disconnect() }
    } catch (_: Throwable) { null }

    private fun decode(bytes: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth < 16 || o.outHeight < 16) return null
        var s = 1; while (o.outWidth / (s * 2) >= SIZE) s *= 2
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        if (b.width <= SIZE && b.height <= SIZE) return b
        val k = SIZE.toFloat() / maxOf(b.width, b.height)
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
    }

    /** The Fire button and "clear history" leave no trace of where you've been. */
    fun wipe() {
        mem.evictAll(); none.clear()
        if (::dir.isInitialized) pool.execute { dir.listFiles()?.forEach { it.delete() } }
    }
}

/** A site icon in a circle: full-bleed when the picture is a solid square, otherwise sitting on a light plate so dark logos stay visible. */
class SiteIcon(private val b: Bitmap, density: Float) : Drawable() {
    private val solid = b.width >= 48 && listOf(0 to 0, b.width - 1 to 0, 0 to b.height - 1, b.width - 1 to b.height - 1).all { (x, y) -> Color.alpha(b.getPixel(x, y)) > 240 }
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF7F3EC.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density; color = 0x40FFFFFF }
    private val at = RectF()

    override fun onBoundsChange(r: android.graphics.Rect) {
        val s = minOf(r.width(), r.height()).toFloat()
        val k = if (solid) 1f else 0.62f
        at.set(r.exactCenterX() - s * k / 2, r.exactCenterY() - s * k / 2, r.exactCenterX() + s * k / 2, r.exactCenterY() + s * k / 2)
        if (solid) pic.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setRectToRect(RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), at, Matrix.ScaleToFit.FILL) })
        }
    }

    override fun draw(c: Canvas) {
        val r = bounds
        val rad = minOf(r.width(), r.height()) / 2f
        if (solid) c.drawCircle(r.exactCenterX(), r.exactCenterY(), rad, pic)
        else { c.drawCircle(r.exactCenterX(), r.exactCenterY(), rad, plate); c.drawBitmap(b, null, at, pic) }
        c.drawCircle(r.exactCenterX(), r.exactCenterY(), rad - edge.strokeWidth / 2, edge)
    }

    override fun setAlpha(a: Int) { pic.alpha = a; plate.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { pic.colorFilter = f }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
