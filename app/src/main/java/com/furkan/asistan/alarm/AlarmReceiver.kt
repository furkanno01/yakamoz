package com.furkan.asistan.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.furkan.asistan.R

/** Alarm vakti. Kilit hiç açılmamışken de çalışır (directBootAware). */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != FIRE) return
        val id = intent.getIntExtra("id", -1)
        val a = Alarms.all(context).firstOrNull { it.id == id } ?: return
        Log.i("Asistan", "alarm vakti: ${a.hm}")
        Alarms.fired(context, id)
        val ring = Intent(context, AlarmService::class.java).setAction(AlarmService.RING)
            .putExtra("hm", a.hm).putExtra("label", a.label).putExtra("snoozes", 0)
        runCatching { ContextCompat.startForegroundService(context, ring) }.onFailure {
            // Beklenmez (tam zamanlı alarm muaftır); yine de sessiz kalma: sistemin kendi sesiyle bildirim
            Log.e("Asistan", "alarm servisi başlatılamadı", it)
            fallback(context, a)
        }
    }

    private fun fallback(c: Context, a: Alarm) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("yakamoz_alarm_yedek", "Alarm (yedek)", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM),
                android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build())
            enableVibration(true)
        })
        val open = PendingIntent.getActivity(c, 71, Intent(c, com.furkan.asistan.ui.MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(7100 + a.id, Notification.Builder(c, "yakamoz_alarm_yedek").setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle("Alarm ${a.hm}").setContentText(a.label).setCategory(Notification.CATEGORY_ALARM)
            .setFullScreenIntent(open, true).setAutoCancel(true).build().apply { flags = flags or Notification.FLAG_INSISTENT })
    }

    companion object {
        const val FIRE = "com.yakamoz.app.ALARM_FIRE"

        fun notifyMissed(c: Context, list: List<Alarm>) {
            if (list.isEmpty()) return
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("yakamoz_alarm_kacan", "Kaçan alarmlar", NotificationManager.IMPORTANCE_DEFAULT))
            nm.notify(7000, Notification.Builder(c, "yakamoz_alarm_kacan").setSmallIcon(R.drawable.ic_alarm)
                .setContentTitle("Kaçan alarm").setContentText(list.joinToString(", ") { it.hm + (if (it.label.isBlank()) "" else " ${it.label}") })
                .setAutoCancel(true).build())
        }
    }
}
