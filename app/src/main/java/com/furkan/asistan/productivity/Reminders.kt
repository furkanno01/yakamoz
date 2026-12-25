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

/** repeat: Repeat.DAILY / WEEKDAYS / WEEKLY; boş = tek seferlik */
data class Reminder(val id: Int, val at: Long, val text: String, val repeat: String = "")

/** Asistanın kendi hatırlatıcıları: SharedPreferences + AlarmManager (tam zamanlı). Yeniden başlatmada yeniden kurulur. */
object Reminders {
    private const val PREFS = "asistan_reminders"
    private const val CHANNEL = "asistan_reminders"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(c: Context): List<Reminder> = runCatching {
        val a = JSONArray(prefs(c).getString("list", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Reminder(o.getInt("id"), o.getLong("at"), o.getString("text"), o.optString("repeat")) } }
    }.getOrDefault(emptyList()).sortedBy { it.at }

    private fun save(c: Context, list: List<Reminder>) {
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("id", it.id).put("at", it.at).put("text", it.text).put("repeat", it.repeat)) }
        prefs(c).edit().putString("list", a.toString()).apply()
    }

    @Synchronized
    fun add(c: Context, at: Long, text: String, repeat: String = ""): Reminder {
        val id = prefs(c).getInt("nextId", 1)
        prefs(c).edit().putInt("nextId", id + 1).apply()
        val r = Reminder(id, at, text, repeat)
        save(c, all(c) + r)
        schedule(c, r)
        return r
    }

    @Synchronized
    fun remove(c: Context, id: Int) {
        save(c, all(c).filterNot { it.id == id })
        c.getSystemService(AlarmManager::class.java).cancel(pending(c, id, ""))
    }

    /** Vakti geldi: tekrarlıysa bir sonrakine kur, değilse listeden düş */
    @Synchronized
    fun fired(c: Context, id: Int) {
        val r = all(c).firstOrNull { it.id == id } ?: return
        if (r.repeat.isEmpty()) { remove(c, id); return }
        val next = r.copy(at = Repeat.next(r.at, r.repeat, System.currentTimeMillis()))
        save(c, all(c).map { if (it.id == id) next else it })
        schedule(c, next)
    }

    /** Telefon açılınca / uygulama güncellenince. Kapalıyken kaçan hatırlatmalar bildirim olarak gösterilir. */
    @Synchronized
    fun rescheduleAll(c: Context) {
        val now = System.currentTimeMillis()
        val list = all(c)
        val missed = list.filter { it.at <= now - 60_000 }
        val keep = list.mapNotNull { r ->
            when {
                r.at > now - 60_000 -> r
                r.repeat.isNotEmpty() -> r.copy(at = Repeat.next(r.at, r.repeat, now))
                else -> null
            }
        }
        save(c, keep)
        keep.forEach { schedule(c, it) }
        missed.filter { now - it.at < 24 * 3_600_000L }.forEach {
            val hm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.forLanguageTag("tr-TR")).format(java.util.Date(it.at))
            notify(c, it.id, it.text, "Kaçırdığın hatırlatma ($hm)")
        }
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

    private fun snooze(c: Context, id: Int, text: String, minutes: Int) = PendingIntent.getBroadcast(
        c, 100_000 + id * 2 + (if (minutes > 10) 1 else 0),
        Intent(c, ReminderReceiver::class.java).setAction(ACTION_SNOOZE).putExtra("id", id).putExtra("text", text).putExtra("minutes", minutes),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    const val ACTION_SNOOZE = "com.yakamoz.app.SNOOZE"

    fun notify(c: Context, id: Int, text: String, title: String = "Hatırlatma") {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Hatırlatmalar", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(
            20_000 + id,
            Notification.Builder(c, CHANNEL)
                .setSmallIcon(com.furkan.asistan.R.drawable.ic_bell)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(open)
                .setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, "10 dk ertele", snooze(c, id, text, 10)).build())
                .addAction(Notification.Action.Builder(null, "1 saat ertele", snooze(c, id, text, 60)).build())
                .build()
        )
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        val text = intent.getStringExtra("text") ?: Reminders.all(context).firstOrNull { it.id == id }?.text ?: return
        if (intent.action == Reminders.ACTION_SNOOZE) {
            context.getSystemService(NotificationManager::class.java).cancel(20_000 + id)
            Reminders.add(context, System.currentTimeMillis() + intent.getIntExtra("minutes", 10) * 60_000L, text)
            return
        }
        Reminders.notify(context, id, text)
        Reminders.fired(context, id)
        // Kullanıcı o sırada Yakamoz'la konuşuyorsa üstüne konuşma; bildirim yeter
        if (com.furkan.asistan.AppContainer.busy) return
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
