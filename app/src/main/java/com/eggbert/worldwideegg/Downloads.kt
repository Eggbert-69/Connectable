package com.eggbert.worldwideegg

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.widget.Toast
import org.mozilla.geckoview.WebResponse

/** Saves files the page hands us into the phone's Downloads folder. */
object Downloads {

    private val main = Handler(Looper.getMainLooper())

    /** Told when a file has landed, with a way to open it. */
    var onSaved: ((name: String, open: android.content.Intent) -> Unit)? = null

    fun save(c: Context, r: WebResponse) {
        val headers = r.headers
        val disp = headers.entries.firstOrNull { it.key.equals("content-disposition", true) }?.value
        val type = headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value?.substringBefore(';')?.trim()
        val name = URLUtil.guessFileName(r.uri, disp, type).ifBlank { "download" }
        val body = r.body ?: run { toast(c, "Couldn't download $name"); return }
        toast(c, "Downloading $name…")
        Thread {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, type ?: MimeTypeMap.getSingleton()
                        .getMimeTypeFromExtension(name.substringAfterLast('.', "")) ?: "application/octet-stream")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = c.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw Exception("no uri")
                resolver.openOutputStream(uri)?.use { out -> body.use { it.copyTo(out, 64 * 1024) } }
                values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                val done = onSaved
                val kind = resolver.getType(uri) ?: type ?: "*/*"
                if (done == null) toast(c, "Saved $name to Downloads")
                else main.post { done(name, android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, kind).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            } catch (e: Exception) {
                toast(c, "Download failed: ${e.message}")
            }
        }.start()
    }

    /** Plain URL download (images from the long-press menu). */
    fun url(c: Context, url: String) {
        try {
            val name = URLUtil.guessFileName(url, null, null)
            val req = DownloadManager.Request(Uri.parse(url))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            c.getSystemService(DownloadManager::class.java).enqueue(req)
            toast(c, "Downloading $name…")
        } catch (e: Exception) { toast(c, "Couldn't download that") }
    }

    private fun toast(c: Context, s: String) = main.post { Toast.makeText(c, s, Toast.LENGTH_SHORT).show() }
}
