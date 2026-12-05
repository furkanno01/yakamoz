package com.furkan.asistan.productivity

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.furkan.asistan.ui.MainActivity
import org.json.JSONArray
import org.json.JSONObject

data class Reminder(val id: Int, val at: Long, val text: String)

/** Asistanın kendi hatırlatıcıları: SharedPreferences + AlarmManager (tam zamanlı). Yeniden başlatmada yeniden kurulur. */
object Reminders {
    private const val PREFS = "asistan_reminders"
    private const val CHANNEL = "asistan_reminders"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(c: Context): List<Reminder> = runCatching {
        val a = JSONArray(prefs(c).getString("list", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Reminder(o.getInt("id"), o.getLong("at"), o.getString("text")) } }
    }.getOrDefault(emptyList()).sortedBy { it.at }

    private fun save(c: Context, list: List<Reminder>) {
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("id", it.id).put("at", it.at).put("text", it.text)) }
        prefs(c).edit().putString("list", a.toString()).apply()
    }

    fun add(c: Context, at: Long, text: String): Reminder {
        val id = prefs(c).getInt("nextId", 1)
        prefs(c).edit().putInt("nextId", id + 1).apply()
        val r = Reminder(id, at, text)
        save(c, all(c) + r)
        schedule(c, r)
        return r
    }

    fun remove(c: Context, id: Int) {
        save(c, all(c).filterNot { it.id == id })
        c.getSystemService(AlarmManager::class.java).cancel(pending(c, id, ""))
    }

    fun rescheduleAll(c: Context) {
        val now = System.currentTimeMillis()
        val (future, past) = all(c).partition { it.at > now - 60_000 }
        save(c, future)
        future.forEach { schedule(c, it) }
        past.size
    }

    private fun pending(c: Context, id: Int, text: String) = PendingIntent.getBroadcast(
        c, 10_000 + id,
        Intent(c, ReminderReceiver::class.java).putExtra("id", id).putExtra("text", text),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun schedule(c: Context, r: Reminder) {
        val am = c.getSystemService(AlarmManager::class.java)
        val show = PendingIntent.getActivity(c, 2, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        if (am.canScheduleExactAlarms()) am.setAlarmClock(AlarmManager.AlarmClockInfo(r.at, show), pending(c, r.id, r.text))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pending(c, r.id, r.text))
    }

    fun notify(c: Context, id: Int, text: String) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Hatırlatmalar", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(
            20_000 + id,
            Notification.Builder(c, CHANNEL)
                .setSmallIcon(com.furkan.asistan.R.drawable.ic_bell)
                .setContentTitle("Hatırlatma")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        val text = intent.getStringExtra("text") ?: Reminders.all(context).firstOrNull { it.id == id }?.text ?: return
        Reminders.notify(context, id, text)
        Reminders.remove(context, id)
        // Sesli okuma: TTS kısa süreli
        val pr = goAsync()
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        var tts: android.speech.tts.TextToSpeech? = null
        fun done() { if (finished.compareAndSet(false, true)) { runCatching { tts?.shutdown() }; pr.finish() } }
        // goAsync en fazla ~10 sn: TTS takılırsa yayını bekletme
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ done() }, 9000)
        tts = android.speech.tts.TextToSpeech(context.applicationContext) { st ->
            if (st == android.speech.tts.TextToSpeech.SUCCESS) {
                tts?.language = java.util.Locale.forLanguageTag("tr-TR")
                tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(u: String?) {}
                    override fun onDone(u: String?) = done()
                    @Deprecated("") override fun onError(u: String?) = done()
                })
                tts?.speak("Hatırlatma: $text", android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "r$id")
            } else done()
        }
    }
}
