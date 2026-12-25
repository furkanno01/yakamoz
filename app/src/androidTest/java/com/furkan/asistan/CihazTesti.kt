package com.furkan.asistan

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.furkan.asistan.alarm.AlarmService
import com.furkan.asistan.alarm.Alarms
import com.furkan.asistan.alarm.SnoozeStore
import com.furkan.asistan.conversation.Phase
import com.furkan.asistan.productivity.ReminderReceiver
import com.furkan.asistan.productivity.Reminders
import com.furkan.asistan.ui.FloatingOrb
import com.furkan.asistan.ui.MainActivity
import com.furkan.asistan.wakeword.VoskModelManager
import com.furkan.asistan.wakeword.WakeWordDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Gerçek Android üstünde uçtan uca denemeler (emülatör yeter, yapay zekâ anahtarı gerekmez).
 * DİKKAT: uygulamanın verilerini siler ve rehbere kurgusal kişiler ekler; kendi telefonunda çalıştırma.
 */
@RunWith(AndroidJUnit4::class)
class CihazTesti {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context get() = inst.targetContext

    private fun sh(cmd: String): String =
        android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }

    private fun say(t: String): String {
        val t0 = System.nanoTime()
        val r = AppContainer.assistant.handle(t)
        Log.i("YAKTEST", "\"$t\" -> \"${r.text}\" [${r.source}] ${(System.nanoTime() - t0) / 1_000_000} ms")
        return r.text
    }

    @Before fun hazirla() {
        listOf("RECORD_AUDIO", "POST_NOTIFICATIONS", "READ_CONTACTS", "CALL_PHONE", "READ_CALENDAR", "WRITE_CALENDAR")
            .forEach { sh("pm grant ${ctx.packageName} android.permission.$it") }
        sh("appops set ${ctx.packageName} SYSTEM_ALERT_WINDOW allow")
        sh("input keyevent KEYCODE_WAKEUP"); sh("wm dismiss-keyguard"); sh("svc power stayon true")
        inst.runOnMainSync { AppContainer.init(ctx) }
        AppContainer.assistant.resetContext()
        AppContainer.assistant.executor.memory.clearAll()
        ctx.getSharedPreferences("asistan_lists", 0).edit().clear().commit()
        Reminders.all(ctx).forEach { Reminders.remove(ctx, it.id) }
    }

    private fun kisiler(vararg names: String) {
        inst.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.WRITE_CONTACTS, Manifest.permission.READ_CONTACTS)
        try {
            val cr = ctx.contentResolver
            names.forEachIndexed { i, n ->
                val has = cr.query(ContactsContract.Data.CONTENT_URI, arrayOf("_id"), "display_name=?", arrayOf(n), null)?.use { it.count > 0 } == true
                if (has) return@forEachIndexed
                cr.applyBatch(ContactsContract.AUTHORITY, arrayListOf(
                    ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                        .withValue("account_type", null).withValue("account_name", null).build(),
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValueBackReference("raw_contact_id", 0)
                        .withValue("mimetype", ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE).withValue("data1", n).build(),
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).withValueBackReference("raw_contact_id", 0)
                        .withValue("mimetype", ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                        .withValue("data1", "0500000000$i").withValue("data2", 2).build(),
                ))
            }
        } finally { inst.uiAutomation.dropShellPermissionIdentity() }
    }

    /** Eski hata: soru ekrandayken mikrofona basınca onay siliniyor, "evet" kayboluyordu. */
    @Test fun onayMikrofonAcilincaKaybolmaz() {
        val a = AppContainer.assistant
        say("alışveriş listesine süt ve ekmek ekle")
        say("alışveriş listesini temizle")
        assertTrue(a.awaitingConfirmation)
        a.onSessionStart()
        assertTrue("onay korunmalı", a.awaitingConfirmation)
        assertTrue(say("tekrar et").contains("?"))
        assertTrue(say("evet").contains("temizledim"))
        assertTrue(say("alışveriş listemi oku").contains("boş"))
        say("geri al")
        assertTrue(say("alışveriş listemi oku").contains("süt"))
    }

    @Test fun geriAl() {
        say("alışveriş listesine çay ekle"); say("geri al")
        assertTrue(say("alışveriş listemi oku").contains("boş"))
        val am = ctx.getSystemService(AudioManager::class.java)
        say("sesi yüzde 30 yap"); val before = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        say("sesi yüzde 80 yap"); assertTrue(am.getStreamVolume(AudioManager.STREAM_MUSIC) != before)
        say("geri al"); assertEquals(before, am.getStreamVolume(AudioManager.STREAM_MUSIC))
        say("10 dakika sonra keki hatırlat"); assertEquals(1, Reminders.all(ctx).size)
        say("geri al"); assertEquals(0, Reminders.all(ctx).size)
        assertTrue(say("geri al").contains("yok"))
    }

    @Test fun ayniAddaKisilerSesleSecilir() {
        kisiler("Deniz Kaplan", "Deniz Yıldız", "Oya Deniz")
        val a = AppContainer.assistant
        assertTrue(say("eşim rehberdeki Deniz").contains("Birden fazla"))
        assertTrue(a.awaitingAnswer)
        a.onSessionStart()
        assertTrue(say("yıldız olan").contains("Deniz Yıldız"))
        assertEquals("Deniz Yıldız", a.executor.memory.resolveAlias("eşimi"))
        assertEquals("Deniz Yıldız", a.executor.findContacts("eşimi").single().name)
        assertEquals("Deniz Kaplan", a.executor.findContacts("Deniz Kaplan'ı").single().name)
    }

    @Test fun eksikAdresSorulupKaydedilir() {
        val a = AppContainer.assistant
        assertTrue(say("eve yol tarifi ver").contains("Adresini"))
        assertTrue(a.awaitingAnswer)
        say("çınar mahallesi gül sokak 5 Ankara")
        assertTrue(a.executor.memory.resolvePlace("eve").orEmpty().contains("Gül Sokak"))
        assertFalse(a.awaitingAnswer)
    }

    @Test fun havaSehriBirKezSorulur() {
        AppContainer.settings.homeCity = ""
        assertTrue(say("hava nasıl").contains("Hangi şehir"))
        val r = say("İzmir'de yaşıyorum")
        assertTrue(r, r.contains("derece"))
        assertEquals("İzmir", AppContainer.settings.homeCity)
        val t0 = System.currentTimeMillis()
        assertTrue(say("yarın hava nasıl").contains("Yarın"))
        assertTrue("önbellekten gelmeli", System.currentTimeMillis() - t0 < 400)
    }

    @Test fun aninda() {
        assertTrue(say("2450'nin yüzde 18'i kaç").contains("441"))
        assertTrue(say("1200 TL'ye yüzde 20 KDV ekle").contains("440"))
        assertTrue(say("bugün ayın kaçı").startsWith("Bugün"))
        assertTrue(say("yazı tura at").contains(Regex("[Yy]azı|[Tt]ura")))
        assertTrue(say("neler yapabilirsin").isNotBlank())
    }

    @Test fun tekrarliHatirlatmaKendiniYenidenKurar() {
        say("her gün saat 9'da ilacı hatırlat")
        val r = Reminders.all(ctx).single()
        assertEquals("daily", r.repeat)
        ctx.sendBroadcast(Intent(ctx, ReminderReceiver::class.java).putExtra("id", r.id).putExtra("text", r.text))
        Thread.sleep(2500)
        val n = Reminders.all(ctx).single()
        assertEquals(r.id, n.id); assertTrue(n.at > r.at)
        ctx.sendBroadcast(Intent(ctx, ReminderReceiver::class.java).setAction(Reminders.ACTION_SNOOZE).putExtra("id", r.id).putExtra("text", r.text).putExtra("minutes", 10))
        // İlk yayın hatırlatmayı sesli okurken ikinci yayın sırada bekler (en çok ~9 sn)
        val end = System.currentTimeMillis() + 12_000
        while (Reminders.all(ctx).size < 2 && System.currentTimeMillis() < end) Thread.sleep(200)
        assertEquals(2, Reminders.all(ctx).size)
        say("hatırlatmalarımı oku")
    }

    /** Yakamoz'un kendi alarmı: kur, listele, kapat, geri al (erişilebilirlik servisi olmadan) */
    @Test fun alarmKurKapat() {
        Alarms.all(ctx).forEach { Alarms.delete(ctx, it.id) }; SnoozeStore.cancel(ctx)
        assertFalse(com.furkan.asistan.integration.AssistantAccessibilityService.isEnabled(ctx))
        assertTrue(say("yarın 7'ye alarm kur").contains("07:00"))
        assertTrue(say("hafta içi 6 buçukta uyandır").contains("afta içi 06:30"))
        assertEquals(2, Alarms.all(ctx).size)
        assertTrue(ctx.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock.showIntent.creatorPackage == ctx.packageName)
        assertTrue(say("alarmlarım neler").contains("2 alarmın var"))
        assertTrue(say("7 alarmını kapat").contains("kapattım")); assertEquals(1, Alarms.all(ctx).size)
        assertTrue(say("geri al").contains("geri açtım")); assertEquals(2, Alarms.all(ctx).size)
        assertTrue(say("bütün alarmları kapat").contains("2 alarmı"))
        assertTrue(Alarms.all(ctx).none { it.enabled })
        say("geri al"); assertEquals(2, Alarms.all(ctx).count { it.enabled })
        // Yeniden başlatma / saat dilimi değişimi yolu
        Alarms.rescheduleAll(ctx); assertEquals(2, Alarms.all(ctx).count { it.enabled })
        say("bütün alarmları kapat"); assertTrue(say("alarmı kapat").contains("yok"))
        Alarms.all(ctx).forEach { Alarms.delete(ctx, it.id) }
    }

    /** Uygulama arka plandayken gerçekten çalıyor mu; ses, ekran, sesle erteleme ve kapatma */
    @Test fun alarmGercektenCalar() {
        Alarms.all(ctx).forEach { Alarms.delete(ctx, it.id) }; SnoozeStore.cancel(ctx)
        sh("input keyevent KEYCODE_HOME"); sh("input keyevent KEYCODE_SLEEP"); Thread.sleep(1500)
        val at = System.currentTimeMillis() + 6000
        val c = java.util.Calendar.getInstance().apply { timeInMillis = at }
        Alarms.add(ctx, c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), at, 0, "Deneme")
        val end = at + 15_000
        while (AlarmService.ringing.value == null && System.currentTimeMillis() < end) Thread.sleep(50)
        Log.i("YAKTEST", "alarm gecikmesi: ${System.currentTimeMillis() - at} ms")
        assertTrue("çalmalı", AlarmService.ringing.value != null)
        assertEquals("tek seferlik alarm listeden düşmeli", 0, Alarms.all(ctx).size)
        Thread.sleep(3500)
        val audio = sh("dumpsys audio")
        assertTrue(ctx.getSystemService(AudioManager::class.java).activePlaybackConfigurations.any { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_ALARM })
        assertTrue("alarm sesi çalıyor olmalı", audio.lines().any { it.contains("USAGE_ALARM") && it.contains("state:started") })
        assertTrue("ekran yanmalı", ctx.getSystemService(android.os.PowerManager::class.java).isInteractive)
        val top = sh("dumpsys activity activities").lines().firstOrNull { it.contains("ResumedActivity") }.orEmpty()
        Log.i("YAKTEST", "öndeki ekran: $top"); shot("9-alarm")
        assertTrue(top, top.contains("AlarmActivity"))
        assertTrue(say("5 dakika ertele").contains("5 dakika erteledim")); Thread.sleep(800)
        assertEquals(null, AlarmService.ringing.value); assertTrue(SnoozeStore.current(ctx) != null)
        assertTrue(say("alarmı kapat").contains("rtelenen")); assertEquals(null, SnoozeStore.current(ctx))
        assertFalse(sh("dumpsys activity services ${ctx.packageName}").contains("AlarmService"))
        // Yeniden çaldır, tek kelimeyle sustur
        val t2 = System.currentTimeMillis() + 2000; Alarms.add(ctx, 0, 0, t2, 0, "")
        while (AlarmService.ringing.value == null && System.currentTimeMillis() < t2 + 10_000) Thread.sleep(50)
        assertTrue(say("sus").contains("kapattım")); Thread.sleep(800)
        val left = sh("dumpsys audio").lines().filter { it.contains("USAGE_ALARM") && it.contains("state:started") }
        left.forEach { Log.i("YAKTEST", "kalan ses: $it") }
        // Sistemin kendi listesi: şu an etkin olan alarm sesi kalmamalı
        val active = ctx.getSystemService(AudioManager::class.java).activePlaybackConfigurations.count { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_ALARM }
        assertEquals("alarm sesi susmalı", 0, active)
        sh("input keyevent KEYCODE_WAKEUP")
    }

    /** Alarm ekranlarının görüntüsü */
    @Test fun alarmEkranlari() {
        Alarms.all(ctx).forEach { Alarms.delete(ctx, it.id) }
        say("yarın 7'ye alarm kur"); say("hafta içi 6 buçukta uyandır"); say("pazar 10'a alarm kur"); say("pazar 10 alarmını kapat")
        val act = inst.startActivitySync(Intent(ctx, MainActivity::class.java).setAction(com.furkan.asistan.launch.LaunchActions.ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(2500); cizim(act.window.decorView, "10-alarm-listesi")
        Log.i("YAKTEST", "odak: ${act.hasWindowFocus()} " + sh("dumpsys window").lines().firstOrNull { it.contains("mCurrentFocus") })
        dokun(act, 0.5f, 0.246f); Thread.sleep(1500); cizim(act.window.decorView, "13-alarm-ekle")
        // Pazartesi + Salı seç, kaydet
        val y = alarmFormu
        dokun(act, y.first.first, y.first.second); dokun(act, y.second.first, y.second.second); Thread.sleep(600); cizim(act.window.decorView, "14-gunler")
        inst.runOnMainSync { act.onBackPressed() }; Thread.sleep(1500); cizim(act.window.decorView, "11-ana-alarm")
        ctx.startForegroundService(Intent(ctx, AlarmService::class.java).setAction(AlarmService.RING).putExtra("hm", "07:00").putExtra("label", "İşe git").putExtra("snoozes", 0))
        val mon = inst.addMonitor(com.furkan.asistan.alarm.AlarmActivity::class.java.name, null, false)
        val a = inst.waitForMonitorWithTimeout(mon, 8000); Thread.sleep(1500)
        if (a != null) cizim(a.window.decorView, "12-calan-alarm")
        AlarmService.dismiss(ctx); Thread.sleep(1000)
        assertTrue(a != null); assertTrue("ekran kapanmalı", a!!.isFinishing || a.isDestroyed)
        Alarms.all(ctx).forEach { Alarms.delete(ctx, it.id) }
    }

    /** Ekran açılır, yazılı komutlar motor üzerinden biter, balon başka uygulamadayken çıkar ve kaybolur. */
    @Test fun ekranVeBalon() {
        val e = AppContainer.engine
        val act = inst.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(2500)
        shot("1-ana"); cizim(act.window.decorView, "1-ana-cizim")
        inst.runOnMainSync { e.submitText("neler yapabilirsin") }; Thread.sleep(1500); shot("2-yardim"); cizim(act.window.decorView, "2-yardim-cizim")
        // Hızlı arka arkaya istek: yalnızca son tur faz değiştirir, sonunda boşta kalınır
        inst.runOnMainSync { e.submitText("alışveriş listesine süt ekle") }
        inst.runOnMainSync { e.submitText("alışveriş listesine ekmek ekle") }
        idle()
        kisiler("Deniz Kaplan", "Deniz Yıldız", "Oya Deniz")
        inst.runOnMainSync { e.submitText("eşim rehberdeki Deniz") }; Thread.sleep(1800); shot("3-secenek"); cizim(act.window.decorView, "3-secenek-cizim"); idle()
        inst.runOnMainSync { e.submitText("ikincisi") }; idle()
        inst.runOnMainSync { e.submitText("alışveriş listesini temizle") }; Thread.sleep(1800); shot("4-onay"); cizim(act.window.decorView, "4-onay-cizim")
        inst.runOnMainSync { act.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)) }
        Thread.sleep(2000)
        assertFalse(FloatingOrb.visible.value)
        shot("5-balon-onay"); FloatingOrb.testView?.let { cizim(it, "5-balon-cizim") }
        assertTrue(android.provider.Settings.canDrawOverlays(ctx))
        assertTrue("balon görünmeli", FloatingOrb.showing)
        inst.runOnMainSync { e.answerConfirmation(true) }; Thread.sleep(700); shot("6-balon-cevap"); idle()
        Thread.sleep(3000)
        shot("7-balon-gitti"); sh("am start -a android.settings.SETTINGS"); Thread.sleep(2500); shot("8-ayarlar")
         assertFalse(FloatingOrb.showing)
        assertTrue(e.state.value.messages.last().text.contains("temizledim"))
    }

    private fun idle() {
        val end = System.currentTimeMillis() + 45_000
        while (AppContainer.engine.state.value.phase != Phase.IDLE && System.currentTimeMillis() < end) Thread.sleep(150)
        assertEquals(Phase.IDLE, AppContainer.engine.state.value.phase)
    }

    private val alarmFormu = (0.13f to 0.60f) to (0.25f to 0.60f)

    /** Pencerenin içine oransal konumla dokunur */
    private fun dokun(act: android.app.Activity, x: Float, y: Float) {
        val v = act.window.decorView; val t = android.os.SystemClock.uptimeMillis()
        for ((action, dt) in listOf(android.view.MotionEvent.ACTION_DOWN to 0L, android.view.MotionEvent.ACTION_UP to 60L)) {
            val e = android.view.MotionEvent.obtain(t, t + dt, action, v.width * x, v.height * y, 0)
            inst.runOnMainSync { v.dispatchTouchEvent(e) }; e.recycle(); Thread.sleep(60)
        }
    }

    /** Ekran kartından bağımsız, yazılımla çizilmiş görüntü (emülatör penceresi siyah kalabiliyor) */
    private fun cizim(v: android.view.View, name: String) = runCatching {
        lateinit var b: android.graphics.Bitmap
        inst.runOnMainSync {
            b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(b))
        }
        save(android.graphics.Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true), name)
    }.onFailure { Log.w("YAKTEST", "çizim $name", it) }

    private fun save(b: android.graphics.Bitmap, name: String) {
        val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { File(it) } ?: ctx.externalCacheDir!!
        dir.mkdirs()
        File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun shot(name: String) = runCatching {
        val b = inst.uiAutomation.takeScreenshot()
        save(android.graphics.Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true), name)
    }.onFailure { Log.w("YAKTEST", "ekran görüntüsü", it) }

    /** Uyandırma kelimesi gerçekten Vosk sözlüğünde mi ve okunan "hey yakamoz" yakalanıyor mu */
    @Test fun uyandirmaKelimesi() {
        val m = VoskModelManager(ctx)
        if (!m.isReady()) runCatching { m.download { } }.onFailure { Log.w("YAKTEST", "model inmedi", it) }
        assumeTrue("model indirilemedi", m.isReady())
        val model = org.vosk.Model(m.modelDir.path)
        val d = WakeWordDetector(m.modelDir.path, "hey yakamoz") {}
        for (w in listOf("hey", "yakamoz", "asistan", "merhaba", "yakamozun", "zzqx")) Log.i("YAKTEST", "sözlük: $w -> ${d.inVocabulary(model, w)}")
        val rec = d.createRecognizer(model)
        Log.i("YAKTEST", "yakın eşleşme kipi=${d.fuzzy}")
        val wrong = mutableListOf<String>()
        for ((text, expect) in listOf("hey yakamoz" to true, "yakamoz" to true, "bugün hava çok güzel" to false, "akşama ne yapacağız" to false, "hey ne yapıyorsun orada" to false, "yakında yazacağız" to false, "hey yakamoz feneri aç" to true,
            "o iş olmaz yarın bakarız" to false, "haydi yakalayalım" to false, "yarın yapamaz mısın" to false)) {
            val pcm = synth(text) ?: run { Log.w("YAKTEST", "Türkçe ses yok, ses denemesi atlandı"); return }
            var hit = false; var heard = ""
            var i = 0
            while (i < pcm.size) {
                val n = minOf(1600, pcm.size - i); val c = pcm.copyOfRange(i, i + n); i += n
                val end = rec.acceptWaveForm(c, n)
                val raw = if (end) rec.result else ""
                val txt = if (end) org.json.JSONObject(raw).optString("text") else org.json.JSONObject(rec.partialResult).optString("partial")
                if (txt.isNotBlank()) heard = txt
                if (!hit && (if (end) d.accepts(raw) else d.onPartial(txt))) { hit = true; Log.i("YAKTEST", "  uyandı: ${i / 16} ms / ${pcm.size / 16} ms (${if (end) "tam" else "kısmi"})") }
            }
            val rawFin = rec.finalResult; val fin = org.json.JSONObject(rawFin).optString("text"); if (d.accepts(rawFin)) hit = true
            rec.reset()
            Log.i("YAKTEST", "ses \"$text\" -> duyulan \"$heard\" / \"$fin\" uyandı=$hit")
            if (hit != expect) wrong += text
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** Metni telefonun kendi sesiyle dosyaya okutur, 16 kHz mono PCM'e çevirir */
    private fun synth(text: String): ShortArray? {
        val ready = CountDownLatch(1); val done = CountDownLatch(1)
        lateinit var tts: TextToSpeech
        tts = TextToSpeech(ctx) { ready.countDown() }
        ready.await(20, TimeUnit.SECONDS)
        val lang = tts.setLanguage(Locale.forLanguageTag("tr-TR"))
        Log.i("YAKTEST", "tts dil=$lang motor=${tts.defaultEngine}")
        if (lang < 0) { tts.shutdown(); return null }
        val f = File(ctx.cacheDir, "s.wav")
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(u: String?) {}
            override fun onDone(u: String?) { done.countDown() }
            @Deprecated("") override fun onError(u: String?) { done.countDown() }
        })
        tts.synthesizeToFile(text, null, f, "x")
        done.await(30, TimeUnit.SECONDS); tts.shutdown()
        val b = f.readBytes(); if (b.size < 1000) return null
        val rate = (b[24].toInt() and 255) or ((b[25].toInt() and 255) shl 8)
        val n = (b.size - 44) / 2
        val src = ShortArray(n) { ((b[44 + 2 * it + 1].toInt() shl 8) or (b[44 + 2 * it].toInt() and 255)).toShort() }
        val body = ShortArray((n.toLong() * 16000 / rate).toInt()) { val x = it.toDouble() * rate / 16000; val i = x.toInt(); val fr = x - i
            (src[i] * (1 - fr) + src[minOf(i + 1, n - 1)] * fr).toInt().toShort() }
        return ShortArray(4800) + body + ShortArray(12800)
    }
}
