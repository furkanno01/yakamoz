package com.furkan.asistan.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.furkan.asistan.launch.LaunchActions
import com.furkan.asistan.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow

/** Ertelenmiş alarm (en çok bir tane). Yeniden başlatmada kaybolmasın diye saklanır. */
object SnoozeStore {
    data class Snoozed(val at: Long, val hm: String, val label: String, val count: Int)
    val changes = MutableStateFlow(0)

    private fun prefs(c: Context) = c.createDeviceProtectedStorageContext().getSharedPreferences("yakamoz_snooze", Context.MODE_PRIVATE)

    fun current(c: Context): Snoozed? = prefs(c).let { p ->
        val at = p.getLong("at", 0L)
        if (at == 0L) null else Snoozed(at, p.getString("hm", "") ?: "", p.getString("label", "") ?: "", p.getInt("count", 0))
    }

    fun schedule(c: Context, at: Long, r: AlarmService.Ringing) {
        prefs(c).edit().putLong("at", at).putString("hm", r.hm).putString("label", r.label).putInt("count", r.snoozes).commit()
        arm(c, at); changes.value++
    }

    private fun arm(c: Context, at: Long) {
        val show = PendingIntent.getActivity(c, 40_000, Intent(c, MainActivity::class.java).setAction(LaunchActions.ALARMS), PendingIntent.FLAG_IMMUTABLE)
        c.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pending(c))
    }

    private fun pending(c: Context) = PendingIntent.getBroadcast(c, 39_999, Intent(c, SnoozeReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** true = ertelenmiş alarm vardı ve iptal edildi */
    fun cancel(c: Context): Boolean {
        val had = current(c) != null
        prefs(c).edit().clear().commit()
        c.getSystemService(AlarmManager::class.java).cancel(pending(c)); changes.value++
        return had
    }

    fun rearm(c: Context) { current(c)?.let { if (System.currentTimeMillis() - it.at < 30 * 60_000) arm(c, it.at) else cancel(c) } }
}

class SnoozeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val s = SnoozeStore.current(context) ?: return
        SnoozeStore.cancel(context)
        runCatching {
            ContextCompat.startForegroundService(context, Intent(context, AlarmService::class.java).setAction(AlarmService.RING)
                .putExtra("hm", s.hm).putExtra("label", s.label).putExtra("snoozes", s.count))
        }.onFailure { Log.e("Asistan", "ertelenen alarm başlatılamadı", it) }
    }
}
