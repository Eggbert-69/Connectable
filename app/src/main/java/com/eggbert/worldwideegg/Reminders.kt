package com.eggbert.worldwideegg

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** "Remind me about this tab": a notification at the time you pick that reopens the page. */
object Reminders {
    data class Reminder(val id: Int, val url: String, val title: String, val at: Long)

    private const val CHANNEL = "reminders"
    private const val ACT_FIRE = "com.eggbert.worldwideegg.REMIND"
    private const val ACT_SNOOZE = "com.eggbert.worldwideegg.REMIND_SNOOZE"

    private fun file(c: Context) = File(c.filesDir, "reminders.json")

    @Synchronized fun all(c: Context): MutableList<Reminder> = try {
        val a = JSONArray(file(c).readText())
        MutableList(a.length()) { i -> a.getJSONObject(i).let { Reminder(it.getInt("id"), it.getString("u"), it.optString("t"), it.getLong("at")) } }
    } catch (_: Exception) { mutableListOf() }

    @Synchronized private fun save(c: Context, list: List<Reminder>) {
        val a = JSONArray()
        list.sortedBy { it.at }.forEach { a.put(JSONObject().put("id", it.id).put("u", it.url).put("t", it.title).put("at", it.at)) }
        try { file(c).writeText(a.toString()) } catch (_: Exception) { }
    }

    fun add(c: Context, url: String, title: String, at: Long) {
        val list = all(c)
        val r = Reminder((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), url, title, at)
        list += r; save(c, list); schedule(c, r)
    }

    fun cancel(c: Context, id: Int) {
        val list = all(c)
        list.firstOrNull { it.id == id }?.let { c.getSystemService(AlarmManager::class.java).cancel(alarm(c, it)) }
        save(c, list.filter { it.id != id })
    }

    /** After a restart, set every alarm again (and fire any that were missed). */
    fun rescheduleAll(c: Context) = all(c).forEach { schedule(c, it) }

    private fun alarm(c: Context, r: Reminder) = PendingIntent.getBroadcast(c, r.id,
        Intent(c, ReminderReceiver::class.java).setAction(ACT_FIRE).putExtra("id", r.id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun schedule(c: Context, r: Reminder) {
        val am = c.getSystemService(AlarmManager::class.java)
        val at = maxOf(r.at, System.currentTimeMillis() + 2000)
        try {
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(c, r))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(c, r))
        } catch (_: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(c, r)) }
    }

    internal fun fire(c: Context, id: Int) {
        val r = all(c).firstOrNull { it.id == id } ?: return
        save(c, all(c).filter { it.id != id })
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Tab reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders you set on pages in Connectable"
            })
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(c, r.id,
            Intent(c, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(r.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        val snooze = PendingIntent.getBroadcast(c, r.id + 1,
            Intent(c, ReminderReceiver::class.java).setAction(ACT_SNOOZE).putExtra("u", r.url).putExtra("t", r.title).putExtra("nid", r.id), flags)
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_mono)
            .setContentTitle("⏰ " + r.title.ifBlank { host(r.url) })
            .setContentText("Tap to open · " + host(r.url))
            .setContentIntent(open).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_mono), "Snooze 1 hour", snooze).build())
            .build()
        try { nm.notify(r.id, n) } catch (_: SecurityException) { }
    }

    internal fun snooze(c: Context, url: String, title: String, nid: Int) {
        c.getSystemService(NotificationManager::class.java).cancel(nid)
        add(c, url, title, System.currentTimeMillis() + 60 * 60 * 1000L)
    }

    const val FIRE = ACT_FIRE
    const val SNOOZE = ACT_SNOOZE
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            Reminders.FIRE -> Reminders.fire(c, i.getIntExtra("id", -1))
            Reminders.SNOOZE -> Reminders.snooze(c, i.getStringExtra("u") ?: return, i.getStringExtra("t") ?: "", i.getIntExtra("nid", 0))
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Reminders.rescheduleAll(c)
        }
    }
}
