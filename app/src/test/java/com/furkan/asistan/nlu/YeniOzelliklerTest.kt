package com.furkan.asistan.nlu

import com.furkan.asistan.productivity.Repeat
import com.furkan.asistan.tools.DirectReply
import com.furkan.asistan.tools.ToolCall
import com.furkan.asistan.tools.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.Calendar

/** 0.9.0: çevrimdışı cevaplar, seçenek seçme, ses metni, tekrarlı hatırlatma, geri al. */
class YeniOzelliklerTest {
    /** Cuma 25 Aralık 2026 09:00 */
    private fun now() = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 25, 9, 0, 0); set(Calendar.MILLISECOND, 0) }
    private val p = LocalCommandParser { now() }
    private fun q(t: String) = QuickAnswers.reply(t, now(), { 0 })
    private fun one(t: String) = p.parse(t).also { assertTrue("$t -> $it", it.fullyMatched) }.calls.single()

    @Test fun hesap() {
        assertEquals("60 eder.", q("12 kere 5 kaç eder"))
        assertEquals("60 eder.", q("12 x 5"))
        assertEquals("14 eder.", q("2 artı 3 çarpı 4 kaç"))
        assertEquals("20 eder.", q("(2+3)*4"))
        assertEquals("1.250,5 eder.", q("1000 + 250,5 kaç eder?"))
        assertEquals("Sıfıra bölemem.", q("5 bölü 0"))
        assertEquals("3,3333 eder.", q("10 bölü 3 kaç eder"))
        assertEquals("144.", q("12'nin karesi kaç"))
        assertEquals("12.", q("144'ün karekökü kaç"))
        assertEquals("30 eder.", q("yirmi beş artı beş kaç eder"))
    }

    @Test fun yuzde() {
        assertEquals("Yüzde 18, 45 eder.", q("250'nin yüzde 18'i kaç"))
        assertEquals("Yüzde 20, 300 eder.", q("1500 liranın %20'si ne kadar"))
        assertEquals("Yüzde 18, 45 eder.", q("yüzde 18'i kaç 250'nin"))
        assertEquals("1.200 eder. Eklenen tutar 200.", q("1000'e yüzde 20 ekle"))
        assertEquals("1.200 eder. Eklenen tutar 200.", q("1000 lira artı yüzde 20 kdv kaç eder"))
        assertEquals("800 kalır. Düşülen tutar 200.", q("1000'den yüzde 20 çıkar"))
    }

    @Test fun hesapSanilmamasiGerekenler() {
        for (t in listOf("sesi yüzde 50 yap", "parlaklığı yüzde 30 yap", "75 yap", "7'ye alarm kur", "5 dakika sonra keki hatırlat",
            "0532 123 45 67", "feneri aç", "saat kaç", "dolar kaç", "pil yüzde kaç", "maç kaç kaç", "annemi ara", "12-05-2026", "yarın hava kaç derece"))
            assertNull(t, q(t))
    }

    @Test fun tarih() {
        assertEquals("Yılbaşı için 7 gün kaldı, Cuma gününe denk geliyor.", q("yılbaşına kaç gün kaldı"))
        assertEquals("23 Nisan Cuma gününe denk geliyor.", q("23 nisan hangi gün"))
        assertEquals("26 Aralık Cumartesi.", q("yarın günlerden ne"))
        assertEquals("28 Aralık Pazartesi.", q("3 gün sonra günlerden ne"))
    }

    @Test fun sans() {
        assertEquals("Yazı geldi.", q("yazı tura at"))
        assertEquals("1 geldi.", q("zar at"))
        assertEquals("1.", q("1 ile 100 arasında bir sayı tut"))
        assertTrue(QuickAnswers.isRepeatRequest("tekrar eder misin?"))
        assertTrue(QuickAnswers.isRepeatRequest("bir daha söyle"))
        assertFalse(QuickAnswers.isRepeatRequest("şarkıyı tekrar çal"))
    }

    @Test fun secenek() {
        val o = listOf("Oya Deniz Kuzen", "Deniz Kaplan", "Umut Deniz", "Deniz Şube")
        assertEquals(1, ChoiceMatch.pick(o, "Deniz Kaplan"))
        assertEquals(1, ChoiceMatch.pick(o, "kaplan olan"))
        assertEquals(1, ChoiceMatch.pick(o, "Deniz Kaplan'ı ara"))
        assertEquals(1, ChoiceMatch.pick(o, "ikincisi"))
        assertEquals(0, ChoiceMatch.pick(o, "birinci"))
        assertEquals(3, ChoiceMatch.pick(o, "sonuncusu"))
        assertEquals(2, ChoiceMatch.pick(o, "umut"))
        assertNull(ChoiceMatch.pick(o, "deniz"))
        assertNull(ChoiceMatch.pick(o, "feneri aç"))
        assertNull(ChoiceMatch.pick(o, "10 dakika sonra keki hatırlat"))
        assertTrue(ChoiceMatch.isCancel("vazgeçtim"))
    }

    @Test fun sesMetni() {
        assertEquals("Ayşem kişisine mesaj gönderildi.", SpeechText.clean("Ayşem 🧡 kişisine mesaj gönderildi."))
        assertEquals("Pil yüzde 50, hava 18 derece.", SpeechText.clean("**Pil** %50, hava 18°C."))
        assertEquals("250 lira", SpeechText.clean("250 TL"))
        assertEquals("Şuraya bak: bağlantı", SpeechText.clean("Şuraya bak: https://ornek.com/a?b=1"))
        assertEquals("", SpeechText.clean("👍"))
    }

    @Test fun geriAlVeListe() {
        for (t in listOf("geri al", "son işlemi geri al", "bunu geri al", "yaptığını geri al")) assertEquals(t, ToolCall("undo_last"), one(t))
        assertEquals(ToolCall("clear_list", mapOf("list" to "alışveriş")), one("alışveriş listesini sil"))
        assertEquals(ToolCall("media_control", mapOf("action" to "previous")), one("önceki şarkı"))
    }

    @Test fun evAdresi() {
        assertEquals(mapOf("name" to "ev", "address" to "çınar mahallesi gül sokak"), one("Evim Çınar Mahallesi Gül Sokak'ta").args)
        assertEquals(mapOf("name" to "ev", "address" to "çınar mahallesi gül sokak"), one("evim çınar mahallesi gül sokakta").args)
        assertEquals(mapOf("name" to "ev", "address" to "çınar mahallesi gül sokak"), one("ev adresimi Çınar Mahallesi Gül Sokak olarak kaydet").args)
        assertEquals("iş", one("iş yerim Atatürk Caddesi no 12").args["name"])
        for (t in listOf("evim nerede", "evim çok güzel", "ev kirasını ödemeyi hatırlat", "iş listesine rapor ekle"))
            assertTrue(t, p.parse(t).calls.none { it.name == "set_place" })
        assertEquals("start_navigation", one("eve git").name)
    }

    @Test fun tekrarliHatirlatma() {
        assertEquals(mapOf("text" to "ilacımı içmek", "at" to "2026-12-26T09:00", "repeat" to "daily"), one("her gün 9'da ilacımı içmeyi hatırlat").args)
        assertEquals(mapOf("text" to "kapıyı kilitle", "at" to "2026-12-25T22:00", "repeat" to "daily"), one("her akşam 10'da kapıyı kilitle diye hatırlat").args)
        assertEquals(mapOf("text" to "çöpü", "at" to "2026-12-28T08:00", "repeat" to "weekly"), one("her pazartesi sabah 8'de çöpü hatırlat").args)
        assertEquals(mapOf("text" to "servisi", "at" to "2026-12-28T07:30", "repeat" to "weekdays"), one("hafta içi 7:30'da servisi hatırlat").args)
        // Tek seferlik olan değişmedi
        assertNull(one("yarın sabah 9'da toplantıyı hatırlat").args["repeat"])
    }

    @Test fun tekrarTakvimi() {
        val fri = now().timeInMillis
        val mon = (now().clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 3) }.timeInMillis
        assertEquals(mon, Repeat.next(fri, Repeat.WEEKDAYS, fri))
        assertEquals(fri + 86_400_000L, Repeat.next(fri, Repeat.DAILY, fri))
        assertEquals(fri + 7 * 86_400_000L, Repeat.next(fri, Repeat.WEEKLY, fri))
        // Telefon 3 gün kapalı kaldıysa ilk gelecek zamana atlar
        assertTrue(Repeat.next(fri, Repeat.DAILY, fri + 3 * 86_400_000L) > fri + 3 * 86_400_000L)
        assertEquals("her cuma saat 09:00", Repeat.describe(fri, Repeat.WEEKLY))
    }

    @Test fun dogrudanCevap() {
        val ok = ToolResult(true, "Fener açıldı.")
        assertEquals("Fener açıldı.", DirectReply.text("şu ışığı yakıver", listOf("toggle_flashlight" to ok)))
        assertNull(DirectReply.text("ışığı yak ve annemi ara", listOf("toggle_flashlight" to ok)))
        assertNull(DirectReply.text("yarın piknik olur mu", listOf("get_weather" to ToolResult(true, "18 derece"))))
        assertNull(DirectReply.text("ahmedi ara", listOf("call_contact" to ToolResult(false, "Bulamadım", ToolResult.Code.NOT_FOUND))))
        assertTrue(DirectReply.handsOff(ToolCall("play_music")))
        assertFalse(DirectReply.handsOff(ToolCall("media_control", mapOf("action" to "pause"))))
    }

    @Test fun dahaDogalOnay() {
        for (t in listOf("evet onu gönder", "evet, gönder", "tabii ki", "hadi gönder", "evet hemen")) assertEquals(t, true, YesNo.classify(t))
        for (t in listOf("onu", "hemen", "feneri aç", "evet ama yarın yaz")) assertNull(t, YesNo.classify(t))
        for (t in listOf("hayır kaydetme", "boşver", "vazgeçtim")) assertEquals(t, false, YesNo.classify(t))
    }

    @Test fun rehberTakmaAdi() {
        assertEquals(mapOf("alias" to "annem", "contact_name" to "ayşe"), LocalCommandParser().parse("Annem rehberdeki Ayşe").calls.single().args)
        assertEquals(mapOf("alias" to "eşim", "contact_name" to "deniz yıldız"), LocalCommandParser().parse("eşim rehberde Deniz Yıldız diye kayıtlı").calls.single().args)
        assertTrue(LocalCommandParser().parse("annem rehberde var mı").calls.none { it.name == "set_contact_alias" })
        assertTrue(QuickAnswers.reply("bugün ayın kaçı")!!.startsWith("Bugün "))
    }
}
