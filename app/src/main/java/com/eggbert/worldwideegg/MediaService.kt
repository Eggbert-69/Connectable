package com.eggbert.worldwideegg

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.MediaSession

/**
 * Keeps audio and video playing when you leave Connectable or turn the screen off.
 * Shows a small "now playing" notification with play/pause and stop.
 */
class MediaService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val page = current ?: run { stopSelf(); return START_NOT_STICKY }
        when (intent?.action) {
            ACT_TOGGLE -> if (playing) page.media.pause() else page.media.play()
            ACT_STOP -> { current = null; page.media.pause(); stopSelf(); return START_NOT_STICKY }
        }
        val n = build(this, page)
        try {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Connectable:media").apply { setReferenceCounted(false) }
        }
        if (playing) wake?.acquire(3 * 60 * 60 * 1000L) else wake?.takeIf { it.isHeld }?.release()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wake?.takeIf { it.isHeld }?.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val ID = 7301
        private const val CHANNEL = "playing"
        private const val ACT_TOGGLE = "com.eggbert.worldwideegg.MEDIA_TOGGLE"
        private const val ACT_STOP = "com.eggbert.worldwideegg.MEDIA_STOP"

        private data class Page(val session: GeckoSession, val media: MediaSession, val title: String, val site: String)
        private var current: Page? = null
        private var playing = false

        fun play(c: Context, s: GeckoSession, ms: MediaSession, t: Tab) {
            current = if (t.private) Page(s, ms, "Private media", "")
                else Page(s, ms, t.title.ifBlank { host(t.url) }, host(t.url))
            playing = true
            update(c)
        }

        fun pause(c: Context, ms: MediaSession) {
            if (current?.media !== ms) return
            playing = false; update(c)
        }

        fun stop(c: Context, ms: MediaSession) { if (current?.media === ms) stop(c) }
        fun close(c: Context, s: GeckoSession) { if (current?.session === s) stop(c) }

        private fun update(c: Context) {
            val i = Intent(c, MediaService::class.java)
            try { c.startForegroundService(i) } catch (_: Exception) { }
        }

        private fun stop(c: Context) {
            current = null
            playing = false
            c.stopService(Intent(c, MediaService::class.java))
        }

        private fun build(c: Context, page: Page): Notification {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Playing in the background", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Keeps videos and music going when you leave Connectable"
                    setShowBadge(false)
                })
            }
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            val toggle = PendingIntent.getService(c, 1, Intent(c, MediaService::class.java).setAction(ACT_TOGGLE), flags)
            val stop = PendingIntent.getService(c, 2, Intent(c, MediaService::class.java).setAction(ACT_STOP), flags)
            val icon = android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_mono)
            return Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_mono)
                .setContentTitle(page.title.ifBlank { "Playing" })
                .setContentText((if (playing) "Playing" else "Paused") + if (page.site.isBlank()) "" else " · ${page.site}")
                .setContentIntent(open)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .addAction(Notification.Action.Builder(icon, if (playing) "Pause" else "Play", toggle).build())
                .addAction(Notification.Action.Builder(icon, "Stop", stop).build())
                .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1))
                .build()
        }
    }
}
