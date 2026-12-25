package com.furkan.asistan.tools

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.util.Log
import com.furkan.asistan.alarm.AlarmService
import com.furkan.asistan.alarm.AlarmTime
import com.furkan.asistan.alarm.Alarms
import com.furkan.asistan.alarm.SnoozeStore
import com.furkan.asistan.integration.AssistantAccessibilityService
import com.furkan.asistan.integration.NotificationReader
import com.furkan.asistan.memory.MemoryStore
import com.furkan.asistan.nlu.TurkishText
import java.util.Calendar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Araçları gerçekten çalıştıran sınıf. Her çağrı ToolResult döndürür; başarısızlık gizlenmez.
 * Aktivite başlatan araçlar uygulama ön plandayken çağrılmalıdır (MVP: ana ekran açık).
 */
class ToolExecutor(private val context: Context) {

    private val tr = Locale.forLanguageTag("tr-TR")
    val memory = MemoryStore(context)

    /** Assistant tarafından bağlanır (GeminiClient.webAnswer). */
    @Volatile var webSearch: ((String) -> String)? = null
    private val lists = com.furkan.asistan.productivity.ListStore(context)
    /** Kullanıcının şehri (AppSettings'ten bağlanır) */
    var homeCity: () -> String = { "" }
    var saveHomeCity: (String) -> Unit = {}

    /** true: alarmları Yakamoz kendisi çalar */
    var ownAlarms: () -> Boolean = { true }

    /** Son işlemi geri alan adım; başka bir işlem yapılınca yenilenir ya da düşer. Dönen metin söylenir. */
    @Volatile private var undo: (() -> String)? = null
    private val alarmPrefs = context.getSharedPreferences("asistan_alarms", Context.MODE_PRIVATE)
    private val calendar = com.furkan.asistan.productivity.CalendarHelper(context)

    fun execute(call: ToolCall): ToolResult {
        ToolCatalog.validate(call)?.let { return ToolResult(false, it) }
        if (call.name != "undo_last" && call.name !in ToolPolicy.READ_ONLY) undo = null
        return try {
            when (call.name) {
                "undo_last" -> undo?.let { u -> undo = null; ToolResult(true, u()) } ?: ToolResult(false, "Geri alabileceğim bir işlem yok.")
                "call_contact" -> callContact(call.str("contact_name"))
                "set_volume" -> setVolume(call.str("action"), call.int("level"))
                "toggle_flashlight" -> flashlight(call.bool("on") ?: true)
                "set_brightness" -> brightness(call.int("level") ?: 50)
                "set_alarm" -> alarm(call.int("hour"), call.int("minute") ?: 0, call.str("label"), call.str("day"), call.str("repeat"), call.int("in_minutes"))
                "start_timer" -> timer(call.int("seconds")!!)
                "cancel_alarm" -> if (call.args["all"]?.toString() == "true") cancelAllAlarms() else cancelAlarm(call.int("hour"), call.int("minute"))
                "snooze_alarm" -> snoozeAlarm(call.int("minutes") ?: 10)
                "show_alarms" -> showAlarms()
                "cancel_timer" -> { start(Intent(AlarmClock.ACTION_DISMISS_TIMER)); ToolResult(true, "Zamanlayıcıyı iptal ettim.") }
                "open_app" -> openApp(call.str("app_name")!!)
                "get_battery" -> battery()
                "get_time" -> time()
                "open_settings_panel" -> panel(call.str("panel") ?: "wifi")
                "read_messages" -> readMessages(call.str("from"), call.str("app"))
                "summarize_notifications" -> if (!com.furkan.asistan.integration.NotificationReader.isEnabled(context))
                    ToolResult(false, "Bildirimleri görebilmem için bildirim erişimi izni gerekiyor; Ayarlar → İzinler'den açabilirsin.", ToolResult.Code.NEEDS_PERMISSION)
                    else ToolResult(true, com.furkan.asistan.integration.NotificationReader.run { summarize(notesForSummary()) })
                "media_control" -> mediaControl(call.str("action") ?: "play")
                "play_music" -> playMusic(call.str("query"))
                "search_youtube" -> searchYoutube(call.str("query")!!)
                "start_navigation" -> navigate(call.str("destination")!!)
                "set_contact_alias" -> setAlias(call.str("alias")!!, call.str("contact_name")!!)
                "set_place" -> setPlace(call.str("name")!!, call.str("address")!!)
                "set_reminder" -> setReminder(call.str("text") ?: "hatırlatma", call.str("at"), call.int("in_minutes"), com.furkan.asistan.productivity.Repeat.clean(call.str("repeat")))
                "list_reminders" -> listReminders()
                "cancel_reminder" -> cancelReminder(call.str("text"))
                "add_to_list" -> addToList(call.str("list"), call.str("items")!!)
                "read_list" -> readList(call.str("list"))
                "remove_from_list" -> lists.remove(call.str("list")!!, call.str("item")!!)
                    ?.also { gone -> val k = lists.key(call.str("list")); undo = { lists.add(k, listOf(gone)); "$gone $k listesine geri eklendi." } }
                    ?.let { ToolResult(true, "$it ${lists.key(call.str("list"))} listesinden silindi.") }
                    ?: ToolResult(false, "${call.str("item")} listede yok.")
                "add_note" -> { val n = lists.add("notlar", listOf(call.str("text")!!)); undo = { n.forEach { lists.removeExact("notlar", it) }; "Son notu sildim." }; ToolResult(true, "Not aldım.") }
                "read_notes" -> readList("notlar")
                "read_calendar" -> readCalendar(call.str("date"))
                "add_calendar_event" -> addEvent(call.str("title")!!, call.str("start")!!, call.int("duration_minutes") ?: 60)
                "get_weather" -> weather(call.str("city") ?: memory.resolvePlace("şehir") ?: homeCity(), call.int("day_offset") ?: 0)
                "get_news" -> ToolResult(true, com.furkan.asistan.productivity.WebInfo.news(call.str("topic")))
                "web_search" -> webSearch?.let { ws -> ToolResult(true, ws(call.str("query")!!)) }
                    ?: ToolResult(false, "Web araması şu an kullanılamıyor.")
                "remember_fact" -> if (memory.addFact(call.str("fact")!!)) {
                    val f = call.str("fact")!!.trim().removeSuffix("."); undo = { memory.removeFact(f); "Tamam, unuttum." }
                    ToolResult(true, "Tamam, aklımda.") } else ToolResult(true, "Bunu zaten biliyorum.")
                "forget_fact" -> memory.forgetFacts(call.str("topic")!!).let {
                    if (it.isNotEmpty()) undo = { it.forEach { f -> memory.addFact(f) }; "Yeniden hatırlıyorum." }
                    if (it.isEmpty()) ToolResult(false, "${call.str("topic")} ile ilgili kayıtlı bilgi yok.") else ToolResult(true, "Unuttum: ${it.joinToString("; ")}.")
                }
                "list_memory" -> listMemory()
                "create_routine" -> {
                    val steps = call.str("steps")!!.split(';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                    if (steps.isEmpty()) ToolResult(false, "Rutinde hangi komutlar olsun?")
                    else { memory.setRoutine(call.str("trigger")!!, steps)
                        ToolResult(true, "\"${call.str("trigger")}\" dediğinde şunları yapacağım: ${steps.joinToString(", ")}.") }
                }
                "delete_routine" -> { val t = call.str("trigger")!!; val old = memory.stepsOf(t); if (memory.removeRoutine(t)) {
                    if (old != null) undo = { memory.setRoutine(t, old); "Rutin geri geldi." }
                    ToolResult(true, "Rutini sildim.") } else ToolResult(false, "Böyle bir rutin yok.") }
                "send_whatsapp_message", "reply_message", "clear_list" -> ToolResult(false, "Bu işlem onay gerektirir.")
                else -> ToolResult(false, "Bu işlemi henüz yapamıyorum.")
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "izin hatası: ${call.name}", e)
            val which = when {
                call.name.contains("calendar") -> "Takvim"
                call.name == "call_contact" -> "Kişiler veya arama"
                call.name.contains("message") || call.name.contains("whatsapp") -> "Kişiler"
                else -> null
            }
            ToolResult(false, if (which != null) "$which izni verilmemiş. Uygulamayı açınca izni isteyeceğim, ya da uygulama ayarlarından açabilirsin."
                else "Bunun için gerekli izin verilmemiş.")
        } catch (e: com.furkan.asistan.gemini.GeminiClient.GeminiException) {
            // Kota/yoğunluk gibi durumlarda dürüst Türkçe açıklama (ör. "Tüm modellerde kota doldu…")
            Log.w(TAG, "araç ${call.name}: ${e.message}")
            ToolResult(false, if (call.name == "web_search") "İnternette arayamadım: ${e.message}" else (e.message ?: "Bunu yaparken bir sorun oldu."))
        } catch (e: Exception) {
            Log.e(TAG, "araç hatası: ${call.name}", e)
            ToolResult(false, "Bunu yaparken bir sorun oldu.")
        }
    }

    /** RiskLevel.CONFIRM araçlar: önce doğrula ve onay sorusunu hazırla; çalıştırma "evet"ten sonra. */
    fun prepare(call: ToolCall): Prepared {
        ToolCatalog.validate(call)?.let { return Prepared.Fail(ToolResult(false, it)) }
        return try {
            when (call.name) {
                "send_whatsapp_message" -> prepareWhatsApp(call.str("contact_name")!!, call.str("message")!!)
                "reply_message" -> prepareReply(call.str("to"), call.str("message")!!)
                "clear_list" -> {
                    val k = lists.key(call.str("list")); val n = lists.items(k).size
                    if (n == 0) Prepared.Fail(ToolResult(false, "$k listesi zaten boş."))
                    else Prepared.Ready("$k listesindeki $n öğenin hepsini sileyim mi?") {
                        val old = lists.items(k); lists.clear(k)
                        undo = { lists.add(k, old); "$k listesi geri geldi, ${old.size} öğe var." }
                        ToolResult(true, "$k listesini temizledim. Yanlışlıksa \"geri al\" diyebilirsin.")
                    }
                }
                else -> Prepared.Fail(ToolResult(false, "Bu işlem için onay akışı yok."))
            }
        } catch (e: SecurityException) {
            Prepared.Fail(ToolResult(false, "Bunun için gerekli izin verilmemiş."))
        } catch (e: Exception) {
            Log.e(TAG, "hazırlama hatası: ${call.name}", e)
            Prepared.Fail(ToolResult(false, "Bunu hazırlarken bir sorun oldu."))
        }
    }

    /**
     * Politika gereği (ToolPolicy, REVIEW P0-6) onay istenen SAFE araçlar: önce soru, "evet"ten sonra execute().
     * CONFIRM araçlar kendi prepare() akışından geçer.
     */
    fun prepareGeneric(call: ToolCall): Prepared {
        ToolCatalog.validate(call)?.let { return Prepared.Fail(ToolResult(false, it)) }
        if (ToolCatalog.get(call.name)?.risk == RiskLevel.CONFIRM) return prepare(call)
        val label = ToolCatalog.get(call.name)?.description?.removeSuffix(".")
        return Prepared.Ready(ToolPolicy.describe(call, label)) { execute(call) }
    }

    // ---------- arama ----------

    /** number: aramada kullanılacak; mobile: WhatsApp için cep numarası (yoksa number) */
    data class Contact(val name: String, val number: String, val mobile: String = number)

    private class Row(val name: String, val folded: String, val number: String, val mobileType: Boolean, val primary: Boolean)
    @Volatile private var contactCache: Pair<Long, List<Row>>? = null

    /** Rehber bir komut içinde 2-4 kez taranıyordu; bir dakika bellekte tutulur. */
    private fun contactRows(): List<Row> {
        contactCache?.let { (t, l) -> if (System.currentTimeMillis() - t < 60_000) return l }
        val out = ArrayList<Row>()
        val p = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        context.contentResolver.query(
            p, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val number = c.getString(1) ?: continue
                out += Row(name, TurkishText.foldForMatch(name), number, c.getInt(2) == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, c.getInt(3) != 0)
            }
        }
        contactCache = System.currentTimeMillis() to out
        return out
    }

    /** Aynı kişinin birden çok numarası varsa: varsayılan işaretli → cep → ilk. WhatsApp'a hep cep numarası gider. */
    private fun toContacts(rows: List<Row>): List<Contact> = rows.groupBy { it.name }.map { (name, rs) ->
        val mobile = rs.firstOrNull { isMobile(it.number) } ?: rs.firstOrNull { it.mobileType }
        val best = rs.firstOrNull { it.primary } ?: mobile ?: rs.first()
        Contact(name, best.number, (mobile ?: best).number)
    }

    private fun isMobile(raw: String) = waNumber(raw).let { it.length == 12 && it.startsWith("905") }

    fun findContacts(query: String): List<Contact> {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("READ_CONTACTS")
        }
        val aliased = memory.resolveAlias(query)
        val keys = listOf(TurkishText.foldForMatch(aliased ?: query), TurkishText.foldForMatch(aliased ?: TurkishText.stripCaseSuffix(query)))
            .filter { it.isNotBlank() }.distinct()
        val all = contactRows()
        for (key in keys) all.filter { it.folded == key }.takeIf { it.isNotEmpty() }?.let { return toContacts(it) }
        for (key in keys) all.filter { it.folded.startsWith("$key ") || it.folded.split(' ').any { part -> part == key } }
            .takeIf { it.isNotEmpty() }?.let { return toContacts(it) }
        return emptyList()
    }

    /** "Hangisi?" cevabı: ekranda düğme, sesle "ikincisi" ya da soyadı */
    private fun ambiguous(found: List<Contact>, ask: String): ToolResult {
        val names = found.take(5).map { it.name }
        val more = if (found.size > 5) " ve ${found.size - 5} kişi daha" else ""
        return ToolResult(false, "Birden fazla kişi var: ${names.joinToString(", ")}$more. $ask", choices = names)
    }

    private fun callContact(name: String?): ToolResult {
        if (name.isNullOrBlank()) return ToolResult(false, "Kimi arayayım?")
        val found = findContacts(name)
        return when {
            found.isEmpty() -> ToolResult(false, "Rehberde $name adında birini bulamadım.", ToolResult.Code.NOT_FOUND)
            found.size > 1 -> ambiguous(found, "Hangisini arayayım?")
            else -> {
                val c = found.first()
                val canCall = context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
                val intent = Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(c.number)}"))
                start(intent)
                ToolResult(true, if (canCall) "${c.name} aranıyor." else "${c.name} için arama ekranını açtım.")
            }
        }
    }

    // ---------- ses / fener / parlaklık ----------

    private fun setVolume(action: String?, level: Int?): ToolResult {
        val am = context.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(stream)
        val cur = am.getStreamVolume(stream)
        val step = (max * 0.15).roundToInt().coerceAtLeast(1)
        val (target, msg) = when (action) {
            "up" -> (cur + step).coerceAtMost(max) to "Ses yükseltildi."
            "down" -> (cur - step).coerceAtLeast(0) to "Ses azaltıldı."
            "mute" -> 0 to "Ses kapatıldı."
            "max" -> max to "Ses en yüksek seviyede."
            "set" -> ((level ?: 50).coerceIn(0, 100) * max / 100.0).roundToInt() to "Ses yüzde ${level ?: 50} yapıldı."
            else -> return ToolResult(false, "Sesi nasıl ayarlayacağımı anlamadım.")
        }
        undo = { am.setStreamVolume(stream, cur, AudioManager.FLAG_SHOW_UI); "Ses eski seviyesinde." }
        am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
        return ToolResult(true, msg)
    }

    private fun flashlight(on: Boolean): ToolResult {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return ToolResult(false, "Fener bulunamadı.")
        cm.setTorchMode(id, on)
        return ToolResult(true, if (on) "Fener açıldı." else "Fener kapatıldı.")
    }

    private fun brightness(level: Int): ToolResult {
        if (!Settings.System.canWrite(context)) {
            start(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")))
            return ToolResult(false, "Parlaklığı değiştirmem için açılan ekranda izin vermen gerekiyor.")
        }
        val cr = context.contentResolver
        val oldMode = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
        val oldLevel = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
        undo = {
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, oldLevel)
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, oldMode); "Parlaklık eski haline döndü."
        }
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (level.coerceIn(0, 100) * 255 / 100).coerceAtLeast(1))
        return ToolResult(true, "Parlaklık yüzde $level yapıldı.")
    }

    // ---------- alarm / zamanlayıcı ----------

    /** Yakamoz'un kendi alarmı (erişilebilirlik gerekmez). Ayarlardan istenirse telefonun Saat uygulamasına kurulur. */
    private fun alarm(hour: Int?, minute: Int, label: String?, day: String?, repeat: String?, inMinutes: Int?): ToolResult {
        val now = System.currentTimeMillis()
        val rel = inMinutes?.takeIf { it in 1..7 * 1440 }?.let { now + it * 60_000L }
        val h: Int; val m: Int
        if (rel != null) Calendar.getInstance().apply { timeInMillis = rel }.let { h = it.get(Calendar.HOUR_OF_DAY); m = it.get(Calendar.MINUTE) }
        else { h = hour ?: return ToolResult(false, "Saat kaça kurayım?"); m = minute }
        if (h !in 0..23 || m !in 0..59) return ToolResult(false, "Geçerli bir saat söylemedin.")
        if (!ownAlarms()) return clockAlarm(h, m, label, day, repeat)

        val days = if (rel != null) 0 else AlarmTime.mask(repeat, day, AlarmTime.once(h, m, day, now))
        val at = rel ?: if (days != 0) AlarmTime.next(h, m, days, now) else AlarmTime.once(h, m, day, now)
        val before = Alarms.all(context)
        val a = Alarms.add(context, h, m, at, days, label.orEmpty())
        undo = { before.firstOrNull { it.id == a.id }?.let { old -> Alarms.put(context, old) } ?: Alarms.delete(context, a.id); "${a.hm} alarmını kaldırdım." }
        val text = if (days != 0) "Tamam, ${AlarmTime.daysText(days)} ${a.hm} alarmını kurdum, ilki ${AlarmTime.dayText(at, now)}."
        else "Alarmı ${AlarmTime.dayText(at, now)} ${a.hm} için kurdum, ${AlarmTime.inText(at, now)} çalacak."
        return ToolResult(true, text + alarmWarning())
    }

    /** Alarm duyulmayacaksa kurarken söyle, sabah değil */
    private fun alarmWarning(): String {
        val am = context.getSystemService(AudioManager::class.java)
        return when {
            am.getStreamVolume(AudioManager.STREAM_ALARM) <= am.getStreamMinVolume(AudioManager.STREAM_ALARM) && am.getStreamMinVolume(AudioManager.STREAM_ALARM) == 0 ->
                " Dikkat, telefonunun alarm sesi kapalı görünüyor."
            !context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled() ->
                " Yakamoz'un bildirimleri kapalı, alarm ekranda görünmeyebilir."
            else -> ""
        }
    }

    private fun clockAlarm(h: Int, m: Int, label: String?, day: String?, repeat: String?): ToolResult {
        val at = AlarmTime.once(h, m, day, System.currentTimeMillis())
        val days = AlarmTime.mask(repeat, day, at)
        // Saat uygulamasına tarih verilemiyor: 24 saatten ilerisi yanlış güne kurulurdu
        if (days == 0 && at - System.currentTimeMillis() > 24 * 3_600_000L)
            return ToolResult(false, "Saat uygulamasına ileri bir gün için alarm kuramıyorum. Ayarlar'dan \"Alarmları Yakamoz çalsın\" seçeneğini açarsan yapabilirim.")
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (days != 0) i.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(AlarmTime.ORDER.filter { days and AlarmTime.bit(it) != 0 }))
        label?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        start(i)
        alarmPrefs.edit().putInt("last", h * 60 + m).apply()
        return ToolResult(true, "Alarm %02d:%02d için kuruldu.".format(h, m))
    }

    private fun snoozeAlarm(minutes: Int): ToolResult {
        val at = AlarmService.snoozeCurrent(context, minutes) ?: return ToolResult(false, "Şu an çalan bir alarm yok.")
        return ToolResult(true, "Tamam, $minutes dakika erteledim. $at gibi yine çalacak.")
    }

    /** Saat uygulamasının sıradaki alarmı (okumak için izin gerekmez) */
    private fun nextClockAlarm(): Long? = context.getSystemService(AlarmManager::class.java).nextAlarmClock
        ?.takeIf { it.showIntent?.creatorPackage == AssistantAccessibilityService.CLOCK_PACKAGE }?.triggerTime

    private fun showAlarms(): ToolResult {
        val now = System.currentTimeMillis()
        val own = Alarms.all(context).filter { it.enabled }
        val snoozed = SnoozeStore.current(context)?.takeIf { it.at > now }
        val clock = nextClockAlarm()
        if (own.isEmpty() && snoozed == null && !ownAlarms()) { start(Intent(AlarmClock.ACTION_SHOW_ALARMS)); return ToolResult(true, "Alarmları açtım.") }
        fun hm(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { AlarmTime.hm(it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE)) }
        val parts = own.take(6).map { a -> if (a.days != 0) "${AlarmTime.daysText(a.days)} ${a.hm}" else "${AlarmTime.dayText(a.at, now)} ${a.hm}" }
        val text = listOfNotNull(
            if (own.isEmpty()) "Kurulu alarmın yok." else if (own.size == 1) "Bir alarmın var: ${parts[0]}." else "${own.size} alarmın var: ${parts.joinToString(", ")}.",
            snoozed?.let { "Ertelenen alarm ${hm(it.at)} gibi çalacak." },
            clock?.let { "Saat uygulamasında da sıradaki alarm ${AlarmTime.dayText(it, now)} ${hm(it)}." },
        ).joinToString(" ")
        return ToolResult(true, text, card = mapOf("type" to "alarms"))
    }

    private fun cancelAllAlarms(): ToolResult {
        if (AlarmService.dismiss(context, byVoice = true)) Log.i(TAG, "çalan alarm da kapatıldı")
        SnoozeStore.cancel(context)
        val on = Alarms.all(context).filter { it.enabled }
        on.forEach { Alarms.cancel(context, it) }
        if (on.isNotEmpty()) undo = { on.forEach { Alarms.setEnabled(context, it, true) }; "Alarmları geri açtım." }
        val clock = if (nextClockAlarm() != null) " Saat uygulamasındaki alarmların duruyor, onları oradan kapatman gerekiyor." else ""
        return ToolResult(true, (if (on.isEmpty()) "Açık alarmın yoktu." else "${on.size} alarmı kapattım.") + clock)
    }

    /** Yakamoz'un kendi alarmıysa kapatır; değilse null (Saat uygulamasına bakılır) */
    private fun cancelOwn(hour: Int?, minute: Int): ToolResult? {
        if (hour == null && AlarmService.dismiss(context, byVoice = true)) return ToolResult(true, "Alarmı kapattım.")
        val now = System.currentTimeMillis()
        val on = Alarms.all(context).filter { it.enabled }
        val snoozed = SnoozeStore.current(context)
        val target = if (hour != null) on.firstOrNull { it.hour == hour && it.minute == minute }
            // "7 alarmını kapat" akşam 7'yi de anlatabilir; sabah 7'de alarm yoksa ona bak
            ?: on.singleOrNull { it.minute == minute && hour in 1..11 && it.hour == hour + 12 }
        else {
            val clock = nextClockAlarm()
            val first = on.firstOrNull()
            if (snoozed != null && snoozed.at < (first?.at ?: Long.MAX_VALUE)) { SnoozeStore.cancel(context); return ToolResult(true, "Ertelenen alarmı iptal ettim.") }
            first?.takeIf { clock == null || it.at <= clock }
        } ?: return null
        Alarms.cancel(context, target)
        undo = { Alarms.setEnabled(context, target, true); "${target.hm} alarmını geri açtım." }
        val what = if (target.days != 0) "${AlarmTime.daysText(target.days)} ${target.hm}" else "${AlarmTime.dayText(target.at, now)} ${target.hm}"
        return ToolResult(true, "$what alarmını kapattım.")
    }

    /**
     * Android'de başka uygulamanın alarmını kapatan bir API yok. Samsung Saat ACTION_DISMISS_ALARM'da sadece listeyi açıyor.
     * Bu yüzden: alarm listesini aç → Erişilebilirlik servisi ilgili satırın anahtarını kapatır → geri döner.
     * Saat verilmezse sistemdeki sıradaki alarm (AlarmManager.nextAlarmClock) hedeflenir.
     */
    /** Saat ekranında görülen açık alarmlar: " Açık alarmların: 07:30, 08:00." / " Şu an açık alarm yok." */
    private fun onAlarmsNote(show: Boolean): String {
        if (!show) return ""
        val on = AssistantAccessibilityService.lastOnAlarms ?: return ""
        return if (on.isEmpty()) " Şu an açık bir alarmın yok." else " Açık alarmların: ${on.joinToString(", ")}."
    }

    private fun cancelAlarm(hour: Int?, minute: Int?): ToolResult {
        cancelOwn(hour, minute ?: 0)?.let { return it }
        // Buradan sonrası yalnızca telefonun Saat uygulamasında kurulmuş alarmlar için
        if (hour == null && ownAlarms() && nextClockAlarm() == null) return ToolResult(false, "Açık alarmın yok.")
        if (ownAlarms() && hour != null) {
            val wanted = "%02d:%02d".format(hour, minute ?: 0)
            if (context.getSystemService(AlarmManager::class.java).nextAlarmClock == null) return ToolResult(false, "$wanted için kurulu alarm yok.")
            if (!AssistantAccessibilityService.isEnabled(context))
                return ToolResult(false, "Bende $wanted alarmı yok. Telefonun Saat uygulamasında kuruluysa oradan kapatman gerekiyor.")
        }
        var h = hour
        var m = minute ?: 0
        if (h == null) {
            // Sıradaki alarm sadece Saat uygulamasınınsa kullanılır (takvim/hatırlatma uygulamalarının "alarm"ları karışmasın)
            val next = context.getSystemService(AlarmManager::class.java).nextAlarmClock
                ?.takeIf { it.showIntent?.creatorPackage == AssistantAccessibilityService.CLOCK_PACKAGE }
            if (next != null) {
                val cal = Calendar.getInstance().apply { timeInMillis = next.triggerTime }
                h = cal.get(Calendar.HOUR_OF_DAY); m = cal.get(Calendar.MINUTE)
                Log.i(TAG, "iptal hedefi: sıradaki saat alarmı %02d:%02d".format(h, m))
            } else {
                // Yoksa asistanın en son kurduğu alarm
                val last = alarmPrefs.getInt("last", -1)
                if (last < 0) return ToolResult(false, "Hangi saatteki alarmı kapatayım?")
                h = last / 60; m = last % 60
                Log.i(TAG, "iptal hedefi: son kurulan alarm %02d:%02d (sıradaki=${context.getSystemService(AlarmManager::class.java).nextAlarmClock?.showIntent?.creatorPackage})".format(h, m))
            }
        }
        val label = "%02d:%02d".format(h, m)
        if (!AssistantAccessibilityService.isEnabled(context)) {
            start(Intent(AlarmClock.ACTION_SHOW_ALARMS))
            return ToolResult(
                false,
                "Alarmları açtım ama $label alarmını kendim kapatabilmem için Erişilebilirlik iznini açman gerekiyor. Ayarlar ekranında nasıl açılacağı yazıyor."
            )
        }
        start(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        val is24h = android.text.format.DateFormat.is24HourFormat(context)
        return when (AssistantAccessibilityService.turnOffAlarm(h, m, is24h)) {
            AssistantAccessibilityService.Result.DONE -> ToolResult(true, "$label alarmı kapatıldı.")
            AssistantAccessibilityService.Result.ALREADY -> ToolResult(true, "$label alarmı zaten kapalıymış." + onAlarmsNote(hour == null))
            AssistantAccessibilityService.Result.NOT_FOUND -> ToolResult(false, "Alarm listesinde $label alarmı yok." + onAlarmsNote(true))
            AssistantAccessibilityService.Result.NOT_ENABLED -> ToolResult(false, "Erişilebilirlik servisi çalışmıyor, Ayarlar'dan tekrar açman gerekebilir.")
        }
    }

    private fun timer(seconds: Int): ToolResult {
        if (seconds <= 0) return ToolResult(false, "Süreyi anlamadım.")
        start(
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        )
        val d = formatDuration(seconds)
        return ToolResult(true, d + (if (d.endsWith("dakika")) "lık" else "lik") + " zamanlayıcı başladı.")
    }

    private fun formatDuration(s: Int): String {
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return listOfNotNull(
            h.takeIf { it > 0 }?.let { "$it saat" },
            m.takeIf { it > 0 }?.let { "$it dakika" },
            sec.takeIf { it > 0 }?.let { "$it saniye" },
        ).joinToString(" ")
    }

    // ---------- uygulama açma ----------

    private val aliases = mapOf(
        "kamera" to listOf("camera", "kamera"),
        "galeri" to listOf("gallery", "galeri"),
        "mesajlar" to listOf("messages", "mesajlar"),
        "rehber" to listOf("contacts", "rehber", "kişiler"),
        "ayarlar" to listOf("settings", "ayarlar"),
        "harita" to listOf("maps", "haritalar"),
        "haritalar" to listOf("maps", "haritalar"),
        "saat" to listOf("clock", "saat"),
        "takvim" to listOf("calendar", "takvim"),
    )

    private fun openApp(name: String): ToolResult {
        val pm = context.packageManager
        val launchables = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val wanted = (listOf(name, TurkishText.stripCaseSuffix(name)) + (aliases[name] ?: emptyList()) +
            (aliases[TurkishText.stripCaseSuffix(name)] ?: emptyList()))
            .map { TurkishText.foldForMatch(it).replace(" ", "") }.distinct()
        val labeled = launchables.map { it to TurkishText.foldForMatch(it.loadLabel(pm).toString()).replace(" ", "") }
        val hit = labeled.firstOrNull { (_, l) -> wanted.any { it == l } }
            ?: labeled.firstOrNull { (_, l) -> wanted.any { it.length >= 3 && (l.startsWith(it) || l.contains(it)) } }
            // Yazım/telaffuz hatası: en yakın etiket (uzunluğun ~1/4'ü kadar harf farkına izin ver)
            ?: labeled.mapNotNull { pair ->
                val best = wanted.filter { it.length >= 4 }.minOfOrNull { TurkishText.levenshtein(it, pair.second) } ?: return@mapNotNull null
                val limit = maxOf(1, pair.second.length / 4)
                if (best <= limit) pair to best else null
            }.minByOrNull { it.second }?.first
            ?: return ToolResult(false, "$name adında bir uygulama bulamadım.", ToolResult.Code.NOT_FOUND)
        val info = hit.first.activityInfo
        val intent = pm.getLaunchIntentForPackage(info.packageName)
            ?: Intent(Intent.ACTION_MAIN).setClassName(info.packageName, info.name)
        start(intent)
        return ToolResult(true, "${hit.first.loadLabel(pm)} açılıyor.")
    }

    // ---------- bilgi ----------

    private fun battery(): ToolResult {
        val bm = context.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        return ToolResult(true, "Pil yüzde $pct" + if (charging) ", şarj oluyor." else ".")
    }

    private fun time(): ToolResult {
        val now = Date()
        val t = SimpleDateFormat("HH:mm", tr).format(now)
        val d = SimpleDateFormat("d MMMM EEEE", tr).format(now)
        return ToolResult(true, "Saat $t. Bugün $d.")
    }

    private fun panel(which: String): ToolResult {
        val action = when (which) {
            "wifi" -> Settings.Panel.ACTION_WIFI
            "internet" -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            else -> return ToolResult(false, "Hangi ayarı açayım?")
        }
        start(Intent(action))
        val label = mapOf("wifi" to "Wi-Fi", "internet" to "İnternet", "bluetooth" to "Bluetooth")[which]
        return ToolResult(true, "$label ayarlarını açtım. Android doğrudan açıp kapatmama izin vermiyor.")
    }

    // ---------- WhatsApp ve mesajlar ----------

    private fun singleContact(name: String): Pair<Contact?, ToolResult?> {
        val found = findContacts(name)
        return when {
            found.isEmpty() -> null to ToolResult(false, "Rehberde $name adında birini bulamadım. Takma adsa önce \"$name, rehberdeki şu kişi\" diye tanıtabilirsin.")
            found.size > 1 -> null to ambiguous(found, "Hangisi?")
            else -> found.first() to null
        }
    }

    /** wa.me için ülke kodlu numara: 0532… → 90532…, +90… → 90… */
    private fun waNumber(raw: String): String {
        val d = raw.filter { it.isDigit() }
        return when {
            raw.trim().startsWith("+") -> d
            d.startsWith("00") -> d.drop(2)
            d.startsWith("0") -> "90" + d.drop(1)
            d.length == 10 && d.startsWith("5") -> "90$d"
            else -> d
        }
    }

    private fun prepareWhatsApp(name: String, message: String): Prepared {
        val (c0, err) = singleContact(name)
        // Aynı adla birden çok kişi varsa: bunlardan yalnızca birinin WhatsApp bildirimi ekranda duruyorsa o kişi kastediliyordur
        val c = c0 ?: findContacts(name).takeIf { it.size > 1 }
            ?.filter { whatsAppNotificationOf(it.name) != null }
            ?.singleOrNull()
            ?.also { Log.i(TAG, "send_whatsapp: birden çok eşleşme, bildirimi duran kişi seçildi") }
        if (c == null) return Prepared.Fail(err!!)
        // P0-4: WhatsApp yoksa/devre dışıysa "evet"ten sonra ActivityNotFoundException atmasın
        if (context.packageManager.getLaunchIntentForPackage(AssistantAccessibilityService.WHATSAPP_PACKAGE) == null) {
            return Prepared.Fail(ToolResult(false, "WhatsApp yüklü değil ya da kapalı görünüyor."))
        }
        val text = message.trim()
        return Prepared.Ready("${c.name} kişisine WhatsApp'tan \"$text\" yazayım mı?") {
            // Önce arka planda: bu kişinin ekranda duran WhatsApp bildirimi varsa "Yanıtla" ile gönder (WhatsApp açılmaz)
            undo = null
            val bg = whatsAppNotificationOf(c.name)?.let { m -> NotificationReader.reply(context, m, text) } ?: false
            Log.i(TAG, "send_whatsapp: arka plan " + if (bg) "gönderildi (bildirimden)" else "yok, WhatsApp açılıyor")
            if (bg) ToolResult(true, "${c.name} kişisine mesaj gönderildi.") else sendWhatsAppViaScreen(c, text)
        }
    }

    private fun sendWhatsAppViaScreen(c: Contact, text: String): ToolResult {
        return run {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${waNumber(c.mobile)}?text=${Uri.encode(text)}"))
                .setPackage(AssistantAccessibilityService.WHATSAPP_PACKAGE)
            start(intent)
            if (!AssistantAccessibilityService.isEnabled(context)) {
                ToolResult(false, "Mesajı WhatsApp'ta hazırladım; erişilebilirlik izni kapalı olduğu için Gönder'e senin basman gerekiyor.")
            } else when (AssistantAccessibilityService.sendWhatsApp(text)) {
                AssistantAccessibilityService.Result.DONE -> ToolResult(true, "${c.name} kişisine mesaj gönderildi.")
                AssistantAccessibilityService.Result.NOT_ENABLED -> ToolResult(false, "Mesajı hazırladım ama otomatik gönderemedim, Gönder'e basman gerekiyor.")
                else -> ToolResult(false, "WhatsApp'ta Gönder butonunu bulamadım. Mesaj gönderilmedi; ekranda hazır bekliyor olabilir.")
            }
        }
    }

    /**
     * Kişinin hâlâ ekranda duran, yanıtlanabilir WhatsApp bildirimi (grup değil).
     * Yanlış kişiye gitmesin diye bildirimdeki ad rehberdeki adla birebir aynı olmalı.
     */
    private fun whatsAppNotificationOf(contactName: String): NotificationReader.Message? {
        if (!NotificationReader.isEnabled(context)) return null
        val want = TurkishText.foldForMatch(contactName)
        val list = NotificationReader.query(null, "whatsapp", limit = 20)
        val hit = list.firstOrNull { !it.isGroup && it.replyAction != null && TurkishText.foldForMatch(it.sender) == want }
            ?.takeIf { NotificationReader.isActive(it.key) == true }
        if (hit == null) Log.i(TAG, "send_whatsapp: bu kişi için bildirim yok (${list.size} mesaj bakıldı)")
        return hit
    }

    private fun readMessages(from: String?, app: String?): ToolResult {
        if (!NotificationReader.isEnabled(context)) {
            return ToolResult(false, "Mesajları okuyabilmem için bildirim erişimi izni gerekiyor. Ayarlar ekranında nasıl açılacağı yazıyor.")
        }
        val who = from?.let { memory.resolveAlias(it) ?: it }
        val list = NotificationReader.query(who, app, limit = if (who != null) 3 else 5)
        if (list.isEmpty()) {
            return ToolResult(true, if (who != null) "Son iki saatte $who kişisinden mesaj görünmüyor." else "Son iki saatte yeni mesaj görünmüyor.")
        }
        val text = list.reversed().joinToString(" ") { "${it.appLabel}, ${it.sender}: ${it.text}." }
        return ToolResult(true, text)
    }

    private fun prepareReply(to: String?, message: String): Prepared {
        if (!NotificationReader.isEnabled(context)) {
            return Prepared.Fail(ToolResult(false, "Yanıt verebilmem için bildirim erişimi izni gerekiyor."))
        }
        val who = to?.let { memory.resolveAlias(it) ?: it }
        val notFound = ToolResult(false, if (who != null) "$who kişisinden yanıtlanabilir bir mesaj bulamadım." else "Yanıtlanabilir bir mesaj bulamadım.")
        val candidates = NotificationReader.query(who, null, limit = 10).filter { it.replyAction != null }
        // P0-7: grup mesajı (grup adı söylenmediyse) elenir; farklı birden çok kişi varsa tahmin edilmez
        // Kişi söylenmediyse: bildirimi hâlâ duran en son 1:1 mesaj (onay sorusunda adı okunur)
        val latest = if (who == null) candidates.firstOrNull { !it.isGroup && NotificationReader.isActive(it.key) != false } else null
        val m = latest ?: when (val pick = com.furkan.asistan.integration.MessageMatch.chooseReplyTarget(
            candidates, who, { it.sender }, { it.conversation }, { it.isGroup })) {
            is com.furkan.asistan.integration.MessageMatch.Pick.Single -> pick.item
            is com.furkan.asistan.integration.MessageMatch.Pick.Ambiguous ->
                return Prepared.Fail(ToolResult(false, "Birden fazla kişi var: ${pick.names.joinToString(", ")}. Hangisine yanıt vereyim?", choices = pick.names))
            else -> return Prepared.Fail(
                if (candidates.any { it.isGroup }) ToolResult(false, "Bu mesaj bir grupta. Gruba yanıt vermek için grubun adını da söyle.") else notFound
            )
        }
        if (NotificationReader.isActive(m.key) == false) {
            return Prepared.Fail(ToolResult(false, "Bu mesajın bildirimi kapanmış, yanıtlayamıyorum."))
        }
        val text = message.trim()
        val target = if (m.isGroup) "${m.conversation ?: m.sender} GRUBUNA" else "${m.sender} kişisine"
        return Prepared.Ready("$target ${m.appLabel}'tan \"$text\" diye yanıt vereyim mi?") {
            if (NotificationReader.isActive(m.key) == false) ToolResult(false, "Bu mesajın bildirimi kapanmış, yanıt gönderilmedi.")
            else if (NotificationReader.reply(context, m, text)) ToolResult(true, "$target yanıt gönderildi.")
            else ToolResult(false, "Yanıt gönderilemedi; bildirim kaldırılmış olabilir.")
        }
    }

    private fun setAlias(alias: String, contactName: String): ToolResult {
        val found = findContacts(contactName)
        return when {
            found.isEmpty() -> ToolResult(false, "Rehberde $contactName adında birini bulamadım.")
            found.size > 1 -> ambiguous(found, "Hangisi?")
            else -> { val old = memory.aliases()[TurkishText.normalize(alias).trim()]
                memory.setAlias(alias, found.first().name)
                undo = { if (old != null) memory.setAlias(alias, old) else memory.removeAlias(alias); "Takma adı eski haline getirdim." }
                ToolResult(true, "Tamam, $alias artık ${found.first().name}.") }
        }
    }

    // ---------- medya ----------

    private fun mediaControl(action: String): ToolResult {
        val list = NotificationReader.mediaControllers(context)
        // P1-18: durdurma/atlama ÇALAN oturuma gitsin (duraklatılmış YouTube'a değil)
        val playingCtrl = list.firstOrNull { it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING }
        if (action == "pause" && playingCtrl == null && list.isNotEmpty()) return ToolResult(false, "Şu an çalan bir şey yok.")
        val ctrl = if (action == "play") list.firstOrNull() else (playingCtrl ?: list.firstOrNull())
        if (ctrl == null) {
            if (!NotificationReader.isEnabled(context)) return ToolResult(false, "Müziği kontrol edebilmem için bildirim erişimi izni gerekiyor.")
            if (action == "play") return playMusic(null)
            return ToolResult(false, "Şu an çalan bir müzik ya da video yok.")
        }
        val t = ctrl.transportControls
        val app = runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(ctrl.packageName, 0)) }.getOrNull() ?: ""
        val beforeTitle = title(ctrl)
        fun verify(ok: () -> Boolean, yes: String, no: String): ToolResult {
            repeat(8) { Thread.sleep(250); if (ok()) return ToolResult(true, yes) }
            return ToolResult(false, no)
        }
        val playing = { ctrl.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING }
        return when (action) {
            "pause" -> { t.pause(); verify({ !playing() }, if (app.isNotBlank()) "$app durduruldu." else "Durdurdum.", "$app durmadı.") }
            "play" -> { t.play(); verify(playing, "Devam ediyor.", "$app çalmaya başlamadı.") }
            "next" -> { t.skipToNext(); verify({ title(ctrl) != beforeTitle }, "Sonrakine geçtim.", "$app sonraki parçaya geçmedi.") }
            "previous" -> { t.skipToPrevious(); verify({ title(ctrl) != beforeTitle }, "Öncekine döndüm.", "$app önceki parçaya dönmedi.") }
            else -> ToolResult(false, "$app için bu işlemi bilmiyorum.")
        }
    }

    // ---- medya: sonucu doğrula, "çalınıyor" demeden önce gerçekten çaldığını gör ----

    private fun spotifyController() =
        NotificationReader.mediaControllers(context).firstOrNull { it.packageName == SPOTIFY }

    private fun isPlaying(c: android.media.session.MediaController?) =
        c?.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING

    private fun title(c: android.media.session.MediaController?) =
        c?.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: ""

    /** ms boyunca bekler; Spotify çalıyorsa (ve önceki parça değiştiyse) true. */
    private fun waitForPlayback(ms: Long, before: String?, wasPlaying: Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            Thread.sleep(250)
            val c = spotifyController()
            if (isPlaying(c) && (!wasPlaying || before == null || title(c) != before)) return true
        }
        return false
    }

    /** IO thread'inde çalışır (Assistant.handle), bekleme yapabilir. */
    private fun playMusic(query: String?): ToolResult {
        val launch = context.packageManager.getLaunchIntentForPackage(SPOTIFY) ?: return ToolResult(false, "Spotify yüklü değil.")
        if (!NotificationReader.isEnabled(context))
            Log.w(TAG, "bildirim erişimi yok: çalma doğrulanamaz")
        val q = query?.let { TurkishText.fixBrandWords(TurkishText.normalize(it)) }
            ?.replace(Regex("\\bspotify\\S*"), "")?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }
        val c0 = spotifyController()
        val wasPlaying = isPlaying(c0)
        val before = title(c0)

        if (q == null) {
            if (wasPlaying) return ToolResult(true, "Spotify zaten çalıyor.")
            if (c0 != null) c0.transportControls.play() else {
                start(launch)
                // Spotify'ın oturumu hazır olur olmaz çal (sabit bekleme yerine en çok 5 sn yokla)
                val end = System.currentTimeMillis() + 5_000
                while (spotifyController() == null && System.currentTimeMillis() < end) Thread.sleep(200)
                Thread.sleep(300)
                spotifyController()?.transportControls?.play()
            }
            return if (waitForPlayback(4000, null, false)) ToolResult(true, "Spotify'da müzik başladı.")
            else ToolResult(false, "Spotify'ı açtım ama çalmayı başlatamadım.")
        }

        val a11y = AssistantAccessibilityService.isEnabled(context)
        // Not: Spotify oturumu ACTION_PLAY_FROM_SEARCH bildiriyor ama tanımadığı uygulamadan gelen
        // playFromSearch'ü yok sayıyor (5.12.2026 telefonda denendi). Bu yüzden arka plan denemesi kapalı;
        // erişilebilirlik açıksa doğrudan ekrandan seç (iki yol aynı anda çalışınca karışıyor).
        if (a11y) {
            spotifyController()?.transportControls?.pause() // eski şarkı devam edip "çalıyor" sanılmasın
            return playViaScreen(q, before, true)
        }
        // 1) Standart "aramadan çal" isteği (Google Asistan'ın kullandığı yol)
        start(Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .setPackage(SPOTIFY)
            .putExtra(android.app.SearchManager.QUERY, q)
            .putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*"))
        if (waitForPlayback(4500, before, wasPlaying)) return okPlaying(q)
        Log.i(TAG, "play_music: arama isteği çalmadı, oturum eylemleri=${spotifyController()?.playbackState?.actions}")

        return ToolResult(false, "Spotify'da $q aramasını açtım. Şarkıyı kendim başlatabilmem için Ayarlar'dan erişilebilirlik iznini açman gerekiyor.")
    }

    /** Arama sonuçlarını aç, ilk uygun sonuca dokun, "Çal"a bas. */
    private fun playViaScreen(q: String, before: String?, wasPlaying: Boolean): ToolResult {
        if (!ensureUnlocked()) return ToolResult(false, "Şarkıyı seçebilmem için telefonun kilidini açman gerekiyor.")
        start(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("spotify:search:" + android.net.Uri.encode(q))).setPackage(SPOTIFY))
        val r = AssistantAccessibilityService.playOnSpotify(q, canVerify = NotificationReader.isEnabled(context)) { isPlaying(spotifyController()) }
        Log.i(TAG, "play_music: ekrandan çalma sonucu=$r")
        if (r == AssistantAccessibilityService.Result.NOT_ENABLED)
            return ToolResult(false, "Spotify'da $q aramasını açtım ama erişilebilirlik servisi yanıt vermiyor. Ayarlar'dan kapatıp yeniden açman gerekebilir.")
        if (r == AssistantAccessibilityService.Result.DONE || waitForPlayback(1500, before, wasPlaying)) return okPlaying(q)
        return ToolResult(false, "Spotify'da $q için arama açtım ama çalmayı başlatamadım. İlk sonuca dokunabilirsin.")
    }


    // ---------- hatırlatma / liste / takvim ----------

    private val dayFmt get() = SimpleDateFormat("d MMMM EEEE", tr)
    private val hmFmt get() = SimpleDateFormat("HH:mm", tr)

    private fun whenText(at: Long): String {
        val d0 = com.furkan.asistan.productivity.CalendarHelper.startOfDay(0)
        val day = when {
            at < d0 + 86_400_000L -> "bugün"
            at < d0 + 2 * 86_400_000L -> "yarın"
            else -> dayFmt.format(Date(at))
        }
        return "$day saat ${hmFmt.format(Date(at))}"
    }

    private fun setReminder(text: String, at: String?, inMinutes: Int?, repeat: String = ""): ToolResult {
        val rp = com.furkan.asistan.productivity.Repeat
        val asked = when {
            inMinutes != null && inMinutes > 0 -> System.currentTimeMillis() + inMinutes * 60_000L
            at != null -> com.furkan.asistan.productivity.CalendarHelper.parseDateTime(at) ?: return ToolResult(false, "Zamanı anlayamadım.")
            else -> return ToolResult(false, "Ne zaman hatırlatayım?")
        }
        val time = rp.first(asked, repeat, System.currentTimeMillis())
        if (time < System.currentTimeMillis() - 30_000) return ToolResult(false, "Bu zaman geçmiş, başka bir zaman söyler misin?")
        val r = com.furkan.asistan.productivity.Reminders.add(context, time, text, repeat)
        undo = { com.furkan.asistan.productivity.Reminders.remove(context, r.id); "Hatırlatmayı kaldırdım." }
        val rel = when {
            repeat.isNotEmpty() -> rp.describe(time, repeat) + (if (repeat == rp.WEEKLY) "" else ", ilki ${whenText(time).substringBefore(" saat")}") + ","
            inMinutes != null && inMinutes in 1..120 -> "$inMinutes dakika sonra"
            else -> whenText(time)
        }
        // "keki hatırlatacağım" doğal; "toplantıya git" gibi cümleler tırnakla okunur
        val what = if (text.last() in "ıiuü" && text.count { it == ' ' } <= 2) text else "\"$text\" diye"
        return ToolResult(true, "Tamam, $rel $what hatırlatacağım.")
    }

    private fun reminderLine(r: com.furkan.asistan.productivity.Reminder) =
        (if (r.repeat.isNotEmpty()) com.furkan.asistan.productivity.Repeat.describe(r.at, r.repeat) else whenText(r.at)) + " " + r.text

    private fun listReminders(): ToolResult {
        val all = com.furkan.asistan.productivity.Reminders.all(context)
        if (all.isEmpty()) return ToolResult(true, "Kurulu hatırlatma yok.")
        return ToolResult(true, "${all.size} hatırlatma var: " + all.take(5).joinToString(", ") { reminderLine(it) } + ".")
    }

    private fun cancelReminder(text: String?): ToolResult {
        val all = com.furkan.asistan.productivity.Reminders.all(context)
        if (all.isEmpty()) return ToolResult(false, "Kurulu hatırlatma yok.")
        val f = text?.let { TurkishText.foldForMatch(it) }
        val r = if (f.isNullOrBlank()) all.first() else all.firstOrNull { TurkishText.foldForMatch(it.text).contains(f) }
            ?: all.firstOrNull { rm -> f.split(' ').any { w -> w.length >= 4 && TurkishText.foldForMatch(rm.text).split(' ').any { it.take(4) == w.take(4) } } }
            ?: return ToolResult(false, "$text ile ilgili hatırlatma bulamadım.")
        com.furkan.asistan.productivity.Reminders.remove(context, r.id)
        undo = { com.furkan.asistan.productivity.Reminders.add(context, r.at, r.text, r.repeat); "${r.text} hatırlatması yeniden kuruldu." }
        return ToolResult(true, "${r.text} hatırlatmasını iptal ettim.")
    }

    private fun addToList(list: String?, items: String): ToolResult {
        val parts = items.split(Regex("\\s*(?:,|\\bve\\b|\\bile\\b)\\s*")).filter { it.isNotBlank() }
        val k = lists.key(list)
        val added = lists.add(k, parts)
        if (added.isEmpty()) return ToolResult(true, "Bunlar $k listesinde zaten var.")
        undo = { added.forEach { lists.removeExact(k, it) }; "${added.joinToString(", ")} $k listesinden çıkarıldı." }
        return ToolResult(true, "${added.joinToString(", ")} $k listesine eklendi.")
    }

    private fun readList(list: String?): ToolResult {
        if (list.isNullOrBlank()) {
            val names = lists.names()
            return ToolResult(true, if (names.isEmpty()) "Hiç listen yok." else "Listelerin: ${names.joinToString(", ")}.")
        }
        val k = lists.key(list); val items = lists.items(k)
        if (items.isEmpty()) return ToolResult(true, if (k == "notlar") "Hiç notun yok." else "$k listesi boş.")
        return if (k == "notlar") ToolResult(true, "${items.size} notun var: " + items.takeLast(5).joinToString(". ") + ".")
        else ToolResult(true, "$k listesinde ${items.size} şey var: ${items.joinToString(", ")}.")
    }

    private fun readCalendar(date: String?): ToolResult {
        val d0 = com.furkan.asistan.productivity.CalendarHelper.startOfDay(0)
        val start = date?.let { com.furkan.asistan.productivity.CalendarHelper.parseDateTime(it.take(10)) } ?: d0
        val label = when (start) { d0 -> "Bugün"; d0 + 86_400_000L -> "Yarın"; else -> dayFmt.format(Date(start)) }
        return ToolResult(true, calendar.describe(start, label))
    }

    private fun addEvent(title: String, startStr: String, minutes: Int): ToolResult {
        val start = com.furkan.asistan.productivity.CalendarHelper.parseDateTime(startStr) ?: return ToolResult(false, "Etkinlik zamanını anlayamadım.")
        val cal = calendar.add(title, start, minutes) ?: return ToolResult(false, "Yazılabilir bir takvim bulamadım.")
        return ToolResult(true, "$title, ${whenText(start)} için takvime eklendi.")
    }

    private fun listMemory(): ToolResult {
        val parts = mutableListOf<String>()
        memory.facts().takeIf { it.isNotEmpty() }?.let { parts += "Bildiklerim: " + it.joinToString("; ") }
        memory.aliases().takeIf { it.isNotEmpty() }?.let { m -> parts += "Takma adlar: " + m.entries.joinToString(", ") { "${it.key}, ${it.value}" } }
        memory.places().takeIf { it.isNotEmpty() }?.let { m -> parts += "Kayıtlı yerler: " + m.keys.joinToString(", ") }
        val r = memory.routines().keys + com.furkan.asistan.memory.MemoryStore.DEFAULT_ROUTINES.keys
        parts += "Rutinler: " + r.distinct().joinToString(", ")
        return ToolResult(true, parts.joinToString(". ") + ".")
    }

    private fun okPlaying(q: String): ToolResult {
        val c = spotifyController()
        val t = title(c)
        val artist = c?.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        val card = mapOf("type" to "music", "title" to t.ifBlank { q }, "artist" to artist, "app" to "Spotify")
        return ToolResult(true, if (t.isNotBlank()) "Spotify'da $t çalıyor." else "Spotify'da $q çalıyor.", card = card)
    }

    private fun searchYoutube(query: String): ToolResult {
        val i = Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube")
            .putExtra(android.app.SearchManager.QUERY, query)
        start(i)
        return ToolResult(true, "YouTube'da $query aranıyor.")
    }

    // ---------- navigasyon ----------

    private fun navigate(destination: String): ToolResult {
        val saved = memory.resolvePlace(destination)
        val norm = TurkishText.normalize(destination)
        if (saved == null && norm in HOME_WORDS + WORK_WORDS) {
            val key = if (norm in HOME_WORDS) "ev" else "iş"
            val label = if (key == "ev") "Ev" else "İş"
            return ToolResult(false, "$label adresin kayıtlı değil. Adresini şimdi söyle, hem kaydedeyim hem yol tarifini açayım.",
                ask = Ask(handsOff = true) { said ->
                    val r = setPlace(key, said.replace(Regex("^(evim|iş yerim|ev adresim|iş adresim)\\s+", RegexOption.IGNORE_CASE), ""))
                    val n = navigate(key)
                    ToolResult(n.success, "${r.message} ${n.message}")
                })
        }
        val target = saved ?: destination
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(target)}"))
            .setPackage("com.google.android.apps.maps")
        start(i)
        val label = when { saved == null -> "$target için"; norm in HOME_WORDS -> "Eve"; norm in WORK_WORDS -> "İşe"; else -> "Kayıtlı adrese" }
        return ToolResult(true, "$label yol tarifi başlatıldı.")
    }

    private fun setPlace(name: String, address: String): ToolResult {
        val old = memory.places()[TurkishText.normalize(name).trim()]
        val nice = address.trim().trimEnd('.').split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(tr) } }
        memory.setPlace(name, nice)
        undo = { if (old != null) memory.setPlace(name, old) else memory.removePlace(name); "Adresi eski haline getirdim." }
        val n = when (TurkishText.normalize(name).trim()) { "ev" -> "Ev"; "iş" -> "İş"; else -> name.replaceFirstChar { it.titlecase(tr) } }
        return ToolResult(true, "$n adresini $nice olarak kaydettim.")
    }

    private fun weather(city: String, day: Int): ToolResult {
        if (city.isBlank()) return ToolResult(false, "Hangi şehirde yaşıyorsun? Söyle, bundan sonra hep oraya bakayım.", ask = Ask { said ->
            val c = TurkishText.stripCaseSuffix(TurkishText.normalize(said)).replace(rxCityTail, "").trim().replaceFirstChar { it.titlecase(tr) }
            val r = weather(c, day)
            if (r.success) saveHomeCity(c)
            r
        })
        val (t, card) = com.furkan.asistan.productivity.WebInfo.weatherResult(city, day)
        return ToolResult(card != null, t, card = card)
    }

    /**
     * Telefon kilitliyse kilit açma istemini gösterir ve açılmasını bekler (en çok 20 sn).
     * Kilitliyken açılan uygulama kilit ekranının arkasında kalır, erişilebilirlik de dokunamaz.
     * IO thread'inde çağrılır. true = kilit açık.
     */
    private fun ensureUnlocked(): Boolean {
        val km = context.getSystemService(android.app.KeyguardManager::class.java) ?: return true
        if (!km.isKeyguardLocked) return true
        Log.i(TAG, "telefon kilitli: kilit açma istemi gösteriliyor")
        runCatching {
            context.startActivity(Intent(context, com.furkan.asistan.launch.UnlockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }.onFailure { Log.w(TAG, "kilit açma ekranı açılamadı", it); return false }
        val end = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < end) {
            Thread.sleep(300)
            if (!km.isKeyguardLocked) { Thread.sleep(700); Log.i(TAG, "kilit açıldı, devam"); return true }
        }
        Log.i(TAG, "kilit 20 sn içinde açılmadı")
        return false
    }

    private fun start(intent: Intent) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) ensureUnlocked()
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun ToolCall.str(k: String): String? = args[k]?.toString()?.takeIf { it.isNotBlank() }
    private fun ToolCall.int(k: String): Int? = when (val v = args[k]) {
        is Number -> v.toInt()
        is String -> v.trim().toDoubleOrNull()?.toInt()
        else -> null
    }
    private fun ToolCall.bool(k: String): Boolean? = when (val v = args[k]) {
        is Boolean -> v
        is String -> v.equals("true", true)
        else -> null
    }

    companion object { const val TAG = "Asistan"; const val SPOTIFY = "com.spotify.music"; 
        private val HOME_WORDS = setOf("ev", "eve", "evime", "evim")
        private val WORK_WORDS = setOf("iş", "işe", "ofis", "ofise", "işyerine", "iş yerine", "işyeri", "iş yeri")
        private val rxCityTail = Regex("'?(?:da|de|ta|te)?(?: yaşıyorum| oturuyorum)$")
    }
}
