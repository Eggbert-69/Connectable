package com.eggbert.worldwideegg

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors

/**
 * Saves files into the phone's Downloads folder and remembers them for the Downloads page.
 * While something is downloading, [DownloadService] keeps the app alive, so leaving Connectable doesn't cut it off.
 */
object Downloads {
    enum class State { RUNNING, DONE, FAILED }

    /** [from] is where it came from, for trying again. [hidden]: started in Privacy mode, so it's never written to the list. */
    class Item(val id: Long, val name: String, val from: String, val time: Long, val hidden: Boolean = false) {
        @Volatile var got = 0L
        @Volatile var size = -1L
        @Volatile var state = State.RUNNING
        @Volatile var stopped = false
        var uri: String? = null
        var type: String = "*/*"
        internal var body: InputStream? = null
        val percent: Int get() = if (size > 0) (got * 100 / size).toInt().coerceIn(0, 100) else -1
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "connectable-download").apply { isDaemon = true } }
    private lateinit var app: Context
    private val file get() = File(app.filesDir, "downloads.json")

    /** Newest first. Main thread only. */
    val items = ArrayList<Item>()
    val running get() = items.filter { it.state == State.RUNNING }

    /** Something moved: null when files came or went, otherwise the one that got further along. */
    var onChange: ((Item?) -> Unit)? = null
    /** A file has landed, or didn't make it. */
    var onEnd: ((Item) -> Unit)? = null
    var onSay: ((String) -> Unit)? = null

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        try {
            val a = JSONArray(file.readText())
            for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
                items += Item(o.getLong("i"), o.getString("n"), o.optString("f"), o.optLong("t")).apply {
                    state = if (o.optBoolean("ok")) State.DONE else State.FAILED
                    size = o.optLong("s", -1); got = size; uri = o.optString("u").ifBlank { null }; type = o.optString("m", "*/*")
                }
            }
        } catch (_: Exception) { }
    }

    private fun save() {
        val a = JSONArray()
        items.filter { !it.hidden }.take(200).forEach { a.put(JSONObject().put("i", it.id).put("n", it.name).put("f", it.from.take(4000)).put("t", it.time).put("ok", it.state == State.DONE).put("s", it.size).put("u", it.uri ?: "").put("m", it.type)) }
        val f = file; val text = a.toString()
        Io.run { Io.writeNow(f, text) }
    }

    private fun header(r: WebResponse, name: String) = r.headers.entries.firstOrNull { it.key.equals(name, true) }?.value

    /** The page handed over a file. */
    fun save(c: Context, r: WebResponse, hidden: Boolean = false) {
        init(c)
        val type = header(r, "content-type")?.substringBefore(';')?.trim()
        val name = nameFor(header(r, "content-disposition"), r.uri, type)
        val body = r.body ?: run { onSay?.invoke("Couldn't download $name"); return }
        r.setReadTimeoutMillis(90_000)
        val it = Item(System.nanoTime(), name, r.uri, System.currentTimeMillis(), hidden)
        // a squeezed file's length isn't the length of what lands on the phone
        it.size = if (header(r, "content-encoding").let { e -> e.isNullOrBlank() || e == "identity" }) header(r, "content-length")?.toLongOrNull() ?: -1 else -1
        it.body = body
        main.post { start(it, type) }
    }

    private fun start(it: Item, type: String?) {
        items.add(0, it); while (items.size > 200) items.removeAt(items.size - 1)
        onSay?.invoke("Downloading ${it.name}")
        onChange?.invoke(null)
        DownloadService.wake(app)
        pool.execute { run(it, type) }
    }

    private fun run(it: Item, type: String?) {
        val resolver = app.contentResolver
        var uri: Uri? = null
        val ok = try {
            val byName = MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.name.substringAfterLast('.', "").lowercase())
            val kind = byName ?: type?.takeIf { t -> t.contains('/') } ?: "application/octet-stream"
            uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, it.name); put(MediaStore.Downloads.MIME_TYPE, kind); put(MediaStore.Downloads.IS_PENDING, 1)
            }) ?: throw Exception("no place to put it")
            it.type = kind
            var told = 0L
            resolver.openOutputStream(uri)!!.use { out -> it.body!!.use { input ->
                val buf = ByteArray(128 * 1024)
                while (true) {
                    if (it.stopped) throw Exception("stopped")
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); it.got += n
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - told > 250) { told = now; main.post { onChange?.invoke(it) } }
                }
            } }
            // a connection that drops can look like the end of the file
            if (it.size > 0 && it.got < it.size) throw Exception("cut short")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            true
        } catch (_: Throwable) {
            uri?.let { u -> try { resolver.delete(u, null, null) } catch (_: Exception) { } }
            false
        }
        main.post {
            it.body = null
            if (ok) { it.state = State.DONE; it.uri = uri.toString(); it.size = it.got } else it.state = State.FAILED
            if (it.stopped) items.remove(it)
            save(); onChange?.invoke(null)
            if (!it.stopped) onEnd?.invoke(it) ?: DownloadService.tell(app, it)
            DownloadService.wake(app)
        }
    }

    /** Downloads an address with your cookies, like the page itself would (pictures from the long-press menu, and trying again). */
    fun url(c: Context, url: String, page: String? = null, hidden: Boolean = false) {
        init(c)
        if (url.startsWith("data:")) {
            try {
                val head = url.substring(5, url.indexOf(',')); val data = url.substring(url.indexOf(',') + 1)
                val bytes = if (head.endsWith(";base64")) android.util.Base64.decode(Uri.decode(data), android.util.Base64.DEFAULT) else Uri.decode(data).toByteArray()
                val type = head.substringBefore(';').ifBlank { "text/plain" }
                val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "bin"
                start(Item(System.nanoTime(), "picture-${System.currentTimeMillis() / 1000}.$ext", "", System.currentTimeMillis(), hidden).apply { size = bytes.size.toLong(); body = bytes.inputStream() }, type)
            } catch (_: Exception) { onSay?.invoke("Couldn't download that") }
            return
        }
        try {
            val req = WebRequest.Builder(url).apply { if (page != null) referrer(page) }.build()
            GeckoWebExecutor(Gecko.runtime(c)).fetch(req, if (hidden) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE).accept({ r ->
                if (r == null || r.statusCode >= 400 || r.body == null) main.post { onSay?.invoke("Couldn't download that") } else save(c, r, hidden)
            }, { main.post { onSay?.invoke("Couldn't download that") } })
        } catch (_: Exception) { onSay?.invoke("Couldn't download that") }
    }

    fun stop(it: Item) { it.stopped = true; pool.execute { try { it.body?.close() } catch (_: Exception) { } } }

    /** Takes it off the list. The file itself stays in the Downloads folder. */
    fun forget(it: Item) { if (it.state == State.RUNNING) stop(it) else { items.remove(it); save(); onChange?.invoke(null) } }
    fun forgetAll() { items.removeAll { it.state != State.RUNNING }; save(); onChange?.invoke(null) }

    fun again(c: Context, it: Item) { items.remove(it); save(); onChange?.invoke(null); url(c, it.from, hidden = it.hidden) }

    fun openIntent(it: Item): Intent? = it.uri?.let { u -> Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(u), it.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK) }

    // ---------------------------------------------------------------- the plain parts

    /** A good file name: the one the server gives (accents and all), or the end of the address. */
    internal fun nameFor(disposition: String?, url: String, type: String?): String {
        val star = disposition?.let { Regex("""filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)""").find(it)?.groupValues?.get(1) }?.let { try { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { null } }
        val name = star ?: URLUtil.guessFileName(url, disposition, type)
        return name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("""[\u0000-\u001f<>:"|?*]"""), "_").trim().trimStart('.').takeLast(120).ifBlank { "download" }
    }

    fun sizeText(n: Long): String = when {
        n < 0 -> ""
        n < 1000 -> "$n B"
        n < 1_000_000 -> "${n / 1000} KB"
        n < 1_000_000_000 -> String.format(java.util.Locale.US, "%.1f MB", n / 1e6)
        else -> String.format(java.util.Locale.US, "%.2f GB", n / 1e9)
    }
}

/** Shows what's downloading in a notification, and keeps Connectable running until it's finished. */
class DownloadService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var since = 0L
    private val tick = object : Runnable {
        override fun run() {
            if (Downloads.running.isEmpty()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
            getSystemService(NotificationManager::class.java).notify(ID, build())
            main.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Downloads.init(this)
        if (intent?.action == STOP) Downloads.running.forEach { Downloads.stop(it) }
        try { startForeground(ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        main.removeCallbacks(tick); main.post(tick)
        return START_NOT_STICKY
    }

    /** Android only lets this run for so long at a time; stop cleanly when it says so. */
    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    override fun onDestroy() { main.removeCallbacks(tick); super.onDestroy() }

    private fun build(): Notification {
        channel(this)
        val on = Downloads.running
        val one = on.singleOrNull()
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val size = on.sumOf { it.size.coerceAtLeast(0) }; val got = on.sumOf { it.got }
        val known = on.isNotEmpty() && on.all { it.size > 0 }
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_mono)
            .setContentTitle(when { one == null -> "Downloading ${on.size} files"; one.hidden -> "Downloading a file"; else -> "Downloading ${one.name}" })
            .setContentText(if (known) "${Downloads.sizeText(got)} of ${Downloads.sizeText(size)}" else Downloads.sizeText(got))
            .setProgress(100, if (known) (got * 100 / size).toInt() else 0, !known)
            .setContentIntent(PendingIntent.getActivity(this, 5, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_DOWNLOADS), flags))
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_PROGRESS)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_mono), if (on.size > 1) "Stop all" else "Stop",
                PendingIntent.getService(this, 6, Intent(this, DownloadService::class.java).setAction(STOP), flags)).build())
            .build()
    }

    companion object {
        private const val ID = 7302
        private const val CHANNEL = "downloads"
        private const val STOP = "com.eggbert.worldwideegg.DOWNLOADS_STOP"

        fun wake(c: Context) { if (Downloads.running.isNotEmpty()) try { c.startForegroundService(Intent(c, DownloadService::class.java)) } catch (_: Exception) { } }

        private fun channel(c: Context) {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        }

        /** Finished while you were somewhere else. */
        fun tell(c: Context, it: Downloads.Item) {
            channel(c)
            val done = it.state == Downloads.State.DONE
            val open = (if (done) Downloads.openIntent(it) else null) ?: Intent(c, MainActivity::class.java).setAction(MainActivity.ACTION_DOWNLOADS)
            val n = Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mono).setAutoCancel(true)
                .setContentTitle(if (done) "Download finished" else "Download didn't finish").setContentText(if (it.hidden) "Private file" else it.name)
                .setContentIntent(PendingIntent.getActivity(c, it.id.toInt(), open, PendingIntent.FLAG_IMMUTABLE)).build()
            try { c.getSystemService(NotificationManager::class.java).notify(it.id.toInt(), n) } catch (_: Exception) { }
        }
    }
}
