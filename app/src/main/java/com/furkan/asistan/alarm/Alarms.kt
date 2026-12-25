package com.furkan.asistan.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.furkan.asistan.launch.LaunchActions
import com.furkan.asistan.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** at: tek seferlikte çalacağı an; tekrarlıda (days ≠ 0) bir sonraki çalma anı */
data class Alarm(val id: Int, val hour: Int, val minute: Int, val days: Int, val at: Long, val label: String, val enabled: Boolean = true) {
    val hm: String get() = AlarmTime.hm(hour, minute)
}

/**
 * Yakamoz'un KENDİ alarmları. Samsung Saat'e bağlı değildir; kurmak, kapatmak ve ertelemek için erişilebilirlik gerekmez.
 *
 * Kayıt "cihaz korumalı" alandadır: telefon gece kendiliğinden yeniden başlar ve kilidi henüz açılmamışsa bile
 * alarm okunup yeniden kurulabilsin (Direct Boot). Bu yüzden burada etiket dışında kişisel bilgi tutulmaz.
 */
object Alarms {
    private const val TAG = "Asistan"
    private const val REQ = 40_000

    /** Liste değiştikçe artar (ekranlar yenilensin) */
    val version = MutableStateFlow(0)

    private fun prefs(c: Context) = c.createDeviceProtectedStorageContext().getSharedPreferences("yakamoz_alarms", Context.MODE_PRIVATE)

    // ---- ayarlar (cihaz korumalı alanda, kilit açılmadan da okunur) ----
    /** "yakamoz" = kendi melodimiz, "phone" = telefonun varsayılan alarm sesi */
    fun sound(c: Context) = prefs(c).getString("sound", "yakamoz") ?: "yakamoz"
    fun setSound(c: Context, v: String) = prefs(c).edit().putString("sound", v).apply()
    fun gradual(c: Context) = prefs(c).getBoolean("gradual", true)
    fun setGradual(c: Context, v: Boolean) = prefs(c).edit().putBoolean("gradual", v).apply()
    fun briefing(c: Context) = prefs(c).getBoolean("briefing", false)
    fun setBriefing(c: Context, v: Boolean) = prefs(c).edit().putBoolean("briefing", v).apply()

    @Synchronized
    fun all(c: Context): List<Alarm> = runCatching {
        val a = JSONArray(prefs(c).getString("list", "[]"))
        List(a.length()) { i ->
            a.getJSONObject(i).let { o -> Alarm(o.getInt("id"), o.getInt("h"), o.getInt("m"), o.optInt("days"), o.getLong("at"), o.optString("label"), o.optBoolean("on", true)) }
        }
    }.getOrElse { Log.e(TAG, "alarm listesi okunamadı", it); emptyList() }.sortedWith(compareBy({ !it.enabled }, { it.at }))

    private fun save(c: Context, l: List<Alarm>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("h", it.hour).put("m", it.minute).put("days", it.days).put("at", it.at).put("label", it.label).put("on", it.enabled)) }
        prefs(c).edit().putString("list", a.toString()).commit() // alarm kaybolmasın: hemen diske
        version.value++
    }

    fun next(c: Context): Alarm? = all(c).firstOrNull { it.enabled }

    /** Aynı saatte aynı günlere kurulu alarm varsa ikincisi açılmaz, var olan etkinleştirilir. */
    @Synchronized
    fun add(c: Context, hour: Int, minute: Int, at: Long, days: Int = 0, label: String = ""): Alarm {
        val list = all(c)
        val same = list.firstOrNull { it.hour == hour && it.minute == minute && it.days == days && (days != 0 || kotlin.math.abs(it.at - at) < 60_000) }
        if (same != null) {
            val a = same.copy(enabled = true, at = at, label = label.ifBlank { same.label })
            put(c, a); return a
        }
        val id = prefs(c).getInt("nextId", 1)
        prefs(c).edit().putInt("nextId", id + 1).commit()
        return Alarm(id, hour, minute, days, at, label).also { put(c, it) }
    }

    /** Ekler ya da değiştirir ve zamanlar (geri alma da bunu kullanır) */
    @Synchronized
    fun put(c: Context, a: Alarm) {
        save(c, all(c).filterNot { it.id == a.id } + a)
        if (a.enabled) schedule(c, a) else unschedule(c, a.id)
    }

    @Synchronized
    fun delete(c: Context, id: Int) { save(c, all(c).filterNot { it.id == id }); unschedule(c, id) }

    /** Kapat: tekrarlı alarm listede kapalı kalır, tek seferlik silinir */
    fun cancel(c: Context, a: Alarm) { if (a.days == 0) delete(c, a.id) else put(c, a.copy(enabled = false)) }

    fun setEnabled(c: Context, a: Alarm, on: Boolean) = put(c, a.copy(enabled = on, at = if (on) upcoming(a) else a.at))

    private fun upcoming(a: Alarm, now: Long = System.currentTimeMillis()) =
        if (a.days != 0) AlarmTime.next(a.hour, a.minute, a.days, now) else if (a.at > now) a.at else AlarmTime.once(a.hour, a.minute, null, now)

    /** Çaldı: tekrarlıysa sıradakine kur, değilse listeden düş */
    @Synchronized
    fun fired(c: Context, id: Int) {
        val a = all(c).firstOrNull { it.id == id } ?: return
        if (a.days == 0) delete(c, id) else put(c, a.copy(at = upcoming(a)))
    }

    /**
     * Açılış, güncelleme, saat/saat dilimi değişimi: hepsini yeniden kur.
     * Kaçan alarmlar döner; 10 dakikadan yeni kaçan hemen çalar (telefon tam o sırada yeniden başlıyorsa).
     */
    @Synchronized
    fun rescheduleAll(c: Context, zoneChanged: Boolean = false): List<Alarm> {
        val now = System.currentTimeMillis()
        val missed = mutableListOf<Alarm>()
        val out = all(c).mapNotNull { a ->
            when {
                !a.enabled -> a
                a.at <= now && now - a.at < 10 * 60_000 && !zoneChanged -> a // schedule geçmiş zamanı hemen çaldırır
                a.at <= now && a.days == 0 -> { missed += a; null }
                a.days != 0 -> { if (a.at <= now) missed += a; a.copy(at = upcoming(a, now)) }
                zoneChanged -> a.copy(at = Calendar.getInstance().apply { // aynı gün, aynı yerel saat
                    timeInMillis = a.at; set(Calendar.HOUR_OF_DAY, a.hour); set(Calendar.MINUTE, a.minute)
                }.timeInMillis.let { if (it > now) it else AlarmTime.once(a.hour, a.minute, null, now) })
                else -> a
            }
        }
        save(c, out)
        out.filter { it.enabled }.forEach { schedule(c, it) }
        return if (zoneChanged) emptyList() else missed
    }

    private fun fire(c: Context, id: Int) = PendingIntent.getBroadcast(
        c, REQ + id, Intent(c, AlarmReceiver::class.java).setAction(AlarmReceiver.FIRE).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** setAlarmClock: Doze'da bile tam vaktinde çalışır, durum çubuğunda alarm simgesi çıkar */
    private fun schedule(c: Context, a: Alarm) {
        val show = PendingIntent.getActivity(c, REQ, Intent(c, MainActivity::class.java).setAction(LaunchActions.ALARMS), PendingIntent.FLAG_IMMUTABLE)
        c.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(a.at, show), fire(c, a.id))
        Log.i(TAG, "alarm zamanlandı: ${a.hm} (${AlarmTime.inText(a.at, System.currentTimeMillis())})")
    }

    private fun unschedule(c: Context, id: Int) = c.getSystemService(AlarmManager::class.java).cancel(fire(c, id))
}
