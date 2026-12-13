package com.eggbert.worldwideegg

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** "Remind me about this tab": a notification at the time you pick that reopens the page. */
object Reminders {
    data class Reminder(val id: Int, val url: String, val title: String, val at: Long, val missed: Boolean = false)

    private const val CHANNEL = "reminders"
    private const val ACT_FIRE = "com.eggbert.worldwideegg.REMIND"
    private const val ACT_SNOOZE = "com.eggbert.worldwideegg.REMIND_SNOOZE"

    private fun file(c: Context) = File(c.filesDir, "reminders.json")

    @Synchronized fun all(c: Context): MutableList<Reminder> = try {
        val a = JSONArray(file(c).readText())
        MutableList(a.length()) { i -> a.getJSONObject(i).let { Reminder(it.getInt("id"), it.getString("u"), it.optString("t"), it.getLong("at"), it.optBoolean("missed")) } }
    } catch (_: Exception) { mutableListOf() }

    @Synchronized private fun save(c: Context, list: List<Reminder>) {
        val a = JSONArray()
        list.sortedBy { it.at }.forEach { a.put(JSONObject().put("id", it.id).put("u", it.url).put("t", it.title).put("at", it.at).put("missed", it.missed)) }
        try { Io.writeNow(file(c), a.toString()) } catch (_: Exception) { }
    }

    @Synchronized fun add(c: Context, url: String, title: String, at: Long) {
        val list = all(c)
        var id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
        while (list.any { it.id == id }) id = (id + 1) % Int.MAX_VALUE
        val r = Reminder(id, url, title, at)
        list += r; save(c, list); schedule(c, r)
    }

    @Synchronized fun cancel(c: Context, id: Int) {
        val list = all(c)
        list.firstOrNull { it.id == id }?.let { c.getSystemService(AlarmManager::class.java).cancel(alarm(c, it)) }
        save(c, list.filter { it.id != id })
    }

    /** After a restart, set every alarm again (and fire any that were missed). */
    @Synchronized fun rescheduleAll(c: Context) = all(c).forEach { schedule(c, it) }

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

    fun notificationsOn(c: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return false
        val nm = c.getSystemService(NotificationManager::class.java)
        return nm.areNotificationsEnabled() && nm.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    @Synchronized internal fun fire(c: Context, id: Int) {
        val list = all(c)
        val r = list.firstOrNull { it.id == id } ?: return
        val delivered = notificationsOn(c) && post(c, r)
        if (delivered) save(c, list.filter { it.id != id })
        else if (!r.missed) save(c, list.map { if (it.id == id) it.copy(missed = true) else it })
    }

    private fun post(c: Context, r: Reminder): Boolean = try {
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
            .setContentTitle(r.title.ifBlank { host(r.url) })
            .setContentText("Tap to open · " + host(r.url))
            .setContentIntent(open).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_mono), "Snooze 1 hour", snooze).build())
            .build()
        nm.notify(r.id, n)
        notificationsOn(c)
    } catch (_: SecurityException) { false }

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
