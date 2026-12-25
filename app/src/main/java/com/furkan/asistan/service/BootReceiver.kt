package com.furkan.asistan.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.Notification
import com.furkan.asistan.settings.AppSettings

/**
 * Android 14+ BOOT_COMPLETED'dan mikrofon servisi başlatılamaz (ARCHITECTURE §6.2).
 * Bunun yerine "Asistanı başlat" bildirimi gösterilir; dokununca servis başlar (bildirim etkileşimi muafiyeti).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action !in ACTIONS) return
        // Alarmlar kilit açılmadan da kurulabilir (Direct Boot); diğer her şey kilit açılmasını bekler
        runCatching {
            val missed = com.furkan.asistan.alarm.Alarms.rescheduleAll(context, zoneChanged = action == Intent.ACTION_TIMEZONE_CHANGED || action == Intent.ACTION_TIME_CHANGED)
            com.furkan.asistan.alarm.SnoozeStore.rearm(context)
            com.furkan.asistan.alarm.AlarmReceiver.notifyMissed(context, missed)
        }.onFailure { android.util.Log.e("Asistan", "alarmlar yeniden kurulamadı", it) }
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        // Güncellemeden sonra da kurulu hatırlatmalar silinir; yeniden kur
        com.furkan.asistan.productivity.Reminders.rescheduleAll(context)
        if (!AppSettings(context).wakeEnabled) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Yakamoz başlatma", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getForegroundService(
            context, 3, Intent(context, AssistantService::class.java).setAction(AssistantService.ACTION_START),
            PendingIntent.FLAG_IMMUTABLE
        )
        nm.notify(
            43,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(com.furkan.asistan.R.drawable.ic_stat_asistan)
                .setContentTitle("Yakamoz'u başlat")
                .setContentText(if (intent.action == Intent.ACTION_BOOT_COMPLETED) "Telefon yeniden başladı. Uyandırma kelimesini açmak için dokun."
                    else "Yakamoz güncellendi. Uyandırma kelimesini açmak için dokun.")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
        )
    }

    companion object {
        private const val CHANNEL = "asistan_boot"
        private val ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)
    }
}
